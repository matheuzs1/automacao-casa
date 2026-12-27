package com.greeac.mobile.ui

import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.Selection
import android.text.SpannableStringBuilder
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.greeac.mobile.R
import com.greeac.mobile.pc.PcMouse
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Windows virtual-key codes. */
object Vk {
    const val BACK = 0x08
    const val TAB = 0x09
    const val SHIFT = 0x10
    const val CTRL = 0x11
    const val ALT = 0x12
    const val ESC = 0x1B
    const val END = 0x23
    const val HOME = 0x24
    const val LEFT = 0x25
    const val UP = 0x26
    const val RIGHT = 0x27
    const val DOWN = 0x28
    const val DELETE = 0x2E
    const val WIN = 0x5B
}

private val Modifiers = listOf("Ctrl" to Vk.CTRL, "Shift" to Vk.SHIFT, "Alt" to Vk.ALT, "Win" to Vk.WIN)

/**
 * What the user types, on its way to the PC. Ctrl and its kind stay down after a tap until the
 * next key, so a shortcut is two taps; holding one keeps it down until it is tapped again.
 */
class PcTyping {
    enum class Hold { Once, Kept }

    private val held = mutableStateMapOf<Int, Hold>()

    /** Forgets the text typed so far: the PC's cursor is somewhere else now. */
    var onCursorMoved: () -> Unit = {}

    fun hold(code: Int): Hold? = held[code]

    /** What the held keys will do, or null when nothing is held. */
    val hint: String? get() {
        val names = Modifiers.filter { it.second in held }.joinToString(" + ") { it.first }
        return when {
            names.isEmpty() -> null
            held.values.any { it == Hold.Once } -> "$names + próxima tecla"
            else -> "$names: segurando.\nToque na tecla azul para soltar."
        }
    }

    fun toggle(code: Int) {
        if (held.remove(code) != null) PcMouse.key(code, false) else down(code, Hold.Once)
    }

    fun keep(code: Int) = down(code, Hold.Kept)

    private fun down(code: Int, how: Hold) {
        if (code !in held) PcMouse.key(code, true)
        held[code] = how
    }

    /** A special key. It usually moves the cursor, so the text before it is settled. */
    fun tap(code: Int) {
        PcMouse.tap(code)
        onCursorMoved()
        settle()
    }

    /** From the phone's keyboard: erase, then type. */
    fun replace(erase: Int, text: String) {
        repeat(erase) { PcMouse.tap(Vk.BACK) }
        PcMouse.type(text)
        if (held.isNotEmpty()) {
            onCursorMoved()
            settle()
        }
    }

    fun clicked() {
        onCursorMoved()
        settle()
    }

    private fun settle() = held.filterValues { it == Hold.Once }.keys.toList().forEach(::toggle)

    fun releaseAll() = held.keys.toList().forEach(::toggle)
}

/**
 * Invisible text target for the phone's own keyboard, so accents, suggestions, swiping and
 * dictation all work. The keyboard edits a text kept here; each change becomes the backspaces
 * and letters that bring the PC to the same text.
 */
private class TypingView(context: Context, private val typing: PcTyping) : View(context) {
    private val imm = context.getSystemService(InputMethodManager::class.java)
    private val text = SpannableStringBuilder().also { Selection.setSelection(it, 0) }
    private var sent = ""

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onCheckIsTextEditor() = true

    fun open() {
        requestFocus()
        imm.showSoftInput(this, 0)
    }

    fun close() = imm.hideSoftInputFromWindow(windowToken, 0)

    fun forget() {
        if (sent.isEmpty() && text.isEmpty()) return
        text.clear()
        Selection.setSelection(text, 0)
        sent = ""
        imm.restartInput(this)
    }

    override fun onCreateInputConnection(info: EditorInfo): InputConnection {
        info.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        // Passwords may be typed here: the keyboard must not learn from it.
        info.imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        info.initialSelStart = Selection.getSelectionStart(text).coerceAtLeast(0)
        info.initialSelEnd = Selection.getSelectionEnd(text).coerceAtLeast(0)
        info.setInitialSurroundingText(text)
        return Connection()
    }

    /** Sends the difference between what the PC has and what the keyboard wants. */
    private fun sync() {
        val now = text.toString()
        if (now != sent) {
            var same = now.commonPrefixWith(sent).length
            if (same > 0 && now[same - 1].isHighSurrogate()) same--
            val erase = sent.codePointCount(same, sent.length)
            sent = now
            typing.replace(erase, now.substring(same))
            // A finished line is never edited again.
            if (now.endsWith('\n')) {
                forget()
                return
            }
        }
        imm.updateSelection(
            this, Selection.getSelectionStart(text), Selection.getSelectionEnd(text),
            BaseInputConnection.getComposingSpanStart(text), BaseInputConnection.getComposingSpanEnd(text),
        )
    }

    private inner class Connection : BaseInputConnection(this, true) {
        private var depth = 0

        override fun getEditable(): Editable = text

        private inline fun edit(change: () -> Boolean): Boolean {
            val result = change()
            if (depth == 0) sync()
            return result
        }

        override fun beginBatchEdit(): Boolean {
            depth++
            return true
        }

        override fun endBatchEdit(): Boolean {
            if (depth > 0 && --depth == 0) sync()
            return depth > 0
        }

        override fun commitText(value: CharSequence, position: Int) = edit { super.commitText(value, position) }
        override fun setComposingText(value: CharSequence, position: Int) = edit { super.setComposingText(value, position) }
        override fun setComposingRegion(start: Int, end: Int) = edit { super.setComposingRegion(start, end) }
        override fun finishComposingText() = edit { super.finishComposingText() }
        override fun setSelection(start: Int, end: Int) = edit { super.setSelection(start, end) }

        override fun deleteSurroundingText(before: Int, after: Int): Boolean {
            // Nothing left of ours to erase: the user wants to erase what the PC already had.
            if (text.isEmpty()) {
                repeat(before) { typing.tap(Vk.BACK) }
                return true
            }
            return edit { super.deleteSurroundingText(before, after) }
        }

        override fun deleteSurroundingTextInCodePoints(before: Int, after: Int): Boolean {
            if (text.isEmpty()) return deleteSurroundingText(before, after)
            return edit { super.deleteSurroundingTextInCodePoints(before, after) }
        }

        override fun performEditorAction(action: Int) = commitText("\n", 1)

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action != KeyEvent.ACTION_DOWN) return true
            when (event.keyCode) {
                KeyEvent.KEYCODE_DEL -> {
                    val start = Selection.getSelectionStart(text)
                    val end = Selection.getSelectionEnd(text)
                    when {
                        start != end -> edit { text.delete(minOf(start, end), maxOf(start, end)); true }
                        start > 0 -> edit { super.deleteSurroundingTextInCodePoints(1, 0) }
                        else -> typing.tap(Vk.BACK)
                    }
                }
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> commitText("\n", 1)
                KeyEvent.KEYCODE_TAB -> typing.tap(Vk.TAB)
                KeyEvent.KEYCODE_FORWARD_DEL -> typing.tap(Vk.DELETE)
                KeyEvent.KEYCODE_DPAD_LEFT -> typing.tap(Vk.LEFT)
                KeyEvent.KEYCODE_DPAD_RIGHT -> typing.tap(Vk.RIGHT)
                KeyEvent.KEYCODE_DPAD_UP -> typing.tap(Vk.UP)
                KeyEvent.KEYCODE_DPAD_DOWN -> typing.tap(Vk.DOWN)
                else -> if (event.unicodeChar != 0) commitText(String(Character.toChars(event.unicodeChar)), 1)
            }
            return true
        }
    }
}

/** Opens the phone's keyboard and adds the keys it lacks. [onClose] runs when the user hides it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PcKeyboard(typing: PcTyping, onClose: () -> Unit) {
    var view by remember { mutableStateOf<TypingView?>(null) }
    val visible = WindowInsets.isImeVisible
    var shown by remember { mutableStateOf(false) }
    val close by rememberUpdatedState(onClose)

    LaunchedEffect(view) { view?.open() }
    LaunchedEffect(visible) { if (visible) shown = true else if (shown) close() }
    DisposableEffect(view) {
        val v = view
        typing.onCursorMoved = { v?.forget() }
        PcMouse.onClick = typing::clicked
        onDispose {
            typing.onCursorMoved = {}
            PcMouse.onClick = {}
            typing.releaseAll()
            v?.close()
        }
    }

    Box {
        // Behind the keys, and not zero-sized: a view without a size gets no focus.
        AndroidView(factory = { TypingView(it, typing).also { v -> view = v } }, modifier = Modifier.size(1.dp))
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TapKey("Esc", Vk.ESC, typing)
                TapKey("Tab", Vk.TAB, typing)
                Modifiers.forEach { (label, code) -> HoldKey(label, code, typing) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TapKey("Home", Vk.HOME, typing)
                TapKey("Seta para a esquerda", Vk.LEFT, typing, turn = 0f)
                TapKey("Seta para baixo", Vk.DOWN, typing, turn = 270f)
                TapKey("Seta para cima", Vk.UP, typing, turn = 90f)
                TapKey("Seta para a direita", Vk.RIGHT, typing, turn = 180f)
                TapKey("End", Vk.END, typing)
                TapKey("Del", Vk.DELETE, typing)
            }
        }
    }
}

/** Repeats while held, like on a real keyboard. [turn] draws an arrow instead of the label. */
@Composable
private fun RowScope.TapKey(label: String, code: Int, typing: PcTyping, turn: Float? = null) {
    val ink = MaterialTheme.colorScheme.onSurface
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var pressed by remember { mutableStateOf(false) }
    val plate by animateColorAsState(ink.copy(alpha = if (pressed) 0.28f else 0.1f), tween(if (pressed) 30 else 160), label = "key")
    KeyFace(
        label, plate, ink, turn,
        Modifier
            .semantics {
                role = Role.Button
                contentDescription = label
                onClick { typing.tap(code); true }
            }
            .pointerInput(code) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false).consume()
                    pressed = true
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                    typing.tap(code)
                    val repeat: Job = scope.launch {
                        delay(400)
                        while (true) {
                            typing.tap(code)
                            delay(45)
                        }
                    }
                    try {
                        waitForUpOrCancellation()?.consume()
                    } finally {
                        repeat.cancel()
                        pressed = false
                    }
                }
            },
    )
}

/** Ctrl, Shift, Alt, Win: a tap holds it for the next key, a long press keeps it down. */
@Composable
private fun RowScope.HoldKey(label: String, code: Int, typing: PcTyping) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val hold = typing.hold(code)
    val plate by animateColorAsState(
        when (hold) {
            null -> scheme.onSurface.copy(alpha = 0.1f)
            PcTyping.Hold.Once -> scheme.onSurface.copy(alpha = 0.92f)
            PcTyping.Hold.Kept -> scheme.primary
        },
        tween(120), label = "hold",
    )
    val ink = when (hold) {
        null -> scheme.onSurface
        PcTyping.Hold.Once -> scheme.surface
        PcTyping.Hold.Kept -> if (scheme.primary.luminance() > 0.45f) Color(0xFF1B1B1F) else Color.White
    }
    KeyFace(
        label, plate, ink, null,
        Modifier
            .semantics {
                role = Role.Switch
                contentDescription = label
                stateDescription = when (hold) {
                    null -> "Solto"
                    PcTyping.Hold.Once -> "Vale para a próxima tecla"
                    PcTyping.Hold.Kept -> "Preso"
                }
                onClick { typing.toggle(code); true }
            }
            .pointerInput(code) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false).consume()
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                    typing.toggle(code)
                    if (typing.hold(code) == null) return@awaitEachGesture
                    val released = withTimeoutOrNull(450) { waitForUpOrCancellation(); true }
                    // Still under the finger, and no key used it meanwhile.
                    if (released == null && typing.hold(code) != null) {
                        typing.keep(code)
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                }
            },
    )
}

@Composable
private fun RowScope.KeyFace(label: String, plate: Color, ink: Color, turn: Float?, modifier: Modifier) =
    Box(
        Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(14.dp)).background(plate).then(modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (turn != null) Icon(painterResource(R.drawable.ic_back), null, tint = ink, modifier = Modifier.size(18.dp).rotate(turn))
        else Text(label, color = ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
    }
