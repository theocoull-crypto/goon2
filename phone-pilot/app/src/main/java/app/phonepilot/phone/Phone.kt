package app.phonepilot.phone

/** A picture ready to send to Claude. */
class Shot(
    val jpeg: ByteArray,
    val width: Int,
    val height: Int,
    /** True when the picture is one flat black area, which is what apps that block screenshots look like. */
    val looksBlocked: Boolean = false,
)

/** A button or other control on the screen, as far as it can be read. */
data class Control(
    val label: String?,
    val app: String?,
    /** What Android itself is asking there, for example "Allow Camera to record audio?" */
    val question: String? = null,
)

/**
 * A window that only takes the user's own finger. Android 16 and later protect their permission questions like this, and
 * apps can do the same: Android doesn't say what is in the window, and drops touches made for the user.
 */
data class ProtectedWindow(val id: Int, val title: String?)

/** Something could not be done on the phone. The message is written for Claude, which reads it as the tool result. */
class PhoneException(message: String) : Exception(message)

enum class Direction { UP, DOWN, LEFT, RIGHT }

enum class PhoneButton(val wireName: String) {
    BACK("back"),
    HOME("home"),
    RECENTS("recents"),
    NOTIFICATIONS("notifications"),
    QUICK_SETTINGS("quick_settings"),
    ;

    companion object {
        fun fromWireName(name: String) = entries.firstOrNull { it.wireName == name.trim().lowercase() }
    }
}

/**
 * Everything Claude can do to the phone. All coordinates are pixels of the last full [screenshot]. Touches fail when the
 * screen has changed too much since then for the coordinates to be trusted.
 *
 * The agent only knows this interface, so its behaviour can be tested without a phone.
 */
interface Phone {
    /** One short paragraph about the device, for the first message. */
    fun describe(): String

    suspend fun screenshot(): Shot

    suspend fun zoom(x0: Int, y0: Int, x1: Int, y1: Int): Shot

    suspend fun tap(x: Int, y: Int)

    suspend fun doubleTap(x: Int, y: Int)

    suspend fun longPress(x: Int, y: Int, dropX: Int?, dropY: Int?)

    suspend fun drag(x0: Int, y0: Int, x1: Int, y1: Int)

    suspend fun scroll(direction: Direction, amount: Int, x: Int?, y: Int?)

    suspend fun type(text: String)

    suspend fun key(combo: String, repeat: Int)

    suspend fun press(button: PhoneButton)

    /** Opens the best match and returns the name of the app that was opened. */
    suspend fun openApp(name: String): String

    suspend fun openLink(url: String)

    /** The text and controls on screen, one per line, with coordinates. */
    suspend fun readScreen(): String

    /** The control at a point, or null when there is none or it can't be read. */
    suspend fun controlAt(x: Int, y: Int): Control?

    /** The window at a point if only the user can operate it, or null. */
    suspend fun protectedWindowAt(x: Int, y: Int): ProtectedWindow?

    /** Waits until the user has closed such a window, or has answered it and it asks the next question. */
    suspend fun untilAnswered(window: ProtectedWindow)

    /** What pressing Return would do in the focused field, for example "Send", or null when it only adds a line. */
    suspend fun returnKeyLabel(): String?

    /** Waits for the screen to stop changing. [quick] is for the pause between two actions of one group. */
    suspend fun settle(quick: Boolean)
}
