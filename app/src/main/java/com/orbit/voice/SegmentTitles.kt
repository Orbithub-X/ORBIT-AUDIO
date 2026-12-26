package com.orbit.voice

data class CloudSegmentTitle(
    val segmentIndex: Int,
    val title: String,
    val summary: String
)

/**
 * Local titles are immediate fallbacks. Cloud results are accepted only as a
 * complete validated batch, and manual titles always win.
 */
object SegmentTitles {
    const val MAX_CLOUD_SEGMENTS = 64
    const val MAX_SAMPLE_CHARS = 1800

    fun clean(value: String): String = value
        .replace(Regex("[#>*_`~]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .trim('《', '》', '"', '\'', '“', '”', '‘', '’')
        .trim()

    fun localTitle(text: String, segmentIndex: Int): String {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val heading = lines.firstOrNull { it.startsWith("#") }
            ?.trimStart('#')?.trim()
        if (!heading.isNullOrBlank()) return clean(heading).take(24).ifBlank { "第 $segmentIndex 段" }
        val first = clean(lines.firstOrNull().orEmpty())
        if (first.isBlank()) return "第 $segmentIndex 段"
        val sentence = first.split(Regex("[。！？!?；;]")).firstOrNull().orEmpty().trim()
        val clause = sentence.split(Regex("[，,：:]")).firstOrNull().orEmpty().trim()
        val candidate = when {
            clause.length in 2..18 -> clause
            sentence.length <= 24 -> sentence
            else -> sentence.take(18)
        }
        return clean(candidate).ifBlank { "第 $segmentIndex 段" }
    }

    fun localSummary(text: String): String {
        val first = clean(text.lineSequence().map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }.orEmpty())
        if (first.isBlank()) return ""
        val sentence = first.split(Regex("(?<=[。！？!?])")).firstOrNull().orEmpty().trim()
        return sentence.take(90)
    }

    fun sampleForCloud(text: String, maxChars: Int = MAX_SAMPLE_CHARS): String {
        val cleanText = text.trim()
        require(maxChars >= 90)
        if (cleanText.length <= maxChars) return cleanText
        val part = (maxChars - 12) / 3
        val middleStart = (cleanText.length - part) / 2
        return listOf(
            cleanText.take(part),
            cleanText.substring(middleStart, middleStart + part),
            cleanText.takeLast(part)
        ).joinToString("\n…\n")
    }

    fun shouldRequestCloudTitles(
        enabled: Boolean,
        authenticated: Boolean,
        sensitive: Boolean = false
    ): Boolean = SensitiveArticleRules.shouldRequestCloudTitles(enabled, authenticated, sensitive)

    fun applyCloudTitle(segment: AudioSegmentEntity, cloud: CloudSegmentTitle): AudioSegmentEntity {
        if (segment.titleManuallyEdited || segment.segmentTitleSource == SegmentTitleSource.MANUAL) {
            return segment
        }
        return segment.copy(
            segmentTitle = clean(cloud.title).take(32),
            segmentSummary = clean(cloud.summary).take(120),
            segmentTitleSource = SegmentTitleSource.CLOUD,
            titleManuallyEdited = false
        )
    }

    /**
     * Parses the Worker response without depending on Android org.json in JVM
     * tests. Any missing, duplicate or extra segment rejects the whole batch
     * so local titles remain untouched.
     */
    fun parseCloudTitles(json: String, expectedIndexes: List<Int>): List<CloudSegmentTitle> {
        require(expectedIndexes.isNotEmpty() && expectedIndexes.distinct().size == expectedIndexes.size)
        val objects = Regex("\\{[^{}]*\\}").findAll(json).map { it.value }.toList()
        val parsed = objects.mapNotNull { obj ->
            val index = Regex("\"segmentIndex\"\\s*:\\s*(\\d+)").find(obj)
                ?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
            val title = jsonString(obj, "title") ?: return@mapNotNull null
            val summary = jsonString(obj, "summary") ?: return@mapNotNull null
            CloudSegmentTitle(index, clean(title).take(32), clean(summary).take(120))
        }
        require(parsed.size == expectedIndexes.size) { "智能标题返回段数不一致" }
        require(parsed.map { it.segmentIndex }.sorted() == expectedIndexes.sorted()) {
            "智能标题返回段号不一致"
        }
        require(parsed.all { it.title.isNotBlank() && it.summary.isNotBlank() }) {
            "智能标题返回内容不完整"
        }
        return parsed.sortedBy { it.segmentIndex }
    }

    private fun jsonString(obj: String, key: String): String? {
        val match = Regex("\"" + key + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").find(obj)
            ?: return null
        return match.groupValues[1]
            .replace("\\n", " ")
            .replace("\\r", " ")
            .replace("\\t", " ")
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
    }
}
