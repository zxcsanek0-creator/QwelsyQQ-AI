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

private val THEMES = listOf("Фиолетовая" to Color(0xFF8B5CF6), "Синяя" to Color(0xFF3B82F6), "Розовая" to Color(0xFFDB2777))
private val GLASS = Color(0x1AFFFFFF)
private val EDGE = BorderStroke(1.dp, Brush.linearGradient(listOf(Color(0x66FFFFFF), Color(0x14FFFFFF))))
private val THINK = listOf("минимум", "низкое", "среднее", "высокое")
private val LENGTH = listOf("кратко", "обычно", "подробно")

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { App(this) }
    }
}

private fun load(f: File): List<Msg> = runCatching {
    val a = JSONArray(f.readText())
    List(a.length()) { i ->
        val o = a.getJSONObject(i); val p = o.getJSONArray("i")
        Msg(o.getBoolean("m"), o.getString("t"), List(p.length()) { p.getString(it) })
    }
}.getOrDefault(emptyList())

private fun chats(dir: File) = dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }

private fun save(f: File, list: List<Msg>) = f.writeText(JSONArray(list.map {
    JSONObject().put("m", it.me).put("t", it.text).put("i", JSONArray(it.images))
}).toString())

/** Копирует фото в память приложения, уменьшая большие. */
private fun import(act: Activity, uri: Uri): String? = runCatching {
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
        var file by remember { mutableStateOf(chats(dir).firstOrNull() ?: newFile()) }
        var messages by remember { mutableStateOf(load(file)) }
        var key by remember { mutableStateOf(Crypto.decrypt(prefs.getString("key", "")!!)) }
        var model by remember { mutableStateOf(prefs.getString("model2", "gemini-3.5-flash-lite")!!) }
        var models by remember { mutableStateOf(listOf("gemini-3.5-flash-lite", "gemini-3.5-flash", "gemini-flash-latest")) }
        var name by remember { mutableStateOf(prefs.getString("name", "")!!) }
        var snow by remember { mutableStateOf(prefs.getBoolean("snow", true)) }
        var think by remember { mutableStateOf(prefs.getInt("think", 2)) }
        var length by remember { mutableStateOf(prefs.getInt("length", 1)) }
        var test by remember { mutableStateOf(prefs.getBoolean("test", false)) }
        var sliders by remember { mutableStateOf(false) }
        var input by remember { mutableStateOf("") }
        var photos by remember { mutableStateOf(listOf<String>()) }
        var current by remember { mutableStateOf<Request?>(null) }
        var live by remember { mutableStateOf("") }
        var error by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        val drawer = rememberDrawerState(DrawerValue.Closed)
        val list = rememberLazyListState()
        BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }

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
            if (key.isBlank()) { error = "Добавьте API-ключ в меню."; scope.launch { drawer.open() }; return }
            stop()
            messages = messages + Msg(true, input.trim().ifEmpty { "Реши задание на фото." }, photos)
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

        ModalNavigationDrawer(drawerState = drawer, drawerContent = {
            ModalDrawerSheet(Modifier.width(310.dp), drawerContainerColor = Color(0xF2120B22)) {
                var draft by remember { mutableStateOf("") }
                var status by remember { mutableStateOf("") }
                var revision by remember { mutableStateOf(0) }
                LazyColumn(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Text("QAI", fontSize = 30.sp, fontWeight = FontWeight.Black, color = accent)
                        Button({ openChat(newFile()) }, Modifier.fillMaxWidth()) { Text("Новый чат") }
                    }
                    itemsIndexed(if (drawer.isClosed || revision < 0) emptyList() else chats(dir).toList()) { _, f ->
                        val title = remember(f, messages.size) { load(f).firstOrNull()?.text?.take(40) ?: "Чат" }
                        Row(Modifier.clip(RoundedCornerShape(16.dp)).background(if (f == file) accent.copy(.35f) else GLASS).clickable { openChat(f) }.padding(start = 14.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(title, Modifier.weight(1f), maxLines = 1)
                            TextButton({
                                if (f == file) stop()
                                load(f).flatMap { it.images }.forEach { File(it).delete() }
                                f.delete()
                                if (f == file) { file = newFile(); messages = emptyList() }
                                revision++
                                status = "Чат удалён"
                            }) { Text("✕") }
                        }
                    }
                    item {
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        OutlinedTextField(name, { name = it; prefs.edit().putString("name", it).apply() }, label = { Text("Как вас зовут") }, singleLine = true)
                        Text("Тема", Modifier.padding(top = 10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            THEMES.forEachIndexed { i, t -> Box(Modifier.size(38.dp).clip(CircleShape).background(t.second)
                                .border(if (i == theme) 3.dp else 0.dp, if (i == theme) Color.White else Color.Transparent, CircleShape)
                                .clickable { theme = i; prefs.edit().putInt("theme", i).apply() }) }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Снег", Modifier.weight(1f)); Switch(snow, { snow = it; prefs.edit().putBoolean("snow", it).apply() })
                        }
                        OutlinedTextField(draft, { draft = it }, label = { Text(if (key.isEmpty()) "Gemini API-ключ" else "Новый ключ (старый сохранён)") },
                            singleLine = true, visualTransformation = PasswordVisualTransformation())
                        Button({
                            status = "Проверяю…"
                            scope.launch {
                                try {
                                    val k = draft.trim().ifEmpty { key }
                                    models = withContext(Dispatchers.IO) { Gemini.models(k) }
                                    key = k; draft = ""; prefs.edit().putString("key", Crypto.encrypt(k)).apply()
                                    status = "Ключ сохранён, выберите модель ниже"
                                } catch (e: Exception) { status = e.message ?: "Нет соединения." }
                            }
                        }) { Text("Сохранить ключ и обновить модели") }
                        if (status.isNotEmpty()) Text(status, color = accent)
                        Text("Модель: $model", Modifier.padding(top = 10.dp))
                    }
                    itemsIndexed(models) { _, m ->
                        fun pick() { model = m; prefs.edit().putString("model2", m).apply() }
                        Row(Modifier.fillMaxWidth().clickable { pick() }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(m == model, { pick() }); Text(m)
                        }
                    }
                }
            }
        }) {
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF05030A), lerp(accent, Color.Black, .68f), Color(0xFF07040E))))) {
                if (snow) Snow()
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ scope.launch { drawer.open() } }) { Icon(painterResource(R.drawable.menu), "Меню") }
                        Text("QAI", Modifier.weight(1f).padding(start = 8.dp), fontSize = 24.sp, fontWeight = FontWeight.Black)
                        Text(model.removePrefix("gemini-"), fontSize = 12.sp, color = Color.LightGray)
                    }
                    AnimatedContent(file, Modifier.weight(1f).fillMaxWidth(), transitionSpec = {
                        (fadeIn(tween(350)) + slideInVertically { it / 8 }) togetherWith fadeOut(tween(150))
                    }, label = "chat") { shown ->
                        if (shown != file) return@AnimatedContent
                        if (messages.isEmpty() && current == null) Greeting(name, accent)
                        else LazyColumn(Modifier.fillMaxSize(), list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            itemsIndexed(messages) { _, m -> Bubble(m, accent) }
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Фото: ${photos.size} из 10", Modifier.weight(1f)); TextButton({ photos = emptyList() }) { Text("Убрать") }
                        }
                    }
                    Surface(shape = RoundedCornerShape(28.dp), color = GLASS, contentColor = Color.White, border = EDGE) {
                        Column(Modifier.padding(6.dp).animateContentSize()) {
                            TextField(input, { input = it }, Modifier.fillMaxWidth(), placeholder = { Text("Напишите сообщение") }, maxLines = 5,
                                colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton({ camera() }) { Icon(painterResource(R.drawable.camera), "Камера") }
                                IconButton({ gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Icon(painterResource(R.drawable.gallery), "Галерея") }
                                Spacer(Modifier.weight(1f))
                                val stopping = current != null && input.isBlank() && photos.isEmpty()
                                FilledIconButton({ if (stopping) stop() else send() }, enabled = stopping || input.isNotBlank() || photos.isNotEmpty()) {
                                    Icon(painterResource(if (stopping) R.drawable.stop else R.drawable.send), if (stopping) "Стоп" else "Отправить")
                                }
                            }
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(sliders, { sliders = !sliders }, { Text("Размышление: ${THINK[think]}") })
                        FilterChip(sliders, { sliders = !sliders }, { Text("Ответ: ${LENGTH[length]}") })
                        FilterChip(test, { test = !test; prefs.edit().putBoolean("test", test).apply() }, { Text("Тест") })
                    }
                    AnimatedVisibility(sliders) {
                        Column {
                            Slider(think.toFloat(), { think = Math.round(it); prefs.edit().putInt("think", think).apply() }, valueRange = 0f..3f, steps = 2)
                            Slider(length.toFloat(), { length = Math.round(it); prefs.edit().putInt("length", length).apply() }, valueRange = 0f..2f, steps = 1, enabled = !test)
                        }
                    }
                }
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
        Text(if (name.isBlank()) "Привет!" else "Привет, $name!", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text("Какое задание разберём?", color = Color.LightGray)
    }
}

@Composable
fun Snow() {
    val t by rememberInfiniteTransition(label = "snow").animateFloat(0f, 1f, infiniteRepeatable(tween(20000, easing = LinearEasing)), label = "y")
    Canvas(Modifier.fillMaxSize()) {
        repeat(40) { i ->
            val y = (i * .137f + t * (1 + i % 3)) % 1f
            val sway = kotlin.math.sin((t * 3 + i * .1f) * 6.2832f) * 20f
            drawCircle(Color.White.copy(.12f + i % 4 * .08f), 3f + i % 4, Offset((i * .618f % 1f) * size.width + sway, y * size.height))
        }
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
fun Bubble(m: Msg, accent: Color, typing: Boolean = false) {
    val clip = LocalClipboardManager.current
    var copied by remember(m.text) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth(), contentAlignment = if (m.me) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(Modifier.widthIn(max = 330.dp), contentColor = Color.White, border = EDGE,
            color = if (m.me) lerp(accent, Color.Black, .25f) else Color(0xD908060D),
            shape = RoundedCornerShape(22.dp, 22.dp, if (m.me) 6.dp else 22.dp, if (m.me) 22.dp else 6.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (m.images.isNotEmpty()) Text("Фото: ${m.images.size}", fontSize = 12.sp, color = Color.LightGray)
                val parts = m.text.split("```")
                parts.forEachIndexed { i, part ->
                    if (i % 2 == 1 && "<svg" in part) {
                        if (i == parts.lastIndex) Text("Рисую…", color = accent) else Drawing(part.substring(part.indexOf("<svg")))
                    } else if (part.isNotBlank()) SelectionContainer { Text(part.trim()) }
                }
                if (!m.me && !typing) Row(Modifier.clickable { clip.setText(AnnotatedString(m.text)); copied = true },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(painterResource(R.drawable.copy), null, Modifier.size(16.dp), Color.LightGray)
                    Text(if (copied) "Скопировано" else "Копировать", fontSize = 12.sp, color = Color.LightGray)
                }
            }
        }
    }
}

@Composable
fun Drawing(svg: String) {
    val box = Regex("viewBox=[\"']\\s*[\\d.-]+[ ,]+[\\d.-]+[ ,]+([\\d.]+)[ ,]+([\\d.]+)").find(svg)
    val ratio = box?.let { it.groupValues[1].toFloat() / it.groupValues[2].toFloat() }?.coerceIn(.4f, 3f) ?: 1f
    AndroidView({ c -> WebView(c).apply { settings.javaScriptEnabled = false; settings.blockNetworkLoads = true } },
        Modifier.fillMaxWidth().aspectRatio(ratio),
        update = { it.loadDataWithBaseURL(null, "<style>body{margin:0;background:#fff}svg{width:100%;height:100%}</style>$svg", "text/html", "utf-8", null) })
}
