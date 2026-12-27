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

/** Физика снега: падающие хлопья, сугроб и осыпающиеся куски. Всё в пикселях экрана. */
class SnowEngine {
    var frame by mutableStateOf(0)
    var width = 0f; var height = 0f; var dp = 3f
    var left = 0f; var top = 0f; var span = 0f // где лежит сугроб
    var gx = 0f; var gy = 1f // направление «вниз» по датчику
    private var time = 0f
    // снежок: 0 нет, 1 катится под пальцем, 2 лежит, 3 в руке, 4 летит
    var ball = 0
    var ballX = 0f; var ballY = 0f; var ballR = 0f; var ballVx = 0f; var ballVy = 0f
    private var spin = 0f; private var mass = 0f; private var fromLeft = true; private var complete = false
    private val flakes = mutableListOf<Flake>()
    private val chunks = mutableListOf<Flake>()
    private val target = FloatArray(48)
    val shown = FloatArray(48)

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

    /** Начали вести с самого края сугроба: дальше снег не разлетается, а скатывается в ком. */
    fun startRoll(x: Float) {
        val part = (x - left) / span
        if (ball != 0 || (part > .18f && part < .82f)) return
        ball = 1; mass = 0f; complete = false; fromLeft = part < .5f; ballX = x; ballR = 6 * dp; ballY = top - ballR
    }

    fun swipe(x: Float, dx: Float) {
        if (ball != 1) return wipe(x, dx * 25)
        val at = ((x - left) / span * target.size).toInt()
        // забираем всё, что осталось позади комка, чтобы быстрый взмах не пропускал снег
        val from = if (fromLeft) 0 else (at - 2).coerceAtLeast(0)
        val to = if (fromLeft) (at + 2).coerceAtMost(target.lastIndex) else target.lastIndex
        for (i in from..to) { mass += target[i]; target[i] = 0f }
        spin += (x - ballX) / ballR
        ballX = x.coerceIn(left, left + span)
        grow()
        ballY = top - ballR
        val part = (x - left) / span
        if (if (fromLeft) part > .85f else part < .15f) complete = true
    }

    private var onBar = true

    private fun grow() { ballR = ((7 + sqrt(mass) * 4.5f) * dp).coerceAtMost(width * .48f) }

    /** Комок забирает снег под собой и растёт. */
    private fun absorb(share: Float) {
        for (i in target.indices) {
            val x = left + (i + .5f) * span / target.size
            if (abs(x - ballX) < ballR * .8f) { val t = target[i] * share; target[i] -= t; mass += t }
        }
        grow()
    }

    fun endRoll() {
        if (ball != 1) return
        if (complete && mass >= 2f) { ball = 4; ballVx = 0f; ballVy = 0f } else burst()
    }

    /** Взять можно и лежащий, и летящий. */
    fun grab() { if (ball == 2 || ball == 4) ball = 3 }

    fun move(dx: Float, dy: Float) {
        if (ball != 3) return
        ballX = (ballX + dx).coerceIn(ballR, width - ballR); ballY = (ballY + dy).coerceIn(ballR, height - ballR); spin += dx / ballR
        if (abs(ballY + ballR - top) < 36 * dp) absorb(1f) // катим по строке
    }

    /** Отпустили: летит с той силой, с какой бросили, или просто падает. */
    fun release(vx: Float, vy: Float) {
        if (ball == 3) { ball = 4; ballVx = vx; ballVy = vy }
    }

    private fun burst() {
        repeat((50 + ballR / dp * 2).toInt().coerceAtMost(220)) {
            val angle = Random.nextFloat() * 6.2832f
            val speed = (60 + Random.nextFloat() * 420) * dp
            chunks += Flake(ballX + cos(angle) * ballR * .5f, ballY + sin(angle) * ballR * .5f, cos(angle) * speed, sin(angle) * speed, (1.5f + Random.nextFloat() * 3.5f) * dp, 0f)
        }
        ball = 0
    }

    private fun fly(dt: Float) {
        ballVx += gx * 900 * dp * dt; ballVy += gy * 900 * dp * dt
        val bottom = ballY + ballR
        ballX += ballVx * dt; ballY += ballVy * dt; spin += ballVx * dt / ballR
        val hard = 800 * dp // быстрее этого разбивается о край
        if (ballX < ballR || ballX > width - ballR) {
            ballX = ballX.coerceIn(ballR, width - ballR)
            if (abs(ballVx) > hard) return burst()
            ballVx *= -.4f
        }
        if (ballY < ballR) {
            ballY = ballR
            if (abs(ballVy) > hard) return burst()
            ballVy *= -.4f
        }
        val bar = ballVy > 0 && bottom <= top + 2 * dp && ballY + ballR >= top && ballX > left && ballX < left + span
        if (bar || ballY > height - ballR) {
            ballY = (if (bar) top else height) - ballR
            if (ballVy > (if (bar) 1300 * dp else hard)) return burst()
            if (abs(ballVy) > 120 * dp) { ballVy *= -.3f; ballVx *= .7f }
            else {
                ballVy = 0f; ballVx *= 1f - dt * 4 // чуть прокатывается и останавливается
                if (abs(ballVx) < 20 * dp) { ball = 2; onBar = bar; ballVx = 0f }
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
        if (ball == 4) fly(dt)
        if (ball == 2) {
            ballY = (if (onBar) top else height) - ballR
            if (onBar) absorb((dt * 1.5f).coerceAtMost(1f)) // лежит на строке и растёт от падающего снега
            if (gy < .2f || abs(gx) > .5f) ball = 4 // наклонили телефон: покатился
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
        if (ball != 0) {
            val center = Offset(ballX, ballY)
            drawCircle(Brush.radialGradient(listOf(Color.White, Color(0xFFC4BBE8)), center - Offset(ballR * .35f, ballR * .35f), ballR * 1.6f), ballR, center)
            for (k in 0 until 5) { // крапинки показывают вращение
                val a = spin + k * 1.26f
                drawCircle(Color(0x558B7FC0), ballR * .09f, center + Offset(cos(a), sin(a)) * (ballR * (.35f + k * .09f)))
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
    if (engine.ball in 2..4) {
        val side = with(LocalDensity.current) { (engine.ballR * 2).coerceAtLeast(80.dp.toPx()).toDp() }
        Box(Modifier.offset {
            engine.frame // без этого область касания остаётся на старом месте
            val half = side.toPx() / 2
            IntOffset((engine.ballX - half).roundToInt(), (engine.ballY - half).roundToInt())
        }.size(side).pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                engine.grab() // ловим сразу, даже на лету
                val speed = VelocityTracker()
                var finger = Offset.Zero
                speed.addPosition(down.uptimeMillis, finger)
                drag(down.id) { change ->
                    val delta = change.positionChange()
                    change.consume()
                    finger += delta
                    speed.addPosition(change.uptimeMillis, finger)
                    engine.move(delta.x, delta.y)
                }
                val v = speed.calculateVelocity()
                engine.release(v.x, v.y)
            }
        })
    }
}
