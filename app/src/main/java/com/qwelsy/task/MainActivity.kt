package com.qwelsy.task

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(darkColorScheme(primary = Color(0xFF8B5CF6), onPrimary = Color.White, background = Color(0xFF0D0916), surface = Color(0xFF0D0916))) {
                Surface(Modifier.fillMaxSize()) { Box(Modifier.safeDrawingPadding()) { Chat(this@MainActivity) } }
            }
        }
    }
}

private fun load(f: File): List<Msg> = runCatching {
    val a = JSONArray(f.readText())
    List(a.length()) { i ->
        val o = a.getJSONObject(i); val p = o.getJSONArray("i")
        Msg(o.getBoolean("m"), o.getString("t"), List(p.length()) { p.getString(it) })
    }
}.getOrDefault(emptyList())

/** Все чаты лежат на телефоне: по файлу на чат, новые сверху. */
private fun chats(dir: File) = dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }

private fun save(f: File, list: List<Msg>) = f.writeText(JSONArray(list.map {
    JSONObject().put("m", it.me).put("t", it.text).put("i", JSONArray(it.images))
}).toString())

@Composable
fun Chat(act: Activity) {
    val prefs = remember { act.getSharedPreferences("q", 0) }
    val dir = remember {
        File(act.filesDir, "chats").apply {
            mkdirs()
            File(act.filesDir, "chat.json").let { if (it.exists()) it.renameTo(File(this, "1.json")) }
        }
    }
    fun newFile() = File(dir, "${System.currentTimeMillis()}.json")
    var file by remember { mutableStateOf(chats(dir).firstOrNull() ?: newFile()) }
    var showChats by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf(Crypto.decrypt(prefs.getString("key", "")!!)) }
    var model by remember { mutableStateOf(prefs.getString("model", "")!!) }
    var messages by remember { mutableStateOf(load(file)) }
    var input by remember { mutableStateOf("") }
    var photos by remember { mutableStateOf(listOf<String>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var settings by remember { mutableStateOf(model.isEmpty()) }
    var think by remember { mutableStateOf(prefs.getInt("think", 2)) }
    var length by remember { mutableStateOf(prefs.getInt("length", 1)) }
    var test by remember { mutableStateOf(prefs.getBoolean("test", false)) }
    var options by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) list.animateScrollToItem(messages.lastIndex) }

    val scan = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val pages = GmsDocumentScanningResult.fromActivityResultIntent(r.data)?.pages ?: return@rememberLauncherForActivityResult
        photos = pages.mapIndexed { n, page ->
            val out = File(act.filesDir, "p${System.currentTimeMillis()}_$n.jpg")
            val bytes = act.contentResolver.openInputStream(page.imageUri)!!.use { it.readBytes() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2200) sample *= 2
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            bitmap.recycle()
            out.path
        }
    }
    fun camera() {
        val options = GmsDocumentScannerOptions.Builder().setGalleryImportAllowed(true).setPageLimit(10)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL).build()
        GmsDocumentScanning.getClient(options).getStartScanIntent(act)
            .addOnSuccessListener { scan.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { error = "Сканер не открылся: нужны сервисы Google Play и интернет при первом запуске." }
    }
    fun request() {
        busy = true; error = ""
        scope.launch {
            try {
                val history = messages
                val answer = withContext(Dispatchers.IO) {
                    Gemini.ask(key, model, history, think, length, test) { Base64.encodeToString(File(it).readBytes(), Base64.NO_WRAP) }
                }
                messages = messages + Msg(false, answer); save(file, messages)
            } catch (e: Exception) { error = e.message ?: "Нет соединения." }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("QAI", Modifier.weight(1f), fontSize = 26.sp, color = MaterialTheme.colorScheme.primary)
            TextButton({ showChats = true }, enabled = !busy) { Text("Чаты") }
            TextButton({ file = newFile(); messages = emptyList(); photos = emptyList(); error = "" }, enabled = !busy) { Text("Новый") }
            TextButton({ settings = true }) { Text("Ключ") }
        }
        TextButton({ options = !options }) { Text((if (test) "Режим теста" else "Настройки ответа") + if (options) " ▲" else " ▼") }
        if (options) Column {
            Text("Размышление: " + listOf("минимум", "низкое", "среднее", "высокое")[think])
            Slider(think.toFloat(), { think = Math.round(it); prefs.edit().putInt("think", think).apply() }, valueRange = 0f..3f, steps = 2)
            Text("Ответ: " + listOf("кратко", "обычно", "подробно")[length])
            Slider(length.toFloat(), { length = Math.round(it); prefs.edit().putInt("length", length).apply() }, valueRange = 0f..2f, steps = 1, enabled = !test)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Режим теста: только буква", Modifier.weight(1f))
                Switch(test, { test = it; prefs.edit().putBoolean("test", it).apply() })
            }
        }
        LazyColumn(Modifier.weight(1f), list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (messages.isEmpty()) item { Text("Сфотографируйте задание или напишите вопрос.", color = Color.Gray) }
            itemsIndexed(messages) { _, m -> Bubble(m) }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(error, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
            if (messages.lastOrNull()?.me == true) TextButton({ request() }) { Text("Повторить") }
        }
        if (photos.isNotEmpty()) TextButton({ photos = emptyList() }) { Text("Фото: ${photos.size}. Убрать") }
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ camera() }) { Text("📷", fontSize = 24.sp) }
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), placeholder = { Text("Сообщение") }, maxLines = 4, shape = RoundedCornerShape(24.dp))
            Button({
                if (model.isEmpty()) settings = true else {
                    messages = messages + Msg(true, input.trim().ifEmpty { "Реши задание на фото." }, photos)
                    save(file, messages); input = ""; photos = emptyList(); request()
                }
            }, Modifier.padding(start = 6.dp), enabled = !busy && (input.isNotBlank() || photos.isNotEmpty())) { Text("➤") }
        }
    }

    if (showChats) {
        var saved by remember { mutableStateOf(chats(dir).map { it to load(it) }) }
        AlertDialog(onDismissRequest = { showChats = false },
            title = { Text("Мои чаты") },
            text = {
                LazyColumn {
                    if (saved.isEmpty()) item { Text("Пока нет сохранённых чатов.") }
                    itemsIndexed(saved) { _, (f, chat) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton({ file = f; messages = chat; photos = emptyList(); error = ""; showChats = false }, Modifier.weight(1f)) {
                                Text(chat.firstOrNull()?.text?.take(40) ?: "Чат", Modifier.fillMaxWidth())
                            }
                            TextButton({
                                chat.flatMap { it.images }.forEach { File(it).delete() }
                                f.delete(); saved = saved.filter { it.first != f }
                                if (f == file) { file = newFile(); messages = emptyList(); error = "" }
                            }) { Text("✕") }
                        }
                    }
                }
            },
            confirmButton = { TextButton({ showChats = false }) { Text("Закрыть") } })
    }

    if (settings) {
        var draft by remember { mutableStateOf("") }
        var status by remember { mutableStateOf(if (model.isEmpty()) "Ключ можно получить в Google AI Studio." else "Модель: $model") }
        AlertDialog(onDismissRequest = { settings = false },
            title = { Text("Gemini API-ключ") },
            text = { Column {
                OutlinedTextField(draft, { draft = it }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                Text(status)
            } },
            confirmButton = { TextButton({
                status = "Подбираю модель…"
                scope.launch {
                    try {
                        val k = draft.trim().ifEmpty { key }
                        val m = withContext(Dispatchers.IO) { Gemini.connect(k) }
                        key = k; model = m
                        prefs.edit().putString("key", Crypto.encrypt(k)).putString("model", m).apply()
                        settings = false
                    } catch (e: Exception) { status = e.message ?: "Нет соединения." }
                }
            }) { Text("Подключить") } })
    }
}

@Composable
fun Bubble(m: Msg) {
    Box(Modifier.fillMaxWidth(), contentAlignment = if (m.me) Alignment.CenterEnd else Alignment.CenterStart) {
        Card(shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = if (m.me) Color(0xFF503490) else Color(0xFF1D1433), contentColor = Color.White)) {
            Column(Modifier.padding(14.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (m.images.isNotEmpty()) Text("📄 Фото: ${m.images.size}")
                // нечётные куски между ``` — это рисунки
                m.text.split("```").forEachIndexed { i, part ->
                    if (i % 2 == 1 && "<svg" in part) Drawing(part.substring(part.indexOf("<svg")))
                    else if (part.isNotBlank()) SelectionContainer { Text(part.trim()) }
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
