package app.phonepilot.ui

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding

/** Keeps the toolbar below the status bar and lets the content scroll clear of the navigation bar and keyboard. */
fun fitSystemBars(root: View, scrolling: View) {
    ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
        view.updatePadding(left = bars.left, top = bars.top, right = bars.right)
        scrolling.updatePadding(bottom = maxOf(bars.bottom, keyboard.bottom))
        insets
    }
}
