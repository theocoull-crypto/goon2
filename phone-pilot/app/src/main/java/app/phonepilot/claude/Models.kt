package app.phonepilot.claude

/** Prices are US dollars per million tokens, from Anthropic's price list in December 2026. */
data class Price(val input: Double, val output: Double, val cacheRead: Double, val cacheWrite: Double)

enum class ClaudeModel(
    val id: String,
    val label: String,
    val price: Price,
    /** For models that cost more once the conversation is longer than 100,000 tokens. */
    val longPrice: Price = price,
    /** Whether another Claude model may step in when this one declines, and progress notes can be requested. */
    val hasExtras: Boolean = true,
) {
    OPUS("claude-opus-5-6", "Opus 5.6", Price(4.0, 20.0, 0.20, 5.0)),
    SONNET("claude-sonnet-5-6", "Sonnet 5.6", Price(2.0, 10.0, 0.10, 2.50)),
    HAIKU(
        "claude-haiku-5-5",
        "Haiku 5.5",
        Price(0.10, 0.50, 0.01, 0.125),
        longPrice = Price(0.50, 2.50, 0.05, 0.625),
        hasExtras = false,
    ),
    ;

    companion object {
        val DEFAULT = OPUS

        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/** Running total of what a conversation has used. */
data class Spend(val inputTokens: Long = 0, val outputTokens: Long = 0, val dollars: Double = 0.0) {

    fun plus(model: ClaudeModel, fresh: Long, cacheWrite: Long, cacheRead: Long, output: Long): Spend {
        val prompt = fresh + cacheWrite + cacheRead
        val price = if (prompt > 100_000) model.longPrice else model.price
        val cost = fresh * price.input + cacheWrite * price.cacheWrite + cacheRead * price.cacheRead +
            output * price.output
        return Spend(inputTokens + prompt, outputTokens + output, dollars + cost / 1_000_000)
    }
}
