package com.orbit.voice

object LibrarySearchRules {
    fun normalize(query: String): String = query.trim()

    /**
     * Builds a SQL LIKE pattern for a user keyword, or null when the query
     * is blank and the full library should be shown. LIKE wildcards typed
     * by the user are escaped so they match literally.
     */
    fun likePattern(query: String): String? {
        val normalized = normalize(query)
        if (normalized.isEmpty()) return null
        val escaped = buildString(normalized.length) {
            for (char in normalized) {
                if (char == '\\' || char == '%' || char == '_') append('\\')
                append(char)
            }
        }
        return "%$escaped%"
    }

    fun emptyText(query: String): String {
        val normalized = normalize(query)
        return if (normalized.isEmpty()) {
            "这里还没有音频。"
        } else {
            "没有找到包含「$normalized」的音频。换个关键词试试，或清空搜索看全部。"
        }
    }
}
