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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
    var serverUrl by remember { mutableStateOf(prefs.getString("server", "") ?: "") }
    var password by remember { mutableStateOf("") }
    var article by remember { mutableStateOf("") }
    var chunkSize by remember { mutableStateOf("1800") }
    var status by remember { mutableStateOf("请先配置 Worker 地址和访问密码") }
    var busy by remember { mutableStateOf(false) }
    var authenticated by remember { mutableStateOf(false) }
    var parts by remember { mutableStateOf(listOf<AudioPart>()) }
    var currentJob by remember { mutableStateOf<Job?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    MaterialTheme {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("ORBIT VOICE", style = MaterialTheme.typography.headlineMedium)
            Text("中文 AI 朗读 · 分段生成 MP3")
            OutlinedTextField(
                value = serverUrl, onValueChange = { serverUrl = it.trim(); authenticated = false },
                label = { Text("Cloudflare Worker 地址") }, placeholder = { Text("https://your-worker.workers.dev") },
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            OutlinedTextField(
                value = password, onValueChange = { password = it; authenticated = false },
                label = { Text("工具访问密码") }, modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy, onClick = {
                    scope.launch {
                        status = "正在验证服务端…"
                        try {
                            val ok = withContext(Dispatchers.IO) { authenticate(serverUrl, password) }
                            authenticated = ok
                            if (ok) {
                                prefs.edit().putString("server", serverUrl.trimEnd('/')).apply()
                                status = "服务端验证成功，可以开始生成"
                            } else status = "验证失败：请检查地址和访问密码"
                        } catch (e: Exception) { status = "连接失败：${e.message}" }
                    }
                }) { Text("验证并保存地址") }
                Text(if (authenticated) "已验证" else "未验证", modifier = Modifier.padding(top = 12.dp))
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

private fun authenticate(base: String, password: String): Boolean {
    val url = normalizeBase(base) + "/api/auth"
    val body = JSONObject().put("password", password).toString()
        .toRequestBody("application/json; charset=utf-8".toMediaType())
    val request = Request.Builder().url(url).post(body).build()
    http.newCall(request).execute().use { response -> return response.isSuccessful }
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
        var cut = remaining.lastIndexOf('\n', maxChars).takeIf { it > maxChars / 2 }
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
