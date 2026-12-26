package com.orbit.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale

object LocalTtsValidationState {
    var status by mutableStateOf("尚未诊断。先点诊断引擎和音色")
    var engine by mutableStateOf("引擎未知")
    var voice by mutableStateOf("锁定音色未知")
    var latency by mutableStateOf("首句延迟未记录")
    var voices by mutableStateOf<List<String>>(emptyList())
    var mode by mutableStateOf("音色模式：固定（默认）")
}

internal fun fictionalSentences(): List<String> {
    val paragraph = listOf(
        "这是虚构的本地朗读验证文本，不包含任何真实内容。",
        "清晨的车站有三百二十五名旅客，广播提醒大家在八点四十分前到达第二站台。",
        "小明把编号 A12 的蓝色笔记本放进书包，又检查了手机、耳机和水杯。",
        "天气预报说下午有百分之六十的降雨概率，气温会从二十四度降到十九度。",
        "这段话用来检查停顿、标点、数字和 English words 混排时是否自然。",
        "如果声音清楚稳定，家人能够听懂，就说明离线中文音色具备继续验证的价值。",
        "接下来请锁屏并关屏，继续听十分钟，观察声音是否中断或者跳过句子。",
        "暂停以后再继续时，当前句子会从头朗读，这是系统语音接口的限制。"
    )
    return List(18) { paragraph }.flatten()
}

internal fun offlineChineseVoices(voices: Collection<Voice>): List<Voice> =
    voices.filter {
        it.locale.language == Locale.CHINESE.language && !it.isNetworkConnectionRequired
    }.sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.name })

internal fun selectOfflineChineseVoice(voices: Collection<Voice>): Voice? =
    offlineChineseVoices(voices).firstOrNull()

class LocalTtsValidationActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
        }
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.padding(24.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("本地 TTS 诊断选声", style = MaterialTheme.typography.headlineMedium)
                        Text("只用虚构文本，只选离线中文音色。选定后逐句核对锁定音色，异常立即停止，不会降级到云端。")
                        Text(LocalTtsValidationState.status)
                        Text(LocalTtsValidationState.engine)
                        Text(LocalTtsValidationState.voice)
                        Text(LocalTtsValidationState.latency)
                        Button(onClick = { send(LocalTtsValidationService.ACTION_DIAGNOSE) }, Modifier.fillMaxWidth()) {
                            Text("诊断引擎和离线中文音色")
                        }
                        if (LocalTtsValidationState.voices.isEmpty()) {
                            Text("诊断后这里会列出可选离线中文音色。没有音色时请先在系统设置下载中文语音包。")
                        }
                        LocalTtsValidationState.voices.forEach { name ->
                            OutlinedButton(
                                onClick = { send(LocalTtsValidationService.ACTION_SELECT, name) },
                                Modifier.fillMaxWidth()
                            ) { Text("试听并锁定：$name") }
                        }
                        Text(LocalTtsValidationState.mode)
                        listOf("fixed" to "固定模式（默认，整段同一音色）", "random" to "随机模式（句界随机切换）", "auto" to "自动适配（句界按文本特征切换）").forEach { (value, label) ->
                            OutlinedButton(onClick = { send(LocalTtsValidationService.ACTION_MODE, value) }, Modifier.fillMaxWidth()) { Text(label) }
                        }
                        Button(onClick = { send(LocalTtsValidationService.ACTION_PREVIEW3) }, Modifier.fillMaxWidth()) {
                            Text("同文本试听三轮，排查换声")
                        }
                        Button(onClick = { send(LocalTtsValidationService.ACTION_START) }, Modifier.fillMaxWidth()) {
                            Text("十分钟验收：用锁定音色朗读虚构长文本")
                        }
                        Button(onClick = { send(LocalTtsValidationService.ACTION_PAUSE) }, Modifier.fillMaxWidth()) { Text("暂停") }
                        Button(onClick = { send(LocalTtsValidationService.ACTION_RESUME) }, Modifier.fillMaxWidth()) { Text("继续") }
                        Button(onClick = { send(LocalTtsValidationService.ACTION_STOP) }, Modifier.fillMaxWidth()) { Text("停止") }
                    }
                }
            }
        }
    }

    private fun send(action: String, voiceName: String? = null) {
        val intent = Intent(this, LocalTtsValidationService::class.java).setAction(action)
        if (voiceName != null) intent.putExtra(LocalTtsValidationService.EXTRA_VOICE, voiceName)
        if (action == LocalTtsValidationService.ACTION_DIAGNOSE ||
            action == LocalTtsValidationService.ACTION_SELECT ||
            action == LocalTtsValidationService.ACTION_PREVIEW3 ||
            action == LocalTtsValidationService.ACTION_MODE ||
            action == LocalTtsValidationService.ACTION_START
        ) startForegroundService(intent) else startService(intent)
    }
}

class LocalTtsValidationService : Service(), TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var speaking = false
    private var index = 0
    private var speakStartedAt = 0L
    private var firstLatencyRecorded = false
    private var lockedVoice: Voice? = null
    private var currentVoice: Voice? = null
    private var availableVoices: List<Voice> = emptyList()
    private var mode: String = "fixed"
    private var pendingAction: String? = null
    private var pendingVoice: String? = null
    private lateinit var session: MediaSession
    private val sentences = fictionalSentences()
    private var verifyCount = 0
    private var startedElapsed = 0L
    private val eventReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val label = when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> "锁屏关屏"
                Intent.ACTION_HEADSET_PLUG -> "耳机插拔"
                AudioManager.ACTION_AUDIO_BECOMING_NOISY -> "耳机断开"
                else -> "系统事件"
            }
            if (ready && lockedVoice != null) {
                if (verifyLocked(label)) {
                    updateStatus("$label 后已重新确认锁定音色 ${lockedVoice?.name}，核对 $verifyCount 次")
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        session = MediaSession(this, "LocalTtsValidation").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = resume()
                override fun onPause() = pause()
                override fun onStop() = stopAll()
            })
            isActive = true
        }
        registerReceiver(eventReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_HEADSET_PLUG)
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        })
        startForegroundWithState("正在准备")
        val savedEngine = getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ENGINE, null)
        tts = if (savedEngine.isNullOrBlank()) TextToSpeech(this, this)
        else TextToSpeech(this, this, savedEngine)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (!ready && action != ACTION_PAUSE && action != ACTION_STOP) {
            pendingAction = action
            pendingVoice = intent?.getStringExtra(EXTRA_VOICE)
            updateStatus("正在初始化系统语音")
            return START_NOT_STICKY
        }
        handle(action, intent?.getStringExtra(EXTRA_VOICE))
        return START_NOT_STICKY
    }

    private fun handle(action: String?, voiceName: String?) {
        when (action) {
            ACTION_DIAGNOSE -> updateStatus("诊断完成，请试听并锁定一个离线中文音色")
            ACTION_SELECT -> selectAndPreview(voiceName)
            ACTION_PREVIEW3 -> previewThreeRounds()
            ACTION_MODE -> setMode(voiceName)
            ACTION_START -> startFromBeginning()
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> resume()
            ACTION_STOP -> stopAll()
        }
    }

    override fun onInit(status: Int) {
        val engine = tts ?: return
        val engines = engine.engines.joinToString("、") { "${it.label} (${it.name})" }
        LocalTtsValidationState.engine =
            "默认引擎 ${engine.defaultEngine ?: "未知"}。可用引擎：${engines.ifBlank { "无" }}"
        if (status != TextToSpeech.SUCCESS) {
            fail("系统语音初始化失败，已停止，不会使用云端")
            return
        }
        val voices = offlineChineseVoices(engine.voices.orEmpty())
        availableVoices = voices
        mode = prefsMode()
        LocalTtsValidationState.voices = voices.map { it.name }
        if (voices.isEmpty()) {
            fail("没有离线中文音色，已停止。请先在系统设置下载中文语音包，不会使用云端")
            return
        }
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_VOICE, null)
        val chosen = voices.firstOrNull { it.name == saved }
        if (saved != null && chosen == null) {
            fail("已保存音色 $saved 不存在或需要联网，禁止自动换声，已停止，不会使用云端")
            return
        }
        if (chosen != null && !lockVoice(chosen)) return
        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (!firstLatencyRecorded && utteranceId?.startsWith("local-") == true) {
                    firstLatencyRecorded = true
                    val ms = SystemClock.elapsedRealtime() - speakStartedAt
                    LocalTtsValidationState.latency = "首句延迟约 $ms 毫秒"
                }
            }
            override fun onDone(utteranceId: String?) {
                if (speaking && utteranceId?.startsWith("local-") == true) {
                    index += 1
                    speakCurrent()
                }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) =
                fail("系统语音朗读出错，已停止，不会使用云端")
            override fun onError(utteranceId: String?, errorCode: Int) =
                fail("系统语音朗读出错，错误码 $errorCode，已停止，不会使用云端")
        })
        ready = true
        updateStatus(if (chosen == null) "离线中文音色 ${voices.size} 个。尚未选声，请试听并锁定一个" else "离线中文音色 ${voices.size} 个。当前锁定 ${chosen.name}，可试听切换")
        val action = pendingAction
        val voice = pendingVoice
        pendingAction = null
        pendingVoice = null
        if (action != null && action != ACTION_DIAGNOSE) handle(action, voice)
    }

    private fun prefsMode(): String {
        val saved = getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODE, "fixed") ?: "fixed"
        val valid = if (saved in listOf("fixed", "random", "auto")) saved else "fixed"
        LocalTtsValidationState.mode = "音色模式：" + when (valid) {
            "random" -> "随机（句界切换）"
            "auto" -> "自动适配（句界切换）"
            else -> "固定（默认）"
        }
        return valid
    }

    private fun setMode(value: String?) {
        val valid = if (value in listOf("fixed", "random", "auto")) value!! else "fixed"
        mode = valid
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_MODE, valid).apply()
        prefsMode()
        updateStatus("已保存音色模式 $valid。正在朗读时只在下一句边界生效，不在句中切换")
    }

    private fun voiceForSentence(sentence: String): Voice? {
        val base = lockedVoice ?: return null
        if (availableVoices.isEmpty()) return base
        return when (mode) {
            "random" -> availableVoices.random()
            "auto" -> {
                val needsClear = sentence.any { it.isDigit() } ||
                    sentence.any { it in 'A'..'Z' || it in 'a'..'z' } ||
                    sentence.contains("“") || sentence.contains("「") || sentence.length > 45
                if (needsClear) availableVoices.maxByOrNull { it.quality } ?: base else base
            }
            else -> base
        }
    }

    private fun lockVoice(voice: Voice): Boolean {
        val engine = tts ?: return false
        if (engine.setLanguage(voice.locale) < TextToSpeech.LANG_AVAILABLE) {
            fail("音色 ${voice.name} 的语言不可用，已停止，不会使用云端")
            return false
        }
        if (engine.setVoice(voice) != TextToSpeech.SUCCESS) {
            fail("无法锁定音色 ${voice.name}，已停止，不会使用云端")
            return false
        }
        engine.setSpeechRate(RATE)
        engine.setPitch(PITCH)
        lockedVoice = voice
        currentVoice = voice
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ENGINE, engine.defaultEngine)
            .putString(KEY_VOICE, voice.name)
            .putString(KEY_LOCALE, voice.locale.toLanguageTag())
            .putFloat(KEY_RATE, RATE)
            .putFloat(KEY_PITCH, PITCH)
            .apply()
        LocalTtsValidationState.voice =
            "锁定引擎 ${engine.defaultEngine}，音色 ${voice.name}，语言 ${voice.locale}，语速 $RATE，音调 $PITCH，离线可用，质量 ${voice.quality}"
        return true
    }

    private fun selectAndPreview(voiceName: String?) {
        val engine = tts ?: return
        val voice = offlineChineseVoices(engine.voices.orEmpty()).firstOrNull { it.name == voiceName }
        if (voice == null) {
            fail("所选音色不存在或需要联网，已停止，不会使用云端")
            return
        }
        speaking = false
        engine.stop()
        if (!lockVoice(voice)) return
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_VOICE, voice.name).apply()
        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "preview")
        }
        val result = engine.speak(
            "这是虚构试听文本。当前音色已经锁定，之后每一句都会核对这个音色。",
            TextToSpeech.QUEUE_FLUSH, params, "preview"
        )
        if (result == TextToSpeech.ERROR) {
            fail("试听无法开始，已停止，不会使用云端")
        } else {
            updateStatus("已保存并锁定 ${voice.name}，正在试听")
        }
    }

    private fun verifyLocked(where: String, target: Voice? = null): Boolean {
        val engine = tts ?: return false
        val locked = target ?: lockedVoice ?: run {
            fail("$where 时尚未锁定音色，已停止，不会使用云端")
            return false
        }
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val savedEngine = prefs.getString(KEY_ENGINE, null)
        val savedVoice = prefs.getString(KEY_VOICE, null)
        val savedLocale = prefs.getString(KEY_LOCALE, null)
        if ((mode == "fixed" && savedVoice != locked.name) ||
            (savedEngine != null && savedEngine != engine.defaultEngine)
        ) {
            fail("$where 时保存参数不一致，禁止自动匹配覆盖，已停止，不会使用云端")
            return false
        }
        if (engine.setLanguage(locked.locale) < TextToSpeech.LANG_AVAILABLE ||
            engine.setVoice(locked) != TextToSpeech.SUCCESS ||
            engine.voice?.name != locked.name
        ) {
            fail("$where 时音色核对失败，期望 ${locked.name}，实际 ${engine.voice?.name ?: "未知"}。已停止，不会使用云端")
            return false
        }
        engine.setSpeechRate(prefs.getFloat(KEY_RATE, RATE))
        engine.setPitch(prefs.getFloat(KEY_PITCH, PITCH))
        verifyCount += 1
        return true
    }

    private fun previewThreeRounds() {
        val engine = tts ?: return
        if (!verifyLocked("三轮试听前")) return
        speaking = false
        engine.stop()
        val text = "这是同一段虚构试听文本，编号 A12，时间八点四十分，包含 English words 和标点。"
        repeat(3) { round ->
            if (!verifyLocked("第 ${round + 1} 轮试听前")) return
            val mode = if (round == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val result = engine.speak(text, mode, Bundle(), "preview-${round + 1}")
            if (result == TextToSpeech.ERROR) {
                fail("第 ${round + 1} 轮试听无法开始，已停止，不会使用云端")
                return
            }
        }
        updateStatus("同文本三轮试听已排队，锁定 ${lockedVoice?.name}。请听三轮是否换声")
    }

    private fun startFromBeginning() {
        if (!ready) return
        index = 0
        speaking = true
        firstLatencyRecorded = false
        verifyCount = 0
        startedElapsed = SystemClock.elapsedRealtime()
        speakStartedAt = startedElapsed
        speakCurrent()
    }

    private fun speakCurrent() {
        val engine = tts ?: return
        val locked = lockedVoice
        if (locked == null) {
            fail("尚未锁定音色，已停止，不会使用云端")
            return
        }
        if (index >= sentences.size) {
            speaking = false
            updateStatus("虚构长文本朗读完成，锁定音色 ${locked.name}")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        val sentence = sentences[index]
        val chosen = voiceForSentence(sentence) ?: run {
            fail("尚未锁定音色，已停止，不会使用云端")
            return
        }
        currentVoice = chosen
        if (!verifyLocked("第 ${index + 1} 句边界", chosen)) return
        val minutes = (SystemClock.elapsedRealtime() - startedElapsed) / 60000.0
        val vars = "字数 ${sentence.length}，数字 ${sentence.any { it.isDigit() }}，英文 ${sentence.any { it in 'A'..'Z' || it in 'a'..'z' }}，标点 ${sentence.count { it in "，。；：！？、" }}"
        updateStatus("正在朗读第 ${index + 1} 句，共 ${sentences.size} 句，模式 $mode，本句音色 ${chosen.name}，已核对 $verifyCount 次，已运行 ${"%.1f".format(minutes)} 分钟。触发变量：$vars")
        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "local-$index")
        }
        val result = engine.speak(sentences[index], TextToSpeech.QUEUE_ADD, params, "local-$index")
        if (result == TextToSpeech.ERROR) fail("系统语音无法开始朗读，已停止，不会使用云端")
    }

    private fun pause() {
        if (ready && lockedVoice != null && !verifyLocked("暂停时")) return
        if (!speaking) return
        speaking = false
        tts?.stop()
        updateStatus("已暂停，继续时当前句从头朗读")
    }

    private fun resume() {
        if (!ready || speaking) return
        if (!verifyLocked("继续前")) return
        speaking = true
        speakStartedAt = SystemClock.elapsedRealtime()
        speakCurrent()
    }

    private fun stopAll() {
        speaking = false
        tts?.stop()
        updateStatus("已停止")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun fail(message: String) {
        speaking = false
        updateStatus(message)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun updateStatus(message: String) {
        LocalTtsValidationState.status = message
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(message))
        if (::session.isInitialized) {
            session.setPlaybackState(
                PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP)
                    .setState(if (speaking) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, 0, 1f)
                    .build()
            )
        }
    }

    private fun startForegroundWithState(message: String) {
        val notification = buildNotification(message)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(message: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, LocalTtsValidationActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        fun action(label: String, actionName: String, code: Int): Notification.Action {
            val pending = PendingIntent.getService(
                this, code,
                Intent(this, LocalTtsValidationService::class.java).setAction(actionName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            return Notification.Action.Builder(null, label, pending).build()
        }
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("私密朗读")
            .setContentText(message)
            .setContentIntent(open)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .addAction(action("暂停", ACTION_PAUSE, 1))
            .addAction(action("继续", ACTION_RESUME, 2))
            .addAction(action("停止", ACTION_STOP, 3))
            .build()
    }

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "私密朗读", NotificationManager.IMPORTANCE_LOW)
        channel.lockscreenVisibility = Notification.VISIBILITY_SECRET
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(eventReceiver) }
        tts?.stop()
        tts?.shutdown()
        if (::session.isInitialized) session.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_DIAGNOSE = "com.orbit.voice.LOCAL_TTS_DIAGNOSE"
        const val ACTION_SELECT = "com.orbit.voice.LOCAL_TTS_SELECT"
        const val ACTION_MODE = "com.orbit.voice.LOCAL_TTS_MODE"
        const val ACTION_PREVIEW3 = "com.orbit.voice.LOCAL_TTS_PREVIEW3"
        const val ACTION_START = "com.orbit.voice.LOCAL_TTS_START"
        const val ACTION_PAUSE = "com.orbit.voice.LOCAL_TTS_PAUSE"
        const val ACTION_RESUME = "com.orbit.voice.LOCAL_TTS_RESUME"
        const val ACTION_STOP = "com.orbit.voice.LOCAL_TTS_STOP"
        const val EXTRA_VOICE = "voice_name"
        private const val PREFS = "local_tts_validation"
        private const val KEY_MODE = "voice_mode"
        private const val KEY_ENGINE = "locked_engine_name"
        private const val KEY_VOICE = "locked_voice_name"
        private const val KEY_LOCALE = "locked_locale_tag"
        private const val KEY_RATE = "locked_rate"
        private const val KEY_PITCH = "locked_pitch"
        private const val RATE = 1.0f
        private const val PITCH = 1.0f
        private const val CHANNEL_ID = "private_reading"
        private const val NOTIFICATION_ID = 7101
    }
}
