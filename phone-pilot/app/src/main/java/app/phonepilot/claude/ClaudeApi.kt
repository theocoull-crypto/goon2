package app.phonepilot.claude

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.errors.BadRequestException
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral
import com.anthropic.models.beta.messages.BetaComputerToolset20260801
import com.anthropic.models.beta.messages.BetaMessage
import com.anthropic.models.beta.messages.BetaMessageParam
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaThinkingConfigAdaptive
import com.anthropic.models.beta.messages.MessageCreateParams
import java.time.Duration
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible

/** Sends a conversation to Claude and returns the next message. */
interface MessagesApi {
    val model: ClaudeModel

    /** [onWait] is told what is wrong while a request is waiting to be tried again. */
    suspend fun send(history: List<BetaMessageParam>, onWait: (String) -> Unit): BetaMessage
}

class ClaudeApi(
    apiKey: String,
    override val model: ClaudeModel,
    askFirst: Boolean,
    baseUrl: String? = null,
    /** How long to wait before each new try when Claude can't be reached. */
    private val retryWaits: List<Duration> = listOf(5L, 15L, 30L, 60L).map(Duration::ofSeconds),
) : MessagesApi, AutoCloseable {

    /**
     * How much the request asks for. The richer styles use newer options of the API. If it stops accepting one of them,
     * the first request of a conversation falls back to a plainer style instead of leaving the app useless.
     */
    private enum class Style { FULL, NO_BETAS, PLAIN }

    private var style = if (model.hasExtras) Style.FULL else Style.NO_BETAS
    private val system = Toolbox.systemPrompt(askFirst)
    private val tools = Toolbox.phoneTools(askFirst)
    private val client: AnthropicClient = client(apiKey, baseUrl)

    override suspend fun send(history: List<BetaMessageParam>, onWait: (String) -> Unit): BetaMessage {
        val waits = retryWaits.iterator()
        while (true) {
            try {
                return request(history)
            } catch (e: BadRequestException) {
                val plainer = Style.entries.getOrNull(style.ordinal + 1)
                if (history.size > 1 || plainer == null || FriendlyError.isAboutAccount(e)) throw e
                style = plainer
            } catch (e: Exception) {
                // When the user stops the task, the request that was cut off fails as if the connection broke.
                currentCoroutineContext().ensureActive()
                if (!FriendlyError.isTemporary(e) || !waits.hasNext()) throw e
                val wait = waits.next()
                onWait("${FriendlyError.describe(e)} Trying again in ${wait.seconds} seconds.")
                delay(wait.toMillis())
            }
        }
    }

    private suspend fun request(history: List<BetaMessageParam>): BetaMessage {
        val params = params(history)
        return runInterruptible(Dispatchers.IO) { client.beta().messages().create(params) }
    }

    internal fun params(history: List<BetaMessageParam>): MessageCreateParams {
        val toolset = BetaComputerToolset20260801.builder()
        val builder = MessageCreateParams.builder()
            .model(model.id)
            .maxTokens(16_000)
            .system(system)
            .messages(history)
        if (style != Style.PLAIN) {
            toolset.configs(Toolbox.fingerOnly)
            builder
                .cacheControl(BetaCacheControlEphemeral.builder().build())
                .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.MEDIUM).build())
        }
        when (style) {
            Style.FULL -> builder
                // "Updates" returns the short notes Claude writes between its actions, for the status box.
                .thinking(thinking(BetaThinkingConfigAdaptive.Display.UPDATES))
                .addBeta("thinking-display-updates-2026-08-18")
                // Lets another Claude model step in when this one wrongly declines a harmless task.
                .fallbacksDefault()
                .addBeta("server-side-fallback-2026-07-01")
            Style.NO_BETAS -> builder.thinking(thinking(BetaThinkingConfigAdaptive.Display.SUMMARIZED))
            Style.PLAIN -> Unit
        }
        builder.addTool(toolset.build())
        tools.forEach(builder::addTool)
        return builder.build()
    }

    private fun thinking(display: BetaThinkingConfigAdaptive.Display) =
        BetaThinkingConfigAdaptive.builder().display(display).build()

    override fun close() = close(client)

    companion object {
        private fun client(apiKey: String, baseUrl: String?): AnthropicClient = AnthropicOkHttpClient.builder()
            .apiKey(apiKey)
            .apply { if (baseUrl != null) baseUrl(baseUrl) }
            .timeout(Duration.ofMinutes(5))
            .build()

        /**
         * Closes the connection on a thread of its own. An encrypted connection says goodbye to the server when it is
         * closed, and Android ends apps that use the network on the main thread.
         */
        private fun close(client: AnthropicClient) {
            thread(name = "close-connection") { client.close() }
        }

        /** Checks a key by asking for a model's details, which is free. Throws the API's error when it doesn't work. */
        suspend fun check(apiKey: String, model: ClaudeModel, baseUrl: String?) {
            val client = client(apiKey, baseUrl)
            try {
                runInterruptible(Dispatchers.IO) { client.models().retrieve(model.id) }
            } finally {
                close(client)
            }
        }
    }
}
