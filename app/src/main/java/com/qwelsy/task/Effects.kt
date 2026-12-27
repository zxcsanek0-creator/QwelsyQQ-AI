package com.qwelsy.task

import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.delay

val SEASONS = listOf("по времени года", "зима", "весна", "лето", "осень", "выключены")

/** 1 зима, 2 весна, 3 лето, 4 осень, 5 без эффектов. */
fun season(choice: Int) = if (choice != 0) choice else when (java.time.LocalDate.now().monthValue) { 12, 1, 2 -> 1; in 3..5 -> 2; in 6..8 -> 3; else -> 4 }

@Composable
fun Weather(season: Int) {
    if (season == 5) return
    val t by rememberInfiniteTransition(label = "w").animateFloat(0f, 1f, infiniteRepeatable(tween(24000, easing = LinearEasing)), label = "t")
    Canvas(Modifier.fillMaxSize()) {
        val turn = t * 6.2832f
        if (season == 3) { // солнце с лучами
            val sun = Offset(size.width * .86f, size.height * .1f)
            drawCircle(Brush.radialGradient(listOf(Color(0x66FFD166), Color.Transparent), sun, size.width * .7f), size.width * .7f, sun)
            rotate(t * 360f, sun) { repeat(12) { i -> rotate(i * 30f, sun) {
                drawLine(Color(0x55FFE29A), sun + Offset(0f, 70f), sun + Offset(0f, 110f + 25f * sin(turn * 8 + i)), 8f, StrokeCap.Round)
            } } }
            drawCircle(Color(0xCCFFD166), 48f, sun)
        }
        repeat(32) { i ->
            val speed = 1 + i % 3
            var y = (i * .137f + t * speed) % 1f
            if (season == 3) y = 1f - y // летом вверх летят светлячки
            val p = Offset((i * .618f % 1f) * size.width + sin(turn * 3 + i) * 30f, y * size.height)
            val r = 6f + i % 4 * 2
            when (season) {
                1 -> drawCircle(Color.White.copy(.2f + i % 4 * .12f), r * .6f, p)
                2 -> rotate(t * 360f * speed, p) {
                    repeat(5) { k -> rotate(k * 72f, p) { drawCircle(Color(if (i % 2 == 0) 0x99F9A8D4 else 0x99FFFFFF), r * .75f, p + Offset(0f, -r)) } }
                    drawCircle(Color(0xCCFDE68A), r * .6f, p)
                }
                3 -> drawCircle(Color(0xFFFFE29A).copy(.15f + .35f * abs(sin(turn * 5 + i))), r * .5f, p)
                else -> rotate(sin(turn * 4 + i) * 70f + i * 40f, p) {
                    val leaf = Path().apply {
                        moveTo(p.x, p.y - r * 2); quadraticBezierTo(p.x + r * 1.7f, p.y, p.x, p.y + r * 2); quadraticBezierTo(p.x - r * 1.7f, p.y, p.x, p.y - r * 2)
                    }
                    drawPath(leaf, listOf(Color(0xBBF97316), Color(0xBBEAB308), Color(0xBBDC2626))[i % 3])
                    drawLine(Color(0x66431407), p + Offset(0f, -r * 1.6f), p + Offset(0f, r * 2.6f), 2f)
                }
            }
        }
    }
}

/** Сугроб на поле ввода: растёт со временем, смахивается пальцем или встряхиванием. */
@Composable
fun SnowPile() {
    val heights = remember { mutableStateListOf<Float>().apply { repeat(36) { add(0f) } } }
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        while (true) {
            delay(120)
            val i = Random.nextInt(heights.size)
            heights[i] = minOf(1f, heights[i] + .14f)
            if (i > 0) heights[i - 1] = minOf(1f, heights[i - 1] + .05f)
        }
    }
    DisposableEffect(Unit) {
        val sensors = context.getSystemService(SensorManager::class.java)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val (x, y, z) = e.values
                if (x * x + y * y + z * z > 500f) for (i in heights.indices) heights[i] = 0f
            }
            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
        }
        sensors.registerListener(listener, sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER), SensorManager.SENSOR_DELAY_UI)
        onDispose { sensors.unregisterListener(listener) }
    }
    Canvas(Modifier.fillMaxWidth().height(22.dp).pointerInput(Unit) {
        detectDragGestures { change, _ ->
            change.consume()
            val at = (change.position.x / size.width * heights.size).toInt()
            for (i in at - 2..at + 2) if (i in heights.indices) heights[i] = 0f
        }
    }) {
        val step = size.width / heights.size
        for (i in heights.indices) {
            val h = heights[i] * size.height * .8f
            if (h > 1f) {
                drawRect(Color(0xEEF5F3FF), Offset(i * step, size.height - h * .6f), Size(step + 1f, h * .6f))
                drawCircle(Color(0xEEF5F3FF), minOf(step * .8f, h * .5f), Offset(i * step + step / 2, size.height - h * .6f))
            }
        }
    }
}

private fun picture(path: String, side: Int) = runCatching {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, o)
    var sample = 1
    while (maxOf(o.outWidth, o.outHeight) / sample > side) sample *= 2
    BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}.getOrNull()

/** Миниатюры; нажатие открывает фото на весь экран с увеличением. */
@Composable
fun Photos(paths: List<String>, remove: ((String) -> Unit)? = null) {
    var full by remember { mutableStateOf<String?>(null) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        paths.forEach { path ->
            val small = remember(path) { picture(path, 400) }
            Box {
                if (small != null) Image(small, "Фото", Modifier.size(if (remove == null) 110.dp else 64.dp).clip(RoundedCornerShape(14.dp)).clickable { full = path }, contentScale = ContentScale.Crop)
                if (remove != null) Text("✕", Modifier.align(Alignment.TopEnd).background(Color(0xCC000000), RoundedCornerShape(10.dp)).clickable { remove(path) }.padding(horizontal = 7.dp), color = Color.White)
            }
        }
    }
    full?.let { path ->
        val big = remember(path) { picture(path, 2400) }
        var zoom by remember { mutableStateOf(1f) }
        var move by remember { mutableStateOf(Offset.Zero) }
        Dialog({ full = null }, DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
                detectTransformGestures { _, pan, z, _ -> zoom = (zoom * z).coerceIn(1f, 5f); move = if (zoom == 1f) Offset.Zero else move + pan }
            }) {
                if (big != null) Image(big, "Фото", Modifier.fillMaxSize().graphicsLayer(scaleX = zoom, scaleY = zoom, translationX = move.x, translationY = move.y))
                Text("✕", Modifier.align(Alignment.TopEnd).clickable { full = null }.padding(32.dp), color = Color.White)
            }
        }
    }
}
