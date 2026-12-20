package com.orbit.voice

/** Two layer segmentation: playback segments by target duration and natural
 * boundaries, internal TTS requests by language safe length. */
internal object TextSegmenter {
    fun splitText(source: String, maxChars: Int): List<String> {
        val normalized = source.replace("\r\n", "\n").trim()
        if (normalized.isEmpty()) return emptyList()
        val result = mutableListOf<String>()
        var remaining = normalized
        while (remaining.isNotEmpty()) {
            if (remaining.length <= maxChars) { result += remaining.trim(); break }
            val cut = remaining.lastIndexOf('\n', maxChars).takeIf { it > maxChars / 2 }
                ?: remaining.lastIndexOf('。', maxChars).takeIf { it > maxChars / 2 }?.plus(1)
                ?: remaining.lastIndexOf('！', maxChars).takeIf { it > maxChars / 2 }?.plus(1)
                ?: remaining.lastIndexOf('？', maxChars).takeIf { it > maxChars / 2 }?.plus(1)
                ?: remaining.lastIndexOf('，', maxChars).takeIf { it > maxChars / 2 }?.plus(1)
                ?: remaining.lastIndexOf(". ", maxChars).takeIf { it > maxChars / 2 }?.plus(1)
                ?: remaining.lastIndexOf(' ', maxChars).takeIf { it > maxChars / 2 }
                ?: maxChars
            result += remaining.substring(0, cut).trim()
            remaining = remaining.substring(cut).trimStart()
        }
        return result.filter { it.isNotBlank() }
    }

    /** Equivalent reading units: one CJK character counts 1, one English
     * word counts about 1.33, matching roughly 260 CJK chars or 195 words
     * per minute at the same unit rate. */
    fun readingUnits(text: String): Double {
        var units = 0.0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF -> { units += 1.0; i++ }
                c.isLetterOrDigit() -> {
                    while (i < text.length && (text[i].isLetterOrDigit() || text[i] == '\'' || text[i] == '-')) i++
                    units += 1.33
                }
                else -> i++
            }
        }
        return units
    }

    fun estimatedMinutes(text: String): Double = readingUnits(text) / 260.0

    private fun blocks(source: String): List<String> {
        val normalized = source.replace("\r\n", "\n").trim()
        if (normalized.isEmpty()) return emptyList()
        // Paragraphs and headings first, then sentences inside long blocks.
        val paragraphs = normalized.split(Regex("\n\\s*\n|\n(?=#{1,6} )"))
            .map { it.trim() }.filter { it.isNotEmpty() }
        val result = mutableListOf<String>()
        for (p in paragraphs) {
            if (estimatedMinutes(p) <= 1.5) { result += p; continue }
            val sentences = p.split(Regex("(?<=[。！？.!?])\\s+|(?<=[。！？])"))
                .map { it.trim() }.filter { it.isNotEmpty() }
            if (sentences.size <= 1) result += p else result += sentences
        }
        return result
    }

    /** Playback segments near targetMinutes, cut only at natural boundaries
     * unless a single block has none. Short tail merges into previous. */
    fun splitForPlayback(source: String, targetMinutes: Int): List<String> {
        val target = targetMinutes.coerceIn(1, 15).toDouble()
        val parts = blocks(source)
        if (parts.isEmpty()) return emptyList()
        val result = mutableListOf<String>()
        var current = StringBuilder()
        fun flush() { if (current.isNotBlank()) { result += current.toString().trim(); current = StringBuilder() } }
        for (part in parts) {
            val partMinutes = estimatedMinutes(part)
            if (partMinutes > target * 1.4) {
                flush()
                // Oversized block without usable boundaries: split by units.
                val maxChars = (target * 260 * 6).toInt().coerceAtLeast(1000)
                result += splitText(part, maxChars)
                continue
            }
            val currentMinutes = estimatedMinutes(current.toString())
            if (current.isNotEmpty() && currentMinutes + partMinutes > target * 1.25 &&
                currentMinutes >= target * 0.6) flush()
            if (current.isNotEmpty()) current.append("\n\n")
            current.append(part)
            if (estimatedMinutes(current.toString()) >= target) flush()
        }
        flush()
        if (result.size > 1 && estimatedMinutes(result.last()) < target * 0.35) {
            val tail = result.removeAt(result.lastIndex)
            result[result.lastIndex] = result.last() + "\n\n" + tail
        }
        return result.filter { it.isNotBlank() }
    }

    /** Internal TTS requests: about 1000 units, so Chinese stays near
     * 800 to 1200 characters and English near 600 to 900 words. */
    fun splitForRequest(text: String): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (readingUnits(trimmed) <= 1050 && trimmed.length <= 4000) return listOf(trimmed)
        val parts = blocks(trimmed)
        val result = mutableListOf<String>()
        var current = StringBuilder()
        fun flush() { if (current.isNotBlank()) { result += current.toString().trim(); current = StringBuilder() } }
        for (part in parts) {
            if (readingUnits(part) > 1050 || part.length > 4000) {
                flush()
                result += splitText(part, 3500).flatMap {
                    if (readingUnits(it) <= 1050) listOf(it)
                    else splitText(it, (it.length * 1000 / readingUnits(it)).toInt().coerceAtLeast(400))
                }
                continue
            }
            if (current.isNotEmpty() &&
                (readingUnits(current.toString()) + readingUnits(part) > 1000 ||
                 current.length + part.length > 3900)) flush()
            if (current.isNotEmpty()) current.append("\n\n")
            current.append(part)
        }
        flush()
        return result.filter { it.isNotBlank() }
    }
}
