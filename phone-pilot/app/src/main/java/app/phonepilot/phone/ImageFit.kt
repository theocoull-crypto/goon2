package app.phonepilot.phone

import kotlin.math.max
import kotlin.math.roundToInt

data class Dimensions(val width: Int, val height: Int)

/**
 * Picks the size screenshots are sent at.
 *
 * The API rejects computer-use screenshots that are over its limits instead of shrinking them, and Claude answers with
 * coordinates in the picture it was given, so the app has to choose the size and convert the coordinates back.
 * The limits here are below the API's own (2576 px and 4784 tokens): phone text is still easy to read at this size and
 * each step is cheaper, faster and uses less mobile data.
 */
object ImageFit {
    private const val PATCH = 28
    const val MAX_EDGE = 1568
    const val MAX_TOKENS = 1568

    fun tokens(width: Int, height: Int): Int = patches(width) * patches(height)

    fun fit(width: Int, height: Int, maxEdge: Int = MAX_EDGE, maxTokens: Int = MAX_TOKENS): Dimensions {
        require(width > 0 && height > 0) { "Empty image: ${width}x$height" }
        if (fits(width, height, maxEdge, maxTokens)) return Dimensions(width, height)
        if (height > width) {
            val turned = fit(height, width, maxEdge, maxTokens)
            return Dimensions(turned.height, turned.width)
        }
        fun heightFor(w: Int) = max((w.toDouble() * height / width).roundToInt(), 1)
        var low = 1
        var high = width
        while (low + 1 < high) {
            val middle = (low + high) / 2
            if (fits(middle, heightFor(middle), maxEdge, maxTokens)) low = middle else high = middle
        }
        return Dimensions(low, heightFor(low))
    }

    private fun fits(width: Int, height: Int, maxEdge: Int, maxTokens: Int) =
        patches(width) * PATCH <= maxEdge && patches(height) * PATCH <= maxEdge && tokens(width, height) <= maxTokens

    private fun patches(pixels: Int) = (pixels + PATCH - 1) / PATCH
}

/** Converts between the picture Claude sees and the real screen. */
data class ScreenMap(val shotWidth: Int, val shotHeight: Int, val realWidth: Int, val realHeight: Int) {

    fun contains(x: Int, y: Int) = x in 0..shotWidth && y in 0..shotHeight

    /** The middle of the picture's pixel, on the real screen, kept inside it. */
    fun toRealX(x: Int): Float = ((x + 0.5f) * realWidth / shotWidth).coerceIn(0f, realWidth - 1f)

    fun toRealY(y: Int): Float = ((y + 0.5f) * realHeight / shotHeight).coerceIn(0f, realHeight - 1f)

    fun toShotX(x: Int): Int = ((x + 0.5f) * shotWidth / realWidth).toInt().coerceIn(0, shotWidth - 1)

    fun toShotY(y: Int): Int = ((y + 0.5f) * shotHeight / realHeight).toInt().coerceIn(0, shotHeight - 1)
}
