package dev.reader.watch

import kotlinx.coroutines.CancellationException

/** Вопрос с часов -> нейросеть -> текст ответа. Для каждого предмета помнит последние реплики. */
class ChatBridge(private val settings: () -> AiSettings?) {

    private val history = List(Subjects.names.size) { ArrayList<Pair<String, String>>() }

    suspend fun answer(q: ChatProtocol.Question): String {
        val s = settings() ?: return "Нет ключа ИИ. Открой приложение на телефоне, вкладка ИИ."
        val idx = q.subject.coerceIn(0, Subjects.names.size - 1)
        val h = history[idx]
        return try {
            val a = AiClient.ask(s, Subjects.systemPrompt(idx), h, q.text)
            if (a.isEmpty()) return "ИИ ответил пустым текстом. Спроси ещё раз."
            h += "user" to q.text
            h += "assistant" to a
            while (h.size > 6) { // держим пары реплик, чтобы роли чередовались
                h.removeAt(0)
                h.removeAt(0)
            }
            a
        } catch (e: AiError) {
            val why = when (e.code) {
                401, 403 -> "проверь ключ"
                404 -> "модель недоступна ключу: выбери другую во вкладке ИИ"
                429 -> "слишком много запросов или кончился лимит"
                else -> e.shortMessage
            }
            "Ошибка ИИ (${e.code}): $why"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "Не получилось спросить ИИ: ${e.message}"
        }
    }
}
