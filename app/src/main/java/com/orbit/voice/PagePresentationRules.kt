package com.orbit.voice

/** Shared status kinds for the unified status panel and small status icons. */
enum class OrbitStatusKind { EMPTY, GENERATING, FAILED, COMPLETED, PAUSED, INFO }

/**
 * Pure presentation rules for the page presentation polish batch.
 * Kept free of Compose so the formats can be unit tested.
 */
object PagePresentationRules {

    /** One speed format everywhere: 1.0倍, 1.25倍, 0.75倍, 2.0倍. */
    fun speedLabel(speed: Float): String {
        val raw = "%.2f".format(speed)
        val trimmed = if (raw.endsWith("0")) raw.dropLast(1) else raw
        return "${trimmed}倍"
    }

    /** Generate page first screen summary: characters, segments, target. */
    fun articleStats(charCount: Int, segmentCount: Int, targetMinutes: Int): String {
        if (charCount <= 0) return "先粘贴文章，再点开始生成"
        return "约 $charCount 字 · 预计 $segmentCount 段 · 每段约 $targetMinutes 分钟"
    }

    /** Map a stored item status to the unified status kind. */
    fun statusKind(status: String): OrbitStatusKind = when (status) {
        AudioItemStatus.GENERATING -> OrbitStatusKind.GENERATING
        AudioItemStatus.COMPLETED -> OrbitStatusKind.COMPLETED
        AudioItemStatus.FAILED -> OrbitStatusKind.FAILED
        AudioItemStatus.INTERRUPTED, AudioItemStatus.PARTIAL -> OrbitStatusKind.PAUSED
        else -> OrbitStatusKind.INFO
    }
}
