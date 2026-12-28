package app.phonepilot.connector

import app.phonepilot.phone.Direction
import app.phonepilot.phone.Phone
import app.phonepilot.phone.PhoneButton
import app.phonepilot.phone.PhoneException
import app.phonepilot.phone.RiskGuard
import app.phonepilot.phone.Shot
import kotlinx.coroutines.delay

/** The person holding the phone. */
interface Human {
    /** Shows a question and waits for the answer. Null when none came in time. */
    suspend fun ask(question: String, choices: List<String>): String?

    /** Asks for permission for one step. */
    suspend fun approve(action: String): Approval

    /**
     * Has the user do a step that Android lets nobody else do, in the window with this title. Returns true when [done]
     * does, or when the user says so, and false when it took them too long.
     */
    suspend fun handOver(window: String?, done: suspend () -> Unit): Boolean
}

sealed interface Approval {
    data object Allowed : Approval

    data object Declined : Approval

    /** The user typed something instead of choosing. */
    data class Replied(val text: String) : Approval

    data object NoAnswer : Approval
}

/** Hears what Claude does, to show it to the user. */
interface Watcher {
    /** One line for the status box and the activity list. */
    fun onAction(text: String)

    /** Claude says that it is done. */
    fun onFinished(message: String)
}

/** Does what Claude asks for on the phone, one step at a time, and tells it how that went. */
class Hands(
    private val phone: Phone,
    private val human: Human,
    private val watcher: Watcher,
    private val askFirst: () -> Boolean,
) {
    private var step = 0
    private var permit: Permit? = null

    private class Done(val text: String, val shot: Shot? = null, /** Whether Claude needs to see the screen now. */ val look: Boolean = true)

    suspend fun perform(tool: String, args: Arguments): Reply {
        step++
        val done = try {
            act(tool, args)
        } catch (e: PhoneException) {
            // With the picture, so that Claude can see what went wrong without asking for it.
            phone.settle(quick = true)
            return try {
                reply("${e.message}\n\nThe picture shows the screen as it is now.", phone.screenshot())
            } catch (_: PhoneException) {
                Reply(e.message.orEmpty(), failed = true)
            }
        }
        if (done.shot != null || !done.look) return reply(done.text, done.shot)
        phone.settle(quick = false)
        return try {
            reply(done.text, phone.screenshot())
        } catch (e: PhoneException) {
            Reply("${done.text}\n\n(No screenshot: ${e.message})")
        }
    }

    private fun reply(text: String, shot: Shot?) = Reply(if (shot?.looksBlocked == true) "$text\n\n$BLOCKED_NOTE" else text, shot)

    private suspend fun act(tool: String, args: Arguments): Done {
        when (tool) {
            "screenshot" -> {
                val seconds = args.numberOrNull("wait_seconds")?.coerceIn(0, MAX_WAIT_S) ?: 0
                if (seconds > 0) {
                    watcher.onAction("Waited $seconds s")
                    delay(seconds * 1000L)
                }
                return phone.screenshot().let { Done("The screen, ${it.width} by ${it.height} pixels.", it) }
            }
            "zoom" -> {
                val (left, top, right, bottom) = args.numbers("region", 4)
                return Done("That part, enlarged.", phone.zoom(left, top, right, bottom))
            }
            "read_screen" -> return Done(phone.readScreen(), look = false)

            "open_app" -> {
                val app = phone.openApp(args.text("name"))
                watcher.onAction("Opened $app")
                return Done("Opened $app.")
            }
            "open_link" -> {
                val url = args.text("url")
                watcher.onAction("Opened ${short(url)}")
                phone.openLink(url)
                return Done("Opened the link.")
            }
            "tap" -> {
                val (x, y) = args.point("coordinate")
                return tap(x, y, args.flag("double"))
            }
            "long_press" -> {
                val (x, y) = args.point("coordinate")
                val drop = args.pointOrNull("drag_to")
                leaveToUser(x, y)?.let { return it }
                watcher.onAction(if (drop == null) "Pressed and held" else "Picked something up and moved it")
                phone.longPress(x, y, drop?.first, drop?.second)
                return Done(if (drop == null) "Pressed and held." else "Dragged it there.")
            }
            "swipe" -> {
                val (x0, y0) = args.point("from")
                val (x1, y1) = args.point("to")
                leaveToUser(x0, y0)?.let { return it }
                watcher.onAction("Swiped")
                phone.drag(x0, y0, x1, y1)
                return Done("Swiped.")
            }
            "scroll" -> {
                val wanted = args.text("direction").uppercase()
                val direction = Direction.entries.firstOrNull { it.name == wanted }
                    ?: throw PhoneException("direction must be up, down, left or right.")
                val at = args.pointOrNull("coordinate")
                watcher.onAction("Scrolled ${direction.name.lowercase()}")
                phone.scroll(direction, args.numberOrNull("amount")?.coerceIn(1, 50) ?: 5, at?.first, at?.second)
                return Done("Scrolled ${direction.name.lowercase()}.")
            }
            "type_text" -> return type(args)
            "press_key" -> return pressKey(args.text("key"), args.numberOrNull("times")?.coerceIn(1, 100) ?: 1)
            "phone_button" -> {
                val wanted = args.text("button")
                val button = PhoneButton.fromWireName(wanted) ?: throw PhoneException("There is no button called $wanted.")
                val what = when (button) {
                    PhoneButton.BACK -> "Went back"
                    PhoneButton.HOME -> "Went to the home screen"
                    PhoneButton.RECENTS -> "Opened recent apps"
                    PhoneButton.NOTIFICATIONS -> "Opened notifications"
                    PhoneButton.QUICK_SETTINGS -> "Opened quick settings"
                }
                watcher.onAction(what)
                phone.press(button)
                return Done("$what.")
            }

            "ask_user" -> {
                val reply = human.ask(args.text("question"), args.texts("choices").take(4))
                return Done(if (reply == null) NO_REPLY else "The user answered: $reply")
            }
            "confirm_action" -> return Done(confirm(args.text("action")))
            "finish" -> {
                watcher.onFinished(args.text("message"))
                return Done("The user can see this on the phone now.", look = false)
            }
            else -> throw PhoneException("There is no tool called $tool.")
        }
    }

    private suspend fun tap(x: Int, y: Int, double: Boolean): Done {
        leaveToUser(x, y)?.let { return it }
        val label = guardTap(x, y)?.let(::short)
        val what = if (double) "Double-tapped" else "Tapped"
        watcher.onAction(if (label == null) "$what the screen" else "$what “$label”")
        if (double) phone.doubleTap(x, y) else phone.tap(x, y)
        return Done(if (label == null) "$what ($x, $y)." else "$what “$label”.")
    }

    private suspend fun type(args: Arguments): Done {
        val text = args.text("text")
        args.pointOrNull("coordinate")?.let { (x, y) ->
            val tapped = tap(x, y, double = false)
            if (tapped.text == LEFT_TO_USER) return tapped
            phone.settle(quick = true)
        }
        if (args.flag("replace")) {
            phone.key("ctrl+a", 1)
            phone.settle(quick = true)
        }
        // A line break at the end means "and press Return", which can send a message.
        val body = text.removeSuffix("\n")
        if (body.isNotEmpty()) {
            watcher.onAction("Typed “${short(body)}”")
            phone.type(body)
        }
        if (body == text && !args.flag("press_enter")) return Done("Typed it.")
        phone.settle(quick = true)
        return Done("Typed it. " + pressKey("Return", 1).text)
    }

    private suspend fun pressKey(combo: String, repeat: Int): Done {
        val label = if (combo.trim().lowercase() in RETURN_KEYS) phone.returnKeyLabel() else null
        if (RiskGuard.isRisky(label)) approveFirst("Press “$label” on the keyboard")
        watcher.onAction("Pressed ${label ?: combo}")
        phone.key(combo, repeat)
        return Done("Pressed ${label ?: combo}.")
    }

    // region Asking the user first

    private suspend fun confirm(action: String): String {
        if (!askFirst()) return "The user has chosen not to be asked before such steps. Go ahead if it is clearly part of the task."
        return when (val approval = human.approve(action)) {
            Approval.Allowed -> {
                permit = Permit(null, step + STEPS_PER_APPROVAL)
                "The user allowed it. Go ahead."
            }
            Approval.Declined -> "The user did not allow it. Don't do it."
            Approval.NoAnswer -> NO_APPROVAL
            is Approval.Replied -> "The user has not allowed it and replied instead: ${approval.text}"
        }
    }

    /** Has the user do it when the window at a point only takes their finger. Returns null when Claude can do it. */
    private suspend fun leaveToUser(x: Int, y: Int): Done? {
        val window = phone.protectedWindowAt(x, y) ?: return null
        val finished = human.handOver(window.title) { phone.untilAnswered(window) }
        return Done(if (finished) LEFT_TO_USER else "Only the user's own finger works in that window, and they haven't done this step yet.")
    }

    /** Asks first when the button at a point calls for it. Returns the button's label for the activity list. */
    private suspend fun guardTap(x: Int, y: Int): String? {
        val control = phone.controlAt(x, y)
        val label = control?.label?.trim()?.ifEmpty { null }
        val where = control?.question?.let { " to answer “$it”" } ?: control?.app?.let { " in $it" }
        val what = if (label == null) "Tap a button" else "Tap “$label”"
        if (RiskGuard.isRisky(label, control?.question)) approveFirst(what + where.orEmpty())
        return label
    }

    /** What the user has allowed for the next few steps: one [action], or with null whatever Claude described to them. */
    private class Permit(val action: String?, val throughStep: Int)

    /** Asks the user before a button that sends, spends or deletes, unless they have just allowed that. */
    private suspend fun approveFirst(action: String) {
        if (!askFirst()) return
        permit?.let { if (step <= it.throughStep && (it.action == null || it.action == action)) return }
        when (val approval = human.approve(action)) {
            Approval.Allowed -> {
                permit = Permit(action, step + STEPS_PER_APPROVAL)
                // The question may have covered the button or closed a menu.
                phone.settle(quick = true)
            }
            Approval.Declined -> throw PhoneException("The user did not allow this step. Don't do it.")
            Approval.NoAnswer -> throw PhoneException(NO_APPROVAL)
            is Approval.Replied ->
                throw PhoneException("The user has not allowed this step and replied instead: ${approval.text}")
        }
    }

    // endregion

    private fun short(text: String): String {
        val line = text.trim().replace(Regex("\\s+"), " ")
        return if (line.length <= 60) line else line.take(59).trimEnd() + "…"
    }

    private companion object {
        const val BLOCKED_NOTE =
            "The picture is black, because this app blocks screenshots or is still opening. Use read_screen to see what " +
                "is there."

        const val LEFT_TO_USER =
            "Only the user's own finger works in that window, so they were asked to do this step themselves, and have " +
                "finished. They may have chosen something else than you would have, so go by what the screen shows now."

        const val NO_REPLY =
            "The user hasn't answered on the phone. Ask them here in the chat instead, and carry on once they reply."

        const val NO_APPROVAL =
            "The user didn't answer on the phone, so this step was not done. Ask them here in the chat whether they want it."

        val RETURN_KEYS = setOf("return", "enter", "kp_enter")

        /** An approval also covers the few steps it takes to get to the button, such as closing the keyboard. */
        const val STEPS_PER_APPROVAL = 4
        const val MAX_WAIT_S = 20
    }
}
