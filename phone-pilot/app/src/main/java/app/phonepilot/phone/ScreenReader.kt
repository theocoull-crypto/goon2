package app.phonepilot.phone

import android.content.pm.PackageManager
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** Reads the text and controls on the screen through Android's accessibility tree. */
class ScreenReader(private val service: PilotService) {

    /** The windows on screen from front to back, without this app's own status box. */
    private fun windows(): List<AccessibilityWindowInfo> = service.windows
        .filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
        .sortedByDescending { it.layer }

    fun layout() = Layout(windows())

    /** Which windows were where at one moment, to tell whether the screen is still the one Claude saw. */
    class Layout(windows: List<AccessibilityWindowInfo>) {
        private val places = windows.map { it.id to it.bounds() }
        // Floating videos may move by themselves.
        private val apps = windows
            .filter { it.isApp && !it.isInPictureInPictureMode }
            .map { it.id to it.bounds() }
            .toSet()
        private val keyboard = windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }

        fun hasSameApps(other: Layout) = apps == other.apps && keyboard == other.keyboard

        /**
         * What has happened since [then] that could make a touch at this point land on something else, or null. Windows
         * elsewhere don't matter: the handles of a text cursor, for example, are windows that vanish by themselves.
         */
        fun changeSince(then: Layout, x: Int, y: Int): String? = when {
            keyboard && !then.keyboard -> "the keyboard has opened"
            then.keyboard && !keyboard -> "the keyboard has closed"
            windowAt(x, y) != then.windowAt(x, y) -> "something else has opened or closed there"
            else -> null
        }

        /**
         * True beside an open menu or dialog, where a touch does nothing except perhaps close it. Android leaves out the
         * windows behind it, because they can't be touched at the moment.
         */
        fun isBesideMenu(x: Int, y: Int) = apps.isNotEmpty() && windowAt(x, y) == null

        /** The window in front at a point: an app, or for example a notification that has just come in over it. */
        private fun windowAt(x: Int, y: Int) = places.firstOrNull { (_, bounds) -> bounds.contains(x, y) }
    }

    /** One line for each thing on screen that has text or can be used, with its centre in Claude's coordinates. */
    fun read(map: ScreenMap): String {
        val lines = ArrayList<String>()
        // The status and navigation bars come last, because they are rarely what matters.
        for (window in windows().sortedBy { it.type == AccessibilityWindowInfo.TYPE_SYSTEM }) {
            if (window.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                lines += "[On-screen keyboard is open]"
                continue
            }
            val root = window.root
            if (root == null) {
                val title = window.title.clean() ?: continue
                if (window.isApp) lines += "[$title]\n(Nothing in this window can be read. Go by the screenshot.)"
                continue
            }
            val before = lines.size
            collect(root, map, lines, insideLabelled = false)
            if (lines.size > before) lines.add(before, "[${windowName(window, root)}]")
            if (lines.size > MAX_LINES) break
        }
        if (lines.isEmpty()) return "Nothing on the screen can be read as text. Go by the screenshot instead."
        val shown = lines.take(MAX_LINES)
        val rest = if (lines.size > MAX_LINES) "\n(There is more. Scroll or open the part you need.)" else ""
        return shown.joinToString("\n") + rest
    }

    private fun windowName(window: AccessibilityWindowInfo, root: AccessibilityNodeInfo): String {
        val title = window.title?.toString()?.trim().orEmpty()
        val app = root.packageName?.toString().orEmpty()
        return when {
            window.type == AccessibilityWindowInfo.TYPE_SYSTEM -> "System: ${title.ifEmpty { app }}"
            title.isEmpty() -> app
            else -> "$title, $app"
        }
    }

    private fun collect(node: AccessibilityNodeInfo, map: ScreenMap, lines: MutableList<String>, insideLabelled: Boolean) {
        if (lines.size > MAX_LINES || !node.isVisibleToUser) return
        val usable = node.isClickable || node.isLongClickable || node.isEditable || node.isCheckable
        val ownText = ownText(node)
        // A button without its own text is described by the text inside it, which then isn't listed again.
        val label = ownText ?: if (usable) textInside(node) else null
        val listed = label != null && !(insideLabelled && !usable) || usable && !insideLabelled
        if (listed) lines += describe(node, label, map)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collect(child, map, lines, insideLabelled || listed && usable && ownText == null)
        }
    }

    private fun describe(node: AccessibilityNodeInfo, label: String?, map: ScreenMap): String {
        val bounds = Rect().also(node::getBoundsInScreen)
        val kind = when {
            node.isPassword -> "password field"
            node.isEditable -> "text field"
            node.isCheckable -> "switch or checkbox"
            node.isClickable -> "button"
            node.isLongClickable -> "item"
            else -> "text"
        }
        val states = buildList {
            if (node.isCheckable) add(if (node.isChecked) "on" else "off")
            if (node.isSelected) add("selected")
            if (node.isFocused && node.isEditable) add("has the keyboard")
            if (!node.isEnabled) add("disabled")
        }
        val name = when {
            node.isEditable -> fieldName(node)
            label == null -> withoutLabel(node)
            else -> " \"$label\""
        }
        val state = if (states.isEmpty()) "" else " [${states.joinToString(", ")}]"
        return "$kind$name$state at (${map.toShotX(bounds.centerX())}, ${map.toShotY(bounds.centerY())})"
    }

    /** What a text field is for, and what is in it. */
    private fun fieldName(node: AccessibilityNodeInfo): String {
        val hint = node.hintText.clean() ?: node.labeledBy?.text.clean() ?: node.contentDescription.clean()
        val value = if (node.isShowingHintText) null else node.text.clean()
        val name = if (hint == null) withoutLabel(node) else " \"$hint\""
        return when {
            node.isPassword -> name
            value == null -> "$name, empty"
            else -> "$name, contains \"$value\""
        }
    }

    private fun withoutLabel(node: AccessibilityNodeInfo) =
        node.viewIdResourceName?.substringAfterLast('/')?.let { " (no label, id $it)" } ?: " (no label)"

    private fun ownText(node: AccessibilityNodeInfo): String? =
        if (node.isPassword) null else node.text.clean() ?: node.contentDescription.clean()

    private fun textInside(node: AccessibilityNodeInfo, depth: Int = 0): String? {
        val parts = ArrayList<String>()
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (!child.isVisibleToUser) continue
            // A control inside this one is listed on its own line.
            if (child.isClickable || child.isEditable) continue
            (ownText(child) ?: if (depth < 6) textInside(child, depth + 1) else null)?.let(parts::add)
        }
        return parts.distinct().joinToString(", ").clean()
    }

    /** The control at a point on the real screen, or null. */
    fun controlAt(x: Int, y: Int): Control? {
        val window = windowAt(x, y) ?: return null
        if (window.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) return null
        val path = window.root?.let { pathTo(it, x, y) } ?: return null
        val control = path.lastOrNull { it.isClickable || it.isCheckable || it.isEditable } ?: path.last()
        val label = ownText(control) ?: textInside(control) ?: ownText(path.last())
        val app = if (window.isApp) appName(path.first()) else null
        return Control(label, app, androidQuestion(path.first()))
    }

    /** The question in one of Android's own windows for permissions and installs, which are apps with obscure names. */
    private fun androidQuestion(root: AccessibilityNodeInfo): String? {
        val owner = root.packageName?.toString().orEmpty()
        if (!owner.endsWith("permissioncontroller") && !owner.endsWith("packageinstaller")) return null
        val texts = ArrayList<String>()
        fun look(node: AccessibilityNodeInfo) {
            if (!node.isVisibleToUser) return
            if (!node.isClickable) ownText(node)?.let(texts::add)
            for (i in 0 until node.childCount) node.getChild(i)?.let(::look)
        }
        look(root)
        return texts.distinct().joinToString(" ").clean()?.take(MAX_QUESTION)
    }

    /** The window at a point if Android hides its contents from this app, or null. */
    fun hiddenWindowAt(x: Int, y: Int): ProtectedWindow? =
        windowAt(x, y)?.takeIf { it.isApp && it.root == null }?.let { ProtectedWindow(it.id, it.title.clean()) }

    /** Whether a window is still there with the same title. */
    fun isOpen(window: ProtectedWindow): Boolean =
        windows().any { it.id == window.id && it.title.clean() == window.title }

    /** The text field at a point, or null when there is something else. */
    fun fieldAt(x: Int, y: Int): AccessibilityNodeInfo? =
        windowAt(x, y)?.root?.let { pathTo(it, x, y) }?.lastOrNull { it.isEditable }

    /** True when a point is on this app's own screens. */
    fun isOwnScreen(x: Int, y: Int): Boolean = windowAt(x, y)?.root?.packageName == service.packageName

    private fun appName(node: AccessibilityNodeInfo): String? {
        val packages = service.packageManager
        return try {
            packages.getApplicationInfo(node.packageName?.toString().orEmpty(), 0).loadLabel(packages).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    /** The area a finger has to stay in to scroll what is at a point, or null when nothing there says it scrolls. */
    fun scrollAreaAt(x: Int, y: Int): Rect? {
        val root = windowAt(x, y)?.root ?: return null
        return pathTo(root, x, y)?.lastOrNull { it.isScrollable }?.let { Rect().also(it::getBoundsInScreen) }
    }

    private fun windowAt(x: Int, y: Int): AccessibilityWindowInfo? = windows().firstOrNull { it.bounds().contains(x, y) }

    /** From the window's root down to the smallest visible node at a point. */
    private fun pathTo(root: AccessibilityNodeInfo, x: Int, y: Int): List<AccessibilityNodeInfo>? {
        val bounds = Rect().also(root::getBoundsInScreen)
        if (!root.isVisibleToUser || !bounds.contains(x, y)) return null
        // Later children are drawn on top of earlier ones.
        for (i in root.childCount - 1 downTo 0) {
            val child = root.getChild(i) ?: continue
            pathTo(child, x, y)?.let { return listOf(root) + it }
        }
        return listOf(root)
    }

    /** On one line and not too long, or null when there is nothing in it. */
    private fun CharSequence?.clean(): String? {
        val line = this?.trim()?.replace(Regex("\\s+"), " ").orEmpty()
        return if (line.length <= MAX_TEXT) line.ifEmpty { null } else line.take(MAX_TEXT) + "…"
    }

    private companion object {
        const val MAX_LINES = 250
        const val MAX_TEXT = 300
        const val MAX_QUESTION = 160

        val AccessibilityWindowInfo.isApp get() = type == AccessibilityWindowInfo.TYPE_APPLICATION

        fun AccessibilityWindowInfo.bounds() = Rect().also(::getBoundsInScreen)
    }
}
