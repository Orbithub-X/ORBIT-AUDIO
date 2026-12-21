package com.orbit.voice

import android.content.Context
import androidx.room.withTransaction
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class DataExportResult(val itemCount: Int, val segmentFileCount: Int, val missingFileCount: Int)
data class DataImportResult(val itemCount: Int, val segmentFileCount: Int, val duplicateCount: Int)

/**
 * Exports and imports the complete local library as one ZIP package.
 * Import writes only under fresh IDs. Any failure removes the files and rows
 * created by that import, leaving pre existing data untouched.
 */
class DataTransferManager(context: Context) {
    private val appContext = context.applicationContext
    private val database = AudioDatabase.getInstance(appContext)
    private val fileStore = AudioFileStore(appContext)

    suspend fun exportTo(output: OutputStream): DataExportResult {
        val items = database.audioDao().getAllItems()
        val segmentsByItem = database.audioDao().getAllSegments().groupBy { it.audioItemId }
        val progressByItem = database.playbackProgressDao().getAll().associateBy { it.audioItemId }
        var fileCount = 0
        var missingCount = 0
        val filesToWrite = mutableListOf<Pair<String, File>>()

        val transferItems = items.map { item ->
            val segments = segmentsByItem[item.id].orEmpty().sortedBy { it.segmentIndex }
            // Older or interrupted rows may be incomplete. Export a complete
            // segment list so the package can always be imported again.
            val byIndex = segments.associateBy { it.segmentIndex }
            val transferSegments = (1..item.totalSegments).map { index ->
                val segment = byIndex[index]
                val expectedPath = fileStore.relativePathFor(item.id, index)
                val file = runCatching { fileStore.resolveRelativePath(expectedPath) }.getOrNull()
                val hasValidFile = segment?.status == AudioSegmentStatus.COMPLETED &&
                    segment.relativePath == expectedPath && file != null && fileStore.isValidMp3(file)
                if (segment?.status == AudioSegmentStatus.COMPLETED && !hasValidFile) missingCount++
                if (hasValidFile) {
                    fileCount++
                    filesToWrite += DataTransferRules.expectedFileEntry(item.id, index) to file!!
                    TransferSegment(
                        segmentIndex = index,
                        status = AudioSegmentStatus.COMPLETED,
                        fileEntry = DataTransferRules.expectedFileEntry(item.id, index),
                        fileSizeBytes = file!!.length(),
                        durationMs = segment!!.durationMs,
                        createdAt = segment!!.createdAt,
                        segmentText = segment!!.segmentText,
                        failureReason = null,
                        attemptCount = segment!!.attemptCount,
                        lastAttemptAt = segment!!.lastAttemptAt,
                        segmentTitle = segment!!.segmentTitle,
                        segmentSummary = segment!!.segmentSummary,
                        segmentTitleSource = segment!!.segmentTitleSource,
                        titleManuallyEdited = segment!!.titleManuallyEdited
                    )
                } else {
                    TransferSegment(
                        segmentIndex = index,
                        status = when (segment?.status) {
                            AudioSegmentStatus.COMPLETED -> AudioSegmentStatus.MISSING
                            null -> AudioSegmentStatus.INTERRUPTED
                            else -> segment.status
                        },
                        fileEntry = null,
                        fileSizeBytes = 0L,
                        durationMs = segment?.durationMs,
                        createdAt = segment?.createdAt ?: item.createdAt,
                        segmentText = segment?.segmentText.orEmpty(),
                        failureReason = segment?.failureReason,
                        attemptCount = segment?.attemptCount ?: 0,
                        lastAttemptAt = segment?.lastAttemptAt,
                        segmentTitle = segment?.segmentTitle.orEmpty(),
                        segmentSummary = segment?.segmentSummary.orEmpty(),
                        segmentTitleSource = segment?.segmentTitleSource ?: SegmentTitleSource.LOCAL,
                        titleManuallyEdited = segment?.titleManuallyEdited ?: false
                    )
                }
            }
            TransferItem(
                id = item.id,
                title = item.title,
                createdAt = item.createdAt,
                updatedAt = item.updatedAt,
                status = item.status,
                totalSegments = item.totalSegments,
                segments = transferSegments,
                progress = progressByItem[item.id]?.let {
                    TransferProgress(it.segmentIndex, it.positionMs, it.playbackSpeed, it.wasPlaying, it.updatedAt)
                }
            )
        }

        val manifest = TransferManifest(
            formatVersion = DataTransferRules.FORMAT_VERSION,
            exportedAt = System.currentTimeMillis(),
            items = transferItems
        )
        DataTransferRules.validate(manifest)
        ZipOutputStream(output.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(DataTransferRules.MANIFEST_ENTRY))
            zip.write(TransferManifestCodec.encode(manifest).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            for ((entryName, file) in filesToWrite) {
                zip.putNextEntry(ZipEntry(entryName))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return DataExportResult(items.size, fileCount, missingCount)
    }

    suspend fun importFrom(input: InputStream): DataImportResult {
        val stagingDir = File(appContext.cacheDir, "orbit-import-${UUID.randomUUID()}")
        val createdItemIds = mutableListOf<String>()
        try {
            if (!stagingDir.mkdirs()) throw IOException("无法创建导入临时目录")
            val stagedFiles = readPackage(input, stagingDir)
            val manifestFile = stagedFiles[DataTransferRules.MANIFEST_ENTRY]
                ?: throw IllegalArgumentException("数据包缺少 manifest.json")
            val manifest = TransferManifestCodec.decode(manifestFile.readText(Charsets.UTF_8))
            validatePackageFiles(manifest, stagedFiles)

            val existingIds = database.audioDao().getAllItems().map { it.id }.toSet()
            var duplicateCount = 0
            var importedFiles = 0
            val prepared = manifest.items.map { item ->
                val newId = UUID.randomUUID().toString()
                createdItemIds += newId
                val duplicate = item.id in existingIds
                if (duplicate) duplicateCount++
                PreparedImport(item, newId, duplicate)
            }

            // Write audio first under fresh IDs. Existing directories are never touched.
            for (preparedItem in prepared) {
                for (segment in preparedItem.source.segments) {
                    val entry = segment.fileEntry ?: continue
                    val staged = stagedFiles.getValue(entry)
                    fileStore.writeSegment(
                        preparedItem.newId,
                        segment.segmentIndex,
                        staged.readBytes()
                    )
                    importedFiles++
                }
            }

            database.withTransaction {
                for (preparedItem in prepared) {
                    val source = preparedItem.source
                    val completed = source.segments.count {
                        it.status == AudioSegmentStatus.COMPLETED
                    }
                    database.audioDao().insertItem(
                        AudioItemEntity(
                            id = preparedItem.newId,
                            title = DataTransferRules.importedTitle(source.title, preparedItem.duplicate),
                            createdAt = source.createdAt,
                            updatedAt = System.currentTimeMillis(),
                            status = DataTransferRules.importedItemStatus(source),
                            totalSegments = source.totalSegments,
                            completedSegments = completed
                        )
                    )
                    database.audioDao().insertSegments(source.segments.map { segment ->
                        AudioSegmentEntity(
                            id = "${preparedItem.newId}-${segment.segmentIndex}",
                            audioItemId = preparedItem.newId,
                            segmentIndex = segment.segmentIndex,
                            relativePath = fileStore.relativePathFor(
                                preparedItem.newId, segment.segmentIndex
                            ),
                            status = segment.status,
                            fileSizeBytes = if (segment.fileEntry == null) 0L else segment.fileSizeBytes,
                            durationMs = segment.durationMs,
                            createdAt = segment.createdAt,
                            segmentText = segment.segmentText,
                            failureReason = segment.failureReason,
                            attemptCount = segment.attemptCount,
                            lastAttemptAt = segment.lastAttemptAt,
                            segmentTitle = segment.segmentTitle.ifBlank {
                                SegmentTitles.localTitle(segment.segmentText, segment.segmentIndex)
                            },
                            segmentSummary = segment.segmentSummary.ifBlank {
                                SegmentTitles.localSummary(segment.segmentText)
                            },
                            segmentTitleSource = segment.segmentTitleSource,
                            titleManuallyEdited = segment.titleManuallyEdited
                        )
                    })
                    source.progress?.let { progress ->
                        val speed = if (PlaybackStateRules.isSupportedSpeed(progress.playbackSpeed)) {
                            progress.playbackSpeed
                        } else {
                            1.0f
                        }
                        database.playbackProgressDao().upsert(
                            PlaybackProgressEntity(
                                audioItemId = preparedItem.newId,
                                segmentIndex = progress.segmentIndex,
                                positionMs = progress.positionMs,
                                playbackSpeed = speed,
                                wasPlaying = false,
                                updatedAt = progress.updatedAt
                            )
                        )
                    }
                }
            }
            return DataImportResult(prepared.size, importedFiles, duplicateCount)
        } catch (error: Exception) {
            rollback(createdItemIds)
            throw error
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    private data class PreparedImport(
        val source: TransferItem,
        val newId: String,
        val duplicate: Boolean
    )

    private fun readPackage(input: InputStream, stagingDir: File): Map<String, File> {
        val result = linkedMapOf<String, File>()
        var totalBytes = 0L
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                require(!entry.isDirectory) { "数据包不应包含目录记录" }
                require(DataTransferRules.isSafeEntryName(name)) { "数据包包含不安全或不支持的路径" }
                require(name !in result) { "数据包包含重复文件" }
                val limit = if (name == DataTransferRules.MANIFEST_ENTRY) {
                    DataTransferRules.MAX_MANIFEST_BYTES
                } else {
                    DataTransferRules.MAX_SEGMENT_BYTES
                }
                val target = File(stagingDir, "entry-${result.size}.bin")
                var entryBytes = 0L
                target.outputStream().use { out ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        entryBytes += read
                        totalBytes += read
                        require(entryBytes <= limit) { "数据包中单个文件过大" }
                        require(totalBytes <= DataTransferRules.MAX_PACKAGE_BYTES) { "数据包过大" }
                        out.write(buffer, 0, read)
                    }
                }
                require(entryBytes > 0) { "数据包包含空文件" }
                result[name] = target
                zip.closeEntry()
            }
        }
        require(result.isNotEmpty()) { "所选文件不是有效的 Orbit Audio 数据包" }
        return result
    }

    private fun validatePackageFiles(manifest: TransferManifest, stagedFiles: Map<String, File>) {
        val expected = mutableSetOf(DataTransferRules.MANIFEST_ENTRY)
        for (item in manifest.items) {
            for (segment in item.segments) {
                val entry = segment.fileEntry ?: continue
                expected += entry
                val file = stagedFiles[entry]
                    ?: throw IllegalArgumentException("数据包缺少 MP3 文件：$entry")
                require(file.length() == segment.fileSizeBytes) { "MP3 文件大小与清单不一致" }
                require(fileStore.isValidMp3(file)) { "数据包包含无效的 MP3 文件" }
            }
        }
        require(stagedFiles.keys == expected) { "数据包包含清单之外的文件" }
    }

    private suspend fun rollback(createdItemIds: List<String>) {
        for (itemId in createdItemIds) {
            runCatching { database.audioDao().deleteItemById(itemId) }
            runCatching { fileStore.deleteContent(itemId) }
        }
    }
}
