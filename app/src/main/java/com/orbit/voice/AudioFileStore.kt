package com.orbit.voice

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.UUID

data class StoredAudioFile(
    val relativePath: String,
    val file: File,
    val sizeBytes: Long
)

/**
 * Owns only files below filesDir/audio. Every path is canonicalized and checked
 * before it is read, written, or deleted.
 */
class AudioFileStore(context: Context) {
    private val appFilesDir = context.applicationContext.filesDir.canonicalFile
    private val audioRootPath = File(appFilesDir, "audio").absoluteFile
    private val audioRoot = audioRootPath.canonicalFile
    private val writeLock = directoryLocks.computeIfAbsent(audioRoot.path) { Any() }

    private fun ensureAudioRootSafe() {
        if (audioRoot.path != audioRootPath.path || audioRoot.parentFile != appFilesDir) {
            throw IOException("应用音频目录路径无效或越界")
        }
    }

    fun relativePathFor(contentId: String, segmentIndex: Int): String {
        validateContentId(contentId)
        require(segmentIndex > 0) { "分段编号必须大于 0" }
        val filename = String.format(Locale.US, "segment_%04d.mp3", segmentIndex)
        return "audio/$contentId/$filename"
    }

    fun resolveRelativePath(relativePath: String): File {
        ensureAudioRootSafe()
        val parts = relativePath.split('/')
        require(parts.size == 3 && parts[0] == "audio") { "无效的音频相对路径" }
        validateContentId(parts[1])
        require(parts[2].matches(Regex("segment_[0-9]{4,}\\.mp3"))) { "无效的音频文件名" }

        val target = File(appFilesDir, relativePath).canonicalFile
        requireInsideAudioRoot(target)
        val expectedParent = File(audioRoot, parts[1]).canonicalFile
        require(target.parentFile == expectedParent) { "音频文件路径越界" }
        return target
    }

    fun writeSegment(contentId: String, segmentIndex: Int, bytes: ByteArray): StoredAudioFile =
        synchronized(writeLock) {
            if (!isValidMp3(bytes)) throw IOException("服务端响应不是有效 MP3 音频")
            val relativePath = relativePathFor(contentId, segmentIndex)
            val finalFile = resolveRelativePath(relativePath)
            if (!audioRoot.exists() && !audioRoot.mkdirs()) {
                throw IOException("无法创建应用音频目录，可能是存储空间不足")
            }
            if (!audioRoot.isDirectory) throw IOException("应用音频路径不是目录")
            val directory = finalFile.parentFile ?: throw IOException("音频目录无效")
            if (!directory.exists() && !directory.mkdirs()) {
                throw IOException("无法创建音频内容目录，可能是存储空间不足")
            }
            if (!directory.isDirectory) throw IOException("音频内容路径不是目录")
            requireInsideAudioRoot(directory)
            if (finalFile.exists()) throw FileAlreadyExistsException(finalFile.path)

            val temporaryFile = File(
                directory,
                ".${finalFile.name}.${UUID.randomUUID()}.part"
            )
            try {
                FileOutputStream(temporaryFile).use { output ->
                    output.write(bytes)
                    output.flush()
                    output.fd.sync()
                }
                if (!temporaryFile.isFile || temporaryFile.length() != bytes.size.toLong()) {
                    throw IOException("音频临时文件写入不完整")
                }
                if (!isValidMp3(temporaryFile)) throw IOException("写入的音频文件校验失败")
                if (finalFile.exists()) throw FileAlreadyExistsException(finalFile.path)

                try {
                    Files.move(
                        temporaryFile.toPath(),
                        finalFile.toPath(),
                        StandardCopyOption.ATOMIC_MOVE
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(temporaryFile.toPath(), finalFile.toPath())
                }
                StoredAudioFile(relativePath, finalFile, finalFile.length())
            } catch (error: Exception) {
                temporaryFile.delete()
                throw error
            }
        }

    fun deleteContent(contentId: String): Boolean = synchronized(writeLock) {
        ensureAudioRootSafe()
        validateContentId(contentId)
        val directory = File(audioRoot, contentId).canonicalFile
        requireInsideAudioRoot(directory)
        require(directory.parentFile == audioRoot) { "删除路径不属于该音频内容" }
        if (!directory.exists()) return@synchronized true
        if (!directory.isDirectory) throw IOException("音频内容路径不是目录")
        directory.deleteRecursively()
    }

    fun cleanupTemporaryFiles(): Int = synchronized(writeLock) {
        ensureAudioRootSafe()
        if (!audioRoot.exists()) return@synchronized 0
        var removed = 0
        audioRoot.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".part") }
            .forEach { file ->
                if (file.delete()) removed++
            }
        removed
    }

    fun isValidMp3(file: File): Boolean {
        if (!file.isFile || file.length() < 4) return false
        return runCatching {
            val prefix = ByteArray(minOf(file.length(), 4096L).toInt())
            file.inputStream().use { input ->
                var offset = 0
                while (offset < prefix.size) {
                    val read = input.read(prefix, offset, prefix.size - offset)
                    if (read <= 0) break
                    offset += read
                }
                isValidMp3(prefix.copyOf(offset))
            }
        }.getOrDefault(false)
    }

    private fun requireInsideAudioRoot(file: File, allowRoot: Boolean = false) {
        val rootPath = audioRoot.path
        val candidatePath = file.canonicalPath
        val isRoot = candidatePath == rootPath
        require((allowRoot && isRoot) || candidatePath.startsWith(rootPath + File.separator)) {
            "音频路径越界"
        }
    }

    private fun validateContentId(contentId: String) {
        require(contentId.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "无效的内容 ID" }
    }

    internal fun <T> withDirectoryLockForTest(block: () -> T): T = synchronized(writeLock, block)

    companion object {
        private val directoryLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()

        /**
         * Confirms an MPEG audio frame header within the first 4 KiB. This rejects
         * JSON/text error payloads before any file receives an .mp3 extension.
         */
        fun isValidMp3(bytes: ByteArray): Boolean {
            if (bytes.size < 4) return false
            val last = minOf(bytes.size - 4, 4096)
            for (index in 0..last) {
                val first = bytes[index].toInt() and 0xFF
                val second = bytes[index + 1].toInt() and 0xFF
                val third = bytes[index + 2].toInt() and 0xFF
                if (first != 0xFF || (second and 0xE0) != 0xE0) continue

                val version = (second shr 3) and 0x03
                val layer = (second shr 1) and 0x03
                val bitrateIndex = (third shr 4) and 0x0F
                val sampleRateIndex = (third shr 2) and 0x03
                if (version != 0x01 && layer != 0 && bitrateIndex != 0 &&
                    bitrateIndex != 0x0F && sampleRateIndex != 0x03
                ) {
                    return true
                }
            }
            return false
        }
    }
}
