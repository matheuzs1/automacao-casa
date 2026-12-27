package com.greeac.mobile.gree

enum class AcMode(val code: Int) {
    Auto(0), Cool(1), Dry(2), Fan(3), Heat(4);

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code } ?: Cool
    }
}

/** WdSpd: 0 = auto, 1..5 = low..high. */
object Param {
    const val POWER = "Pow"
    const val MODE = "Mod"
    const val TARGET = "SetTem"
    const val ROOM = "TemSen"
    const val UNIT = "TemUn"
    const val FAN = "WdSpd"
    const val FRESH_AIR = "Air"
    const val XFAN = "Blo"
    const val HEALTH = "Health"
    const val SLEEP = "SwhSlp"
    const val SLEEP_MODE = "SlpMod"
    const val LIGHT = "Lig"
    const val SWING_H = "SwingLfRig"
    const val SWING_V = "SwUpDn"
    const val QUIET = "Quiet"
    const val TURBO = "Tur"
    const val SAVE = "SvSt"
    const val HEAT_COOL = "HeatCoolType"

    val STATUS_COLUMNS = listOf(
        POWER, MODE, TARGET, ROOM, UNIT, FAN, FRESH_AIR, XFAN, HEALTH, SLEEP,
        LIGHT, SWING_H, SWING_V, QUIET, TURBO, SAVE, HEAT_COOL,
    )
}

/** Immutable snapshot of the air conditioner. */
data class AcState(
    val power: Boolean = false,
    val mode: AcMode = AcMode.Cool,
    val target: Int = 24,
    val room: Int? = null,
    val fan: Int = 0,
    val turbo: Boolean = false,
    val quiet: Boolean = false,
    val sleep: Boolean = false,
    val light: Boolean = true,
    val health: Boolean = false,
    val xfan: Boolean = false,
    val save: Boolean = false,
    val swingV: Int = 0,
    val canHeat: Boolean = true,
) {
    val turboAvailable get() = mode == AcMode.Cool || mode == AcMode.Heat
    val targetAvailable get() = mode != AcMode.Fan

    /** Merges device values (status reply or a command) on top of this state. */
    fun merge(v: Map<String, Int>): AcState {
        fun b(k: String, cur: Boolean) = v[k]?.let { it != 0 } ?: cur
        val roomRaw = v[Param.ROOM]
        // Some firmwares report TemSen with a +40 offset.
        val newRoom = if (roomRaw != null && roomRaw != 0) (if (roomRaw >= 40) roomRaw - 40 else roomRaw) else room
        return copy(
            power = b(Param.POWER, power),
            mode = v[Param.MODE]?.let(AcMode::of) ?: mode,
            target = (v[Param.TARGET] ?: target).coerceIn(MIN, MAX),
            room = newRoom,
            fan = v[Param.FAN] ?: fan,
            turbo = b(Param.TURBO, turbo),
            quiet = b(Param.QUIET, quiet),
            sleep = b(Param.SLEEP, sleep),
            light = b(Param.LIGHT, light),
            health = b(Param.HEALTH, health),
            xfan = b(Param.XFAN, xfan),
            save = b(Param.SAVE, save),
            swingV = v[Param.SWING_V] ?: swingV,
            canHeat = b(Param.HEAT_COOL, canHeat),
        )
    }

    companion object {
        const val MIN = 16
        const val MAX = 30
    }
}

/** Vertical louver positions (`SwUpDn`). */
object Vane {
    const val STOP = 0
    const val SWING = 1
    const val TOP = 2
    const val UPPER_MIDDLE = 3
    const val MIDDLE = 4
    const val LOWER_MIDDLE = 5
    const val BOTTOM = 6
}

/** Property sets sent with a "cmd" packet. */
object AcCommand {
    fun power(on: Boolean) = mapOf(Param.POWER to on.i)
    fun target(c: Int) = linkedMapOf(Param.UNIT to 0, Param.TARGET to c.coerceIn(AcState.MIN, AcState.MAX))
    fun mode(m: AcMode): Map<String, Int> =
        if (m == AcMode.Cool || m == AcMode.Heat) mapOf(Param.MODE to m.code) else linkedMapOf(Param.MODE to m.code, Param.TURBO to 0)

    /** Picking a speed cancels turbo and quiet, like the remote. */
    fun fan(speed: Int) = linkedMapOf(Param.FAN to speed, Param.TURBO to 0, Param.QUIET to 0)
    fun turbo(on: Boolean) = if (on) linkedMapOf(Param.TURBO to 1, Param.QUIET to 0) else mapOf(Param.TURBO to 0)
    fun quiet(on: Boolean) = if (on) linkedMapOf(Param.QUIET to 1, Param.TURBO to 0) else mapOf(Param.QUIET to 0)
    fun sleep(on: Boolean) = linkedMapOf(Param.SLEEP to on.i, Param.SLEEP_MODE to on.i)
    fun vane(position: Int) = mapOf(Param.SWING_V to position)
    fun light(on: Boolean) = mapOf(Param.LIGHT to on.i)
    fun health(on: Boolean) = mapOf(Param.HEALTH to on.i)
    fun xfan(on: Boolean) = mapOf(Param.XFAN to on.i)
    fun save(on: Boolean) = mapOf(Param.SAVE to on.i)

    /** Turn on with a given mode and temperature (used by schedules). */
    fun turnOn(mode: AcMode, target: Int) =
        linkedMapOf(Param.POWER to 1, Param.MODE to mode.code, Param.UNIT to 0, Param.TARGET to target.coerceIn(AcState.MIN, AcState.MAX))

    private val Boolean.i get() = if (this) 1 else 0
}
