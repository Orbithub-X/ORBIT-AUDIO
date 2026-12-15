package com.orbit.voice

/** Text segmentation, unchanged from the validated implementation. */
internal object TextSegmenter {
    // Text segmentation is intentionally unchanged from the validated P0-1 implementation.
    fun splitText(source: String, maxChars: Int): List<String> {
        val normalized = source.replace("\r\n", "\n").trim()
        if (normalized.isEmpty()) return emptyList()
        val result = mutableListOf<String>()
        var remaining = normalized
        while (remaining.isNotEmpty()) {
            if (remaining.length <= maxChars) {
                result += remaining.trim()
                break
            }
            val cut = remaining.lastIndexOf('\n', maxChars).takeIf { it > maxChars / 2 }
                ?: remaining.lastIndexOf('。', maxChars).takeIf { it > maxChars / 2 }?.plus(1)
                ?: remaining.lastIndexOf('！', maxChars).takeIf { it > maxChars / 2 }?.plus(1)
                ?: remaining.lastIndexOf('？', maxChars).takeIf { it > maxChars / 2 }?.plus(1)
                ?: remaining.lastIndexOf('，', maxChars).takeIf { it > maxChars / 2 }?.plus(1)
                ?: maxChars
            result += remaining.substring(0, cut).trim()
            remaining = remaining.substring(cut).trimStart()
        }
        return result.filter { it.isNotBlank() }
    }

}
