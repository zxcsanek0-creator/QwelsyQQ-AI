package com.qwelsy.task

/** Кусок ответа: обычный текст, готовый рисунок или рисунок, который ещё печатается. */
sealed class Part {
    data class Words(val text: String) : Part()
    data class Picture(val svg: String) : Part()
    object Pending : Part()
}

private val SVG = Regex("<svg\\b.*?</svg\\s*>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
private val OPEN_SVG = Regex("<svg\\b", RegexOption.IGNORE_CASE)
private val FENCE = Regex("(?m)^[ \\t]*```[\\w+-]*[ \\t]*$")

private fun words(s: String): List<Part> {
    val t = s.replace(FENCE, "").trim()
    return if (t.isEmpty()) emptyList() else listOf(Part.Words(t))
}

/** Находит <svg> в ответе, даже если модель не обернула его в ``` или назвала блок xml/html. */
fun parts(text: String, typing: Boolean): List<Part> {
    val out = mutableListOf<Part>()
    var from = 0
    for (m in SVG.findAll(text)) {
        out += words(text.substring(from, m.range.first))
        out += Part.Picture(m.value)
        from = m.range.last + 1
    }
    val rest = text.substring(from)
    val open = OPEN_SVG.find(rest)
    if (open != null && typing) {
        out += words(rest.substring(0, open.range.first))
        out += Part.Pending
    } else out += words(rest)
    return out
}

private fun attr(tag: String, name: String) =
    Regex("\\s$name\\s*=\\s*[\"']\\s*([\\d.]+)(px)?\\s*[\"']").find(tag)?.groupValues?.get(1)?.toFloatOrNull()

/** Дополняет viewBox, если его нет (иначе рисунок не масштабируется), и возвращает пропорции. */
fun prepare(svg: String): Pair<String, Float> {
    val tag = svg.substring(0, svg.indexOf('>') + 1)
    val box = Regex("viewBox\\s*=\\s*[\"']\\s*[\\d.-]+[ ,]+[\\d.-]+[ ,]+([\\d.]+)[ ,]+([\\d.]+)").find(tag)
    var result = svg
    var w = box?.groupValues?.get(1)?.toFloatOrNull()
    var h = box?.groupValues?.get(2)?.toFloatOrNull()
    if (box == null) {
        w = attr(tag, "width"); h = attr(tag, "height")
        val vw = w ?: 400f; val vh = h ?: 300f
        result = svg.replaceFirst(OPEN_SVG, "<svg viewBox=\"0 0 $vw $vh\"")
        w = vw; h = vh
    }
    if (!result.substring(0, result.indexOf('>') + 1).contains("xmlns="))
        result = result.replaceFirst(OPEN_SVG, "<svg xmlns=\"http://www.w3.org/2000/svg\"")
    val ratio = if (w != null && h != null && w > 0 && h > 0) (w / h).coerceIn(.4f, 3f) else 1f
    return result to ratio
}
