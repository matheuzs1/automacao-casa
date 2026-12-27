package com.greeac.mobile.ui

import androidx.compose.ui.graphics.Color
import com.greeac.mobile.R
import com.greeac.mobile.gree.AcMode
import com.greeac.mobile.gree.Vane

val ModeOrder = listOf(AcMode.Cool, AcMode.Heat, AcMode.Dry, AcMode.Fan, AcMode.Auto)

val OffColor = Color(0xFF808894)

fun modeColor(mode: AcMode): Color = when (mode) {
    AcMode.Cool -> Color(0xFF2F8CFF)
    AcMode.Heat -> Color(0xFFFF7A2F)
    AcMode.Dry -> Color(0xFF16B2A6)
    AcMode.Fan -> Color(0xFF4CBA70)
    AcMode.Auto -> Color(0xFF966EFF)
}

fun modeName(mode: AcMode) = when (mode) {
    AcMode.Cool -> "Frio"
    AcMode.Heat -> "Quente"
    AcMode.Dry -> "Seco"
    AcMode.Fan -> "Ventilar"
    AcMode.Auto -> "Auto"
}

fun modeIcon(mode: AcMode) = when (mode) {
    AcMode.Cool -> R.drawable.ic_snow
    AcMode.Heat -> R.drawable.ic_sun
    AcMode.Dry -> R.drawable.ic_drop
    AcMode.Fan -> R.drawable.ic_wind
    AcMode.Auto -> R.drawable.ic_auto
}

/** Options offered in the panel; in-between positions set elsewhere still show by name. */
val VaneOptions = listOf(Vane.SWING, Vane.TOP, Vane.MIDDLE, Vane.BOTTOM)

fun vaneShort(position: Int) = when (position) {
    Vane.SWING -> "Oscilar"
    Vane.TOP -> "Cima"
    Vane.MIDDLE -> "Meio"
    else -> "Baixo"
}

fun vaneName(position: Int) = when (position) {
    Vane.SWING -> "Oscilando"
    Vane.TOP -> "Fixa para cima"
    Vane.UPPER_MIDDLE -> "Fixa meio-alto"
    Vane.MIDDLE -> "Fixa no meio"
    Vane.LOWER_MIDDLE -> "Fixa meio-baixo"
    Vane.BOTTOM -> "Fixa para baixo"
    else -> "Parada"
}

fun fanName(speed: Int) = when (speed) {
    1 -> "Baixa"
    2 -> "Média-baixa"
    3 -> "Média"
    4 -> "Média-alta"
    5 -> "Alta"
    else -> "Auto"
}
