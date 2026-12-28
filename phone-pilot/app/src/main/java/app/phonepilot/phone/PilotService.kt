package app.phonepilot.phone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.InputMethod
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.EditorInfo
import androidx.annotation.RequiresApi
import app.phonepilot.Pilot
import app.phonepilot.R
import app.phonepilot.connector.Link
import app.phonepilot.ui.Overlay
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The part of the app Android lets see and touch the screen. The user switches it on under Accessibility.
 *
 * While no task is running it listens to nothing: it asks Android for no events and no keys.
 */
class PilotService : AccessibilityService() {

    lateinit var overlay: Overlay
        private set

    /** When something on the screen last changed, on the [SystemClock.uptimeMillis] clock. */
    @Volatile
    var lastChange = 0L
        private set

    /** When a text field last got the keyboard, on the same clock. Known on Android 13 and later. */
    @Volatile
    var lastInputStart = 0L
        private set

    private val pictures = Executors.newSingleThreadExecutor()
    private var swallowKeyUp = false

    private val screenEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    Pilot.onScreenOff()
                    Link.onScreen(false)
                }
                Intent.ACTION_USER_PRESENT -> Pilot.onUnlocked()
                Intent.ACTION_SCREEN_ON -> {
                    Link.onScreen(true)
                    // Without a lock screen, or just after the screen went off, nobody has to unlock anything.
                    if (!isLocked()) Pilot.onUnlocked()
                }
            }
        }
    }

    override fun onServiceConnected() {
        setWatching(false)
        overlay = Overlay(this)
        registerReceiver(
            screenEvents,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            },
            Context.RECEIVER_NOT_EXPORTED.takeIf { android.os.Build.VERSION.SDK_INT >= 33 } ?: 0,
        )
        _current.value = this
        Link.onScreen(getSystemService(PowerManager::class.java).isInteractive)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        pictures.shutdown()
        super.onDestroy()
    }

    private fun disconnect() {
        if (_current.value !== this) return
        _current.value = null
        // First, because Android doesn't let a service that is being switched off show anything.
        overlay.close()
        Pilot.onServiceOff()
        unregisterReceiver(screenEvents)
    }

    fun isLocked() = getSystemService(KeyguardManager::class.java).isKeyguardLocked

    /** False when Android has lost touch with this service, although its settings still show it as switched on. */
    fun isConnected() = serviceInfo != null

    /** The screen is on and unlocked. */
    fun isInUse() = getSystemService(PowerManager::class.java).isInteractive && !isLocked()

    /** Listens for screen changes, to know when a screen has finished loading, and for the volume-down stop key. */
    fun setWatching(watching: Boolean) {
        val info = serviceInfo ?: return
        info.eventTypes = if (watching) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                AccessibilityEvent.TYPE_WINDOWS_CHANGED or
                AccessibilityEvent.TYPE_VIEW_SCROLLED
        } else {
            0
        }
        val keys = AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        info.flags = if (watching) info.flags or keys else info.flags and keys.inv()
        serviceInfo = info
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // The app's own status box changes all the time and says nothing about the screen underneath.
        if (event.packageName != packageName) lastChange = SystemClock.uptimeMillis()
    }

    override fun onInterrupt() = Unit

    @RequiresApi(33)
    override fun onCreateInputMethod(): InputMethod = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            lastInputStart = SystemClock.uptimeMillis()
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0) swallowKeyUp = Pilot.isBusy
            if (swallowKeyUp && event.repeatCount == 0) Pilot.stop(getString(R.string.stopped_volume_key))
        }
        return swallowKeyUp
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::overlay.isInitialized) overlay.onConfigurationChanged(newConfig)
    }

    /** A full-resolution picture of the screen. */
    suspend fun capture(): Bitmap {
        var code = 0
        repeat(8) {
            val result = captureOnce()
            result.bitmap?.let { return it }
            code = result.errorCode
            // Android limits how often pictures may be taken, and can fail while the screen is changing.
            if (code != ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT && code != ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR) {
                throw PhoneException("The phone could not take a screenshot (error $code).")
            }
            delay(400)
        }
        throw PhoneException("The phone could not take a screenshot (error $code).")
    }

    private class Capture(val bitmap: Bitmap?, val errorCode: Int)

    private suspend fun captureOnce(): Capture = suspendCancellableCoroutine { waiting ->
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            pictures,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val bitmap = screenshot.hardwareBuffer.use { buffer ->
                        val onGpu = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                        onGpu?.copy(Bitmap.Config.ARGB_8888, false).also { onGpu?.recycle() }
                    }
                    waiting.resume(Capture(bitmap, ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR))
                }

                override fun onFailure(errorCode: Int) = waiting.resume(Capture(null, errorCode))
            },
        )
    }

    /** Performs one gesture. False when Android refused or cancelled it, for example because the user was touching. */
    suspend fun perform(gesture: GestureDescription): Boolean = withTimeoutOrNull(GESTURE_TIMEOUT_MS) {
        // Not a single touch after the user has stopped the task.
        ensureActive()
        suspendCancellableCoroutine { waiting ->
            val callback = object : GestureResultCallback() {
                override fun onCompleted(gesture: GestureDescription?) = waiting.resume(true)

                override fun onCancelled(gesture: GestureDescription?) = waiting.resume(false)
            }
            if (!dispatchGesture(gesture, callback, null)) waiting.resume(false)
        }
    } ?: false

    companion object {
        private const val GESTURE_TIMEOUT_MS = 15_000L
        private val _current = MutableStateFlow<PilotService?>(null)

        /** The running service, or null while the user hasn't switched it on. */
        val current: StateFlow<PilotService?> = _current.asStateFlow()
    }
}
