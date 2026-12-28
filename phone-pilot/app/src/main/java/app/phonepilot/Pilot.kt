package app.phonepilot

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import app.phonepilot.connector.Approval
import app.phonepilot.connector.Arguments
import app.phonepilot.connector.Hands
import app.phonepilot.connector.Human
import app.phonepilot.connector.Reply
import app.phonepilot.connector.Watcher
import app.phonepilot.phone.AndroidPhone
import app.phonepilot.phone.PilotService
import java.time.LocalTime
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Something Claude needs from the user before it can go on. */
class Question(val kind: Kind, val text: String, val choices: List<String>) {
    enum class Kind { START, ASK, APPROVE, HAND_OVER }

    /** What the user chose or typed. */
    internal val answer = CompletableDeferred<String>()
}

data class LogLine(val kind: Kind, val text: String, val time: LocalTime = LocalTime.now()) {
    enum class Kind { USER, CLAUDE, ACTION, PROBLEM }
}

data class PilotState(
    val phase: Phase = Phase.IDLE,
    /** What Claude is doing right now, in a few words. */
    val status: String = "",
    val question: Question? = null,
    val result: String? = null,
    val log: List<LogLine> = emptyList(),
) {
    enum class Phase { IDLE, WORKING, WAITING, FINISHED }

    /** Claude is using the phone, or waiting for the user. */
    val isBusy get() = phase == Phase.WORKING || phase == Phase.WAITING
}

/**
 * Lets Claude use the phone, for as long as the user wants it to.
 *
 * Claude's side of a task runs in the user's Claude app, which sends one step at a time. The phone only sees those
 * steps, so it can't tell when Claude is just thinking. A task ends here when Claude says so, when the user stops it, or
 * when nothing has come for a while.
 */
@SuppressLint("StaticFieldLeak") // Holds the application context, which lives as long as the app.
object Pilot {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(PilotState())
    private lateinit var app: Context
    private lateinit var alerts: Alerts
    private lateinit var settings: Settings

    /** One step at a time, in the order in which they come. */
    private val turn = Mutex()
    private var permission: Permission? = null
    private var step: Job? = null
    private var quiet: Job? = null

    /** When Claude's current step has to be answered, because its app won't wait longer. */
    private var answerBy = 0L
    private var refusingUntil = 0L

    /** Why, for Claude. */
    private var refusal = ""
    private var expectingUntil = 0L

    val state: StateFlow<PilotState> = _state.asStateFlow()
    val isBusy get() = _state.value.isBusy

    /** The user has let Claude use the phone. */
    private class Permission(val service: PilotService, val phone: AndroidPhone, val hands: Hands) {
        var until = Long.MAX_VALUE
    }

    fun attach(context: Context) {
        app = context
        settings = Settings(context)
        alerts = Alerts(context)
        alerts.clearUnfinished()
    }

    private fun now() = SystemClock.elapsedRealtime()

    // region Claude's steps

    /** Does one thing Claude asks for through the connector, and returns what Claude gets to see. */
    suspend fun call(tool: String, arguments: Arguments): Reply = turn.withLock {
        withContext(Dispatchers.Main.immediate) {
            val service = PilotService.current.value
            when {
                service == null -> Reply(CONTROL_OFF, failed = true)
                !service.isConnected() -> Reply(LOST_TOUCH, failed = true)
                !service.isInUse() -> Reply(LOCKED, failed = true)
                now() < refusingUntil -> Reply(refusal, failed = true)
                else -> take(service, tool, arguments)
            }
        }
    }

    private suspend fun take(service: PilotService, tool: String, arguments: Arguments): Reply = coroutineScope {
        answerBy = now() + STEP_MS
        quiet?.cancel()
        val work = async { perform(service, tool, arguments) }
        step = work
        try {
            work.await()
        } catch (_: CancellationException) {
            // Either Claude has hung up, or the user has pressed Stop.
            ensureActive()
            Reply(STOPPED, failed = true)
        } finally {
            step = null
            waitForMore()
        }
    }

    private suspend fun perform(service: PilotService, tool: String, arguments: Arguments): Reply {
        val known = permission?.takeIf { it.service === service && now() < it.until }
        val allowed = known ?: begin(service) ?: return Reply(NOT_ALLOWED, failed = true)
        if (_state.value.phase != PilotState.Phase.WORKING) {
            _state.update {
                it.copy(phase = PilotState.Phase.WORKING, status = app.getString(R.string.status_starting), result = null)
            }
            service.setWatching(true)
            alerts.showWorking()
        }
        allowed.until = Long.MAX_VALUE
        val reply = withContext(Dispatchers.Default) { allowed.hands.perform(tool, arguments) }
        allowed.until = now() + ALLOWED_MS
        return if (known != null) reply else Reply("${allowed.phone.describe()}\n\n${reply.text}", reply.shot, reply.failed)
    }

    /** Asks the user whether Claude may use the phone now, unless they have just started a task here themselves. */
    private suspend fun begin(service: PilotService): Permission? {
        permission = null
        _state.value = PilotState()
        if (settings.askToStart && now() > expectingUntil) {
            val allow = app.getString(R.string.allow)
            val question = Question(Question.Kind.START, app.getString(R.string.start_question), listOf(allow, app.getString(R.string.dont_allow)))
            if (waitFor(question) != allow) {
                rest(PilotState.Phase.IDLE)
                alerts.clear()
                refuse(NOT_ALLOWED)
                return null
            }
        }
        expectingUntil = 0
        val phone = AndroidPhone(service)
        return Permission(service, phone, Hands(phone, human, watcher) { settings.askFirst }).also { permission = it }
    }

    /** Between two steps Claude is thinking. When it stays quiet for long, it has probably finished without saying so. */
    private fun waitForMore() {
        if (!isBusy) return
        if (permission == null) {
            // Claude has hung up before the user let it start.
            rest(PilotState.Phase.IDLE)
            alerts.clear()
            return
        }
        // Claude has hung up in the middle of a question, which can't be answered any more.
        if (_state.value.phase == PilotState.Phase.WAITING) alerts.showWorking()
        _state.update {
            it.copy(phase = PilotState.Phase.WORKING, question = null, status = app.getString(R.string.status_thinking))
        }
        quiet?.cancel()
        quiet = scope.launch {
            delay(QUIET_MS)
            rest(PilotState.Phase.IDLE)
            alerts.clear()
        }
    }

    // endregion

    /** The user is about to send Claude a task from this app, so there is no need to ask them whether it may start. */
    fun expectTask() {
        refusingUntil = 0
        expectingUntil = now() + EXPECTING_MS
    }

    fun stop(reason: String) {
        if (!isBusy) return
        log(LogLine.Kind.PROBLEM, reason)
        permission = null
        refuse(STOPPED)
        rest(PilotState.Phase.IDLE)
        quiet?.cancel()
        step?.cancel()
        // The user stopped it, so there is nothing to tell them.
        alerts.clear()
    }

    /** Claude may try again before it has understood that it shouldn't, so nothing it sends is done for a while. */
    private fun refuse(reason: String) {
        refusal = reason
        refusingUntil = now() + REFUSING_MS
    }

    /** The user switched phone control off. */
    fun onServiceOff() {
        stop(app.getString(R.string.stopped_service_off))
        dismiss()
    }

    private fun rest(phase: PilotState.Phase, result: String? = null) {
        PilotService.current.value?.setWatching(false)
        _state.update { it.copy(phase = phase, status = "", question = null, result = result) }
    }

    /** Puts the result away. The list of what happened stays until the next task. */
    fun dismiss() {
        if (isBusy) return
        alerts.clear()
        rest(PilotState.Phase.IDLE)
    }

    fun answer(question: Question, answer: String) {
        question.answer.complete(answer)
    }

    /** Nobody can see or stop a task on a dark screen, and a locked phone should stay locked. */
    fun onScreenOff() {
        PilotService.current.value?.overlay?.setLocked(true)
        if (_state.value.phase == PilotState.Phase.WORKING) stop(app.getString(R.string.stopped_screen_off))
    }

    fun onUnlocked() {
        PilotService.current.value?.overlay?.setLocked(false)
    }

    /** News from a task the user has just stopped comes too late to be shown, so it is dropped. */
    private fun whileBusy(change: (PilotState) -> PilotState) = _state.update { if (it.isBusy) change(it) else it }

    private fun log(kind: LogLine.Kind, text: String) = whileBusy { it.copy(log = it.log + LogLine(kind, text)) }

    private val watcher = object : Watcher {
        override fun onAction(text: String) {
            whileBusy { it.copy(status = text) }
            log(LogLine.Kind.ACTION, text)
        }

        override fun onFinished(message: String) {
            log(LogLine.Kind.CLAUDE, message)
            scope.launch {
                if (!isBusy) return@launch
                rest(PilotState.Phase.FINISHED, message)
                alerts.showFinished(message)
            }
        }
    }

    private val human = object : Human {
        override suspend fun ask(question: String, choices: List<String>) =
            waitFor(Question(Question.Kind.ASK, question, choices))

        override suspend fun approve(action: String): Approval {
            val allow = app.getString(R.string.allow)
            val decline = app.getString(R.string.dont_allow)
            return when (val answer = waitFor(Question(Question.Kind.APPROVE, action, listOf(allow, decline)))) {
                null -> Approval.NoAnswer
                allow -> Approval.Allowed
                decline -> Approval.Declined
                else -> Approval.Replied(answer)
            }
        }

        override suspend fun handOver(window: String?, done: suspend () -> Unit): Boolean = coroutineScope {
            val text = if (window == null) app.getString(R.string.hand_over) else app.getString(R.string.hand_over_title, window)
            val question = Question(Question.Kind.HAND_OVER, text, listOf(app.getString(R.string.done)))
            val watching = launch {
                done()
                question.answer.complete("")
            }
            val answer = waitFor(question)
            watching.cancel()
            answer != null
        }
    }

    /**
     * Shows the user a question. Null when they didn't answer in time.
     *
     * On the main thread, like stop(), so that a step that is being stopped can't put its question up afterwards.
     */
    private suspend fun waitFor(question: Question): String? = withContext(Dispatchers.Main.immediate) {
        _state.update {
            it.copy(
                phase = PilotState.Phase.WAITING,
                question = question,
                result = null,
                log = it.log + LogLine(LogLine.Kind.CLAUDE, question.text),
            )
        }
        alerts.showQuestion(question.text)
        val answer = withTimeoutOrNull(max(answerBy - now(), LEAST_WAIT_MS)) { question.answer.await() }
        if (!answer.isNullOrEmpty()) log(LogLine.Kind.USER, answer)
        whileBusy {
            it.copy(phase = PilotState.Phase.WORKING, question = null, status = app.getString(R.string.status_thinking))
        }
        // While it works, the volume-down key stops Claude.
        PilotService.current.value?.setWatching(true)
        alerts.showWorking()
        answer
    }

    /** Claude's apps give up on a step after 240 seconds. */
    private const val STEP_MS = 180_000L
    private const val LEAST_WAIT_MS = 20_000L

    /** How long the status box stays when no more steps come. */
    private const val QUIET_MS = 90_000L

    /** How long Claude may go on without asking again after its last step. */
    private const val ALLOWED_MS = 10 * 60_000L

    private const val REFUSING_MS = 15_000L
    private const val EXPECTING_MS = 5 * 60_000L

    // What Claude reads when it can't use the phone.
    private const val CONTROL_OFF =
        "Phone control is switched off. Ask the user to open the Phone Pilot app and switch it on."
    private const val LOST_TOUCH =
        "Android has lost touch with Phone Pilot. Ask the user to switch it off and on again on the phone, under " +
            "Settings > Accessibility > Phone Pilot."
    private const val LOCKED = "The phone is locked. Ask the user to unlock it, and then try again."
    private const val NOT_ALLOWED =
        "The user has not allowed you to use the phone now. Don't try again unless they ask you to in this chat. A " +
            "question then appears on the phone, where they have to tap Allow."
    private const val STOPPED =
        "The user pressed Stop on the phone. Don't do anything more on the phone unless they ask you to in this chat."
}
