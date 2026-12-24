package com.qwelsy.task

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.scale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.io.File
import java.util.Calendar

private val GRAY = Color(0xFF9D97AD)

@Composable
private fun Ic(id: Int, label: String? = null, size: Int = 22, tint: Color = Color.White) =
    Icon(painterResource(id), label, Modifier.size(size.dp), tint)

/** Группа для списка чатов по дате последнего сообщения. */
private fun period(time: Long): String {
    val day = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val d = 86_400_000L
    return when {
        time >= day -> "Сегодня"
        time >= day - d -> "Вчера"
        time >= day - 7 * d -> "7 дней"
        time >= day - 30 * d -> "30 дней"
        else -> "Раньше"
    }
}

private class Chat(val file: File, val title: String, val body: String)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatsPanel(dir: File, current: File, changes: Int, visible: Boolean, name: String, accent: Color,
               onNew: () -> Unit, onOpen: (File) -> Unit, onDelete: (List<File>) -> Unit, onSettings: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<File>()) }
    var revision by remember { mutableStateOf(0) }
    val all = remember(visible, changes, revision, current) {
        if (!visible) emptyList() else chats(dir).map { f ->
            val messages = load(f)
            Chat(f, messages.firstOrNull()?.text?.take(60) ?: "Чат", messages.joinToString("\n") { it.text })
        }
    }
    val shown = all.filter { it.body.contains(query.trim(), ignoreCase = true) }
    fun leave() { selecting = false; selected = emptySet() }
    LaunchedEffect(visible) { if (!visible) leave() }
    BackHandler(visible && selecting) { leave() }

    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        TextField(query, { query = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true,
            placeholder = { Text("Поиск по чатам…") }, leadingIcon = { Ic(R.drawable.search, tint = GRAY) },
            shape = CircleShape, colors = TextFieldDefaults.colors(focusedContainerColor = GLASS, unfocusedContainerColor = GLASS,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
        Row(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(16.dp)).clickable { leave(); onNew() }.padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Ic(R.drawable.plus, tint = accent); Text("Новый чат", color = accent, fontWeight = FontWeight.Bold)
        }
        LazyColumn(Modifier.weight(1f)) {
            var last = ""
            shown.forEachIndexed { i, chat ->
                val group = period(chat.file.lastModified())
                if (group != last) {
                    last = group
                    item(key = "g$group") {
                        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = 10.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(group, Modifier.weight(1f), color = GRAY, fontSize = 14.sp)
                            if (i == 0) IconButton({ if (selecting) leave() else selecting = true }) { Ic(R.drawable.select, "Выбрать чаты", 20, if (selecting) accent else GRAY) }
                        }
                    }
                }
                item(key = chat.file.name) {
                    val move = Modifier.animateItem()
                    fun toggle() { selected = if (chat.file in selected) selected - chat.file else selected + chat.file }
                    Row(move.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(if (chat.file == current && !selecting) accent.copy(.3f) else Color.Transparent)
                        .combinedClickable(onClick = { if (selecting) toggle() else onOpen(chat.file) }, onLongClick = { selecting = true; toggle() })
                        .padding(horizontal = 10.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(chat.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (selecting) Box(Modifier.size(20.dp).clip(CircleShape).background(if (chat.file in selected) accent else GLASS), Alignment.Center) {
                            if (chat.file in selected) Ic(R.drawable.check, "Выбран", 14)
                        }
                    }
                }
            }
            if (visible && shown.isEmpty()) item { Text(if (query.isBlank()) "Пока нет чатов" else "Ничего не найдено", Modifier.padding(10.dp), color = GRAY) }
        }
        if (selecting) Button({ onDelete(selected.toList()); revision++; leave() }, Modifier.fillMaxWidth(), enabled = selected.isNotEmpty()) {
            Text("Удалить (${selected.size})")
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(20.dp)).clickable(onClick = onSettings).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(CircleShape).background(accent), Alignment.Center) {
                Text(name.trim().take(1).uppercase().ifEmpty { "Q" }, fontWeight = FontWeight.Bold)
            }
            Text(name.ifBlank { "Профиль" }, Modifier.weight(1f).padding(start = 12.dp), maxLines = 1)
            Ic(R.drawable.more, "Настройки", tint = GRAY)
        }
    }
}

@Composable
private fun Group(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    if (title != null) Text(title, Modifier.padding(start = 16.dp, top = 10.dp), color = GRAY, fontSize = 13.sp)
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = GLASS, contentColor = Color.White, border = EDGE) {
        Column(Modifier.padding(vertical = 4.dp), content = content)
    }
}

@Composable
private fun Line(icon: Int?, title: String, value: String = "", selected: Boolean = false, arrow: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Ic(icon); Spacer(Modifier.width(14.dp)) }
        Text(title, Modifier.weight(1f))
        if (value.isNotEmpty()) Text(value, color = GRAY)
        if (selected) Ic(R.drawable.check, "Выбрано", 20, MaterialTheme.colorScheme.primary)
        else if (arrow) { Spacer(Modifier.width(8.dp)); Ic(R.drawable.chevron, size = 16, tint = GRAY) }
    }
}

@Composable
private fun Toggle(title: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f)); Switch(value, onChange)
    }
}

@Composable
fun SettingsScreen(s: Settings, accent: Color, hasKey: Boolean, saveKey: suspend (String) -> String, clearChats: () -> Unit, pickWallpaper: () -> Unit, onClose: () -> Unit) {
    var page by remember { mutableStateOf("") }
    val context = LocalContext.current
    fun back() { if (page.isEmpty()) onClose() else page = "" }
    fun browse(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    BackHandler { back() }
    // clickable без эффекта не пропускает нажатия к чату под настройками
    Surface(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) {}, color = Color(0xFF0B0714), contentColor = Color.White) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 14.dp)) {
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), Alignment.Center) {
                IconButton({ back() }, Modifier.align(Alignment.CenterStart).clip(CircleShape).background(GLASS)) { Ic(R.drawable.back, "Назад") }
                Text(page.ifEmpty { "Настройки" }, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            AnimatedContent(page, Modifier.weight(1f), transitionSpec = {
                val side = if (targetState.isEmpty()) -1 else 1
                if (s.motion) (slideInHorizontally(spring(dampingRatio = .8f, stiffness = 400f)) { side * it / 3 } + fadeIn()) togetherWith
                    (slideOutHorizontally(tween(200)) { -side * it / 3 } + fadeOut(tween(150)))
                else EnterTransition.None togetherWith ExitTransition.None
            }, label = "page") { shown ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (shown) {
                    "" -> {
                        Group("Профиль") {
                            Line(R.drawable.user, "Настройки аккаунта") { page = "Аккаунт" }
                            Line(R.drawable.data, "Управление данными") { page = "Данные" }
                        }
                        Group("Приложение") {
                            Line(R.drawable.moon, "Внешний вид", s.themeName) { page = "Внешний вид" }
                            Line(R.drawable.font, "Размер шрифта", FONTS[s.font].first) { page = "Размер шрифта" }
                            Line(R.drawable.star, "Персонализация") { page = "Персонализация" }
                        }
                        Group("О программе") {
                            Line(R.drawable.info, "Проверить обновления", BuildConfig.VERSION_NAME) {
                                if (BuildConfig.REPO.isEmpty()) page = "Обновления" else browse("https://github.com/${BuildConfig.REPO}/releases/latest")
                            }
                        }
                        Group { Line(R.drawable.help, "Помощь") { page = "Помощь" } }
                    }
                    "Аккаунт" -> {
                        var draft by remember { mutableStateOf("") }
                        var status by remember { mutableStateOf("") }
                        val scope = rememberCoroutineScope()
                        OutlinedTextField(s.name, { s.name = it }, Modifier.fillMaxWidth(), label = { Text("Как вас зовут") }, singleLine = true)
                        OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth(), label = { Text(if (hasKey) "Новый ключ (старый сохранён)" else "Gemini API-ключ") },
                            singleLine = true, visualTransformation = PasswordVisualTransformation())
                        Button({ status = "Проверяю…"; scope.launch { status = saveKey(draft); draft = "" } }, Modifier.fillMaxWidth()) {
                            Text("Сохранить ключ и обновить модели")
                        }
                        if (status.isNotEmpty()) Text(status, color = accent)
                    }
                    "Данные" -> {
                        var sure by remember { mutableStateOf(false) }
                        var done by remember { mutableStateOf(false) }
                        Text("Чаты и фото хранятся только на этом телефоне. Сообщения и фото отправляются в Gemini, чтобы получить ответ.", color = GRAY)
                        Button({ if (sure) { clearChats(); sure = false; done = true } else { sure = true; done = false } }, Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB3261E), contentColor = Color.White)) {
                            Text(if (sure) "Нажмите ещё раз, чтобы удалить" else "Удалить все чаты")
                        }
                        if (done) Text("Все чаты удалены", color = accent)
                    }
                    "Внешний вид" -> Appearance(s, pickWallpaper)
                    "Размер шрифта" -> {
                        Group { FONTS.forEachIndexed { i, f -> Line(null, f.first, selected = i == s.font, arrow = false) { s.font = i } } }
                        Text("Так будет выглядеть текст в чате.", Modifier.padding(16.dp))
                    }
                    "Персонализация" -> {
                        Group("Длина ответа") {
                            LENGTH.forEachIndexed { i, l -> Line(null, l.replaceFirstChar { it.uppercase() }, selected = i == s.length, arrow = false) { s.length = i } }
                        }
                        Group { Toggle("Режим теста: только вариант ответа", s.test) { s.test = it } }
                        OutlinedTextField(s.wishes, { s.wishes = it.take(500) }, Modifier.fillMaxWidth(), label = { Text("Как вам отвечать") },
                            placeholder = { Text("Например: проще, с примерами, на «ты»") }, minLines = 3)
                    }
                    "Обновления" -> Text("Эта сборка сделана не на GitHub, поэтому проверить обновления из приложения нельзя.", color = GRAY)
                    "Помощь" -> Text("1. Добавьте API-ключ Gemini в настройках аккаунта.\n\n2. Напишите вопрос или приложите фото кнопкой «+».\n\n" +
                        "3. Модель и уровень размышления меняются кнопкой в поле ввода.\n\n4. Чтобы получить чертёж или схему, попросите «нарисуй».\n\n" +
                        "5. Чтобы удалить чаты, удерживайте один из них в боковой панели.")
                }
                Spacer(Modifier.height(16.dp))
            }
            }
        }
    }
}

@Composable
private fun Chips(options: List<String>, selected: Int, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { i, o -> FilterChip(i == selected, { onPick(i) }, { Text(o) }) }
    }
}

@Composable
private fun Appearance(s: Settings, pickWallpaper: () -> Unit) {
    val accent by animateColorAsState(s.accent, label = "accent")
    // предпросмотр: видно результат, не выходя из настроек
    Box(Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(24.dp))) {
        Backdrop(s)
        Column(Modifier.fillMaxSize().padding(12.dp), Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
            listOf(true to "Привет!", false to "Привет! Чем помочь?").forEach { (me, text) ->
                Box(Modifier.fillMaxWidth(), if (me) Alignment.CenterEnd else Alignment.CenterStart) {
                    Surface(color = bubbleColor(accent, me), contentColor = Color.White, shape = bubbleShape(s.corner, me)) {
                        Text(text, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                    }
                }
            }
        }
    }
    Group("Цвет") {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            (THEMES.map { it.second } + Color.hsv(s.hue, .65f, .95f)).forEachIndexed { i, color ->
                val size by animateFloatAsState(if (i == s.theme) 1f else .8f, spring(dampingRatio = .4f), label = "color")
                Box(Modifier.size(40.dp).scale(size).clip(CircleShape).background(color).clickable { s.theme = i }, Alignment.Center) {
                    if (i == s.theme) Ic(R.drawable.check, "Выбран", 18) else if (i == THEMES.size) Ic(R.drawable.plus, "Свой цвет", 18)
                }
            }
        }
        if (s.theme == THEMES.size) Slider(s.hue, { s.hue = it }, Modifier.padding(horizontal = 16.dp), valueRange = 0f..360f)
    }
    Group("Фон") {
        Chips(BACKGROUNDS, s.background) { if (it == 3 && s.wallpaper.isEmpty()) pickWallpaper() else s.background = it }
        if (s.background == 3) Line(null, "Выбрать другое фото") { pickWallpaper() }
    }
    Group("Частицы") { Chips(PARTICLES, s.particles) { s.particles = it } }
    Group("Скругление сообщений") {
        Slider(s.corner, { s.corner = it }, Modifier.padding(horizontal = 16.dp), valueRange = 8f..32f)
    }
    Group { Toggle("Анимации", s.motion) { s.motion = it } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSheet(s: Settings, models: List<String>, onClose: () -> Unit) {
    var levels by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF171029), contentColor = Color.White) {
        Scaled(FONTS[s.font].second) {
            BackHandler(levels) { levels = false }
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (levels) "Размышление" else "Выбор модели", Modifier.align(Alignment.CenterHorizontally), fontSize = 19.sp, fontWeight = FontWeight.Bold)
                if (levels) Group {
                    THINK.forEachIndexed { i, t -> Line(null, t.replaceFirstChar { it.uppercase() }, selected = i == s.think, arrow = false) { s.think = i; levels = false } }
                } else {
                    Surface(Modifier.fillMaxWidth().weight(1f, fill = false), shape = RoundedCornerShape(22.dp), color = GLASS, contentColor = Color.White) {
                        LazyColumn {
                            items(models) { m -> Line(R.drawable.star, m.removePrefix("gemini-"), selected = m == s.model, arrow = false) { s.model = m } }
                        }
                    }
                    Group { Line(null, "Размышление", THINK[s.think].replaceFirstChar { it.uppercase() }) { levels = true } }
                }
                Text("Чем выше уровень, тем дольше модель думает перед ответом.", Modifier.padding(start = 16.dp), color = GRAY, fontSize = 13.sp)
            }
        }
    }
}
