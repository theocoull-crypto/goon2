package app.phonepilot.phone

import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.graphics.Path
import android.graphics.PointF
import kotlin.math.hypot
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Touches the screen like a finger. Coordinates are real screen pixels. */
class Fingers(private val service: PilotService) {

    suspend fun tap(at: PointF) {
        val gesture = gesture(StrokeDescription(dot(at), 0, TAP_MS))
        // A cancelled tap never reached the app, so it is safe to try once more.
        if (!perform(gesture, at) && !perform(gesture, at)) throw interrupted()
    }

    suspend fun doubleTap(at: PointF) {
        val gesture = gesture(
            StrokeDescription(dot(at), 0, TAP_MS),
            StrokeDescription(dot(at), TAP_MS + BETWEEN_TAPS_MS, TAP_MS),
        )
        if (!perform(gesture, at)) throw interrupted()
    }

    suspend fun hold(at: PointF) {
        if (!perform(gesture(StrokeDescription(dot(at), 0, HOLD_MS)), at)) throw interrupted()
    }

    suspend fun holdAndDrag(from: PointF, to: PointF) {
        val press = StrokeDescription(dot(from), 0, HOLD_MS, true)
        val move = press.continueStroke(line(from, to), 0, dragTime(from, to) * 2, true)
        val rest = move.continueStroke(dot(to), 0, REST_MS, false)
        performAll(listOf(press, move, rest), from)
    }

    /** Moves from one point to another. With [rest] the finger stops before it lifts, so lists don't keep rolling. */
    suspend fun swipe(from: PointF, to: PointF, rest: Boolean) {
        val move = StrokeDescription(line(from, to), 0, dragTime(from, to), rest)
        val strokes = if (rest) listOf(move, move.continueStroke(dot(to), 0, REST_MS, false)) else listOf(move)
        performAll(strokes, from)
    }

    private suspend fun performAll(strokes: List<StrokeDescription>, from: PointF) {
        service.overlay.letTouchThrough(from) {
            currentCoroutineContext().ensureActive()
            // Once the finger is down it has to come up again, even when the user stops the task halfway.
            withContext(NonCancellable) {
                for (stroke in strokes) if (!service.perform(gesture(stroke))) throw interrupted()
            }
        }
    }

    private suspend fun perform(gesture: GestureDescription, at: PointF) =
        service.overlay.letTouchThrough(at) { service.perform(gesture) }

    private fun interrupted() =
        PhoneException("The touch was interrupted, probably because the user touched the screen at the same time.")

    private fun gesture(vararg strokes: StrokeDescription) =
        GestureDescription.Builder().apply { strokes.forEach(::addStroke) }.build()

    private fun dot(at: PointF) = Path().apply {
        moveTo(at.x, at.y)
        lineTo(at.x, at.y)
    }

    private fun line(from: PointF, to: PointF) = Path().apply {
        moveTo(from.x, from.y)
        lineTo(to.x, to.y)
    }

    private fun dragTime(from: PointF, to: PointF): Long {
        val distance = hypot(to.x - from.x, to.y - from.y)
        val density = service.resources.displayMetrics.density
        return (250 + distance / density * 0.6f).toLong().coerceIn(300, 800)
    }

    private companion object {
        const val TAP_MS = 60L
        const val BETWEEN_TAPS_MS = 100L
        const val HOLD_MS = 900L
        const val REST_MS = 150L
    }
}
