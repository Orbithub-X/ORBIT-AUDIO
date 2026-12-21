package com.orbit.voice

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

data class ContinueListeningModel(
    val articleId: String,
    val title: String,
    val segmentIndex: Int,
    val totalSegments: Int,
    val completedSegments: Int,
    val remainingSegments: Int,
    val positionMs: Long,
    val segmentDurationMs: Long?,
    val status: String,
    val generationIncomplete: Boolean
)

object ContinueListeningRules {
    /**
     * Builds the card from live article state plus the saved checkpoint.
     * Returns null when there is nothing safe to continue, so the UI shows
     * no card at all instead of an error card for deleted or empty audio.
     */
    fun build(
        item: AudioItemEntity?,
        segmentIndex: Int,
        positionMs: Long,
        segmentDurationMs: Long?
    ): ContinueListeningModel? {
        if (item == null) return null
        if (item.totalSegments <= 0 || item.completedSegments <= 0) return null
        val current = segmentIndex.coerceIn(1, item.totalSegments)
        return ContinueListeningModel(
            articleId = item.id,
            title = item.title.ifBlank { "未命名朗读" },
            segmentIndex = current,
            totalSegments = item.totalSegments,
            completedSegments = item.completedSegments.coerceIn(0, item.totalSegments),
            remainingSegments = (item.totalSegments - current).coerceAtLeast(0),
            positionMs = positionMs.coerceAtLeast(0L),
            segmentDurationMs = segmentDurationMs?.takeIf { it > 0L },
            status = item.status,
            generationIncomplete = item.status != AudioItemStatus.COMPLETED ||
                item.completedSegments < item.totalSegments
        )
    }

    fun statusText(model: ContinueListeningModel): String = when (model.status) {
        AudioItemStatus.GENERATING -> "正在生成，已完成 ${model.completedSegments}/${model.totalSegments} 段"
        AudioItemStatus.PARTIAL -> "生成未全部完成，已完成 ${model.completedSegments}/${model.totalSegments} 段"
        AudioItemStatus.INTERRUPTED -> "生成已中断，已完成 ${model.completedSegments}/${model.totalSegments} 段"
        AudioItemStatus.FAILED -> "生成失败，已完成 ${model.completedSegments}/${model.totalSegments} 段"
        else -> if (model.generationIncomplete) {
            "已完成 ${model.completedSegments}/${model.totalSegments} 段"
        } else {
            "已全部生成"
        }
    }

    fun progressText(model: ContinueListeningModel): String {
        val position = formatClock(model.positionMs)
        val duration = model.segmentDurationMs?.let { " / ${formatClock(it)}" }.orEmpty()
        val remaining = if (model.remainingSegments > 0) {
            " · 后面还有 ${model.remainingSegments} 段"
        } else {
            " · 这是最后一段"
        }
        return "第 ${model.segmentIndex} / ${model.totalSegments} 段 · 本段 $position$duration$remaining"
    }

    private fun formatClock(ms: Long): String {
        val seconds = ms.coerceAtLeast(0L) / 1000L
        val hours = seconds / 3600L
        val minutes = (seconds % 3600L) / 60L
        val remainder = seconds % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(hours, minutes, remainder)
        } else {
            "%02d:%02d".format(minutes, remainder)
        }
    }
}

@Composable
fun ContinueListeningCard(
    model: ContinueListeningModel,
    enabled: Boolean,
    onContinue: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "继续播放",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                model.title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                ContinueListeningRules.progressText(model),
                style = MaterialTheme.typography.bodyMedium
            )
            if (model.generationIncomplete) {
                Text(
                    ContinueListeningRules.statusText(model),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (model.status == AudioItemStatus.FAILED) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    }
                )
            }
            Button(
                onClick = onContinue,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp)
                    )
                    Text("从上次位置继续", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}
