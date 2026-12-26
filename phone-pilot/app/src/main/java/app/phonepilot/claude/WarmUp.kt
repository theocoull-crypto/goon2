package app.phonepilot.claude

import com.anthropic.core.jsonMapper
import com.anthropic.models.beta.messages.BetaBase64ImageSource
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaImageBlockParam
import com.anthropic.models.beta.messages.BetaMessage
import com.anthropic.models.beta.messages.BetaMessageParam
import com.anthropic.models.beta.messages.BetaToolResultBlockParam
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Loads the API library before it is needed. That takes seconds on a slow phone, so it happens while the user is still
 * typing the task instead of after they have tapped Start.
 */
object WarmUp {
    private val started = AtomicBoolean()

    fun run() {
        if (!started.compareAndSet(false, true)) return
        try {
            goThroughOneStep()
        } catch (_: Exception) {
            // Nothing depends on this. If something is really wrong, the first request says so.
        }
    }

    /** Reads an answer and writes the request that would follow it, like a real step, but sends nothing. */
    internal fun goThroughOneStep(): ByteArray {
        val json = jsonMapper()
        val answer = json.readValue(ANSWER, BetaMessage::class.java)
        val picture = BetaImageBlockParam.builder()
            .source(BetaBase64ImageSource.builder().mediaType(BetaBase64ImageSource.MediaType.IMAGE_JPEG).data("").build())
            .build()
        val result = BetaToolResultBlockParam.builder()
            .toolUseId("1")
            .toolsetName("computer")
            .contentOfBlocks(listOf(BetaToolResultBlockParam.Content.Block.ofImage(picture)))
            .build()
        val history = listOf(
            BetaMessageParam.ofUserOfContentBlockParams(listOf(BetaContentBlockParam.ofText(""))),
            answer.toParam(),
            BetaMessageParam.ofUserOfContentBlockParams(listOf(BetaContentBlockParam.ofToolResult(result))),
        )
        return ClaudeApi("none", ClaudeModel.entries.first(), askFirst = true).use { api ->
            json.writeValueAsBytes(api.params(history)._body())
        }
    }

    private const val ANSWER = """{"id":"1","type":"message","role":"assistant","model":"","stop_reason":"tool_use",
        "content":[{"type":"thinking","thinking":"","signature":""},
        {"type":"tool_use","id":"1","name":"left_click","toolset_name":"computer","input":{"coordinate":[1,1]}}],
        "usage":{"input_tokens":1,"output_tokens":1,"cache_read_input_tokens":1,"cache_creation_input_tokens":1}}"""
}
