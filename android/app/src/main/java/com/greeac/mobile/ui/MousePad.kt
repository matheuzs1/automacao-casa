package com.greeac.mobile.ui

import android.net.wifi.WifiManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.greeac.mobile.R
import com.greeac.mobile.pc.PcButton
import com.greeac.mobile.pc.PcMouse
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

val MouseSpeeds = listOf("lenta" to 1.3f, "normal" to 2f, "rápida" to 3f)

private const val TAP_MS = 300L
private const val HOLD_MS = 400L

/** Below this (dp) a finger is still; above [TAP_SLOP] it is no longer a tap. */
private const val STILL = 2.5f
private const val TAP_SLOP = 8f

/** Slowest lift (dp/ms) that keeps the page gliding. */
private const val GLIDE_FROM = 0.25f

/** Fastest glide, however sharp the flick. */
private const val GLIDE_MAX = 4f

@Composable
fun SpeedChip(speed: Int, onClick: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val name = MouseSpeeds[speed].first
    PressScale(
        onClick,
        Modifier
            .height(44.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(ink.copy(alpha = 0.1f))
            .semantics {
                role = Role.Button
                contentDescription = "Velocidade $name. Toque para mudar"
            },
    ) {
        Text("Velocidade $name", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 16.dp))
    }
}

/**
 * The phone as a touchpad: one finger moves, a tap clicks, holding still grabs. Two fingers
 * scroll, a two-finger tap is the right button, three fingers drag. The light under the finger
 * is the only decoration, and shows that the touch is being read.
 *
 * Typing keeps all of this in place: the surface shrinks, and the keys take over from the
 * "Teclado" button below it.
 */
@Composable
fun ColumnScope.MousePad(speed: Float, typing: Boolean, onTyping: (Boolean) -> Unit) {
    val ready by PcMouse.ready.collectAsStateWithLifecycle()
    var used by remember { mutableStateOf(false) }

    val keys = remember { PcTyping() }

    LaunchedEffect(Unit) { PcMouse.run() }
    // Each mode explains itself once.
    LaunchedEffect(typing) { if (typing) used = false }
    StayResponsive()

    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TouchSurface(speed, Modifier.weight(1f).fillMaxHeight(), onUse = { used = true }) {
            val holding = keys.hint
            AnimatedVisibility(!used || !ready || holding != null, enter = fadeIn(tween(200)), exit = fadeOut(tween(300))) {
                Text(
                    if (!ready) "Conectando ao PC…"
                    else if (holding != null) holding
                    else if (typing) "Toque para clicar onde quer escrever.\nDepois, digite."
                    else "Um dedo move.\nToque para clicar.\nSegure parado para arrastar.\n\nDois dedos rolam.\nToque com dois: botão direito.",
                    fontSize = 15.sp, lineHeight = 22.sp, textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 14.dp),
                )
            }
        }
        ScrollStrip(Modifier.width(44.dp).fillMaxHeight())
    }
    Row(Modifier.fillMaxWidth().height(if (typing) 40.dp else 84.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MouseKey(PcButton.Left, "Botão esquerdo", Modifier.weight(1f))
        MouseKey(PcButton.Middle, "Botão do meio", Modifier.width(64.dp))
        MouseKey(PcButton.Right, "Botão direito", Modifier.weight(1f))
    }
    if (typing) PcKeyboard(keys) { onTyping(false) }
    else Plate(on = true, description = "Teclado", modifier = Modifier.fillMaxWidth().height(56.dp), radius = 22.dp, onClick = { onTyping(true) }) { ink ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(painterResource(R.drawable.ic_keyboard), null, tint = ink, modifier = Modifier.size(22.dp))
            Text("Teclado", color = ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Screen on, and Wi-Fi without its power-saving naps, which make the pointer stutter. */
@Composable
private fun StayResponsive() {
    val view = LocalView.current
    val context = LocalContext.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        val lock = context.applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "greeac:mouse")
        lock.setReferenceCounted(false)
        runCatching { lock.acquire() }
        onDispose {
            view.keepScreenOn = false
            runCatching { lock.release() }
        }
    }
}

private enum class Doing { Nothing, Moving, Scrolling, Dragging }

/** Average travel, in dp, of the fingers that were already down. */
private fun PointerEvent.travel(density: Density): Offset {
    val moving = changes.filter { it.pressed && it.previousPressed }
    if (moving.isEmpty()) return Offset.Zero
    return moving.fold(Offset.Zero) { sum, c -> sum + c.positionChange() } / (moving.size * density.density)
}

/** Recent scrolling speed in dp/ms, for the glide after the fingers leave. */
private class Pace {
    private var value = Offset.Zero
    private var at = 0L

    fun add(step: Offset, ms: Long, now: Long) {
        value = value * 0.6f + step * (0.4f / ms.coerceAtLeast(1))
        at = now
    }

    /** Zero when the fingers stopped before lifting. */
    fun end(now: Long): Offset {
        if (now - at >= 60) return Offset.Zero
        val speed = value.getDistance()
        return if (speed > GLIDE_MAX) value * (GLIDE_MAX / speed) else value
    }
}

@Composable
private fun TouchSurface(speed: Float, modifier: Modifier, onUse: () -> Unit, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val pointerSpeed by rememberUpdatedState(speed)
    val use by rememberUpdatedState(onUse)
    var fling by remember { mutableStateOf<Job?>(null) }
    var finger by remember { mutableStateOf(Offset.Unspecified) }
    var touching by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    val glow by animateFloatAsState(if (dragging) 0.55f else if (touching) 0.3f else 0f, tween(if (touching) 90 else 350), label = "glow")
    val shape = RoundedCornerShape(26.dp)

    Box(
        modifier
            .systemGestureExclusion()
            .clip(shape)
            .background(groupColor())
            .border(1.dp, scheme.onSurface.copy(alpha = 0.06f), shape)
            .drawBehind {
                if (finger != Offset.Unspecified && glow > 0f) drawRect(
                    Brush.radialGradient(
                        0f to scheme.primary.copy(alpha = glow), 1f to scheme.primary.copy(alpha = 0f),
                        center = finger, radius = 130.dp.toPx(),
                    ),
                )
            }
            .semantics { contentDescription = "Superfície do mouse" }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = false)
                    first.consume()
                    fling?.cancel()
                    use()
                    finger = first.position
                    touching = true
                    val start = first.uptimeMillis
                    val pace = Pace()
                    var last = start
                    var doing = Doing.Nothing
                    var most = 1
                    var path = Offset.Zero
                    fun grab() {
                        doing = Doing.Dragging
                        dragging = true
                        PcMouse.press(PcButton.Left, true)
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                    try {
                        while (true) {
                            val event = if (doing == Doing.Nothing && most == 1) {
                                withTimeoutOrNull((start + HOLD_MS - last).coerceAtLeast(1)) { awaitPointerEvent() }
                            } else {
                                awaitPointerEvent()
                            }
                            if (event == null) {
                                grab()
                                continue
                            }
                            val now = event.changes.maxOf { it.uptimeMillis }
                            val ms = now - last
                            val step = event.travel(this)
                            val down = event.changes.filter { it.pressed }
                            event.changes.forEach { it.consume() }
                            last = now
                            if (down.isEmpty()) break

                            finger = down.fold(Offset.Zero) { sum, c -> sum + c.position } / down.size.toFloat()
                            most = maxOf(most, down.size)
                            path += step
                            val far = path.getDistance()
                            if (doing == Doing.Nothing || (doing == Doing.Moving && down.size > 1)) when {
                                down.size >= 3 && far > STILL -> grab()
                                down.size == 2 && far > STILL * 2 -> doing = Doing.Scrolling
                                // The finger left over from a two-finger touch must not jerk the pointer.
                                down.size == 1 && most == 1 && far > STILL -> doing = Doing.Moving
                            }
                            when (doing) {
                                Doing.Moving -> if (down.size == 1) PcMouse.move(step.x, step.y, ms, pointerSpeed)
                                Doing.Dragging -> PcMouse.move(step.x, step.y, ms, pointerSpeed)
                                Doing.Scrolling -> if (down.size == 2) {
                                    // Mostly vertical strokes scroll only vertically.
                                    val stroke = Offset(if (abs(step.x) > abs(step.y) * 1.5f) step.x else 0f, step.y)
                                    PcMouse.scroll(stroke.x, stroke.y)
                                    pace.add(stroke, ms, now)
                                }
                                Doing.Nothing -> Unit
                            }
                        }
                        if (doing == Doing.Scrolling) {
                            val v = pace.end(last)
                            if (v.getDistance() > GLIDE_FROM) fling = scope.launch { PcMouse.fling(v.x, v.y) }
                        } else if (doing != Doing.Dragging && most <= 2 && last - start < TAP_MS && path.getDistance() < TAP_SLOP) {
                            PcMouse.click(if (most == 1) PcButton.Left else PcButton.Right)
                            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                        }
                    } finally {
                        if (doing == Doing.Dragging) PcMouse.press(PcButton.Left, false)
                        dragging = false
                        touching = false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** One-handed scrolling along the edge. */
@Composable
private fun ScrollStrip(modifier: Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    val scope = rememberCoroutineScope()
    var fling by remember { mutableStateOf<Job?>(null) }
    var active by remember { mutableStateOf(false) }
    val plate by animateColorAsState(ink.copy(alpha = if (active) 0.2f else 0.08f), tween(140), label = "strip")
    Box(
        modifier
            .systemGestureExclusion()
            .clip(RoundedCornerShape(22.dp))
            .background(plate)
            .drawBehind {
                // Ridges, like a wheel.
                for (i in -3..3) {
                    val line = size.height / 2 + i * 12.dp.toPx()
                    drawLine(ink.copy(alpha = 0.32f - 0.07f * abs(i)), Offset(size.width * 0.34f, line), Offset(size.width * 0.66f, line), 2.dp.toPx())
                }
            }
            .semantics { contentDescription = "Rolagem" }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = false)
                    first.consume()
                    fling?.cancel()
                    active = true
                    var last = first.uptimeMillis
                    val pace = Pace()
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val now = event.changes.maxOf { it.uptimeMillis }
                            val step = Offset(0f, event.travel(this).y)
                            val ms = now - last
                            event.changes.forEach { it.consume() }
                            last = now
                            if (event.changes.none { it.pressed }) break
                            PcMouse.scroll(0f, step.y)
                            pace.add(step, ms, now)
                        }
                        val v = pace.end(last).y
                        if (abs(v) > GLIDE_FROM) fling = scope.launch { PcMouse.fling(0f, v) }
                    } finally {
                        active = false
                    }
                }
            },
    )
}

/** A real button: held while the finger is on it, so it can drag together with the surface. */
@Composable
private fun MouseKey(button: PcButton, label: String, modifier: Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    val haptics = LocalHapticFeedback.current
    var held by remember { mutableStateOf(false) }
    val plate by animateColorAsState(ink.copy(alpha = if (held) 0.28f else 0.1f), tween(if (held) 40 else 180), label = "key")
    Box(
        modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(22.dp))
            .background(plate)
            .semantics {
                role = Role.Button
                contentDescription = label
                onClick { PcMouse.click(button); true }
            }
            .pointerInput(button) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false).consume()
                    held = true
                    PcMouse.press(button, true)
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                    try {
                        do {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        held = false
                        PcMouse.press(button, false)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (button == PcButton.Middle) Icon(painterResource(R.drawable.ic_mouse), null, tint = ink.copy(alpha = 0.7f), modifier = Modifier.size(22.dp))
        else Text(if (button == PcButton.Left) "Esquerdo" else "Direito", color = ink.copy(alpha = 0.7f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}
