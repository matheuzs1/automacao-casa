package com.greeac.mobile.ui

import android.os.SystemClock
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.greeac.mobile.R
import com.greeac.mobile.pc.PcMouse
import com.greeac.mobile.pc.PcPhase
import com.greeac.mobile.pc.PcProblem
import com.greeac.mobile.pc.PcRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Outlives the sheet, so a tap right before closing still reaches the PC. */
private val background = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

/**
 * PC panel. The drawing is the PC's own screen: dark when off, breathing while asleep, lighting
 * up as it wakes, counting down before it goes dark. Only the actions that make sense now show.
 */
@Composable
fun PcSheet(onDone: () -> Unit, blurAvailable: Boolean) {
    val s by PcRepository.state.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    var page by remember { mutableIntStateOf(0) }
    var typing by remember { mutableStateOf(false) }
    var speed by remember { mutableIntStateOf(PcRepository.mouseSpeed) }
    var left by remember { mutableIntStateOf(0) }
    // A tap must answer at once, even while the PC has not confirmed yet.
    var sending by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            // The mouse has its own, faster sign of life.
            if (page == 0 || !PcMouse.ready.value) PcRepository.refresh()
            delay(if (PcRepository.state.value.phase.busy) 800 else 2500)
        }
    }
    LaunchedEffect(s.phase, s.deadline) {
        while (s.phase == PcPhase.Countdown) {
            left = ((s.deadline - SystemClock.elapsedRealtime() + 999) / 1000).toInt().coerceAtLeast(0)
            delay(200)
        }
    }

    LaunchedEffect(s.phase) { if (s.phase != PcPhase.On) page = 0 }
    LaunchedEffect(page) { if (page == 0) typing = false }

    fun act(block: suspend () -> Unit) {
        if (sending) return
        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
        sending = true
        background.launch {
            try { block() } finally { sending = false }
        }
    }

    SheetFrame(
        title = "PC",
        status = when (s.phase) {
            PcPhase.NotSetUp -> "Falta conectar pelo computador"
            PcPhase.Away -> "Só funciona no Wi-Fi de casa"
            PcPhase.Checking -> "Verificando…"
            PcPhase.Off -> "Desligado"
            PcPhase.Asleep -> "Suspenso"
            PcPhase.Waking -> "Ligando…"
            PcPhase.On -> "Ligado"
            PcPhase.Countdown -> "Desligando em instantes"
            PcPhase.ShuttingDown -> "Desligando…"
            PcPhase.FallingAsleep -> "Suspendendo…"
        },
        page = page,
        // Back from typing is back to the whole mouse.
        onPage = { if (typing) typing = false else page = it },
        onDone = onDone,
        blurAvailable = blurAvailable,
        schedulable = false,
        pageTitle = if (typing) "Teclado" else "Mouse",
        pageAction = {
            SpeedChip(speed) {
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                speed = (speed + 1) % MouseSpeeds.size
                PcRepository.mouseSpeed = speed
            }
        },
        canvasPage = true,
        power = {},
    ) { p ->
        if (p == 1) {
            MousePad(MouseSpeeds[speed].second, typing) { typing = it }
            return@SheetFrame
        }
        Group(vertical = 28.dp) { Monitor(s.phase, left) }

        s.problem?.let { problem ->
            Group {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        when (problem) {
                            PcProblem.Refused -> "Alguém cancelou o desligamento no PC."
                            PcProblem.Blocked -> "O PC não desligou. Ele está bloqueado ou tem um programa com trabalho não salvo."
                            PcProblem.NoWake -> "O PC não ligou. Veja se ele está na tomada e com o cabo de rede."
                            PcProblem.NoReply -> "O PC não respondeu. Tente de novo."
                            PcProblem.SleepFailed -> "O PC não suspendeu. Tente de novo."
                        },
                        fontSize = 15.sp, lineHeight = 21.sp,
                    )
                    if (problem == PcProblem.Blocked) {
                        Action("Desligar e perder o que não foi salvo", null, false, Modifier.fillMaxWidth()) { act { PcRepository.shutdown(force = true) } }
                    }
                }
            }
        }

        if (s.phase == PcPhase.On) Action("Mouse e teclado", R.drawable.ic_mouse, true, Modifier.fillMaxWidth()) { page = 1 }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            when {
                s.phase.down -> Action("Ligar", R.drawable.ic_power, true, Modifier.weight(1f)) { act { PcRepository.wake() } }
                s.phase == PcPhase.Countdown -> Action("Cancelar", null, true, Modifier.weight(1f)) { act { PcRepository.cancel() } }
                s.phase == PcPhase.On -> {
                    Action("Suspender", R.drawable.ic_moon, false, Modifier.weight(1f)) { act { PcRepository.sleep() } }
                    Action("Desligar", R.drawable.ic_power, false, Modifier.weight(1f)) { act { PcRepository.shutdown() } }
                }
            }
        }
        if (s.phase == PcPhase.On) {
            Text(
                "Suspender mantém tudo aberto e volta em segundos.",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}

@Composable
private fun Action(label: String, icon: Int?, main: Boolean, modifier: Modifier, onClick: () -> Unit) =
    Plate(on = main, description = label, modifier = modifier.height(64.dp), radius = 22.dp, onClick = onClick) { ink ->
        Row(
            Modifier.clearAndSetSemantics { },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (icon != null) Icon(painterResource(icon), null, tint = ink, modifier = Modifier.size(22.dp))
            Text(label, color = ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }

@Composable
private fun Monitor(phase: PcPhase, left: Int) {
    val scheme = MaterialTheme.colorScheme
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(if (phase == PcPhase.Asleep) 2600 else 1100, easing = LinearEasing), RepeatMode.Reverse),
        label = "pulse",
    )
    val level = when (phase) {
        PcPhase.On -> 1f
        PcPhase.Countdown -> 0.45f
        PcPhase.Waking -> 0.2f + 0.5f * pulse
        PcPhase.ShuttingDown, PcPhase.FallingAsleep -> 0.1f + 0.15f * pulse
        PcPhase.Asleep -> 0.04f + 0.1f * pulse
        else -> 0f
    }
    val lit by animateFloatAsState(level, tween(if (phase == PcPhase.On) 600 else 260), label = "lit")
    val ink = scheme.onSurface
    val (a, b) = scheme.primary to scheme.tertiary

    Box(Modifier.fillMaxWidth().height(196.dp), contentAlignment = Alignment.TopCenter) {
        Canvas(Modifier.size(248.dp, 196.dp)) {
            val screen = Size(size.width, 156.dp.toPx())
            val corner = CornerRadius(18.dp.toPx())
            drawRoundRect(ink.copy(alpha = 0.07f), size = screen, cornerRadius = corner)
            drawRoundRect(
                Brush.linearGradient(listOf(a.copy(alpha = lit), b.copy(alpha = lit * 0.85f)), Offset.Zero, Offset(screen.width, screen.height)),
                size = screen, cornerRadius = corner,
            )
            val line = 2.dp.toPx()
            drawRoundRect(ink.copy(alpha = 0.22f), Offset(line / 2, line / 2), Size(screen.width - line, screen.height - line), corner, Stroke(line))
            // Stand
            drawRect(ink.copy(alpha = 0.22f), Offset(size.width / 2 - 14.dp.toPx(), screen.height), Size(28.dp.toPx(), 24.dp.toPx()))
            drawRoundRect(ink.copy(alpha = 0.3f), Offset(size.width / 2 - 46.dp.toPx(), screen.height + 24.dp.toPx()), Size(92.dp.toPx(), 7.dp.toPx()), CornerRadius(4.dp.toPx()))
        }
        val onScreen = if (lit > 0.6f) (if (a.luminance() > 0.45f) Color(0xFF1B1B1F) else Color.White) else ink
        Box(Modifier.size(248.dp, 156.dp), contentAlignment = Alignment.Center) {
            when (phase) {
                PcPhase.Countdown -> Text(
                    "$left", color = ink, fontSize = 64.sp, fontWeight = FontWeight.Light,
                    modifier = Modifier.semantics { contentDescription = "Desliga em $left segundos" },
                )
                PcPhase.Asleep, PcPhase.FallingAsleep -> Icon(painterResource(R.drawable.ic_moon), null, tint = onScreen.copy(alpha = 0.6f), modifier = Modifier.size(34.dp))
                PcPhase.Off, PcPhase.ShuttingDown -> Icon(painterResource(R.drawable.ic_power), null, tint = onScreen.copy(alpha = 0.35f), modifier = Modifier.size(34.dp))
                else -> Unit
            }
        }
    }
}
