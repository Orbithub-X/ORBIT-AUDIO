package com.orbit.voice

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

data class ImportedText(val title: String, val text: String)

object FileImport {
    const val MAX_BYTES = 5 * 1024 * 1024

    fun parse(fileName: String?, bytes: ByteArray): ImportedText {
        val name = fileName?.substringAfterLast('/')?.trim().orEmpty()
        val ext = name.substringAfterLast('.', "").lowercase()
        require(ext == "txt" || ext == "md" || ext == "markdown") { "只支持 txt 和 md 文件" }
        require(bytes.isNotEmpty()) { "文件是空的，没有可导入的文字" }
        require(bytes.size <= MAX_BYTES) { "文件太大了，请选择 5 MB 以内的 txt 或 md 文件" }
        val decoded = decode(bytes).replace("\uFEFF", "").trim()
        require(decoded.isNotBlank()) { "文件是空的，没有可导入的文字" }
        val cleaned = if (ext == "txt") decoded else cleanMarkdown(decoded)
        require(cleaned.isNotBlank()) { "文件里没有可朗读的文字" }
        val firstLine = cleaned.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
        val title = firstLine?.takeIf { it.length <= 80 } ?: name.substringBeforeLast('.').ifBlank { "未命名朗读" }
        val text = if (cleaned.startsWith(title)) cleaned else title + "\n\n" + cleaned
        return ImportedText(title.take(80), text)
    }

    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, StandardCharsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, StandardCharsets.UTF_16BE)
        }
        strictDecode(bytes, StandardCharsets.UTF_8)?.let { return it }
        for (name in listOf("GB18030", "GBK", "Big5")) {
            val charset = runCatching { Charset.forName(name) }.getOrNull() ?: continue
            strictDecode(bytes, charset)?.let { return it }
        }
        return String(bytes, Charset.forName("GB18030"))
    }

    private fun strictDecode(bytes: ByteArray, charset: Charset): String? = runCatching {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    }.getOrNull()

    fun cleanMarkdown(raw: String): String {
        var text = raw.replace("\r\n", "\n").replace('\r', '\n')
        if (text.startsWith("---\n")) {
            val end = text.indexOf("\n---", 4)
            if (end > 0) text = text.substring(end + 4).trimStart('\n')
        }
        return text.lineSequence().map { line ->
            var s = line.trimEnd()
            s = s.replace(Regex("^\\s{0,3}#{1,6}\\s+"), "")
            s = s.replace(Regex("^\\s*>\\s?"), "")
            s = s.replace(Regex("^\\s*[-*+]\\s+"), "")
            s = s.replace(Regex("^\\s*\\d+[.)]\\s+"), "")
            if (s.matches(Regex("^\\s*([-*_]\\s*){3,}$"))) s = ""
            s = s.replace(Regex("!\\[([^]]*)]\\([^)]*\\)"), "$1")
            s = s.replace(Regex("\\[([^]]+)]\\([^)]*\\)"), "$1")
            s = s.replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1")
            s = s.replace(Regex("__([^_]+)__"), "$1")
            s = s.replace(Regex("\\*([^*]+)\\*"), "$1")
            s = s.replace(Regex("_([^_]+)_"), "$1")
            s = s.replace(Regex("~~([^~]+)~~"), "$1")
            s = s.replace(Regex("`([^`]+)`"), "$1")
            s = s.replace(Regex("<[^>]+>"), "")
            s
        }.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }
}
