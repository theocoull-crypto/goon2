package app.phonepilot.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.drawable.Animatable
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.core.view.isVisible
import app.phonepilot.Pilot
import app.phonepilot.PilotState
import app.phonepilot.PilotState.Phase
import app.phonepilot.Question
import app.phonepilot.R
import app.phonepilot.databinding.OverlayCardBinding
import app.phonepilot.databinding.OverlayPillBinding
import app.phonepilot.phone.PhoneException
import app.phonepilot.phone.PilotService
import com.google.android.material.button.MaterialButton
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What the user sees on top of other apps: a small box with the status and a Stop button while Claude works, and a
 * card for questions and results. Accessibility services may show these without the "display over other apps" permission.
 */
class Overlay(private val service: PilotService) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val windows = service.getSystemService(WindowManager::class.java)
    private var locked = service.isLocked()

    /** A question or result the user has put aside to see the screen behind it. */
    private var hidden: Any? = null
    private var pill: Pill? = null
    private var card: Card? = null

    init {
        scope.launch { Pilot.state.collect(::render) }
    }

    fun close() {
        scope.cancel()
        removeAll()
    }

    fun setLocked(locked: Boolean) {
        this.locked = locked
        render(Pilot.state.value)
    }

    fun onConfigurationChanged(@Suppress("UNUSED_PARAMETER") config: Configuration) {
        // Sizes and colours may have changed, so build everything again.
        removeAll()
        render(Pilot.state.value)
    }

    private fun removeAll() {
        pill?.remove()
        card?.remove()
        pill = null
        card = null
    }

    private fun render(state: PilotState) {
        val content: Any? = when (state.phase) {
            Phase.WAITING -> state.question
            Phase.FINISHED -> state.result
            else -> null
        }
        val showCard = !locked && content != null && content !== hidden
        val showPill = !locked && (state.phase == Phase.WORKING || state.phase == Phase.WAITING && !showCard)

        if (card != null && (!showCard || card?.content !== content)) {
            card?.remove()
            card = null
        }
        if (showCard && card == null) card = Card(content!!, state).also { it.add() }

        if (showPill) (pill ?: Pill().also { it.add(); pill = it }).show(state)
        else {
            pill?.remove()
            pill = null
        }
    }

    // region Keeping out of Claude's way

    /** Runs [block] while the overlay can't be seen, so that it isn't in Claude's screenshots. */
    suspend fun <T> hiddenWhile(block: suspend () -> T): T {
        val shown = withContext(Dispatchers.Main.immediate) {
            listOfNotNull(pill, card).onEach { it.view.alpha = 0f }.onEach { drawn(it.view) }
        }
        // The last step from "drawn" to "on the display" takes a moment longer.
        if (shown.isNotEmpty()) delay(60)
        try {
            return block()
        } finally {
            withContext(NonCancellable + Dispatchers.Main.immediate) { shown.forEach { it.view.alpha = 1f } }
        }
    }

    private suspend fun drawn(view: View) = withTimeoutOrNull(500) {
        suspendCancellableCoroutine { waiting ->
            view.viewTreeObserver.registerFrameCommitCallback { if (waiting.isActive) waiting.resume(Unit) }
            view.invalidate()
        }
    }

    /**
     * Runs [block], which touches the screen at a point, and makes sure that the touch reaches the app underneath. A busy
     * phone can take long to notice that the overlay has stepped aside. A touch the overlay gets instead has no effect,
     * so it is safe to repeat.
     */
    suspend fun <T> letTouchThrough(at: PointF, block: suspend () -> T): T {
        for (pause in STEP_ASIDE_MS) {
            val touch = OwnTouch(at)
            val result = steppedAside(touch, pause, block)
            if (!touch.caught) return result
        }
        throw PhoneException(
            "Not done, because the box with Phone Pilot's status got the touch instead. Take a screenshot and try again.",
        )
    }

    private suspend fun <T> steppedAside(touch: OwnTouch, pause: Long, block: suspend () -> T): T {
        try {
            val inTheWay = withContext(Dispatchers.Main.immediate) {
                ownTouch = touch
                listOfNotNull(pill, card).filter { it.mayCover(touch.at) }.onEach { it.setTouchable(false) }
            }
            if (inTheWay.isEmpty()) return block()
            delay(pause)
            val result = block()
            withContext(Dispatchers.Main.immediate) { stepBack(touch) }
            // Time for the touch to arrive here, in case it was caught.
            delay(ARRIVAL_MS)
            return result
        } finally {
            withContext(NonCancellable + Dispatchers.Main.immediate) { stepBack(touch) }
        }
    }

    private fun stepBack(touch: OwnTouch) {
        touch.finish()
        pill?.setTouchable(true)
        card?.setTouchable(true)
    }

    /** Claude's latest touch. */
    private var ownTouch: OwnTouch? = null

    private class OwnTouch(val at: PointF) {
        private val start = SystemClock.uptimeMillis()
        private var end = Long.MAX_VALUE

        /** Whether the overlay got this touch. */
        @Volatile
        var caught = false
            private set

        fun finish() {
            end = minOf(end, SystemClock.uptimeMillis())
        }

        /** Tells this touch from one by the user, whose Stop has to work at any time. It may arrive with some delay. */
        fun catches(event: MotionEvent): Boolean {
            val same = event.downTime in start..end && hypot(event.rawX - at.x, event.rawY - at.y) < 2
            if (same) caught = true
            return same
        }
    }

    // endregion

    private abstract inner class Pane {
        // With its own copy of the phone's settings. The support library remembers colours for as long as the service
        // lives, so after a switch to dark mode and back it would hand out the dark ones.
        protected val context: Context = ContextThemeWrapper(service, R.style.Theme_PhonePilot).apply {
            applyOverrideConfiguration(Configuration(service.resources.configuration))
        }
        protected val inflater: LayoutInflater = LayoutInflater.from(context)
        abstract val view: FloatingFrame
        abstract val params: LayoutParams
        private var added = false

        protected fun params(width: Int) = LayoutParams(
            width,
            LayoutParams.WRAP_CONTENT,
            LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL }

        fun add() {
            view.ignore = { ownTouch?.catches(it) == true }
            try {
                windows.addView(view, params)
                added = true
            } catch (_: WindowManager.BadTokenException) {
                // The service has just been switched off.
            }
        }

        fun remove() {
            if (added) windows.removeViewImmediate(view)
            added = false
        }

        fun update() {
            if (added) windows.updateViewLayout(view, params)
        }

        fun setTouchable(touchable: Boolean) {
            val flag = LayoutParams.FLAG_NOT_TOUCHABLE
            val flags = if (touchable) params.flags and flag.inv() else params.flags or flag
            if (flags == params.flags) return
            params.flags = flags
            update()
        }

        fun mayCover(point: PointF): Boolean {
            // It is about to appear or to change its size.
            if (!view.isLaidOut || view.isLayoutRequested) return true
            val (left, top) = IntArray(2).also(view::getLocationOnScreen)
            return Rect(left, top, left + view.width, top + view.height).contains(point.x.toInt(), point.y.toInt())
        }

        protected fun dp(value: Int) = (value * service.resources.displayMetrics.density).toInt()
    }

    /** The small status box. It can be dragged out of the way. */
    private inner class Pill : Pane() {
        private val views = OverlayPillBinding.inflate(inflater)
        override val view: FloatingFrame = views.root
        override val params = params(LayoutParams.WRAP_CONTENT)

        init {
            (views.working.drawable as Animatable).start()
            views.stop.setOnClickListener { Pilot.stop(service.getString(R.string.stopped)) }
            makeDraggable()
        }

        fun show(state: PilotState) {
            val working = state.phase == Phase.WORKING
            val text = if (working) state.status else service.getString(R.string.status_waiting)
            if (views.status.text.toString() != text) views.status.text = text
            views.working.isVisible = working
            // The screen has to stay on while Claude works, but not while it waits for an answer.
            val keepOn = LayoutParams.FLAG_KEEP_SCREEN_ON
            val flags = if (working) params.flags or keepOn else params.flags and keepOn.inv()
            if (flags != params.flags) {
                params.flags = flags
                update()
            }
        }

        @SuppressLint("ClickableViewAccessibility") // A click is passed on through performClick.
        private fun makeDraggable() {
            val slop = ViewConfiguration.get(service).scaledTouchSlop
            var startX = 0f
            var startY = 0f
            var fromX = 0
            var fromY = 0
            var dragging = false
            view.setOnClickListener {
                hidden = null
                render(Pilot.state.value)
            }
            view.setOnTouchListener { touched, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = event.rawX
                        startY = event.rawY
                        fromX = params.x
                        fromY = params.y
                        dragging = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val x = event.rawX - startX
                        val y = event.rawY - startY
                        dragging = dragging || abs(x) > slop || abs(y) > slop
                        if (dragging) {
                            params.x = fromX + x.toInt()
                            params.y = (fromY + y.toInt()).coerceAtLeast(0)
                            update()
                        }
                    }
                    MotionEvent.ACTION_UP -> if (!dragging) touched.performClick()
                }
                true
            }
        }
    }

    /** A question from Claude, or how the task ended. */
    private inner class Card(val content: Any, state: PilotState) : Pane() {
        private val views = OverlayCardBinding.inflate(inflater)
        override val view: FloatingFrame = views.root
        override val params = params(
            minOf(service.resources.displayMetrics.widthPixels, dp(520)),
        ).apply { softInputMode = LayoutParams.SOFT_INPUT_ADJUST_RESIZE }

        init {
            val question = content as? Question
            if (question != null) showQuestion(question) else showResult(state)
            views.replyBox.setEndIconOnClickListener { reply(question) }
            views.reply.setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_SEND) reply(question)
                true
            }
            takeKeyboardWhenTouched()
            views.hide.setOnClickListener {
                hidden = content
                render(Pilot.state.value)
            }
        }

        private fun showQuestion(question: Question) {
            views.title.setText(
                when (question.kind) {
                    Question.Kind.START -> R.string.card_start
                    Question.Kind.ASK -> R.string.card_question
                    Question.Kind.APPROVE -> R.string.card_approve
                    Question.Kind.HAND_OVER -> R.string.card_hand_over
                },
            )
            views.message.text = question.text
            question.choices.forEachIndexed { i, choice ->
                // When it is the user's turn, the button that matters is on the screen below.
                addButton(choice, main = i == 0 && question.kind != Question.Kind.HAND_OVER) { Pilot.answer(question, choice) }
            }
            views.replyBox.isVisible = question.kind == Question.Kind.ASK || question.kind == Question.Kind.APPROVE
            // Nothing has started yet that could be put aside or stopped.
            val started = question.kind != Question.Kind.START
            views.hide.isVisible = started
            views.close.isVisible = started
            views.close.setText(R.string.stop_task)
            views.close.setOnClickListener { Pilot.stop(service.getString(R.string.stopped)) }
        }

        private fun addButton(label: String, main: Boolean, action: () -> Unit) {
            val style = if (main) {
                com.google.android.material.R.attr.materialButtonStyle
            } else {
                com.google.android.material.R.attr.materialButtonTonalStyle
            }
            views.choices.addView(
                MaterialButton(context, null, style).apply {
                    text = label
                    setOnClickListener { action() }
                },
                android.widget.LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
            )
        }

        private fun showResult(state: PilotState) {
            views.title.setText(R.string.card_result)
            views.message.text = state.result
            addButton(service.getString(R.string.open_claude), main = false) {
                Pilot.dismiss()
                ClaudeApp.open(service)
            }
            views.replyBox.isVisible = false
            views.hide.isVisible = false
            views.close.setText(R.string.done)
            views.close.setOnClickListener { Pilot.dismiss() }
        }

        private fun reply(question: Question?) {
            val text = views.reply.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty() && question != null) Pilot.answer(question, text)
        }

        /** The card leaves the keyboard to the app underneath until the user wants to type in it. */
        @SuppressLint("ClickableViewAccessibility") // The touch is only observed, never consumed.
        private fun takeKeyboardWhenTouched() {
            val field = views.reply
            field.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_UP && params.flags and LayoutParams.FLAG_NOT_FOCUSABLE != 0) {
                    params.flags = params.flags and LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                    update()
                    field.requestFocus()
                }
                false
            }
            // Android ignores a request for the keyboard until the card really has the focus, which takes a moment.
            view.viewTreeObserver.addOnWindowFocusChangeListener { focused ->
                if (focused && field.isFocused) {
                    field.post { service.getSystemService(InputMethodManager::class.java).showSoftInput(field, 0) }
                }
            }
        }
    }

    private companion object {
        /** How long to wait for Android to let touches through, at the first attempt and at the next ones. */
        val STEP_ASIDE_MS = longArrayOf(100, 400, 1_200)
        const val ARRIVAL_MS = 200L
    }
}
