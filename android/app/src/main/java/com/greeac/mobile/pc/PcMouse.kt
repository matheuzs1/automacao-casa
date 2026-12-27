package com.greeac.mobile.pc

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot

enum class PcButton { Left, Right, Middle }

/**
 * The phone as the PC's mouse. It keeps running totals (position, wheel, presses) and sends the
 * newest ones, so a lost packet is repaired by the next. Totals are fractional: slow, precise
 * movements are never rounded away. See MouseSession.cs for the packet.
 *
 * It is the keyboard too. Strokes are numbered and repeated until the PC confirms them, so none is
 * lost, doubled or out of order. See KeySession.cs.
 */
object PcMouse {
    private const val PACKET = 43
    private const val KEEP_ALIVE_MS = 400L
    private const val LOST_MS = 2000L

    /** A last change is repeated at these moments, in case its packet was lost. */
    private val REPEATS = longArrayOf(15, 45)

    /** Wheel units (120 per notch) for each dp the fingers travel. */
    private const val WHEEL_PER_DP = 3.0
    private const val FLING_DECAY_MS = 325.0

    private val lock = Any()
    private var x = 0.0
    private var y = 0.0
    private var wheel = 0.0
    private var side = 0.0
    private val edges = IntArray(PcButton.entries.size)

    private const val TEXT = 1
    private const val DOWN = 2
    private const val UP = 3
    private const val STROKES_AT_ONCE = 200
    private const val STROKE_REPEAT_MS = 40L

    /** Strokes the PC has not confirmed, each as kind and value; [confirmed] counts the ones before. */
    private val strokes = ArrayDeque<Int>()
    private var confirmed = 0

    /** A click on the PC: the typing cursor may have moved. */
    var onClick: () -> Unit = {}

    private val changed = Channel<Unit>(Channel.CONFLATED)
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    /** [dx], [dy] in dp over [ms]. Quick strokes go further, slow ones stay precise. */
    fun move(dx: Float, dy: Float, ms: Long, speed: Float) {
        val velocity = hypot(dx, dy) / ms.coerceAtLeast(1)
        val gain = speed * (0.9 + minOf(velocity.toDouble(), 2.1))
        change { x += dx * gain; y += dy * gain }
    }

    /** The page follows the fingers, like on the phone itself. */
    fun scroll(dx: Float, dy: Float) = change { wheel += dy * WHEEL_PER_DP; side -= dx * WHEEL_PER_DP }

    fun press(button: PcButton, down: Boolean) {
        change {
            val held = edges[button.ordinal] % 2 != 0
            if (held != down) edges[button.ordinal]++
        }
        if (!down) onClick()
    }

    fun click(button: PcButton) {
        change { if (edges[button.ordinal] % 2 == 0) edges[button.ordinal] += 2 }
        onClick()
    }

    fun type(text: String) = change { text.forEach { strokes += stroke(TEXT, it.code) } }
    fun key(code: Int, down: Boolean) = change { strokes += stroke(if (down) DOWN else UP, code) }
    fun tap(code: Int) = change { strokes += stroke(DOWN, code); strokes += stroke(UP, code) }

    private fun stroke(kind: Int, value: Int) = (kind shl 16) or value

    /** Keeps scrolling after the fingers leave, slowing down. Cancel it to stop. Speeds in dp/ms. */
    suspend fun fling(vx: Float, vy: Float) {
        var last = SystemClock.uptimeMillis()
        var strength = 1.0
        while (maxOf(abs(vx), abs(vy)) * strength > 0.02) {
            delay(12)
            val now = SystemClock.uptimeMillis()
            val ms = (now - last).toDouble()
            last = now
            strength *= exp(-ms / FLING_DECAY_MS)
            scroll((vx * strength * ms).toFloat(), (vy * strength * ms).toFloat())
        }
    }

    private fun change(block: () -> Unit) {
        synchronized(lock) { block() }
        changed.trySend(Unit)
    }

    /** Runs while the mouse page is open. Opens a session and reopens it if the PC stops answering. */
    suspend fun run() = withContext(Dispatchers.IO) {
        try {
            while (isActive) {
                val session = PcRepository.openMouse()
                if (session == null) delay(1000) else serve(session)
                _ready.value = false
            }
        } finally {
            _ready.value = false
        }
    }

    class Session(val id: ByteArray, val client: PcClient, val socket: DatagramSocket)

    private suspend fun serve(session: Session): Unit = coroutineScope {
        // A new session counts from zero.
        synchronized(lock) { x = 0.0; y = 0.0; wheel = 0.0; side = 0.0; edges.fill(0); strokes.clear(); confirmed = 0 }
        val socket = session.socket
        _ready.value = true
        var heard = SystemClock.elapsedRealtime()
        var alive = true
        val listener = launch(Dispatchers.IO) {
            val buffer = ByteArray(512)
            socket.soTimeout = 300
            while (isActive) {
                val reply = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(reply)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: java.io.IOException) {
                    // Either our socket was closed, or the PC refuses for now.
                    if (socket.isClosed) break
                    delay(50)
                    continue
                }
                val json = session.client.open(buffer.copyOf(reply.length)) ?: continue
                if (json.optString("c") != "mouse") continue
                if (json.optBoolean("ok")) heard = SystemClock.elapsedRealtime() else alive = false
                val done = json.optInt("k")
                synchronized(lock) { while (confirmed < done && strokes.isNotEmpty()) { strokes.removeFirst(); confirmed++ } }
            }
        }
        try {
            var sequence = 0
            var asked = 0L
            var repeat = REPEATS.size
            var typedAt = 0L
            var typed = 0
            while (isActive && alive && SystemClock.elapsedRealtime() - heard < LOST_MS) {
                val now = SystemClock.elapsedRealtime()
                val ask = now - asked >= KEEP_ALIVE_MS
                if (ask) asked = now
                val packet = session.client.sealMouse(pack(session.id, ++sequence, ask))
                try {
                    socket.send(DatagramPacket(packet, packet.size))
                    // New strokes go at once, unconfirmed ones again after a moment.
                    val (total, waiting) = synchronized(lock) { confirmed + strokes.size to strokes.isNotEmpty() }
                    if (waiting && (total != typed || now - typedAt >= STROKE_REPEAT_MS)) {
                        typed = total
                        typedAt = now
                        val keys = session.client.sealKeys(packStrokes(session.id))
                        socket.send(DatagramPacket(keys, keys.size))
                    }
                } catch (_: java.io.IOException) {
                    delay(50)
                }
                val typing = synchronized(lock) { strokes.isNotEmpty() }
                var wait = if (repeat < REPEATS.size) REPEATS[repeat++] else (asked + KEEP_ALIVE_MS - now).coerceAtLeast(1)
                if (typing) wait = minOf(wait, STROKE_REPEAT_MS)
                if (withTimeoutOrNull(wait) { changed.receive() } != null) repeat = 0
            }
        } finally {
            listener.cancel()
            // Leave nothing pressed behind.
            synchronized(lock) { for (i in edges.indices) if (edges[i] % 2 != 0) edges[i]++ }
            runCatching {
                val last = session.client.sealMouse(pack(session.id, Int.MAX_VALUE, false))
                socket.send(DatagramPacket(last, last.size))
            }
            socket.close()
        }
    }

    private fun packStrokes(id: ByteArray): ByteArray = synchronized(lock) {
        val some = strokes.take(STROKES_AT_ONCE)
        val packet = ByteBuffer.allocate(id.size + 4 + 3 * some.size).put(id).putInt(confirmed)
        some.forEach { packet.put((it shr 16).toByte()).putShort(it.toShort()) }
        packet.array()
    }

    private fun pack(id: ByteArray, sequence: Int, ask: Boolean): ByteArray = synchronized(lock) {
        fun whole(total: Double) = total.toLong().toInt()
        ByteBuffer.allocate(PACKET)
            .put(id).putInt(sequence).put((if (ask) 1 else 0).toByte())
            .putInt(whole(x)).putInt(whole(y)).putInt(whole(wheel)).putInt(whole(side))
            .putShort(edges[0].toShort()).putShort(edges[1].toShort()).putShort(edges[2].toShort())
            .array()
    }
}
