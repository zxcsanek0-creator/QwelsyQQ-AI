package com.qwelsy.task

import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

val FONTS = listOf("Мелкий" to .75f, "Обычный" to .85f, "Крупный" to 1f)

val BACKGROUNDS = listOf("Градиент", "Чёрный", "Переливы", "Своё фото")
val PARTICLES = listOf("Нет", "Снег", "Звёзды", "Пузыри")

/** Настройка, которая перерисовывает экран и сразу сохраняется. */
private fun <T> pref(initial: T, save: (T) -> Unit) = object : ReadWriteProperty<Any?, T> {
    private val state = mutableStateOf(initial)
    override fun getValue(thisRef: Any?, property: KProperty<*>) = state.value
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) { state.value = value; save(value) }
}

class Settings(p: SharedPreferences) {
    val accent: Color get() = THEMES.getOrNull(theme)?.second ?: Color.hsv(hue, .65f, .95f)
    val themeName: String get() = THEMES.getOrNull(theme)?.first ?: "Свой цвет"
    var theme by pref(p.getInt("theme", 0)) { p.edit().putInt("theme", it).apply() }
    var hue by pref(p.getFloat("hue", 170f)) { p.edit().putFloat("hue", it).apply() }
    var background by pref(p.getInt("background", 0)) { p.edit().putInt("background", it).apply() }
    var wallpaper by pref(p.getString("wallpaper", "")!!) { p.edit().putString("wallpaper", it).apply() }
    var particles by pref(p.getInt("particles", if (p.getBoolean("snow", true)) 1 else 0)) { p.edit().putInt("particles", it).apply() }
    var corner by pref(p.getFloat("corner", 28f)) { p.edit().putFloat("corner", it).apply() }
    var motion by pref(p.getBoolean("motion", true)) { p.edit().putBoolean("motion", it).apply() }
    var wishes by pref(p.getString("wishes", "")!!) { p.edit().putString("wishes", it).apply() }
    var font by pref(p.getInt("font", 1)) { p.edit().putInt("font", it).apply() }
    var name by pref(p.getString("name", "")!!) { p.edit().putString("name", it).apply() }
    var model by pref(p.getString("model2", "gemini-3.5-flash-lite")!!) { p.edit().putString("model2", it).apply() }
    var think by pref(p.getInt("think", 2)) { p.edit().putInt("think", it).apply() }
    var length by pref(p.getInt("length", 1)) { p.edit().putInt("length", it).apply() }
    var test by pref(p.getBoolean("test", false)) { p.edit().putBoolean("test", it).apply() }
}

/** Масштабирует весь текст внутри. Нужно повторять внутри окон и меню: у них своя плотность. */
@Composable
fun Scaled(scale: Float, content: @Composable () -> Unit) {
    val d = LocalDensity.current
    val system = androidx.compose.ui.platform.LocalContext.current.resources.configuration.fontScale
    CompositionLocalProvider(LocalDensity provides Density(d.density, system * scale), content = content)
}
