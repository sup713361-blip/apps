package dev.reader.watch

import java.io.ByteArrayOutputStream

/**
 * Протокол с приложением Chat на часах (apps/chat/src/logic.rs).
 *   часы -> телефон:  "r2Q" + номер предмета (1 байт) + текст вопроса (UTF-8)
 *   телефон -> часы:  "r2B" (начало), "r2D" + до 120 байт, "r2E" (конец)
 * Шрифт часов знает только ASCII и кириллицу, поэтому текст перед отправкой чистится.
 */
object ChatProtocol {
    const val ANSWER_MAX = 2300 // у часов буфер 2400 байт
    const val CHUNK = 120

    class Question(val subject: Int, val text: String)

    fun parseQuestion(msg: ByteArray): Question? {
        if (msg.size < 5) return null
        if (msg[0] != 'r'.code.toByte() || msg[1] != '2'.code.toByte() || msg[2] != 'Q'.code.toByte()) return null
        val text = String(msg, 4, msg.size - 4, Charsets.UTF_8).trim()
        if (text.isEmpty()) return null
        return Question(msg[3].toInt() and 255, text)
    }

    private val replacements = mapOf(
        '√' to "корень", '²' to "^2", '³' to "^3", '×' to "*", '÷' to "/", '·' to "*", '∙' to "*",
        '−' to "-", '–' to "-", '—' to "-", '‑' to "-", '≈' to "~", '≤' to "<=", '≥' to ">=", '≠' to "!=",
        'π' to "pi", '°' to " град", '«' to "\"", '»' to "\"", '“' to "\"", '”' to "\"", '„' to "\"",
        '‘' to "'", '’' to "'", '…' to "...", '→' to "->", '½' to "1/2", '\u00A0' to " ", '•' to "-"
    )

    private fun keep(c: Char): Boolean =
        c == '\n' || c.code in 32..126 || c in 'А'..'я' || c == 'Ё' || c == 'ё'

    /** Markdown и LaTeX из ответа ИИ -> простой текст из символов, которые умеют часы. */
    fun forWatch(raw: String): String {
        var s = raw.replace("\r\n", "\n")
        // LaTeX
        s = Regex("""\\sqrt\{([^}]*)\}""").replace(s) { "корень(${it.groupValues[1]})" }
        s = Regex("""\\frac\{([^}]*)\}\{([^}]*)\}""").replace(s) { "(${it.groupValues[1]})/(${it.groupValues[2]})" }
        s = s.replace("\\cdot", "*").replace("\\times", "*").replace("\\div", "/")
            .replace("\\pi", "pi").replace("\\leq", "<=").replace("\\geq", ">=").replace("\\neq", "!=")
            .replace("\\left", "").replace("\\right", "")
            .replace("\\(", "").replace("\\)", "").replace("\\[", "").replace("\\]", "").replace("$", "")
        s = Regex("""\\[a-zA-Z]+""").replace(s, "")
        // markdown
        s = s.replace("**", "").replace("__", "").replace("`", "")
        s = Regex("""(?m)^\s{0,3}#{1,6}\s*""").replace(s, "")
        s = Regex("""(?m)^\s*[*•]\s+""").replace(s, "- ")
        // символы, которых нет в шрифте часов
        val sb = StringBuilder()
        for (c in s) {
            val r = replacements[c]
            if (r != null) sb.append(r) else if (keep(c)) sb.append(c)
        }
        return sb.toString().replace(Regex(" {2,}"), " ").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    /** Текст не длиннее ANSWER_MAX байт, без разрезанных посередине символов. */
    fun clip(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val bytes = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8)
            if (out.size() + bytes.size > ANSWER_MAX) break
            out.write(bytes)
            i += Character.charCount(cp)
        }
        return out.toByteArray()
    }

    private fun tag(kind: Char) = byteArrayOf('r'.code.toByte(), '2'.code.toByte(), kind.code.toByte())

    fun answerMessages(raw: String): List<ByteArray> {
        val data = clip(forWatch(raw))
        val msgs = ArrayList<ByteArray>()
        msgs += tag('B')
        var off = 0
        while (off < data.size) {
            val n = minOf(CHUNK, data.size - off)
            msgs += tag('D') + data.copyOfRange(off, off + n)
            off += n
        }
        msgs += tag('E')
        return msgs
    }
}
