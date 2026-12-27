package com.greeac.mobile.cloud

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Minimal MQTT 3.1.1 client over TLS: CONNECT, SUBSCRIBE (QoS 1), PUBLISH (QoS 0/1),
 * PUBACK and PINGREQ. Enough for Gree's request/response topics, no dependencies.
 * Blocking API: call from Dispatchers.IO.
 */
class MqttLite(
    private val host: String,
    private val port: Int,
    private val clientId: String,
    private val username: String,
    private val password: String,
) {
    private var socket: SSLSocket? = null
    private var input: DataInputStream? = null
    private var output: OutputStream? = null
    private var nextId = 1

    val isConnected get() = socket?.isConnected == true && socket?.isClosed == false

    fun connect(timeoutMs: Int = 8000) {
        val s = (tlsContext().socketFactory.createSocket() as SSLSocket)
        s.connect(InetSocketAddress(host, port), timeoutMs)
        s.soTimeout = timeoutMs
        s.startHandshake()
        socket = s
        input = DataInputStream(s.inputStream.buffered())
        output = s.outputStream

        val body = ByteArrayOutputStream().apply {
            writeUtf("MQTT")
            write(4) // protocol level 3.1.1
            write(0xC2) // username + password + clean session
            write(0); write(60) // keep alive 60 s
            writeUtf(clientId)
            writeUtf(username)
            writeUtf(password)
        }
        send(0x10, body.toByteArray())
        val (type, payload) = read()
        if (type shr 4 != 2) throw IOException("Expected CONNACK, got $type")
        val code = payload.getOrNull(1)?.toInt() ?: -1
        if (code != 0) throw IOException("MQTT connection refused (code $code)")
    }

    fun subscribe(vararg topics: String) {
        val id = nextId++
        val body = ByteArrayOutputStream().apply {
            write(id shr 8); write(id and 0xff)
            topics.forEach { writeUtf(it); write(1) }
        }
        send(0x82, body.toByteArray())
        // Wait for SUBACK, ignoring anything else that arrives first.
        while (true) {
            val (type, _) = read()
            if (type shr 4 == 9) return
        }
    }

    fun publish(topic: String, message: ByteArray, qos: Int = 1) {
        val body = ByteArrayOutputStream().apply {
            writeUtf(topic)
            if (qos > 0) {
                val id = nextId++
                write(id shr 8); write(id and 0xff)
            }
            write(message)
        }
        send(0x30 or (qos shl 1), body.toByteArray())
    }

    /** Reads until a PUBLISH arrives (answering PUBACKs/pings on the way). Returns topic + payload. */
    fun receive(timeoutMs: Int): Pair<String, ByteArray> {
        socket?.soTimeout = timeoutMs
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val (type, body) = read()
            when (type shr 4) {
                3 -> {
                    val qos = (type shr 1) and 3
                    val len = ((body[0].toInt() and 0xff) shl 8) or (body[1].toInt() and 0xff)
                    val topic = String(body, 2, len)
                    var pos = 2 + len
                    if (qos > 0) {
                        val id = ((body[pos].toInt() and 0xff) shl 8) or (body[pos + 1].toInt() and 0xff)
                        pos += 2
                        send(0x40, byteArrayOf((id shr 8).toByte(), id.toByte()))
                    }
                    return topic to body.copyOfRange(pos, body.size)
                }
                13 -> Unit // PINGRESP
                else -> Unit // PUBACK etc.
            }
        }
        throw IOException("MQTT receive timeout")
    }

    fun ping() = send(0xC0, ByteArray(0))

    fun close() {
        runCatching { send(0xE0, ByteArray(0)) }
        runCatching { socket?.close() }
        socket = null
    }

    private fun send(header: Int, body: ByteArray) {
        val out = output ?: throw IOException("Not connected")
        val packet = ByteArrayOutputStream()
        packet.write(header)
        var len = body.size
        do {
            var b = len % 128
            len /= 128
            if (len > 0) b = b or 0x80
            packet.write(b)
        } while (len > 0)
        packet.write(body)
        synchronized(out) {
            out.write(packet.toByteArray())
            out.flush()
        }
    }

    private fun read(): Pair<Int, ByteArray> {
        val inp = input ?: throw IOException("Not connected")
        val type = inp.readUnsignedByte()
        var multiplier = 1
        var len = 0
        do {
            val b = inp.readUnsignedByte()
            len += (b and 0x7f) * multiplier
            multiplier *= 128
        } while (b and 0x80 != 0)
        val body = ByteArray(len)
        inp.readFully(body)
        return type to body
    }

    private fun ByteArrayOutputStream.writeUtf(s: String) {
        val bytes = s.toByteArray()
        write(bytes.size shr 8)
        write(bytes.size and 0xff)
        write(bytes)
    }

    /**
     * Gree's brokers present certificates that do not chain to a public root (the
     * reference clients disable verification too). Traffic is still encrypted, and the
     * payloads are additionally AES-encrypted with the device key.
     */
    private fun tlsContext(): SSLContext {
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        return SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(trustAll), SecureRandom()) }
    }
}
