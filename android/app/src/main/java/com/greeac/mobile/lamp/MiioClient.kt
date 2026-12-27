package com.greeac.mobile.lamp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class LampException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Device id and clock from the miIO hello; needed to address and stamp the next request. */
private class Hello(val id: ByteArray, val stamp: Int)

/**
 * Xiaomi's local protocol (miIO): UDP 54321, AES-128-CBC with key and IV derived from the
 * device token. One request at a time; callers serialize.
 */
class MiioClient(private val token: ByteArray) {
    private val key = md5(token)
    private val spec = SecretKeySpec(key, "AES")
    private val ivSpec = IvParameterSpec(md5(key + token))

    suspend fun call(address: InetAddress, method: String, params: Any): Any = withContext(Dispatchers.IO) {
        var last: Exception? = null
        // UDP gets lost now and then, so try a few times. Setting a value twice is harmless.
        repeat(3) {
            try {
                return@withContext exchange(address, method, params)
            } catch (e: LampException) {
                throw e
            } catch (e: Exception) {
                last = e
            }
        }
        throw LampException("no answer", last)
    }

    private fun exchange(address: InetAddress, method: String, params: Any): Any = DatagramSocket().use { socket ->
        socket.soTimeout = 900
        val hello = hello(socket, address)
        val id = nextId.getAndUpdate { if (it >= 9999) 1 else it + 1 }
        val json = JSONObject().put("id", id).put("method", method).put("params", params).toString()
        val body = cipher(Cipher.ENCRYPT_MODE).doFinal(json.toByteArray() + 0)

        val head = ByteBuffer.allocate(16).putShort(0x2131).putShort((32 + body.size).toShort()).putInt(0)
            .put(hello.id).putInt(hello.stamp + 1).array()
        val packet = head + md5(head + token + body) + body
        socket.send(DatagramPacket(packet, packet.size, address, PORT))

        while (true) {
            val reply = receive(socket)
            if (reply.size <= 32) continue
            val plain = cipher(Cipher.DECRYPT_MODE).doFinal(reply, 32, reply.size - 32)
            val answer = JSONObject(String(plain).trimEnd('\u0000'))
            if (answer.optInt("id") != id) continue // late reply to an earlier request
            answer.optJSONObject("error")?.let { throw LampException(it.toString()) }
            return answer.get("result")
        }
        @Suppress("UNREACHABLE_CODE")
        throw LampException("unreachable")
    }

    private fun cipher(mode: Int) = Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(mode, spec, ivSpec) }

    companion object {
        const val PORT = 54321
        // The device ignores an id it has just seen, so a fresh process must not restart at 1.
        private val nextId = AtomicInteger((System.currentTimeMillis() % 9000).toInt() + 1)
        private val HELLO = byteArrayOf(0x21, 0x31, 0x00, 0x20) + ByteArray(28) { -1 }

        private fun md5(data: ByteArray) = MessageDigest.getInstance("MD5").digest(data)

        private fun receive(socket: DatagramSocket): ByteArray {
            val packet = DatagramPacket(ByteArray(4096), 4096)
            socket.receive(packet)
            return packet.data.copyOf(packet.length)
        }

        private fun hello(socket: DatagramSocket, address: InetAddress): Hello {
            socket.send(DatagramPacket(HELLO, HELLO.size, address, PORT))
            return parse(receive(socket))
        }

        private fun parse(data: ByteArray): Hello {
            val b = ByteBuffer.wrap(data)
            return Hello(data.copyOfRange(8, 12), b.getInt(12))
        }

        /** Asks the subnet for the device with numeric id [did]; used when its address changed. */
        suspend fun find(did: Long, local: InetAddress): InetAddress? = withContext(Dispatchers.IO) {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 300
                val net = local.address
                fun send(host: Int) = runCatching {
                    val target = InetAddress.getByAddress(byteArrayOf(net[0], net[1], net[2], host.toByte()))
                    socket.send(DatagramPacket(HELLO, HELLO.size, target, PORT))
                }
                send(255)
                for (host in 1..254) send(host)
                val deadline = System.currentTimeMillis() + 2000
                while (System.currentTimeMillis() < deadline) {
                    val packet = DatagramPacket(ByteArray(1024), 1024)
                    try {
                        socket.receive(packet)
                    } catch (_: java.net.SocketTimeoutException) {
                        continue
                    }
                    if (packet.length < 32) continue
                    val id = ByteBuffer.wrap(packet.data).getInt(8).toLong() and 0xffffffffL
                    if (id == did) return@withContext packet.address
                }
                null
            }
        }
    }
}
