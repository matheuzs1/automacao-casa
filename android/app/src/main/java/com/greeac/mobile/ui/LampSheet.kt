package com.greeac.mobile.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.greeac.mobile.R
import com.greeac.mobile.lamp.LampLink
import com.greeac.mobile.lamp.LampRepository
import com.greeac.mobile.lamp.LampState
import com.greeac.mobile.schedule.Device
import com.greeac.mobile.schedule.Schedule
import com.greeac.mobile.schedule.Schedules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Outlives the sheet, so a change made right before closing still reaches the lamp. */
private val background = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

/** White tones offered in schedules. */
val Tones = listOf(2700, 4000, 6500)

fun toneName(kelvin: Int) = when {
    kelvin < 3300 -> "Luz quente"
    kelvin < 5000 -> "Luz neutra"
    else -> "Luz fria"
}

/** Roughly how a white of [kelvin] looks on screen. */
private fun whiteColor(kelvin: Int): Color {
    val stops = listOf(1700 to Color(0xFFFF9A3D), 2700 to Color(0xFFFFBE73), 4000 to Color(0xFFFFE0BC), 5000 to Color(0xFFFFF1E2), 6500 to Color(0xFFE4EEFF))
    val next = stops.indexOfFirst { kelvin <= it.first }.coerceAtLeast(1)
    val (k0, c0) = stops[next - 1]
    val (k1, c1) = stops[next]
    return lerp(c0, c1, ((kelvin - k0).toFloat() / (k1 - k0)).coerceIn(0f, 1f))
}

private fun LampState.light() = if (colorMode) Color(rgb or 0xFF000000.toInt()) else whiteColor(kelvin)

private data class Scene(val name: String, val kelvin: Int, val brightness: Int)

private val Scenes = listOf(
    Scene("Claro", 5000, 100),
    Scene("Leitura", 4000, 75),
    Scene("Relaxar", 2700, 40),
    Scene("Noite", 1700, 5),
)

/** Saturated picks; the strip below covers everything between them. */
private val Swatches = listOf(
    "Vermelho" to 0xFF2A1A, "Laranja" to 0xFF7A1A, "Amarelo" to 0xFFC21A, "Verde" to 0x2BD94A,
    "Ciano" to 0x1AD1E0, "Azul" to 0x2A6BFF, "Roxo" to 0x8A3CFF, "Rosa" to 0xFF4FA3,
)

/**
 * Lamp panel. The light is the interface: the tall pill is the lamp itself, filled with its
 * real color up to its brightness, and the backdrop takes on the same glow.
 */
@Composable
fun LampSheet(onDone: () -> Unit, onScheduleSaved: () -> Unit, blurAvailable: Boolean) {
    val s by LampRepository.state.collectAsStateWithLifecycle()
    val link by LampRepository.link.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var page by remember { mutableIntStateOf(0) }
    var schedules by remember { mutableStateOf(Schedules.of(context, Device.Lamp)) }
    var editing by remember { mutableStateOf<Schedule?>(null) }

    val light by animateColorAsState(s.light(), tween(260), label = "light")
    val glow by animateFloatAsState(if (s.on) 0.18f + 0.34f * s.brightness / 100f else 0f, tween(320), label = "glow")

    LaunchedEffect(Unit) {
        while (true) {
            LampRepository.refresh()
            delay(4000)
        }
    }

    fun act(block: suspend () -> Unit) {
        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
        background.launch { block() }
    }

    SheetFrame(
        title = "Lâmpada",
        status = when (link) {
            LampLink.NotSetUp -> "Falta conectar pelo computador"
            LampLink.Offline -> "Sem resposta. Está ligada na parede?"
            LampLink.Connecting -> "Conectando…"
            LampLink.Online -> if (!s.on) "Desligada" else if (s.colorMode) "Ligada em cor" else "Ligada em ${toneName(s.kelvin).lowercase()}"
        },
        page = page,
        onPage = { page = it },
        onDone = onDone,
        blurAvailable = blurAvailable,
        glow = light.copy(alpha = glow),
        power = { PowerButton(s.on, light) { act { LampRepository.power(!s.on) } } },
    ) { p ->
        if (p == 0) {
            Row(Modifier.fillMaxWidth().height(336.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BrightnessPill(s, light, Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Scenes.forEach { scene ->
                        val on = s.on && !s.colorMode && abs(s.kelvin - scene.kelvin) < 60 && s.brightness == scene.brightness
                        Plate(
                            on = on,
                            description = "Cena: ${scene.name}",
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            onClick = { act { LampRepository.scene(scene.kelvin, scene.brightness) } },
                        ) { ink ->
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(scene.name, color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                // The tone itself, at a strength that hints at its brightness.
                                Box(
                                    Modifier.size(20.dp).clip(CircleShape)
                                        .background(whiteColor(scene.kelvin).copy(alpha = 0.35f + 0.65f * scene.brightness / 100f))
                                        .border(1.dp, ink.copy(alpha = 0.18f), CircleShape),
                                )
                            }
                        }
                    }
                }
            }
            Group { Whites(s) }
            Group { Colors(s) { act { LampRepository.color(it) } } }
        } else {
            ScheduleSection(
                hint = "Programe a lâmpada para acender ao anoitecer ou apagar sozinha de madrugada.",
                schedules = schedules,
                color = MaterialTheme.colorScheme.primary,
                onAdd = { editing = Schedule(Schedules.newId(context), 18, 30, 0b1111111, turnOn = true, device = Device.Lamp) },
                onEdit = { editing = it },
                onToggle = { item, on ->
                    Schedules.upsert(context, item.copy(enabled = on))
                    schedules = Schedules.of(context, Device.Lamp)
                },
            )
        }
    }

    editing?.let { current ->
        ScheduleEditor(
            initial = current,
            isNew = schedules.none { it.id == current.id },
            color = Color(0xFF4D8DFF),
            onDismiss = { editing = null },
            onSave = {
                Schedules.upsert(context, it)
                schedules = Schedules.of(context, Device.Lamp)
                editing = null
                onScheduleSaved()
            },
            onDelete = {
                Schedules.delete(context, current.id)
                schedules = Schedules.of(context, Device.Lamp)
                editing = null
            },
        )
    }
}

/**
 * Follows a finger without flooding the lamp: only the newest value waits, and it is sent as
 * soon as the previous one is done. The last value is always delivered, even if the sheet closes.
 */
@Composable
private fun <T : Any> rememberLive(send: suspend (T) -> Unit): (T) -> Unit {
    val channel = remember { Channel<T>(Channel.CONFLATED) }
    DisposableEffect(Unit) {
        background.launch {
            for (value in channel) {
                send(value)
                delay(60)
            }
        }
        onDispose { channel.close() }
    }
    return { channel.trySend(it) }
}

/** Value shown while a finger is down and until the lamp's own state catches up. */
private class Held(val value: Float?, val set: (Float) -> Unit, val release: () -> Unit)

@Composable
private fun rememberHeld(): Held {
    var value by remember { mutableStateOf<Float?>(null) }
    var down by remember { mutableStateOf(false) }
    LaunchedEffect(down, value) {
        if (!down && value != null) {
            delay(500)
            value = null
        }
    }
    return Held(value, { value = it; down = true }, { down = false })
}

/** The lamp: drag up and down, or tap a height. Touching alone changes nothing. */
@Composable
private fun BrightnessPill(s: LampState, light: Color, modifier: Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    val haptics = LocalHapticFeedback.current
    val live = rememberLive<Int> { LampRepository.brightness(it) }
    val held = rememberHeld()
    val current by rememberUpdatedState(held)
    val percent = held.value?.roundToInt() ?: s.brightness
    val lit = s.on || held.value != null
    val fill by animateFloatAsState(
        if (lit) percent / 100f else 0f,
        if (held.value != null) spring(stiffness = Spring.StiffnessHigh) else spring(0.9f, Spring.StiffnessMediumLow),
        label = "brightness",
    )
    val shape = RoundedCornerShape(40.dp)

    BoxWithConstraints(
        modifier
            .clip(shape)
            .background(ink.copy(alpha = 0.1f))
            .border(1.dp, ink.copy(alpha = 0.06f), shape)
            .semantics {
                contentDescription = "Brilho"
                stateDescription = if (lit) "$percent por cento" else "desligada"
            }
            .pointerInput(Unit) {
                var last = -1
                fun move(y: Float) {
                    val v = ((1f - y / size.height) * 100).roundToInt().coerceIn(1, 100)
                    if (v == last) return
                    if (last < 0 || v / 10 != last / 10) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                    last = v
                    current.set(v.toFloat())
                    live(v)
                }
                detectVerticalDragGestures(
                    onDragStart = { last = -1; move(it.y) },
                    onDragEnd = { current.release() },
                    onDragCancel = { current.release() },
                ) { change, _ ->
                    change.consume()
                    move(change.position.y)
                }
            }
            .pointerInput(Unit) {
                detectTapGestures {
                    val v = ((1f - it.y / size.height) * 100).roundToInt().coerceIn(1, 100)
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    current.set(v.toFloat())
                    live(v)
                    current.release()
                }
            },
    ) {
        // Drawn once on the track and once inside the fill, so text crossed by the edge of the
        // light changes color exactly at that edge.
        @Composable
        fun BoxScope.Content(tint: Color, modifier: Modifier) = Box(modifier.align(Alignment.BottomCenter).requiredHeight(this@BoxWithConstraints.maxHeight).fillMaxWidth()) {
            Text(
                if (lit) "$percent%" else "Desligada",
                fontSize = if (lit) 36.sp else 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = tint,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 22.dp),
            )
            Icon(painterResource(R.drawable.ic_bulb), null, tint = tint, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp).size(28.dp))
        }
        Content(ink, Modifier)
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(maxHeight * fill)
                .clipToBounds()
                .background(Brush.verticalGradient(listOf(lerp(light, Color.White, 0.25f), light))),
        ) {
            // Taller than the fill on purpose: keep its bottom on the pill's bottom.
            Content(if (light.luminance() > 0.35f) Color(0xFF1B1B1F) else Color.White, Modifier.wrapContentHeight(Alignment.Bottom, unbounded = true).clearAndSetSemantics { })
        }
    }
}

@Composable
private fun Whites(s: LampState) {
    val live = rememberLive<Int> { LampRepository.white(it) }
    val held = rememberHeld()
    val span = LampState.MAX_KELVIN - LampState.MIN_KELVIN
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row {
            Text("Branco", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("Quente a frio", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Strip(
            description = "Tom do branco",
            colors = listOf(1700, 2700, 4000, 5000, 6500).map(::whiteColor),
            position = held.value ?: ((s.kelvin - LampState.MIN_KELVIN).toFloat() / span),
            active = held.value != null || (s.on && !s.colorMode),
            onMove = {
                held.set(it)
                live(LampState.MIN_KELVIN + (it * span / 50).roundToInt() * 50)
            },
            onRelease = held.release,
        )
    }
}

@Composable
private fun Colors(s: LampState, onPick: (Int) -> Unit) {
    val live = rememberLive<Int> { LampRepository.color(it) }
    val held = rememberHeld()
    val hue = remember(s.rgb) { FloatArray(3).also { android.graphics.Color.colorToHSV(s.rgb or 0xFF000000.toInt(), it) }[0] / 360f }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Cor", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth()) {
            Swatches.forEach { (name, rgb) ->
                val on = s.on && s.colorMode && s.rgb == rgb
                PressScale(
                    onClick = { onPick(rgb) },
                    modifier = Modifier.weight(1f).height(38.dp).semantics {
                        role = Role.RadioButton
                        selected = on
                        contentDescription = "Cor: $name"
                    },
                ) {
                    val ring = MaterialTheme.colorScheme.onSurface
                    Canvas(Modifier.size(34.dp)) {
                        val r = size.minDimension / 2
                        if (on) drawCircle(ring, r - 1.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                        drawCircle(Color(rgb or 0xFF000000.toInt()), if (on) r - 5.dp.toPx() else r - 2.dp.toPx())
                    }
                }
            }
        }
        Strip(
            description = "Todas as cores",
            colors = (0..12).map { Color.hsv(it * 30f % 360f, 0.9f, 1f) },
            position = held.value ?: hue,
            active = held.value != null || (s.on && s.colorMode),
            onMove = {
                held.set(it)
                live(android.graphics.Color.HSVToColor(floatArrayOf((it * 360f).coerceIn(0f, 359f), 0.95f, 1f)) and 0xFFFFFF)
            },
            onRelease = held.release,
        )
    }
}

/** Horizontal gradient to drag or tap; the knob shows only when this strip is what the lamp uses. */
@Composable
private fun Strip(
    description: String,
    colors: List<Color>,
    position: Float,
    active: Boolean,
    onMove: (Float) -> Unit,
    onRelease: () -> Unit,
) {
    val move by rememberUpdatedState(onMove)
    val release by rememberUpdatedState(onRelease)
    val x by animateFloatAsState(position.coerceIn(0f, 1f), spring(1f, Spring.StiffnessMedium), label = "knob")
    val knob by animateFloatAsState(if (active) 1f else 0f, tween(180), label = "knobAlpha")
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(36.dp)
            .clip(RoundedCornerShape(18.dp))
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                // The knob is a circle as tall as the strip, so travel stops half a knob from each end.
                fun at(px: Float) = ((px - size.height / 2f) / (size.width - size.height)).coerceIn(0f, 1f)
                detectHorizontalDragGestures(
                    onDragStart = { move(at(it.x)) },
                    onDragEnd = { release() },
                    onDragCancel = { release() },
                ) { change, _ ->
                    change.consume()
                    move(at(change.position.x))
                }
            }
            .pointerInput(Unit) {
                detectTapGestures {
                    move(((it.x - size.height / 2f) / (size.width - size.height)).coerceIn(0f, 1f))
                    release()
                }
            },
    ) {
        drawRect(Brush.horizontalGradient(colors, startX = size.height / 2, endX = size.width - size.height / 2))
        val c = Offset(size.height / 2 + x * (size.width - size.height), center.y)
        drawCircle(Color.Black.copy(alpha = 0.22f * knob), size.height / 2 - 1.dp.toPx(), c)
        drawCircle(Color.White.copy(alpha = knob), size.height / 2 - 4.dp.toPx(), c)
        // The chosen color, seen through the knob.
        val i = x * (colors.size - 1)
        val shown = lerp(colors[i.toInt()], colors[(i.toInt() + 1).coerceAtMost(colors.size - 1)], i - i.toInt())
        drawCircle(shown.copy(alpha = knob), size.height / 2 - 8.dp.toPx(), c)
    }
}
