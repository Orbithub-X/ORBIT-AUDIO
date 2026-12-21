package com.orbit.voice

/**
 * Portable data package format shared by Debug and Release builds.
 * The manifest intentionally contains no Worker address or access password.
 */
data class TransferManifest(
    val formatVersion: Int,
    val exportedAt: Long,
    val items: List<TransferItem>
)

data class TransferItem(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val status: String,
    val totalSegments: Int,
    val segments: List<TransferSegment>,
    val progress: TransferProgress?
)

data class TransferSegment(
    val segmentIndex: Int,
    val status: String,
    val fileEntry: String?,
    val fileSizeBytes: Long,
    val durationMs: Long?,
    val createdAt: Long,
    val segmentText: String,
    val failureReason: String?,
    val attemptCount: Int,
    val lastAttemptAt: Long?,
    val segmentTitle: String = "",
    val segmentSummary: String = "",
    val segmentTitleSource: String = SegmentTitleSource.LOCAL,
    val titleManuallyEdited: Boolean = false
)

data class TransferProgress(
    val segmentIndex: Int,
    val positionMs: Long,
    val playbackSpeed: Float,
    val wasPlaying: Boolean,
    val updatedAt: Long
)

object DataTransferRules {
    const val FORMAT_VERSION = 1
    const val MANIFEST_ENTRY = "manifest.json"
    const val MAX_ITEMS = 1000
    const val MAX_SEGMENTS_PER_ITEM = 10000
    const val MAX_MANIFEST_BYTES = 10L * 1024L * 1024L
    const val MAX_SEGMENT_BYTES = 200L * 1024L * 1024L
    const val MAX_PACKAGE_BYTES = 1024L * 1024L * 1024L

    private val idPattern = Regex("[A-Za-z0-9_-]{1,64}")
    private val itemStatuses = setOf(
        AudioItemStatus.GENERATING, AudioItemStatus.COMPLETED, AudioItemStatus.PARTIAL,
        AudioItemStatus.INTERRUPTED, AudioItemStatus.FAILED
    )
    private val titleSources = setOf(
        SegmentTitleSource.LOCAL, SegmentTitleSource.CLOUD, SegmentTitleSource.MANUAL
    )
    private val segmentStatuses = setOf(
        AudioSegmentStatus.PENDING, AudioSegmentStatus.COMPLETED, AudioSegmentStatus.FAILED,
        AudioSegmentStatus.INTERRUPTED, AudioSegmentStatus.MISSING
    )

    fun expectedFileEntry(itemId: String, segmentIndex: Int): String =
        "audio/$itemId/segment_${segmentIndex.toString().padStart(4, '0')}.mp3"

    /** Rejects absolute paths, backslashes, empty parts and parent traversal. */
    fun isSafeEntryName(name: String): Boolean {
        if (name.isBlank() || name.startsWith("/") || name.contains('\\')) return false
        if (name == MANIFEST_ENTRY) return true
        val parts = name.split('/')
        if (parts.size != 3 || parts[0] != "audio") return false
        if (!idPattern.matches(parts[1])) return false
        return parts[2].matches(Regex("segment_[0-9]{4,}\\.mp3"))
    }

    fun validate(manifest: TransferManifest) {
        require(manifest.formatVersion == FORMAT_VERSION) {
            "不支持的数据包版本：${manifest.formatVersion}"
        }
        require(manifest.items.size <= MAX_ITEMS) { "数据包文章数量过多" }
        val itemIds = mutableSetOf<String>()
        for (item in manifest.items) {
            require(idPattern.matches(item.id)) { "数据包包含无效的文章 ID" }
            require(itemIds.add(item.id)) { "数据包包含重复的文章 ID" }
            require(item.title.isNotBlank() && item.title.length <= 500) { "数据包包含无效标题" }
            require(item.status in itemStatuses) { "数据包包含无效的文章状态" }
            require(item.totalSegments in 1..MAX_SEGMENTS_PER_ITEM) { "数据包分段数量无效" }
            require(item.segments.size == item.totalSegments) { "文章分段数量与清单不一致" }
            val sorted = item.segments.sortedBy { it.segmentIndex }
            require(sorted.map { it.segmentIndex } == (1..item.totalSegments).toList()) {
                "文章分段顺序不完整或重复"
            }
            for (segment in item.segments) {
                require(segment.status in segmentStatuses) { "数据包包含无效的分段状态" }
                require(segment.fileSizeBytes in 0..MAX_SEGMENT_BYTES) { "分段文件大小无效" }
                require(segment.attemptCount >= 0) { "分段尝试次数无效" }
                require(segment.segmentTitle.length <= 200) { "分段标题过长" }
                require(segment.segmentSummary.length <= 500) { "分段摘要过长" }
                require(segment.segmentTitleSource in titleSources) { "分段标题来源无效" }
                if (segment.status == AudioSegmentStatus.COMPLETED) {
                    require(segment.fileEntry == expectedFileEntry(item.id, segment.segmentIndex)) {
                        "已完成分段缺少对应的 MP3 文件记录"
                    }
                    require(segment.fileSizeBytes > 0) { "已完成分段文件大小无效" }
                } else {
                    require(segment.fileEntry == null) { "未完成分段不应包含 MP3 文件记录" }
                }
            }
            item.progress?.let { progress ->
                require(progress.segmentIndex in 1..item.totalSegments) { "播放进度分段无效" }
                require(progress.positionMs >= 0) { "播放进度位置无效" }
                require(progress.playbackSpeed in 0.25f..4.0f) { "播放速度无效" }
            }
        }
    }

    /**
     * Import always assigns fresh IDs so existing data can never be overwritten.
     * A title suffix is added only when the source ID already exists locally.
     */
    fun importedTitle(sourceTitle: String, sourceIdExists: Boolean): String =
        if (sourceIdExists) {
            val suffix = "（导入副本）"
            sourceTitle.take(60 - suffix.length) + suffix
        } else {
            sourceTitle.take(60)
        }

    fun importedItemStatus(item: TransferItem): String {
        val completed = item.segments.count { it.status == AudioSegmentStatus.COMPLETED }
        return when {
            completed == item.totalSegments -> AudioItemStatus.COMPLETED
            completed > 0 -> AudioItemStatus.PARTIAL
            item.status == AudioItemStatus.FAILED -> AudioItemStatus.FAILED
            else -> AudioItemStatus.INTERRUPTED
        }
    }
}

/** Small self contained JSON codec so the format can be unit tested on the JVM. */
object TransferManifestCodec {
    fun encode(manifest: TransferManifest): String {
        val out = StringBuilder()
        out.append("{\"formatVersion\":").append(manifest.formatVersion)
        out.append(",\"exportedAt\":").append(manifest.exportedAt)
        out.append(",\"items\":[")
        manifest.items.forEachIndexed { itemIndex, item ->
            if (itemIndex > 0) out.append(',')
            out.append("{\"id\":").append(quoted(item.id))
            out.append(",\"title\":").append(quoted(item.title))
            out.append(",\"createdAt\":").append(item.createdAt)
            out.append(",\"updatedAt\":").append(item.updatedAt)
            out.append(",\"status\":").append(quoted(item.status))
            out.append(",\"totalSegments\":").append(item.totalSegments)
            out.append(",\"segments\":[")
            item.segments.forEachIndexed { segmentIndex, segment ->
                if (segmentIndex > 0) out.append(',')
                out.append("{\"segmentIndex\":").append(segment.segmentIndex)
                out.append(",\"status\":").append(quoted(segment.status))
                out.append(",\"fileEntry\":").append(segment.fileEntry?.let(::quoted) ?: "null")
                out.append(",\"fileSizeBytes\":").append(segment.fileSizeBytes)
                out.append(",\"durationMs\":").append(segment.durationMs?.toString() ?: "null")
                out.append(",\"createdAt\":").append(segment.createdAt)
                out.append(",\"segmentText\":").append(quoted(segment.segmentText))
                out.append(",\"failureReason\":").append(segment.failureReason?.let(::quoted) ?: "null")
                out.append(",\"attemptCount\":").append(segment.attemptCount)
                out.append(",\"lastAttemptAt\":").append(segment.lastAttemptAt?.toString() ?: "null")
                out.append(",\"segmentTitle\":").append(quoted(segment.segmentTitle))
                out.append(",\"segmentSummary\":").append(quoted(segment.segmentSummary))
                out.append(",\"segmentTitleSource\":").append(quoted(segment.segmentTitleSource))
                out.append(",\"titleManuallyEdited\":").append(segment.titleManuallyEdited)
                out.append('}')
            }
            out.append("],\"progress\":")
            val progress = item.progress
            if (progress == null) {
                out.append("null")
            } else {
                out.append("{\"segmentIndex\":").append(progress.segmentIndex)
                out.append(",\"positionMs\":").append(progress.positionMs)
                out.append(",\"playbackSpeed\":").append(progress.playbackSpeed)
                out.append(",\"wasPlaying\":").append(progress.wasPlaying)
                out.append(",\"updatedAt\":").append(progress.updatedAt).append('}')
            }
            out.append('}')
        }
        out.append("]}")
        return out.toString()
    }

    fun decode(json: String): TransferManifest {
        val root = JsonParser(json).parse() as? Map<*, *>
            ?: throw IllegalArgumentException("数据包清单格式无效")
        val manifest = TransferManifest(
            formatVersion = root.requiredInt("formatVersion"),
            exportedAt = root.requiredLong("exportedAt"),
            items = root.requiredList("items").map { rawItem ->
                val item = rawItem as? Map<*, *>
                    ?: throw IllegalArgumentException("数据包文章记录无效")
                TransferItem(
                    id = item.requiredString("id"),
                    title = item.requiredString("title"),
                    createdAt = item.requiredLong("createdAt"),
                    updatedAt = item.requiredLong("updatedAt"),
                    status = item.requiredString("status"),
                    totalSegments = item.requiredInt("totalSegments"),
                    segments = item.requiredList("segments").map { rawSegment ->
                        val segment = rawSegment as? Map<*, *>
                            ?: throw IllegalArgumentException("数据包分段记录无效")
                        TransferSegment(
                            segmentIndex = segment.requiredInt("segmentIndex"),
                            status = segment.requiredString("status"),
                            fileEntry = segment.optionalString("fileEntry"),
                            fileSizeBytes = segment.requiredLong("fileSizeBytes"),
                            durationMs = segment.optionalLong("durationMs"),
                            createdAt = segment.requiredLong("createdAt"),
                            segmentText = segment.requiredString("segmentText"),
                            failureReason = segment.optionalString("failureReason"),
                            attemptCount = segment.requiredInt("attemptCount"),
                            lastAttemptAt = segment.optionalLong("lastAttemptAt"),
                            segmentTitle = segment.optionalString("segmentTitle").orEmpty(),
                            segmentSummary = segment.optionalString("segmentSummary").orEmpty(),
                            segmentTitleSource = segment.optionalString("segmentTitleSource")
                                ?: SegmentTitleSource.LOCAL,
                            titleManuallyEdited = segment.optionalBoolean("titleManuallyEdited")
                        )
                    },
                    progress = (item["progress"] as? Map<*, *>)?.let { progress ->
                        TransferProgress(
                            segmentIndex = progress.requiredInt("segmentIndex"),
                            positionMs = progress.requiredLong("positionMs"),
                            playbackSpeed = progress.requiredDouble("playbackSpeed").toFloat(),
                            wasPlaying = progress.requiredBoolean("wasPlaying"),
                            updatedAt = progress.requiredLong("updatedAt")
                        )
                    }
                )
            }
        )
        DataTransferRules.validate(manifest)
        return manifest
    }

    private fun quoted(value: String): String {
        val out = StringBuilder(value.length + 2).append('"')
        for (char in value) {
            when (char) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (char.code < 0x20) {
                    out.append("\\u").append(char.code.toString(16).padStart(4, '0'))
                } else {
                    out.append(char)
                }
            }
        }
        return out.append('"').toString()
    }

    private fun Map<*, *>.requiredString(key: String): String =
        this[key] as? String ?: throw IllegalArgumentException("数据包缺少字段：$key")

    private fun Map<*, *>.optionalString(key: String): String? = when (val value = this[key]) {
        null -> null
        is String -> value
        else -> throw IllegalArgumentException("数据包字段类型无效：$key")
    }

    private fun Map<*, *>.requiredLong(key: String): Long =
        (this[key] as? Number)?.toLong() ?: throw IllegalArgumentException("数据包缺少字段：$key")

    private fun Map<*, *>.optionalLong(key: String): Long? = when (val value = this[key]) {
        null -> null
        is Number -> value.toLong()
        else -> throw IllegalArgumentException("数据包字段类型无效：$key")
    }

    private fun Map<*, *>.requiredInt(key: String): Int {
        val value = requiredLong(key)
        require(value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) { "数据包数字超出范围：$key" }
        return value.toInt()
    }

    private fun Map<*, *>.requiredDouble(key: String): Double =
        (this[key] as? Number)?.toDouble() ?: throw IllegalArgumentException("数据包缺少字段：$key")

    private fun Map<*, *>.requiredBoolean(key: String): Boolean =
        this[key] as? Boolean ?: throw IllegalArgumentException("数据包缺少字段：$key")

    private fun Map<*, *>.optionalBoolean(key: String): Boolean = when (val value = this[key]) {
        null -> false
        is Boolean -> value
        else -> throw IllegalArgumentException("数据包字段类型无效：$key")
    }

    private fun Map<*, *>.requiredList(key: String): List<*> =
        this[key] as? List<*> ?: throw IllegalArgumentException("数据包缺少字段：$key")
}

private class JsonParser(private val text: String) {
    private var index = 0

    fun parse(): Any? {
        val value = readValue()
        skipWhitespace()
        require(index == text.length) { "数据包清单包含多余内容" }
        return value
    }

    private fun readValue(): Any? {
        skipWhitespace()
        require(index < text.length) { "数据包清单不完整" }
        return when (text[index]) {
            '{' -> readObject()
            '[' -> readArray()
            '"' -> readString()
            't' -> readLiteral("true", true)
            'f' -> readLiteral("false", false)
            'n' -> readLiteral("null", null)
            else -> readNumber()
        }
    }

    private fun readObject(): Map<String, Any?> {
        expect('{')
        val result = linkedMapOf<String, Any?>()
        skipWhitespace()
        if (consume('}')) return result
        while (true) {
            skipWhitespace()
            val key = readString()
            skipWhitespace()
            expect(':')
            result[key] = readValue()
            skipWhitespace()
            if (consume('}')) return result
            expect(',')
        }
    }

    private fun readArray(): List<Any?> {
        expect('[')
        val result = mutableListOf<Any?>()
        skipWhitespace()
        if (consume(']')) return result
        while (true) {
            result.add(readValue())
            skipWhitespace()
            if (consume(']')) return result
            expect(',')
        }
    }

    private fun readString(): String {
        expect('"')
        val out = StringBuilder()
        while (index < text.length) {
            val char = text[index++]
            when (char) {
                '"' -> return out.toString()
                '\\' -> {
                    require(index < text.length) { "数据包字符串转义不完整" }
                    when (val escaped = text[index++]) {
                        '"', '\\', '/' -> out.append(escaped)
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> {
                            require(index + 4 <= text.length) { "数据包 Unicode 转义不完整" }
                            val hex = text.substring(index, index + 4)
                            index += 4
                            out.append(hex.toIntOrNull(16)?.toChar()
                                ?: throw IllegalArgumentException("数据包 Unicode 转义无效"))
                        }
                        else -> throw IllegalArgumentException("数据包字符串转义无效：$escaped")
                    }
                }
                else -> out.append(char)
            }
        }
        throw IllegalArgumentException("数据包字符串不完整")
    }

    private fun readNumber(): Number {
        val start = index
        if (index < text.length && text[index] == '-') index++
        while (index < text.length && text[index] in "0123456789.eE+-") index++
        val raw = text.substring(start, index)
        return raw.toLongOrNull() ?: raw.toDoubleOrNull()
            ?: throw IllegalArgumentException("数据包数字无效")
    }

    private fun readLiteral(literal: String, value: Any?): Any? {
        require(text.startsWith(literal, index)) { "数据包清单格式无效" }
        index += literal.length
        return value
    }

    private fun skipWhitespace() {
        while (index < text.length && text[index].isWhitespace()) index++
    }

    private fun consume(char: Char): Boolean {
        if (index < text.length && text[index] == char) {
            index++
            return true
        }
        return false
    }

    private fun expect(char: Char) {
        require(consume(char)) { "数据包清单格式无效，缺少 $char" }
    }
}
