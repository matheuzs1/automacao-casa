package com.greeac.mobile.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.greeac.mobile.R
import com.greeac.mobile.gree.AcMode
import com.greeac.mobile.gree.AcState
import com.greeac.mobile.schedule.Device
import com.greeac.mobile.schedule.Schedule
import com.greeac.mobile.schedule.Schedules

/** Create or edit a schedule: time, turn on/off, days, and (for "on") mode and temperature. */
@Composable
fun ScheduleEditor(
    initial: Schedule,
    isNew: Boolean,
    color: Color,
    onDismiss: () -> Unit,
    onSave: (Schedule) -> Unit,
    onDelete: () -> Unit,
) {
    var hour by remember { mutableIntStateOf(initial.hour) }
    var minute by remember { mutableIntStateOf(initial.minute) }
    var turnOn by remember { mutableStateOf(initial.turnOn) }
    var days by remember { mutableIntStateOf(initial.days) }
    var mode by remember { mutableStateOf(initial.mode) }
    var temp by remember { mutableIntStateOf(initial.temp) }
    var brightness by remember { mutableIntStateOf(initial.brightness) }
    var kelvin by remember { mutableIntStateOf(initial.kelvin) }
    val lamp = initial.device == Device.Lamp
    val accent = if (turnOn && !lamp) modeColor(mode) else color

    SheetOverlay(onDismiss = onDismiss) {
        Column(
            Modifier
                .padding(16.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(32.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .verticalScroll(rememberScrollState())
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(if (isNew) "Novo horário" else "Editar horário", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                WheelPicker(count = 24, selected = initial.hour, label = { "%02d".format(it) }, onSelect = { hour = it })
                Text(":", fontSize = 34.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 6.dp))
                WheelPicker(count = 60, selected = initial.minute, label = { "%02d".format(it) }, onSelect = { minute = it })
            }

            Segmented(
                options = listOf("Ligar", "Desligar"),
                selected = if (turnOn) 0 else 1,
                color = accent,
                onSelect = { turnOn = it == 0 },
            )

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Repetir", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    Schedules.DAY_LETTERS.forEachIndexed { i, letter ->
                        val on = days and (1 shl i) != 0
                        val bg by animateColorAsState(if (on) accent else MaterialTheme.colorScheme.surfaceContainerHighest, label = "day")
                        PressScale(
                            onClick = { days = days xor (1 shl i) },
                            modifier = Modifier.weight(1f).height(40.dp).clip(CircleShape).background(bg),
                        ) {
                            Text(letter, color = if (on) Color.White else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                Text(
                    if (days == 0) "Sem dias marcados: roda uma vez e se desativa." else Schedules.describeDays(days),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            AnimatedVisibility(turnOn && lamp) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Segmented(
                        options = Tones.map(::toneName),
                        selected = Tones.indexOf(Tones.minBy { kotlin.math.abs(it - kelvin) }),
                        color = accent,
                        onSelect = { kelvin = Tones[it] },
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Brilho", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Stepper(R.drawable.ic_minus) { brightness = if (brightness <= 10) 1 else brightness - 10 }
                        Text("$brightness%", fontSize = 24.sp, fontWeight = FontWeight.Medium, modifier = Modifier.width(76.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        Stepper(R.drawable.ic_plus) { brightness = if (brightness < 10) 10 else (brightness + 10).coerceAtMost(100) }
                    }
                }
            }

            AnimatedVisibility(turnOn && !lamp) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        ModeOrder.forEach { m ->
                            val sel = m == mode
                            val bg by animateColorAsState(if (sel) modeColor(m) else MaterialTheme.colorScheme.surfaceContainerHighest, label = "m")
                            PressScale(
                                onClick = { mode = m },
                                modifier = Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(16.dp)).background(bg),
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(painterResource(modeIcon(m)), null, tint = if (sel) Color.White else MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                                    Text(modeName(m), fontSize = 11.sp, color = if (sel) Color.White else MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                    }
                    if (mode != AcMode.Fan) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("Temperatura", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            Stepper(R.drawable.ic_minus) { temp = (temp - 1).coerceAtLeast(AcState.MIN) }
                            Text("$temp°", fontSize = 26.sp, fontWeight = FontWeight.Light, modifier = Modifier.width(64.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            Stepper(R.drawable.ic_plus) { temp = (temp + 1).coerceAtMost(AcState.MAX) }
                        }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!isNew) {
                    TextButton(onClick = onDelete) {
                        Icon(painterResource(R.drawable.ic_delete), null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(6.dp))
                        Text("Excluir", color = MaterialTheme.colorScheme.error)
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Cancelar") }
                Spacer(Modifier.width(4.dp))
                PressScale(
                    onClick = {
                        onSave(initial.copy(hour = hour, minute = minute, days = days, turnOn = turnOn, mode = mode, temp = temp, brightness = brightness, kelvin = kelvin, enabled = true))
                    },
                    modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(accent).padding(horizontal = 22.dp, vertical = 11.dp),
                ) {
                    Text("Salvar", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun Segmented(options: List<String>, selected: Int, color: Color, onSelect: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(4.dp),
    ) {
        options.forEachIndexed { i, label ->
            val bg by animateColorAsState(if (i == selected) color else Color.Transparent, label = "seg")
            PressScale(
                onClick = { onSelect(i) },
                modifier = Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(14.dp)).background(bg),
            ) {
                Text(label, color = if (i == selected) Color.White else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun Stepper(icon: Int, onClick: () -> Unit) {
    PressScale(onClick, Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        Icon(painterResource(icon), null, modifier = Modifier.size(16.dp))
    }
}
