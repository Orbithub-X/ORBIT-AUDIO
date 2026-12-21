package com.orbit.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DataTransferManifestTest {
    private fun sampleManifest(version: Int = DataTransferRules.FORMAT_VERSION) = TransferManifest(
        formatVersion = version,
        exportedAt = 123456L,
        items = listOf(
            TransferItem(
                id = "item-1",
                title = "标题 \"引号\" 与换行\n第二行",
                createdAt = 100L,
                updatedAt = 200L,
                status = AudioItemStatus.PARTIAL,
                totalSegments = 2,
                segments = listOf(
                    TransferSegment(
                        segmentIndex = 1,
                        status = AudioSegmentStatus.COMPLETED,
                        fileEntry = DataTransferRules.expectedFileEntry("item-1", 1),
                        fileSizeBytes = 4096L,
                        durationMs = 12000L,
                        createdAt = 110L,
                        segmentText = "第一段文本。",
                        failureReason = null,
                        attemptCount = 1,
                        lastAttemptAt = 115L,
                        segmentTitle = "第一段标题",
                        segmentSummary = "第一段摘要。",
                        segmentTitleSource = SegmentTitleSource.CLOUD,
                        titleManuallyEdited = false
                    ),
                    TransferSegment(
                        segmentIndex = 2,
                        status = AudioSegmentStatus.FAILED,
                        fileEntry = null,
                        fileSizeBytes = 0L,
                        durationMs = null,
                        createdAt = 120L,
                        segmentText = "第二段文本。",
                        failureReason = "服务暂时不可用",
                        attemptCount = 3,
                        lastAttemptAt = 130L
                    )
                ),
                progress = TransferProgress(1, 3000L, 1.25f, false, 140L)
            )
        )
    )

    @Test fun manifestRoundTrips() {
        val manifest = sampleManifest()
        assertEquals(manifest, TransferManifestCodec.decode(TransferManifestCodec.encode(manifest)))
    }

    @Test fun oldManifestWithoutTitleFieldsStillImports() {
        val encoded = TransferManifestCodec.encode(sampleManifest())
            .replace(Regex(",\\"segmentTitle\\":\\"[^\\"]*\\""), "")
            .replace(Regex(",\\"segmentSummary\\":\\"[^\\"]*\\""), "")
            .replace(Regex(",\\"segmentTitleSource\\":\\"[^\\"]*\\""), "")
            .replace(Regex(",\\"titleManuallyEdited\\":(true|false)"), "")
        val segment = TransferManifestCodec.decode(encoded).items.single().segments.first()
        assertEquals("", segment.segmentTitle)
        assertEquals("", segment.segmentSummary)
        assertEquals(SegmentTitleSource.LOCAL, segment.segmentTitleSource)
        assertFalse(segment.titleManuallyEdited)
    }

    @Test fun manifestContainsNoCredentialFields() {
        val encoded = TransferManifestCodec.encode(sampleManifest()).lowercase()
        assertFalse(encoded.contains("password"))
        assertFalse(encoded.contains("worker"))
        assertFalse(encoded.contains("serverurl"))
    }

    @Test fun unsupportedVersionIsRejected() {
        val encoded = TransferManifestCodec.encode(sampleManifest(version = 99))
        assertThrows(IllegalArgumentException::class.java) {
            TransferManifestCodec.decode(encoded)
        }
    }

    @Test fun unsafeEntryNamesAreRejected() {
        assertTrue(DataTransferRules.isSafeEntryName("manifest.json"))
        assertTrue(DataTransferRules.isSafeEntryName("audio/item-1/segment_0001.mp3"))
        assertFalse(DataTransferRules.isSafeEntryName("../manifest.json"))
        assertFalse(DataTransferRules.isSafeEntryName("audio/../segment_0001.mp3"))
        assertFalse(DataTransferRules.isSafeEntryName("/audio/item-1/segment_0001.mp3"))
        assertFalse(DataTransferRules.isSafeEntryName("audio\\item-1\\segment_0001.mp3"))
        assertFalse(DataTransferRules.isSafeEntryName("audio/item-1/notes.txt"))
    }

    @Test fun brokenSegmentOrderIsRejected() {
        val manifest = sampleManifest()
        val brokenItem = manifest.items.single().copy(
            segments = manifest.items.single().segments.map {
                if (it.segmentIndex == 2) it.copy(segmentIndex = 3) else it
            }
        )
        assertThrows(IllegalArgumentException::class.java) {
            DataTransferRules.validate(manifest.copy(items = listOf(brokenItem)))
        }
    }

    @Test fun completedSegmentMustReferenceExpectedFile() {
        val manifest = sampleManifest()
        val item = manifest.items.single()
        val broken = item.copy(
            segments = item.segments.map {
                if (it.segmentIndex == 1) it.copy(fileEntry = "audio/other/segment_0001.mp3") else it
            }
        )
        assertThrows(IllegalArgumentException::class.java) {
            DataTransferRules.validate(manifest.copy(items = listOf(broken)))
        }
    }

    @Test fun duplicateImportGetsCopyTitle() {
        assertEquals("原标题", DataTransferRules.importedTitle("原标题", false))
        assertEquals("原标题（导入副本）", DataTransferRules.importedTitle("原标题", true))
    }

    @Test fun importedStatusIsDerivedFromSegments() {
        assertEquals(
            AudioItemStatus.PARTIAL,
            DataTransferRules.importedItemStatus(sampleManifest().items.single())
        )
    }
}
