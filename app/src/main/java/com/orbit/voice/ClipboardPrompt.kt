package com.orbit.voice

object ClipboardPrompt {
    const val MIN_LENGTH = 80

    fun candidate(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        return text.takeIf { it.length >= MIN_LENGTH }
    }

    fun fingerprint(text: String): String = "${text.length}:${text.hashCode()}"

    fun shouldPrompt(candidate: String?, currentArticle: String, lastHandledFingerprint: String?): Boolean {
        if (candidate.isNullOrBlank()) return false
        if (fingerprint(candidate) == lastHandledFingerprint) return false
        val current = currentArticle.trim()
        return current != candidate && !current.endsWith(candidate)
    }
}
