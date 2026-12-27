package com.greeac.mobile.pc

import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.service.quicksettings.TileService
import com.greeac.mobile.Vault
import com.greeac.mobile.tile.PcTileService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress

enum class PcPhase {
    NotSetUp, Away, Checking, Off, Asleep, Waking, On,

    /** The PC is about to shut down; it can still be called off. */
    Countdown,
    ShuttingDown, FallingAsleep;

    val down get() = this == Off || this == Asleep
    val busy get() = this == Waking || this == Countdown || this == ShuttingDown || this == FallingAsleep
}

enum class PcProblem {
    /** Someone pressed Cancel on the PC. */
    Refused,

    /** A program with unsaved work, or a locked screen, is holding the shutdown back. */
    Blocked,
    NoWake, NoReply, SleepFailed,
}

/** [deadline] is on the elapsedRealtime clock and only set during the countdown. */
data class PcState(val phase: PcPhase, val deadline: Long = 0, val problem: PcProblem? = null)

/** The desktop PC, on the home network only: Wake-on-LAN to turn on, the PcRemote service for the rest. */
object PcRepository {
    private const val WAKE_LIMIT_MS = 120_000L

    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences
    private val mutex = Mutex()
    private var client: PcClient? = null
    private var phaseSince = 0L

    private val _state = MutableStateFlow(PcState(PcPhase.NotSetUp))
    val state: StateFlow<PcState> = _state.asStateFlow()

    fun init(context: Context) {
        if (!::app.isInitialized) {
            app = context.applicationContext
            prefs = app.getSharedPreferences("pc", Context.MODE_PRIVATE)
        }
        importSetup()
        if (client == null) load()
    }

    /** tools/install-pc-remote.ps1 drops the key in a private file; move it into the vault. */
    private fun importSetup() {
        val file = File(app.filesDir, "pc_setup.json")
        if (!file.exists()) return
        runCatching {
            val o = JSONObject(file.readText())
            prefs.edit().putString("mac", o.getString("mac")).putString("key", Vault.seal(o.getString("key"))).commit()
            client = null
        }
        file.delete()
    }

    private fun load() {
        val key = prefs.getString("key", null) ?: return
        runCatching {
            client = PcClient(hex(Vault.open(key)), hex(prefs.getString("mac", null)!!))
            _state.value = PcState(PcPhase.Checking)
        }
    }

    private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    suspend fun refresh(): Unit = mutex.withLock {
        val c = client ?: return
        val net = broadcast() ?: return set(PcState(PcPhase.Away))
        val reply = guarded { c.status(net) }
        if (reply == null) silent(c, net) else answered(c, net, reply)
    }

    suspend fun wake() = mutex.withLock {
        val c = client ?: return@withLock
        val net = broadcast() ?: return@withLock set(PcState(PcPhase.Away))
        set(PcState(PcPhase.Waking))
        guarded { c.wake(net) }
    }

    suspend fun shutdown(force: Boolean = false) = send("shutdown", force)
    suspend fun cancel() = send("cancel")
    suspend fun sleep() = send("sleep")

    suspend fun openMouse(): PcMouse.Session? = mutex.withLock {
        val c = client ?: return@withLock null
        val net = broadcast() ?: return@withLock null
        guarded { c.openMouse(net) }
    }

    /** How far the pointer goes for the same stroke: an index into the panel's options. */
    var mouseSpeed: Int
        get() = prefs.getInt("mouseSpeed", 1)
        set(value) = prefs.edit().putInt("mouseSpeed", value).apply()

    private suspend fun send(action: String, force: Boolean = false) = mutex.withLock {
        val c = client ?: return@withLock
        val net = broadcast() ?: return@withLock set(PcState(PcPhase.Away))
        val reply = guarded { c.command(net, action, force) }
        when {
            reply == null -> set(_state.value.copy(problem = PcProblem.NoReply))
            action == "sleep" -> set(PcState(PcPhase.FallingAsleep))
            action == "shutdown" && reply.isNull("left") -> set(PcState(PcPhase.ShuttingDown))
            else -> answered(c, net, reply)
        }
    }

    private suspend fun answered(c: PcClient, net: InetAddress, reply: JSONObject) {
        val now = SystemClock.elapsedRealtime()
        val before = _state.value
        val failure = reply.optString("problem").takeUnless { reply.isNull("problem") }
        val problem = when {
            failure == null -> null
            failure == "refused" -> PcProblem.Refused
            before.phase == PcPhase.FallingAsleep -> PcProblem.SleepFailed
            else -> PcProblem.Blocked
        }
        when {
            !reply.isNull("left") -> {
                val deadline = now + reply.getInt("left") * 1000L
                // Keep the running deadline, so the number on screen never jumps back.
                set(PcState(PcPhase.Countdown, if (before.phase == PcPhase.Countdown) minOf(before.deadline, deadline) else deadline))
            }
            problem != null -> set(PcState(PcPhase.On, problem = problem))
            reply.optBoolean("stopping") -> set(PcState(PcPhase.ShuttingDown))
            (before.phase == PcPhase.FallingAsleep || before.phase == PcPhase.ShuttingDown) && now - phaseSince < 8_000 -> Unit
            else -> {
                // Woken from the network with nobody at the keyboard, Windows sleeps again in two minutes.
                if (before.phase == PcPhase.Waking) guarded { c.command(net, "awake") }
                set(PcState(PcPhase.On))
            }
        }
    }

    private suspend fun silent(c: PcClient, net: InetAddress) {
        val before = _state.value
        val since = SystemClock.elapsedRealtime() - phaseSince
        when (before.phase) {
            PcPhase.Waking -> if (since < WAKE_LIMIT_MS) guarded { c.wake(net) } else set(PcState(remembered(), problem = PcProblem.NoWake))
            PcPhase.FallingAsleep -> { remember(PcPhase.Asleep); set(PcState(PcPhase.Asleep)) }
            PcPhase.ShuttingDown, PcPhase.Countdown -> { remember(PcPhase.Off); set(PcState(PcPhase.Off)) }
            PcPhase.Off, PcPhase.Asleep -> Unit
            else -> set(PcState(remembered()))
        }
    }

    /** Off and asleep look the same from outside; only what we last asked for tells them apart. */
    private fun remembered() = if (prefs.getBoolean("asleep", false)) PcPhase.Asleep else PcPhase.Off

    private fun remember(phase: PcPhase) = prefs.edit().putBoolean("asleep", phase == PcPhase.Asleep).apply()

    private suspend fun <T> guarded(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("Pc", "failed: $e")
        null
    }

    /** The Wi-Fi network's broadcast address, or null away from Wi-Fi. */
    private fun broadcast(): InetAddress? {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return null
        val net = cm.activeNetwork ?: return null
        if (cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) return null
        val link = cm.getLinkProperties(net)?.linkAddresses?.firstOrNull { it.address is Inet4Address } ?: return null
        val bytes = link.address.address
        for (bit in link.prefixLength until 32) bytes[bit / 8] = (bytes[bit / 8].toInt() or (0x80 ushr (bit % 8))).toByte()
        return InetAddress.getByAddress(bytes)
    }

    private fun set(next: PcState) {
        val before = _state.value
        if (next == before) return
        if (next.phase != before.phase) phaseSince = SystemClock.elapsedRealtime()
        if (next.phase == PcPhase.On) remember(PcPhase.On)
        _state.value = next
        if (next.phase != before.phase) TileService.requestListeningState(app, ComponentName(app, PcTileService::class.java))
    }
}
