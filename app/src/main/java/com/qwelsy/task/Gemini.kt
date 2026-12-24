package com.qwelsy.task

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

class Request { @Volatile var stopped = false; @Volatile var connection: HttpURLConnection? = null }

data class Msg(val me: Boolean, val text: String, val images: List<String> = emptyList())

object Gemini {
    private const val PROMPT = """Ты помощник по учебным заданиям. Отвечай на языке задания или вопроса. Считай внимательно и перепроверяй.
Для задач по математике, физике, химии оформляй: Дано:, Найти:, Формула:, Решение: (по шагам с пояснением), Ответ:.
Для тестов назови верный вариант и объясни почему. Если текст на фото не читается, скажи об этом и не выдумывай.
Пиши обычным текстом без Markdown и LaTeX. Единственное исключение: рисунки в SVG.
Если нужно что-то нарисовать (чертёж, схему, график, картинку), вставь прямо в ответ блок ```svg с полным кодом <svg xmlns="http://www.w3.org/2000/svg" viewBox="..."> ... </svg> на белом фоне, без скриптов и внешних ссылок. Не говори, что не умеешь рисовать: приложение само покажет рисунок. Проверь, что все теги закрыты."""

    private fun open(path: String, key: String, body: JSONObject?, r: Request?): HttpURLConnection {
        val c = URL("https://generativelanguage.googleapis.com/v1beta/$path").openConnection() as HttpURLConnection
        r?.connection = c
        c.connectTimeout = 15000; c.readTimeout = 120000
        c.setRequestProperty("x-goog-api-key", key)
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        return c
    }

    private fun check(c: HttpURLConnection) {
        val code = c.responseCode
        if (code != 200) throw IOException(when (code) {
            400, 401, 403 -> "Проверьте API-ключ и модель (ошибка $code)."
            404 -> "Эта модель недоступна. Выберите другую в меню."
            429 -> "Превышен лимит. Попробуйте позже."
            else -> "Ошибка Gemini: $code. Попробуйте ещё раз."
        })
    }

    private fun content(role: String, parts: JSONArray) = JSONObject().put("role", role).put("parts", parts)
    private fun text(t: String) = JSONObject().put("text", t)

    fun models(key: String): List<String> {
        val c = open("models?pageSize=1000", key, null, null)
        check(c)
        val a = JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("models")
        return (0 until a.length()).map { a.getJSONObject(it).getString("name").removePrefix("models/") }
            .filter { it.startsWith("gemini") && listOf("tts", "image", "embedding", "live", "audio").none { x -> x in it } }
    }

    fun stream(key: String, model: String, history: List<Msg>, think: Int, length: Int, test: Boolean, wishes: String, image: (String) -> String, r: Request, onText: (String) -> Unit) {
        val contents = JSONArray()
        val recent = history.takeLast(40).dropWhile { !it.me }
        val withPhotos = recent.lastOrNull { it.images.isNotEmpty() } // фото шлём только последние, чтобы запрос не разрастался
        recent.forEach { m ->
            val parts = JSONArray().put(text(m.text))
            if (m === withPhotos) m.images.forEach { parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", image(it)))) }
            contents.put(content(if (m.me) "user" else "model", parts))
        }
        val body = JSONObject().put("contents", contents)
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(text(PROMPT + (if (wishes.isBlank() || test) "" else "\nПожелания пользователя: $wishes") + "\n" + if (test)
                "РЕЖИМ ТЕСТА, он важнее правил выше: для одного вопроса ответь только буквой или номером варианта, без объяснений и других слов. Для нескольких: по строке на вопрос, например 1. Б. Если вариантов нет или не читается, напиши только ?"
            else listOf("Отвечай кратко: только главные шаги и ответ.", "Объясняй в меру подробно.", "Объясняй очень подробно, каждый шаг простыми словами.")[length]))))
        val level = listOf("minimal", "low", "medium", "high")[think]
        body.put("generationConfig", JSONObject().put("thinkingConfig", JSONObject().put("thinkingLevel", level)))
        val path = "models/$model:streamGenerateContent?alt=sse"
        var c = open(path, key, body, r)
        // не все модели понимают уровень размышления: тогда повторяем без него
        if (c.responseCode == 400) { body.remove("generationConfig"); c = open(path, key, body, r) }
        check(c)
        var got = false
        c.inputStream.bufferedReader().useLines { lines ->
            for (line in lines) {
                if (r.stopped) break
                if (!line.startsWith("data:")) continue
                val parts = JSONObject(line.substring(5)).optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts") ?: continue
                for (i in 0 until parts.length()) {
                    val p = parts.getJSONObject(i)
                    val t = p.optString("text")
                    if (!p.optBoolean("thought") && t.isNotEmpty()) { got = true; onText(t) }
                }
            }
        }
        if (!got && !r.stopped) throw IOException("Пустой ответ. Переформулируйте вопрос.")
    }
}
