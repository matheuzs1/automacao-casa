package com.greeac.mobile.lamp

import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.service.quicksettings.TileService
import com.greeac.mobile.Vault
import com.greeac.mobile.tile.LampTileService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress

/** What the lamp is showing. [rgb] matters in color mode, [kelvin] in white mode. */
data class LampState(
    val on: Boolean = false,
    val brightness: Int = 100,
    val kelvin: Int = 4000,
    val rgb: Int = 0xFF7A2F,
    val colorMode: Boolean = false,
) {
    companion object {
        const val MIN_KELVIN = 1700
        const val MAX_KELVIN = 6500
    }
}

enum class LampLink { NotSetUp, Connecting, Online, Offline }

/**
 * The Xiaomi bulb (yeelink.light.color5), reached only on the home Wi-Fi. Same contract as
 * the AC repository: cached state for an instant panel, optimistic changes, rollback on failure.
 */
object LampRepository {
    /**
     * This bulb publishes a MIoT spec but stays silent to get_properties/set_properties on the
     * LAN. It only speaks the older Yeelight commands below.
     */
    private val PROPS = listOf("power", "bright", "ct", "rgb", "color_mode")
    private const val COLOR_MODE_WHITE = "2"
    private const val FADE_MS = 300
    private const val SETTLE_MS = 1500L

    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences
    private val mutex = Mutex()
    private var client: MiioClient? = null
    private var address: InetAddress? = null
    private var did = ""
    @Volatile private var lastCommandAt = 0L

    private val _state = MutableStateFlow(LampState())
    val state: StateFlow<LampState> = _state.asStateFlow()
    private val _link = MutableStateFlow(LampLink.NotSetUp)
    val link: StateFlow<LampLink> = _link.asStateFlow()

    fun init(context: Context) {
        if (!::app.isInitialized) {
            app = context.applicationContext
            prefs = app.getSharedPreferences("lamp", Context.MODE_PRIVATE)
            loadState()
        }
        importSetup()
        if (client == null) loadDevice()
    }

    /**
     * tools/lamp_token.py drops the lamp's key in a private file. Move it into the
     * Keystore-backed vault and delete the file.
     */
    private fun importSetup() {
        val file = File(app.filesDir, "lamp_setup.json")
        if (!file.exists()) return
        runCatching {
            val o = JSONObject(file.readText())
            prefs.edit()
                .putString("ip", o.getString("ip"))
                .putString("did", o.getString("did"))
                .putString("token", Vault.seal(o.getString("token")))
                .commit()
            client = null
        }
        file.delete()
    }

    private fun loadDevice() {
        val token = prefs.getString("token", null) ?: return
        runCatching {
            client = MiioClient(Vault.open(token).chunked(2).map { it.toInt(16).toByte() }.toByteArray())
            address = InetAddress.getByName(prefs.getString("ip", null))
            did = prefs.getString("did", "")!!
            _link.value = LampLink.Connecting
        }
    }

    suspend fun refresh(): Boolean = mutex.withLock {
        val started = System.currentTimeMillis()
        val r = reach { c, a -> c.call(a, "get_prop", JSONArray(PROPS)) as JSONArray } ?: return false
        val old = _state.value
        val s = LampState(
            on = r.optString(0) == "on",
            brightness = r.optString(1).toIntOrNull()?.coerceIn(1, 100) ?: old.brightness,
            kelvin = r.optString(2).toIntOrNull()?.coerceIn(LampState.MIN_KELVIN, LampState.MAX_KELVIN) ?: old.kelvin,
            rgb = r.optString(3).toIntOrNull()?.takeIf { it > 0 } ?: old.rgb,
            colorMode = r.optString(4) != COLOR_MODE_WHITE,
        )
        // A change made while this reading was in flight wins.
        if (started > lastCommandAt + SETTLE_MS) setState(s)
        true
    }

    private class Command(val method: String, val value: Any)

    private fun turn(on: Boolean) = Command("set_power", if (on) "on" else "off")
    private fun bright(percent: Int) = Command("set_bright", percent.coerceIn(1, 100))
    private fun tone(kelvin: Int) = Command("set_ct_abx", kelvin.coerceIn(LampState.MIN_KELVIN, LampState.MAX_KELVIN))

    suspend fun power(on: Boolean) = apply(_state.value.copy(on = on), turn(on))

    /** Changing how the lamp looks also turns it on, as people expect. */
    suspend fun brightness(percent: Int) = apply(_state.value.copy(on = true, brightness = percent), bright(percent))

    suspend fun white(kelvin: Int) = apply(_state.value.copy(on = true, kelvin = kelvin, colorMode = false), tone(kelvin))

    suspend fun color(rgb: Int) = apply(_state.value.copy(on = true, rgb = rgb, colorMode = true), Command("set_rgb", rgb.coerceIn(1, 0xFFFFFF)))

    /** White light at a given tone and strength. */
    suspend fun scene(kelvin: Int, percent: Int) =
        apply(_state.value.copy(on = true, kelvin = kelvin, brightness = percent, colorMode = false), tone(kelvin), bright(percent))

    private suspend fun apply(next: LampState, vararg commands: Command): Boolean {
        val before = _state.value
        // The bulb rejects everything but set_power while off.
        val all = if (!before.on && commands[0].method != "set_power") listOf(turn(true), *commands) else commands.toList()
        lastCommandAt = System.currentTimeMillis()
        setState(next)
        val ok = mutex.withLock {
            all.all { cmd ->
                val params = JSONArray().put(cmd.value).put("smooth").put(FADE_MS)
                reach { c, a -> c.call(a, cmd.method, params) as JSONArray }?.optString(0) == "ok"
            }
        }
        lastCommandAt = System.currentTimeMillis()
        // Only undo our own change, not a newer one.
        if (!ok && _state.value == next) setState(before)
        return ok
    }

    private suspend fun <T> reach(block: suspend (MiioClient, InetAddress) -> T): T? {
        val c = client ?: return null
        val local = wifiAddress()
        if (local == null) {
            _link.value = LampLink.Offline
            return null
        }
        for (attempt in 0..1) {
            try {
                if (attempt == 1) {
                    val found = MiioClient.find(did.toLong(), local) ?: break
                    address = found
                    prefs.edit().putString("ip", found.hostAddress).apply()
                }
                val result = block(c, address!!)
                _link.value = LampLink.Online
                return result
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Lamp", "attempt $attempt failed: $e")
            }
        }
        _link.value = LampLink.Offline
        return null
    }

    private fun wifiAddress(): InetAddress? {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return null
        val net = cm.activeNetwork ?: return null
        if (cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) return null
        return cm.getLinkProperties(net)?.linkAddresses?.firstOrNull { it.address is Inet4Address }?.address
    }

    private fun setState(s: LampState) {
        if (s == _state.value) return
        _state.value = s
        prefs.edit().putString(
            "state",
            JSONObject().put("on", s.on).put("b", s.brightness).put("k", s.kelvin).put("rgb", s.rgb).put("color", s.colorMode).toString(),
        ).apply()
        TileService.requestListeningState(app, ComponentName(app, LampTileService::class.java))
    }

    private fun loadState() {
        runCatching {
            val o = JSONObject(prefs.getString("state", null) ?: return)
            _state.value = LampState(o.getBoolean("on"), o.getInt("b"), o.getInt("k"), o.getInt("rgb"), o.getBoolean("color"))
        }
    }
}
