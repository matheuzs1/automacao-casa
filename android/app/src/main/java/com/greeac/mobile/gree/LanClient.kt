package com.greeac.mobile.gree

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

class GreeException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class DeviceInfo(val mac: String, val address: InetAddress, val firmware: String?)

/** Credentials from binding; persisted so later launches skip the bind step. */
data class Binding(val key: String, val cipher: CipherVersion)

/** Gree LAN protocol over UDP port 7000 (same as the Windows app). */
object LanClient {
    const val PORT = 7000

    private fun envelope(mac: String, cipher: GreeCipher, payload: JSONObject, i: Int): ByteArray {
        val (pack, tag) = cipher.encrypt(payload.toString())
        val outer = JSONObject()
            .put("cid", "app").put("i", i).put("t", "pack").put("uid", 0).put("tcid", mac).put("pack", pack)
        if (tag != null) outer.put("tag", tag)
        return outer.toString().toByteArray()
    }

    private fun open(outer: JSONObject, cipher: GreeCipher): JSONObject =
        JSONObject(cipher.decrypt(outer.getString("pack"), outer.optString("tag").ifEmpty { null }))

    /** One encrypted request/response round trip. */
    suspend fun request(
        address: InetAddress,
        mac: String,
        cipher: GreeCipher,
        payload: JSONObject,
        i: Int = 0,
        timeoutMs: Int = 1200,
    ): JSONObject = withContext(Dispatchers.IO) {
        DatagramSocket().use { socket ->
            socket.soTimeout = timeoutMs
            val data = envelope(mac, cipher, payload, i)
            socket.send(DatagramPacket(data, data.size, address, PORT))
            val buffer = ByteArray(8192)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (true) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (e: SocketTimeoutException) {
                    throw GreeException("Sem resposta de ${address.hostAddress}", e)
                }
                if (packet.address != address) {
                    if (System.currentTimeMillis() > deadline) throw GreeException("Sem resposta")
                    continue
                }
                val outer = JSONObject(String(packet.data, 0, packet.length))
                if (outer.optString("t") != "pack") continue
                return@withContext try {
                    open(outer, cipher)
                } catch (e: Exception) {
                    throw GreeException("Chave inválida", e)
                }
            }
            @Suppress("UNREACHABLE_CODE")
            throw GreeException("unreachable")
        }
    }

    /** Asks for the device key. Tries the likely cipher first, then the other. */
    suspend fun bind(device: DeviceInfo): Binding {
        val oldFirmware = device.firmware?.trimStart('V', 'v')?.startsWith("1") == true
        val order = if (oldFirmware) listOf(CipherVersion.V1, CipherVersion.V2) else listOf(CipherVersion.V2, CipherVersion.V1)
        var last: Exception? = null
        for (v in order) {
            try {
                val payload = JSONObject().put("cid", device.mac).put("mac", device.mac).put("t", "bind").put("uid", 0)
                val reply = request(device.address, device.mac, GreeCipher(v), payload, i = 1)
                val key = reply.optString("key")
                if (reply.optString("t") == "bindok" && key.isNotEmpty()) return Binding(key, v)
            } catch (e: Exception) {
                last = e
            }
        }
        throw GreeException("O ar recusou o pareamento", last)
    }

    suspend fun status(device: DeviceInfo, binding: Binding, previous: AcState): AcState {
        val payload = JSONObject()
            .put("cols", JSONArray(Param.STATUS_COLUMNS))
            .put("mac", device.mac)
            .put("t", "status")
        val reply = request(device.address, device.mac, GreeCipher(binding.cipher, binding.key), payload)
        if (reply.optString("t") != "dat") throw GreeException("Resposta inesperada")
        val cols = reply.getJSONArray("cols")
        val dat = reply.getJSONArray("dat")
        val values = HashMap<String, Int>()
        for (i in 0 until minOf(cols.length(), dat.length())) {
            val v = dat.opt(i)
            if (v is Number) values[cols.getString(i)] = v.toInt()
        }
        return previous.merge(values)
    }

    suspend fun command(device: DeviceInfo, binding: Binding, values: Map<String, Int>) {
        val payload = JSONObject()
            .put("opt", JSONArray(values.keys.toList()))
            .put("p", JSONArray(values.values.toList()))
            .put("t", "cmd")
        val reply = request(device.address, device.mac, GreeCipher(binding.cipher, binding.key), payload)
        if (reply.optString("t") != "res" || reply.optInt("r") != 200) throw GreeException("Comando recusado")
    }

    /**
     * Broadcasts a scan and also sweeps the local /24 host by host (some routers drop
     * broadcast replies). Returns every Gree unit that answered within [timeoutMs].
     */
    suspend fun scan(local: InetAddress?, prefix: Int, timeoutMs: Int = 2500): List<DeviceInfo> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, DeviceInfo>()
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = 250
            val msg = "{\"t\":\"scan\"}".toByteArray()
            fun send(addr: InetAddress) = runCatching { socket.send(DatagramPacket(msg, msg.size, addr, PORT)) }

            send(InetAddress.getByName("255.255.255.255"))
            if (local != null && prefix in 22..30) {
                val a = local.address.fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xff) }
                val mask = (0xffffffffL shl (32 - prefix)) and 0xffffffffL
                val net = a and mask
                val bcast = net or (mask.inv() and 0xffffffffL)
                send(toAddress(bcast))
                for (h in (net + 1) until bcast) if (h != a) send(toAddress(h))
            }

            val buffer = ByteArray(4096)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                runCatching {
                    val outer = JSONObject(String(packet.data, 0, packet.length))
                    val v = if (outer.has("tag")) CipherVersion.V2 else CipherVersion.V1
                    val pack = open(outer, GreeCipher(v))
                    if (pack.optString("t") == "dev") {
                        val mac = pack.optString("mac").ifEmpty { outer.optString("cid") }
                        if (mac.isNotEmpty()) found[mac] = DeviceInfo(mac, packet.address, pack.optString("ver").ifEmpty { null })
                    }
                }
            }
        }
        found.values.toList()
    }

    private fun toAddress(v: Long) = InetAddress.getByAddress(
        byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte()),
    )
}
