package com.qwelsy.task

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.*
import kotlin.random.Random

private class Flake(var x: Float, var y: Float, var vx: Float, var vy: Float, val r: Float, val phase: Float)

class Ball(val id: Int, val fromLeft: Boolean) {
    var state = 1 // 1 катится, 2 лежит, 3 в руке, 4 летит
    var x = 0f; var y = 0f; var r = 0f; var vx = 0f; var vy = 0f
    var spin = 0f; var mass = 0f; var complete = false; var onBar = true
}

/** Физика снега: падающие хлопья, сугроб и осыпающиеся куски. Всё в пикселях экрана. */
class SnowEngine {
    var frame by mutableStateOf(0)
    var width = 0f; var height = 0f; var dp = 3f
    var left = 0f; var top = 0f; var span = 0f // где лежит сугроб
    var gx = 0f; var gy = 1f // направление «вниз» по датчику
    private var time = 0f
    private val flakes = mutableListOf<Flake>()
    private val chunks = mutableListOf<Flake>()
    private val target = FloatArray(48)
    val shown = FloatArray(48)
    val balls = mutableListOf<Ball>()
    private var rolling: Ball? = null
    private var nextId = 0

    private fun drop(column: Int, amount: Float, vx: Float, vy: Float) {
        if (target[column] <= .03f) return
        val taken = minOf(amount, target[column]); target[column] -= taken
        val x = left + (column + .5f) * span / target.size
        repeat(1 + (taken * 3).toInt()) {
            if (chunks.size < 260) chunks += Flake(x + (Random.nextFloat() - .5f) * 8 * dp, top - shown[column] * 16 * dp * Random.nextFloat(),
                vx + (Random.nextFloat() - .5f) * 90 * dp, vy + (Random.nextFloat() - .5f) * 60 * dp, (1.5f + Random.nextFloat() * 2.5f) * dp, 0f)
        }
    }

    fun shake(strength: Float) {
        for (i in target.indices) drop(i, 1f, (Random.nextFloat() - .5f) * strength * 14 * dp, -(120 + Random.nextFloat() * 220) * dp)
    }

    fun wipe(x: Float, vx: Float) {
        val at = ((x - left) / span * target.size).toInt()
        for (i in at - 3..at + 3) if (i in target.indices) drop(i, 1f - abs(i - at) * .2f, vx, -90 * dp)
    }

    /** Начали вести с самого края сугроба: снег скатывается в новый ком. */
    fun startRoll(x: Float) {
        val part = (x - left) / span
        if (rolling != null || balls.size >= 12 || (part > .18f && part < .82f)) return
        rolling = Ball(nextId++, part < .5f).also { it.x = x; it.r = 6 * dp; it.y = top - it.r; balls += it }
    }

    fun swipe(x: Float, dx: Float) {
        val b = rolling ?: return wipe(x, dx * 25)
        val at = ((x - left) / span * target.size).toInt()
        val from = if (b.fromLeft) 0 else (at - 2).coerceAtLeast(0)
        val to = if (b.fromLeft) (at + 2).coerceAtMost(target.lastIndex) else target.lastIndex
        for (i in from..to) { b.mass += target[i]; target[i] = 0f }
        b.spin += (x - b.x) / b.r
        b.x = x.coerceIn(left, left + span)
        grow(b); b.y = top - b.r
        val part = (x - left) / span
        if (if (b.fromLeft) part > .85f else part < .15f) b.complete = true
    }

    fun endRoll() {
        val b = rolling ?: return
        rolling = null
        if (b.complete && b.mass >= 2f) { b.state = 4; b.vx = 0f; b.vy = 0f } else burst(b)
    }

    private fun grow(b: Ball) { b.r = ((7 + sqrt(b.mass) * 4.5f) * dp).coerceAtMost(width * .48f) }

    private fun absorb(b: Ball, share: Float) {
        for (i in target.indices) {
            val x = left + (i + .5f) * span / target.size
            if (abs(x - b.x) < b.r * .8f) { val t = target[i] * share; target[i] -= t; b.mass += t }
        }
        grow(b)
    }

    fun grab(b: Ball) { if (b.state == 2 || b.state == 4) b.state = 3 }

    fun move(b: Ball, dx: Float, dy: Float) {
        if (b.state != 3) return
        b.x = (b.x + dx).coerceIn(b.r, width - b.r); b.y = (b.y + dy).coerceIn(b.r, height - b.r); b.spin += dx / b.r
        if (abs(b.y + b.r - top) < 36 * dp) absorb(b, 1f)
    }

    fun release(b: Ball, vx: Float, vy: Float) { if (b.state == 3) { b.state = 4; b.vx = vx; b.vy = vy } }

    private fun burst(b: Ball) {
        repeat((50 + b.r / dp * 2).toInt().coerceAtMost(180)) {
            val angle = Random.nextFloat() * 6.2832f
            val speed = (60 + Random.nextFloat() * 420) * dp
            if (chunks.size < 600) chunks += Flake(b.x + cos(angle) * b.r * .5f, b.y + sin(angle) * b.r * .5f, cos(angle) * speed, sin(angle) * speed, (1.5f + Random.nextFloat() * 3.5f) * dp, 0f)
        }
        balls.remove(b)
    }

    private fun fly(b: Ball, dt: Float) {
        b.vx += gx * 900 * dp * dt; b.vy += gy * 900 * dp * dt
        val bottom = b.y + b.r
        b.x += b.vx * dt; b.y += b.vy * dt; b.spin += b.vx * dt / b.r
        val hard = 800 * dp
        if (b.x < b.r || b.x > width - b.r) {
            b.x = b.x.coerceIn(b.r, width - b.r)
            if (abs(b.vx) > hard) return burst(b)
            b.vx *= -.4f
        }
        if (b.y < b.r) { b.y = b.r; if (abs(b.vy) > hard) return burst(b); b.vy *= -.4f }
        val bar = b.vy > 0 && bottom <= top + 2 * dp && b.y + b.r >= top && b.x > left && b.x < left + span
        if (bar || b.y > height - b.r) {
            b.y = (if (bar) top else height) - b.r
            if (b.vy > (if (bar) 1300 * dp else hard)) return burst(b)
            if (abs(b.vy) > 120 * dp) { b.vy *= -.3f; b.vx *= .7f }
            else {
                b.vy = 0f; b.vx *= 1f - dt * 4
                if (abs(b.vx) < 20 * dp) { b.state = 2; b.onBar = bar; b.vx = 0f }
            }
        }
    }

    fun step(dt: Float) {
        if (width == 0f) return
        time += dt
        if (flakes.isEmpty()) repeat(90) {
            flakes += Flake(Random.nextFloat() * width, Random.nextFloat() * height, 0f, 0f, (1f + Random.nextFloat() * 2.2f) * dp, Random.nextFloat() * 6.28f)
        }
        // сугроб растёт сам, пока телефон не перевёрнут и не лежит набок (на столе и под углом тоже)
        val upright = gy > .2f && abs(gx) < .5f
        if (upright && span > 0 && Random.nextFloat() < dt * 14) {
            val i = Random.nextInt(target.size)
            for (k in i - 2..i + 2) if (k in target.indices) target[k] = minOf(1f, target[k] + .14f / (1 + abs(k - i)))
        }
        val ease = 1f - exp(-dt * 2.5f)
        for (f in flakes) {
            val speed = f.r * 22 // крупные ближе и падают быстрее
            val sway = sin(time * 1.3f + f.phase) * 14 * dp
            f.vx += (gx * speed + sway * abs(gy) - f.vx) * ease
            f.vy += (gy * speed + sway * abs(gx) - f.vy) * ease
            val before = f.y
            f.x = (f.x + f.vx * dt + width) % width
            f.y += f.vy * dt
            // хлопья ложатся на поле ввода, только когда телефон стоит ровно
            if (upright && span > 0 && before < top && f.y >= top && f.x > left && f.x < left + span && Random.nextFloat() < .35f) {
                val i = ((f.x - left) / span * target.size).toInt().coerceIn(0, target.lastIndex)
                for (k in i - 2..i + 2) if (k in target.indices) target[k] = minOf(1f, target[k] + .09f / (1 + abs(k - i)))
                f.y = -f.r
            }
            f.y = (f.y + height) % height
        }
        for (c in chunks) {
            c.vx += gx * 900 * dp * dt; c.vy += gy * 900 * dp * dt
            c.vx *= 1f - dt * .8f; c.vy *= 1f - dt * .8f
            c.x += c.vx * dt; c.y += c.vy * dt
        }
        for (b in balls.toList()) {
            if (b.state == 4) fly(b, dt)
            else if (b.state == 2) {
                b.y = (if (b.onBar) top else height) - b.r
                if (b.onBar) absorb(b, (dt * 1.5f).coerceAtMost(1f))
                if (gy < .2f || abs(gx) > .5f) b.state = 4
            }
        }
        chunks.removeAll { it.x < -50 || it.x > width + 50 || it.y < -height * .3f || it.y > height + 50 }
        // перевернули или положили набок: снег осыпается
        if (gy < -.3f || abs(gx) > .7f) for (i in target.indices) if (Random.nextFloat() < dt * 5) drop(i, .35f, gx * 80 * dp, gy * 80 * dp)
        // небольшой наклон: снег медленно сползает в нижнюю сторону
        val slide = if (abs(gx) < .3f) 0f else (abs(gx) * dt * 2.5f).coerceAtMost(.3f)
        if (slide > .01f) for (n in 0 until target.size - 1) {
            val i = if (gx > 0) target.size - 2 - n else n + 1
            val j = if (gx > 0) i + 1 else i - 1
            val move = minOf(target[i] * slide, 1f - target[j]); target[i] -= move; target[j] += move
        }
        val follow = 1f - exp(-dt * 7f)
        for (i in shown.indices) shown[i] += (target[i] - shown[i]) * follow
        frame++
    }

    fun draw(scope: androidx.compose.ui.graphics.drawscope.DrawScope) = with(scope) {
        for (f in flakes) drawCircle(Color.White.copy(.25f + f.r / dp * .18f), f.r, Offset(f.x, f.y))
    }

    fun drawFront(scope: androidx.compose.ui.graphics.drawscope.DrawScope) = with(scope) {
        for (c in chunks) drawCircle(Color(0xEEF5F3FF), c.r, Offset(c.x, c.y))
        for (b in balls) {
            val center = Offset(b.x, b.y)
            drawCircle(Brush.radialGradient(listOf(Color.White, Color(0xFFC4BBE8)), center - Offset(b.r * .35f, b.r * .35f), b.r * 1.6f), b.r, center)
            for (k in 0 until 5) {
                val a = b.spin + k * 1.26f
                drawCircle(Color(0x558B7FC0), b.r * .09f, center + Offset(cos(a), sin(a)) * (b.r * (.35f + k * .09f)))
            }
        }
    }
}

@Composable
fun rememberSnow(active: Boolean): SnowEngine {
    val engine = remember { SnowEngine() }
    val context = LocalContext.current
    engine.dp = LocalDensity.current.density
    if (active) {
        LaunchedEffect(Unit) {
            var last = 0L
            while (true) withFrameNanos { now ->
                if (last != 0L) engine.step(((now - last) / 1e9f).coerceAtMost(.05f))
                last = now
            }
        }
        DisposableEffect(Unit) {
            val sensors = context.getSystemService(SensorManager::class.java)
            val gravity = floatArrayOf(0f, 9.8f, 0f)
            var shaken = 0L
            val listener = object : SensorEventListener {
                override fun onSensorChanged(e: SensorEvent) {
                    for (i in 0..2) gravity[i] += (e.values[i] - gravity[i]) * .12f
                    val x = -gravity[0] / 9.8f; val y = gravity[1] / 9.8f
                    val flat = hypot(x, y) < .3f // телефон лежит на столе
                    engine.gx = if (flat) 0f else x.coerceIn(-1f, 1f)
                    engine.gy = if (flat) .6f else y.coerceIn(-1f, 1f)
                    val jerk = sqrt((0..2).sumOf { ((e.values[it] - gravity[it]) * (e.values[it] - gravity[it])).toDouble() }).toFloat()
                    if (jerk > 11f && System.currentTimeMillis() - shaken > 350) { shaken = System.currentTimeMillis(); engine.shake(jerk) }
                }
                override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
            }
            sensors.registerListener(listener, sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER), SensorManager.SENSOR_DELAY_GAME)
            onDispose { sensors.unregisterListener(listener) }
        }
    }
    return engine
}

/** Мягкий сугроб над полем ввода, смахивается пальцем. */
@Composable
fun SnowPile(engine: SnowEngine) {
    Canvas(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(18.dp)
        .onGloballyPositioned { val p = it.positionInRoot(); engine.left = p.x; engine.top = p.y + it.size.height; engine.span = it.size.width.toFloat() }
        .pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { engine.startRoll(engine.left + it.x) },
                onDragEnd = { engine.endRoll() }, onDragCancel = { engine.endRoll() }) { change, drag ->
                change.consume()
                engine.swipe(engine.left + change.position.x, drag.x)
            }
        }) {
        engine.frame // перерисовка каждый кадр
        val n = engine.shown.size
        val step = size.width / n
        fun y(i: Int) = size.height - engine.shown[i] * size.height * .9f
        val path = Path().apply {
            moveTo(0f, size.height)
            lineTo(step / 2, y(0))
            for (i in 1 until n) quadraticBezierTo((i - .5f) * step, y(i - 1), i * step, (y(i - 1) + y(i)) / 2)
            quadraticBezierTo((n - .5f) * step, y(n - 1), size.width, size.height)
            close()
        }
        drawPath(path, Brush.verticalGradient(listOf(Color.White, Color(0xFFD9D2F5))))
    }
}

/** Слой поверх экрана: снежок и осколки. Лежащий ком можно взять и бросить. */
@Composable
fun SnowBall(engine: SnowEngine) {
    Canvas(Modifier.fillMaxSize()) { engine.frame; engine.drawFront(this) }
    engine.frame
    engine.balls.filter { it.state != 1 }.forEach { b ->
        key(b.id) {
            val side = with(LocalDensity.current) { (b.r * 2).coerceAtLeast(64.dp.toPx()).toDp() }
            Box(Modifier.offset {
                engine.frame
                val half = side.toPx() / 2
                IntOffset((b.x - half).roundToInt(), (b.y - half).roundToInt())
            }.size(side).pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    engine.grab(b)
                    val speed = VelocityTracker()
                    var finger = Offset.Zero
                    speed.addPosition(down.uptimeMillis, finger)
                    drag(down.id) { change ->
                        val delta = change.positionChange()
                        change.consume()
                        finger += delta
                        speed.addPosition(change.uptimeMillis, finger)
                        engine.move(b, delta.x, delta.y)
                    }
                    val v = speed.calculateVelocity()
                    engine.release(b, v.x, v.y)
                }
            })
        }
    }
}
