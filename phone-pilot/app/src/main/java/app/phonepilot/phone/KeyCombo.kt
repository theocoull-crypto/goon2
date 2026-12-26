package app.phonepilot.phone

/** A key press such as "Return" or "ctrl+a", read from the names Claude uses. */
data class KeyCombo(val key: Key, val ctrl: Boolean = false, val shift: Boolean = false, val alt: Boolean = false) {

    enum class Key {
        ENTER, BACKSPACE, DELETE, TAB, ESCAPE, SPACE,
        UP, DOWN, LEFT, RIGHT, LINE_START, LINE_END, PAGE_UP, PAGE_DOWN,
        A, C, V, X, Z, Y,
    }

    companion object {
        private val names = mapOf(
            "return" to Key.ENTER, "enter" to Key.ENTER, "kp_enter" to Key.ENTER,
            "backspace" to Key.BACKSPACE,
            "delete" to Key.DELETE, "del" to Key.DELETE,
            "tab" to Key.TAB,
            "escape" to Key.ESCAPE, "esc" to Key.ESCAPE,
            "space" to Key.SPACE,
            "up" to Key.UP, "arrowup" to Key.UP,
            "down" to Key.DOWN, "arrowdown" to Key.DOWN,
            "left" to Key.LEFT, "arrowleft" to Key.LEFT,
            "right" to Key.RIGHT, "arrowright" to Key.RIGHT,
            "home" to Key.LINE_START,
            "end" to Key.LINE_END,
            "page_up" to Key.PAGE_UP, "pageup" to Key.PAGE_UP, "prior" to Key.PAGE_UP,
            "page_down" to Key.PAGE_DOWN, "pagedown" to Key.PAGE_DOWN, "next" to Key.PAGE_DOWN,
            "a" to Key.A, "c" to Key.C, "v" to Key.V, "x" to Key.X, "z" to Key.Z, "y" to Key.Y,
        )

        const val SUPPORTED =
            "Return, BackSpace, Delete, Tab, Escape, space, the arrow keys, Home, End, Page_Up, Page_Down, " +
                "ctrl+a, ctrl+c, ctrl+x, ctrl+v, ctrl+z"

        /** Null when the combination has no meaning on a phone. */
        fun parse(text: String): KeyCombo? {
            val parts = text.trim().lowercase().split('+').map { it.trim() }
            if (parts.any { it.isEmpty() }) return null
            var ctrl = false
            var shift = false
            var alt = false
            for (modifier in parts.dropLast(1)) {
                when (modifier) {
                    "ctrl", "control", "cmd", "command", "super", "meta" -> ctrl = true
                    "shift" -> shift = true
                    "alt", "option" -> alt = true
                    else -> return null
                }
            }
            val key = names[parts.last()] ?: return null
            // A bare letter is text to type, not a key to press.
            if (key >= Key.A && !ctrl) return null
            return KeyCombo(key, ctrl, shift, alt)
        }
    }
}
