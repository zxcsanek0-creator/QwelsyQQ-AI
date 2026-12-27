package com.qwelsy.task

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val CARD = Color(0x1FB794FF)
val FONTS = listOf("Обычный" to "sans-serif", "Лёгкий" to "sans-serif-light", "Узкий" to "sans-serif-condensed", "С засечками" to "serif",
    "Моно" to "monospace", "Дружелюбный" to "casual", "Рукописный" to "cursive", "Свой (TTF, OTF)" to "")
val VOICES = listOf("Русский" to "ru-RU", "Українська" to "uk-UA", "English" to "en-US")

fun pretty(model: String) = model.removePrefix("gemini-").split("-").joinToString(" ") { it.replaceFirstChar(Char::uppercase) }

@Composable
fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    if (title.isNotEmpty()) Text(title, Modifier.padding(start = 14.dp, top = 12.dp), color = Color.Gray, fontSize = 13.sp)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(CARD).animateContentSize(), content = content)
}

@Composable
fun Item(icon: Int?, title: String, value: String = "", end: Int? = R.drawable.chevron, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = click).padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(painterResource(icon), null, Modifier.size(22.dp)); Spacer(Modifier.width(14.dp)) }
        Text(title, Modifier.weight(1f))
        Text(value, color = Color.Gray)
        if (end != null) Icon(painterResource(end), null, Modifier.padding(start = 8.dp).size(18.dp), Color.Gray)
    }
}

/** Шторка выбора модели и уровня размышления. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSheet(models: List<String>, model: String, think: Int, length: Int, test: Boolean,
    onModel: (String) -> Unit, onThink: (Int) -> Unit, onLength: (Int) -> Unit, onTest: (Boolean) -> Unit, close: () -> Unit) {
    var open by remember { mutableStateOf("") }
    ModalBottomSheet(close, containerColor = Color(0xFF150F22), sheetState = rememberModalBottomSheetState(true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Выбор модели", Modifier.align(Alignment.CenterHorizontally), fontSize = 18.sp)
            Section("") {
                models.forEach { m -> Item(R.drawable.spark, pretty(m), end = if (m == model) R.drawable.check else null) { onModel(m) } }
            }
            Section("") {
                Item(null, "Размышление", THINK[think]) { open = if (open == "think") "" else "think" }
                if (open == "think") THINK.forEachIndexed { i, t -> Item(null, "    $t", end = if (i == think) R.drawable.check else null) { onThink(i); open = "" } }
                Item(null, "Ответ", LENGTH[length]) { open = if (open == "length") "" else "length" }
                if (open == "length") LENGTH.forEachIndexed { i, t -> Item(null, "    $t", end = if (i == length) R.drawable.check else null) { onLength(i); open = "" } }
                Item(null, "Режим теста", if (test) "вкл" else "выкл", null) { onTest(!test) }
            }
            Text("Чем выше размышление, тем дольше модель думает перед ответом.", color = Color.Gray, fontSize = 13.sp)
        }
    }
}

@Composable
fun SettingsScreen(name: String, theme: Int, effect: Int, font: Int, voice: Int, scale: Float, model: String, hasKey: Boolean, version: String,
    onName: (String) -> Unit, onTheme: (Int) -> Unit, onEffect: (Int) -> Unit, onFont: (Int) -> Unit, onVoice: (Int) -> Unit, onScale: (Float) -> Unit,
    onKey: (String) -> Unit, status: String, onModel: () -> Unit, onFeedback: () -> Unit, back: () -> Unit) {
    var open by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    var setup by remember { mutableStateOf(false) }
    fun toggle(id: String) { open = if (open == id) "" else id }
    Surface(Modifier.fillMaxSize(), color = Color(0xFF0C0715), contentColor = Color.White) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth()) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(CARD).clickable(onClick = back), Alignment.Center) { Icon(painterResource(R.drawable.back), "Назад") }
                Text("Настройки", Modifier.align(Alignment.Center), fontSize = 18.sp)
            }
            Section("Профиль") {
                Item(R.drawable.user, "Ваше имя", name) { toggle("name") }
                if (open == "name") OutlinedTextField(name, onName, Modifier.fillMaxWidth().padding(12.dp), singleLine = true)
            }
            Section("Приложение") {
                Item(R.drawable.palette, "Тема", THEMES[theme].first) { onTheme((theme + 1) % THEMES.size) }
                Item(R.drawable.font, "Размер шрифта", "${(scale * 100).toInt()}%") { toggle("font") }
                if (open == "font") Slider(scale, onScale, Modifier.padding(horizontal = 16.dp), valueRange = .7f..1.2f)
                Item(R.drawable.snow, "Эффекты", SEASONS[effect]) { onEffect((effect + 1) % SEASONS.size) }
                Item(R.drawable.font, "Шрифт", FONTS[font].first) { toggle("face") }
                if (open == "face") FONTS.forEachIndexed { i, f -> Item(null, "    ${f.first}", end = if (i == font) R.drawable.check else null) { onFont(i) } }
                val context = androidx.compose.ui.platform.LocalContext.current
                val focused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
                val active = remember(focused) { assistantActive(context) }
                Item(R.drawable.spark, "Цифровой помощник", if (active) "включён" else "выключен") { setup = true }
                if (setup) AssistantSetup(context) { setup = false }
                Item(R.drawable.mic, "Язык голоса", VOICES[voice].first) { onVoice((voice + 1) % VOICES.size) }
            }
            Section("Искусственный интеллект") {
                Item(R.drawable.spark, "Модель", pretty(model), click = onModel)
                Item(R.drawable.key, "API-ключ", if (hasKey) "сохранён" else "не задан") { toggle("key") }
                if (open == "key") Column(Modifier.padding(12.dp)) {
                    OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth(), singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                    Button({ onKey(draft.trim()); draft = "" }) { Text("Сохранить и обновить модели") }
                    Text(status, color = MaterialTheme.colorScheme.primary)
                }
            }
            Section("О программе") {
                Item(R.drawable.info, "Версия", version, null) {}
                Item(R.drawable.help, "Помощь и обратная связь", click = onFeedback)
            }
        }
    }
}
