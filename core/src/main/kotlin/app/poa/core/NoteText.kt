package app.poa.core

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * A note's text as the app works with it (`\n` line endings, no byte-order mark) plus what is
 * needed to write it back exactly as it was. Rewriting a whole file's line endings because one
 * word changed would make every sync a conflict candidate.
 */
data class NoteText(val text: String, val crlf: Boolean = false, val bom: Boolean = false) {

    fun encode(newText: String = text): ByteArray {
        val body = if (crlf) newText.replace("\r\n", "\n").replace("\n", "\r\n") else newText
        val bytes = body.toByteArray(Charsets.UTF_8)
        return if (bom) BOM + bytes else bytes
    }

    companion object {
        private val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

        /** Null when the file isn't valid UTF-8; editing it would destroy the original bytes. */
        fun decode(bytes: ByteArray): NoteText? {
            val hasBom = bytes.size >= 3 && BOM.indices.all { bytes[it] == BOM[it] }
            val offset = if (hasBom) 3 else 0
            val raw = try {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, offset, bytes.size - offset))
                    .toString()
            } catch (_: CharacterCodingException) {
                return null
            }
            val crlfCount = Regex("\r\n").findAll(raw).count()
            // Files with mixed endings are left untouched: only a uniform file can be restored.
            val uniformCrlf = crlfCount > 0 && crlfCount == raw.count { it == '\n' }
            return NoteText(if (uniformCrlf) raw.replace("\r\n", "\n") else raw, uniformCrlf, hasBom)
        }
    }
}
