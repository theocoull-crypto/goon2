package app.phonepilot.ui

import android.content.Context
import android.util.AttributeSet
import android.widget.ScrollView

/** Grows with its text up to a third of the screen and scrolls after that, so the buttons below stay in reach. */
class ShortScrollView(context: Context, attrs: AttributeSet?) : ScrollView(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val most = resources.displayMetrics.heightPixels / 3
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(most, MeasureSpec.AT_MOST))
    }
}
