package com.qwelsy.task

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.ViewGroup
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import kotlin.concurrent.thread
import kotlinx.coroutines.*
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

val THEMES = listOf("Фиолетовая" to Color(0xFF8B5CF6), "Синяя" to Color(0xFF3B82F6), "Розовая" to Color(0xFFDB2777),
    "Красная" to Color(0xFFE5484D), "Оранжевая" to Color(0xFFE8751A), "Зелёная" to Color(0xFF1FA463), "Бирюзовая" to Color(0xFF0E9AA7))
val GLASS = Color(0x1AFFFFFF)
val EDGE = BorderStroke(1.dp, Brush.linearGradient(listOf(Color(0x66FFFFFF), Color(0x14FFFFFF))))
val THINK = listOf("минимум", "низкое", "среднее", "высокое")
val LENGTH = listOf("кратко", "обычно", "подробно")

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { App(this) }
    }
}

fun load(f: File): List<Msg> = runCatching {
    val a = JSONArray(f.readText())
    List(a.length()) { i ->
        val o = a.getJSONObject(i); val p = o.getJSONArray("i")
        Msg(o.getBoolean("m"), o.getString("t"), List(p.length()) { p.getString(it) })
    }
}.getOrDefault(emptyList())

fun chats(dir: File) = dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }

private fun save(f: File, list: List<Msg>) = f.writeText(JSONArray(list.map {
    JSONObject().put("m", it.me).put("t", it.text).put("i", JSONArray(it.images))
}).toString())

/** Копирует фото в память приложения, уменьшая большие. */
fun importPhoto(act: Activity, uri: Uri): String? = runCatching {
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
    val settings = remember { Settings(prefs) }
    val accent = settings.accent
    MaterialTheme(darkColorScheme(primary = accent, onPrimary = Color.White, secondaryContainer = accent.copy(.45f), surface = Color(0xFF120B22), onSurface = Color(0xFFF8F5FF))) {
        val dir = remember { File(act.filesDir, "chats").apply { mkdirs() } }
        fun newFile() = File(dir, "${System.currentTimeMillis()}.json")
        var file by remember { mutableStateOf(chats(dir).firstOrNull() ?: newFile()) }
        var messages by remember { mutableStateOf(load(file)) }
        var key by remember { mutableStateOf(Crypto.decrypt(prefs.getString("key", "")!!)) }
        var models by remember { mutableStateOf(listOf("gemini-3.5-flash-lite", "gemini-3.5-flash", "gemini-flash-latest")) }
        var settingsOpen by remember { mutableStateOf(false) }
        var sheet by remember { mutableStateOf(false) }
        var attach by remember { mutableStateOf(false) }
        var changes by remember { mutableStateOf(0) }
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
                        Gemini.stream(key, settings.model, history, settings.think, settings.length, settings.test, settings.wishes, { Base64.encodeToString(File(it).readBytes(), Base64.NO_WRAP) }, r) {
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
            if (key.isBlank()) { error = "Добавьте API-ключ в настройках."; settingsOpen = true; return }
            stop()
            messages = messages + Msg(true, input.trim().ifEmpty { "Реши задание на фото." }, photos)
            save(file, messages); input = ""; photos = emptyList(); request()
        }
        fun openChat(f: File) {
            stop(); file = f; messages = load(f); photos = emptyList(); error = ""
            scope.launch { drawer.close() }
        }
        fun add(uris: List<Uri>) {
            scope.launch { photos = (photos + withContext(Dispatchers.IO) { uris.mapNotNull { importPhoto(act, it) } }).take(10) }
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

        fun delete(files: List<File>) {
            if (file in files) stop()
            files.forEach { f -> load(f).flatMap { it.images }.forEach { File(it).delete() }; f.delete() }
            if (file in files) { file = newFile(); messages = emptyList(); photos = emptyList(); error = "" }
            changes++
        }
        suspend fun saveKey(draft: String): String = try {
            val k = draft.trim().ifEmpty { key }
            models = withContext(Dispatchers.IO) { Gemini.models(k) }
            key = k; prefs.edit().putString("key", Crypto.encrypt(k)).apply()
            error = ""
            "Ключ сохранён. Модель выбирается в поле ввода."
        } catch (e: Exception) { e.message ?: "Нет соединения." }

        val wallpaper = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) scope.launch {
                val path = withContext(Dispatchers.IO) { importPhoto(act, uri) } ?: return@launch
                if (settings.wallpaper.isNotEmpty()) File(settings.wallpaper).delete()
                settings.wallpaper = path; settings.background = 3
            }
        }
        val seen = remember(file) { intArrayOf(messages.size) } // анимируем только новые сообщения

        // без этого текст вне карточек рисуется чёрным
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        Scaled(FONTS[settings.font].second) {
        ModalNavigationDrawer(gesturesEnabled = !settingsOpen, drawerState = drawer, drawerContent = {
            ModalDrawerSheet(Modifier.width(310.dp), drawerContainerColor = Color(0xFF120B22), drawerContentColor = Color.White) {
                ChatsPanel(dir, file, messages.size + changes * 100_000, !drawer.isClosed, settings.name, accent,
                    onNew = { openChat(newFile()) }, onOpen = { openChat(it) }, onDelete = { delete(it) },
                    onSettings = { settingsOpen = true; scope.launch { drawer.close() } })
            }
        }) {
            Box(Modifier.fillMaxSize()) {
                Backdrop(settings)
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ scope.launch { drawer.open() } }) { Icon(painterResource(R.drawable.menu), "Меню") }
                        Text("QAI", Modifier.weight(1f).padding(start = 8.dp), fontSize = 24.sp, fontWeight = FontWeight.Black)
                        IconButton({ openChat(newFile()) }) { Icon(painterResource(R.drawable.plus), "Новый чат") }
                    }
                    AnimatedContent(file, Modifier.weight(1f).fillMaxWidth(), transitionSpec = {
                        if (settings.motion) (fadeIn(tween(300)) + slideInVertically(spring(dampingRatio = .7f, stiffness = 300f)) { it / 6 } +
                            scaleIn(initialScale = .94f)) togetherWith (fadeOut(tween(150)) + scaleOut(targetScale = .96f))
                        else EnterTransition.None togetherWith ExitTransition.None
                    }, label = "chat") { shown ->
                        if (shown != file) return@AnimatedContent
                        if (messages.isEmpty() && current == null) Greeting(settings.name, accent)
                        else LazyColumn(Modifier.fillMaxSize(), list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            itemsIndexed(messages) { i, m ->
                                val fresh = remember { settings.motion && m.me && i >= seen[0] }
                                LaunchedEffect(Unit) { if (i >= seen[0]) seen[0] = i + 1 }
                                Appear(fresh, m.me) { Bubble(m, accent, settings.corner) }
                            }
                            if (current != null) item {
                                Appear(settings.motion, false) { if (live.isEmpty()) Dots(accent) else Typing(live, accent, settings.corner) }
                            }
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
                                Box {
                                    IconButton({ attach = true }) { Icon(painterResource(R.drawable.plus), "Добавить фото") }
                                    DropdownMenu(attach, { attach = false }) {
                                        DropdownMenuItem({ Text("Камера") }, { attach = false; camera() },
                                            leadingIcon = { Icon(painterResource(R.drawable.camera), null) })
                                        DropdownMenuItem({ Text("Галерея") }, { attach = false; gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                            leadingIcon = { Icon(painterResource(R.drawable.gallery), null) })
                                    }
                                }
                                Row(Modifier.weight(1f)) {
                                    val press = remember { MutableInteractionSource() }
                                    Row(Modifier.weight(1f, fill = false).bouncy(press).clip(CircleShape).background(GLASS).clickable(press, LocalIndication.current) { sheet = true }.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text(settings.model.removePrefix("gemini-"), Modifier.weight(1f, fill = false), fontSize = 14.sp, maxLines = 1,
                                            overflow = TextOverflow.Ellipsis)
                                        Text(" " + THINK[settings.think], fontSize = 14.sp, color = Color.LightGray, maxLines = 1)
                                    }
                                }
                                FilterChip(settings.test, { settings.test = !settings.test }, { Text("Тест") }, Modifier.padding(horizontal = 6.dp))
                                val stopping = current != null && input.isBlank() && photos.isEmpty()
                                val ready = stopping || input.isNotBlank() || photos.isNotEmpty()
                                val sendPress = remember { MutableInteractionSource() }
                                val grow by animateFloatAsState(if (ready) 1f else .85f, spring(dampingRatio = .4f), label = "send")
                                FilledIconButton({ if (stopping) stop() else send() }, Modifier.scale(grow).bouncy(sendPress),
                                    enabled = ready, interactionSource = sendPress) {
                                    AnimatedContent(stopping, transitionSpec = {
                                        (scaleIn(spring(dampingRatio = .5f)) + fadeIn()) togetherWith (scaleOut() + fadeOut())
                                    }, label = "icon") { stop ->
                                        Icon(painterResource(if (stop) R.drawable.stop else R.drawable.send), if (stop) "Стоп" else "Отправить")
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
        AnimatedVisibility(settingsOpen,
            enter = slideInHorizontally(spring(dampingRatio = .85f, stiffness = 400f)) { it } + fadeIn(),
            exit = slideOutHorizontally(tween(220)) { it } + fadeOut()) {
            SettingsScreen(settings, accent, key.isNotEmpty(), ::saveKey, { delete(chats(dir).toList()) },
                { wallpaper.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { settingsOpen = false }
        }
        if (sheet) ModelSheet(settings, models) { sheet = false }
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

/** Фон чата и летающие частицы. */
@Composable
fun Backdrop(s: Settings) {
    val accent = s.accent
    val t by rememberInfiniteTransition(label = "bg").animateFloat(0f, 1f, infiniteRepeatable(tween(20000, easing = LinearEasing)), label = "t")
    val photo = remember(s.wallpaper) { if (s.wallpaper.isEmpty()) null else BitmapFactory.decodeFile(s.wallpaper)?.asImageBitmap() }
    Box(Modifier.fillMaxSize().background(if (s.background == 1) Color.Black else Color(0xFF07040E))) {
        if (s.background == 3 && photo != null) {
            Image(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(.55f))) // чтобы текст читался
        }
        Canvas(Modifier.fillMaxSize()) {
            val turn = t * 6.2832f
            if (s.background == 0 || (s.background == 3 && photo == null))
                drawRect(Brush.linearGradient(listOf(Color(0xFF05030A), lerp(accent, Color.Black, .68f), Color(0xFF07040E))))
            if (s.background == 2) repeat(3) { i ->
                val c = Offset(size.width * (.5f + .45f * cos(turn + i * 2.1f)), size.height * (.2f + i * .3f + .12f * sin(turn * 2 + i)))
                drawCircle(Brush.radialGradient(listOf(accent.copy(.42f - i * .08f), Color.Transparent), c, size.width), size.width, c)
            }
            if (s.particles > 0) repeat(40) { i ->
                val speed = 1 + i % 3
                val move = (i * .137f + t * speed) % 1f
                val x = (i * .618f % 1f) * size.width + sin(turn * 3 + i * .63f) * 20f
                val radius = 3f + i % 4
                when (s.particles) {
                    1 -> drawCircle(Color.White.copy(.12f + i % 4 * .08f), radius, Offset(x, move * size.height))
                    2 -> drawCircle(Color.White.copy(.1f + .5f * (.5f + .5f * sin(turn * (4 + i % 5) + i))), radius * .7f,
                        Offset((i * .618f % 1f) * size.width, (i * .377f % 1f) * size.height))
                    else -> drawCircle(accent.copy(.45f), radius * 3, Offset(x, (1 - move) * size.height), style = Stroke(3f))
                }
            }
        }
    }
}

/** Пружинное появление: снизу и со стороны автора. */
@Composable
fun Appear(animate: Boolean, me: Boolean, content: @Composable () -> Unit) {
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, spring(dampingRatio = .6f, stiffness = 260f)) }
    Box(Modifier.graphicsLayer {
        val p = progress.value
        alpha = p.coerceIn(0f, 1f)
        translationY = (1 - p) * 60.dp.toPx()
        scaleX = .7f + .3f * p; scaleY = scaleX
        transformOrigin = TransformOrigin(if (me) 1f else 0f, 1f)
    }) { content() }
}

/** Кнопка слегка сжимается под пальцем и пружинит обратно. */
@Composable
fun Modifier.bouncy(source: MutableInteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val size by animateFloatAsState(if (pressed) .86f else 1f, spring(dampingRatio = .35f, stiffness = 500f), label = "press")
    return scale(size)
}

@Composable
fun Dots(accent: Color) {
    val t by rememberInfiniteTransition(label = "d").animateFloat(0f, 6.2832f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "i")
    Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(3) { i -> Box(Modifier.graphicsLayer {
            val wave = maxOf(0f, sin(t - i * .9f))
            translationY = -wave * 8.dp.toPx(); scaleX = 1f + wave * .3f; scaleY = scaleX
        }.size(9.dp).clip(CircleShape).background(accent)) }
    }
}

/** Плавно «допечатывает» пришедший текст. */
@Composable
fun Typing(text: String, accent: Color, corner: Float) {
    val latest by rememberUpdatedState(text)
    var shown by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            if (shown < latest.length) shown += maxOf(1, (latest.length - shown) / 12)
            delay(16)
        }
    }
    Bubble(Msg(false, text.take(shown)), accent, corner, typing = true)
}

/** Ответы того же цвета, что и ваши сообщения, но приглушённее. */
fun bubbleColor(accent: Color, me: Boolean) =
    if (me) lerp(accent, Color.Black, .25f) else lerp(accent, Color(0xFF1C1630), .68f)

fun bubbleShape(corner: Float, me: Boolean): RoundedCornerShape {
    val tail = (corner / 3).dp
    return RoundedCornerShape(corner.dp, corner.dp, if (me) tail else corner.dp, if (me) corner.dp else tail)
}

@Composable
fun Bubble(m: Msg, accent: Color, corner: Float, typing: Boolean = false) {
    val clip = LocalClipboardManager.current
    var copied by remember(m.text) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth(), contentAlignment = if (m.me) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(Modifier.widthIn(max = 330.dp), contentColor = Color.White, border = EDGE,
            color = bubbleColor(accent, m.me),
            shape = bubbleShape(corner, m.me)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (m.images.isNotEmpty()) Text("Фото: ${m.images.size}", fontSize = 12.sp, color = Color.LightGray)
                parts(m.text, typing).forEach { part ->
                    when (part) {
                        is Part.Words -> SelectionContainer { Text(part.text) }
                        is Part.Picture -> Drawing(part.svg)
                        Part.Pending -> Text("Рисую…", color = accent)
                    }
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
    val (code, ratio) = remember(svg) { prepare(svg) }
    AndroidView({ c -> WebView(c).apply {
        // без явного размера WebView внутри списка может остаться пустым
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.javaScriptEnabled = false; settings.blockNetworkLoads = true
    } }, Modifier.fillMaxWidth().aspectRatio(ratio), update = {
        if (it.tag != code) {
            it.tag = code
            it.loadDataWithBaseURL(null, "<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width\">" +
                "<style>html,body{margin:0;height:100%;background:#fff}svg{display:block;width:100%!important;height:100%!important}</style>$code",
                "text/html", "utf-8", null)
        }
    })
}
