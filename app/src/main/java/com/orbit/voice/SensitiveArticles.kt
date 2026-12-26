package com.orbit.voice

import android.content.Context

/**
 * Sensitive marking for the local private edition, first step.
 *
 * The mark lives in local preferences as a set of article ids, so this step
 * needs no Room schema change and no migration. The article text itself is
 * not copied into preferences. Isolation, encryption and app lock are later
 * steps that need separate confirmation; this file only decides whether an
 * article may use cloud paths and what its playback notification may show.
 */
object SensitiveArticleRules {
    const val PRIVATE_NOTIFICATION_TEXT = "私密朗读"
    const val CLOUD_BLOCKED_CODE = "SENSITIVE_LOCAL_ONLY"
    const val CLOUD_BLOCKED_MESSAGE = "这篇已标记为敏感，仅在本机处理，不发送云端"

    /** Sensitive articles never use cloud generation, titles or retries. */
    fun canUseCloud(sensitive: Boolean): Boolean = !sensitive

    fun shouldRequestCloudTitles(
        enabled: Boolean,
        authenticated: Boolean,
        sensitive: Boolean
    ): Boolean = enabled && authenticated && canUseCloud(sensitive)

    /** Lock screen and notification surfaces show no title or body text. */
    fun notificationTitle(articleTitle: String, sensitive: Boolean): String =
        if (sensitive) PRIVATE_NOTIFICATION_TEXT else articleTitle

    fun notificationSubtitle(subtitle: String, sensitive: Boolean): String =
        if (sensitive) PRIVATE_NOTIFICATION_TEXT else subtitle

    fun notificationDescription(description: String, sensitive: Boolean): String =
        if (sensitive) PRIVATE_NOTIFICATION_TEXT else description

    fun updatedIds(current: Set<String>, articleId: String, sensitive: Boolean): Set<String> =
        if (sensitive) current + articleId else current - articleId
}

class SensitiveArticleStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun sensitiveIds(): Set<String> =
        prefs.getStringSet(KEY_SENSITIVE_ARTICLE_IDS, emptySet())?.toSet().orEmpty()

    fun isSensitive(articleId: String): Boolean = articleId in sensitiveIds()

    fun setSensitive(articleId: String, sensitive: Boolean): Set<String> {
        val updated = SensitiveArticleRules.updatedIds(sensitiveIds(), articleId, sensitive)
        prefs.edit().putStringSet(KEY_SENSITIVE_ARTICLE_IDS, updated).apply()
        return updated
    }

    companion object {
        // Same preferences file the rest of the app already uses.
        const val PREFS_NAME = "orbit_voice"
        const val KEY_SENSITIVE_ARTICLE_IDS = "sensitive_article_ids"
    }
}
