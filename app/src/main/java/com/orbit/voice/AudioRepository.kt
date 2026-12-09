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

    fun observeSegments(audioItemId: String): Flow<List<AudioSegmentEntity>> =
        dao.observeSegments(audioItemId)

    suspend fun createItem(title: String, totalSegments: Int): AudioItemEntity =
        insertItem(title, List(totalSegments) { null })

    suspend fun createItem(title: String, segmentTexts: List<String>): AudioItemEntity {
        require(segmentTexts.isNotEmpty()) { "文章没有可生成的分段" }
        require(segmentTexts.all { it.isNotBlank() }) { "分段原文不能为空" }
        return insertItem(title, segmentTexts)
    }

    private suspend fun insertItem(title: String, segmentTexts: List<String?>): AudioItemEntity {
        require(segmentTexts.isNotEmpty()) { "文章没有可生成的分段" }
        val now = System.currentTimeMillis()
        val cleanTitle = title.trim().ifBlank { "未命名朗读" }.take(60)
        val item = AudioItemEntity(
            id = UUID.randomUUID().toString(),
            title = cleanTitle,
            createdAt = now,
            updatedAt = now,
            status = AudioItemStatus.GENERATING,
            totalSegments = segmentTexts.size,
            completedSegments = 0
        )
        database.withTransaction {
            dao.insertItem(item)
            dao.insertSegments(
                segmentTexts.mapIndexed { offset, text ->
                    val index = offset + 1
                    AudioSegmentEntity(
                        id = "${item.id}-$index",
                        audioItemId = item.id,
                        segmentIndex = index,
                        relativePath = fileStore.relativePathFor(item.id, index),
                        status = AudioSegmentStatus.PENDING,
                        fileSizeBytes = 0L,
                        durationMs = null,
                        createdAt = now,
                        sourceText = text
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
            sourceText = existing?.sourceText
        )
        if (existing == null) dao.insertSegment(segment) else dao.updateSegment(segment)
        refreshItemCounts(audioItemId, AudioItemStatus.GENERATING)
        return segment
    }

    suspend fun completeGeneration(audioItemId: String) {
        refreshItemCounts(audioItemId, null)
    }

    suspend fun markSegmentFailed(audioItemId: String, segmentIndex: Int) {
        val segment = dao.getSegment(audioItemId, segmentIndex) ?: return
        if (segment.status == AudioSegmentStatus.COMPLETED) return
        dao.updateSegment(segment.copy(status = AudioSegmentStatus.FAILED))
        refreshItemCounts(audioItemId, null, interrupted = false)
    }

    suspend fun markItemGenerating(audioItemId: String) {
        val item = dao.getItem(audioItemId) ?: return
        if (item.status == AudioItemStatus.GENERATING) return
        dao.updateItem(item.copy(status = AudioItemStatus.GENERATING, updatedAt = System.currentTimeMillis()))
    }

    /**
     * User stop: the in-flight segment and every still-PENDING segment become
     * INTERRUPTED. COMPLETED audio is left unchanged.
     */
    suspend fun markResumeInterrupted(audioItemId: String, inFlightSegmentIndex: Int?) {
        if (inFlightSegmentIndex != null) {
            val segment = dao.getSegment(audioItemId, inFlightSegmentIndex)
            if (segment != null && segment.status != AudioSegmentStatus.COMPLETED) {
                dao.updateSegment(segment.copy(status = AudioSegmentStatus.INTERRUPTED))
            }
        }
        dao.updatePendingSegmentStatuses(
            audioItemId, AudioSegmentStatus.PENDING, AudioSegmentStatus.INTERRUPTED
        )
        refreshItemCounts(audioItemId, null, interrupted = true)
    }

    suspend fun markGenerationFailed(audioItemId: String) {
        dao.updatePendingSegmentStatuses(
            audioItemId, AudioSegmentStatus.PENDING, AudioSegmentStatus.FAILED
        )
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
        if (!fileStore.deleteContent(item.id)) {
            throw IOException("无法完整删除该内容的音频文件，请重试")
        }
        dao.deleteItemById(item.id)
    }

    suspend fun getItem(audioItemId: String): AudioItemEntity? = dao.getItem(audioItemId)

    suspend fun getSegments(audioItemId: String): List<AudioSegmentEntity> =
        dao.getSegments(audioItemId)

    suspend fun resolvePlayableFile(segment: AudioSegmentEntity): File? {
        if (segment.status != AudioSegmentStatus.COMPLETED) return null
        return runCatching {
            val file = fileStore.resolveRelativePath(segment.relativePath)
            if (file.isFile && fileStore.isValidMp3(file)) file else null
        }.getOrNull()
    }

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
                        sourceText = current?.sourceText
                    )
                    if (current == null) {
                        dao.insertSegment(recovered)
                    } else if (current != recovered) {
                        dao.updateSegment(recovered)
                    }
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
