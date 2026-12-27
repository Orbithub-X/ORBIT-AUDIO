package com.orbit.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.ToneGenerator
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

data class KokoroModelFile(val path: String, val size: Long, val sha256: String = "")

object KokoroValidationRules {
    val voices = listOf(3 to "中文女声 A", 4 to "中文女声 B", 58 to "中文男声 A", 59 to "中文男声 B")
    // Deliberately excludes espeak-ng-data (GPL) and lexicon-gb-en.txt.
    val modelFiles = listOf(
        KokoroModelFile("model.int8.onnx", 114261456, "6fecfd4acbca77f759df4236dfd67b029942147cc04c033999e794d950cad467"),
        KokoroModelFile("voices.bin", 53790720, "e64a5a581d8c2a350d848f51c3121657cd83aa07ed6109172177345874a7244c"),
        KokoroModelFile("tokens.txt", 1111),
        KokoroModelFile("lexicon-zh.txt", 2122145, "b8a5355d282c26b2e6b739c79dcf9a899f92abd7af3361f4039684b384da9486"),
        KokoroModelFile("lexicon-us-en.txt", 5956885, "7daaab53a181be9885b853a8582bf1838186317e5dadacbcef9c426d6fa0da14"),
        KokoroModelFile("date-zh.fst", 59154),
        KokoroModelFile("number-zh.fst", 64482),
        KokoroModelFile("phone-zh.fst", 88630),
        KokoroModelFile("dict/hmm_model.utf8", 519739),
        KokoroModelFile("dict/idf.utf8", 5998717),
        KokoroModelFile("dict/jieba.dict.utf8", 5071204),
        KokoroModelFile("dict/stop_words.utf8", 8974),
        KokoroModelFile("dict/user.dict.utf8", 829194),
        KokoroModelFile("dict/pos_dict/char_state_tab.utf8", 327139),
        KokoroModelFile("dict/pos_dict/prob_emit.utf8", 1687686),
        KokoroModelFile("dict/pos_dict/prob_start.utf8", 4347),
        KokoroModelFile("dict/pos_dict/prob_trans.utf8", 124159),
    )
    val totalBytes: Long get() = modelFiles.sumOf { it.size }
    val fictionalText: String = buildString {
        repeat(18) {
            append("清晨的车站还很安静，林晓把车票放进口袋，抬头看了看站台上的时钟。")
            append("她说：我们还有二十五分钟，先去买一杯热茶吧。")
            append("陈默笑着回答：好啊，不过你先告诉我，今天为什么带了三本书？")
            append("林晓说：一本给小雨，一本留给自己，还有一本是昨天在旧书店找到的 Atlas。")
            append("广播响了起来，列车将在九点四十分到达，请旅客提前准备好证件。")
            append("他们沿着长长的走廊慢慢走，窗外有细雨，也有远处明亮的灯。")
            append("陈默问：如果路上没有信号，你会不会觉得无聊？")
            append("林晓摇摇头说：不会，我可以听故事，也可以看窗外的山和河。")
        }
    }
    fun sentences(text: String): List<String> =
        text.split(Regex("(?<=[。！？])")).map { it.trim() }.filter { it.isNotEmpty() }
}

class KokoroValidationActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        setContent { MaterialTheme { KokoroValidationScreen() } }
    }
}

object KokoroValidationState {
    val status = MutableStateFlow("模型下载完成后，开始朗读即可退出应用或锁屏。")
    val diagnostic = MutableStateFlow("诊断：尚未开始。")
    val paused = MutableStateFlow(false)
    val running = MutableStateFlow(false)
}

// Playback lives in a mediaPlayback foreground service, not the Activity:
// leaving the app or locking the screen must not cancel generation or audio.
class KokoroValidationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var track: AudioTrack? = null
    private var generation = 0
    private var focusRequest: AudioFocusRequest? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var pausedByFocus = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (!KokoroValidationState.paused.value) {
                    pausedByFocus = true
                    track?.pause()
                    KokoroValidationState.paused.value = true
                    KokoroValidationState.status.value = "音频焦点被占用，已暂停，音色不变。"
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> if (pausedByFocus) {
                pausedByFocus = false
                track?.play()
                KokoroValidationState.paused.value = false
                KokoroValidationState.status.value = "已恢复朗读，音色不变。"
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "私密朗读", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE_RESUME -> {
                if (KokoroValidationState.paused.value) {
                    pausedByFocus = false
                    track?.play()
                    KokoroValidationState.paused.value = false
                    KokoroValidationState.status.value = "已继续，音色不变。"
                } else {
                    track?.pause()
                    KokoroValidationState.paused.value = true
                    KokoroValidationState.status.value = "已暂停。"
                }
            }
            ACTION_STOP -> {
                stopPlayback("已停止。")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            else -> startPlayback(intent?.getIntExtra(EXTRA_SID, 3) ?: 3)
        }
        return START_NOT_STICKY
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, KokoroValidationActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, KokoroValidationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("私密朗读")
            .setContentText(text)
            .setContentIntent(open)
            .addAction(0, "停止", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun startPlayback(sid: Int) {
        val notice = notification("离线音色验证朗读中")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else startForeground(NOTIFICATION_ID, notice)

        val audioManager = getSystemService(AudioManager::class.java)
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            .setOnAudioFocusChangeListener(focusListener)
            .setWillPauseWhenDucked(true)
            .build()
        focusRequest = request
        if (audioManager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            KokoroValidationState.status.value = "无法取得音频焦点，已停止。"
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        wakeLock?.release()
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OrbitAudio:KokoroValidation")
            .apply { setReferenceCounted(false); acquire(20 * 60 * 1000L) }

        stopCurrent()
        val myGeneration = ++generation
        KokoroValidationState.paused.value = false
        KokoroValidationState.running.value = true
        val dir = java.io.File(filesDir, "kokoro-v11-zh-int8")
        job = scope.launch {
            try {
                val am = getSystemService(AudioManager::class.java)
                val vol = "媒体音量 ${am.getStreamVolume(AudioManager.STREAM_MUSIC)}/${am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}"
                playValidation(dir, sid, battery(), { battery() }, vol, { t -> track = t; if (KokoroValidationState.paused.value) t.pause() },
                    { KokoroValidationState.diagnostic.value = it }) {
                    KokoroValidationState.status.value = it
                }
            } catch (e: Exception) {
                if (myGeneration == generation && e !is kotlinx.coroutines.CancellationException) {
                    KokoroValidationState.status.value = "朗读失败：${e.message}"
                    KokoroValidationState.diagnostic.value = "诊断：失败 ${e.javaClass.simpleName}：${e.message}"
                }
            } finally {
                if (myGeneration == generation) {
                    KokoroValidationState.running.value = false
                    KokoroValidationState.paused.value = false
                    releaseFocusAndWakeLock()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun battery(): Int {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        return if (level >= 0 && scale > 0) level * 100 / scale else -1
    }

    private fun stopCurrent() {
        job?.cancel()
        runCatching { track?.pause(); track?.flush(); track?.release() }
        track = null
    }

    private fun releaseFocusAndWakeLock() {
        focusRequest?.let { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
        focusRequest = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun stopPlayback(message: String) {
        generation++
        stopCurrent()
        releaseFocusAndWakeLock()
        KokoroValidationState.running.value = false
        KokoroValidationState.paused.value = false
        KokoroValidationState.status.value = message
    }

    override fun onDestroy() {
        stopCurrent()
        releaseFocusAndWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.orbit.voice.KOKORO_START"
        const val ACTION_PAUSE_RESUME = "com.orbit.voice.KOKORO_PAUSE_RESUME"
        const val ACTION_STOP = "com.orbit.voice.KOKORO_STOP"
        const val EXTRA_SID = "sid"
        private const val CHANNEL = "kokoro_validation"
        private const val NOTIFICATION_ID = 116
    }
}

@Composable
private fun KokoroValidationScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dir = remember { File(context.filesDir, "kokoro-v11-zh-int8") }
    var status by remember { mutableStateOf("模型未下载。下载约 ${KokoroValidationRules.totalBytes / 1024 / 1024} MB，不含 GPL 数据。") }
    var sid by remember { mutableStateOf(3) }
    var job by remember { mutableStateOf<Job?>(null) }
    var paused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { KokoroValidationState.status.collect { status = it } }
    LaunchedEffect(Unit) { KokoroValidationState.paused.collect { paused = it } }
    var diagnostic by remember { mutableStateOf(KokoroValidationState.diagnostic.value) }
    LaunchedEffect(Unit) { KokoroValidationState.diagnostic.collect { diagnostic = it } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("离线音色验证", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))
        Text("Kokoro 中文 int8 隔离原型。固定 speaker id，虚构文本，下载后可飞行模式朗读。")
        Spacer(Modifier.height(12.dp))
        Text(status)
        Spacer(Modifier.height(8.dp))
        Text(diagnostic)
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = {
            ToneGenerator(AudioManager.STREAM_MUSIC, 100).startTone(ToneGenerator.TONE_PROP_BEEP, 1000)
            KokoroValidationState.diagnostic.value = "诊断：已播放 1 秒测试音。听不到请查媒体音量与输出设备。"
        }, modifier = Modifier.fillMaxWidth()) { Text("播放测试音（查扬声器）") }
        Spacer(Modifier.height(12.dp))
        Button(onClick = {
            job = scope.launch {
                KokoroValidationState.status.value = "正在从镜像下载模型，请保持网络。"
                runCatching { withContext(Dispatchers.IO) { downloadModel(dir) { KokoroValidationState.status.value = it } } }
                    .onSuccess { KokoroValidationState.status.value = "模型下载并校验完成。可以开启飞行模式验证。" }
                    .onFailure { KokoroValidationState.status.value = "下载失败：${it.message}。可重试，已完成文件会跳过。" }
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("下载模型（镜像优先）") }
        Spacer(Modifier.height(12.dp))
        KokoroValidationRules.voices.forEach { (id, name) ->
            Row(Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { sid = id }, modifier = Modifier.weight(1f)) {
                    Text((if (sid == id) "已选 " else "") + "$name sid=$id")
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(onClick = {
            ContextCompat.startForegroundService(
                context,
                Intent(context, KokoroValidationService::class.java)
                    .setAction(KokoroValidationService.ACTION_START)
                    .putExtra(KokoroValidationService.EXTRA_SID, sid),
            )
            KokoroValidationState.status.value = "已启动后台朗读。先留在本页看诊断，确认有声再退出。"
        }, modifier = Modifier.fillMaxWidth()) { Text("开始十分钟固定音色朗读") }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = {
                context.startService(
                    Intent(context, KokoroValidationService::class.java)
                        .setAction(KokoroValidationService.ACTION_PAUSE_RESUME)
                )
            }, modifier = Modifier.weight(1f)) { Text(if (paused) "继续" else "暂停") }
            OutlinedButton(onClick = {
                context.startService(
                    Intent(context, KokoroValidationService::class.java)
                        .setAction(KokoroValidationService.ACTION_STOP)
                )
            }, modifier = Modifier.weight(1f)) { Text("停止") }
        }
        Spacer(Modifier.height(12.dp))
        Text("验收：四音色逐个试听。选定后飞行模式锁屏十分钟，记录是否换声、首句等待、生成速度、电量变化、发热和家人听懂程度。")
    }
}

private fun downloadModel(dir: File, progress: (String) -> Unit) {
    val client = OkHttpClient()
    var done = 0L
    for (spec in KokoroValidationRules.modelFiles) {
        val target = File(dir, spec.path)
        if (target.isFile && target.length() == spec.size) { done += spec.size; continue }
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        var lastError: Exception? = null
        for (host in listOf("https://hf-mirror.com", "https://huggingface.co")) {
            try {
                val url = "$host/csukuangfj/kokoro-int8-multi-lang-v1_1/resolve/main/${spec.path}"
                client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    check(response.isSuccessful) { "HTTP ${response.code}" }
                    val body = checkNotNull(response.body)
                    part.outputStream().use { out -> body.byteStream().copyTo(out, 64 * 1024) }
                }
                check(part.length() == spec.size) { "大小不符 ${spec.path}" }
                if (spec.sha256.isNotEmpty()) check(sha256(part) == spec.sha256) { "校验不符 ${spec.path}" }
                check(part.renameTo(target)) { "保存失败 ${spec.path}" }
                lastError = null
                break
            } catch (e: Exception) { lastError = e; part.delete() }
        }
        if (lastError != null) throw lastError
        done += spec.size
        progress("下载中 ${done * 100 / KokoroValidationRules.totalBytes}%：${spec.path}")
    }
}

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private fun playValidation(
    dir: File,
    sid: Int,
    batteryStart: Int,
    batteryNow: () -> Int,
    volumeInfo: String,
    onTrack: (AudioTrack) -> Unit,
    diagnostic: (String) -> Unit,
    status: (String) -> Unit,
) {
    for (spec in KokoroValidationRules.modelFiles) {
        val f = File(dir, spec.path)
        check(f.isFile && f.length() == spec.size) { "模型不完整，请先下载" }
    }
    status("正在加载模型，固定 sid=$sid。")
    diagnostic("诊断：加载模型中，$volumeInfo。")
    val loadStart = System.currentTimeMillis()
    val tts = OfflineTts(config = OfflineTtsConfig(
        model = OfflineTtsModelConfig(
            kokoro = OfflineTtsKokoroModelConfig(
                model = File(dir, "model.int8.onnx").path,
                voices = File(dir, "voices.bin").path,
                tokens = File(dir, "tokens.txt").path,
                dataDir = "",
                lexicon = File(dir, "lexicon-us-en.txt").path + "," + File(dir, "lexicon-zh.txt").path,
                lang = "",
                dictDir = File(dir, "dict").path,
            ),
            numThreads = 4,
            debug = true,
            provider = "cpu",
        ),
        ruleFsts = listOf("phone-zh.fst", "date-zh.fst", "number-zh.fst").joinToString(",") { File(dir, it).path },
        maxNumSentences = 1,
    ))
    val loadMs = System.currentTimeMillis() - loadStart
    val sampleRate = tts.sampleRate()
    val numSpeakers = tts.numSpeakers()
    diagnostic("诊断：模型加载 ${loadMs}ms，采样率 $sampleRate，音色数 $numSpeakers，sid=$sid，$volumeInfo。")
    check(sampleRate > 0) { "模型采样率异常 $sampleRate" }
    check(sid in 0 until numSpeakers) { "sid=$sid 超出音色数 $numSpeakers" }
    val minBuffer = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
    val track = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setBufferSizeInBytes(maxOf(minBuffer, sampleRate * 2))
        .setTransferMode(AudioTrack.MODE_STREAM)
        .build()
    check(track.state == AudioTrack.STATE_INITIALIZED) { "音频轨初始化失败 state=${track.state}" }
    track.setVolume(1.0f)
    onTrack(track)
    track.play()
    diagnostic("诊断：音频轨已播放 playState=${track.playState}，采样率 $sampleRate，音色数 $numSpeakers，$volumeInfo。正在生成第 1 句。")
    val sentences = KokoroValidationRules.sentences(KokoroValidationRules.fictionalText)
    var genMs = 0L
    var audioSec = 0.0
    var firstMs = -1L
    val started = System.currentTimeMillis()
    try {
        sentences.forEachIndexed { index, sentence ->
            status("生成第 ${index + 1}/${sentences.size} 句中，首句可能较慢，请留在本页。")
            val t0 = System.currentTimeMillis()
            val audio = tts.generate(sentence, sid = sid, speed = 1.0f)
            val elapsed = System.currentTimeMillis() - t0
            if (firstMs < 0) firstMs = elapsed
            genMs += elapsed
            audioSec += audio.samples.size.toDouble() / audio.sampleRate
            var peak = 0f
            var sumSq = 0.0
            for (v in audio.samples) { val a = kotlin.math.abs(v); if (a > peak) peak = a; sumSq += v.toDouble() * v }
            val rms = if (audio.samples.isEmpty()) 0.0 else kotlin.math.sqrt(sumSq / audio.samples.size)
            diagnostic("诊断：第 ${index + 1} 句生成 ${elapsed}ms，样本 ${audio.samples.size}，时长 ${"%.1f".format(audio.samples.size.toDouble() / audio.sampleRate)} 秒，峰值 ${"%.3f".format(peak)}，RMS ${"%.3f".format(rms)}，playState=${track.playState}，$volumeInfo。")
            check(audio.samples.isNotEmpty()) { "第 ${index + 1} 句生成为空" }
            check(peak > 0.001f) { "第 ${index + 1} 句生成为静音，峰值 $peak" }
            val pcm = ShortArray(audio.samples.size) { i ->
                (audio.samples[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            }
            var offset = 0
            while (offset < pcm.size) {
                val written = track.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_BLOCKING)
                check(written > 0) { "音频输出失败 written=$written playState=${track.playState}" }
                offset += written
            }
            diagnostic("诊断：第 ${index + 1} 句已写入音频轨 $offset 样本，播放头 ${track.playbackHeadPosition}，playState=${track.playState}。")
            val rtf = if (audioSec > 0) genMs / 1000.0 / audioSec else 0.0
            status("朗读中 sid=$sid 第 ${index + 1}/${sentences.size} 句。加载 ${loadMs}ms，首句生成 ${firstMs}ms，实时率 ${"%.2f".format(rtf)}，已运行 ${(System.currentTimeMillis() - started) / 1000} 秒，电量 $batteryStart% 到 ${batteryNow()}%。")
        }
        status("朗读完成 sid=$sid。音频约 ${audioSec.toInt()} 秒，生成 ${genMs / 1000} 秒，电量 $batteryStart% 到 ${batteryNow()}%。请语音回报是否换声。")
    } finally {
        track.release()
        tts.release()
    }
}
