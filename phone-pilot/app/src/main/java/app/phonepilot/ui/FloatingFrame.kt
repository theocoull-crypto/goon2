package app.phonepilot.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.FrameLayout

/** The outermost view of a floating window. It can keep a whole touch, from down to up, away from the contents. */
class FloatingFrame(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    /** Asked at the start of every touch. */
    var ignore: (MotionEvent) -> Boolean = { false }
    private var ignoring = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) ignoring = ignore(event)
        return ignoring || super.dispatchTouchEvent(event)
    }
}
