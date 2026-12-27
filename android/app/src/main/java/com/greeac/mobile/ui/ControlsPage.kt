package com.greeac.mobile.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.greeac.mobile.R
import com.greeac.mobile.gree.AcCommand
import com.greeac.mobile.gree.AcMode
import com.greeac.mobile.gree.AcState
import com.greeac.mobile.gree.Vane
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Main page. Color has one job: the mode color marks the power button, the temperature and
 * the active mode. Every other "on" state is a plain light plate, like the system's own tiles.
 * Each everyday choice is one tap, visible without scrolling.
 */
@Composable
fun ControlsPage(
    s: AcState,
    accent: Color,
    tempPreview: Int?,
    onTempStep: (Int) -> Unit,
    onTempPreview: (Int) -> Unit,
    onTempCommit: (Int) -> Unit,
    onSend: (Map<String, Int>) -> Unit,
) {
    val dim by animateFloatAsState(if (s.power) 1f else 0.5f, tween(300), label = "dim")
    Column(Modifier.graphicsLayer { alpha = dim }, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Group {
            Temperature(
                value = tempPreview ?: s.target,
                enabled = s.targetAvailable,
                accent = accent,
                onStep = onTempStep,
                onPreview = onTempPreview,
                onCommit = onTempCommit,
            )
        }
        Group { AirDirection(s, onSend) }
        Group(vertical = 4.dp) { Fan(s, onSend) }
        Group(vertical = 12.dp) { Modes(s, onSend) }
        Features(s, onSend)
    }
}

/** Round power button: mode color when on. */
@Composable
fun PowerButton(on: Boolean, accent: Color, onClick: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val plate by animateColorAsState(if (on) accent else ink.copy(alpha = 0.14f), tween(220), label = "power")
    PressScale(
        onClick = onClick,
        modifier = Modifier
            .size(54.dp)
            .clip(CircleShape)
            .background(plate)
            .semantics {
                role = Role.Switch
                contentDescription = if (on) "Desligar" else "Ligar"
            },
    ) {
        Icon(painterResource(R.drawable.ic_power), null, tint = if (!on) ink else if (accent.luminance() > 0.45f) Color(0xFF1B1B1F) else Color.White, modifier = Modifier.size(26.dp))
    }
}

// ───────────── Temperature ─────────────

@Composable
private fun Temperature(
    value: Int,
    enabled: Boolean,
    accent: Color,
    onStep: (Int) -> Unit,
    onPreview: (Int) -> Unit,
    onCommit: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            StepButton(R.drawable.ic_minus, "Diminuir temperatura", enabled && value > AcState.MIN) { onStep(-1) }
            AnimatedContent(
                targetState = value,
                transitionSpec = {
                    val up = targetState > initialState
                    (slideInVertically { if (up) it / 3 else -it / 3 } + fadeIn(tween(160)))
                        .togetherWith(slideOutVertically { if (up) -it / 3 else it / 3 } + fadeOut(tween(110)))
                },
                label = "temperature",
            ) { v ->
                // The degree sign hangs outside, so the digits themselves are centered.
                Box(Modifier.padding(horizontal = 22.dp)) {
                    Text(if (enabled) "$v" else "--", fontSize = 76.sp, lineHeight = 78.sp, fontWeight = FontWeight.Medium, letterSpacing = (-2).sp)
                    Text("°", fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.Medium, modifier = Modifier.align(Alignment.TopEnd).offset(x = 17.dp, y = 5.dp))
                }
            }
            StepButton(R.drawable.ic_plus, "Aumentar temperatura", enabled && value < AcState.MAX) { onStep(1) }
        }
        TemperatureScale(value, enabled, accent, onPreview, onCommit)
    }
}

/**
 * Ruler from 16 to 30: shows where the target sits and takes a tap or a sideways drag for
 * larger jumps. A vertical scroll that starts here is left alone.
 */
@Composable
private fun TemperatureScale(value: Int, enabled: Boolean, accent: Color, onPreview: (Int) -> Unit, onCommit: (Int) -> Unit) {
    val haptics = LocalHapticFeedback.current
    val ink = MaterialTheme.colorScheme.onSurface
    val steps = AcState.MAX - AcState.MIN
    val position by animateFloatAsState((value - AcState.MIN).toFloat(), spring(0.85f, Spring.StiffnessMedium), label = "scale")
    val preview by rememberUpdatedState(onPreview)
    val commit by rememberUpdatedState(onCommit)

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("${AcState.MIN}°", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Canvas(
            Modifier
                .weight(1f)
                .height(36.dp)
                .graphicsLayer { alpha = if (enabled) 1f else 0.3f }
                .semantics {
                    contentDescription = "Temperatura"
                    stateDescription = "$value graus"
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    var last = 0
                    fun move(x: Float) {
                        val v = AcState.MIN + (x / size.width * steps).roundToInt().coerceIn(0, steps)
                        if (v != last) {
                            last = v
                            haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                            preview(v)
                        }
                    }
                    detectHorizontalDragGestures(
                        onDragStart = { last = 0; move(it.x) },
                        onDragEnd = { commit(last) },
                        onDragCancel = { commit(last) },
                    ) { change, _ ->
                        change.consume()
                        move(change.position.x)
                    }
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { commit(AcState.MIN + (it.x / size.width * steps).roundToInt().coerceIn(0, steps)) }
                },
        ) {
            val inset = 2.5.dp.toPx()
            val gap = (size.width - 2 * inset) / steps
            for (i in 0..steps) {
                val x = inset + i * gap
                val h = (if (i % 2 == 0) 12.dp else 8.dp).toPx()
                drawLine(
                    if (i <= position) accent.copy(alpha = 0.75f) else ink.copy(alpha = 0.22f),
                    Offset(x, center.y - h / 2), Offset(x, center.y + h / 2), 2.dp.toPx(), StrokeCap.Round,
                )
            }
            val x = inset + position * gap
            val h = 26.dp.toPx()
            drawLine(accent, Offset(x, center.y - h / 2), Offset(x, center.y + h / 2), 5.dp.toPx(), StrokeCap.Round)
        }
        Text("${AcState.MAX}°", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Tap steps once; holding repeats. Acts on a clean tap or long-press, never on touch-down,
 * so starting a scroll here does not change the temperature.
 */
@Composable
private fun StepButton(icon: Int, label: String, enabled: Boolean, onStep: () -> Unit) {
    val step by rememberUpdatedState(onStep)
    var pressed by remember { mutableStateOf(false) }
    var holding by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (pressed) 0.9f else 1f, spring(0.55f, Spring.StiffnessMediumLow), label = "step")

    LaunchedEffect(holding, enabled) {
        while (holding && enabled) {
            step()
            delay(150)
        }
    }

    Box(
        Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.35f }
            .size(60.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
            .semantics {
                role = Role.Button
                contentDescription = label
                onClick { if (enabled) step(); enabled }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                        holding = false
                    },
                    onLongPress = { holding = true },
                    onTap = { step() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, modifier = Modifier.size(26.dp))
    }
}

// ───────────── Air direction ─────────────

@Composable
private fun AirDirection(s: AcState, onSend: (Map<String, Int>) -> Unit) {
    val swinging = s.swingV == Vane.SWING
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().height(26.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Direção do ar", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            when {
                // Freeze the vane mid-swing, at whatever angle it has right now.
                swinging -> PressScale(
                    onClick = { onSend(AcCommand.vane(Vane.STOP)) },
                    modifier = Modifier
                        .height(26.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))
                        .padding(horizontal = 12.dp),
                ) { Text("Parar aqui", fontSize = 13.sp, fontWeight = FontWeight.Medium) }
                s.swingV !in VaneOptions ->
                    Text(vaneName(s.swingV), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            VaneOptions.forEach { option ->
                val on = option == s.swingV
                Plate(
                    on = on,
                    description = "Aleta: ${vaneName(option)}",
                    modifier = Modifier.weight(1f).height(74.dp),
                    onClick = { if (!on) onSend(AcCommand.vane(option)) },
                ) { ink ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AirScene(option, ink, moving = on && swinging && s.power)
                        Text(vaneShort(option), color = ink, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium)
                    }
                }
            }
        }
    }
}

/**
 * The unit on the wall seen from the side, blowing at the chosen angle: a tight stream when
 * fixed, a wide fan when oscillating. While it really oscillates, the stream sweeps.
 */
@Composable
private fun AirScene(vane: Int, ink: Color, moving: Boolean) {
    val sweep = if (moving) {
        rememberInfiniteTransition(label = "vane")
            .animateFloat(6f, 80f, infiniteRepeatable(tween(1700, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "angle").value
    } else {
        null
    }
    Canvas(Modifier.size(48.dp, 36.dp)) {
        val outlet = Offset(17.dp.toPx(), 9.dp.toPx())
        // Body: flat against the wall, rounded towards the room.
        drawRoundRect(ink, Offset(1.dp.toPx(), 1.dp.toPx()), Size(20.dp.toPx(), 8.dp.toPx()), CornerRadius(2.5.dp.toPx()))
        when {
            sweep != null -> {
                for (a in SwingAngles) stream(outlet, a, ink, 0.25f)
                stream(outlet, sweep, ink, 1f)
            }
            vane == Vane.SWING -> for (a in SwingAngles) stream(outlet, a, ink, 1f)
            else -> {
                val angle = when (vane) {
                    Vane.TOP -> 14f
                    Vane.MIDDLE -> 45f
                    else -> 82f
                }
                // Parallel lines read as one steady stream; the middle one reaches further.
                for (side in listOf(-1f, 0f, 1f)) stream(outlet, angle, ink, 1f, shift = side * 5.5f, reach = if (side == 0f) 24f else 19f)
            }
        }
    }
}

private val SwingAngles = listOf(8f, 45f, 82f)

/** One line of air at [degrees], shifted sideways by [shift] dp and fading out towards [reach] dp. */
private fun DrawScope.stream(outlet: Offset, degrees: Float, ink: Color, alpha: Float, shift: Float = 0f, reach: Float = 23f) {
    val a = Math.toRadians(degrees.toDouble())
    val along = Offset(cos(a).toFloat(), sin(a).toFloat())
    val across = Offset(-along.y, along.x)
    val from = outlet + across * shift.dp.toPx()
    val start = from + along * 8.dp.toPx()
    val end = from + along * reach.dp.toPx()
    drawLine(
        Brush.linearGradient(listOf(ink.copy(alpha = alpha), ink.copy(alpha = alpha * 0.4f)), start, end),
        start, end, 2.2.dp.toPx(), StrokeCap.Round,
    )
}

// ───────────── Fan ─────────────

@Composable
private fun Fan(s: AcState, onSend: (Map<String, Int>) -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val level = when {
        s.turbo -> 5
        s.quiet -> 1
        else -> s.fan
    }
    val auto = s.fan == 0 && !s.turbo && !s.quiet
    Row(Modifier.fillMaxWidth().height(54.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Ventilação", fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
            Text(
                if (s.turbo) "Turbo" else if (s.quiet) "Silêncio" else fanName(s.fan),
                fontSize = 13.sp,
                lineHeight = 17.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Plate(
            on = auto,
            description = "Ventilação: Auto",
            modifier = Modifier.size(54.dp, 34.dp),
            onClick = { if (!auto) onSend(AcCommand.fan(0)) },
        ) { Text("Auto", color = it, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
        Box(Modifier.width(6.dp))
        // Cumulative bars, like a signal meter: tap the strength you want.
        for (i in 1..5) {
            val alpha by animateFloatAsState(if (i <= level) 1f else 0.2f, tween(180), label = "bar")
            PressScale(
                onClick = { if (i != s.fan || s.turbo || s.quiet) onSend(AcCommand.fan(i)) },
                modifier = Modifier.width(29.dp).fillMaxHeight().semantics {
                    role = Role.RadioButton
                    selected = i == level
                    contentDescription = "Ventilação: ${fanName(i)}"
                },
            ) {
                Box(Modifier.height(30.dp), contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.width(9.dp).height((5 + i * 5).dp).clip(RoundedCornerShape(4.5.dp)).background(ink.copy(alpha = alpha)))
                }
            }
        }
    }
}

// ───────────── Mode and features ─────────────

@Composable
private fun Modes(s: AcState, onSend: (Map<String, Int>) -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth()) {
        ModeOrder.forEach { mode ->
            val on = mode == s.mode
            val available = mode != AcMode.Heat || s.canHeat
            val plate by animateColorAsState(
                if (on) (if (s.power) modeColor(mode) else OffColor) else ink.copy(alpha = 0.12f), tween(220), label = "mode",
            )
            PressScale(
                onClick = { if (available && !on) onSend(AcCommand.mode(mode)) },
                modifier = Modifier.weight(1f).graphicsLayer { alpha = if (available) 1f else 0.35f }.semantics {
                    role = Role.RadioButton
                    selected = on
                    contentDescription = "Modo: ${modeName(mode)}"
                },
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(46.dp).clip(CircleShape).background(plate), contentAlignment = Alignment.Center) {
                        Icon(painterResource(modeIcon(mode)), null, tint = if (on) Color.White else ink, modifier = Modifier.size(22.dp))
                    }
                    Text(modeName(mode), fontSize = 13.sp, lineHeight = 16.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun Features(s: AcState, onSend: (Map<String, Int>) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Feature("Turbo", s.turbo, s.turboAvailable) { onSend(AcCommand.turbo(it)) }
            Feature("Silêncio", s.quiet) { onSend(AcCommand.quiet(it)) }
            Feature("Sleep", s.sleep) { onSend(AcCommand.sleep(it)) }
            Feature("Luz", s.light) { onSend(AcCommand.light(it)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Feature("Saúde", s.health) { onSend(AcCommand.health(it)) }
            Feature("X-Fan", s.xfan) { onSend(AcCommand.xfan(it)) }
            Feature("Economia", s.save) { onSend(AcCommand.save(it)) }
        }
    }
}

@Composable
private fun RowScope.Feature(label: String, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
    Plate(
        on = on,
        description = label,
        modifier = Modifier.weight(1f).height(40.dp).graphicsLayer { alpha = if (enabled) 1f else 0.4f },
        radius = 20.dp,
        onClick = { if (enabled) onChange(!on) },
    ) { Text(label, color = it, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1) }

/** Option surface: light plate with dark content when on, translucent when off. */
@Composable
fun Plate(
    on: Boolean,
    description: String,
    modifier: Modifier,
    radius: Dp = 18.dp,
    onClick: () -> Unit,
    content: @Composable (Color) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val plate by animateColorAsState(scheme.onSurface.copy(alpha = if (on) 0.92f else 0.1f), tween(180), label = "plate")
    val ink by animateColorAsState(if (on) scheme.surface else scheme.onSurface, tween(180), label = "ink")
    PressScale(
        onClick = onClick,
        modifier = modifier
            .clip(RoundedCornerShape(radius))
            .background(plate)
            .semantics {
                role = Role.Button
                selected = on
                contentDescription = description
            },
    ) { content(ink) }
}
