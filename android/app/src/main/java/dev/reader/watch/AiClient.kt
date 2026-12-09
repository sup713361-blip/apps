package dev.reader.watch

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class AiSettings(val provider: String, val baseUrl: String, val apiKey: String, val model: String)

class AiError(val code: Int, val shortMessage: String) : Exception("HTTP $code: $shortMessage")

object AiStore {
    const val CLAUDE = "claude"
    const val OPENAI = "openai"

    fun load(ctx: Context): AiSettings? {
        val p = ctx.getSharedPreferences("ai", Context.MODE_PRIVATE)
        val key = p.getString("key", "").orEmpty().trim()
        if (key.isEmpty()) return null
        return AiSettings(
            p.getString("provider", CLAUDE) ?: CLAUDE,
            p.getString("url", "").orEmpty().trim(),
            key,
            p.getString("model", "").orEmpty().trim()
        )
    }

    fun save(ctx: Context, s: AiSettings) {
        ctx.getSharedPreferences("ai", Context.MODE_PRIVATE).edit()
            .putString("provider", s.provider).putString("url", s.baseUrl)
            .putString("key", s.apiKey).putString("model", s.model).apply()
    }
}

/** Запрос к нейросети: Claude (Anthropic) или любой сервис с OpenAI-совместимым API. */
object AiClient {
    private const val MAX_TOKENS = 700
    private const val MAX_TOKENS_OPENAI = 1500 // у «думающих» моделей часть лимита уходит на рассуждения
    const val DEFAULT_CLAUDE_MODEL = "claude-haiku-5-5"

    suspend fun ask(s: AiSettings, system: String, history: List<Pair<String, String>>, question: String): String =
        withContext(Dispatchers.IO) {
            if (s.provider == AiStore.OPENAI) askOpenAi(s, system, history, question) else askClaude(s, system, history, question)
        }

    private fun messages(history: List<Pair<String, String>>, question: String): JSONArray {
        val arr = JSONArray()
        for ((role, text) in history) arr.put(JSONObject().put("role", role).put("content", text))
        arr.put(JSONObject().put("role", "user").put("content", question))
        return arr
    }

    private fun askClaude(s: AiSettings, system: String, history: List<Pair<String, String>>, question: String): String {
        val body = JSONObject()
            .put("model", s.model.ifEmpty { DEFAULT_CLAUDE_MODEL })
            .put("max_tokens", MAX_TOKENS)
            .put("system", system)
            .put("messages", messages(history, question))
        val resp = post(
            "https://api.anthropic.com/v1/messages",
            mapOf("x-api-key" to s.apiKey, "anthropic-version" to "2023-06-01"),
            body.toString()
        )
        val content = JSONObject(resp).getJSONArray("content")
        val sb = StringBuilder()
        for (i in 0 until content.length()) {
            val part = content.getJSONObject(i)
            if (part.optString("type") == "text") sb.append(part.optString("text"))
        }
        return sb.toString().trim()
    }

    private fun askOpenAi(s: AiSettings, system: String, history: List<Pair<String, String>>, question: String): String {
        require(s.baseUrl.isNotEmpty()) { "Не указан адрес API" }
        require(s.model.isNotEmpty()) { "Не указана модель" }
        val all = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        val rest = messages(history, question)
        for (i in 0 until rest.length()) all.put(rest.getJSONObject(i))
        val body = JSONObject().put("model", s.model).put("max_tokens", MAX_TOKENS_OPENAI).put("messages", all)
        if (s.model.contains("gpt-oss", ignoreCase = true)) body.put("reasoning_effort", "low")
        val resp = post(
            s.baseUrl.trimEnd('/') + "/chat/completions",
            mapOf("Authorization" to "Bearer ${s.apiKey}"),
            body.toString()
        )
        return JSONObject(resp).getJSONArray("choices").getJSONObject(0).getJSONObject("message")
            .optString("content").trim()
    }

    /** Модели, доступные этому ключу (для выбора в приложении). */
    suspend fun models(s: AiSettings): List<String> = withContext(Dispatchers.IO) {
        val resp = if (s.provider == AiStore.OPENAI) {
            require(s.baseUrl.isNotEmpty()) { "Не указан адрес API" }
            request("GET", s.baseUrl.trimEnd('/') + "/models", mapOf("Authorization" to "Bearer ${s.apiKey}"), null)
        } else {
            request("GET", "https://api.anthropic.com/v1/models", mapOf("x-api-key" to s.apiKey, "anthropic-version" to "2023-06-01"), null)
        }
        val data = JSONObject(resp).getJSONArray("data")
        val skip = listOf("whisper", "tts", "orpheus", "guard", "embed", "playai", "transcribe")
        val ids = ArrayList<String>()
        for (i in 0 until data.length()) {
            val id = data.getJSONObject(i).optString("id")
            if (id.isNotEmpty() && skip.none { id.contains(it, ignoreCase = true) }) ids += id
        }
        ids.sorted()
    }

    private fun post(url: String, headers: Map<String, String>, body: String): String = request("POST", url, headers, body)

    private fun request(method: String, url: String, headers: Map<String, String>, body: String?): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 45_000
            conn.setRequestProperty("Content-Type", "application/json")
            for ((k, v) in headers) conn.setRequestProperty(k, v)
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw AiError(code, errorText(text))
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun errorText(body: String): String = runCatching {
        val j = JSONObject(body)
        val e = j.opt("error")
        when (e) {
            is JSONObject -> e.optString("message")
            is String -> e
            else -> body
        }
    }.getOrDefault(body).take(160)
}
