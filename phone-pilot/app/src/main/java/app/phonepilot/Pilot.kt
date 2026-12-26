package app.phonepilot

import android.annotation.SuppressLint
import android.content.Context
import app.phonepilot.claude.Agent
import app.phonepilot.claude.AgentListener
import app.phonepilot.claude.Approval
import app.phonepilot.claude.ClaudeApi
import app.phonepilot.claude.FriendlyError
import app.phonepilot.claude.Human
import app.phonepilot.claude.Outcome
import app.phonepilot.claude.Spend
import app.phonepilot.phone.AndroidPhone
import app.phonepilot.phone.PhoneButton
import app.phonepilot.phone.PhoneException
import app.phonepilot.phone.PilotService
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Something Claude needs from the user before it can go on. */
class Question(val kind: Kind, val text: String, val choices: List<String>) {
    enum class Kind { ASK, APPROVE, HAND_OVER, KEEP_GOING }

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
    /** Whether the result can be answered to go on with the same conversation. */
    val canReply: Boolean = false,
    val log: List<LogLine> = emptyList(),
    val spend: Spend = Spend(),
) {
    enum class Phase { IDLE, WORKING, WAITING, FINISHED }

    /** A task is running, or waiting for the user. */
    val isBusy get() = phase == Phase.WORKING || phase == Phase.WAITING
}

/**
 * The one task the phone can be working on. It belongs to the app rather than to a screen, because the user leaves the
 * app's own screen as soon as a task starts.
 */
@SuppressLint("StaticFieldLeak") // Holds the application context, which lives as long as the app.
object Pilot {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(PilotState())
    private lateinit var app: Context
    private lateinit var alerts: Alerts
    private var job: Job? = null
    private var conversation: Conversation? = null

    val state: StateFlow<PilotState> = _state.asStateFlow()
    val isBusy get() = _state.value.isBusy

    private class Conversation(val agent: Agent, val api: ClaudeApi)

    fun attach(context: Context) {
        app = context
        alerts = Alerts(context)
        alerts.clearUnfinished()
    }

    /** Starts a new task. Call it only with the service switched on and an API key saved. */
    fun start(task: String) {
        val service = PilotService.current.value ?: return
        val settings = Settings(app)
        val key = settings.apiKey ?: return
        endConversation()
        val api = ClaudeApi(key, settings.model, settings.askFirst, BuildConfig.API_BASE_URL)
        val phone = AndroidPhone(service)
        val agent = Agent(api, phone, human, listener, settings.askFirst, settings.stepsBeforeCheckIn)
        conversation = Conversation(agent, api)
        _state.value = PilotState()
        work(service, task) {
            // Tasks start from the home screen, not from this app.
            phone.press(PhoneButton.HOME)
            phone.settle(quick = false)
        }
    }

    /** Goes on with the conversation that has just finished. */
    fun reply(text: String) {
        val service = PilotService.current.value ?: return
        if (isBusy || !_state.value.canReply) return
        work(service, text) {}
    }

    private fun work(service: PilotService, text: String, prepare: suspend () -> Unit) {
        val agent = conversation?.agent ?: return
        _state.update {
            it.copy(
                phase = PilotState.Phase.WORKING,
                status = app.getString(R.string.status_starting),
                result = null,
                canReply = false,
            )
        }
        log(LogLine.Kind.USER, text)
        service.setWatching(true)
        alerts.showWorking()
        val previous = job
        job = scope.launch {
            // A task that was just stopped may still be finishing its last step.
            previous?.cancelAndJoin()
            try {
                if (!service.isConnected()) throw PhoneException(app.getString(R.string.problem_disconnected))
                val outcome = withContext(Dispatchers.Default) {
                    prepare()
                    agent.run(text)
                }
                log(LogLine.Kind.CLAUDE, outcome.message)
                val finished = outcome is Outcome.Finished
                finish(outcome.message, canReply = finished)
                if (finished) alerts.showFinished(outcome.message) else alerts.showProblem(outcome.message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A request that was cut off by the user stopping the task fails too, but that is no problem to report.
                ensureActive()
                val problem = if (e is PhoneException) e.message.orEmpty() else FriendlyError.describe(e)
                log(LogLine.Kind.PROBLEM, problem)
                finish(problem, canReply = FriendlyError.isTemporary(e))
                alerts.showProblem(problem)
            }
        }
    }

    fun stop(reason: String) {
        if (!isBusy) return
        job?.cancel()
        log(LogLine.Kind.PROBLEM, reason)
        finish(reason, canReply = PilotService.current.value != null)
        // The user stopped it, so there is nothing to tell them.
        alerts.clear()
    }

    /** The user switched phone control off. The conversation can't go on, not even when it is switched on again. */
    fun onServiceOff() {
        stop(app.getString(R.string.stopped_service_off))
        dismiss()
    }

    private fun finish(result: String, canReply: Boolean) {
        PilotService.current.value?.setWatching(false)
        _state.update {
            it.copy(phase = PilotState.Phase.FINISHED, status = "", question = null, result = result, canReply = canReply)
        }
        if (!canReply) endConversation()
    }

    private fun endConversation() {
        conversation?.api?.close()
        conversation = null
    }

    /** Puts the result away. The list of what happened stays until the next task. */
    fun dismiss() {
        if (isBusy) return
        endConversation()
        alerts.clear()
        _state.update { it.copy(phase = PilotState.Phase.IDLE, result = null, canReply = false) }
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

    private val listener = object : AgentListener {
        override fun onStatus(text: String) {
            whileBusy { it.copy(status = text) }
            log(LogLine.Kind.CLAUDE, text)
        }

        override fun onAction(text: String) = log(LogLine.Kind.ACTION, text)

        override fun onSpend(spend: Spend) = whileBusy { it.copy(spend = spend) }
    }

    private val human = object : Human {
        override suspend fun ask(question: String, choices: List<String>) =
            waitFor(Question(Question.Kind.ASK, question, choices))

        override suspend fun approve(action: String): Approval {
            val allow = app.getString(R.string.allow)
            val decline = app.getString(R.string.dont_allow)
            return when (val answer = waitFor(Question(Question.Kind.APPROVE, action, listOf(allow, decline)))) {
                allow -> Approval.Allowed
                decline -> Approval.Declined
                else -> Approval.Replied(answer)
            }
        }

        override suspend fun handOver(window: String?, done: suspend () -> Unit) = coroutineScope {
            val text = if (window == null) app.getString(R.string.hand_over) else app.getString(R.string.hand_over_title, window)
            val question = Question(Question.Kind.HAND_OVER, text, listOf(app.getString(R.string.done)))
            val watching = launch {
                done()
                question.answer.complete("")
            }
            waitFor(question)
            watching.cancel()
        }

        override suspend fun keepGoing(steps: Int): Boolean {
            val more = app.getString(R.string.keep_going)
            val question = app.getString(R.string.keep_going_question, steps)
            return waitFor(Question(Question.Kind.KEEP_GOING, question, listOf(more, app.getString(R.string.stop_here)))) == more
        }

        // On the main thread, like stop(), so that a task that is being stopped can't put its question up afterwards.
        private suspend fun waitFor(question: Question): String = withContext(Dispatchers.Main.immediate) {
            log(LogLine.Kind.CLAUDE, question.text)
            whileBusy { it.copy(phase = PilotState.Phase.WAITING, question = question) }
            alerts.showQuestion(question.text)
            val answer = question.answer.await()
            if (answer.isNotEmpty()) log(LogLine.Kind.USER, answer)
            whileBusy {
                it.copy(phase = PilotState.Phase.WORKING, question = null, status = app.getString(R.string.status_thinking))
            }
            alerts.showWorking()
            answer
        }
    }
}
