package com.orbit.voice

import android.content.ContentValues
import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { OrbitVoiceApp() }
    }
}

private data class AudioPart(val index: Int, val text: String, val file: File)

private val http = OkHttpClient.Builder()
    .connectTimeout(30, TimeUnit.SECONDS)
    .readTimeout(180, TimeUnit.SECONDS)
    .callTimeout(210, TimeUnit.SECONDS)
    .build()

@Composable
private fun OrbitVoiceApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("orbit_voice", Context.MODE_PRIVATE) }
    val credentialStore = remember(context) { SecureCredentialStore(context) }

    var serverUrl by remember { mutableStateOf(prefs.getString("server", "") ?: "") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var showClearConfirmation by remember { mutableStateOf(false) }
    var article by remember { mutableStateOf("") }
    var chunkSize by remember { mutableStateOf("1800") }
    var status by remember { mutableStateOf("正在读取本地配置…") }
    var busy by remember { mutableStateOf(false) }
    var authenticated by remember { mutableStateOf(false) }
    var parts by remember { mutableStateOf(listOf<AudioPart>()) }
    var currentJob by remember { mutableStateOf<Job?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    // Restore credentials and validate asynchronously; transient failures never erase them.
    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching { credentialStore.load() }
                .getOrElse { CredentialLoadResult.Unreadable(prefs.getString("server", "").orEmpty()) }
        }
        when (loaded) {
            is CredentialLoadResult.Restored -> {
                serverUrl = loaded.serverUrl
                password = loaded.password
                status = "正在验证已保存的配置…"
                when (val result = withContext(Dispatchers.IO) {
                    runCatching { authenticate(serverUrl, password) }.getOrElse { AuthResult.NetworkError }
                }) {
                    AuthResult.Authenticated -> {
                        authenticated = true
                        status = "已恢复配置，服务端连接成功"
                    }
                    AuthResult.Unauthorized -> {
                        authenticated = false
                        status = "保存的访问密码已失效，请更新密码"
                    }
                    is AuthResult.ServerError -> {
                        authenticated = false
                        status = "服务器暂时异常（HTTP ${result.statusCode}），已保留保存的密码"
                    }
                    is AuthResult.HttpError -> {
                        authenticated = false
                        status = "服务端返回 HTTP ${result.statusCode}，已保留保存的密码"
                    }
                    AuthResult.NetworkError -> {
                        authenticated = false
                        status = "暂时无法连接服务器，已保留保存的配置；联网后可重新验证"
                    }
                }
            }
            is CredentialLoadResult.Missing -> {
                serverUrl = loaded.serverUrl
                status = if (loaded.serverUrl.isBlank()) {
                    "请配置 Worker 地址和访问密码"
                } else {
                    "已恢复服务器地址，请输入访问密码并验证"
                }
            }
            is CredentialLoadResult.Unreadable -> {
                serverUrl = loaded.serverUrl
                status = "本地保存的密码无法解密，可能因密钥丢失或数据损坏；请重新输入密码"
            }
        }
    }

    MaterialTheme {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("ORBIT VOICE", style = MaterialTheme.typography.headlineMedium)
            Text("中文 AI 朗读 · 分段生成 MP3")

            OutlinedTextField(
                value = serverUrl,
                onValueChange = { serverUrl = it.trim(); authenticated = false },
                label = { Text("Cloudflare Worker 地址") },
                placeholder = { Text("https://your-worker.workers.dev") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )

            OutlinedTextField(
                value = password,
                onValueChange = { password = it; authenticated = false },
                label = { Text("工具访问密码") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(
                            imageVector = if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = if (passwordVisible) "隐藏密码" else "显示密码"
                        )
                    }
                }
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy, onClick = {
                    val normalizedUrl = runCatching { normalizeBase(serverUrl) }.getOrElse {
                        status = "服务器地址无效：必须使用 HTTPS 地址"
                        return@Button
                    }
                    if (password.isEmpty()) {
                        status = "请输入工具访问密码"
                        return@Button
                    }

                    scope.launch {
                        status = "正在验证服务端…"
                        val result = withContext(Dispatchers.IO) {
                            runCatching { authenticate(normalizedUrl, password) }
                                .getOrElse { AuthResult.NetworkError }
                        }
                        when (result) {
                            AuthResult.Authenticated -> {
                                try {
                                    withContext(Dispatchers.IO) {
                                        credentialStore.save(normalizedUrl, password)
                                    }
                                    serverUrl = normalizedUrl
                                    authenticated = true
                                    status = "服务端连接成功，安全配置已保存"
                                } catch (_: Exception) {
                                    // Authentication still works for this session even if local storage fails.
                                    authenticated = true
                                    status = "服务端验证成功，但本地安全保存失败；本次可用，重启后需重新配置"
                                }
                            }
                            AuthResult.Unauthorized -> {
                                authenticated = false
                                status = "验证失败：访问密码错误或已失效。原有已保存配置未被覆盖"
                            }
                            is AuthResult.ServerError -> {
                                authenticated = false
                                status = "服务器暂时异常（HTTP ${result.statusCode}），请稍后重试；未修改已保存配置"
                            }
                            is AuthResult.HttpError -> {
                                authenticated = false
                                status = "验证请求失败（HTTP ${result.statusCode}），请检查 Worker 地址；未修改已保存配置"
                            }
                            AuthResult.NetworkError -> {
                                authenticated = false
                                status = "网络连接失败，请检查网络后重试；未修改已保存配置"
                            }
                        }
                    }
                }) { Text("验证并保存配置") }

                Text(
                    if (authenticated) "已验证" else "未验证",
                    modifier = Modifier.padding(top = 12.dp)
                )
            }

            TextButton(
                onClick = { showClearConfirmation = true },
                enabled = !busy
            ) {
                Text("清除已保存配置")
            }

            if (showClearConfirmation) {
                AlertDialog(
                    onDismissRequest = { showClearConfirmation = false },
                    title = { Text("清除本地配置？") },
                    text = { Text("这将同时删除已保存的 Worker 地址、加密访问密码及对应的 Android Keystore 密钥。此操作不可撤销。") },
                    confirmButton = {
                        TextButton(onClick = {
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { credentialStore.clear() }
                                    serverUrl = ""
                                    password = ""
                                    passwordVisible = false
                                    authenticated = false
                                    showClearConfirmation = false
                                    status = "本地配置已清除，请重新输入服务器地址和访问密码"
                                } catch (_: Exception) {
                                    showClearConfirmation = false
                                    status = "清除配置未能完全完成，请重试"
                                }
                            }
                        }) { Text("确认清除") }
                    },
                    dismissButton = {
                        TextButton(onClick = { showClearConfirmation = false }) { Text("取消") }
                    }
                )
            }

            Divider()

            OutlinedTextField(
                value = article, onValueChange = { article = it },
                label = { Text("粘贴需要朗读的文章") },
                modifier = Modifier.fillMaxWidth().height(190.dp),
                minLines = 5
            )
            OutlinedTextField(
                value = chunkSize, onValueChange = { chunkSize = it.filter(Char::isDigit).take(5) },
                label = { Text("每段最大字符数（建议 1800）") },
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = authenticated && !busy && article.isNotBlank(), onClick = {
                    val size = chunkSize.toIntOrNull()?.coerceIn(200, 4000) ?: 1800
                    val chunks = splitText(article, size)
                    if (chunks.isEmpty()) { status = "没有可朗读的文本"; return@Button }
                    parts = emptyList()
                    progress = 0
                    busy = true
                    currentJob = scope.launch {
                        try {
                            chunks.forEachIndexed { index, text ->
                                if (!busy) return@forEachIndexed
                                status = "正在生成第 ${index + 1}/${chunks.size} 段…"
                                val bytes = withContext(Dispatchers.IO) { requestTts(serverUrl, password, text) }
                                val file = File(context.cacheDir, "orbit_voice_${System.currentTimeMillis()}_${index + 1}.mp3")
                                file.writeBytes(bytes)
                                parts = parts + AudioPart(index + 1, text, file)
                                progress = index + 1
                                status = "已完成 $progress/${chunks.size} 段"
                            }
                            if (progress == chunks.size) status = "全部生成完成，共 ${parts.size} 段"
                        } catch (e: Exception) {
                            status = "生成中断：${e.message}。已成功生成的音频已保留。"
                        } finally {
                            busy = false
                            currentJob = null
                        }
                    }
                }) { Text("开始生成") }
                OutlinedButton(enabled = busy, onClick = {
                    busy = false
                    currentJob?.cancel()
                    status = "已停止后续生成，已完成音频保留"
                }) { Text("停止") }
            }
            Text(status, style = MaterialTheme.typography.bodyMedium)
            if (busy || progress > 0) LinearProgressIndicator(
                progress = { if (busy) progress.toFloat() / maxOf(splitText(article, chunkSize.toIntOrNull() ?: 1800).size, 1) else 1f },
                modifier = Modifier.fillMaxWidth()
            )
            if (parts.isNotEmpty()) {
                Text("已生成音频（${parts.size} 段）", style = MaterialTheme.typography.titleMedium)
                parts.forEach { part ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("第 ${part.index} 段")
                            Text(part.text.take(110) + if (part.text.length > 110) "…" else "")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    try {
                                        player?.release()
                                        player = MediaPlayer().apply {
                                            setDataSource(part.file.absolutePath)
                                            setOnCompletionListener { it.release(); player = null }
                                            prepare()
                                            start()
                                        }
                                        status = "正在播放第 ${part.index} 段"
                                    } catch (e: Exception) { status = "播放失败：${e.message}" }
                                }) { Text("播放") }
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        try {
                                            val name = "ORBIT-VOICE-${part.index}-${System.currentTimeMillis()}.mp3"
                                            val uri = withContext(Dispatchers.IO) { saveMp3(context, part.file, name) }
                                            status = if (uri != null) "已保存到手机 Downloads：$name" else "保存失败"
                                        } catch (e: Exception) { status = "保存失败：${e.message}" }
                                    }
                                }) { Text("保存 MP3") }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("提示：免费模型可能限流或暂时不可用；生成失败不会删除此前成功的音频。")
        }
    }

    DisposableEffect(Unit) {
        onDispose { player?.release(); player = null; currentJob?.cancel() }
    }
}

private fun authenticate(base: String, password: String): AuthResult {
    val url = normalizeBase(base) + "/api/auth"
    val body = JSONObject().put("password", password).toString()
        .toRequestBody("application/json; charset=utf-8".toMediaType())
    val request = Request.Builder().url(url).post(body).build()
    http.newCall(request).execute().use { response ->
        return classifyAuthStatus(response.code)
    }
}

private fun requestTts(base: String, password: String, text: String): ByteArray {
    val body = JSONObject().put("text", text).toString()
        .toRequestBody("application/json; charset=utf-8".toMediaType())
    val request = Request.Builder().url(normalizeBase(base) + "/api/tts")
        .header("x-app-access-password", password).post(body).build()
    http.newCall(request).execute().use { response ->
        if (!response.isSuccessful) {
            val detail = response.body?.string()?.take(500) ?: "HTTP ${response.code}"
            throw IllegalStateException(detail)
        }
        return response.body?.bytes() ?: throw IllegalStateException("服务端返回空音频")
    }
}

private fun normalizeBase(value: String): String {
    val clean = value.trim().trimEnd('/')
    require(clean.startsWith("https://")) { "服务端地址必须使用 HTTPS" }
    return clean
}

private fun splitText(source: String, maxChars: Int): List<String> {
    val normalized = source.replace("\r\n", "\n").trim()
    if (normalized.isEmpty()) return emptyList()
    val result = mutableListOf<String>()
    var remaining = normalized
    while (remaining.isNotEmpty()) {
        if (remaining.length <= maxChars) {
            result += remaining.trim()
            break
        }
        val cut = remaining.lastIndexOf('\n', maxChars).takeIf { it > maxChars / 2 }
            ?: remaining.lastIndexOf('。', maxChars).takeIf { it > maxChars / 2 }?.plus(1)
            ?: remaining.lastIndexOf('！', maxChars).takeIf { it > maxChars / 2 }?.plus(1)
            ?: remaining.lastIndexOf('？', maxChars).takeIf { it > maxChars / 2 }?.plus(1)
            ?: remaining.lastIndexOf('，', maxChars).takeIf { it > maxChars / 2 }?.plus(1)
            ?: maxChars
        result += remaining.substring(0, cut).trim()
        remaining = remaining.substring(cut).trimStart()
    }
    return result.filter { it.isNotBlank() }
}

private fun saveMp3(context: Context, file: File, name: String): Uri? {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, "audio/mpeg")
        if (Build.VERSION.SDK_INT >= 29) put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/ORBIT-VOICE")
    }
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
    resolver.openOutputStream(uri)?.use { output -> file.inputStream().use { it.copyTo(output) } }
        ?: return null
    return uri
}
