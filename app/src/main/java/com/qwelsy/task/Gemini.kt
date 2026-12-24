package com.qwelsy.task

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

data class Msg(val me: Boolean, val text: String, val images: List<String> = emptyList())

object Gemini {
    private const val PROMPT = """Ты помощник по учебным заданиям. Отвечай на языке задания или вопроса. Считай внимательно и перепроверяй.
Для задач по математике, физике, химии оформляй: Дано:, Найти:, Формула:, Решение: (по шагам с пояснением), Ответ:.
Для тестов назови верный вариант и объясни почему. Если текст на фото не читается, скажи об этом и не выдумывай.
Пиши обычным текстом без Markdown и LaTeX.
Если нужно что-то нарисовать (чертёж, схему, график, картинку), вставь блок ```svg с полным <svg viewBox="..."> на белом фоне, без скриптов и внешних ссылок."""

    private fun call(path: String, key: String, body: JSONObject? = null): JSONObject {
        val c = URL("https://generativelanguage.googleapis.com/v1beta/$path").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000; c.readTimeout = 120000
            c.setRequestProperty("x-goog-api-key", key)
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            if (code != 200) throw IOException(when (code) {
                400, 401, 403 -> "Проверьте API-ключ (ошибка $code)."
                429 -> "Превышен лимит. Попробуйте позже."
                else -> "Ошибка Gemini: $code. Попробуйте ещё раз."
            })
            return JSONObject(c.inputStream.bufferedReader().readText())
        } finally { c.disconnect() }
    }

    private fun content(role: String, parts: JSONArray) = JSONObject().put("role", role).put("parts", parts)
    private fun text(t: String) = JSONObject().put("text", t)

    /** Подбирает модель по ключу: проверяет пробным запросом. */
    fun connect(key: String): String {
        val a = call("models?pageSize=1000", key).getJSONArray("models")
        val all = (0 until a.length()).map { a.getJSONObject(it).getString("name").removePrefix("models/") }
        val stable = Regex("gemini-(\\d+(\\.\\d+)?)-flash")
        val order = listOf("gemini-flash-latest").filter { it in all } +
            all.filter { stable.matches(it) }.sortedByDescending { stable.find(it)!!.groupValues[1].toDouble() }
        val probe = JSONObject().put("contents", JSONArray().put(content("user", JSONArray().put(text("ok")))))
        return order.take(5).firstOrNull { runCatching { call("models/$it:generateContent", key, probe) }.isSuccess }
            ?: throw IOException("Не нашлось доступной модели. Попробуйте позже.")
    }

    fun ask(key: String, model: String, history: List<Msg>, think: Int, length: Int, test: Boolean, image: (String) -> String): String {
        val contents = JSONArray()
        val recent = history.takeLast(40).dropWhile { !it.me }
        val withPhotos = recent.lastOrNull { it.images.isNotEmpty() } // фото шлём только последние, чтобы запрос не разрастался
        recent.forEach { m ->
            val parts = JSONArray().put(text(m.text))
            if (m === withPhotos) m.images.forEach { parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", image(it)))) }
            contents.put(content(if (m.me) "user" else "model", parts))
        }
        val body = JSONObject().put("contents", contents)
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(text(PROMPT + "\n" + if (test)
                "РЕЖИМ ТЕСТА, он важнее правил выше: для одного вопроса ответь только буквой или номером варианта, без объяснений и других слов. Для нескольких: по строке на вопрос, например 1. Б. Если вариантов нет или не читается, напиши только ?"
            else listOf("Отвечай кратко: только главные шаги и ответ.", "Объясняй в меру подробно.", "Объясняй очень подробно, каждый шаг простыми словами.")[length]))))
        val level = listOf("minimal", "low", "medium", "high")[think]
        body.put("generationConfig", JSONObject().put("thinkingConfig", JSONObject().put("thinkingLevel", level)))
        // не все модели понимают уровень размышления: тогда повторяем без него
        val path = "models/$model:generateContent"
        val reply = try { call(path, key, body) } catch (e: IOException) {
            if ("400" !in e.message.orEmpty()) throw e
            body.remove("generationConfig"); call(path, key, body)
        }
        val parts = reply.optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts") ?: throw IOException("Пустой ответ. Переформулируйте вопрос.")
        return (0 until parts.length()).map { parts.getJSONObject(it) }.filterNot { it.optBoolean("thought") }
            .joinToString("") { it.optString("text") }.trim()
    }
}
