package app.phonepilot

import app.phonepilot.phone.Control
import app.phonepilot.phone.Direction
import app.phonepilot.phone.Phone
import app.phonepilot.phone.PhoneButton
import app.phonepilot.phone.PhoneException
import app.phonepilot.phone.ProtectedWindow
import app.phonepilot.phone.Shot

/** Writes down what it is told to do. */
class PretendPhone(
    private val labels: Map<Pair<Int, Int>, String> = emptyMap(),
    private val returnKey: String? = null,
    private val broken: Set<String> = emptySet(),
    private val blocked: Boolean = false,
    private val protected: Map<Pair<Int, Int>, String> = emptyMap(),
) : Phone {
    val done = ArrayList<String>()

    private fun does(what: String) {
        if (what.substringBefore(' ') in broken) throw PhoneException("$what failed")
        done += what
    }

    override fun describe() = "A pretend phone"

    override suspend fun screenshot(): Shot {
        does("screenshot")
        return Shot(byteArrayOf(1, 2, 3), 705, 1568, blocked)
    }

    override suspend fun zoom(x0: Int, y0: Int, x1: Int, y1: Int): Shot {
        does("zoom $x0 $y0 $x1 $y1")
        return Shot(byteArrayOf(4, 5, 6), 700, 700)
    }

    override suspend fun tap(x: Int, y: Int) = does("tap $x $y")

    override suspend fun doubleTap(x: Int, y: Int) = does("doubleTap $x $y")

    override suspend fun longPress(x: Int, y: Int, dropX: Int?, dropY: Int?) = does("longPress $x $y $dropX $dropY")

    override suspend fun drag(x0: Int, y0: Int, x1: Int, y1: Int) = does("drag $x0 $y0 $x1 $y1")

    override suspend fun scroll(direction: Direction, amount: Int, x: Int?, y: Int?) = does("scroll $direction $amount $x $y")

    override suspend fun type(text: String) = does("type $text")

    override suspend fun key(combo: String, repeat: Int) = does("key $combo $repeat")

    override suspend fun press(button: PhoneButton) = does("press $button")

    override suspend fun openApp(name: String): String {
        does("openApp $name")
        return name
    }

    override suspend fun openLink(url: String) = does("openLink $url")

    override suspend fun readScreen(): String {
        does("readScreen")
        return "button \"OK\" at (10, 20)"
    }

    override suspend fun controlAt(x: Int, y: Int) = labels[x to y]?.let { Control(it, "Chat") }

    override suspend fun protectedWindowAt(x: Int, y: Int) = protected[x to y]?.let { ProtectedWindow(1, it) }

    override suspend fun untilAnswered(window: ProtectedWindow) = does("untilAnswered ${window.title}")

    override suspend fun returnKeyLabel() = returnKey

    override suspend fun settle(quick: Boolean) = does("settle ${if (quick) "quick" else "full"}")
}
