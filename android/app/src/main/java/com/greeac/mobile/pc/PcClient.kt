package com.greeac.mobile.pc

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Talks to the PcRemote service (src/PcRemote): UDP datagrams sealed with AES-256-GCM.
 *
 * Everything goes out as a broadcast. It finds the PC after an address change, and it does not
 * disturb a sleeping one: packets addressed to the PC itself could wake it. The mouse is the
 * exception: it needs the direct path and only runs while the PC is on.
 */
class PcClient(key: ByteArray, private val mac: ByteArray) {
    private val key = SecretKeySpec(key, "AES")
    private val random = SecureRandom()
    @Volatile private var address: InetAddress? = null

    /** Null when the PC does not answer. */
    suspend fun status(broadcast: InetAddress): JSONObject? = ask(broadcast, JSONObject())

    /** True once the PC confirms. The same ticket is repeated, so the command runs only once. */
    suspend fun command(broadcast: InetAddress, action: String, force: Boolean = false): JSONObject? {
        val ticket = status(broadcast)?.optString("n") ?: return null
        return ask(broadcast, JSONObject().put("do", action).put("n", ticket).put("force", force))?.takeIf { it.optBoolean("ok") }
    }

    /** Starts a mouse session, with a socket aimed straight at the PC. */
    suspend fun openMouse(broadcast: InetAddress): PcMouse.Session? {
        val ticket = status(broadcast)?.optString("n") ?: return null
        ask(broadcast, JSONObject().put("do", "mouse").put("n", ticket))?.takeIf { it.optBoolean("ok") } ?: return null
        val pc = address ?: return null
        val socket = withContext(Dispatchers.IO) { DatagramSocket().apply { connect(pc, PORT) } }
        return PcMouse.Session(ticket.chunked(2).map { it.toInt(16).toByte() }.toByteArray(), this, socket)
    }

    fun sealMouse(body: ByteArray) = seal(body, MOUSE, "PCM1>")
    fun sealKeys(body: ByteArray) = seal(body, KEYS, "PCK1>")

    /** Wake-on-LAN "magic packet": six 0xFF bytes, then the network card's address 16 times. */
    suspend fun wake(broadcast: InetAddress) = withContext(Dispatchers.IO) {
        val packet = ByteArray(6) { 0xFF.toByte() } + ByteArray(16 * mac.size) { mac[it % mac.size] }
        DatagramSocket().use { socket ->
            socket.broadcast = true
            repeat(3) {
                socket.send(DatagramPacket(packet, packet.size, broadcast, WAKE_PORT))
                Thread.sleep(60)
            }
        }
    }

    private suspend fun ask(broadcast: InetAddress, body: JSONObject): JSONObject? = withContext(Dispatchers.IO) {
        val echo = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        val packet = seal(body.put("c", echo).toString().toByteArray(), MAGIC, "PCR1>")
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = WAIT_MS
            val buffer = ByteArray(2048)
            repeat(TRIES) {
                socket.send(DatagramPacket(packet, packet.size, broadcast, PORT))
                try {
                    while (true) {
                        val reply = DatagramPacket(buffer, buffer.size)
                        socket.receive(reply)
                        val json = open(buffer.copyOf(reply.length))
                        if (json?.optString("c") == echo) {
                            address = reply.address
                            return@withContext json
                        }
                    }
                } catch (_: SocketTimeoutException) {
                    // Send again.
                }
            }
            null
        }
    }

    private fun seal(body: ByteArray, magic: ByteArray, context: String): ByteArray {
        val iv = ByteArray(IV).also(random::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        c.updateAAD(context.toByteArray())
        return magic + iv + c.doFinal(body)
    }

    fun open(data: ByteArray): JSONObject? = runCatching {
        require(data.copyOf(MAGIC.size).contentEquals(MAGIC))
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, MAGIC.size, IV))
        c.updateAAD("PCR1<".toByteArray())
        val start = MAGIC.size + IV
        JSONObject(String(c.doFinal(data, start, data.size - start)))
    }.getOrNull()

    private companion object {
        val MAGIC = "PCR1".toByteArray()
        val MOUSE = "PCM1".toByteArray()
        val KEYS = "PCK1".toByteArray()
        const val IV = 12
        const val PORT = 48620
        const val WAKE_PORT = 9
        const val TRIES = 4
        const val WAIT_MS = 400
    }
}
