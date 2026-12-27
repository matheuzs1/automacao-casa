package com.greeac.mobile.cloud

import android.content.Context
import android.util.Log
import com.greeac.mobile.Vault
import com.greeac.mobile.gree.AcState
import com.greeac.mobile.gree.CipherVersion
import com.greeac.mobile.gree.GreeCipher
import com.greeac.mobile.gree.Param
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class CloudException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Gree+ cloud: used only when the phone is not on the home Wi-Fi (5G, other networks).
 * REST (login, device list) + MQTT (status/commands), as the Gree+ app does.
 *
 * The password itself is never stored: only md5(md5(pw)+pw), which is what the login
 * signature needs, encrypted with an Android Keystore key.
 */
object GreeCloud {
    private const val TAG = "GreeCloud"
    private const val APP_ID = "4920681951525131286"
    private const val APP_HASH = "0fa513124aa97781d1f3f40d61ca1a89"
    private const val REST_KEY = "#G\$&^jgfujy6ujxt"
    private const val MQTT_PORT = 1984

    /** Regions to try at login; South America first (Brazil). */
    private val REGIONS = listOf(
        "sagrih.gree.com" to "mqtt-sa.gree.com",
        "nagrih.gree.com" to "mqtt-na.gree.com",
        "eugrih.gree.com" to "mqtt-eu.gree.com",
        "hkgrih.gree.com" to "mqtt-hk.gree.com",
        "ingrih.gree.com" to "mqtt-in.gree.com",
        "augrih.gree.com" to "mqtt-au.gree.com",
        "megrih.gree.com" to "mqtt-me.gree.com",
        "rugrih.gree.com" to "mqtt-ru.gree.com",
        "grih.gree.com" to "mqtt.gree.com",
    )

    private lateinit var prefs: android.content.SharedPreferences
    private val mutex = Mutex()
    private var mqtt: MqttLite? = null
    private var mqttLastUse = 0L

    fun init(context: Context) {
        if (!::prefs.isInitialized) prefs = context.applicationContext.getSharedPreferences("cloud", Context.MODE_PRIVATE)
    }

    val isConfigured get() = ::prefs.isInitialized && prefs.getString("deviceKey", null) != null
    val account: String? get() = if (::prefs.isInitialized) prefs.getString("user", null) else null

    /**
     * Logs in and finds the unit with [mac]. Stores token, device key and the password hash.
     * Throws [CloudException] with a user-facing message on failure.
     */
    suspend fun signIn(user: String, password: String, mac: String?): Unit = withContext(Dispatchers.IO) {
        val h = md5(md5(password) + password)
        var lastError: Exception? = null
        for ((rest, broker) in REGIONS) {
            try {
                val session = login(rest, user, h)
                val dev = findDevice(rest, session, mac)
                prefs.edit()
                    .putString("user", user)
                    .putString("hash", Vault.seal(h))
                    .putString("rest", rest)
                    .putString("broker", broker)
                    .putString("uid", session.first)
                    .putString("token", Vault.seal(session.second))
                    .putString("mac", dev.first)
                    .putString("deviceKey", Vault.seal(dev.second))
                    .apply()
                Log.i(TAG, "signed in via $rest, device ${dev.first}")
                return@withContext
            } catch (e: CloudException) {
                Log.w(TAG, "login via $rest failed: ${e.message}")
                lastError = e
                // Wrong password is the same everywhere: stop early.
                if (e.message?.contains("senha", ignoreCase = true) == true) throw e
            } catch (e: Exception) {
                Log.w(TAG, "login via $rest error", e)
                lastError = e
            }
        }
        throw (lastError as? CloudException) ?: CloudException("Não consegui entrar na conta Gree+", lastError)
    }

    fun signOut() {
        prefs.edit().clear().apply()
        closeMqtt()
    }

    suspend fun status(previous: AcState): AcState {
        val reply = request(JSONObject().put("t", "status").put("cols", JSONArray(Param.STATUS_COLUMNS)))
        if (reply.optString("t") != "dat") throw CloudException("Resposta inesperada da nuvem")
        val cols = reply.getJSONArray("cols")
        val dat = reply.getJSONArray("dat")
        val values = HashMap<String, Int>()
        for (i in 0 until minOf(cols.length(), dat.length())) {
            val v = dat.opt(i)
            if (v is Number) values[cols.getString(i)] = v.toInt()
        }
        return previous.merge(values)
    }

    suspend fun command(values: Map<String, Int>) {
        val reply = request(
            JSONObject().put("t", "cmd").put("opt", JSONArray(values.keys.toList())).put("p", JSONArray(values.values.toList())),
        )
        if (reply.optString("t") != "res" || reply.optInt("r", 200) != 200) throw CloudException("O ar recusou o comando")
    }

    /** One request/response over MQTT. Reconnects (and re-logs in once) when needed. */
    private suspend fun request(inner: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!isConfigured) throw CloudException("Conta Gree+ não conectada")
            for (attempt in 0..1) {
                try {
                    return@withLock exchange(inner)
                } catch (e: Exception) {
                    Log.w(TAG, "cloud request failed (attempt $attempt)", e)
                    closeMqtt()
                    if (attempt == 0 && (e.message?.contains("refused") == true)) refreshToken()
                    if (attempt == 1) throw CloudException("Sem resposta do ar pela internet", e)
                }
            }
            throw CloudException("Sem resposta do ar pela internet")
        }
    }

    private fun exchange(inner: JSONObject): JSONObject {
        val mac = prefs.getString("mac", null)!!
        val uid = prefs.getString("uid", null)!!
        val cipher = GreeCipher(CipherVersion.V1, Vault.open(prefs.getString("deviceKey", null)!!))
        val client = mqtt?.takeIf { it.isConnected && System.currentTimeMillis() - mqttLastUse < 50_000 } ?: run {
            closeMqtt()
            val clientId = "app_" + (1..16).map { "0123456789abcdef".random() }.joinToString("")
            MqttLite(prefs.getString("broker", null)!!, MQTT_PORT, clientId, uid, Vault.open(prefs.getString("token", null)!!)).also {
                it.connect()
                it.subscribe("response/$mac/#", "status/$mac/#")
                mqtt = it
            }
        }

        val (pack, _) = cipher.encrypt(inner.toString())
        val envelope = JSONObject()
            .put("cid", (1_000_000_000L..9_999_999_999L).random().toString())
            .put("i", 0)
            .put("pack", pack)
            .put("t", "pack")
            .put("tcid", mac)
            .put("uid", uid.toLongOrNull() ?: uid)
        client.publish("request/$mac", envelope.toString().toByteArray())
        mqttLastUse = System.currentTimeMillis()

        val deadline = System.currentTimeMillis() + 9000
        val wanted = if (inner.optString("t") == "cmd") "res" else "dat"
        while (System.currentTimeMillis() < deadline) {
            val (topic, payload) = client.receive((deadline - System.currentTimeMillis()).toInt().coerceAtLeast(500))
            val outer = runCatching { JSONObject(String(payload)) }.getOrNull() ?: continue
            val p = outer.optString("pack").ifEmpty { continue }
            val reply = runCatching { JSONObject(cipher.decrypt(p, null)) }.getOrNull() ?: continue
            Log.d(TAG, "<- $topic ${reply.optString("t")}")
            if (reply.optString("t") == wanted) {
                mqttLastUse = System.currentTimeMillis()
                return reply
            }
        }
        throw CloudException("timeout")
    }

    private fun refreshToken() {
        val rest = prefs.getString("rest", null) ?: return
        val user = prefs.getString("user", null) ?: return
        val h = Vault.open(prefs.getString("hash", null) ?: return)
        val (uid, token) = login(rest, user, h)
        prefs.edit().putString("uid", uid).putString("token", Vault.seal(token)).apply()
        Log.i(TAG, "token refreshed")
    }

    fun closeMqtt() {
        mqtt?.close()
        mqtt = null
    }

    // ───────────── REST ─────────────

    private fun login(rest: String, user: String, h: String): Pair<String, String> {
        val t = utcNow()
        val psw = md5(h + t)
        val res = post(rest, "/App/UserLoginV2", linkedMapOf("user" to user, "psw" to psw, "t" to t), listOf("user", "psw", "t"))
        val data = res.optJSONObject("data") ?: res
        val uid = data.opt("uid")?.toString()
        val token = data.optString("token")
        if (uid.isNullOrEmpty() || token.isEmpty()) throw CloudException("Login recusado: ${res.optString("msg")}")
        return uid to token
    }

    /** Returns mac + cloud device key of the unit (matching [mac] when given). */
    private fun findDevice(rest: String, session: Pair<String, String>, mac: String?): Pair<String, String> {
        val (uid, token) = session
        val homes = post(rest, "/App/GetHomes", linkedMapOf("token" to token, "uid" to uid), listOf("token", "uid"))
        val homeArr = homes.optJSONArray("home") ?: homes.optJSONObject("data")?.optJSONArray("home") ?: JSONArray()
        val candidates = mutableListOf<Pair<String, String>>()
        for (i in 0 until homeArr.length()) {
            val homeId = homeArr.getJSONObject(i).get("id").toString()
            val devs = post(rest, "/App/GetDevsInRoomsOfHomeV2", linkedMapOf("token" to token, "homeId" to homeId, "uid" to uid), listOf("token", "uid", "homeId"))
            val rooms = devs.optJSONArray("rooms") ?: devs.optJSONObject("data")?.optJSONArray("rooms") ?: JSONArray()
            for (r in 0 until rooms.length()) {
                val list = rooms.getJSONObject(r).optJSONArray("devs") ?: continue
                for (d in 0 until list.length()) {
                    val dev = list.getJSONObject(d)
                    val m = dev.optString("pmac").ifEmpty { dev.optString("mac") }
                    val key = dev.optString("key")
                    if (m.isNotEmpty() && key.isNotEmpty()) candidates += m to key
                }
            }
        }
        Log.i(TAG, "cloud devices: ${candidates.map { it.first }}")
        return candidates.firstOrNull { mac != null && it.first.startsWith(mac, ignoreCase = true) }
            ?: candidates.firstOrNull()
            ?: throw CloudException("Nenhum ar-condicionado nesta conta Gree+")
    }

    private fun post(host: String, path: String, payload: LinkedHashMap<String, Any>, hashProps: List<String>): JSONObject {
        val t = utcNow()
        val r = System.currentTimeMillis() / 1000
        val body = JSONObject()
            .put("api", JSONObject().put("appId", APP_ID).put("r", r).put("t", t).put("vc", md5("${APP_ID}_${APP_HASH}_${t}_$r")))
            .put("datVc", md5(APP_HASH + "_" + hashProps.joinToString("_") { payload[it].toString() }))
        payload.forEach { (k, v) -> body.put(k, v) }

        val rest = GreeCipher(CipherVersion.V1, REST_KEY)
        val (encrypted, _) = rest.encrypt(body.toString())
        val conn = URL("https://$host$path").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.doOutput = true
            conn.setRequestProperty("Gaen1", "5ac2bdf935bcca70")
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            conn.setRequestProperty("Charset", "utf-8")
            conn.outputStream.use { it.write(encrypted.toByteArray()) }
            if (conn.responseCode != 200) throw CloudException("HTTP ${conn.responseCode} em $host")
            val text = conn.inputStream.bufferedReader().readText()
            val outer = JSONObject(text)
            val res = outer.optString("enRes").takeIf { it.isNotEmpty() }?.let { JSONObject(rest.decrypt(it, null)) } ?: outer
            val code = res.optInt("r", 200)
            if (code != 200) {
                val msg = res.optString("msg")
                throw CloudException(if (code == 402 || msg.contains("password", true)) "E-mail ou senha incorretos" else "Gree+: $msg ($code)")
            }
            return res
        } finally {
            conn.disconnect()
        }
    }

    private fun utcNow(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date())

    private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
