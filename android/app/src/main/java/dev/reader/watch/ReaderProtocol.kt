package dev.reader.watch

import java.io.ByteArrayOutputStream

/**
 * Сообщения для приложения Reader на часах (должны совпадать с apps/reader/src/logic.rs).
 * Каждое сообщение не длиннее 128 байт и начинается с "r1".
 *
 * Текст:  r1B (начало), r1D + до 120 байт текста, r1E (конец: часы сохраняют и показывают)
 * Фото:   r1G (начало), r1I + номер куска (u16 big endian) + до 120 байт картинки, r1J (конец)
 */
object ReaderProtocol {
    const val TEXT_MAX = 4094
    const val TEXT_CHUNK = 120

    /** Фото 233x233, 16 оттенков серого, два пикселя в байте (старший ниббл первый). */
    const val IMG_W = 233
    const val IMG_BYTES = (IMG_W * IMG_W + 1) / 2
    const val IMG_CHUNK = 120

    private fun tag(kind: Char) = byteArrayOf('r'.code.toByte(), '1'.code.toByte(), kind.code.toByte())

    /** UTF-8 не длиннее TEXT_MAX байт, без разрезанных посередине символов. */
    fun clipText(raw: String): ByteArray {
        val s = raw.replace("\r\n", "\n").trim()
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val bytes = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8)
            if (out.size() + bytes.size > TEXT_MAX) break
            out.write(bytes)
            i += Character.charCount(cp)
        }
        return out.toByteArray()
    }

    fun textMessages(raw: String): List<ByteArray> {
        val data = clipText(raw)
        val msgs = ArrayList<ByteArray>()
        msgs += tag('B')
        var off = 0
        while (off < data.size) {
            val n = minOf(TEXT_CHUNK, data.size - off)
            msgs += tag('D') + data.copyOfRange(off, off + n)
            off += n
        }
        msgs += tag('E')
        return msgs
    }

    fun imageMessages(packed: ByteArray): List<ByteArray> {
        require(packed.size == IMG_BYTES) { "bad image size ${packed.size}" }
        val msgs = ArrayList<ByteArray>()
        msgs += tag('G')
        var index = 0
        var off = 0
        while (off < packed.size) {
            val n = minOf(IMG_CHUNK, packed.size - off)
            msgs += tag('I') + byteArrayOf((index shr 8).toByte(), index.toByte()) + packed.copyOfRange(off, off + n)
            index++
            off += n
        }
        msgs += tag('J')
        return msgs
    }
}
