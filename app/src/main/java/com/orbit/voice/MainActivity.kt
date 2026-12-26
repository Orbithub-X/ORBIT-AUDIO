package com.orbit.voice

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.ComponentName
import android.content.ClipboardManager
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.spring
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    private val openPlayerRequest = androidx.compose.runtime.mutableStateOf(0)
    private val sharedImportRequest = androidx.compose.runtime.mutableStateOf<Pair<Int, String>?>(null)
    private var sharedImportCount = 0
    private val clipboardCheckRequest = androidx.compose.runtime.mutableStateOf(0)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.getBooleanExtra("open_player", false) == true) openPlayerRequest.value++
        handleSharedIntent(intent)
        setContent { OrbitVoiceApp(openPlayerRequest.value, sharedImportRequest.value, clipboardCheckRequest.value) }
    }
    override fun onResume() {
        super.onResume()
        clipboardCheckRequest.value++
    }
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("open_player", false)) openPlayerRequest.value++
        handleSharedIntent(intent)
    }
    private fun handleSharedIntent(intent: android.content.Intent?) {
        if (intent?.action != android.content.Intent.ACTION_SEND) return
        if (!ShareImport.isSupportedTextType(intent.type)) return
        val merged = ShareImport.mergeSharedText(
            intent.getStringExtra(android.content.Intent.EXTRA_SUBJECT),
            intent.getCharSequenceExtra(android.content.Intent.EXTRA_TEXT)?.toString()
        ) ?: return
        sharedImportCount++
        sharedImportRequest.value = sharedImportCount to merged
    }
}

private enum class OrbitScreen { GENERATE, LIBRARY, DETAIL, SETTINGS }

@Composable
private fun OrbitVoiceApp(openPlayerRequest: Int = 0, sharedImportRequest: Pair<Int, String>? = null, clipboardCheckRequest: Int = 0) {
    val context = LocalContext.current
    val app = remember { context.applicationContext as OrbitVoiceApplication }
    val prefs = remember { context.getSharedPreferences("orbit_voice", Context.MODE_PRIVATE) }
    val credentialStore = remember(context) { SecureCredentialStore(context) }
    val sensitiveStore = remember(context) { SensitiveArticleStore(context) }
    var sensitiveIds by remember { mutableStateOf(sensitiveStore.sensitiveIds()) }
    var newArticleSensitive by remember { mutableStateOf(false) }
    val audioRepository = remember(app) { app.audioRepository }
    val audioItems by audioRepository.observeItems().collectAsState(initial = emptyList())
    var librarySearchQuery by remember { mutableStateOf("") }
    var debouncedLibrarySearch by remember { mutableStateOf("") }
    LaunchedEffect(librarySearchQuery) {
        val normalized = LibrarySearchRules.normalize(librarySearchQuery)
        if (normalized.isEmpty()) {
            debouncedLibrarySearch = ""
        } else {
            delay(250)
            debouncedLibrarySearch = normalized
        }
    }
    val libraryItems by produceState(initialValue = audioItems, debouncedLibrarySearch) {
        audioRepository.observeSearchItems(debouncedLibrarySearch).collect { value = it }
    }

    var themeMode by remember { mutableStateOf(ThemeMode.fromStored(prefs.getString("theme_mode", null))) }
    var defaultPlaybackSpeed by remember {
        mutableStateOf(GeneralSettingsRules.normalizeDefaultSpeed(prefs.getFloat("default_playback_speed", 1.0f)))
    }
    var clipboardPromptEnabled by remember { mutableStateOf(prefs.getBoolean("clipboard_prompt_enabled", true)) }
    var screen by remember { mutableStateOf(OrbitScreen.GENERATE) }
    // Each tab keeps its own scroll position across switches and detail visits.
    val generateScrollState = rememberScrollState()
    val libraryScrollState = rememberScrollState()
    val detailScrollState = rememberScrollState()
    val settingsScrollState = rememberScrollState()
    val currentScrollState = when (screen) {
        OrbitScreen.GENERATE -> generateScrollState
        OrbitScreen.LIBRARY -> libraryScrollState
        OrbitScreen.DETAIL -> detailScrollState
        OrbitScreen.SETTINGS -> settingsScrollState
    }
    var playerOpen by remember { mutableStateOf(false) }
    var playerComposed by remember { mutableStateOf(false) }
    var handledOpenPlayerRequest by remember { mutableStateOf(0) }
    val playerProgress = remember { Animatable(0f) }
    // Compose the player in the same frame the open is requested so the
    // slide starts from below instead of flashing one frame late.
    fun openPlayer() {
        playerComposed = true
        playerOpen = true
    }
    fun closePlayer() { playerOpen = false }
    LaunchedEffect(playerOpen) {
        if (playerOpen) {
            playerProgress.animateTo(1f, spring(dampingRatio = 0.9f, stiffness = 260f))
        } else if (playerComposed) {
            playerProgress.animateTo(0f, spring(dampingRatio = 0.95f, stiffness = 320f))
            // A reopen during the close animation keeps the player composed.
            if (!playerOpen) playerComposed = false
        }
    }
    val backAction = NavigationRules.backAction(
        playerOpen = playerOpen,
        playerComposed = playerComposed,
        screen = screen.name
    )
    BackHandler(enabled = backAction != null) {
        when (backAction) {
            NavigationRules.BackAction.CLOSE_PLAYER -> closePlayer()
            NavigationRules.BackAction.DETAIL_TO_LIBRARY -> screen = OrbitScreen.LIBRARY
            NavigationRules.BackAction.TAB_TO_GENERATE -> screen = OrbitScreen.GENERATE
            null -> Unit
        }
    }
    var selectedItemId by remember { mutableStateOf<String?>(null) }
    val selectedSegmentsFlow = remember(selectedItemId) {
        audioRepository.observeSegments(selectedItemId.orEmpty())
    }
    val selectedSegments by selectedSegmentsFlow.collectAsState(initial = emptyList())
    val selectedItem = audioItems.firstOrNull { it.id == selectedItemId }

    var serverUrl by remember { mutableStateOf(prefs.getString("server", "") ?: "") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var showClearConfirmation by remember { mutableStateOf(false) }
    var article by remember { mutableStateOf("") }
    var pendingSharedText by remember { mutableStateOf<String?>(null) }
    var pendingImportedText by remember { mutableStateOf<String?>(null) }
    var fileImportBusy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("正在读取本地配置…") }
    fun setArticleSensitive(articleId: String, sensitive: Boolean) {
        sensitiveIds = sensitiveStore.setSensitive(articleId, sensitive)
        status = if (sensitive) {
            "已标记为敏感：云端生成、云端标题和重试已拦截，通知只显示私密朗读"
        } else {
            "已取消敏感标记：这篇恢复普通文章，云端功能重新可用"
        }
    }
    LaunchedEffect(sharedImportRequest?.first) {
        val shared = sharedImportRequest?.second ?: return@LaunchedEffect
        screen = OrbitScreen.GENERATE
        if (article.isBlank()) {
            article = shared
            status = "已填入分享内容，确认后点开始生成"
        } else if (article.trim() != shared.trim()) {
            pendingSharedText = shared
        }
    }
    var clipboardCandidate by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(clipboardCheckRequest, screen, clipboardPromptEnabled) {
        if (!clipboardPromptEnabled) {
            clipboardCandidate = null
            return@LaunchedEffect
        }
        if (screen != OrbitScreen.GENERATE || pendingSharedText != null) return@LaunchedEffect
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val raw = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(context)?.toString()
        val candidate = ClipboardPrompt.candidate(raw)
        clipboardCandidate = candidate?.takeIf {
            ClipboardPrompt.shouldPrompt(it, article, prefs.getString("clipboard_handled", null))
        }
    }
    var targetMinutes by remember { mutableStateOf(GeneralSettingsRules.normalizeTargetMinutes(prefs.getInt("target_minutes", 5))) }
    var showAdvancedGeneration by remember { mutableStateOf(false) }
    var playbackStatus by remember { mutableStateOf("") }
    val operationController = remember(app) { AudioOperationController(app.operationCoordinator) }
    val busy by operationController.busy.collectAsState()
    val generationPaused by operationController.paused.collectAsState()
    val operationStatus by operationController.status.collectAsState()
    val operationProgress by operationController.progress.collectAsState()
    val operationTotalProgress by operationController.totalProgress.collectAsState()
    val activeContentId by operationController.contentId.collectAsState()
    var authenticated by remember { mutableStateOf(false) }
    var notificationPermissionGranted by remember {
        mutableStateOf(
            NotificationPermissionRules.ordinaryNotificationsAllowed(
                Build.VERSION.SDK_INT,
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            )
        )
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationPermissionGranted = granted
        status = if (granted) "通知权限已开启" else "普通通知权限未获授权；媒体会话通知仍由系统按媒体会话规则处理"
    }
    val playbackController = remember(context, audioRepository) {
        PlaybackController(context, PlaybackQueueFactory(audioRepository, sensitiveStore::isSensitive))
    }
    val mediaController by playbackController.mediaController.collectAsState()
    val playbackSnapshot by playbackController.playbackState.collectAsState()
    // Notification tap: open the player once the current media is known, so
    // a tap with nothing loaded never shows a blank player, and later
    // segment changes never reopen a player the user already closed. The
    // underlying screen is untouched, so closing returns to the origin page.
    LaunchedEffect(openPlayerRequest, playbackSnapshot.mediaId) {
        if (openPlayerRequest > 0 && openPlayerRequest != handledOpenPlayerRequest &&
            playbackSnapshot.mediaId != null
        ) {
            handledOpenPlayerRequest = openPlayerRequest
            openPlayer()
        }
    }
    // Full player subtitle follows the playing article, not whichever
    // article detail happens to be selected underneath.
    val playingArticleIdForPlayer = PlaybackStateRules.articleIdFromMediaId(playbackSnapshot.mediaId)
    val playingSegmentsFlow = remember(playingArticleIdForPlayer) {
        audioRepository.observeSegments(playingArticleIdForPlayer.orEmpty())
    }
    val playingSegments by playingSegmentsFlow.collectAsState(initial = emptyList())
    val sleepTimerState by SleepTimer.state.collectAsState()
    var sleepTimerDialogOpen by remember { mutableStateOf(false) }
    var speedMenuExpanded by remember { mutableStateOf(false) }
    var continueProgress by remember { mutableStateOf<RestorablePlaybackProgress?>(null) }
    var deleteTarget by remember { mutableStateOf<AudioItemEntity?>(null) }
    var editSegment by remember { mutableStateOf<AudioSegmentEntity?>(null) }
    var editSegmentText by remember { mutableStateOf("") }
    var editTitleSegment by remember { mutableStateOf<AudioSegmentEntity?>(null) }
    var editTitleText by remember { mutableStateOf("") }
    var editSummaryText by remember { mutableStateOf("") }
    var cloudTitlesEnabled by remember {
        mutableStateOf(prefs.getBoolean("cloud_segment_titles", false))
    }
    val scope = rememberCoroutineScope()
    var transferBusy by remember { mutableStateOf(false) }
    var wholeExportBusy by remember { mutableStateOf(false) }
    var pendingWholeExport by remember { mutableStateOf<WholeArticleExportPlan?>(null) }
    fun runWholeExport(plan: WholeArticleExportPlan) {
        if (wholeExportBusy) return
        wholeExportBusy = true
        status = "正在合并导出整篇 MP3…"
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    WholeArticleExporter.export(context, plan, System.currentTimeMillis())
                }
                status = "整篇已导出到手机 Downloads/ORBIT-AUDIO：${result.displayName}" +
                    "（${plan.files.size} 段合并，时长 ${formatDuration(result.durationMs)}，已验证可播放）"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = WholeArticleExportRules.failureText(error)
            } finally {
                wholeExportBusy = false
            }
        }
    }
    val dataTransferManager = remember(context) { DataTransferManager(context) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        transferBusy = true
        status = "正在导出数据包…"
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri)
                        ?: throw IOException("无法打开所选导出位置")
                    output.use { dataTransferManager.exportTo(it) }
                }
                status = if (result.missingFileCount > 0) {
                    "导出完成：${result.itemCount} 篇文章，${result.segmentFileCount} 个 MP3。另有 ${result.missingFileCount} 个已完成分段文件缺失，已在数据包中标记。"
                } else {
                    "导出完成：${result.itemCount} 篇文章，${result.segmentFileCount} 个 MP3。"
                }
            } catch (error: Exception) {
                status = "导出失败：${error.message ?: "未知错误"}"
            } finally {
                transferBusy = false
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        transferBusy = true
        status = "正在校验并导入数据包…"
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw IOException("无法打开所选数据包")
                    input.use { dataTransferManager.importFrom(it) }
                }
                status = if (result.duplicateCount > 0) {
                    "导入完成：新增 ${result.itemCount} 篇文章和 ${result.segmentFileCount} 个 MP3。其中 ${result.duplicateCount} 篇与现有文章同源，已生成导入副本，没有覆盖原数据。"
                } else {
                    "导入完成：新增 ${result.itemCount} 篇文章和 ${result.segmentFileCount} 个 MP3。"
                }
                screen = OrbitScreen.LIBRARY
            } catch (error: Exception) {
                status = "导入失败，现有数据未被修改：${error.message ?: "未知错误"}"
            } finally {
                transferBusy = false
            }
        }
    }
    val fileImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        fileImportBusy = true
        status = "正在读取文件…"
        scope.launch {
            try {
                val imported = withContext(Dispatchers.IO) {
                    var name: String? = null
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) name = cursor.getString(0)
                    }
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw IOException("无法打开所选文件")
                    val bytes = input.use { it.readBytes() }
                    FileImport.parse(name, bytes)
                }
                screen = OrbitScreen.GENERATE
                if (article.isBlank()) {
                    article = imported.text
                    status = "已导入「${imported.title}」，确认后点开始生成"
                } else if (article.trim() != imported.text.trim()) {
                    pendingImportedText = imported.text
                }
            } catch (error: Exception) {
                status = "导入失败：${error.message ?: "无法读取这个文件"}"
            } finally {
                fileImportBusy = false
            }
        }
    }
    LaunchedEffect(mediaController) {
        if (mediaController != null) playbackController.setPlaybackSpeed(defaultPlaybackSpeed)
    }
    DisposableEffect(playbackController) {
        playbackController.connect()
        onDispose { playbackController.disconnect() }
    }

    // Restore the most recent valid position, but never resume audio automatically.
    LaunchedEffect(playbackController) {
        val progressStore = PlaybackProgressStore(AudioDatabase.getInstance(context), audioRepository)
        val saved = withContext(Dispatchers.IO) { progressStore.getMostRecentRestorable() }
        val connected = playbackController.mediaController.first { it != null }
            ?: return@LaunchedEffect
        val activeMediaId = connected.currentMediaItem?.mediaId
        if (activeMediaId != null) {
            // A surviving MediaSessionService may still be playing. Never replace
            // its live queue with a stale Room checkpoint during Activity recreation.
            PlaybackStateRules.articleIdFromMediaId(activeMediaId)?.let { activeArticleId ->
                selectedItemId = activeArticleId
                if (sharedImportRequest == null) screen = OrbitScreen.DETAIL
            }
        } else if (saved != null && playbackController.restore(saved)) {
            selectedItemId = saved.article.id
            if (sharedImportRequest == null) screen = OrbitScreen.DETAIL
            status = "已恢复上次播放位置，点击继续即可播放"
        }
    }

    // Coalesced startup recovery uses the same process-wide gate as writes and deletes.
    LaunchedEffect(audioRepository, operationController) {
        operationController.requestReconcile {
            withContext(Dispatchers.IO) { audioRepository.reconcile() }
        }?.invokeOnCompletion { error ->
            if (error != null && error !is CancellationException) operationController.updateStatus("音频库检查未能完成：${error.message}")
        }
    }
    LaunchedEffect(screen, audioItems) {
        if (screen == OrbitScreen.LIBRARY) {
            val store = PlaybackProgressStore(AudioDatabase.getInstance(context), audioRepository)
            continueProgress = withContext(Dispatchers.IO) { store.getMostRecentRestorable() }
        }
    }
    LaunchedEffect(activeContentId) {
        activeContentId?.let { selectedItemId = it; screen = OrbitScreen.DETAIL }
    }

    // P0-1: restore the Keystore-protected credentials and validate without deleting them on transient errors.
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
                    runCatching { WorkerApiClient.authenticate(serverUrl, password) }.getOrElse { AuthResult.NetworkError }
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

    suspend fun generateBytesWithRetry(itemId: String, segmentIndex: Int, text: String, depth: Int = 0): ByteArray {
        if (depth == 0) {
            val pieces = TextSegmenter.splitForRequest(text)
            if (pieces.size > 1) {
                val combined = java.io.ByteArrayOutputStream()
                for ((pieceIndex, piece) in pieces.withIndex()) {
                    operationController.updateStatus("正在生成第 $segmentIndex 段（内部小块 ${pieceIndex + 1}/${pieces.size}）…")
                    combined.write(generateBytesWithRetry(itemId, segmentIndex, piece, depth + 1))
                }
                return combined.toByteArray()
            }
        }
        var lastError: Exception? = null
        for (attempt in 1..GenerationRetryRules.MAX_ATTEMPTS) {
            if (operationController.paused.value) {
                operationController.updateStatus("已暂停。点继续后只生成未完成分段")
            }
            operationController.awaitIfPaused()
            // Re-check before every cloud attempt, including retries and
            // split pieces, so marking an article sensitive mid batch
            // stops any further text from leaving the device.
            if (sensitiveStore.isSensitive(itemId)) {
                throw IllegalStateException(SensitiveArticleRules.CLOUD_BLOCKED_MESSAGE)
            }
            try {
                return withContext(Dispatchers.IO) {
                    WorkerApiClient.requestTts(serverUrl, password, text)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                lastError = error
                val transient = when (error) {
                    is WorkerApiClient.TtsRequestException ->
                        if (error.errorCode != null) BatchFailureRules.shouldRetry(error.errorCode)
                        else GenerationRetryRules.isTransientHttp(error.statusCode)
                    is IOException -> true
                    else -> false
                }
                val rateLimited = error is WorkerApiClient.TtsRequestException &&
                    (error.statusCode == 429 || error.errorCode == "RATE_LIMITED")
                val rateWait = if (rateLimited) {
                    GenerationRetryRules.rateLimitWaitSeconds(
                        (error as WorkerApiClient.TtsRequestException).retryAfterSeconds
                    )
                } else null
                if (rateLimited && rateWait == null) {
                    break
                }
                if (transient && attempt < GenerationRetryRules.MAX_ATTEMPTS) {
                    val waitMs = if (rateWait != null) rateWait * 1000L
                        else GenerationRetryRules.delayMs(attempt, (0..1000).random().toLong())
                    operationController.updateStatus(
                        "第 $segmentIndex 段暂时失败，约 ${waitMs / 1000} 秒后自动重试（${attempt + 1}/${GenerationRetryRules.MAX_ATTEMPTS}），可暂停或取消"
                    )
                    delay(waitMs)
                } else {
                    break
                }
            }
        }
        // Long segments fail more often on the upstream free model. Instead of
        // giving up, split the text into smaller pieces, generate each piece,
        // and concatenate the MP3 frames into one segment file.
        val splitAllowed = GenerationRetryRules.shouldSplitForError(
            (lastError as? WorkerApiClient.TtsRequestException)?.errorCode,
            lastError is IOException && lastError !is WorkerApiClient.TtsRequestException
        )
        if (splitAllowed && GenerationRetryRules.shouldSplitOnFailure(text.length, depth)) {
            val pieces = TextSegmenter.splitText(
                text,
                GenerationRetryRules.splitTargetLength(text.length)
            )
            if (pieces.size > 1) {
                operationController.updateStatus(
                    "第 $segmentIndex 段较长生成失败，正在拆成 ${pieces.size} 小段自动重试…"
                )
                val combined = java.io.ByteArrayOutputStream()
                for (piece in pieces) {
                    combined.write(generateBytesWithRetry(itemId, segmentIndex, piece, depth + 1))
                }
                return combined.toByteArray()
            }
        }
        throw lastError ?: IOException("生成失败，请稍后重试")
    }

    var lastSegmentErrorCode: String? = null

    suspend fun generateSegmentWithRetry(itemId: String, segmentIndex: Int, text: String): Boolean {
        if (sensitiveStore.isSensitive(itemId)) {
            lastSegmentErrorCode = SensitiveArticleRules.CLOUD_BLOCKED_CODE
            operationController.updateStatus(SensitiveArticleRules.CLOUD_BLOCKED_MESSAGE)
            return false
        }
        return try {
            withContext(Dispatchers.IO) {
                audioRepository.recordSegmentAttempt(itemId, segmentIndex)
            }
            val bytes = generateBytesWithRetry(itemId, segmentIndex, text)
            withContext(Dispatchers.IO) {
                audioRepository.saveSegment(itemId, segmentIndex, bytes)
            }
            lastSegmentErrorCode = null
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (sensitiveStore.isSensitive(itemId)) {
                lastSegmentErrorCode = SensitiveArticleRules.CLOUD_BLOCKED_CODE
                operationController.updateStatus(SensitiveArticleRules.CLOUD_BLOCKED_MESSAGE)
                return false
            }
            lastSegmentErrorCode = (error as? WorkerApiClient.TtsRequestException)?.errorCode
            withContext(Dispatchers.IO) {
                audioRepository.markSegmentFailed(
                    itemId,
                    segmentIndex,
                    error.message ?: "生成失败，请稍后重试"
                )
            }
            false
        }
    }

    fun requestCloudTitles(itemId: String, segments: List<Pair<Int, String>>, announce: Boolean) {
        if (sensitiveStore.isSensitive(itemId)) {
            if (announce) status = SensitiveArticleRules.CLOUD_BLOCKED_MESSAGE
            return
        }
        if (!SegmentTitles.shouldRequestCloudTitles(cloudTitlesEnabled, authenticated)) {
            if (announce) {
                status = if (!cloudTitlesEnabled) {
                    "云端智能标题未开启，当前只用本地标题。可在设置中开启"
                } else {
                    "请先验证语音服务，再生成智能标题"
                }
            }
            return
        }
        scope.launch {
            try {
                if (sensitiveStore.isSensitive(itemId)) {
                    if (announce) status = SensitiveArticleRules.CLOUD_BLOCKED_MESSAGE
                    return@launch
                }
                val titles = withContext(Dispatchers.IO) {
                    WorkerApiClient.requestSegmentTitles(serverUrl, password, segments)
                }
                withContext(Dispatchers.IO) {
                    audioRepository.applyCloudTitles(itemId, titles)
                }
                if (announce) status = "智能标题已更新，手动改过的标题没有被覆盖"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (announce) {
                    status = "智能标题生成失败，已保留本地标题，不影响音频：${error.message ?: "请稍后重试"}"
                }
            }
        }
    }

    val storageSummary by produceState(initialValue = "正在计算…", screen, audioItems.size) {
        if (screen != OrbitScreen.SETTINGS) return@produceState
        value = withContext(Dispatchers.IO) {
            val audioRoot = File(context.filesDir, "audio")
            val files = if (audioRoot.isDirectory) {
                audioRoot.walkTopDown().filter { it.isFile && it.name.endsWith(".mp3", ignoreCase = true) }.toList()
            } else emptyList()
            val bytes = files.sumOf { it.length() }
            "${GeneralSettingsRules.formatBytes(bytes)} · ${files.size} 个音频文件"
        }
    }
    val appVersion = remember(context) {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
            "${info.versionName ?: "未知版本"}（$code）"
        }.getOrDefault("未知版本")
    }

    OrbitTheme(darkTheme = themeMode.isDark(isSystemInDarkTheme())) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                Column {
                    AnimatedVisibility(
                        visible = NavigationRules.showMiniPlayer(
                            hasMedia = playbackSnapshot.mediaId != null,
                            screen = screen.name,
                            playerOpen = playerOpen,
                            playerComposed = playerComposed
                        ),
                        enter = expandVertically(spring(dampingRatio = 0.9f, stiffness = 300f)) + fadeIn(),
                        exit = shrinkVertically(spring(dampingRatio = 0.95f, stiffness = 320f)) + fadeOut()
                    ) {
                        val playingArticleId = PlaybackStateRules.articleIdFromMediaId(playbackSnapshot.mediaId)
                        MiniPlayerBar(
                            title = audioItems.firstOrNull { it.id == playingArticleId }?.title ?: "正在播放",
                            isPlaying = playbackSnapshot.isPlaying,
                            onToggle = {
                                if (playbackSnapshot.isPlaying) playbackController.pause() else {
                                    if (playbackSnapshot.playbackState == Player.STATE_ENDED) playbackController.seekTo(0L)
                                    playbackController.play()
                                }
                            },
                            onOpen = { openPlayer() },
                            onSeekBack = { playbackController.seekBy(-15_000L) },
                            onSeekForward = { playbackController.seekBy(15_000L) },
                            sleepTimerLabel = sleepTimerState.label(),
                            sleepTimerActive = sleepTimerState.isActive,
                            onSleepTimer = { sleepTimerDialogOpen = true }
                        )
                    }
                    HorizontalDivider(thickness = OrbitSpacing.divider, color = MaterialTheme.colorScheme.outlineVariant)
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        NavigationBarItem(
                            selected = screen == OrbitScreen.GENERATE,
                            onClick = { screen = OrbitScreen.GENERATE },
                            icon = { Box((if (screen == OrbitScreen.GENERATE) Modifier.background(selectedGradient(), MaterialTheme.shapes.extraLarge).border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.extraLarge) else Modifier).padding(horizontal = 16.dp, vertical = 4.dp)) { Icon(Icons.Filled.MenuBook, contentDescription = "朗读") } },
                            label = { Text("朗读") },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                indicatorColor = Color.Transparent,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                        NavigationBarItem(
                            selected = screen == OrbitScreen.LIBRARY || screen == OrbitScreen.DETAIL,
                            onClick = { screen = OrbitScreen.LIBRARY },
                            icon = { Box((if (screen == OrbitScreen.LIBRARY || screen == OrbitScreen.DETAIL) Modifier.background(selectedGradient(), MaterialTheme.shapes.extraLarge).border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.extraLarge) else Modifier).padding(horizontal = 16.dp, vertical = 4.dp)) { Icon(Icons.Filled.LibraryMusic, contentDescription = "音频库") } },
                            label = { Text("音频库") },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                indicatorColor = Color.Transparent,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                        NavigationBarItem(
                            selected = screen == OrbitScreen.SETTINGS,
                            onClick = { screen = OrbitScreen.SETTINGS },
                            icon = { Box((if (screen == OrbitScreen.SETTINGS) Modifier.background(selectedGradient(), MaterialTheme.shapes.extraLarge).border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.extraLarge) else Modifier).padding(horizontal = 16.dp, vertical = 4.dp)) { Icon(Icons.Filled.Settings, contentDescription = "设置") } },
                            label = { Text("设置") },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                indicatorColor = Color.Transparent,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                    }
                }
            }
        ) { innerPadding ->
        run {
            val pageAlpha = remember { Animatable(1f) }
            val pageOffset = remember { Animatable(0f) }
            LaunchedEffect(screen) {
                pageAlpha.snapTo(0.85f); pageOffset.snapTo(12f)
                launch { pageAlpha.animateTo(1f, spring(dampingRatio = 0.9f, stiffness = 220f)) }
                pageOffset.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 200f))
            }
            Column(
            Modifier.fillMaxSize().padding(innerPadding).graphicsLayer { alpha = pageAlpha.value; translationY = pageOffset.value }.verticalScroll(currentScrollState).padding(horizontal = OrbitSpacing.page, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (playbackSnapshot.mediaId != null) {
                    SmallPlaybackStatusIcon(isPlaying = playbackSnapshot.isPlaying, label = "播放页", onClick = { openPlayer() })
                }
                when (screen) {
                    OrbitScreen.GENERATE -> Column {
                        Text("朗读", style = MaterialTheme.typography.headlineMedium)
                        Text("把长文章变成自己的本地音频", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OrbitScreen.LIBRARY -> Text("音频库", style = MaterialTheme.typography.headlineMedium)
                    OrbitScreen.SETTINGS -> Text("设置", style = MaterialTheme.typography.headlineMedium)
                    OrbitScreen.DETAIL -> TextButton(onClick = { screen = OrbitScreen.LIBRARY }) { Text("返回音频库") }
                }
            }

            when (screen) {
                OrbitScreen.GENERATE -> {
                    if (!authenticated) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("语音服务尚未验证", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = { screen = OrbitScreen.SETTINGS }) { Text("去设置") }
                        }
                        HorizontalDivider(thickness = OrbitSpacing.divider, color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    clipboardCandidate?.let { candidate ->
                        Box(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surface).border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large).padding(OrbitSpacing.card)) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("检测到剪贴板长文本，约 ${candidate.length} 字", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                                Text("只在本机读取，不会自动上传。点填入后才会进入朗读页，也不会自动生成。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = {
                                        article = if (article.isBlank()) candidate else ShareImport.appendSharedText(article, candidate)
                                        prefs.edit().putString("clipboard_handled", ClipboardPrompt.fingerprint(candidate)).apply()
                                        clipboardCandidate = null
                                        status = "已填入剪贴板内容，确认后点开始生成"
                                    }) { Text(if (article.isBlank()) "一键填入" else "追加到当前输入") }
                                    TextButton(onClick = {
                                        prefs.edit().putString("clipboard_handled", ClipboardPrompt.fingerprint(candidate)).apply()
                                        clipboardCandidate = null
                                    }) { Text("忽略") }
                                }
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = { fileImportLauncher.launch(arrayOf("*/*")) },
                        enabled = !fileImportBusy && !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (fileImportBusy) "正在读取文件…" else "导入 txt / md 文件") }
                    OutlinedTextField(
                        value = article,
                        onValueChange = { article = it },
                        label = { Text("粘贴需要朗读的文章") },
                        modifier = Modifier.fillMaxWidth().height(260.dp),
                        minLines = 8,
                        shape = MaterialTheme.shapes.large,
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedContainerColor = MaterialTheme.colorScheme.surface, disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant, focusedTextColor = MaterialTheme.colorScheme.onSurface, unfocusedTextColor = MaterialTheme.colorScheme.onSurface, disabledTextColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f), cursorColor = MaterialTheme.colorScheme.primary, focusedBorderColor = MaterialTheme.colorScheme.primary, unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant, disabledBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), focusedLabelColor = MaterialTheme.colorScheme.primary, unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant, disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f), focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant, unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant, disabledPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f))
                    )
                    val estimatedSegments = remember(article, targetMinutes) {
                        if (article.isBlank()) 0 else TextSegmenter.splitForPlayback(article, targetMinutes).size
                    }
                    Text(
                        PagePresentationRules.articleStats(article.trim().length, estimatedSegments, targetMinutes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("敏感文章（仅本地）", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "开启后只保存到本机，不发送云端生成和智能标题。本地朗读接入前暂不能生成音频。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = newArticleSensitive,
                            onCheckedChange = { newArticleSensitive = it },
                            enabled = !busy
                        )
                    }
                    TextButton(
                        onClick = { showAdvancedGeneration = !showAdvancedGeneration },
                        modifier = Modifier.heightIn(min = OrbitSpacing.minTouchTarget)
                    ) {
                        Text(if (showAdvancedGeneration) "收起高级设置" else "高级设置")
                        Icon(
                            imageVector = if (showAdvancedGeneration) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = if (showAdvancedGeneration) "收起" else "展开"
                        )
                    }
                    AnimatedVisibility(
                        visible = showAdvancedGeneration,
                        enter = expandVertically(spring(dampingRatio = 0.9f, stiffness = 300f)) + fadeIn(),
                        exit = shrinkVertically(spring(dampingRatio = 0.95f, stiffness = 320f)) + fadeOut()
                    ) {
                      Column(verticalArrangement = Arrangement.spacedBy(OrbitSpacing.compact)) {
                        Text("每段目标时长", style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(3, 5, 8).forEach { minutes ->
                                FilterChip(
                                    selected = targetMinutes == minutes,
                                    onClick = { targetMinutes = minutes; prefs.edit().putInt("target_minutes", minutes).apply() },
                                    label = { Text("约 $minutes 分钟") },
                                    colors = FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surface, labelColor = MaterialTheme.colorScheme.onSurfaceVariant, selectedContainerColor = MaterialTheme.colorScheme.primaryContainer, selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer, disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant, disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f), disabledSelectedContainerColor = MaterialTheme.colorScheme.surfaceVariant),
                                    border = FilterChipDefaults.filterChipBorder(enabled = true, selected = targetMinutes == minutes, borderColor = MaterialTheme.colorScheme.outlineVariant, selectedBorderColor = MaterialTheme.colorScheme.primary, disabledBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), disabledSelectedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                                )
                            }
                        }
                        Text("按段落和句子自然分段，内部请求自动控制在安全长度。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                      }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GradientPrimaryButton(modifier = Modifier.weight(1f),
                            enabled = !busy,
                            highlighted = article.isNotBlank() && !busy,
                            onClick = {
                                if (article.isBlank()) {
                                    status = "先粘贴文章，再点开始生成"
                                    return@GradientPrimaryButton
                                }
                                if (!newArticleSensitive && !authenticated) {
                                    status = "请先在设置页验证语音服务"
                                    screen = OrbitScreen.SETTINGS
                                    return@GradientPrimaryButton
                                }
                                val chunks = TextSegmenter.splitForPlayback(article, targetMinutes)
                                if (chunks.isEmpty()) {
                                    status = "没有可朗读的文本"
                                    return@GradientPrimaryButton
                                }
                                val title = article.lineSequence().map { it.trim() }
                                    .firstOrNull { it.isNotEmpty() }?.take(60) ?: "未命名朗读"
                                if (newArticleSensitive) {
                                    operationController.updateStatus("正在保存到本机…")
                                    operationController.startGeneration(scope) {
                                        val item = withContext(Dispatchers.IO) {
                                            audioRepository.createItem(
                                                title, chunks, AudioItemStatus.LOCAL_ONLY
                                            )
                                        }
                                        // Mark before any cloud path can see this
                                        // article. No cloud call happens in between.
                                        sensitiveIds = sensitiveStore.setSensitive(item.id, true)
                                        operationController.updateContentId(item.id)
                                        operationController.updateStatus(
                                            "已保存为敏感文章，仅在本机。云端生成和智能标题已拦截"
                                        )
                                        article = ""
                                        newArticleSensitive = false
                                    }
                                    return@GradientPrimaryButton
                                }
                                operationController.updateProgress(0, chunks.size)
                                operationController.updateStatus("准备开始生成…")
                                operationController.startGeneration(scope) {
                                    var contentId: String? = null
                                    try {
                                        val item = withContext(Dispatchers.IO) {
                                            audioRepository.createItem(title, chunks)
                                        }
                                        contentId = item.id
                                        requestCloudTitles(
                                            item.id,
                                            chunks.mapIndexed { index, text -> index + 1 to text },
                                            announce = false
                                        )
                                        operationController.updateContentId(item.id)
                                        operationController.updateStatus("已创建音频记录，开始逐段生成…")

                                        var failedCount = 0
                                        var consecutiveFailures = 0
                                        var batchStopped = false
                                        for ((index, text) in chunks.withIndex()) {
                                            operationController.updateStatus("正在生成第 ${index + 1}/${chunks.size} 段…")
                                            val succeeded = generateSegmentWithRetry(item.id, index + 1, text)
                                            if (!succeeded) {
                                                failedCount++
                                                consecutiveFailures++
                                            } else {
                                                consecutiveFailures = 0
                                            }
                                            operationController.updateProgress(index + 1, chunks.size)
                                            operationController.updateStatus(
                                                if (succeeded) {
                                                    "已持久化 ${index + 1}/${chunks.size} 段"
                                                } else {
                                                    "第 ${index + 1} 段生成失败，已保留文本，可稍后单独重试"
                                                }
                                            )
                                            if (!succeeded && BatchFailureRules.shouldStopBatch(lastSegmentErrorCode, consecutiveFailures)) {
                                                batchStopped = true
                                                val done = index + 1 - failedCount
                                                operationController.updateStatus(
                                                    "语音服务暂时不可用，已自动暂停。已完成 $done 段，剩余 ${chunks.size - index - 1} 段未生成。已成功分段可正常播放，稍后在详情中点继续生成未完成即可"
                                                )
                                                break
                                            }
                                        }
                                        withContext(Dispatchers.IO) {
                                            audioRepository.completeGeneration(item.id)
                                        }
                                        if (!batchStopped) operationController.updateStatus(
                                            if (failedCount == 0) {
                                                "全部生成完成，共 ${chunks.size} 段；音频已保存到本地音频库"
                                            } else {
                                                "生成结束：成功 ${chunks.size - failedCount} 段，失败 $failedCount 段。失败分段可在详情中单独重试"
                                            }
                                        )
                                    } catch (cancelled: CancellationException) {
                                        contentId?.let { id ->
                                            withContext(NonCancellable + Dispatchers.IO) {
                                                runCatching { audioRepository.markGenerationInterrupted(id) }
                                            }
                                        }
                                        operationController.updateStatus("生成已停止；此前成功保存的分段仍保留在音频库")
                                        throw cancelled
                                    } catch (error: Exception) {
                                        contentId?.let { id ->
                                            withContext(Dispatchers.IO) {
                                                runCatching { audioRepository.markGenerationFailed(id) }
                                            }
                                        }
                                        operationController.updateStatus("生成中断：${error.message ?: "未知错误"}。此前成功的音频已保留")
                                    }
                                }
                            }
                        , text = if (newArticleSensitive) "保存到本机" else "开始生成")
                        OutlinedButton(
                            enabled = busy,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface, disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)),
                            border = BorderStroke(1.dp, if (busy) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                            onClick = {
                                if (generationPaused) {
                                    operationController.resumeGeneration()
                                    operationController.updateStatus("继续生成未完成分段…")
                                } else {
                                    operationController.pauseGeneration()
                                    operationController.updateStatus("将在当前分段结束后暂停…")
                                }
                            }
                        ) { Text(if (generationPaused) "继续" else "暂停") }
                        OutlinedButton(
                            enabled = busy,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface, disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)),
                            border = BorderStroke(1.dp, if (busy) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                            onClick = {
                                operationController.cancelGeneration()
                                operationController.updateStatus("正在取消生成，已成功分段会保留…")
                            }
                        ) { Text("取消生成") }
                    }
                    val generationFailed = !busy && operationStatus.contains("失败")
                    val generationPausedState = busy && generationPaused
                    OrbitStatusPanel(
                        kind = when {
                            generationFailed -> OrbitStatusKind.FAILED
                            generationPausedState -> OrbitStatusKind.PAUSED
                            busy -> OrbitStatusKind.GENERATING
                            operationStatus.contains("完成") -> OrbitStatusKind.COMPLETED
                            else -> OrbitStatusKind.INFO
                        },
                        title = when {
                            busy && generationPaused -> "生成已暂停"
                            busy -> "正在为你生成"
                            generationFailed -> "生成有失败分段"
                            operationStatus.contains("完成") -> "生成完成"
                            else -> "生成状态"
                        },
                        body = if (busy) operationStatus.ifBlank { "正在生成…" } else operationStatus.ifBlank { "粘贴文章后开始生成，已完成分段会立即保存。" },
                        actionLabel = if (generationFailed) "去音频库重试失败分段" else null,
                        onAction = if (generationFailed) ({ screen = OrbitScreen.LIBRARY }) else null
                    )
                    val generationFraction by animateFloatAsState(
                        targetValue = if (busy && operationTotalProgress > 0) operationProgress.toFloat() / operationTotalProgress else 0f,
                        animationSpec = spring(dampingRatio = 0.9f, stiffness = 220f),
                        label = "generationProgress"
                    )
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = if (busy) 0.28f else 0.12f))) {
                        Box(Modifier.fillMaxWidth(generationFraction.coerceIn(0f, 1f)).fillMaxHeight().clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.colorScheme.primary))
                    }
                    Text(
                        "每段完成立即保存到本地，退出应用不会丢失。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OrbitScreen.LIBRARY -> {
                    if (audioItems.isNotEmpty() || librarySearchQuery.isNotBlank()) {
                        OutlinedTextField(
                            value = librarySearchQuery,
                            onValueChange = { librarySearchQuery = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text("搜索标题、分段或正文") },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "搜索音频库") },
                            trailingIcon = {
                                if (librarySearchQuery.isNotEmpty()) {
                                    IconButton(onClick = { librarySearchQuery = "" }) {
                                        Icon(Icons.Filled.Close, contentDescription = "清空搜索")
                                    }
                                }
                            },
                            shape = MaterialTheme.shapes.large
                        )
                        if (debouncedLibrarySearch.isNotEmpty()) {
                            Text(
                                "找到 ${libraryItems.size} 篇",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    val continueModel = continueProgress?.let { saved ->
                        ContinueListeningRules.build(
                            item = audioItems.firstOrNull { it.id == saved.article.id },
                            segmentIndex = saved.progress.segmentIndex,
                            positionMs = saved.progress.positionMs,
                            segmentDurationMs = saved.segment.durationMs
                        )
                    }
                    if (continueModel != null) {
                        ContinueListeningCard(
                            model = continueModel,
                            enabled = mediaController != null,
                            onContinue = {
                                val saved = continueProgress ?: return@ContinueListeningCard
                                scope.launch {
                                    val currentArticleId = PlaybackStateRules.articleIdFromMediaId(playbackSnapshot.mediaId)
                                    val started = if (currentArticleId == saved.article.id) {
                                        playbackController.play()
                                        true
                                    } else {
                                        playbackController.restore(saved, playWhenReady = true)
                                    }
                                    if (started) {
                                        selectedItemId = saved.article.id
                                        openPlayer()
                                    } else {
                                        continueProgress = null
                                        status = "上次的音频已不可用，继续播放卡已隐藏"
                                    }
                                }
                            }
                        )
                    }
                    if (audioItems.isEmpty()) {
                        OrbitStatusPanel(
                            kind = OrbitStatusKind.EMPTY,
                            title = "这里还没有音频",
                            body = "在朗读页粘贴一篇文章并点击「开始生成」，生成成功的分段会自动保存在这里。"
                        )
                        GradientPrimaryButton(onClick = { screen = OrbitScreen.GENERATE }, text = "创建第一篇朗读")
                    } else if (libraryItems.isEmpty()) {
                        OrbitStatusPanel(
                            kind = OrbitStatusKind.EMPTY,
                            title = "没有找到",
                            body = LibrarySearchRules.emptyText(debouncedLibrarySearch),
                            actionLabel = "清空搜索，看全部",
                            onAction = { librarySearchQuery = "" }
                        )
                    } else {
                        libraryItems.forEach { item ->
                            Card(
                                onClick = {
                                    selectedItemId = item.id
                                    screen = OrbitScreen.DETAIL
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(
                                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                        if (item.pinnedAt != null) {
                                            Text("已置顶", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                        }
                                        if (item.id in sensitiveIds) {
                                            Text("敏感 · 仅本地", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                    Text(formatTime(item.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    LibraryStatusRow(item)
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text("点按查看分段", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                        TextButton(
                                            onClick = {
                                                scope.launch {
                                                    runCatching { audioRepository.setPinned(item.id, item.pinnedAt == null) }
                                                        .onSuccess { status = if (item.pinnedAt == null) "已置顶，会排在音频库最前面" else "已取消置顶" }
                                                        .onFailure { status = "置顶操作失败，请重试" }
                                                }
                                            },
                                            enabled = !busy
                                        ) { Text(if (item.pinnedAt == null) "置顶" else "取消置顶") }
                                        TextButton(
                                            onClick = { deleteTarget = item },
                                            enabled = !busy && mediaController != null,
                                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant, disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)),
                                            modifier = Modifier.heightIn(min = OrbitSpacing.minTouchTarget)
                                        ) { Text("删除", style = MaterialTheme.typography.bodySmall) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                OrbitScreen.DETAIL -> {
                    if (selectedItem == null) {
                        Text("找不到这篇音频记录，可能已被删除。")
                        Button(onClick = { screen = OrbitScreen.LIBRARY }) { Text("返回音频库") }
                    } else {
                        Text(selectedItem.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${formatTime(selectedItem.createdAt)} · ${selectedItem.completedSegments}/${selectedItem.totalSegments} 段 · ${statusLabel(selectedItem.status)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (selectedItem.status == AudioItemStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("敏感文章（仅本地）", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    if (selectedItem.id in sensitiveIds) {
                                        "云端生成、云端标题和重试已拦截，播放通知只显示私密朗读。若正在播放，请重新播放后通知才会更新。"
                                    } else {
                                        "开启后这篇不再发送云端，播放通知只显示私密朗读。"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            // Stay enabled during generation so marking sensitive
                            // can stop further cloud attempts immediately.
                            Switch(
                                checked = selectedItem.id in sensitiveIds,
                                onCheckedChange = { setArticleSensitive(selectedItem.id, it) }
                            )
                        }
                        Button(
                            enabled = mediaController != null,
                            onClick = {
                                scope.launch {
                                    val started = runCatching {
                                        playbackController.playArticle(selectedItem.id)
                                    }.getOrDefault(false)
                                    playbackStatus = if (started) "正在连续播放全文" else "没有可播放的有效分段"
                                    if (started) openPlayer()
                                }
                            }
                        ) { Text("播放全文") }
                        if (playbackSnapshot.mediaId != null) {
                            OutlinedButton(onClick = { openPlayer() }) { Text("打开播放页") }
                        }
                        OutlinedButton(
                            enabled = !wholeExportBusy && selectedSegments.isNotEmpty(),
                            onClick = {
                                val item = selectedItem
                                val segments = selectedSegments.sortedBy { it.segmentIndex }
                                scope.launch {
                                    val files = withContext(Dispatchers.IO) {
                                        segments.mapNotNull { audioRepository.resolvePlayableFile(it) }
                                    }
                                    if (files.isEmpty()) {
                                        status = "这篇还没有可导出的已完成分段"
                                    } else {
                                        val plan = WholeArticleExportPlan(
                                            title = item.title,
                                            files = files,
                                            totalSegments = item.totalSegments,
                                            missingSegments = WholeArticleExportRules.missingSegments(
                                                item.totalSegments,
                                                files.size
                                            )
                                        )
                                        if (plan.isPartial) {
                                            pendingWholeExport = plan
                                        } else {
                                            runWholeExport(plan)
                                        }
                                    }
                                }
                            }
                        ) { Text(if (wholeExportBusy) "正在导出整篇…" else "导出整篇 MP3") }
                        OutlinedButton(
                            enabled = selectedSegments.isNotEmpty() && selectedItem.id !in sensitiveIds,
                            onClick = {
                                if (selectedItem.id in sensitiveIds) {
                                    status = SensitiveArticleRules.CLOUD_BLOCKED_MESSAGE
                                } else if (!cloudTitlesEnabled) {
                                    status = "云端智能标题未开启，当前只用本地标题。开启后文本会再经过文本模型"
                                    screen = OrbitScreen.SETTINGS
                                } else if (!authenticated) {
                                    status = "请先验证语音服务，再生成智能标题"
                                    screen = OrbitScreen.SETTINGS
                                } else {
                                    status = "正在生成智能标题…"
                                    requestCloudTitles(
                                        selectedItem.id,
                                        selectedSegments.filter { it.segmentText.isNotBlank() }
                                            .map { it.segmentIndex to it.segmentText },
                                        announce = true
                                    )
                                }
                            }
                        ) {
                            Text(
                                when {
                                    selectedItem.id in sensitiveIds -> "敏感文章不生成云端标题"
                                    cloudTitlesEnabled -> "重新生成智能标题"
                                    else -> "开启智能标题"
                                }
                            )
                        }
                        run {
                            val done = selectedSegments.count { it.status == AudioSegmentStatus.COMPLETED }
                            val failed = selectedSegments.count { it.status == AudioSegmentStatus.FAILED }
                            val waiting = selectedSegments.size - done - failed
                            Text(
                                "共 ${selectedSegments.size} 段：已完成 $done 段，失败 $failed 段，等待 $waiting 段",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (failed > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val unfinished = selectedSegments.filter {
                                it.status != AudioSegmentStatus.COMPLETED && it.segmentText.isNotBlank()
                            }
                            if (unfinished.isNotEmpty()) {
                                OutlinedButton(
                                    enabled = !busy && selectedItem.id !in sensitiveIds,
                                    onClick = {
                                        if (selectedItem.id in sensitiveIds) {
                                            status = SensitiveArticleRules.CLOUD_BLOCKED_MESSAGE
                                            return@OutlinedButton
                                        }
                                        if (!authenticated) {
                                            status = "请先在设置页验证 Worker 配置，再继续生成"
                                            return@OutlinedButton
                                        }
                                        operationController.updateContentId(selectedItem.id)
                                        operationController.updateProgress(0, unfinished.size)
                                        operationController.updateStatus("继续生成未完成分段…")
                                        operationController.startGeneration(scope) {
                                            var failedCount = 0
                                            var consecutiveFailures = 0
                                            var batchStopped = false
                                            try {
                                                for ((index, segment) in unfinished.withIndex()) {
                                                    operationController.updateStatus(
                                                        "正在生成第 ${segment.segmentIndex} 段（${index + 1}/${unfinished.size}）…"
                                                    )
                                                    val succeeded = generateSegmentWithRetry(
                                                        selectedItem.id,
                                                        segment.segmentIndex,
                                                        segment.segmentText
                                                    )
                                                    if (!succeeded) {
                                                        failedCount++
                                                        consecutiveFailures++
                                                    } else {
                                                        consecutiveFailures = 0
                                                    }
                                                    operationController.updateProgress(index + 1, unfinished.size)
                                                    if (!succeeded && BatchFailureRules.shouldStopBatch(lastSegmentErrorCode, consecutiveFailures)) {
                                                        batchStopped = true
                                                        operationController.updateStatus(
                                                            "语音服务暂时不可用，已自动暂停。已成功分段可正常播放，剩余 ${unfinished.size - index - 1} 段稍后再继续生成"
                                                        )
                                                        break
                                                    }
                                                }
                                                withContext(Dispatchers.IO) {
                                                    audioRepository.completeGeneration(selectedItem.id)
                                                }
                                                if (!batchStopped) operationController.updateStatus(
                                                    if (failedCount == 0) "未完成分段已全部生成"
                                                    else "继续生成结束，仍有 $failedCount 段失败，可单独重试"
                                                )
                                            } catch (cancelled: CancellationException) {
                                                withContext(NonCancellable + Dispatchers.IO) {
                                                    runCatching {
                                                        audioRepository.markGenerationInterrupted(selectedItem.id)
                                                    }
                                                }
                                                operationController.updateStatus("已取消继续生成，已成功分段仍保留")
                                                throw cancelled
                                            }
                                        }
                                    }
                                ) {
                                    Text(
                                        if (selectedItem.id in sensitiveIds) {
                                            "敏感文章不继续云端生成（${unfinished.size} 段待本地朗读）"
                                        } else {
                                            "继续生成未完成（${unfinished.size} 段）"
                                        }
                                    )
                                }
                            }
                        }
                        if (selectedSegments.isEmpty()) {
                            OrbitStatusPanel(kind = OrbitStatusKind.EMPTY, title = "尚无分段", body = "尚无成功保存的音频分段。")
                        } else {
                            selectedSegments.forEach { segment ->
                                val isCurrentSegment = playbackSnapshot.mediaId == PlaybackStateRules.mediaId(selectedItem.id, segment.segmentIndex)
                                val displayTitle = segment.segmentTitle.ifBlank {
                                    SegmentTitles.localTitle(segment.segmentText, segment.segmentIndex)
                                }
                                val segmentLabel = "第 ${segment.segmentIndex} 段 · $displayTitle" +
                                    if (isCurrentSegment) " · 正在播放" else ""
                                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = when { segment.status == AudioSegmentStatus.FAILED || segment.status == AudioSegmentStatus.MISSING -> MaterialTheme.colorScheme.errorContainer; isCurrentSegment -> MaterialTheme.colorScheme.primaryContainer; else -> MaterialTheme.colorScheme.surface }, contentColor = when { segment.status == AudioSegmentStatus.FAILED || segment.status == AudioSegmentStatus.MISSING -> MaterialTheme.colorScheme.onErrorContainer; isCurrentSegment -> MaterialTheme.colorScheme.onPrimaryContainer; else -> MaterialTheme.colorScheme.onSurface }), border = BorderStroke(1.dp, when { segment.status == AudioSegmentStatus.FAILED || segment.status == AudioSegmentStatus.MISSING -> MaterialTheme.colorScheme.error.copy(alpha = 0.65f); isCurrentSegment -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.outlineVariant })) {
                                    Row(Modifier.fillMaxWidth()) {
                                        if (isCurrentSegment) {
                                            Box(Modifier.width(4.dp).heightIn(min = 72.dp).background(MaterialTheme.colorScheme.primary))
                                        }
                                    Column(
                                        Modifier.weight(1f).padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (isCurrentSegment) Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                                            Text(segmentLabel, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), color = when { segment.status == AudioSegmentStatus.FAILED || segment.status == AudioSegmentStatus.MISSING -> MaterialTheme.colorScheme.onErrorContainer; isCurrentSegment -> MaterialTheme.colorScheme.onPrimaryContainer; else -> MaterialTheme.colorScheme.onSurface })
                                        }
                                        if (segment.segmentSummary.isNotBlank()) {
                                            Text(
                                                segment.segmentSummary,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            when (segment.status) {
                                                AudioSegmentStatus.PENDING -> "等待生成"
                                                AudioSegmentStatus.COMPLETED -> "已保存 · ${formatBytes(segment.fileSizeBytes)}"
                                                AudioSegmentStatus.FAILED -> "生成失败" +
                                                    (segment.failureReason?.let { "：$it" } ?: "") +
                                                    if (segment.attemptCount > 0) "（已尝试 ${segment.attemptCount} 次）" else ""
                                                AudioSegmentStatus.INTERRUPTED -> "生成中断，可继续生成"
                                                AudioSegmentStatus.MISSING -> "文件缺失，可重新生成"
                                                else -> "不可用"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (segment.status == AudioSegmentStatus.FAILED || segment.status == AudioSegmentStatus.MISSING) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(
                                                enabled = segment.status == AudioSegmentStatus.COMPLETED,
                                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface, disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant, disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)),
                                                onClick = {
                                                    scope.launch {
                                                        val started = runCatching {
                                                            playbackController.playSegment(selectedItem.id, segment.segmentIndex)
                                                        }.getOrElse {
                                                            playbackStatus = "播放失败：${it.message}"
                                                            false
                                                        }
                                                        playbackStatus = if (started) {
                                                            "正在播放第 ${segment.segmentIndex} 段及后续有效分段"
                                                        } else {
                                                            "没有可播放的有效分段，或播放器服务尚未连接"
                                                        }
                                                    }
                                                }
                                            ) { Text("播放") }
                                            if (segment.status != AudioSegmentStatus.COMPLETED) {
                                                OutlinedButton(
                                                    enabled = !busy && segment.segmentText.isNotBlank() &&
                                                        selectedItem.id !in sensitiveIds,
                                                    onClick = {
                                                        if (selectedItem.id in sensitiveIds) {
                                                            status = SensitiveArticleRules.CLOUD_BLOCKED_MESSAGE
                                                            return@OutlinedButton
                                                        }
                                                        if (!authenticated) {
                                                            status = "请先在设置页验证 Worker 配置，再重试该分段"
                                                            return@OutlinedButton
                                                        }
                                                        operationController.updateContentId(selectedItem.id)
                                                        operationController.updateProgress(0, 1)
                                                        operationController.updateStatus("正在重试第 ${segment.segmentIndex} 段…")
                                                        operationController.startGeneration(scope) {
                                                            val succeeded = generateSegmentWithRetry(
                                                                selectedItem.id,
                                                                segment.segmentIndex,
                                                                segment.segmentText
                                                            )
                                                            withContext(Dispatchers.IO) {
                                                                audioRepository.completeGeneration(selectedItem.id)
                                                            }
                                                            operationController.updateProgress(1, 1)
                                                            operationController.updateStatus(
                                                                if (succeeded) {
                                                                    "第 ${segment.segmentIndex} 段重试成功"
                                                                } else {
                                                                    "第 ${segment.segmentIndex} 段重试仍失败，可稍后再试"
                                                                }
                                                            )
                                                        }
                                                    }
                                                ) {
                                                    Text(
                                                        when {
                                                            selectedItem.id in sensitiveIds -> "敏感不重试云端"
                                                            segment.segmentText.isBlank() -> "旧数据无法重试"
                                                            segment.status == AudioSegmentStatus.PENDING -> "继续生成"
                                                            else -> "重试本段"
                                                        }
                                                    )
                                                }
                                            }
                                            if (segment.status != AudioSegmentStatus.COMPLETED) {
                                                TextButton(enabled = !busy, onClick = { editSegment = segment; editSegmentText = segment.segmentText }) { Text("改字") }
                                            }
                                            TextButton(
                                                enabled = !busy,
                                                onClick = {
                                                    editTitleSegment = segment
                                                    editTitleText = displayTitle
                                                    editSummaryText = segment.segmentSummary
                                                }
                                            ) { Text("改标题") }
                                            TextButton(
                                                enabled = segment.status == AudioSegmentStatus.COMPLETED,
                                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant, disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)),
                                                onClick = {
                                                    scope.launch {
                                                        val file = withContext(Dispatchers.IO) {
                                                            audioRepository.resolvePlayableFile(segment)
                                                        }
                                                        if (file == null) {
                                                            status = "音频文件不存在，无法导出"
                                                        } else {
                                                            val name = "ORBIT-AUDIO-${selectedItem.id.take(8)}-${segment.segmentIndex}-${System.currentTimeMillis()}.mp3"
                                                            val uri = runCatching {
                                                                withContext(Dispatchers.IO) { saveMp3(context, file, name) }
                                                            }.getOrNull()
                                                            status = if (uri != null) "已导出到手机 Downloads：$name" else "导出失败"
                                                        }
                                                    }
                                                }
                                            ) { Text("导出") }
                                        }
                                    }
                                    }
                                }
                            }
                        }
                        if (busy || operationStatus.isNotBlank()) {
                            Text("生成状态：${operationStatus.ifBlank { "正在生成…" }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(
                            onClick = { deleteTarget = selectedItem },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error, disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)),
                            enabled = !busy
                        ) { Text("删除这篇音频") }
                    }
                }
                OrbitScreen.SETTINGS -> {
                    if (status.isNotBlank()) {
                        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    SettingsGroupTitle("外观与播放")
                    Text("主题", style = MaterialTheme.typography.bodyLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = themeMode == mode,
                                onClick = {
                                    themeMode = mode
                                    prefs.edit().putString("theme_mode", mode.storedValue).apply()
                                    status = "主题已切换为${mode.label}"
                                },
                                label = { Text(mode.label) }
                            )
                        }
                    }
                    Text("默认播放速度", style = MaterialTheme.typography.bodyLarge)
                    PlaybackStateRules.supportedSpeeds.chunked(3).forEach { speeds ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        speeds.forEach { speed ->
                            FilterChip(
                                selected = defaultPlaybackSpeed == speed,
                                onClick = {
                                    defaultPlaybackSpeed = speed
                                    prefs.edit().putFloat("default_playback_speed", speed).apply()
                                    if (mediaController != null) playbackController.setPlaybackSpeed(speed)
                                    status = "默认播放速度已设为 ${PagePresentationRules.speedLabel(speed)}"
                                },
                                label = { Text(PagePresentationRules.speedLabel(speed)) }
                            )
                        }
                    }
                    }
                    Text("每段目标时长", style = MaterialTheme.typography.bodyLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GeneralSettingsRules.targetMinuteOptions.forEach { minutes ->
                            FilterChip(
                                selected = targetMinutes == minutes,
                                onClick = {
                                    targetMinutes = minutes
                                    prefs.edit().putInt("target_minutes", minutes).apply()
                                    status = "每段目标时长已设为约 $minutes 分钟"
                                },
                                label = { Text("约 $minutes 分钟") }
                            )
                        }
                    }
                    HorizontalDivider(thickness = OrbitSpacing.divider, color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsGroupTitle("常用")
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = OrbitSpacing.minTouchTarget),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("剪贴板长文本提示", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "复制长文章后打开朗读页时提示一键填入。关闭后不再读取剪贴板提示。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = clipboardPromptEnabled,
                            onCheckedChange = { enabled ->
                                clipboardPromptEnabled = enabled
                                if (!enabled) clipboardCandidate = null
                                prefs.edit().putBoolean("clipboard_prompt_enabled", enabled).apply()
                                status = if (enabled) "已开启剪贴板长文本提示" else "已关闭剪贴板长文本提示"
                            }
                        )
                    }
            if (NotificationPermissionRules.shouldRequest(Build.VERSION.SDK_INT, notificationPermissionGranted)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("开启通知权限以接收普通应用通知", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }) { Text("开启通知") }
                }
            }

                    if (!NotificationPermissionRules.shouldRequest(Build.VERSION.SDK_INT, notificationPermissionGranted)) {
                        Row(Modifier.fillMaxWidth().heightIn(min = OrbitSpacing.minTouchTarget), verticalAlignment = Alignment.CenterVertically) {
                            Text("通知权限", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Text("已开启", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    HorizontalDivider(thickness = OrbitSpacing.divider, color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsGroupTitle("数据")
                    Row(Modifier.fillMaxWidth().heightIn(min = OrbitSpacing.minTouchTarget), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("本地音频占用", style = MaterialTheme.typography.bodyLarge)
                            Text("只统计保存在本机的 MP3 音频文件。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(storageSummary, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(
                        "迁移数据：旧版导出 ZIP 数据包，再在新版导入。数据包不包含 Worker 地址和访问密码。导入不会覆盖现有文章。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !busy && !transferBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface, disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant, disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)),
                            onClick = { exportLauncher.launch("orbit-audio-data.zip") }
                        ) { Text(if (transferBusy) "处理中…" else "导出全部数据") }
                        OutlinedButton(
                            enabled = !busy && !transferBusy,
                            onClick = {
                                importLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                            }
                        ) { Text("导入数据包") }
                    }
                    HorizontalDivider(thickness = OrbitSpacing.divider, color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsGroupTitle("分段标题")
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = OrbitSpacing.minTouchTarget),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("云端智能标题", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "开启后，每篇文章只发一次请求，分段抽样文本会再经过文本模型生成小标题和摘要。关闭时只用本地标题，不发送标题请求。默认关闭。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = cloudTitlesEnabled,
                            onCheckedChange = { enabled ->
                                cloudTitlesEnabled = enabled
                                prefs.edit().putBoolean("cloud_segment_titles", enabled).apply()
                                status = if (enabled) {
                                    "已开启云端智能标题。新建文章会自动生成，旧文章可在详情页重新生成"
                                } else {
                                    "已关闭云端智能标题，只用本地标题"
                                }
                            }
                        )
                    }
                    HorizontalDivider(thickness = OrbitSpacing.divider, color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsGroupTitle("语音服务")
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it.trim(); authenticated = false },
                        label = { Text("Cloudflare Worker 地址") },
                        placeholder = { Text("https://your-worker.workers.dev") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedContainerColor = MaterialTheme.colorScheme.surface, disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant, focusedTextColor = MaterialTheme.colorScheme.onSurface, unfocusedTextColor = MaterialTheme.colorScheme.onSurface, disabledTextColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f), cursorColor = MaterialTheme.colorScheme.primary, focusedBorderColor = MaterialTheme.colorScheme.primary, unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant, disabledBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), focusedLabelColor = MaterialTheme.colorScheme.primary, unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant, disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f), focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant, unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant, disabledPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f), focusedTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant, unfocusedTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant, disabledTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f))
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; authenticated = false },
                        label = { Text("工具访问密码") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedContainerColor = MaterialTheme.colorScheme.surface, disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant, focusedTextColor = MaterialTheme.colorScheme.onSurface, unfocusedTextColor = MaterialTheme.colorScheme.onSurface, disabledTextColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f), cursorColor = MaterialTheme.colorScheme.primary, focusedBorderColor = MaterialTheme.colorScheme.primary, unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant, disabledBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), focusedLabelColor = MaterialTheme.colorScheme.primary, unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant, disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f), focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant, unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant, disabledPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f), focusedTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant, unfocusedTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant, disabledTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)),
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
                            val normalizedUrl = runCatching { WorkerApiClient.normalizeBase(serverUrl) }.getOrElse {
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
                                    runCatching { WorkerApiClient.authenticate(normalizedUrl, password) }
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
                        Text(if (authenticated) "已验证" else "未验证", modifier = Modifier.padding(top = 12.dp), color = if (authenticated) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider(thickness = OrbitSpacing.divider, color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsGroupTitle("关于")
                    Row(Modifier.fillMaxWidth().heightIn(min = OrbitSpacing.minTouchTarget), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Orbit Audio", style = MaterialTheme.typography.bodyLarge)
                            Text("把自己的长文章可靠变成属于自己的本地音频。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("版本 $appVersion", style = MaterialTheme.typography.bodyMedium)
                    }
                    HorizontalDivider(thickness = OrbitSpacing.divider, color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsGroupTitle("危险操作")
                    Text(
                        "以下操作不可撤销，与常用设置分开。清除配置不会删除已保存的音频。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(onClick = { showClearConfirmation = true }, enabled = !busy, modifier = Modifier.heightIn(min = OrbitSpacing.minTouchTarget)) {
                        Text("清除已保存配置", color = if (busy) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f) else MaterialTheme.colorScheme.error)
                    }
                    if (showClearConfirmation) {
                        AlertDialog(
                            onDismissRequest = { showClearConfirmation = false },
                            containerColor = MaterialTheme.colorScheme.surfaceContainer, titleContentColor = MaterialTheme.colorScheme.onSurface, textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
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
                                }) { Text("确认清除", color = MaterialTheme.colorScheme.error) }
                            },
                            dismissButton = {
                                TextButton(onClick = { showClearConfirmation = false }) { Text("取消") }
                            }
                        )
                    }

                }
            }
            if (screen == OrbitScreen.GENERATE) {
                Spacer(Modifier.height(12.dp))
                Text("提示：免费模型可能限流或暂时不可用；已成功保存的音频不会因后续分段失败而删除。", style = MaterialTheme.typography.bodySmall)
            }
        }
        }
        if (playerComposed) {
            val playingArticleId = PlaybackStateRules.articleIdFromMediaId(playbackSnapshot.mediaId)
            val playingItem = audioItems.firstOrNull { it.id == (playingArticleId ?: selectedItemId) } ?: selectedItem
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val slidePx = constraints.maxHeight.toFloat()
                Box(
                    Modifier.fillMaxSize()
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                        .graphicsLayer {
                        alpha = 0.85f + 0.15f * playerProgress.value
                        translationY = (1f - playerProgress.value) * slidePx
                    }
                ) {
                    FullPlayerPage(
                        title = playingItem?.title ?: "正在播放",
                        subtitle = run {
                            val current = playingSegments.firstOrNull {
                                playbackSnapshot.mediaId == PlaybackStateRules.mediaId(it.audioItemId, it.segmentIndex)
                            }
                            if (current != null) {
                                "第 ${current.segmentIndex} 段 · " + current.segmentTitle.ifBlank {
                                    SegmentTitles.localTitle(current.segmentText, current.segmentIndex)
                                }
                            } else {
                                playingItem?.let { "${it.completedSegments}/${it.totalSegments} 段" } ?: ""
                            }
                        },
                        playbackController = playbackController,
                        controllerConnected = mediaController != null,
                        snapshot = playbackSnapshot,
                        sleepTimerLabel = sleepTimerState.label(),
                        sleepTimerActive = sleepTimerState.isActive,
                        onSleepTimer = { sleepTimerDialogOpen = true },
                        onBack = { closePlayer() }
                    )
                }
            }
        }
        }
    }

    if (sleepTimerDialogOpen) {
        SleepTimerDialog(
            state = sleepTimerState,
            segmentRemainingMs = PlaybackStateRules.remainingDurationMs(
                playbackSnapshot.durationMs,
                playbackSnapshot.currentPositionMs
            ) ?: 0L,
            onDismiss = { sleepTimerDialogOpen = false }
        )
    }

    if (editTitleSegment != null) {
        val target = editTitleSegment!!
        AlertDialog(
            onDismissRequest = { editTitleSegment = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("修改第 ${target.segmentIndex} 段标题") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = editTitleText,
                        onValueChange = { editTitleText = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("小标题") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = editSummaryText,
                        onValueChange = { editSummaryText = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("一句话摘要") }
                    )
                    Text("手动改过的标题不会被云端结果覆盖。清空标题会恢复本地标题。", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    val title = editTitleText
                    val summary = editSummaryText
                    editTitleSegment = null
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            audioRepository.updateSegmentTitle(
                                target.audioItemId, target.segmentIndex, title, summary
                            )
                        }
                        status = "分段标题已保存"
                    }
                }) { Text("保存标题") }
            },
            dismissButton = {
                TextButton(onClick = { editTitleSegment = null }) { Text("取消") }
            }
        )
    }
    if (editSegment != null) {
        val target = editSegment!!
        AlertDialog(
            onDismissRequest = { editSegment = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer, titleContentColor = MaterialTheme.colorScheme.onSurface, textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("修改第 ${target.segmentIndex} 段文字") },
            text = {
                OutlinedTextField(value = editSegmentText, onValueChange = { editSegmentText = it }, modifier = Modifier.fillMaxWidth().height(180.dp), label = { Text("分段文字") }, colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedContainerColor = MaterialTheme.colorScheme.surface, disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant, focusedTextColor = MaterialTheme.colorScheme.onSurface, unfocusedTextColor = MaterialTheme.colorScheme.onSurface, disabledTextColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f), cursorColor = MaterialTheme.colorScheme.primary, focusedBorderColor = MaterialTheme.colorScheme.primary, unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant, disabledBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), focusedLabelColor = MaterialTheme.colorScheme.primary, unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant, disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f), focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant, unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant, disabledPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f), focusedTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant, unfocusedTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant, disabledTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)))
            },
            confirmButton = {
                TextButton(enabled = editSegmentText.isNotBlank() && !busy, onClick = {
                    val newText = editSegmentText.trim()
                    editSegment = null
                    if (sensitiveStore.isSensitive(target.audioItemId)) { status = "已保存修改到本机。敏感文章不发送云端重试"; scope.launch { withContext(Dispatchers.IO) { audioRepository.updateSegmentText(target.audioItemId, target.segmentIndex, newText) } }; return@TextButton }
                    if (!authenticated) { status = "已保存修改，请先在设置页验证后再重试"; scope.launch { withContext(Dispatchers.IO) { audioRepository.updateSegmentText(target.audioItemId, target.segmentIndex, newText) } }; return@TextButton }
                    operationController.updateContentId(target.audioItemId)
                    operationController.updateStatus("正在重试第 ${target.segmentIndex} 段…")
                    operationController.startGeneration(scope) {
                        withContext(Dispatchers.IO) { audioRepository.updateSegmentText(target.audioItemId, target.segmentIndex, newText) }
                        val succeeded = generateSegmentWithRetry(target.audioItemId, target.segmentIndex, newText)
                        withContext(Dispatchers.IO) { audioRepository.completeGeneration(target.audioItemId) }
                        operationController.updateStatus(if (succeeded) "第 ${target.segmentIndex} 段重试成功" else "第 ${target.segmentIndex} 段重试仍失败，可再改字重试")
                    }
                }) {
                    Text(
                        if (sensitiveStore.isSensitive(target.audioItemId)) "保存到本机"
                        else "保存并重试本段"
                    )
                }
            },
            dismissButton = { TextButton(onClick = { editSegment = null }) { Text("取消") } }
        )
    }
    pendingSharedText?.let { shared ->
        AlertDialog(
            onDismissRequest = { pendingSharedText = null },
            title = { Text("收到分享内容") },
            text = { Text("朗读页已有输入。替换会清掉当前输入，追加会把分享内容接在后面。") },
            confirmButton = {
                TextButton(onClick = {
                    article = ShareImport.appendSharedText(article, shared)
                    pendingSharedText = null
                    screen = OrbitScreen.GENERATE
                    status = "已追加分享内容，确认后点开始生成"
                }) { Text("追加") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { pendingSharedText = null }) { Text("取消") }
                    TextButton(onClick = {
                        article = shared
                        pendingSharedText = null
                        screen = OrbitScreen.GENERATE
                        status = "已替换为分享内容，确认后点开始生成"
                    }) { Text("替换") }
                }
            }
        )
    }
    pendingImportedText?.let { imported ->
        AlertDialog(
            onDismissRequest = { pendingImportedText = null },
            title = { Text("导入文件") },
            text = { Text("朗读页已有输入。替换会清掉当前输入，追加会把文件内容接在后面。") },
            confirmButton = {
                TextButton(onClick = {
                    article = ShareImport.appendSharedText(article, imported)
                    pendingImportedText = null
                    status = "已追加文件内容，确认后点开始生成"
                }) { Text("追加") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { pendingImportedText = null }) { Text("取消") }
                    TextButton(onClick = {
                        article = imported
                        pendingImportedText = null
                        status = "已替换为文件内容，确认后点开始生成"
                    }) { Text("替换") }
                }
            }
        )
    }
    if (pendingWholeExport != null) {
        val plan = pendingWholeExport
        AlertDialog(
            onDismissRequest = { pendingWholeExport = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer, titleContentColor = MaterialTheme.colorScheme.onSurface, textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("还有 ${plan?.missingSegments} 段没完成") },
            text = {
                Text(
                    WholeArticleExportRules.missingText(
                        plan?.missingSegments ?: 0,
                        plan?.files?.size ?: 0
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val confirmed = pendingWholeExport
                    pendingWholeExport = null
                    if (confirmed != null) runWholeExport(confirmed)
                }) { Text("只导出已完成部分") }
            },
            dismissButton = {
                TextButton(onClick = { pendingWholeExport = null }) { Text("取消") }
            }
        )
    }
    if (deleteTarget != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer, titleContentColor = MaterialTheme.colorScheme.onSurface, textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("删除这篇音频？") },
            text = { Text("「${deleteTarget?.title}」及其全部 MP3 分段将从本机删除。此操作不可撤销。") },
            confirmButton = {
                TextButton(enabled = !busy, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error, disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)), onClick = {
                    val target = deleteTarget ?: return@TextButton
                    operationController.runExclusive(scope) {
                        try {
                            if (mediaController == null) {
                                throw IllegalStateException("播放器服务尚未连接，暂不能安全删除")
                            }
                            // Detach matching service media before deleting its backing files.
                            playbackController.clearIfPlayingArticleAndAwait(target.id)
                            withContext(Dispatchers.IO) { audioRepository.deleteItem(target.id) }
                            sensitiveIds = sensitiveStore.setSensitive(target.id, false)
                            if (selectedItemId == target.id) {
                                selectedItemId = null
                                screen = OrbitScreen.LIBRARY
                            }
                            status = "音频及其分段已删除"
                        } catch (error: Exception) {
                            val readBack = withContext(Dispatchers.IO) {
                                runCatching { audioRepository.reconcile() }
                                runCatching { audioRepository.getItem(target.id) }
                            }
                            status = when {
                                readBack.isFailure -> "删除失败，无法重新读取音频记录：${error.message ?: "请重试"}"
                                readBack.getOrNull() == null -> "音频记录已不存在；已重新核对音频库"
                                else -> "删除失败，记录仍存在：${error.message ?: "请重试"}"
                            }
                        } finally {
                            deleteTarget = null
                        }
                    }
                }) { Text("确认删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            }
        )
    }
    }
    }
}



/**
 * Unified status panel for empty, generating, failed, completed and paused
 * states. Colors come from the theme containers so light and dark modes
 * keep readable contrast without per page overrides.
 */
@Composable
private fun OrbitStatusPanel(
    kind: OrbitStatusKind,
    title: String,
    body: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val container = when (kind) {
        OrbitStatusKind.FAILED -> MaterialTheme.colorScheme.errorContainer
        OrbitStatusKind.GENERATING, OrbitStatusKind.COMPLETED, OrbitStatusKind.PAUSED -> MaterialTheme.colorScheme.primaryContainer
        OrbitStatusKind.EMPTY, OrbitStatusKind.INFO -> MaterialTheme.colorScheme.surface
    }
    val content = when (kind) {
        OrbitStatusKind.FAILED -> MaterialTheme.colorScheme.onErrorContainer
        OrbitStatusKind.GENERATING, OrbitStatusKind.COMPLETED, OrbitStatusKind.PAUSED -> MaterialTheme.colorScheme.onPrimaryContainer
        OrbitStatusKind.EMPTY, OrbitStatusKind.INFO -> MaterialTheme.colorScheme.onSurface
    }
    val border = when (kind) {
        OrbitStatusKind.FAILED -> MaterialTheme.colorScheme.error.copy(alpha = 0.65f)
        OrbitStatusKind.GENERATING, OrbitStatusKind.COMPLETED, OrbitStatusKind.PAUSED -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        OrbitStatusKind.EMPTY, OrbitStatusKind.INFO -> MaterialTheme.colorScheme.outlineVariant
    }
    Box(
        Modifier.fillMaxWidth().animateContentSize(spring(dampingRatio = 0.9f, stiffness = 300f)).clip(MaterialTheme.shapes.large).background(container)
            .border(1.dp, border, MaterialTheme.shapes.large).padding(OrbitSpacing.card)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusKindIcon(kind, content)
                Text(title, style = MaterialTheme.typography.titleMedium, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(body, style = MaterialTheme.typography.bodyMedium, color = content)
            if (actionLabel != null && onAction != null) {
                TextButton(
                    onClick = onAction,
                    modifier = Modifier.heightIn(min = OrbitSpacing.minTouchTarget),
                    colors = ButtonDefaults.textButtonColors(contentColor = content)
                ) { Text(actionLabel) }
            }
        }
    }
}

@Composable
private fun StatusKindIcon(kind: OrbitStatusKind, tint: Color) {
    when (kind) {
        OrbitStatusKind.COMPLETED -> Icon(Icons.Filled.Check, contentDescription = "已完成", tint = tint, modifier = Modifier.size(18.dp))
        OrbitStatusKind.FAILED -> Icon(Icons.Filled.Close, contentDescription = "失败", tint = tint, modifier = Modifier.size(18.dp))
        OrbitStatusKind.PAUSED -> Icon(Icons.Filled.Pause, contentDescription = "已暂停", tint = tint, modifier = Modifier.size(18.dp))
        OrbitStatusKind.GENERATING -> Icon(Icons.Filled.PlayArrow, contentDescription = "生成中", tint = tint, modifier = Modifier.size(18.dp))
        OrbitStatusKind.EMPTY, OrbitStatusKind.INFO ->
            Box(Modifier.size(8.dp).clip(CircleShape).background(tint.copy(alpha = 0.55f)))
    }
}

/** Library row status: small icon plus text, never a full screen check. */
@Composable
private fun LibraryStatusRow(item: AudioItemEntity) {
    val kind = PagePresentationRules.statusKind(item.status)
    val tint = when (kind) {
        OrbitStatusKind.FAILED -> MaterialTheme.colorScheme.error
        OrbitStatusKind.COMPLETED, OrbitStatusKind.GENERATING -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StatusKindIcon(kind, tint)
        Text(
            "分段：${item.completedSegments}/${item.totalSegments} · ${statusLabel(item.status)}",
            style = MaterialTheme.typography.bodyMedium,
            color = if (kind == OrbitStatusKind.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SettingsGroupTitle(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = OrbitSpacing.compact)
    )
}



/** Spring press feedback shared by primary controls. */
@Composable
private fun Modifier.pressSpring(interactionSource: MutableInteractionSource): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = PolishRules.pressScale(pressed),
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 500f),
        label = "pressScale"
    )
    return this.graphicsLayer { scaleX = scale; scaleY = scale }
}

/**
 * Shared progress slider. The thumb and track grow while dragging so the
 * finger target is obvious, and the caller shows the drag position time.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OrbitProgressSlider(
    value: Float,
    dragging: Boolean,
    enabled: Boolean,
    thumbColor: Color,
    activeColor: Color,
    inactiveColor: Color,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    val thumbSize by animateDpAsState(
        targetValue = PolishRules.thumbSizeDp(dragging).dp,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 500f),
        label = "sliderThumb"
    )
    val trackHeight by animateDpAsState(
        targetValue = PolishRules.trackHeightDp(dragging).dp,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 500f),
        label = "sliderTrack"
    )
    Slider(
        modifier = Modifier.fillMaxWidth().height(36.dp),
        thumb = {
            Box(Modifier.size(thumbSize).clip(CircleShape).background(if (enabled) thumbColor else thumbColor.copy(alpha = 0.4f)))
        },
        track = { sliderState ->
            val fraction = ((sliderState.value - sliderState.valueRange.start) /
                (sliderState.valueRange.endInclusive - sliderState.valueRange.start)).coerceIn(0f, 1f)
            Box(
                Modifier.fillMaxWidth().height(trackHeight).clip(CircleShape)
                    .background(inactiveColor)
            ) {
                Box(
                    Modifier.fillMaxWidth(fraction).fillMaxHeight().clip(CircleShape)
                        .background(if (enabled) activeColor else activeColor.copy(alpha = 0.4f))
                )
            }
        },
        value = value,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        enabled = enabled,
        colors = SliderDefaults.colors(
            thumbColor = thumbColor,
            activeTrackColor = activeColor,
            inactiveTrackColor = inactiveColor,
            disabledThumbColor = thumbColor.copy(alpha = 0.4f),
            disabledActiveTrackColor = activeColor.copy(alpha = 0.4f),
            disabledInactiveTrackColor = inactiveColor.copy(alpha = 0.5f)
        )
    )
}

/** Wave bars move only while audio is really playing; paused bars rest low. */
@Composable
private fun OrbitWaveBars(isPlaying: Boolean) {
    val transition = rememberInfiniteTransition(label = "waveBars")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "wavePhase"
    )
    Row(
        Modifier.fillMaxWidth().height(92.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        listOf(36, 64, 92, 64, 44).forEachIndexed { index, baseHeight ->
            val scale = PolishRules.waveBarScale(isPlaying, phase, index)
            Box(
                Modifier.padding(horizontal = 5.dp).width(10.dp)
                    .height((baseHeight * scale).dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = if (isPlaying) 0.95f else 0.45f))
            )
        }
    }
}

@Composable
private fun GradientPrimaryButton(enabled: Boolean = true, onClick: () -> Unit, text: String, modifier: Modifier = Modifier, highlighted: Boolean = enabled) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier.pressSpring(interactionSource).clip(MaterialTheme.shapes.extraLarge)
            .then(
                when {
                    !enabled -> Modifier.background(MaterialTheme.colorScheme.surfaceVariant).border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), MaterialTheme.shapes.extraLarge)
                    highlighted -> Modifier.background(brandGradient())
                    else -> Modifier.background(MaterialTheme.colorScheme.primaryContainer).border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.extraLarge)
                }
            )
    ) {
        Button(enabled = enabled, onClick = onClick, interactionSource = interactionSource, modifier = Modifier.fillMaxWidth().height(52.dp), colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = if (highlighted) Color.White else MaterialTheme.colorScheme.onPrimaryContainer, disabledContainerColor = Color.Transparent, disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f))) { Text(text) }
    }
}

/**
 * Icon and label live inside one clickable surface, so tapping the icon,
 * the number, or anywhere in the button bounds triggers the same seek.
 * The whole surface is at least 48dp in both dimensions and shows the
 * default ripple press feedback.
 */
@Composable
private fun Seek15Button(
    forward: Boolean,
    enabled: Boolean = true,
    compact: Boolean = false,
    contentColor: Color,
    containerColor: Color = Color.Transparent,
    onClick: () -> Unit
) {
    val label = if (forward) "快进15秒" else "快退15秒"
    val tint = contentColor.copy(alpha = if (enabled) 1f else 0.35f)
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier.pressSpring(interactionSource)
            .size(width = if (compact) 52.dp else 56.dp, height = if (compact) 48.dp else 56.dp)
            .clip(MaterialTheme.shapes.large)
            .background(if (enabled) containerColor else containerColor.copy(alpha = 0.4f))
            .semantics(mergeDescendants = true) { contentDescription = label }
            .clickable(interactionSource = interactionSource, indication = ripple(), enabled = enabled, onClickLabel = label, role = Role.Button) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(
                imageVector = if (forward) Icons.Filled.FastForward else Icons.Filled.FastRewind,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(if (compact) 20.dp else 24.dp)
            )
            Text(
                "15秒",
                style = MaterialTheme.typography.labelSmall,
                color = tint
            )
        }
    }
}

@Composable
private fun MiniPlayerBar(
    title: String,
    isPlaying: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    onSeekBack: () -> Unit = {},
    onSeekForward: () -> Unit = {},
    sleepTimerLabel: String = "睡眠定时",
    sleepTimerActive: Boolean = false,
    onSleepTimer: () -> Unit = {}
) {
    Surface(color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onPrimaryContainer, tonalElevation = 2.dp) {
        Column {
        HorizontalDivider(thickness = OrbitSpacing.divider, color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer).heightIn(min = 56.dp).clickable { onOpen() }
                .padding(horizontal = OrbitSpacing.page, vertical = OrbitSpacing.compact),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (isPlaying) "正在播放" else "已暂停",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
                )
            }
            Seek15Button(forward = false, compact = true, contentColor = MaterialTheme.colorScheme.onPrimaryContainer, onClick = onSeekBack)
            Seek15Button(forward = true, compact = true, contentColor = MaterialTheme.colorScheme.onPrimaryContainer, onClick = onSeekForward)
            TextButton(onClick = onSleepTimer, modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 4.dp)) {
                Text(
                    if (sleepTimerActive) sleepTimerLabel else "定时",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            IconButton(onClick = onToggle, modifier = Modifier.size(OrbitSpacing.minTouchTarget)) {
                Icon(
                    imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (isPlaying) "暂停" else "继续播放",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaybackControls(
    playbackStatus: String,
    playbackController: PlaybackController,
    controllerConnected: Boolean,
    snapshot: PlaybackUiState,
    speedMenuExpanded: Boolean,
    onSpeedMenuExpanded: (Boolean) -> Unit
) {
    val duration = snapshot.durationMs
    val remaining = PlaybackStateRules.remainingDurationMs(duration, snapshot.currentPositionMs)
    val progress = if (duration != null && duration > 0L) (snapshot.currentPositionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f
    val hasMedia = snapshot.mediaId != null
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("播放状态", style = MaterialTheme.typography.titleMedium)
            Text(playbackStatus.ifBlank { when {
                !hasMedia -> "当前没有播放内容"
                snapshot.isPlaying -> "正在播放"
                snapshot.playbackState == Player.STATE_ENDED -> "播放完成"
                snapshot.playbackState == Player.STATE_BUFFERING -> "正在加载音频"
                else -> "已暂停"
            } }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            var sliderValue by remember(snapshot.mediaId) { mutableFloatStateOf(progress) }
            var isDragging by remember(snapshot.mediaId) { mutableStateOf(false) }
            LaunchedEffect(progress, isDragging) {
                if (!isDragging) sliderValue = progress
            }
            OrbitProgressSlider(
                value = sliderValue,
                dragging = isDragging,
                enabled = controllerConnected && duration != null && duration > 0L,
                thumbColor = MaterialTheme.colorScheme.primary,
                activeColor = MaterialTheme.colorScheme.primary,
                inactiveColor = MaterialTheme.colorScheme.primaryContainer,
                onValueChange = { fraction -> sliderValue = fraction; isDragging = true },
                onValueChangeFinished = {
                    if (duration != null && duration > 0L) playbackController.seekTo(PolishRules.dragPositionMs(sliderValue, duration))
                    isDragging = false
                }
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatDuration(if (isDragging) PolishRules.dragPositionMs(sliderValue, duration) else snapshot.currentPositionMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("总时长 ${duration?.let { formatDuration(it) } ?: "--:--"} · 剩余 ${remaining?.let { formatDuration(it) } ?: "--:--"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                OutlinedButton(enabled = controllerConnected && hasMedia, onClick = { playbackController.seekToPrevious() }) { Text("上一段") }
                Button(enabled = controllerConnected && hasMedia, onClick = {
                    if (snapshot.isPlaying) playbackController.pause() else {
                        if (snapshot.playbackState == Player.STATE_ENDED) playbackController.seekTo(0L)
                        playbackController.play()
                    }
                }) { Text(if (snapshot.isPlaying) "暂停" else "继续") }
                OutlinedButton(enabled = controllerConnected && hasMedia, onClick = { playbackController.seekToNext() }) { Text("下一段") }
                Box {
                    OutlinedButton(enabled = controllerConnected, onClick = { onSpeedMenuExpanded(true) }) { Text("速度 ${PagePresentationRules.speedLabel(snapshot.speed)}") }
                    DropdownMenu(expanded = speedMenuExpanded, onDismissRequest = { onSpeedMenuExpanded(false) }) {
                        PlaybackStateRules.supportedSpeeds.forEach { speed ->
                            DropdownMenuItem(text = { Text(PagePresentationRules.speedLabel(speed)) }, onClick = {
                                playbackController.setPlaybackSpeed(speed)
                                onSpeedMenuExpanded(false)
                            })
                        }
                    }
                }
            }
        }
    }
}


@Composable
private fun SmallPlaybackStatusIcon(isPlaying: Boolean, label: String, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(Modifier.pressSpring(interactionSource).clip(CircleShape).background(OrbitColors.navy800).border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape).clickable(interactionSource = interactionSource, indication = ripple()) { onClick() }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = label, tint = Color.White, modifier = Modifier.size(24.dp))
        Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FullPlayerPage(
    title: String,
    subtitle: String,
    playbackController: PlaybackController,
    controllerConnected: Boolean,
    snapshot: PlaybackUiState,
    sleepTimerLabel: String = "睡眠定时",
    sleepTimerActive: Boolean = false,
    onSleepTimer: () -> Unit = {},
    onBack: () -> Unit
) {
    val duration = snapshot.durationMs
    val progress = if (duration != null && duration > 0L) (snapshot.currentPositionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f
    var sliderValue by remember(snapshot.mediaId) { mutableFloatStateOf(progress) }
    var isDragging by remember(snapshot.mediaId) { mutableStateOf(false) }
    LaunchedEffect(progress, isDragging) { if (!isDragging) sliderValue = progress }
    Box(Modifier.fillMaxSize().background(OrbitGradients.player)) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = OrbitSpacing.page, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                IconButton(onClick = onBack) { Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "收起播放页", tint = Color.White) }
                SmallPlaybackStatusIcon(isPlaying = snapshot.isPlaying, label = if (snapshot.isPlaying) "暂停" else "播放", onClick = {
                    if (snapshot.isPlaying) playbackController.pause() else {
                        if (snapshot.playbackState == Player.STATE_ENDED) playbackController.seekTo(0L)
                        playbackController.play()
                    }
                })
                Text(if (snapshot.isPlaying) "正在播放" else "已暂停", color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(48.dp))
            OrbitWaveBars(isPlaying = snapshot.isPlaying)
            Spacer(Modifier.height(8.dp))
            Text(title, color = Color.White, style = MaterialTheme.typography.headlineMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(subtitle, color = Color.White.copy(alpha = 0.84f), style = MaterialTheme.typography.bodyMedium)
            OrbitProgressSlider(
                value = sliderValue,
                dragging = isDragging,
                enabled = controllerConnected && duration != null && duration > 0L,
                thumbColor = Color.White,
                activeColor = Color.White,
                inactiveColor = Color.White.copy(alpha = 0.3f),
                onValueChange = { sliderValue = it; isDragging = true },
                onValueChangeFinished = {
                    if (duration != null && duration > 0L) playbackController.seekTo(PolishRules.dragPositionMs(sliderValue, duration))
                    isDragging = false
                }
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatDuration(if (isDragging) PolishRules.dragPositionMs(sliderValue, duration) else snapshot.currentPositionMs), color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall)
                Text(duration?.let { formatDuration(it) } ?: "--:--", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                IconButton(enabled = controllerConnected, onClick = { playbackController.seekToPrevious() }, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "上一段", tint = Color.White.copy(alpha = if (controllerConnected) 1f else 0.35f), modifier = Modifier.size(36.dp))
                }
                Seek15Button(forward = false, enabled = controllerConnected, contentColor = Color.White, containerColor = Color.White.copy(alpha = 0.14f), onClick = { playbackController.seekBy(-15_000L) })
                Spacer(Modifier.width(4.dp))
                val playInteraction = remember { MutableInteractionSource() }
                Box(Modifier.pressSpring(playInteraction).size(72.dp).clip(CircleShape).background(Color.White.copy(alpha = if (controllerConnected) 1f else 0.45f)).clickable(interactionSource = playInteraction, indication = ripple(), enabled = controllerConnected) {
                    if (snapshot.isPlaying) playbackController.pause() else {
                        if (snapshot.playbackState == Player.STATE_ENDED) playbackController.seekTo(0L)
                        playbackController.play()
                    }
                }, contentAlignment = Alignment.Center) {
                    Icon(if (snapshot.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (snapshot.isPlaying) "暂停" else "继续播放", tint = OrbitColors.navy800, modifier = Modifier.size(40.dp))
                }
                Spacer(Modifier.width(4.dp))
                Seek15Button(forward = true, enabled = controllerConnected, contentColor = Color.White, containerColor = Color.White.copy(alpha = 0.14f), onClick = { playbackController.seekBy(15_000L) })
                IconButton(enabled = controllerConnected, onClick = { playbackController.seekToNext() }, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "下一段", tint = Color.White.copy(alpha = if (controllerConnected) 1f else 0.35f), modifier = Modifier.size(36.dp))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                PlaybackStateRules.supportedSpeeds.forEach { speed ->
                    val selected = kotlin.math.abs(snapshot.speed - speed) < 0.01f
                    val chipInteraction = remember(speed) { MutableInteractionSource() }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.pressSpring(chipInteraction).padding(horizontal = 4.dp).clip(MaterialTheme.shapes.extraLarge)
                            .background(if (selected) Color.White.copy(alpha = if (controllerConnected) 1f else 0.45f) else Color.White.copy(alpha = if (controllerConnected) 0.18f else 0.08f)).border(1.dp, Color.White.copy(alpha = if (selected) 0.55f else 0.28f), MaterialTheme.shapes.extraLarge)
                            .heightIn(min = OrbitSpacing.minTouchTarget)
                            .clickable(interactionSource = chipInteraction, indication = ripple(), enabled = controllerConnected) { playbackController.setPlaybackSpeed(speed) }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) { Text(PagePresentationRules.speedLabel(speed), color = (if (selected) OrbitColors.navy800 else Color.White).copy(alpha = if (controllerConnected) 1f else 0.5f), style = MaterialTheme.typography.bodyMedium) }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                val sleepInteraction = remember { MutableInteractionSource() }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.pressSpring(sleepInteraction).clip(MaterialTheme.shapes.extraLarge)
                        .background(Color.White.copy(alpha = if (sleepTimerActive) 1f else 0.18f))
                        .border(1.dp, Color.White.copy(alpha = 0.35f), MaterialTheme.shapes.extraLarge)
                        .heightIn(min = OrbitSpacing.minTouchTarget)
                        .clickable(interactionSource = sleepInteraction, indication = ripple()) { onSleepTimer() }
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Text(
                        sleepTimerLabel,
                        color = if (sleepTimerActive) OrbitColors.navy800 else Color.White,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SleepTimerDialog(
    state: SleepTimerUiState,
    segmentRemainingMs: Long,
    onDismiss: () -> Unit
) {
    var customMinutes by remember { mutableStateOf("") }
    var customError by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = { Text("睡眠定时") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (state.isActive) "当前：${state.label()}。暂停播放时不倒计时。" else "到时自动暂停。暂停播放时不倒计时。",
                    style = MaterialTheme.typography.bodyMedium
                )
                SleepTimer.optionsMinutes.forEach { minutes ->
                    TextButton(onClick = { SleepTimer.setMinutes(minutes); onDismiss() }) {
                        Text("$minutes 分钟后停止")
                    }
                }
                TextButton(onClick = { SleepTimer.setSegmentEnd(); onDismiss() }) {
                    Text("本段结束停止")
                }
                OutlinedTextField(
                    value = customMinutes,
                    onValueChange = {
                        customMinutes = it.filter { ch -> ch.isDigit() }.take(3)
                        customError = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("自定义分钟") },
                    placeholder = { Text("1 到 180") },
                    singleLine = true,
                    isError = customError != null,
                    supportingText = { customError?.let { Text(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                TextButton(onClick = {
                    val minutes = SleepTimer.parseCustomMinutes(customMinutes)
                    if (minutes == null) {
                        customError = "请输入 1 到 180 的整数分钟"
                    } else {
                        SleepTimer.setMinutes(minutes)
                        onDismiss()
                    }
                }) {
                    Text("按自定义分钟停止")
                }
                if (state.isActive) {
                    TextButton(onClick = { SleepTimer.extend(segmentRemainingMs); onDismiss() }) {
                        Text("延长 10 分钟")
                    }
                    TextButton(onClick = { SleepTimer.cancel(); onDismiss() }) {
                        Text("取消定时")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

private fun formatDuration(durationMs: Long): String {
    val seconds = durationMs.coerceAtLeast(0L) / 1000L
    val hours = seconds / 3600L
    val minutes = (seconds % 3600L) / 60L
    val remainder = seconds % 60L
    return if (hours > 0L) "%d:%02d:%02d".format(hours, minutes, remainder) else "%02d:%02d".format(minutes, remainder)
}





private fun saveMp3(context: Context, file: File, name: String): Uri? {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, "audio/mpeg")
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/ORBIT-AUDIO")
        }
    }
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
    try {
        resolver.openOutputStream(uri)?.use { output ->
            file.inputStream().use { it.copyTo(output) }
        } ?: run {
            resolver.delete(uri, null, null)
            return null
        }
    } catch (error: Exception) {
        resolver.delete(uri, null, null)
        throw error
    }
    return uri
}

private fun formatTime(timestamp: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(timestamp))

private fun formatBytes(bytes: Long): String =
    if (bytes < 1024L) "$bytes B" else String.format("%.1f KB", bytes / 1024.0)

private fun statusLabel(status: String): String = when (status) {
    AudioItemStatus.GENERATING -> "生成中"
    AudioItemStatus.COMPLETED -> "已完成"
    AudioItemStatus.PARTIAL -> "部分完成"
    AudioItemStatus.INTERRUPTED -> "已中断"
    AudioItemStatus.FAILED -> "失败"
    AudioItemStatus.LOCAL_ONLY -> "仅本地"
    else -> status
}

