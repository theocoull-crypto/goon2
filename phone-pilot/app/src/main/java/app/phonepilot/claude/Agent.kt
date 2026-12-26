package app.phonepilot.claude

import app.phonepilot.phone.Direction
import app.phonepilot.phone.Phone
import app.phonepilot.phone.PhoneButton
import app.phonepilot.phone.PhoneException
import app.phonepilot.phone.RiskGuard
import app.phonepilot.phone.Shot
import com.anthropic.models.beta.messages.BetaBase64ImageSource
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaImageBlockParam
import com.anthropic.models.beta.messages.BetaMessage
import com.anthropic.models.beta.messages.BetaMessageParam
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaToolResultBlockParam
import com.anthropic.models.beta.messages.BetaToolUseBlock
import java.util.Base64
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** The person holding the phone. */
interface Human {
    /** Shows a question and waits for the answer. */
    suspend fun ask(question: String, choices: List<String>): String

    /** Asks for permission for one step. */
    suspend fun approve(action: String): Approval

    /**
     * Has the user do a step that Android lets nobody else do, in the window with this title. Returns when [done] does,
     * or when the user says so.
     */
    suspend fun handOver(window: String?, done: suspend () -> Unit)

    /** Asks whether to go on after many steps. */
    suspend fun keepGoing(steps: Int): Boolean
}

sealed interface Approval {
    data object Allowed : Approval

    data object Declined : Approval

    /** The user typed something instead of choosing. */
    data class Replied(val text: String) : Approval
}

/** Hears what the agent is doing, to show it to the user. */
interface AgentListener {
    /** One short sentence for the status box. */
    fun onStatus(text: String)

    /** One line for the activity list. */
    fun onAction(text: String)

    fun onSpend(spend: Spend)
}

/** How a task ended. */
sealed interface Outcome {
    val message: String

    /** Claude finished, and the conversation can go on with a reply. */
    data class Finished(override val message: String) : Outcome

    /** The conversation can't go on; the next task starts a new one. */
    data class Ended(override val message: String) : Outcome
}

/**
 * One conversation with Claude about one phone: asks Claude what to do, does it, shows Claude the result, and repeats
 * until Claude says it is finished.
 *
 * The history only ever grows. The API ties Claude's reasoning to the exact conversation before it and rejects a
 * request in which anything earlier was changed, so old screenshots can't be dropped to save space.
 */
class Agent(
    private val api: MessagesApi,
    private val phone: Phone,
    private val human: Human,
    private val listener: AgentListener,
    private val askFirst: Boolean,
    private val stepsBeforeCheckIn: Int,
) {
    private val history = ArrayList<BetaMessageParam>()

    /** Actions Claude asked for that have no result yet. Only non-empty after the user stopped a task halfway. */
    private var unanswered: List<BetaToolUseBlock> = emptyList()
    private var step = 0
    private var permit: Permit? = null
    private var imageBytes = 0L

    var spend = Spend()
        private set

    /** Works on what the user typed: the task itself, or a follow-up in the same conversation. */
    suspend fun run(request: String): Outcome {
        startTurn(request)
        var checkInAt = step + stepsBeforeCheckIn
        var cutOff = 0
        while (true) {
            if (step == checkInAt) {
                if (!human.keepGoing(stepsBeforeCheckIn)) return Outcome.Finished("Stopped after $step steps.")
                checkInAt += stepsBeforeCheckIn
            }
            if (imageBytes > MAX_IMAGE_BYTES) {
                return Outcome.Ended("This conversation has got too long to go on. Start a new task to carry on.")
            }
            step++
            val message = api.send(history, listener::onStatus)
            addSpend(message)

            val stop = message.stopReason().orElse(null)
            if (stop == BetaStopReason.REFUSAL) return Outcome.Ended(refusal(message))
            history += message.toParam()

            val calls = message.content().mapNotNull { it.toolUse().orElse(null) }
            if (stop == BetaStopReason.TOOL_USE && calls.isNotEmpty()) {
                cutOff = 0
                notes(message).lastOrNull()?.let(listener::onStatus)
                unanswered = calls
                history += userMessage(perform(calls))
                unanswered = emptyList()
                continue
            }

            if (stop == BetaStopReason.MODEL_CONTEXT_WINDOW_EXCEEDED) {
                return Outcome.Ended("This conversation has got too long to go on. Start a new task to carry on.")
            }
            if (stop == BetaStopReason.END_TURN || stop == BetaStopReason.STOP_SEQUENCE) {
                return Outcome.Finished(finalWords(message))
            }
            // Anything else means the answer was cut off. Its actions may be incomplete, so none of them are run.
            if (++cutOff > 3) return Outcome.Ended("Claude's answers keep getting cut off. Please try again.")
            history += userMessage(
                calls.map { answer(it, Result.failed("Not executed: the response was cut off.")) } + text("Please continue."),
            )
        }
    }

    // region Messages

    private suspend fun startTurn(request: String) {
        val content = unanswered.map { answer(it, Result.failed("Not executed: the user stopped the task.")) }.toMutableList()
        unanswered = emptyList()
        // The text goes before the picture, as the API guide recommends.
        content += text("$request\n\n(${phone.describe()})")
        val shot = phone.screenshot()
        content += BetaContentBlockParam.ofImage(image(shot))
        if (shot.looksBlocked) content += text(BLOCKED_NOTE)
        history += userMessage(content)
    }

    private fun userMessage(content: List<BetaContentBlockParam>) = BetaMessageParam.ofUserOfContentBlockParams(content)

    private fun text(text: String) = BetaContentBlockParam.ofText(text)

    private fun image(shot: Shot): BetaImageBlockParam {
        val data = Base64.getEncoder().encodeToString(shot.jpeg)
        imageBytes += data.length
        return BetaImageBlockParam.builder()
            .source(
                BetaBase64ImageSource.builder()
                    .mediaType(BetaBase64ImageSource.MediaType.IMAGE_JPEG)
                    .data(data)
                    .build(),
            )
            .build()
    }

    /** What Claude wrote for the user next to its actions. Newer models return these notes as thinking blocks. */
    private fun notes(message: BetaMessage): List<String> = message.content()
        .mapNotNull { block ->
            block.text().map { it.text() }.orElse(null) ?: block.thinking().map { it.thinking() }.orElse(null)
        }
        .map { it.trim() }
        .filter { it.isNotEmpty() && it != INTERRUPTED_NOTE }

    private fun finalWords(message: BetaMessage): String = message.content()
        .mapNotNull { block -> block.text().map { it.text().trim() }.orElse(null) }
        .filter { it.isNotEmpty() }
        .joinToString("\n\n")
        .ifEmpty { "Done." }

    private fun refusal(message: BetaMessage): String {
        val reason = message.stopDetails().flatMap { it.refusal() }.flatMap { it.explanation() }.orElse(null)
        return "Claude declined this task." + if (reason.isNullOrBlank()) "" else " ${reason.trim()}"
    }

    private fun addSpend(message: BetaMessage) {
        val usage = message.usage()
        spend = spend.plus(
            ClaudeModel.entries.firstOrNull { message.model().asString().startsWith(it.id) } ?: api.model,
            fresh = usage.inputTokens(),
            cacheWrite = usage.cacheCreationInputTokens().orElse(0L),
            cacheRead = usage.cacheReadInputTokens().orElse(0L),
            output = usage.outputTokens(),
        )
        listener.onSpend(spend)
    }

    // endregion

    // region Actions

    private class Result(
        val text: String? = null,
        val shot: Shot? = null,
        val failed: Boolean = false,
        /** The user did this step, perhaps in another way than Claude planned the next ones for. */
        val byUser: Boolean = false,
    ) {
        companion object {
            fun failed(text: String) = Result(text, failed = true)
        }
    }

    /**
     * Runs Claude's actions in order. The first one that fails stops the rest, because they were planned for a screen
     * that is no longer what Claude expected.
     */
    private suspend fun perform(calls: List<BetaToolUseBlock>): List<BetaContentBlockParam> {
        val results = ArrayList<Result>()
        for (call in calls) {
            currentCoroutineContext().ensureActive()
            if (results.any { it.failed }) {
                results += Result.failed(NOT_EXECUTED)
                continue
            }
            if (results.isNotEmpty()) phone.settle(quick = true)
            val result = try {
                perform(call.name(), Arguments(call))
            } catch (e: PhoneException) {
                Result.failed(e.message.orEmpty())
            }
            results += if (result.byUser && call !== calls.last()) Result.failed(result.text.orEmpty()) else result
        }

        // Pictures aren't allowed in failed results. After a failure Claude asks for a screenshot itself if it needs one.
        val last = results.last()
        if (!last.failed && calls.last().name() !in LOOKING) {
            phone.settle(quick = false)
            results[results.lastIndex] = try {
                Result(last.text, phone.screenshot())
            } catch (e: PhoneException) {
                Result("${last.text ?: "OK"}\n(No screenshot: ${e.message})")
            }
        }
        return calls.zip(results) { call, result -> answer(call, result) }
    }

    private fun answer(call: BetaToolUseBlock, result: Result): BetaContentBlockParam {
        val builder = BetaToolResultBlockParam.builder().toolUseId(call.id())
        // Results of the computer tools have to name their toolset. Results of the app's own tools must not.
        call.toolsetName().ifPresent { builder.toolsetName(it) }
        if (result.failed) {
            builder.isError(true).content(result.text.orEmpty())
        } else {
            val parts = ArrayList<BetaToolResultBlockParam.Content.Block>()
            if (result.shot == null || result.text != null) {
                parts += BetaToolResultBlockParam.Content.Block.ofText(result.text ?: "OK")
            }
            result.shot?.let { shot ->
                parts += BetaToolResultBlockParam.Content.Block.ofImage(image(shot))
                if (shot.looksBlocked) parts += BetaToolResultBlockParam.Content.Block.ofText(BLOCKED_NOTE)
            }
            builder.contentOfBlocks(parts)
        }
        return BetaContentBlockParam.ofToolResult(builder.build())
    }

    private suspend fun perform(name: String, args: Arguments): Result {
        when (name) {
            "screenshot" -> return Result(shot = phone.screenshot())
            "zoom" -> {
                val (x0, y0, x1, y1) = args.numbers("region", 4)
                return Result(shot = phone.zoom(x0, y0, x1, y1))
            }
            "left_click", "middle_click" -> {
                val (x, y) = args.point("coordinate")
                leaveToUser(x, y)?.let { return it }
                val label = guardTap(x, y)
                listener.onAction(if (label == null) "Tapped the screen" else "Tapped “${short(label)}”")
                phone.tap(x, y)
            }
            "double_click", "triple_click" -> {
                val (x, y) = args.point("coordinate")
                leaveToUser(x, y)?.let { return it }
                guardTap(x, y)
                listener.onAction("Double-tapped the screen")
                phone.doubleTap(x, y)
            }
            "long_press", "right_click" -> {
                val (x, y) = args.point("coordinate")
                val drop = args.pointOrNull("drag_to")
                leaveToUser(x, y)?.let { return it }
                listener.onAction(if (drop == null) "Pressed and held" else "Picked something up and moved it")
                phone.longPress(x, y, drop?.first, drop?.second)
            }
            "left_click_drag" -> {
                val (x0, y0) = args.point("start_coordinate")
                val (x1, y1) = args.point("coordinate")
                leaveToUser(x0, y0)?.let { return it }
                listener.onAction("Swiped")
                phone.drag(x0, y0, x1, y1)
            }
            "scroll" -> {
                val direction = args.text("scroll_direction").uppercase()
                val to = Direction.entries.firstOrNull { it.name == direction }
                    ?: throw PhoneException("scroll_direction must be up, down, left or right.")
                val at = args.pointOrNull("coordinate")
                listener.onAction("Scrolled ${to.name.lowercase()}")
                phone.scroll(to, args.numberOrNull("scroll_amount")?.coerceIn(1, 50) ?: 5, at?.first, at?.second)
            }
            "type" -> type(args.text("text"))
            "key", "hold_key" -> pressKey(args.text("text"), args.numberOrNull("repeat")?.coerceIn(1, 100) ?: 1)
            "wait" -> {
                val seconds = (args.decimalOrNull("duration") ?: 1.0).coerceIn(0.0, 300.0)
                listener.onAction("Waited ${seconds.toInt()} s")
                delay((seconds * 1000).toLong().milliseconds)
            }
            "mouse_move", "left_mouse_down", "left_mouse_up", "cursor_position" ->
                throw PhoneException("A phone has no mouse pointer. Use left_click, left_click_drag or long_press.")

            "open_app" -> {
                val app = phone.openApp(args.text("name"))
                listener.onAction("Opened $app")
                return Result("Opened $app.")
            }
            "open_link" -> {
                val url = args.text("url")
                listener.onAction("Opened ${short(url)}")
                phone.openLink(url)
            }
            "phone_button" -> {
                val wanted = args.text("button")
                val button = PhoneButton.fromWireName(wanted)
                    ?: throw PhoneException("There is no button called $wanted.")
                listener.onAction(
                    when (button) {
                        PhoneButton.BACK -> "Went back"
                        PhoneButton.HOME -> "Went to the home screen"
                        PhoneButton.RECENTS -> "Opened recent apps"
                        PhoneButton.NOTIFICATIONS -> "Opened notifications"
                        PhoneButton.QUICK_SETTINGS -> "Opened quick settings"
                    },
                )
                phone.press(button)
            }
            "read_screen" -> return Result(phone.readScreen())
            "ask_user" -> {
                val reply = human.ask(args.text("question"), args.texts("choices").take(4))
                return Result("The user answered: $reply")
            }
            "confirm_action" -> return when (val approval = human.approve(args.text("action"))) {
                Approval.Allowed -> {
                    permit = Permit(null, step + STEPS_PER_APPROVAL)
                    Result("The user allowed it. Go ahead.")
                }
                Approval.Declined -> Result("The user did not allow it. Don't do it.")
                is Approval.Replied -> Result("The user has not allowed it and replied instead: ${approval.text}")
            }
            else -> throw PhoneException("There is no tool called $name.")
        }
        return Result()
    }

    private suspend fun type(text: String) {
        // A line break at the end means "and press Return", which can send a message.
        val body = text.removeSuffix("\n")
        if (body.isNotEmpty()) {
            listener.onAction("Typed “${short(body)}”")
            phone.type(body)
        }
        if (body != text) pressKey("Return", 1)
    }

    private suspend fun pressKey(combo: String, repeat: Int) {
        val label = if (combo.trim().lowercase() in RETURN_KEYS) phone.returnKeyLabel() else null
        if (RiskGuard.isRisky(label)) approveFirst("Press “$label” on the keyboard")
        listener.onAction("Pressed ${label ?: combo}")
        phone.key(combo, repeat)
    }

    /** Has the user do it when the window at a point only takes their finger. Returns null when Claude can do it. */
    private suspend fun leaveToUser(x: Int, y: Int): Result? {
        val window = phone.protectedWindowAt(x, y) ?: return null
        human.handOver(window.title) { phone.untilAnswered(window) }
        return Result(LEFT_TO_USER, byUser = true)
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
        if (!askFirst) return
        permit?.let { if (step <= it.throughStep && (it.action == null || it.action == action)) return }
        when (val approval = human.approve(action)) {
            Approval.Allowed -> {
                permit = Permit(action, step + STEPS_PER_APPROVAL)
                // The question may have covered the button or closed a menu.
                phone.settle(quick = true)
            }
            Approval.Declined -> throw PhoneException("The user did not allow this step. Don't do it.")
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
        /** The exact words the API expects for actions skipped after a failure. */
        const val NOT_EXECUTED = "Not executed: an earlier computer action in this turn failed."

        /** What the API puts in place of a note that was cut off. */
        const val INTERRUPTED_NOTE = "This part of the response was interrupted before it finished."
        const val BLOCKED_NOTE =
            "The picture is black, because this app blocks screenshots or is still opening. Use read_screen to see what " +
                "is there."

        const val LEFT_TO_USER =
            "Only the user's own finger works in that window, so they were asked to do this step themselves, and have " +
                "finished. They may have chosen something else than you would have, so go by what the screen shows now."

        /** Tools whose result already shows Claude the screen. */
        val LOOKING = setOf("screenshot", "zoom", "read_screen")
        val RETURN_KEYS = setOf("return", "enter", "kp_enter")

        /** An approval also covers the few steps it takes to get to the button, such as closing the keyboard. */
        const val STEPS_PER_APPROVAL = 4

        /** The API takes requests of up to 32 MB. */
        const val MAX_IMAGE_BYTES = 26_000_000L
    }
}

/** Reads a tool call's input, with errors Claude can act on. */
private class Arguments(call: BetaToolUseBlock) {
    private val values: Map<*, *> = runCatching { call._input().convert(Map::class.java) }.getOrNull().orEmpty()

    fun text(key: String): String = values[key] as? String ?: throw PhoneException("\"$key\" is missing.")

    fun texts(key: String): List<String> = (values[key] as? List<*>).orEmpty().mapNotNull { it as? String }

    fun decimalOrNull(key: String): Double? = decimal(values[key])

    fun numberOrNull(key: String): Int? = decimalOrNull(key)?.toInt()

    fun numbers(key: String, count: Int): List<Int> {
        val list = (values[key] as? List<*>)?.map { decimal(it)?.toInt() }
        if (list == null || list.size != count || null in list) {
            throw PhoneException("\"$key\" must be a list of $count numbers.")
        }
        return list.filterNotNull()
    }

    fun point(key: String): Pair<Int, Int> = numbers(key, 2).let { (x, y) -> x to y }

    fun pointOrNull(key: String): Pair<Int, Int>? = if (values[key] == null) null else point(key)

    private fun decimal(value: Any?): Double? = when (value) {
        is Number -> value.toDouble()
        is String -> value.trim().toDoubleOrNull()
        else -> null
    }
}
