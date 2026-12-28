package app.phonepilot.phone

import android.accessibilityservice.AccessibilityService
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Point
import android.graphics.PointF
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import app.phonepilot.phone.KeyCombo.Key
import java.io.ByteArrayOutputStream
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** The real phone, controlled through the accessibility service. */
class AndroidPhone(private val service: PilotService) : Phone {
    private val fingers = Fingers(service)
    private val typist = Typist(service)
    private val reader = ScreenReader(service)

    /** How the last screenshot relates to the screen. */
    @Volatile
    private var map: ScreenMap? = null

    /** The windows that were on the screen when Claude last looked. */
    @Volatile
    private var seen: ScreenReader.Layout? = null

    /** When Claude last did something, on the [SystemClock.uptimeMillis] clock. */
    @Volatile
    private var actedAt = 0L

    override fun describe(): String {
        val time = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH))
        val language = Locale.getDefault().getDisplayName(Locale.ENGLISH)
        return "The phone is a ${Build.MANUFACTURER} ${Build.MODEL} with Android ${Build.VERSION.RELEASE}, set to $language. " +
            "Its clock says $time."
    }

    // region Looking

    override suspend fun screenshot(): Shot {
        // Before the picture, so that a window that opens in between counts as a change.
        seen = reader.layout()
        val screen = capture()
        val size = ImageFit.fit(screen.width, screen.height)
        map = ScreenMap(size.width, size.height, screen.width, screen.height)
        return Shot(jpeg(screen, size, SCREENSHOT_QUALITY), size.width, size.height, looksBlocked(screen))
    }

    override suspend fun zoom(x0: Int, y0: Int, x1: Int, y1: Int): Shot {
        val from = real(min(x0, x1), min(y0, y1))
        val to = real(max(x0, x1), max(y0, y1))
        val screen = capture()
        val width = (to.x - from.x).toInt().coerceIn(MIN_ZOOM, screen.width)
        val height = (to.y - from.y).toInt().coerceIn(MIN_ZOOM, screen.height)
        val part = Bitmap.createBitmap(
            screen,
            from.x.toInt().coerceIn(0, screen.width - width),
            from.y.toInt().coerceIn(0, screen.height - height),
            width,
            height,
        )
        val size = ImageFit.fit(width * 2, height * 2)
        return Shot(jpeg(part, size, ZOOM_QUALITY), size.width, size.height, looksBlocked(part))
    }

    private suspend fun capture(): Bitmap = service.overlay.hiddenWhile { service.capture() }

    private fun jpeg(picture: Bitmap, size: Dimensions, quality: Int): ByteArray {
        val scaled = Bitmap.createScaledBitmap(picture, size.width, size.height, true)
        var worse = quality
        while (true) {
            val jpeg = ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, worse, it) }.toByteArray()
            if (jpeg.size <= MAX_JPEG_BYTES || worse <= LEAST_QUALITY) return jpeg
            worse -= 15
        }
    }

    /** Apps that block screenshots come out black, apart from the system bars at the top and bottom. */
    private fun looksBlocked(picture: Bitmap): Boolean {
        val top = picture.height * 8 / 100
        val bottom = picture.height * 92 / 100
        for (y in top until bottom step max(1, (bottom - top) / 60)) {
            for (x in 0 until picture.width step max(1, picture.width / 30)) {
                val color = picture.getPixel(x, y)
                if (max(Color.red(color), max(Color.green(color), Color.blue(color))) > 10) return false
            }
        }
        return true
    }

    override suspend fun readScreen(): String {
        val real = displaySize()
        val size = ImageFit.fit(real.x, real.y)
        val now = ScreenMap(size.width, size.height, real.x, real.y).also { map = it }
        seen = reader.layout()
        return ask(READING_MS) { reader.read(now) }
            ?: throw PhoneException("The app on the screen isn't answering, so its text can't be read. Go by the screenshot.")
    }

    override suspend fun controlAt(x: Int, y: Int): Control? {
        val at = target(x, y)
        return ask(LABEL_MS) { reader.controlAt(at.x.toInt(), at.y.toInt()) }
    }

    override suspend fun protectedWindowAt(x: Int, y: Int): ProtectedWindow? {
        val at = target(x, y)
        // Apps have been able to hide their contents since Android 14.
        if (Build.VERSION.SDK_INT < 34) return null
        var window: ProtectedWindow? = null
        repeat(HIDDEN_CHECKS) { round ->
            // An app that is just opening or closing has nothing to show for a moment either.
            if (round > 0) delay(250)
            window = ask(LABEL_MS) { reader.hiddenWindowAt(at.x.toInt(), at.y.toInt()) } ?: return null
        }
        return window
    }

    override suspend fun untilAnswered(window: ProtectedWindow) {
        var gone = 0
        while (gone < 2) {
            delay(400)
            // Behind the lock screen the window can't be seen, which doesn't mean that the user has answered it.
            if (service.isInUse() && !reader.isOpen(window)) gone++ else gone = 0
        }
    }

    /**
     * Asks the app on the screen about its contents, or gives up with null. Android waits up to five seconds for each
     * single answer, so an app that hangs could otherwise hold Claude up for minutes.
     */
    private suspend fun <T> ask(atMost: Long, question: () -> T): T? {
        // The question can't be interrupted, so it runs on by itself when nobody waits for the answer any more.
        val answer = CoroutineScope(Dispatchers.IO).async { question() }
        return withTimeoutOrNull(atMost) { answer.await() }
    }

    override suspend fun returnKeyLabel(): String? = typist.returnKeyLabel()

    override suspend fun settle(quick: Boolean) {
        val least = if (quick) 250L else 500L
        val still = if (quick) 250L else 400L
        // A busy phone can take a while to show any reaction at all.
        val reaction = if (quick) 600L else 1_500L
        val most = if (quick) 1_500L else 3_000L
        val start = SystemClock.uptimeMillis()
        delay(least)
        while (true) {
            val now = SystemClock.uptimeMillis()
            val change = service.lastChange
            val reacted = change >= actedAt || now - start >= reaction
            // Videos and progress bars never stop changing, so there is a limit to the wait.
            if (reacted && now - change >= still || now - start >= most) return
            delay(50)
        }
    }

    // endregion

    // region Touching

    /** From Claude's picture to the real screen. */
    private fun real(x: Int, y: Int): PointF {
        val map = map ?: throw PhoneException("Take a screenshot first.")
        val screen = displaySize()
        if (screen.x != map.realWidth || screen.y != map.realHeight) {
            throw PhoneException("The screen has turned since the last screenshot. Take a new screenshot first.")
        }
        if (!map.contains(x, y)) {
            throw PhoneException("($x, $y) is outside the screenshot, which is ${map.shotWidth} by ${map.shotHeight} pixels.")
        }
        return PointF(map.toRealX(x), map.toRealY(y))
    }

    /**
     * Where to put the finger. Refuses when the screen is no longer the one Claude chose this point on, because the touch
     * could land on something else: the keyboard has moved things, another app has opened, a call has come in.
     */
    private fun target(x: Int, y: Int): PointF {
        val at = real(x, y)
        val change = seen?.let { reader.layout().changeSince(it, at.x.toInt(), at.y.toInt()) }
        if (change != null) {
            throw PhoneException(
                "Not done, because $change since the last screenshot. Take a new screenshot to see where things are now.",
            )
        }
        // Nothing on the screen should be able to talk Claude into changing its own safety settings.
        if (reader.isOwnScreen(at.x.toInt(), at.y.toInt())) {
            throw PhoneException("This is the Phone Pilot app itself, which only the user can operate. Leave it.")
        }
        actedAt = SystemClock.uptimeMillis()
        return at
    }

    @Suppress("DEPRECATION") // The replacement needs a window; this gives the same size, turned the right way.
    private fun displaySize(): Point = Point().also {
        service.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(it)
    }

    override suspend fun tap(x: Int, y: Int) = tap(x, y, fingers::tap)

    override suspend fun doubleTap(x: Int, y: Int) = tap(x, y, fingers::doubleTap)

    private suspend fun tap(x: Int, y: Int, touch: suspend (PointF) -> Unit) {
        val at = target(x, y)
        val besideMenu = reader.layout().isBesideMenu(at.x.toInt(), at.y.toInt())
        val field = ask(LABEL_MS) { reader.fieldAt(at.x.toInt(), at.y.toInt()) }
        val focus = if (field == null) null else ask(LABEL_MS) { service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }
        typist.aboutToTouch(field, focus)
        touch(at)
        if (besideMenu) {
            throw PhoneException(
                "This was beside the open menu or dialog, so at most it closed that and did nothing else. Take a " +
                    "screenshot to see where things are now.",
            )
        }
    }

    override suspend fun longPress(x: Int, y: Int, dropX: Int?, dropY: Int?) {
        val from = target(x, y)
        if (dropX == null || dropY == null) fingers.hold(from) else fingers.holdAndDrag(from, real(dropX, dropY))
    }

    override suspend fun drag(x0: Int, y0: Int, x1: Int, y1: Int) = fingers.swipe(target(x0, y0), real(x1, y1), rest = false)

    override suspend fun scroll(direction: Direction, amount: Int, x: Int?, y: Int?) {
        val screen = displaySize()
        val at = if (x != null && y != null) target(x, y) else PointF(screen.x / 2f, screen.y / 2f)
        val area = scrollArea(at, screen)
        val vertical = direction == Direction.UP || direction == Direction.DOWN
        val start = (if (vertical) area.top else area.left).toFloat()
        val end = (if (vertical) area.bottom else area.right).toFloat()
        val middle = if (vertical) at.y else at.x
        val across = if (vertical) at.x.coerceIn(area.left + 1f, area.right - 1f) else at.y.coerceIn(area.top + 1f, area.bottom - 1f)
        // Content moves against the scroll direction: to see what is further down, the finger moves up.
        val forward = direction == Direction.DOWN || direction == Direction.RIGHT

        val unit = (if (vertical) screen.y else screen.x) * SCROLL_UNIT
        var left = amount * unit
        while (left > unit / 4) {
            val length = min(left, (end - start) * 0.8f)
            val low = (middle - length / 2).coerceIn(start + 1, end - length - 1)
            val near = if (forward) low + length else low
            val far = if (forward) low else low + length
            if (vertical) fingers.swipe(PointF(across, near), PointF(across, far), rest = true)
            else fingers.swipe(PointF(near, across), PointF(far, across), rest = true)
            left -= length
        }
    }

    /** Where a finger may move to scroll what is at a point, away from the edges that go back or home. */
    private fun scrollArea(at: PointF, screen: Point): Rect {
        val edge = (32 * service.resources.displayMetrics.density).toInt()
        val safe = Rect(edge, edge * 2, screen.x - edge, screen.y - edge * 2)
        service.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.let { keyboard ->
            val top = Rect().also(keyboard::getBoundsInScreen).top
            if (top > screen.y / 4) safe.bottom = min(safe.bottom, top - edge / 4)
        }
        val list = reader.scrollAreaAt(at.x.toInt(), at.y.toInt()) ?: return safe
        val both = Rect(safe)
        val usable = both.intersect(list) && both.width() > edge * 2 && both.height() > edge * 2
        return if (usable) both else safe
    }

    // endregion

    // region Keys and buttons

    override suspend fun type(text: String) {
        actedAt = SystemClock.uptimeMillis()
        typist.type(text)
    }

    override suspend fun key(combo: String, repeat: Int) {
        actedAt = SystemClock.uptimeMillis()
        val key = KeyCombo.parse(combo)
            ?: throw PhoneException("The key \"$combo\" isn't available. These are: ${KeyCombo.SUPPORTED}.")
        if (key.key == Key.ESCAPE) return press(PhoneButton.BACK)
        if (typist.press(key, repeat)) return
        when (key.key) {
            Key.PAGE_DOWN -> scroll(Direction.DOWN, 9 * repeat, null, null)
            Key.PAGE_UP -> scroll(Direction.UP, 9 * repeat, null, null)
            else -> {
                val pad = if (Build.VERSION.SDK_INT >= 33) directionPad[key.key] else null
                if (pad == null) throw PhoneException("No text field has the keyboard, so there is nowhere to press $combo.")
                repeat(repeat) {
                    service.performGlobalAction(pad)
                    delay(60)
                }
            }
        }
    }

    override suspend fun press(button: PhoneButton) {
        val action = when (button) {
            PhoneButton.BACK -> AccessibilityService.GLOBAL_ACTION_BACK
            PhoneButton.HOME -> AccessibilityService.GLOBAL_ACTION_HOME
            PhoneButton.RECENTS -> AccessibilityService.GLOBAL_ACTION_RECENTS
            PhoneButton.NOTIFICATIONS -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            PhoneButton.QUICK_SETTINGS -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
        }
        actedAt = SystemClock.uptimeMillis()
        if (!service.performGlobalAction(action)) throw PhoneException("The phone didn't respond to that button.")
    }

    // endregion

    // region Apps and links

    override suspend fun openApp(name: String): String {
        val apps = installedApps()
        val app = AppMatcher.find(name, apps) ?: throw PhoneException(
            "There is no app called \"$name\" on this phone. Installed apps: ${apps.joinToString { it.label }}.",
        )
        val open = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(app.packageName, app.activity)
            .addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        start(open, app.label)
        waitUntil(5_000) { service.rootInActiveWindow?.packageName == app.packageName }
        return app.label
    }

    private fun installedApps(): List<InstalledApp> {
        val packages = service.packageManager
        return packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .filter { it.activityInfo.packageName != service.packageName }
            .map { InstalledApp(it.loadLabel(packages).toString(), it.activityInfo.packageName, it.activityInfo.name) }
            .distinctBy { it.label to it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    override suspend fun openLink(url: String) {
        val link = Uri.parse(url.trim())
        val scheme = link.scheme?.lowercase()
        val action = when (scheme) {
            "http", "https", "geo" -> Intent.ACTION_VIEW
            "tel" -> Intent.ACTION_DIAL
            "sms", "smsto", "mailto" -> Intent.ACTION_SENDTO
            else -> throw PhoneException("Only https, http, geo, tel, sms and mailto links can be opened.")
        }
        val open = Intent(action, link.normalizeScheme())
        if (scheme == "sms" || scheme == "smsto") {
            // Messaging apps differ in where they look for the text.
            Uri.parse("sms://x?${link.encodedSchemeSpecificPart.substringAfter('?', "")}")
                .getQueryParameter("body")?.let { open.putExtra("sms_body", it) }
        }
        val before = reader.layout()
        start(open, "that link")
        waitUntil(3_000) { !reader.layout().hasSameApps(before) }
    }

    /** Waits for what was just opened to appear, so that the next screenshot isn't of the old screen. */
    private suspend fun waitUntil(atMost: Long, isThere: () -> Boolean) {
        val giveUpAt = SystemClock.uptimeMillis() + atMost
        while (!isThere() && SystemClock.uptimeMillis() < giveUpAt) delay(100)
    }

    private fun start(intent: Intent, what: String) {
        actedAt = SystemClock.uptimeMillis()
        try {
            service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            throw PhoneException("Nothing on this phone can open $what.")
        } catch (_: SecurityException) {
            throw PhoneException("The phone doesn't allow other apps to open $what.")
        }
    }

    // endregion

    private companion object {
        const val SCREENSHOT_QUALITY = 70
        const val ZOOM_QUALITY = 85
        const val LEAST_QUALITY = 25

        /** Claude's apps take up to 150,000 characters per answer, which is a little more than this as text. */
        const val MAX_JPEG_BYTES = 100_000
        const val MIN_ZOOM = 32

        const val LABEL_MS = 3_000L
        const val READING_MS = 20_000L
        const val HIDDEN_CHECKS = 4

        /** How far one unit of scrolling moves, as a part of the screen. */
        const val SCROLL_UNIT = 0.08f

        val directionPad = mapOf(
            Key.UP to AccessibilityService.GLOBAL_ACTION_DPAD_UP,
            Key.DOWN to AccessibilityService.GLOBAL_ACTION_DPAD_DOWN,
            Key.LEFT to AccessibilityService.GLOBAL_ACTION_DPAD_LEFT,
            Key.RIGHT to AccessibilityService.GLOBAL_ACTION_DPAD_RIGHT,
            Key.ENTER to AccessibilityService.GLOBAL_ACTION_DPAD_CENTER,
        )
    }
}
