package com.qwelsy.task

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.File
import kotlin.concurrent.thread
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

val THEMES = listOf("Фиолетовая" to Color(0xFF8B5CF6), "Синяя" to Color(0xFF3B82F6), "Розовая" to Color(0xFFDB2777))
private val GLASS = Color(0x1AFFFFFF)
private val EDGE = BorderStroke(1.dp, Brush.linearGradient(listOf(Color(0x66FFFFFF), Color(0x14FFFFFF))))
val THINK = listOf("минимум", "низкое", "среднее", "высокое")
val LENGTH = listOf("кратко", "обычно", "подробно")

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { App(this); AssistantOffer(this); WhatsNew(this) }
    }
}

fun load(f: File): List<Msg> = runCatching {
    val a = JSONArray(f.readText())
    List(a.length()) { i ->
        val o = a.getJSONObject(i); val p = o.getJSONArray("i")
        Msg(o.getBoolean("m"), o.getString("t"), List(p.length()) { p.getString(it) })
    }
}.getOrDefault(emptyList())

private fun chats(dir: File) = dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }

fun save(f: File, list: List<Msg>) = f.writeText(JSONArray(list.map {
    JSONObject().put("m", it.me).put("t", it.text).put("i", JSONArray(it.images))
}).toString())

/** Копирует фото в память приложения, уменьшая большие. */
fun import(act: Activity, uri: Uri): String? = runCatching {
    val bytes = act.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
    var sample = 1
    while (maxOf(size.outWidth, size.outHeight) / sample > 2200) sample *= 2
    var bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })!!
    // фото из галереи часто повёрнуты: учитываем EXIF
    val turn = when (android.media.ExifInterface(bytes.inputStream()).getAttributeInt("Orientation", 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f }
    if (turn != 0f) bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, android.graphics.Matrix().apply { postRotate(turn) }, true)
    val out = File(act.filesDir, "p${System.nanoTime()}.jpg")
    out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }
    out.path
}.getOrNull()

@Composable
fun App(act: Activity) {
    val prefs = remember { act.getSharedPreferences("q", 0) }
    var theme by remember { mutableStateOf(prefs.getInt("theme", 0)) }
    val accent = THEMES[theme].second
    MaterialTheme(darkColorScheme(primary = accent, onPrimary = Color.White, secondaryContainer = accent.copy(.45f), surface = Color(0xFF120B22), onSurface = Color(0xFFF8F5FF))) {
        val dir = remember { File(act.filesDir, "chats").apply { mkdirs() } }
        fun newFile() = File(dir, "${System.currentTimeMillis()}.json")
        var file by remember {
            // чат, переданный из окошка помощника
            val passed = act.intent.getStringExtra("chat")?.let { File(dir, File(it).name) }?.takeIf { it.exists() }
            mutableStateOf(passed ?: chats(dir).firstOrNull() ?: newFile())
        }
        var messages by remember { mutableStateOf(load(file)) }
        var key by remember { mutableStateOf(Crypto.decrypt(prefs.getString("key", "")!!)) }
        var model by remember { mutableStateOf(prefs.getString("model2", "gemini-3.5-flash-lite")!!) }
        var models by remember { mutableStateOf(listOf("gemini-3.5-flash-lite", "gemini-3.5-flash", "gemini-flash-latest")) }
        var name by remember { mutableStateOf(prefs.getString("name", "")!!) }
        var effect by remember { mutableStateOf(prefs.getInt("season", 0)) }
        var font by remember { mutableStateOf(prefs.getInt("font", 0)) }
        var fontStamp by remember { mutableStateOf(0) }
        var voice by remember { mutableStateOf(prefs.getInt("voice", 0)) }
        val fontFile = remember { File(act.filesDir, "font.ttf") }
        var think by remember { mutableStateOf(prefs.getInt("think", 2)) }
        var length by remember { mutableStateOf(prefs.getInt("length", 1)) }
        var test by remember { mutableStateOf(prefs.getBoolean("test", false)) }
        var sheet by remember { mutableStateOf(false) }
        var settings by remember { mutableStateOf(false) }
        var scale by remember { mutableStateOf(prefs.getFloat("scale", .88f)) }
        var status by remember { mutableStateOf("") }
        var query by remember { mutableStateOf("") }
        var revision by remember { mutableStateOf(0) }
        val density = androidx.compose.ui.platform.LocalDensity.current
        var input by remember { mutableStateOf("") }
        var photos by remember { mutableStateOf(listOf<String>()) }
        var current by remember { mutableStateOf<Request?>(null) }
        var live by remember { mutableStateOf("") }
        var error by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        val drawer = rememberDrawerState(DrawerValue.Closed)
        val list = rememberLazyListState()
        BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
        BackHandler(settings) { settings = false }

        fun stop() {
            val r = current ?: return
            r.stopped = true
            thread { r.connection?.disconnect() }
            if (live.isNotBlank()) { messages = messages + Msg(false, live); save(file, messages) }
            live = ""; current = null
        }
        fun request() {
            val r = Request(); current = r; live = ""; error = ""
            val history = messages
            val target = file
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        Gemini.stream(key, model, history, think, length, test, { Base64.encodeToString(File(it).readBytes(), Base64.NO_WRAP) }, r) {
                            if (!r.stopped) live += it
                        }
                    }
                    if (!r.stopped) { messages = history + Msg(false, live); save(target, messages); live = ""; current = null }
                } catch (e: Exception) {
                    if (!r.stopped) { error = e.message ?: "Нет соединения."; live = ""; current = null }
                }
            }
        }
        fun send() {
            if (key.isBlank()) { error = "Добавьте API-ключ в настройках."; settings = true; return }
            stop()
            messages = messages + Msg(true, input.trim(), photos)
            save(file, messages); input = ""; photos = emptyList(); request()
        }
        fun openChat(f: File) {
            stop(); file = f; messages = load(f); photos = emptyList(); error = ""
            scope.launch { drawer.close() }
        }
        fun add(uris: List<Uri>) {
            scope.launch { photos = (photos + withContext(Dispatchers.IO) { uris.mapNotNull { import(act, it) } }).take(10) }
        }
        val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { add(it) }
        val scan = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            add(GmsDocumentScanningResult.fromActivityResultIntent(result.data)?.pages?.map { it.imageUri }.orEmpty())
        }
        fun camera() {
            val options = GmsDocumentScannerOptions.Builder().setGalleryImportAllowed(false).setPageLimit(10)
                .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
                .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL).build()
            GmsDocumentScanning.getClient(options).getStartScanIntent(act)
                .addOnSuccessListener { scan.launch(IntentSenderRequest.Builder(it).build()) }
                .addOnFailureListener { error = "Сканер не открылся: нужны сервисы Google Play." }
        }

        val family = remember(font, fontStamp) {
            val face = if (font == FONTS.lastIndex) runCatching { android.graphics.Typeface.createFromFile(fontFile) }.getOrDefault(android.graphics.Typeface.DEFAULT)
                else android.graphics.Typeface.create(FONTS[font].second, android.graphics.Typeface.NORMAL)
            androidx.compose.ui.text.font.FontFamily(face)
        }
        val pickFont = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) runCatching {
                val temp = File(act.filesDir, "font.tmp")
                act.contentResolver.openInputStream(uri)!!.use { src -> temp.outputStream().use { src.copyTo(it) } }
                android.graphics.Typeface.Builder(temp).build()!!
                temp.renameTo(fontFile); font = FONTS.lastIndex; fontStamp++; prefs.edit().putInt("font", font).apply()
            }.onFailure { status = "Не получилось открыть этот шрифт" }
        }
        val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val said = result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (said != null) input = (input + " " + said).trim()
        }
        fun listen() {
            val intent = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, VOICES[voice].second)
            runCatching { speech.launch(intent) }.onFailure { error = "На телефоне нет голосового ввода (нужно приложение Google)." }
        }
        val type = MaterialTheme.typography
        fun androidx.compose.ui.text.TextStyle.own() = copy(fontFamily = family)
        MaterialTheme(typography = type.copy(bodyLarge = type.bodyLarge.own(), bodyMedium = type.bodyMedium.own(), bodySmall = type.bodySmall.own(),
            titleMedium = type.titleMedium.own(), labelLarge = type.labelLarge.own(), labelSmall = type.labelSmall.own())) {
        CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, density.fontScale * scale),
            LocalContentColor provides Color(0xFFF8F5FF), LocalTextStyle provides MaterialTheme.typography.bodyLarge) {
        val snow = rememberSnow(season(effect) == 1)
        ModalNavigationDrawer(drawerState = drawer, gesturesEnabled = !settings, drawerContent = {
            ModalDrawerSheet(Modifier.width(320.dp), drawerContainerColor = Color(0xFF0C0715)) {
                Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    TextField(query, { query = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, shape = CircleShape,
                        placeholder = { Text("Поиск в чатах") }, leadingIcon = { Icon(painterResource(R.drawable.search), null) },
                        colors = TextFieldDefaults.colors(focusedContainerColor = CARD, unfocusedContainerColor = CARD, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
                    TextButton({ openChat(newFile()) }) { Text("+ Новый чат") }
                    // заголовок, первое сообщение и давность каждого чата
                    val found = if (drawer.isClosed || revision < 0) emptyList() else remember(query, revision, messages.size, drawer.targetValue) {
                        val today = java.time.LocalDate.now()
                        chats(dir).mapNotNull { f ->
                            val chat = load(f)
                            if (chat.isEmpty() || (query.isNotBlank() && chat.none { it.text.contains(query, true) })) return@mapNotNull null
                            val day = java.time.Instant.ofEpochMilli(f.lastModified()).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                            val age = java.time.temporal.ChronoUnit.DAYS.between(day, today)
                            Triple(f, chat.first().text.take(40).ifBlank { "Фото" }, if (age <= 0) "Сегодня" else if (age == 1L) "Вчера" else if (age <= 30) "30 дней" else "Раньше")
                        }
                    }
                    LazyColumn(Modifier.weight(1f)) {
                        itemsIndexed(found) { i, (f, title, group) ->
                            if (i == 0 || found[i - 1].third != group) Text(group, Modifier.padding(top = 14.dp, bottom = 4.dp), color = Color.Gray, fontSize = 13.sp)
                            Row(Modifier.clip(RoundedCornerShape(14.dp)).background(if (f == file) accent.copy(.3f) else Color.Transparent).clickable { openChat(f) }.padding(start = 10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(title, Modifier.weight(1f), maxLines = 1)
                                TextButton({
                                    if (f == file) stop()
                                    load(f).flatMap { it.images }.forEach { File(it).delete() }
                                    f.delete()
                                    if (f == file) { file = newFile(); messages = emptyList() }
                                    revision++
                                }) { Text("✕", color = Color.Gray) }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().clickable { settings = true; scope.launch { drawer.close() } }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(40.dp).clip(CircleShape).background(accent), Alignment.Center) { Text(name.take(1).uppercase().ifEmpty { "Q" }) }
                        Text(name.ifBlank { "Профиль" }, Modifier.weight(1f).padding(start = 12.dp))
                        Icon(painterResource(R.drawable.dots), "Настройки")
                    }
                }
            }
        }) {
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF05030A), lerp(accent, Color.Black, .68f), Color(0xFF07040E))))) {
                Weather(season(effect), snow)
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ scope.launch { drawer.open() } }) { Icon(painterResource(R.drawable.menu), "Меню") }
                        Text("QAI", Modifier.weight(1f).padding(start = 8.dp), fontSize = 24.sp, fontWeight = FontWeight.Black)
                        IconButton({ openChat(newFile()) }) { Text("+", fontSize = 26.sp) }
                    }
                    AnimatedContent(file, Modifier.weight(1f).fillMaxWidth(), transitionSpec = {
                        (fadeIn(tween(350)) + slideInVertically { it / 8 }) togetherWith fadeOut(tween(150))
                    }, label = "chat") { shown ->
                        if (shown != file) return@AnimatedContent
                        if (messages.isEmpty() && current == null) Greeting(name, accent)
                        else LazyColumn(Modifier.fillMaxSize(), list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            itemsIndexed(messages) { i, m ->
                                val last = i == messages.lastIndex && current == null
                                Box(Modifier.animateItem()) { Bubble(m, accent, last = last, retry = if (last && !m.me) ({ messages = messages.dropLast(1); save(file, messages); request() }) else null) }
                            }
                            if (current != null) item { if (live.isEmpty()) Dots(accent) else Typing(live, accent) }
                        }
                    }
                    LaunchedEffect(messages.size, live.length, file) {
                        val last = messages.size - if (current == null) 1 else 0
                        if (last >= 0 && !list.isScrollInProgress) list.scrollToItem(last, 100_000)
                    }
                    if (error.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(error, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                        if (messages.lastOrNull()?.me == true && current == null) TextButton({ request() }) { Text("Повторить") }
                    }
                    AnimatedVisibility(photos.isNotEmpty()) {
                        Photos(photos) { gone -> photos = photos - gone }
                    }
                    if (season(effect) == 1) SnowPile(snow)
                    Surface(shape = RoundedCornerShape(28.dp), color = GLASS, contentColor = Color.White, border = EDGE) {
                        Column(Modifier.padding(6.dp).animateContentSize()) {
                            TextField(input, { input = it }, Modifier.fillMaxWidth(), placeholder = { Text("Напишите сообщение") }, maxLines = 5,
                                colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton({ camera() }) { Icon(painterResource(R.drawable.camera), "Камера") }
                                IconButton({ gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Icon(painterResource(R.drawable.gallery), "Галерея") }
                                IconButton({ listen() }) { Icon(painterResource(R.drawable.mic), "Голосовой ввод") }
                                FilterChip(false, { sheet = true }, { Text(pretty(model) + " · " + if (test) "тест" else THINK[think], maxLines = 1) },
                                    Modifier.weight(1f, false), leadingIcon = { Icon(painterResource(R.drawable.spark), null, Modifier.size(16.dp), accent) })
                                Spacer(Modifier.weight(.01f))
                                val stopping = current != null && input.isBlank() && photos.isEmpty()
                                FilledIconButton({ if (stopping) stop() else send() }, enabled = stopping || input.isNotBlank() || photos.isNotEmpty()) {
                                    Icon(painterResource(if (stopping) R.drawable.stop else R.drawable.send), if (stopping) "Стоп" else "Отправить")
                                }
                            }
                        }
                    }
                }
                if (season(effect) == 1) SnowBall(snow)
            }
        }
        AnimatedVisibility(settings, enter = slideInHorizontally { it } + fadeIn(), exit = slideOutHorizontally { it } + fadeOut()) {
            SettingsScreen(name, theme, effect, font, voice, scale, model, key.isNotEmpty(),
                act.packageManager.getPackageInfo(act.packageName, 0).versionName ?: "",
                { name = it; prefs.edit().putString("name", it).apply() },
                { theme = it; prefs.edit().putInt("theme", it).apply() },
                { effect = it; prefs.edit().putInt("season", it).apply() },
                { if (it == FONTS.lastIndex) pickFont.launch(arrayOf("*/*")) else { font = it; prefs.edit().putInt("font", it).apply() } },
                { voice = it; prefs.edit().putInt("voice", it).apply() },
                { scale = it; prefs.edit().putFloat("scale", it).apply() },
                { draft ->
                    status = "Проверяю…"
                    scope.launch {
                        try {
                            val k = draft.ifEmpty { key }
                            models = withContext(Dispatchers.IO) { Gemini.models(k) }
                            key = k; prefs.edit().putString("key", Crypto.encrypt(k)).apply()
                            status = "Ключ сохранён"
                        } catch (e: Exception) { status = e.message ?: "Нет соединения." }
                    }
                }, status, { sheet = true },
                { runCatching { act.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse("https://t.me/cujay"))) } },
                { settings = false })
        }
        if (sheet) ModelSheet(models, model, think, length, test,
            { model = it; prefs.edit().putString("model2", it).apply() },
            { think = it; prefs.edit().putInt("think", it).apply() },
            { length = it; prefs.edit().putInt("length", it).apply() },
            { test = it; prefs.edit().putBoolean("test", it).apply() },
            { sheet = false })
        }
        }
    }
}

@Composable
fun Greeting(name: String, accent: Color) {
    val float by rememberInfiniteTransition(label = "g").animateFloat(-8f, 8f, infiniteRepeatable(tween(2200), RepeatMode.Reverse), label = "f")
    Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
        Box(Modifier.offset(y = float.dp).size(110.dp).clip(CircleShape).background(Brush.radialGradient(listOf(accent, Color.Transparent))), Alignment.Center) {
            Text("QAI", fontSize = 34.sp, fontWeight = FontWeight.Black, color = Color.White)
        }
        val hour = java.time.LocalTime.now().hour
        val hello = if (hour in 5..11) "Доброе утро" else if (hour in 12..17) "Добрый день" else if (hour in 18..22) "Добрый вечер" else "Доброй ночи"
        Text(if (name.isBlank()) hello else "$hello, $name", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text("Над чем поработаем?", color = Color.LightGray)
    }
}

@Composable
fun Dots(accent: Color) {
    val t by rememberInfiniteTransition(label = "d").animateFloat(0f, 3f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "i")
    Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(3) { i -> Box(Modifier.offset(y = if (t.toInt() == i) (-6).dp else 0.dp).size(9.dp).clip(CircleShape).background(accent)) }
    }
}

/** Плавно «допечатывает» пришедший текст. */
@Composable
fun Typing(text: String, accent: Color) {
    val latest by rememberUpdatedState(text)
    var shown by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            if (shown < latest.length) shown += maxOf(1, (latest.length - shown) / 12)
            delay(16)
        }
    }
    Bubble(Msg(false, text.take(shown)), accent, typing = true)
}

@Composable
fun Bubble(m: Msg, accent: Color, typing: Boolean = false, last: Boolean = false, retry: (() -> Unit)? = null, preview: Boolean = true) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val clip = LocalClipboardManager.current
    var copied by remember(m.text) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth(), contentAlignment = if (m.me) Alignment.CenterEnd else Alignment.CenterStart) {
        // как в Gemini: свои сообщения в пузыре, ответы без пузыря на всю ширину
        Surface(if (m.me) Modifier.widthIn(max = 290.dp) else Modifier.fillMaxWidth(), contentColor = Color.White,
            color = if (m.me) accent.copy(.28f) else Color.Transparent, shape = RoundedCornerShape(26.dp)) {
            Column(Modifier.padding(horizontal = if (m.me) 18.dp else 4.dp, vertical = if (m.me) 12.dp else 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (m.images.isNotEmpty()) { if (preview) Photos(m.images) else Text("Фото: ${m.images.size}", color = Color.LightGray) }
                val pictures = Regex("<svg[\\s\\S]*?</svg>")
                fun clean(t: String) = t.replace(Regex("```[a-zA-Z]*"), "").trim()
                @Composable fun plain(t: String) { if (clean(t).isNotEmpty()) SelectionContainer { Text(clean(t)) } }
                var from = 0
                pictures.findAll(m.text).forEach { found ->
                    plain(m.text.substring(from, found.range.first))
                    Drawing(found.value)
                    from = found.range.last + 1
                }
                val rest = m.text.substring(from)
                val unfinished = rest.indexOf("<svg")
                if (unfinished >= 0) { plain(rest.take(unfinished)); Text("Рисую…", color = accent) } else plain(rest)
                if (!m.me && !typing) {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Action(if (copied) R.drawable.check else R.drawable.copy, "Копировать") { clip.setText(AnnotatedString(m.text)); copied = true }
                        if (retry != null) Action(R.drawable.retry, "Ответить заново", retry)
                        Action(R.drawable.share, "Поделиться") {
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, m.text)
                            context.startActivity(android.content.Intent.createChooser(send, null))
                        }
                        Speak(m.text)
                    }
                    if (last) Text("QAI — это ИИ. Он может ошибаться.", fontSize = 12.sp, color = Color.Gray)
                }
            }
        }
    }
}

@Composable
fun Action(icon: Int, label: String, click: () -> Unit) {
    IconButton(click, Modifier.size(40.dp)) { Icon(painterResource(icon), label, Modifier.size(19.dp), Color.LightGray) }
}

/** Озвучка ответа голосом телефона; повторное нажатие останавливает. */
@Composable
fun Speak(text: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var voice by remember { mutableStateOf<android.speech.tts.TextToSpeech?>(null) }
    DisposableEffect(Unit) { onDispose { voice?.shutdown() } }
    fun say(v: android.speech.tts.TextToSpeech) {
        v.language = java.util.Locale(if (text.any { it in "іїєґІЇЄҐ" }) "uk" else "ru")
        v.speak(text.replace(Regex("<svg[\\s\\S]*?</svg>|```[a-z]*"), "").take(3900), android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "a")
    }
    Action(R.drawable.speak, "Озвучить") {
        val v = voice
        if (v == null) {
            var created: android.speech.tts.TextToSpeech? = null
            created = android.speech.tts.TextToSpeech(context.applicationContext) { if (it == 0) created?.let(::say) }
            voice = created
        } else if (v.isSpeaking) v.stop() else say(v)
    }
}

@Composable
fun Drawing(svg: String) {
    val box = Regex("viewBox=[\"']\\s*[\\d.-]+[ ,]+[\\d.-]+[ ,]+([\\d.]+)[ ,]+([\\d.]+)").find(svg)
    val ratio = box?.let { it.groupValues[1].toFloat() / it.groupValues[2].toFloat() }?.coerceIn(.4f, 3f) ?: 1f
    // без viewBox рисунок не растягивается, поэтому добавляем его из width и height
    val tag = svg.substringBefore('>')
    fun side(n: String) = Regex("\\s$n=[\"']([\\d.]+)").find(tag)?.groupValues?.get(1)
    val w = side("width"); val h = side("height")
    val fixed = if (box == null && w != null && h != null) svg.replaceFirst("<svg", "<svg viewBox='0 0 $w $h'") else svg
    val real = if (box == null && w != null && h != null) (w.toFloat() / h.toFloat()).coerceIn(.4f, 3f) else ratio
    AndroidView({ c -> WebView(c).apply {
        layoutParams = android.view.ViewGroup.LayoutParams(-1, -1)
        settings.javaScriptEnabled = false; settings.blockNetworkLoads = true
    } }, Modifier.width(300.dp).aspectRatio(real),
        update = { if (it.tag != fixed) { it.tag = fixed
            it.loadDataWithBaseURL(null, "<meta name='viewport' content='width=device-width'><style>html,body{margin:0;height:100%;background:#fff}svg{width:100%;height:100%}</style>$fixed", "text/html", "utf-8", null) } })
}
