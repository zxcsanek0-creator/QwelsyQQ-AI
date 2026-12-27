package com.qwelsy.task

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.PowerManager
import android.view.View
import android.view.WindowManager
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
import androidx.compose.animation.core.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.*
import androidx.savedstate.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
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

/** Состояние окошка: общее для системного окна помощника и экрана выбора фото. */
class PanelState(private val c: Context, private val scope: CoroutineScope) {
    private val prefs = c.getSharedPreferences("q", 0)
    private val file = File(c.filesDir, "chats").apply { mkdirs() }.resolve("${System.currentTimeMillis()}.json")
    var messages by mutableStateOf(listOf<Msg>())
    var input by mutableStateOf("")
    var live by mutableStateOf("")
    var error by mutableStateOf("")
    var current by mutableStateOf<Request?>(null)
    var test by mutableStateOf(prefs.getBoolean("test", false))

    fun toggleTest() { test = !test; prefs.edit().putBoolean("test", test).apply() }

    /** Сохраняет разговор (и недописанный ответ) перед переходом в приложение. */
    fun handOff(): String {
        if (current != null && live.isNotBlank()) save(file, messages + Msg(false, live))
        return file.name
    }

    fun stop() {
        current?.let { r -> r.stopped = true; thread { r.connection?.disconnect() } }
        current = null; live = ""
    }

    fun send(images: List<String> = emptyList()) {
        if (current != null) return
        val key = Crypto.decrypt(prefs.getString("key", "")!!)
        if (key.isBlank()) { error = "Сначала добавьте API-ключ в приложении QAI."; return }
        messages = messages + Msg(true, input.trim(), images); input = ""; save(file, messages)
        val r = Request(); current = r; live = ""; error = ""
        val history = messages
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    Gemini.stream(key, prefs.getString("model2", "gemini-3.5-flash-lite")!!, history, prefs.getInt("think", 2), prefs.getInt("length", 1), test,
                        { Base64.encodeToString(File(it).readBytes(), Base64.NO_WRAP) }, r) { if (!r.stopped) live += it }
                }
                if (!r.stopped) { messages = history + Msg(false, live); save(file, messages) }
            } catch (e: Exception) { if (!r.stopped) error = e.message ?: "Нет соединения." }
            if (!r.stopped) { live = ""; current = null }
        }
    }

    fun attach(uris: List<Uri>) {
        scope.launch {
            val paths = withContext(Dispatchers.IO) { uris.mapNotNull { uri -> (c as? android.app.Activity)?.let { import(it, uri) } } }
            if (paths.isNotEmpty()) send(paths)
        }
    }

    /** Снимок экрана, который система отдала помощнику. */
    fun screen() {
        val shot = File(c.cacheDir, "screen.jpg")
        if (!shot.exists()) { error = "Нет снимка. Разрешите помощнику снимок экрана. Некоторые приложения его запрещают."; return }
        val copy = File(c.filesDir, "p${System.nanoTime()}.jpg")
        shot.copyTo(copy); send(listOf(copy.path))
    }
}

/** Владелец жизненного цикла для Compose внутри окна помощника. */
private class Owner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this).apply { performRestore(null) }
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    override val viewModelStore = ViewModelStore()
}

/** Окошко рисуется прямо в системном окне помощника: ему не мешают запреты на запуск из фона. */
class AssistSession(context: Context) : VoiceInteractionSession(context) {
    private val owner = Owner()
    private val scope = MainScope()
    private var state by mutableStateOf<PanelState?>(null)

    override fun onCreateContentView(): View {
        owner.registry.currentState = Lifecycle.State.CREATED
        // окно не двигаем: высоту клавиатуры учитывает только сам интерфейс, иначе отступ получается двойным
        window.window?.let { w ->
            if (Build.VERSION.SDK_INT >= 30) { w.setDecorFitsSystemWindows(false); w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING) }
            else w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        val view = ComposeView(context).apply {
            setContent {
                val s = state ?: return@setContent
                val accent = THEMES[context.getSharedPreferences("q", 0).getInt("theme", 0)].second
                MaterialTheme(darkColorScheme(primary = accent, onPrimary = Color.White)) {
                    key(s) { Panel(s, accent, { hide() }, { pick(s, "gallery") }, { pick(s, "camera") }, { pick(s, "mic") }) }
                }
            }
        }
        for (v in listOfNotNull(view, window.window?.decorView)) {
            v.setViewTreeLifecycleOwner(owner); v.setViewTreeSavedStateRegistryOwner(owner); v.setViewTreeViewModelStoreOwner(owner)
        }
        return view
    }

    // выбор фото, камера и голос требуют обычного экрана
    private fun pick(s: PanelState, what: String) {
        startAssistantActivity(Intent(context, AssistActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("do", what).putExtra("text", s.input))
        hide()
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        File(context.cacheDir, "screen.jpg").delete()
        state = PanelState(context, scope)
        owner.registry.currentState = Lifecycle.State.RESUMED
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        if (screenshot != null) File(context.cacheDir, "screen.jpg").outputStream().use { screenshot.compress(Bitmap.CompressFormat.JPEG, 85, it) }
    }

    override fun onHide() {
        state?.stop(); state = null
        owner.registry.currentState = Lifecycle.State.CREATED
        super.onHide()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}

fun assistantActive(c: Context) = VoiceInteractionService.isActiveService(c, ComponentName(c, AssistService::class.java))

private class Step(val id: String, val title: String, val done: Boolean?, val intents: List<Intent>)

private fun steps(c: Context): List<Step> {
    val own = Uri.parse("package:${c.packageName}")
    val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, own)
    val list = mutableListOf(
        Step("role", "Выбрать QAI цифровым помощником", assistantActive(c), listOf(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS), Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))),
        Step("overlay", "Разрешить показ поверх других приложений", Settings.canDrawOverlays(c), listOf(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, own), details)),
        Step("battery", "Не ограничивать работу от батареи", c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName),
            listOf(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, own), details)),
        Step("shot", "Разрешить помощнику снимок экрана", null, listOf(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))))
    if (Build.MANUFACTURER.lowercase() in listOf("xiaomi", "redmi", "poco")) {
        list += Step("popup", "Xiaomi: всплывающие окна в фоне", null, listOf(Intent("miui.intent.action.APP_PERM_EDITOR")
            .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity").putExtra("extra_pkgname", c.packageName), details))
        list += Step("auto", "Xiaomi: автозапуск", null, listOf(Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"), details))
    }
    return list
}

private fun ready(c: Context) = steps(c).all { it.done ?: c.getSharedPreferences("q", 0).getBoolean("ok_${it.id}", false) }

/** Обязательные настройки помощника; состояние перепроверяется после возврата из настроек. */
@Composable
fun AssistantSetup(c: Context, close: () -> Unit) {
    val prefs = remember { c.getSharedPreferences("q", 0) }
    val focused = LocalWindowInfo.current.isWindowFocused
    var tick by remember { mutableStateOf(0) }
    val list = remember(focused, tick) { steps(c) }
    val all = remember(focused, tick) { ready(c) }
    AlertDialog(onDismissRequest = close,
        title = { Text("Настройка помощника") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                list.forEach { step ->
                    val ok = step.done ?: remember(tick) { prefs.getBoolean("ok_${step.id}", false) }
                    Column {
                        Text((if (ok) "Готово: " else "Нужно: ") + step.title, color = if (ok) Color(0xFF86EFAC) else Color.White)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton({ step.intents.firstOrNull { runCatching { c.startActivity(it) }.isSuccess } }) { Text("Открыть") }
                            if (step.done == null) {
                                Checkbox(ok, { prefs.edit().putBoolean("ok_${step.id}", it).apply(); tick++ })
                                Text("Я включил")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { Button(close, enabled = all) { Text("Готово") } },
        dismissButton = { TextButton(close) { Text("Позже") } })
}

/** При первом запуске предлагает помощника; пока настройка не закончена, напоминает о ней. */
@Composable
fun AssistantOffer(c: Context) {
    val prefs = remember { c.getSharedPreferences("q", 0) }
    var asked by remember { mutableStateOf(prefs.getBoolean("asked", false) || assistantActive(c)) }
    var setup by remember { mutableStateOf((prefs.getBoolean("want", false) || assistantActive(c)) && !ready(c)) }
    fun answer(yes: Boolean) { asked = true; setup = yes; prefs.edit().putBoolean("asked", true).putBoolean("want", yes).apply() }
    MaterialTheme(darkColorScheme(primary = Color(0xFF8B5CF6), onPrimary = Color.White)) {
        if (!asked) AlertDialog(onDismissRequest = { answer(false) },
            title = { Text("QAI как помощник") },
            text = { Text("Сделать QAI цифровым помощником? Он будет открываться поверх любых приложений.") },
            confirmButton = { TextButton({ answer(true) }) { Text("Включить") } },
            dismissButton = { TextButton({ answer(false) }) { Text("Не сейчас") } })
        else if (setup) AssistantSetup(c) { setup = false }
    }
}

class AssistActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val todo = if (savedInstanceState == null) intent.getStringExtra("do") else null
        setContent {
            val accent = THEMES[getSharedPreferences("q", 0).getInt("theme", 0)].second
            val scope = rememberCoroutineScope()
            val state = remember { PanelState(this, scope).also { it.input = intent.getStringExtra("text") ?: "" } }
            var error by remember { mutableStateOf("") }
            val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { state.attach(it) }
            val scan = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
                state.attach(GmsDocumentScanningResult.fromActivityResultIntent(result.data)?.pages?.map { it.imageUri }.orEmpty())
            }
            val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { state.input = (state.input + " " + it).trim() }
            }
            fun pickPhoto() = gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            fun camera() {
                val options = GmsDocumentScannerOptions.Builder().setGalleryImportAllowed(false).setPageLimit(10)
                    .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG).setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL).build()
                GmsDocumentScanning.getClient(options).getStartScanIntent(this)
                    .addOnSuccessListener { scan.launch(IntentSenderRequest.Builder(it).build()) }
                    .addOnFailureListener { state.error = "Сканер не открылся." }
            }
            fun listen() {
                val ask = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, VOICES[getSharedPreferences("q", 0).getInt("voice", 0)].second)
                runCatching { speech.launch(ask) }.onFailure { state.error = "Голосовой ввод недоступен." }
            }
            LaunchedEffect(Unit) { when (todo) { "gallery" -> pickPhoto(); "camera" -> camera(); "mic" -> listen() } }
            MaterialTheme(darkColorScheme(primary = accent, onPrimary = Color.White)) {
                Panel(state, accent, { finish() }, { pickPhoto() }, { camera() }, { listen() })
            }
        }
    }
}

@Composable
private fun Panel(state: PanelState, accent: Color, close: () -> Unit, gallery: () -> Unit, camera: () -> Unit, mic: () -> Unit) {
    val c = LocalContext.current
    val clip = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    val none = remember { MutableInteractionSource() }
    var menu by remember { mutableStateOf(false) }
    val effect = season(c.getSharedPreferences("q", 0).getInt("season", 0))
    val snow = rememberSnow(effect == 1)
    val flow by rememberInfiniteTransition(label = "glow").animateFloat(0f, 1200f, infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Reverse), label = "x")
    val edge = BorderStroke(2.dp, Brush.linearGradient(listOf(accent, Color(0xFF38BDF8), Color(0xFFF472B6), accent),
        androidx.compose.ui.geometry.Offset(flow, 0f), androidx.compose.ui.geometry.Offset(flow + 700f, 300f)))
    val glass = Color(0xF50C0814)
    // сначала уезжает вниз, потом закрывается
    fun expand() {
        val chat = state.handOff()
        val open = Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("chat", chat)
        runCatching { c.startActivity(open) }.onSuccess { close() }.onFailure { state.error = "Не удалось открыть приложение." }
    }
    fun dismiss() { if (shown.targetState) { shown.targetState = false; scope.launch { delay(260); close() } } }
    val rise = spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = .72f, stiffness = 320f)
    Box(Modifier.fillMaxSize().clickable(none, null) { dismiss() }) {
        AnimatedVisibility(shown, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, accent.copy(.35f))))) { Weather(effect, snow) }
        }
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(10.dp), Alignment.BottomCenter) {
            AnimatedVisibility(shown, enter = slideInVertically(rise) { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (state.messages.isNotEmpty() || state.current != null || state.error.isNotEmpty()) {
                        Surface(Modifier.weight(1f, false).fillMaxWidth().animateContentSize().clickable(none, null) {}, shape = RoundedCornerShape(30.dp), color = glass, contentColor = Color.White, border = edge) {
                            val scroll = rememberScrollState()
                            LaunchedEffect(scroll.maxValue) { scroll.animateScrollTo(scroll.maxValue) }
                            Column(Modifier.heightIn(max = 340.dp).verticalScroll(scroll).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                state.messages.forEach { Bubble(it, accent, typing = true, preview = false) }
                                if (state.current != null) { if (state.live.isEmpty()) Dots(accent) else Bubble(Msg(false, state.live), accent, typing = true) }
                                state.messages.lastOrNull { !it.me }?.let { answer -> TextButton({ clip.setText(AnnotatedString(answer.text)) }) { Text("Копировать ответ") } }
                                if (state.error.isNotEmpty()) Text(state.error, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                    Surface({ state.screen() }, shape = RoundedCornerShape(26.dp), color = glass, contentColor = Color.White, border = edge) {
                        Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(painterResource(R.drawable.share), null, Modifier.size(22.dp))
                            Text("Спросить про экран")
                        }
                    }
                    Surface(Modifier.fillMaxWidth().clickable(none, null) {}, shape = RoundedCornerShape(34.dp), color = glass, contentColor = Color.White, border = edge) {
                        var pulled by remember { mutableStateOf(0f) }
                        Column(Modifier.pointerInput(Unit) {
                            detectVerticalDragGestures(onDragStart = { pulled = 0f }, onDragEnd = { if (pulled < -60.dp.toPx()) expand() }) { change, dy -> change.consume(); pulled += dy }
                        }.padding(8.dp).animateContentSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(36.dp, 4.dp).background(Color.Gray, RoundedCornerShape(2.dp)))
                            TextField(state.input, { state.input = it }, Modifier.fillMaxWidth(), placeholder = { Text("Спросите QAI") }, maxLines = 4,
                                colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                                    focusedTextColor = Color.White, unfocusedTextColor = Color.White))
                            if (menu) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                FilledTonalButton({ menu = false; gallery() }) { Text("Фото") }
                                FilledTonalButton({ menu = false; camera() }) { Text("Камера") }
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                IconButton({ menu = !menu }) { Icon(painterResource(R.drawable.plus), "Добавить") }
                                FilterChip(state.test, { state.toggleTest() }, { Text("Тест") })
                                Spacer(Modifier.weight(1f))
                                IconButton({ mic() }) { Icon(painterResource(R.drawable.mic), "Голосовой ввод") }
                                FilledIconButton({ state.send() }, enabled = state.input.isNotBlank() && state.current == null) { Icon(painterResource(R.drawable.send), "Отправить") }
                            }
                        }
                    }
                }
            }
        }
    }
}
