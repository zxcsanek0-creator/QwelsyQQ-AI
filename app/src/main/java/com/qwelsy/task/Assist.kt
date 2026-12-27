package com.qwelsy.task

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.File
import kotlin.concurrent.thread
import kotlinx.coroutines.*

class AssistService : VoiceInteractionService()

class AssistSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AssistSession(this)
}

/** Система требует службу распознавания у помощника; сами мы голос не распознаём. */
class Recognizer : RecognitionService() {
    override fun onStartListening(intent: Intent?, callback: Callback?) { callback?.error(SpeechRecognizer.ERROR_CLIENT) }
    override fun onStopListening(callback: Callback?) {}
    override fun onCancel(callback: Callback?) {}
}

/** Без своего интерфейса: берёт снимок экрана и открывает окошко. */
class AssistSession(context: Context) : VoiceInteractionSession(context) {
    private val handler = Handler(Looper.getMainLooper())
    private var opened = false
    private val open = Runnable {
        if (!opened) {
            opened = true
            startAssistantActivity(Intent(context, AssistActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK))
            hide()
        }
    }

    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        super.onPrepareShow(args, showFlags)
        setUiEnabled(false)
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        opened = false
        File(context.cacheDir, "screen.jpg").delete()
        handler.postDelayed(open, if (showFlags and SHOW_WITH_SCREENSHOT != 0) 1500L else 0L)
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        if (opened) return
        if (screenshot != null) File(context.cacheDir, "screen.jpg").outputStream().use { screenshot.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        handler.removeCallbacks(open)
        open.run()
    }
}

fun assistantActive(c: Context) = VoiceInteractionService.isActiveService(c, ComponentName(c, AssistService::class.java))

/** Выбрать помощника можно только вручную в настройках телефона. */
fun assistantSettings(c: Context) {
    runCatching { c.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }
        .onFailure { runCatching { c.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) } }
}

/** Предложение при первом запуске, показывается один раз. */
@Composable
fun AssistantOffer(c: Context) {
    val prefs = remember { c.getSharedPreferences("q", 0) }
    var show by remember { mutableStateOf(!prefs.getBoolean("asked", false) && !assistantActive(c)) }
    if (!show) return
    fun done() { show = false; prefs.edit().putBoolean("asked", true).apply() }
    MaterialTheme(darkColorScheme(primary = Color(0xFF8B5CF6), onPrimary = Color.White)) {
        AlertDialog(onDismissRequest = { done() },
            title = { Text("QAI как помощник") },
            text = { Text("Сделать QAI цифровым помощником? Он будет открываться поверх любых приложений. Выберите QAI в пункте «Цифровой помощник» и разрешите использовать снимок экрана.") },
            confirmButton = { TextButton({ done(); assistantSettings(c) }) { Text("Включить") } },
            dismissButton = { TextButton({ done() }) { Text("Не сейчас") } })
    }
}

class AssistActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val accent = THEMES[getSharedPreferences("q", 0).getInt("theme", 0)].second
            MaterialTheme(darkColorScheme(primary = accent, onPrimary = Color.White)) { Panel(this, accent) }
        }
    }
}

@Composable
private fun Panel(act: ComponentActivity, accent: Color) {
    val prefs = remember { act.getSharedPreferences("q", 0) }
    val file = remember { File(act.filesDir, "chats").apply { mkdirs() }.resolve("${System.currentTimeMillis()}.json") }
    var messages by remember { mutableStateOf(listOf<Msg>()) }
    var input by remember { mutableStateOf("") }
    var test by remember { mutableStateOf(prefs.getBoolean("test", false)) }
    var live by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var current by remember { mutableStateOf<Request?>(null) }
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current
    DisposableEffect(Unit) { onDispose { current?.let { r -> r.stopped = true; thread { r.connection?.disconnect() } } } }

    fun send(images: List<String>) {
        if (current != null) return
        val key = Crypto.decrypt(prefs.getString("key", "")!!)
        if (key.isBlank()) { error = "Сначала добавьте API-ключ в приложении QAI."; return }
        messages = messages + Msg(true, input.trim(), images); input = ""; save(file, messages)
        val r = Request(); current = r; live = ""; error = ""
        val history = messages
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    Gemini.stream(key, prefs.getString("model2", "gemini-3.5-flash-lite")!!, history, prefs.getInt("think", 2), prefs.getInt("length", 1),
                        prefs.getBoolean("test", false), { Base64.encodeToString(File(it).readBytes(), Base64.NO_WRAP) }, r) { live += it }
                }
                messages = history + Msg(false, live); save(file, messages)
            } catch (e: Exception) { error = e.message ?: "Нет соединения." }
            live = ""; current = null
        }
    }
    fun attach(uris: List<Uri>) {
        scope.launch {
            val paths = withContext(Dispatchers.IO) { uris.mapNotNull { import(act, it) } }
            if (paths.isNotEmpty()) send(paths)
        }
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { attach(it) }
    val scan = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        attach(GmsDocumentScanningResult.fromActivityResultIntent(result.data)?.pages?.map { it.imageUri }.orEmpty())
    }
    fun camera() {
        val options = GmsDocumentScannerOptions.Builder().setGalleryImportAllowed(false).setPageLimit(10)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG).setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL).build()
        GmsDocumentScanning.getClient(options).getStartScanIntent(act)
            .addOnSuccessListener { scan.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { error = "Сканер не открылся." }
    }
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { input = (input + " " + it).trim() }
    }
    fun listen() {
        val intent = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, VOICES[prefs.getInt("voice", 0)].second)
        runCatching { speech.launch(intent) }.onFailure { error = "Голосовой ввод недоступен." }
    }
    fun screen() {
        val shot = File(act.cacheDir, "screen.jpg")
        if (shot.exists()) attach(listOf(Uri.fromFile(shot)))
        else error = "Нет снимка. Разрешите помощнику использовать снимок экрана. Некоторые приложения запрещают снимки."
    }

    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    val none = remember { MutableInteractionSource() }
    // нажатие мимо окошка закрывает его
    Box(Modifier.fillMaxSize().clickable(none, null) { act.finish() }.safeDrawingPadding().padding(10.dp), Alignment.BottomCenter) {
        AnimatedVisibility(shown, enter = slideInVertically { it } + fadeIn()) {
            // как в Gemini: ответ, отдельная кнопка экрана и карточка ввода
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val glass = Color(0xF50C0814)
                val edge = BorderStroke(1.dp, accent.copy(.45f))
                if (messages.isNotEmpty() || current != null || error.isNotEmpty()) {
                    Surface(Modifier.fillMaxWidth().clickable(none, null) {}, shape = RoundedCornerShape(30.dp), color = glass, contentColor = Color.White, border = edge) {
                        val scroll = rememberScrollState()
                        LaunchedEffect(scroll.maxValue) { scroll.animateScrollTo(scroll.maxValue) }
                        Column(Modifier.heightIn(max = 340.dp).verticalScroll(scroll).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            messages.forEach { Bubble(it, accent, typing = true) }
                            if (current != null) { if (live.isEmpty()) Dots(accent) else Bubble(Msg(false, live), accent, typing = true) }
                            messages.lastOrNull { !it.me }?.let { answer -> TextButton({ clip.setText(AnnotatedString(answer.text)) }) { Text("Копировать ответ") } }
                            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                Surface({ screen() }, shape = RoundedCornerShape(26.dp), color = glass, contentColor = Color.White, border = edge) {
                    Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(painterResource(R.drawable.share), null, Modifier.size(22.dp))
                        Text("Спросить про экран")
                    }
                }
                Surface(Modifier.fillMaxWidth().clickable(none, null) {}, shape = RoundedCornerShape(34.dp), color = glass, contentColor = Color.White, border = edge) {
                    Column(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(36.dp, 4.dp).background(Color.Gray, RoundedCornerShape(2.dp)))
                        TextField(input, { input = it }, Modifier.fillMaxWidth(), placeholder = { Text("Спросите QAI") }, maxLines = 4,
                            colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                                focusedTextColor = Color.White, unfocusedTextColor = Color.White))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box {
                                var menu by remember { mutableStateOf(false) }
                                IconButton({ menu = true }) { Icon(painterResource(R.drawable.plus), "Добавить") }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem({ Text("Фото") }, { menu = false; gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                        leadingIcon = { Icon(painterResource(R.drawable.gallery), null) })
                                    DropdownMenuItem({ Text("Камера") }, { menu = false; camera() }, leadingIcon = { Icon(painterResource(R.drawable.camera), null) })
                                }
                            }
                            FilterChip(test, { test = !test; prefs.edit().putBoolean("test", test).apply() }, { Text("Тест") })
                            Spacer(Modifier.weight(1f))
                            IconButton({ listen() }) { Icon(painterResource(R.drawable.mic), "Голосовой ввод") }
                            FilledIconButton({ send(emptyList()) }, enabled = input.isNotBlank() && current == null) { Icon(painterResource(R.drawable.send), "Отправить") }
                        }
                    }
                }
            }
        }
    }
}
