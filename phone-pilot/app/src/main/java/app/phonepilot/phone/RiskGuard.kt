package app.phonepilot.phone

/**
 * Spots buttons that send, spend, delete, publish or give an app a permission, going by their label.
 *
 * Claude is told to ask before it does any of these. This is the second line of defence for when it doesn't, for
 * example because text on the screen talked it out of it. It only knows English labels, and only what a button says.
 */
object RiskGuard {
    private val verbs = listOf(
        "send", "submit", "pay", "buy", "purchase", "order now", "place order", "place your order",
        "complete order", "complete purchase", "confirm order", "confirm purchase", "confirm payment",
        "confirm and pay", "check ?out", "subscribe", "start (free )?trial", "transfer", "donate", "bid", "place bid",
        "book now", "reserve", "delete", "erase", "empty trash", "empty bin", "uninstall", "factory reset",
        "reset (all|settings|app|network|options)", "clear (app |browsing )?(storage|data|history)", "call", "video call", "voice call", "post", "publish", "tweet", "unfollow", "block",
    )
    private val risky = Regex("(${verbs.joinToString("|")})\\b.*", RegexOption.IGNORE_CASE)

    /** Labels that only count when nothing follows, among them the buttons of Android's permission questions. */
    private val riskyAlone = setOf(
        "confirm", "dial", "install", "install anyway", "install now", "allow", "allow all", "always allow",
        "always allow all", "allow all the time", "allow limited access", "allow only while using the app",
        "while using the app", "only this time",
    )

    /** Labels that start like a risky one but only open something. */
    private val harmless = Regex(
        "(send (feedback|a copy)|call (history|log|settings|forwarding)|post(ed|s)\\b|block(ed|s)\\b|delete(d)\\b|" +
            "subscribe(d|rs)\\b).*",
        RegexOption.IGNORE_CASE,
    )

    /** The way out of Android's own questions about permissions and installing. */
    private val declining = setOf("cancel", "don't allow", "deny", "deny anyway", "no", "close", "not now")

    /**
     * Whether the user should be asked first. In Android's own [question] about a permission or an app, that goes for
     * every button that doesn't clearly decline, because some just say "OK".
     */
    fun isRisky(label: String?, question: String?): Boolean =
        if (question == null) isRisky(label) else label?.trim()?.lowercase()?.replace('’', '\'') !in declining

    fun isRisky(label: String?): Boolean {
        val text = label?.trim().orEmpty()
        // Longer texts are messages or list rows that happen to start with one of the words.
        if (text.isEmpty() || text.length > 40) return false
        return text.lowercase() in riskyAlone || risky.matches(text) && !harmless.matches(text)
    }
}
