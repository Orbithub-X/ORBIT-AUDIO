package com.orbit.voice

object ShareImport {
    fun isSupportedTextType(type: String?): Boolean = type?.startsWith("text/") == true

    fun mergeSharedText(subject: String?, text: String?): String? {
        val title = subject?.trim().orEmpty()
        val body = text?.trim().orEmpty()
        if (title.isEmpty() && body.isEmpty()) return null
        if (title.isEmpty()) return body
        if (body.isEmpty()) return title
        if (body == title || body.startsWith(title)) return body
        return "$title\n\n$body"
    }

    fun appendSharedText(existing: String, shared: String): String {
        val current = existing.trimEnd()
        val addition = shared.trim()
        if (current.isEmpty()) return addition
        if (addition.isEmpty() || current.endsWith(addition)) return current
        return "$current\n\n$addition"
    }
}
