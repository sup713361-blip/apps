package dev.reader.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatProtocolTest {

    @Test
    fun parsesQuestionFromWatch() {
        val msg = "r2Q".toByteArray() + byteArrayOf(2) + "реши x".toByteArray()
        val q = ChatProtocol.parseQuestion(msg)
        assertNotNull(q)
        assertEquals(2, q!!.subject)
        assertEquals("реши x", q.text)
        assertNull(ChatProtocol.parseQuestion("r2Q".toByteArray() + byteArrayOf(0))) // пустой текст
        assertNull(ChatProtocol.parseQuestion("r1Dabcd".toByteArray()))
        assertNull(ChatProtocol.parseQuestion(byteArrayOf()))
    }

    @Test
    fun forWatchKeepsOnlyWhatTheFontCanDraw() {
        val raw = "**Шаг 1.** Корень: \\sqrt{2} и \\frac{1}{2} \\cdot 3, √7 ≈ 2,6; x² − 4 ≥ 0 😀\n\n\n\n# Ответ: 5"
        val clean = ChatProtocol.forWatch(raw)
        assertTrue(clean.all { it == '\n' || it.code in 32..126 || it in 'А'..'я' || it == 'Ё' || it == 'ё' })
        assertTrue("корень(2)" in clean)
        assertTrue("(1)/(2) * 3" in clean)
        assertTrue("x^2 - 4 >= 0" in clean)
        assertTrue("корень7 ~ 2,6" in clean)
        assertTrue("**" !in clean && "😀" !in clean && "\n\n\n" !in clean)
        assertTrue(clean.endsWith("Ответ: 5"))
    }

    @Test
    fun answerMessagesFitAndReassemble() {
        val raw = "Привет, это ответ. ".repeat(300)
        val msgs = ChatProtocol.answerMessages(raw)
        assertTrue(msgs.all { it.size <= 128 })
        assertEquals("r2B", String(msgs.first()))
        assertEquals("r2E", String(msgs.last()))
        val joined = msgs.drop(1).dropLast(1).fold(ByteArray(0)) { acc, m ->
            assertEquals("r2D", String(m.copyOfRange(0, 3)))
            acc + m.copyOfRange(3, m.size)
        }
        assertTrue(joined.size <= ChatProtocol.ANSWER_MAX)
        // обрезано по границе символа: читается без битых символов
        assertTrue(!String(joined, Charsets.UTF_8).contains('\uFFFD'))
    }

    @Test
    fun subjectsMatchTheWatchAndPromptsAreFilled() {
        assertEquals(9, Subjects.names.size)
        assertEquals("Алгебра", Subjects.names[0])
        assertEquals("Английский", Subjects.names[8])
        for (i in Subjects.names.indices) {
            val p = Subjects.systemPrompt(i)
            assertTrue(p.contains(Subjects.names[i]) && p.contains("8 класса"))
        }
        // номер вне списка не роняет
        assertTrue(Subjects.systemPrompt(99).contains("Английский"))
    }
}
