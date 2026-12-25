package com.orbit.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale

object LocalTtsValidationState {
    var status by mutableStateOf("尚未开始")
    var engine by mutableStateOf("引擎未知")
    var voice by mutableStateOf("音色未知")
    var latency by mutableStateOf("首句延迟未记录")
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

internal fun selectOfflineChineseVoice(voices: Collection<Voice>): Voice? =
    voices.filter { voice ->
        voice.locale.language == Locale.CHINESE.language && !voice.isNetworkConnectionRequired
    }.sortedWith(compareBy<Voice> { it.quality }.reversed()).firstOrNull()

class LocalTtsValidationActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
        }
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text("本地 TTS 验证", style = MaterialTheme.typography.headlineMedium)
                        Text("只朗读虚构文本，只使用离线中文音色。不会联网生成，不会降级到云端。")
                        Text(LocalTtsValidationState.status)
                        Text(LocalTtsValidationState.engine)
                        Text(LocalTtsValidationState.voice)
                        Text(LocalTtsValidationState.latency)
                        Button(onClick = { send(LocalTtsValidationService.ACTION_START) }, Modifier.fillMaxWidth()) {
                            Text("开始朗读虚构长文本")
                        }
                        Button(onClick = { send(LocalTtsValidationService.ACTION_PAUSE) }, Modifier.fillMaxWidth()) {
                            Text("暂停")
                        }
                        Button(onClick = { send(LocalTtsValidationService.ACTION_RESUME) }, Modifier.fillMaxWidth()) {
                            Text("继续")
                        }
                        Button(onClick = { send(LocalTtsValidationService.ACTION_STOP) }, Modifier.fillMaxWidth()) {
                            Text("停止")
                        }
                    }
                }
            }
        }
    }

    private fun send(action: String) {
        val intent = Intent(this, LocalTtsValidationService::class.java).setAction(action)
        if (action == LocalTtsValidationService.ACTION_START) startForegroundService(intent) else startService(intent)
    }
}

class LocalTtsValidationService : Service(), TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var speaking = false
    private var index = 0
    private var speakStartedAt = 0L
    private var firstLatencyRecorded = false
    private lateinit var session: MediaSession
    private val sentences = fictionalSentences()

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
        startForegroundWithState("正在准备")
        tts = TextToSpeech(this, this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> if (ready) startFromBeginning() else updateStatus("正在初始化系统语音")
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> resume()
            ACTION_STOP -> stopAll()
        }
        return START_NOT_STICKY
    }

    override fun onInit(status: Int) {
        val engine = tts ?: return
        LocalTtsValidationState.engine = "引擎 ${engine.defaultEngine ?: "未知"}"
        if (status != TextToSpeech.SUCCESS) {
            fail("系统语音初始化失败，已停止，不会使用云端")
            return
        }
        val voice = selectOfflineChineseVoice(engine.voices.orEmpty())
        if (voice == null) {
            fail("没有离线中文音色，已停止。请先在系统设置下载中文语音包")
            return
        }
        engine.voice = voice
        engine.language = Locale.CHINA
        engine.setSpeechRate(1.0f)
        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        LocalTtsValidationState.voice = "离线中文音色 ${voice.name} ${voice.locale}"
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (!firstLatencyRecorded) {
                    firstLatencyRecorded = true
                    val ms = SystemClock.elapsedRealtime() - speakStartedAt
                    LocalTtsValidationState.latency = "首句延迟约 $ms 毫秒"
                }
            }
            override fun onDone(utteranceId: String?) {
                if (speaking) {
                    index += 1
                    speakCurrent()
                }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = fail("系统语音朗读出错，已停止，不会使用云端")
            override fun onError(utteranceId: String?, errorCode: Int) =
                fail("系统语音朗读出错，错误码 $errorCode，已停止，不会使用云端")
        })
        ready = true
        updateStatus("离线中文音色就绪")
        startFromBeginning()
    }

    private fun startFromBeginning() {
        if (!ready) return
        index = 0
        speaking = true
        firstLatencyRecorded = false
        speakStartedAt = SystemClock.elapsedRealtime()
        speakCurrent()
    }

    private fun speakCurrent() {
        if (index >= sentences.size) {
            speaking = false
            updateStatus("虚构长文本朗读完成")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        updateStatus("正在朗读第 ${index + 1} 句，共 ${sentences.size} 句")
        val params = Bundle().apply { putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "local-$index") }
        val result = tts?.speak(sentences[index], TextToSpeech.QUEUE_FLUSH, params, "local-$index")
        if (result == TextToSpeech.ERROR) fail("系统语音无法开始朗读，已停止，不会使用云端")
    }

    private fun pause() {
        if (!speaking) return
        speaking = false
        tts?.stop()
        updateStatus("已暂停，继续时当前句从头朗读")
    }

    private fun resume() {
        if (!ready || speaking) return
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
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP)
                .setState(if (speaking) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, 0, 1f)
                .build()
        )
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
        tts?.stop()
        tts?.shutdown()
        session.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.orbit.voice.LOCAL_TTS_START"
        const val ACTION_PAUSE = "com.orbit.voice.LOCAL_TTS_PAUSE"
        const val ACTION_RESUME = "com.orbit.voice.LOCAL_TTS_RESUME"
        const val ACTION_STOP = "com.orbit.voice.LOCAL_TTS_STOP"
        private const val CHANNEL_ID = "private_reading"
        private const val NOTIFICATION_ID = 7101
    }
}
