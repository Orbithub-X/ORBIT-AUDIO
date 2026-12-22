package com.orbit.voice

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One whole-article export, resolved against files that actually exist. */
data class WholeArticleExportPlan(
    val title: String,
    val files: List<File>,
    val totalSegments: Int,
    val missingSegments: Int
) {
    val isPartial: Boolean get() = missingSegments > 0
    val totalBytes: Long get() = files.sumOf { it.length() }
}

data class WholeArticleExportResult(val uri: Uri, val displayName: String, val durationMs: Long)

class WholeArticleExportException(message: String) : IOException(message)

object WholeArticleExportRules {
    const val RELATIVE_PATH = "Download/ORBIT-AUDIO"

    fun missingSegments(totalSegments: Int, availableSegments: Int): Int =
        (totalSegments - availableSegments).coerceAtLeast(0)

    fun sanitizeTitle(title: String): String {
        val cleaned = title
            .map { char ->
                if (char in "/\\:*?\"<>|" || char.isISOControl()) ' ' else char
            }
            .joinToString("")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')
            .take(60)
            .trim()
        return cleaned.ifBlank { "Orbit-Audio" }
    }

    fun displayName(title: String, partial: Boolean, nowMillis: Long): String {
        val date = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(nowMillis))
        val suffix = if (partial) "部分完成-" else ""
        return "${sanitizeTitle(title)}-$suffix$date.mp3"
    }

    /** Appends (2), (3), ... until the name is free, so exports never overwrite. */
    fun uniqueDisplayName(desired: String, existingNames: Set<String>): String {
        if (desired !in existingNames) return desired
        val base = desired.removeSuffix(".mp3")
        var counter = 2
        while ("$base ($counter).mp3" in existingNames) counter++
        return "$base ($counter).mp3"
    }

    /**
     * Byte length of an ID3v2 tag at the start of [header], or 0 when absent.
     * Stripping tags between concatenated segments keeps one clean MP3 stream.
     */
    fun id3v2Length(header: ByteArray): Int {
        if (header.size < 10) return 0
        if (header[0] != 'I'.code.toByte() ||
            header[1] != 'D'.code.toByte() ||
            header[2] != '3'.code.toByte()
        ) return 0
        val sizeBytes = header.copyOfRange(6, 10)
        if (sizeBytes.any { (it.toInt() and 0x80) != 0 }) return 0
        var size = 0
        for (byte in sizeBytes) size = (size shl 7) or (byte.toInt() and 0x7F)
        val footer = if ((header[5].toInt() and 0x10) != 0) 10 else 0
        return 10 + size + footer
    }

    fun hasId3v1Trailer(trailer: ByteArray): Boolean =
        trailer.size >= 128 &&
            trailer[0] == 'T'.code.toByte() &&
            trailer[1] == 'A'.code.toByte() &&
            trailer[2] == 'G'.code.toByte()

    fun missingText(missingSegments: Int, availableSegments: Int): String =
        "这篇还有 $missingSegments 段没有生成完成。可以取消，先补齐再导出整篇；也可以只导出已完成的 $availableSegments 段，合并成一个 MP3。"

    fun failureText(error: Throwable): String {
        val message = error.message.orEmpty()
        return when {
            error is WholeArticleExportException -> message
            message.contains("No space", ignoreCase = true) ||
                message.contains("ENOSPC", ignoreCase = true) ->
                "手机存储空间不足，导出已取消，没有留下坏文件。清理空间后再试。"
            else -> "导出失败，没有留下坏文件。可以稍后再试。"
        }
    }
}

object WholeArticleExporter {

    /**
     * Merges [plan] segment files in order into one MP3 under Downloads.
     * Any failure deletes the partial MediaStore entry, so no bad file remains.
     */
    fun export(context: Context, plan: WholeArticleExportPlan, nowMillis: Long): WholeArticleExportResult {
        if (plan.files.isEmpty()) {
            throw WholeArticleExportException("这篇还没有可导出的已完成分段。")
        }
        checkStorage(plan.totalBytes)
        val resolver = context.contentResolver
        val desired = WholeArticleExportRules.displayName(plan.title, plan.isPartial, nowMillis)
        val name = WholeArticleExportRules.uniqueDisplayName(desired, existingNames(context))
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "audio/mpeg")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, WholeArticleExportRules.RELATIVE_PATH)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw WholeArticleExportException("无法在 Downloads 创建文件，导出已取消。")
        try {
            val output = resolver.openOutputStream(uri)
                ?: throw WholeArticleExportException("无法写入 Downloads，导出已取消，没有留下坏文件。")
            output.use { stream ->
                for (file in plan.files) copySegment(file, stream)
                stream.flush()
            }
            val durationMs = verifyPlayable(context, uri)
            if (Build.VERSION.SDK_INT >= 29) {
                val publish = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, publish, null, null)
            }
            return WholeArticleExportResult(uri, name, durationMs)
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
    }

    private fun checkStorage(neededBytes: Long) {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val available = runCatching { StatFs(downloads.path).availableBytes }.getOrNull() ?: return
        if (available < neededBytes) {
            throw WholeArticleExportException(
                "手机存储空间不足：大约需要 ${neededBytes / 1024 / 1024 + 1} MB，导出已取消。清理空间后再试。"
            )
        }
    }

    private fun existingNames(context: Context): Set<String> {
        if (Build.VERSION.SDK_INT < 29) return emptySet()
        val names = mutableSetOf<String>()
        runCatching {
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                arrayOf(WholeArticleExportRules.RELATIVE_PATH + "/"),
                null
            )?.use { cursor ->
                val index = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                while (cursor.moveToNext()) cursor.getString(index)?.let { names += it }
            }
        }
        return names
    }

    /** Copies one segment without its ID3v2 header or ID3v1 trailer. */
    internal fun copySegment(file: File, output: OutputStream) {
        val length = file.length()
        var start = 0L
        var end = length
        file.inputStream().use { input ->
            val header = ByteArray(10)
            val read = readFully(input, header)
            if (read == header.size) {
                val tagLength = WholeArticleExportRules.id3v2Length(header)
                if (tagLength in 1 until length) start = tagLength.toLong()
            }
        }
        if (length - start > 128) {
            java.io.RandomAccessFile(file, "r").use { random ->
                val trailer = ByteArray(128)
                random.seek(length - 128)
                random.readFully(trailer)
                if (WholeArticleExportRules.hasId3v1Trailer(trailer)) end = length - 128
            }
        }
        file.inputStream().use { input ->
            var skipped = 0L
            while (skipped < start) {
                val step = input.skip(start - skipped)
                if (step <= 0) break
                skipped += step
            }
            var remaining = end - start
            val buffer = ByteArray(64 * 1024)
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (read <= 0) break
                output.write(buffer, 0, read)
                remaining -= read
            }
            if (remaining > 0) {
                throw WholeArticleExportException("分段文件读取不完整，导出已取消，没有留下坏文件。")
            }
        }
    }

    private fun readFully(input: java.io.InputStream, buffer: ByteArray): Int {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read <= 0) break
            offset += read
        }
        return offset
    }

    /** The exported file must report a readable duration before it is published. */
    private fun verifyPlayable(context: Context, uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
            if (durationMs == null || durationMs <= 0) {
                throw WholeArticleExportException("导出文件无法验证播放，已删除该文件。可以稍后再试。")
            }
            return durationMs
        } catch (error: WholeArticleExportException) {
            throw error
        } catch (error: Exception) {
            throw WholeArticleExportException("导出文件无法验证播放，已删除该文件。可以稍后再试。")
        } finally {
            runCatching { retriever.release() }
        }
    }
}
