package com.orbit.voice

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.io.IOException
import java.util.UUID

class AudioRepository(
    private val database: AudioDatabase,
    private val fileStore: AudioFileStore
) {
    constructor(context: Context) : this(
        AudioDatabase.getInstance(context),
        AudioFileStore(context)
    )

    private val dao = database.audioDao()

    fun observeItems(): Flow<List<AudioItemEntity>> = dao.observeItems()

    fun observeSearchItems(query: String): Flow<List<AudioItemEntity>> {
        val pattern = LibrarySearchRules.likePattern(query) ?: return dao.observeItems()
        return dao.observeSearchItems(pattern)
    }

    suspend fun setPinned(audioItemId: String, pinned: Boolean) {
        dao.setPinnedAt(audioItemId, if (pinned) System.currentTimeMillis() else null)
    }

    fun observeSegments(audioItemId: String): Flow<List<AudioSegmentEntity>> =
        dao.observeSegments(audioItemId)

    suspend fun createItem(title: String, totalSegments: Int): AudioItemEntity =
        createItem(title, List(totalSegments) { "" })

    suspend fun createItem(
        title: String,
        segmentTexts: List<String>,
        initialStatus: String = AudioItemStatus.GENERATING
    ): AudioItemEntity {
        val totalSegments = segmentTexts.size
        require(totalSegments > 0) { "文章没有可生成的分段" }
        val now = System.currentTimeMillis()
        val cleanTitle = title.trim().ifBlank { "未命名朗读" }.take(60)
        val item = AudioItemEntity(
            id = UUID.randomUUID().toString(),
            title = cleanTitle,
            createdAt = now,
            updatedAt = now,
            status = initialStatus,
            totalSegments = totalSegments,
            completedSegments = 0
        )
        database.withTransaction {
            dao.insertItem(item)
            dao.insertSegments(
                (1..totalSegments).map { index ->
                    AudioSegmentEntity(
                        id = "${item.id}-$index",
                        audioItemId = item.id,
                        segmentIndex = index,
                        relativePath = fileStore.relativePathFor(item.id, index),
                        status = AudioSegmentStatus.PENDING,
                        fileSizeBytes = 0L,
                        durationMs = null,
                        createdAt = now,
                        segmentText = segmentTexts[index - 1],
                        segmentTitle = SegmentTitles.localTitle(segmentTexts[index - 1], index),
                        segmentSummary = SegmentTitles.localSummary(segmentTexts[index - 1]),
                        segmentTitleSource = SegmentTitleSource.LOCAL
                    )
                }
            )
        }
        return item
    }

    /**
     * Persists each response immediately. If the process stops after the atomic
     * file move but before the Room insert, reconcile() can recover the segment.
     */
    suspend fun saveSegment(
        audioItemId: String,
        segmentIndex: Int,
        bytes: ByteArray
    ): AudioSegmentEntity {
        val item = dao.getItem(audioItemId) ?: throw IllegalStateException("音频内容记录不存在")
        require(segmentIndex in 1..item.totalSegments) { "分段编号超出内容范围" }

        val expectedPath = fileStore.relativePathFor(audioItemId, segmentIndex)
        val expectedFile = fileStore.resolveRelativePath(expectedPath)
        val existing = dao.getSegment(audioItemId, segmentIndex)

        val stored = if (expectedFile.exists()) {
            if (!fileStore.isValidMp3(expectedFile)) {
                throw IOException("目标分段文件已存在但校验失败，拒绝覆盖")
            }
            StoredAudioFile(expectedPath, expectedFile, expectedFile.length())
        } else {
            fileStore.writeSegment(audioItemId, segmentIndex, bytes)
        }

        val segment = AudioSegmentEntity(
            id = existing?.id ?: "$audioItemId-$segmentIndex",
            audioItemId = audioItemId,
            segmentIndex = segmentIndex,
            relativePath = stored.relativePath,
            status = AudioSegmentStatus.COMPLETED,
            fileSizeBytes = stored.sizeBytes,
            durationMs = existing?.durationMs,
            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            segmentText = existing?.segmentText.orEmpty(),
            segmentTitle = existing?.segmentTitle?.ifBlank {
                SegmentTitles.localTitle(existing?.segmentText.orEmpty(), segmentIndex)
            } ?: SegmentTitles.localTitle("", segmentIndex),
            segmentSummary = existing?.segmentSummary.orEmpty(),
            segmentTitleSource = existing?.segmentTitleSource ?: SegmentTitleSource.LOCAL,
            titleManuallyEdited = existing?.titleManuallyEdited ?: false,
            failureReason = null,
            attemptCount = maxOf(existing?.attemptCount ?: 0, 1),
            lastAttemptAt = System.currentTimeMillis()
        )
        if (existing == null) dao.insertSegment(segment) else dao.updateSegment(segment)
        refreshItemCounts(audioItemId, AudioItemStatus.GENERATING)
        return segment
    }

    suspend fun completeGeneration(audioItemId: String) {
        refreshItemCounts(audioItemId, null)
    }

    suspend fun recordSegmentAttempt(audioItemId: String, segmentIndex: Int) {
        val existing = dao.getSegment(audioItemId, segmentIndex) ?: return
        dao.updateSegment(
            existing.copy(
                status = AudioSegmentStatus.PENDING,
                failureReason = null,
                attemptCount = existing.attemptCount + 1,
                lastAttemptAt = System.currentTimeMillis()
            )
        )
        refreshItemCounts(audioItemId, AudioItemStatus.GENERATING)
    }

    suspend fun updateSegmentText(audioItemId: String, segmentIndex: Int, text: String) {
        val existing = dao.getSegment(audioItemId, segmentIndex) ?: return
        if (existing.status == AudioSegmentStatus.COMPLETED) return
        val cleanText = text.trim()
        dao.updateSegment(
            if (existing.titleManuallyEdited) {
                existing.copy(segmentText = cleanText)
            } else {
                existing.copy(
                    segmentText = cleanText,
                    segmentTitle = SegmentTitles.localTitle(cleanText, segmentIndex),
                    segmentSummary = SegmentTitles.localSummary(cleanText),
                    segmentTitleSource = SegmentTitleSource.LOCAL
                )
            }
        )
    }

    suspend fun updateSegmentTitle(
        audioItemId: String,
        segmentIndex: Int,
        title: String,
        summary: String
    ) {
        val existing = dao.getSegment(audioItemId, segmentIndex) ?: return
        val cleanTitle = SegmentTitles.clean(title).take(32)
        dao.updateSegment(
            if (cleanTitle.isBlank()) {
                existing.copy(
                    segmentTitle = SegmentTitles.localTitle(existing.segmentText, segmentIndex),
                    segmentSummary = SegmentTitles.localSummary(existing.segmentText),
                    segmentTitleSource = SegmentTitleSource.LOCAL,
                    titleManuallyEdited = false
                )
            } else {
                existing.copy(
                    segmentTitle = cleanTitle,
                    segmentSummary = SegmentTitles.clean(summary).take(120),
                    segmentTitleSource = SegmentTitleSource.MANUAL,
                    titleManuallyEdited = true
                )
            }
        )
    }

    /** Applies a validated cloud batch. Manual titles always win. */
    suspend fun applyCloudTitles(audioItemId: String, titles: List<CloudSegmentTitle>) {
        val byIndex = titles.associateBy { it.segmentIndex }
        database.withTransaction {
            for (segment in dao.getSegments(audioItemId)) {
                val cloud = byIndex[segment.segmentIndex] ?: continue
                val updated = SegmentTitles.applyCloudTitle(segment, cloud)
                if (updated != segment) dao.updateSegment(updated)
            }
        }
    }

    suspend fun markSegmentFailed(audioItemId: String, segmentIndex: Int, reason: String) {
        val existing = dao.getSegment(audioItemId, segmentIndex) ?: return
        dao.updateSegment(
            existing.copy(
                status = AudioSegmentStatus.FAILED,
                failureReason = reason.trim().take(300).ifBlank { "生成失败，请稍后重试" },
                lastAttemptAt = System.currentTimeMillis()
            )
        )
        refreshItemCounts(audioItemId, null, interrupted = false)
    }

    suspend fun markGenerationFailed(audioItemId: String) {
        // Only segments that were actually attempted are marked FAILED.
        // Untried segments stay PENDING so they can be continued later.
        refreshItemCounts(audioItemId, null, interrupted = false)
    }

    suspend fun markGenerationInterrupted(audioItemId: String) {
        dao.updatePendingSegmentStatuses(
            audioItemId, AudioSegmentStatus.PENDING, AudioSegmentStatus.INTERRUPTED
        )
        refreshItemCounts(audioItemId, null, interrupted = true)
    }

    suspend fun deleteItem(audioItemId: String) {
        val item = dao.getItem(audioItemId) ?: return
        // Delete files first. A crash before the DB delete leaves a retryable row.
        if (!fileStore.deleteContent(item.id)) {
            throw IOException("无法完整删除该内容的音频文件，请重试")
        }
        dao.deleteItemById(item.id) // FK CASCADE removes all segment rows in Room.
    }

    suspend fun getItem(audioItemId: String): AudioItemEntity? = dao.getItem(audioItemId)

    suspend fun getSegments(audioItemId: String): List<AudioSegmentEntity> =
        dao.getSegments(audioItemId)

    suspend fun resolvePlayableFile(segment: AudioSegmentEntity): File? {
        if (segment.status != AudioSegmentStatus.COMPLETED) return null
        val expected = fileStore.relativePathFor(segment.audioItemId, segment.segmentIndex)
        if (segment.relativePath != expected) return null
        val file = runCatching { fileStore.resolveRelativePath(segment.relativePath) }.getOrNull()
            ?: return null
        return file.takeIf { fileStore.isValidMp3(it) }
    }

    /**
     * Repairs the file/Room boundary after interruption. Expected files are
     * recovered into Room; missing or unsafe paths are never opened or deleted.
     * Unreferenced final files are intentionally not swept automatically.
     */
    suspend fun reconcile() {
        fileStore.cleanupTemporaryFiles()
        val items = dao.getAllItems()
        for (item in items) {
            val before = dao.getSegments(item.id).associateBy { it.segmentIndex }
            for (index in 1..item.totalSegments) {
                val expectedPath = fileStore.relativePathFor(item.id, index)
                val expectedFile = fileStore.resolveRelativePath(expectedPath)
                val current = before[index]
                if (expectedFile.isFile && fileStore.isValidMp3(expectedFile)) {
                    val recovered = AudioSegmentEntity(
                        id = current?.id ?: "${item.id}-$index",
                        audioItemId = item.id,
                        segmentIndex = index,
                        relativePath = expectedPath,
                        status = AudioSegmentStatus.COMPLETED,
                        fileSizeBytes = expectedFile.length(),
                        durationMs = current?.durationMs,
                        createdAt = current?.createdAt ?: expectedFile.lastModified(),
                        segmentText = current?.segmentText.orEmpty(),
                        segmentTitle = current?.segmentTitle?.ifBlank {
                            SegmentTitles.localTitle(current?.segmentText.orEmpty(), index)
                        } ?: SegmentTitles.localTitle("", index),
                        segmentSummary = current?.segmentSummary.orEmpty(),
                        segmentTitleSource = current?.segmentTitleSource ?: SegmentTitleSource.LOCAL,
                        titleManuallyEdited = current?.titleManuallyEdited ?: false,
                        failureReason = null,
                        attemptCount = current?.attemptCount ?: 0,
                        lastAttemptAt = current?.lastAttemptAt
                    )
                    if (current == null) {
                        dao.insertSegment(recovered)
                    } else if (current != recovered) {
                        dao.updateSegment(recovered)
                    }
                } else if (current != null && current.segmentTitle.isBlank() && current.segmentText.isNotBlank()) {
                    dao.updateSegment(
                        current.copy(
                            segmentTitle = SegmentTitles.localTitle(current.segmentText, index),
                            segmentSummary = current.segmentSummary.ifBlank {
                                SegmentTitles.localSummary(current.segmentText)
                            },
                            segmentTitleSource = if (current.titleManuallyEdited) {
                                SegmentTitleSource.MANUAL
                            } else {
                                SegmentTitleSource.LOCAL
                            }
                        )
                    )
                } else if (current?.status == AudioSegmentStatus.COMPLETED) {
                    dao.updateSegment(current.copy(status = AudioSegmentStatus.MISSING))
                } else if (current?.status == AudioSegmentStatus.PENDING &&
                    item.status == AudioItemStatus.GENERATING
                ) {
                    dao.updateSegment(current.copy(status = AudioSegmentStatus.INTERRUPTED))
                }
            }

            val after = dao.getSegments(item.id)
            val completed = after.count { segment ->
                segment.status == AudioSegmentStatus.COMPLETED &&
                    segment.relativePath == fileStore.relativePathFor(item.id, segment.segmentIndex) &&
                    fileStore.isValidMp3(
                        runCatching { fileStore.resolveRelativePath(segment.relativePath) }.getOrNull()
                            ?: File("")
                    )
            }
            val nextStatus = when {
                completed == item.totalSegments -> AudioItemStatus.COMPLETED
                item.status == AudioItemStatus.GENERATING ->
                    if (completed > 0) AudioItemStatus.PARTIAL else AudioItemStatus.INTERRUPTED
                item.status == AudioItemStatus.COMPLETED ->
                    if (completed > 0) AudioItemStatus.PARTIAL else AudioItemStatus.FAILED
                item.status == AudioItemStatus.INTERRUPTED && completed > 0 -> AudioItemStatus.PARTIAL
                item.status == AudioItemStatus.PARTIAL && completed == 0 -> AudioItemStatus.FAILED
                else -> item.status
            }
            if (nextStatus != item.status || completed != item.completedSegments) {
                dao.updateItem(
                    item.copy(
                        status = nextStatus,
                        completedSegments = completed,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    private suspend fun refreshItemCounts(
        audioItemId: String,
        forcedStatus: String?,
        interrupted: Boolean = false
    ) {
        val item = dao.getItem(audioItemId) ?: return
        val completed = dao.countSegments(audioItemId, AudioSegmentStatus.COMPLETED)
        val status = forcedStatus ?: AudioItemStatus.afterGeneration(
            completedSegments = completed,
            totalSegments = item.totalSegments,
            interrupted = interrupted
        )
        dao.updateItem(
            item.copy(
                status = status,
                completedSegments = completed,
                updatedAt = System.currentTimeMillis()
            )
        )
    }
}
