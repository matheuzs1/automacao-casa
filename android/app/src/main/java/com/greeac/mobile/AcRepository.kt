package com.greeac.mobile

import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.service.quicksettings.TileService
import com.greeac.mobile.cloud.GreeCloud
import com.greeac.mobile.gree.AcMode
import com.greeac.mobile.gree.AcState
import com.greeac.mobile.gree.Binding
import com.greeac.mobile.gree.CipherVersion
import com.greeac.mobile.gree.DeviceInfo
import com.greeac.mobile.gree.LanClient
import com.greeac.mobile.tile.AcTileService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress

/** How the app currently reaches the unit. */
enum class Link { Searching, Local, Remote, Offline }

/**
 * Single source of truth for the air conditioner, shared by the panel, the Quick
 * Settings tile, Device Controls and schedules. Talks to the unit directly on the
 * home Wi-Fi; the last known state is cached so every surface opens instantly.
 */
object AcRepository {
    private const val SETTLE_MS = 1800L

    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences
    private val mutex = Mutex()

    private val _state = MutableStateFlow(AcState())
    val state: StateFlow<AcState> = _state.asStateFlow()

    private val _link = MutableStateFlow(Link.Searching)
    val link: StateFlow<Link> = _link.asStateFlow()

    @Volatile private var lastCommandAt = 0L
    private var device: DeviceInfo? = null
    private var binding: Binding? = null

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        prefs = app.getSharedPreferences("ac", Context.MODE_PRIVATE)
        GreeCloud.init(app)
        loadDevice()
        loadCachedState()
    }

    /** Reads the unit's state. Returns false when it cannot be reached. */
    suspend fun refresh(): Boolean = mutex.withLock {
        val started = System.currentTimeMillis()
        val result = reach(
            lan = { d, b -> LanClient.status(d, b, _state.value) },
            cloud = { GreeCloud.status(_state.value) },
        )
        if (result != null) {
            // A command sent while this poll was in flight wins over the stale reading.
            if (started > lastCommandAt + SETTLE_MS) setState(result)
            true
        } else {
            false
        }
    }

    /** Applies [changes] at once (optimistic), sends them, and rolls back if the unit does not confirm. */
    suspend fun send(changes: Map<String, Int>): Boolean {
        val before = _state.value
        lastCommandAt = System.currentTimeMillis()
        setState(before.merge(changes))
        val ok = mutex.withLock {
            reach(lan = { d, b -> LanClient.command(d, b, changes) }, cloud = { GreeCloud.command(changes) }) != null
        }
        if (ok) lastCommandAt = System.currentTimeMillis() else setState(before)
        return ok
    }

    /**
     * Reaches the unit the fastest way: directly on the home Wi-Fi, otherwise through the
     * Gree+ cloud (5G, other networks). Never rescans the LAN on a foreign network.
     */
    private suspend fun <T> reach(lan: suspend (DeviceInfo, Binding) -> T, cloud: suspend () -> T): T? {
        val network = localNetwork()
        if (network != null) {
            val home = isHomeNetwork(network) || device == null
            for (attempt in 0..(if (home) 1 else 0)) {
                val pair = try {
                    connect(rescan = attempt == 1, network)
                } catch (_: Exception) {
                    null
                } ?: continue
                try {
                    val result = lan(pair.first, pair.second)
                    _link.value = Link.Local
                    rememberHome(network)
                    return result
                } catch (e: Exception) {
                    if (e.message == "Chave inválida") binding = null
                }
            }
        }

        if (GreeCloud.isConfigured) {
            try {
                val result = cloud()
                _link.value = Link.Remote
                return result
            } catch (e: Exception) {
                android.util.Log.w("AcRepository", "cloud failed", e)
            }
        }

        _link.value = Link.Offline
        return null
    }

    /** The home network is identified by its default gateway + subnet, saved on LAN success. */
    private fun isHomeNetwork(network: Network): Boolean {
        val saved = prefs.getString("home", null) ?: return true
        return saved == network.id
    }

    private fun rememberHome(network: Network) {
        if (prefs.getString("home", null) != network.id) prefs.edit().putString("home", network.id).apply()
    }

    private data class Network(val address: InetAddress, val prefix: Int, val id: String)

    private suspend fun connect(rescan: Boolean, network: Network): Pair<DeviceInfo, Binding>? {
        var d = device
        var b = binding
        if (d == null || rescan) {
            if (d == null) _link.value = Link.Searching
            val found = LanClient.scan(network.address, network.prefix)
            val match = found.firstOrNull { it.mac == d?.mac } ?: found.firstOrNull() ?: return null
            if (match.mac != d?.mac) b = null
            d = match
        }
        if (b == null) b = LanClient.bind(d)
        device = d
        binding = b
        saveDevice()
        return d to b
    }

    /** Our IPv4 address, prefix and network identity on Wi-Fi, or null when not on Wi-Fi. */
    private fun localNetwork(): Network? {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return null
        val net = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(net) ?: return null
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return null
        val link = cm.getLinkProperties(net) ?: return null
        val v4 = link.linkAddresses.firstOrNull { it.address is Inet4Address } ?: return null
        val gateway = link.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress ?: "?"
        return Network(v4.address, v4.prefixLength, "$gateway/${v4.prefixLength}|${link.dhcpServerAddress?.hostAddress}")
    }

    /** Device MAC (for matching the unit in the Gree+ account). */
    val deviceMac: String? get() = device?.mac

    private fun setState(s: AcState) {
        if (s == _state.value) return
        _state.value = s
        saveCachedState(s)
        // Keep the Quick Settings tile in sync with changes made anywhere.
        TileService.requestListeningState(app, ComponentName(app, AcTileService::class.java))
    }

    private fun loadDevice() {
        val mac = prefs.getString("mac", null) ?: return
        val ip = prefs.getString("ip", null) ?: return
        device = DeviceInfo(mac, InetAddress.getByName(ip), prefs.getString("fw", null))
        val key = prefs.getString("key", null)
        if (key != null) binding = Binding(key, CipherVersion.valueOf(prefs.getString("cipher", "V2")!!))
    }

    private fun saveDevice() {
        val d = device ?: return
        prefs.edit()
            .putString("mac", d.mac)
            .putString("ip", d.address.hostAddress)
            .putString("fw", d.firmware)
            .putString("key", binding?.key)
            .putString("cipher", binding?.cipher?.name)
            .apply()
    }

    private fun loadCachedState() {
        val json = prefs.getString("state", null) ?: return
        runCatching {
            val o = JSONObject(json)
            _state.value = AcState(
                power = o.optBoolean("power"),
                mode = AcMode.of(o.optInt("mode", 1)),
                target = o.optInt("target", 24),
                room = if (o.has("room")) o.getInt("room") else null,
                fan = o.optInt("fan"),
                turbo = o.optBoolean("turbo"),
                quiet = o.optBoolean("quiet"),
                sleep = o.optBoolean("sleep"),
                light = o.optBoolean("light", true),
                health = o.optBoolean("health"),
                xfan = o.optBoolean("xfan"),
                save = o.optBoolean("save"),
                swingV = o.optInt("swingV"),
                canHeat = o.optBoolean("canHeat", true),
            )
        }
    }

    private fun saveCachedState(s: AcState) {
        val o = JSONObject()
            .put("power", s.power).put("mode", s.mode.code).put("target", s.target).put("fan", s.fan)
            .put("turbo", s.turbo).put("quiet", s.quiet).put("sleep", s.sleep).put("light", s.light)
            .put("health", s.health).put("xfan", s.xfan).put("save", s.save).put("swingV", s.swingV)
            .put("canHeat", s.canHeat)
        s.room?.let { o.put("room", it) }
        prefs.edit().putString("state", o.toString()).apply()
    }
}
