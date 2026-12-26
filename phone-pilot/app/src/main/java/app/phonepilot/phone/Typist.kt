package app.phonepilot.phone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.inputmethod.EditorInfo
import androidx.annotation.RequiresApi
import app.phonepilot.phone.KeyCombo.Key
import kotlinx.coroutines.delay

/**
 * Types into the field that has the keyboard.
 *
 * Android 13 and later let an accessibility service type like a keyboard does, which works in every app. On older
 * versions the text is put into the field directly.
 */
class Typist(private val service: PilotService) {

    /** @param before what had the focus until then */
    private class Tapped(val field: AccessibilityNodeInfo, val before: AccessibilityNodeInfo?, val at: Long)

    /** The field Claude has just tapped, unless it had the keyboard already. */
    @Volatile
    private var tapped: Tapped? = null

    /**
     * Call this just before touching the screen, with the text field at that point, if there is one, and what has the
     * focus until now.
     */
    fun aboutToTouch(field: AccessibilityNodeInfo?, focus: AccessibilityNodeInfo?) {
        tapped = field?.takeIf { !it.isFocused }?.let { Tapped(it, focus, SystemClock.uptimeMillis()) }
    }

    suspend fun type(text: String) {
        val editor = editor()
        refusePasswords(editor)
        if (Build.VERSION.SDK_INT >= 33 && editor is Editor.Keyboard) {
            val lines = if (editor.isMultiLine) text else text.replace('\n', ' ')
            lines.chunked(500).forEach { editor.connection.commitText(it, 1, null) }
        } else if (editor is Editor.Node) {
            insert(editor.node, text)
        }
        delay(150)
    }

    /** What Return does in the focused field when it does more than add a line, for example "Send". */
    fun returnKeyLabel(): String? {
        if (Build.VERSION.SDK_INT < 33) return null
        val info = service.inputMethod?.takeIf { it.currentInputStarted }?.currentInputEditorInfo ?: return null
        info.actionLabel?.let { return it.toString() }
        return when (returnAction(info)) {
            EditorInfo.IME_ACTION_SEND -> "Send"
            EditorInfo.IME_ACTION_GO -> "Go"
            EditorInfo.IME_ACTION_SEARCH -> "Search"
            EditorInfo.IME_ACTION_NEXT -> "Next"
            EditorInfo.IME_ACTION_DONE -> "Done"
            else -> null
        }
    }

    /** Presses a key in the focused field. False when no field has the keyboard, so there is nothing to press it in. */
    suspend fun press(combo: KeyCombo, repeat: Int): Boolean {
        val editor = editorOrNull(wait = tapped != null) ?: return false
        repeat(repeat) {
            if (Build.VERSION.SDK_INT >= 33 && editor is Editor.Keyboard) press(editor, combo)
            else if (editor is Editor.Node) press(editor.node, combo)
            delay(40)
        }
        delay(100)
        return true
    }

    // region Finding the field

    private sealed interface Editor {
        @RequiresApi(33)
        class Keyboard(val connection: InputMethod.AccessibilityInputConnection, val info: EditorInfo) : Editor {
            val isMultiLine get() = info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
        }

        class Node(val node: AccessibilityNodeInfo) : Editor
    }

    private suspend fun editor(): Editor = editorOrNull(wait = true)
        ?: throw PhoneException("No text field has the keyboard. Tap the field first, then type.")

    private suspend fun editorOrNull(wait: Boolean): Editor? {
        waitForTapped()?.let { return Editor.Node(it) }
        // Tapping a field opens the keyboard a moment later.
        val giveUpAt = SystemClock.uptimeMillis() + if (wait) 2_000 else 300
        while (true) {
            if (Build.VERSION.SDK_INT >= 33) keyboard()?.let { return it }
            val late = SystemClock.uptimeMillis() > giveUpAt
            // The field itself is the second choice on newer versions, so give the keyboard time to connect first.
            if (Build.VERSION.SDK_INT < 33 || late) focusedField()?.let { return Editor.Node(it) }
            if (late) return null
            delay(100)
        }
    }

    /**
     * Until a slow app or web page has moved the keyboard to the field Claude tapped, text would go into the field before
     * it. Returns the tapped field if that is the one to use, or null to go by what has the focus.
     */
    private suspend fun waitForTapped(): AccessibilityNodeInfo? {
        val tapped = tapped ?: return null
        this.tapped = null
        val giveUpAt = SystemClock.uptimeMillis() + 3_500
        while (true) {
            val late = SystemClock.uptimeMillis() > giveUpAt
            if (Build.VERSION.SDK_INT >= 33) {
                if (service.lastInputStart > tapped.at && !stayedBefore(tapped)) return null
            } else {
                // A field that is gone has opened another screen, such as a search page.
                if (!tapped.field.refresh()) return null
                if (tapped.field.isFocused || late && isInWebPage(tapped.field)) return tapped.field
            }
            if (late) {
                if (!stayedBefore(tapped)) return null
                throw PhoneException(
                    "Not done, because the field you tapped didn't get the keyboard. It is still in the field that had it " +
                        "before. Take a screenshot to see why.",
                )
            }
            delay(50)
        }
    }

    /**
     * True when the keyboard is still in the field that had it before the tap, so that typing would change that one. It
     * can happen when something else catches the tap.
     */
    private fun stayedBefore(tapped: Tapped): Boolean {
        // Browsers give the focus to the page as a whole, which doesn't tell which field in it is meant.
        val before = tapped.before?.takeIf { it.isEditable && it != tapped.field } ?: return false
        return service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) == before &&
            tapped.field.refresh() && !tapped.field.isFocused
    }

    @RequiresApi(33)
    private fun keyboard(): Editor.Keyboard? {
        val method = service.inputMethod?.takeIf { it.currentInputStarted } ?: return null
        val info = method.currentInputEditorInfo ?: return null
        val connection = method.currentInputConnection ?: return null
        // The status box's own reply field is not something for Claude to type in.
        if (info.packageName == service.packageName) return null
        if (info.inputType == InputType.TYPE_NULL && focusedField() == null) return null
        return Editor.Keyboard(connection, info)
    }

    private fun focusedField(): AccessibilityNodeInfo? {
        val focus = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.packageName != service.packageName }
        // Browsers say that the page as a whole has the focus, so the field has to be looked up inside it.
        return if (focus == null || focus.isEditable) focus else focusedFieldIn(focus)
    }

    private fun focusedFieldIn(page: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val giveUpAt = SystemClock.uptimeMillis() + 3_000
        val todo = ArrayDeque(listOf(page))
        while (todo.isNotEmpty() && SystemClock.uptimeMillis() < giveUpAt) {
            val node = todo.removeFirst()
            if (node.isFocused && node.isEditable) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let(todo::add)
        }
        return null
    }

    private fun refusePasswords(editor: Editor) {
        val password = if (Build.VERSION.SDK_INT >= 33 && editor is Editor.Keyboard) {
            isPassword(editor.info.inputType) || service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.isPassword == true
        } else {
            editor is Editor.Node && editor.node.isPassword
        }
        if (password) {
            throw PhoneException(
                "This is a password field, and only the user may fill those in. Use ask_user to have them do it.",
            )
        }
    }

    private fun isPassword(inputType: Int): Boolean {
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT ->
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    // endregion

    // region Like a keyboard, on Android 13 and later

    private fun returnAction(info: EditorInfo): Int {
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return EditorInfo.IME_ACTION_NONE
        return info.imeOptions and EditorInfo.IME_MASK_ACTION
    }

    @RequiresApi(33)
    private fun press(editor: Editor.Keyboard, combo: KeyCombo) {
        val connection = editor.connection
        fun send(code: Int) = sendKey(connection, code, combo)
        when (combo.key) {
            Key.ENTER -> {
                val action = returnAction(editor.info)
                when {
                    combo.shift && editor.isMultiLine -> connection.commitText("\n", 1, null)
                    editor.info.actionLabel != null -> connection.performEditorAction(editor.info.actionId)
                    action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED ->
                        connection.performEditorAction(action)
                    editor.isMultiLine -> connection.commitText("\n", 1, null)
                    else -> send(KeyEvent.KEYCODE_ENTER)
                }
            }
            Key.A -> connection.performContextMenuAction(android.R.id.selectAll)
            Key.C -> connection.performContextMenuAction(android.R.id.copy)
            Key.X -> connection.performContextMenuAction(android.R.id.cut)
            Key.V -> connection.performContextMenuAction(android.R.id.paste)
            Key.Z -> connection.performContextMenuAction(if (combo.shift) android.R.id.redo else android.R.id.undo)
            Key.Y -> connection.performContextMenuAction(android.R.id.redo)
            Key.SPACE -> connection.commitText(" ", 1, null)
            Key.BACKSPACE -> send(KeyEvent.KEYCODE_DEL)
            Key.DELETE -> send(KeyEvent.KEYCODE_FORWARD_DEL)
            Key.TAB -> send(KeyEvent.KEYCODE_TAB)
            Key.UP -> send(KeyEvent.KEYCODE_DPAD_UP)
            Key.DOWN -> send(KeyEvent.KEYCODE_DPAD_DOWN)
            Key.LEFT -> send(KeyEvent.KEYCODE_DPAD_LEFT)
            Key.RIGHT -> send(KeyEvent.KEYCODE_DPAD_RIGHT)
            Key.LINE_START -> send(KeyEvent.KEYCODE_MOVE_HOME)
            Key.LINE_END -> send(KeyEvent.KEYCODE_MOVE_END)
            Key.PAGE_UP -> send(KeyEvent.KEYCODE_PAGE_UP)
            Key.PAGE_DOWN -> send(KeyEvent.KEYCODE_PAGE_DOWN)
            Key.ESCAPE -> send(KeyEvent.KEYCODE_ESCAPE)
        }
    }

    @RequiresApi(33)
    private fun sendKey(connection: InputMethod.AccessibilityInputConnection, code: Int, combo: KeyCombo) {
        var meta = 0
        if (combo.shift) meta = meta or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        if (combo.ctrl) meta = meta or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        if (combo.alt) meta = meta or KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        val now = SystemClock.uptimeMillis()
        connection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta))
        connection.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, meta))
    }

    // endregion

    // region Directly into the field, before Android 13

    private suspend fun insert(node: AccessibilityNodeInfo, text: String) {
        val clean = if (node.isMultiLine) text else text.replace('\n', ' ')
        // Browsers paste into the field that really has the focus, which their description of the page can be late to show.
        if (isInWebPage(node) && paste(node, clean)) return
        val (old, start, end) = contents(node)
        val whole = old.replaceRange(start, end, clean)
        if (setText(node, whole)) {
            moveTo(node, start + clean.length, start + clean.length)
            return
        }
        // Some fields only accept text that is pasted.
        if (!paste(node, clean)) throw PhoneException("This field didn't accept the text. Try the on-screen keyboard instead.")
    }

    private suspend fun paste(node: AccessibilityNodeInfo, text: String): Boolean {
        val old = contents(node)
        val looksTheSame = old.text.replaceRange(old.start, old.end, text) == old.text
        val cursor = old.start + text.length
        service.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", text))
        delay(100)
        val done = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        // The text and the cursor are reported one after the other. Pages may also put what is entered in another form.
        if (done) catchUp(node) {
            val now = contents(node)
            (now.text != old.text || looksTheSame) &&
                now.start == now.end && (now.start == cursor || now.start != old.start)
        }
        return done
    }

    private fun isInWebPage(node: AccessibilityNodeInfo) = node.extras.containsKey("AccessibilityNodeInfo.chromeRole")

    private suspend fun press(node: AccessibilityNodeInfo, combo: KeyCombo) {
        val (text, start, end) = contents(node)
        // An empty field has nothing to select or move through, which is not a failure.
        if (text.isEmpty() && combo.key in MOVES) return
        val done = when (combo.key) {
            Key.ENTER -> if (node.isMultiLine) {
                insert(node, "\n")
                true
            } else {
                node.performAction(AccessibilityAction.ACTION_IME_ENTER.id)
            }
            Key.BACKSPACE -> if (start == end && start == 0) true else {
                val from = if (start == end) start - 1 else start
                setText(node, text.removeRange(from, end)).also { moveTo(node, from, from) }
            }
            Key.DELETE -> if (start == end && end == text.length) true else {
                val to = if (start == end) end + 1 else end
                setText(node, text.removeRange(start, to)).also { moveTo(node, start, start) }
            }
            Key.A -> moveTo(node, 0, text.length)
            Key.C -> node.performAction(AccessibilityNodeInfo.ACTION_COPY)
            Key.X -> node.performAction(AccessibilityNodeInfo.ACTION_CUT)
            Key.V -> node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            Key.SPACE -> {
                insert(node, " ")
                true
            }
            Key.LEFT -> moveTo(node, (start - 1).coerceAtLeast(0), (start - 1).coerceAtLeast(0))
            Key.RIGHT -> moveTo(node, (end + 1).coerceAtMost(text.length), (end + 1).coerceAtMost(text.length))
            Key.LINE_START -> moveTo(node, 0, 0)
            Key.LINE_END -> moveTo(node, text.length, text.length)
            Key.ESCAPE -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            else -> false
        }
        if (!done) throw PhoneException("That key doesn't work in this field. Tap it on the on-screen keyboard instead.")
    }

    /** A field's text and the selected range, which is empty when there is only a cursor. */
    private data class Contents(val text: String, val start: Int, val end: Int)

    private fun contents(node: AccessibilityNodeInfo): Contents {
        node.refresh()
        val text = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        val a = node.textSelectionStart
        val b = node.textSelectionEnd
        // A range that doesn't fit is unknown, or still that of the text before.
        val known = a in 0..text.length && b in 0..text.length
        return if (known) Contents(text, minOf(a, b), maxOf(a, b)) else Contents(text, text.length, text.length)
    }

    private suspend fun setText(node: AccessibilityNodeInfo, text: String): Boolean {
        val old = contents(node).text
        val done = node.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) },
        )
        // Any change will do, because some fields put what they are given in another form.
        if (done && text != old) catchUp(node) { contents(node).text != old }
        return done
    }

    /** Moves the cursor, or selects a part of the text. */
    private suspend fun moveTo(node: AccessibilityNodeInfo, start: Int, end: Int): Boolean {
        val done = node.performAction(
            AccessibilityNodeInfo.ACTION_SET_SELECTION,
            Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, start)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, end)
            },
        )
        if (done) catchUp(node) { contents(node).let { it.start == start && it.end == end } }
        return done
    }

    /** Fields report a change a moment after it was made, web pages the latest, and the next key builds on that report. */
    private suspend fun catchUp(node: AccessibilityNodeInfo, isThere: () -> Boolean) {
        val giveUpAt = SystemClock.uptimeMillis() + if (isInWebPage(node)) 5_000 else 1_000
        while (!isThere() && SystemClock.uptimeMillis() < giveUpAt) delay(50)
    }

    // endregion

    private companion object {
        val MOVES = setOf(Key.A, Key.LEFT, Key.RIGHT, Key.LINE_START, Key.LINE_END)
    }
}
