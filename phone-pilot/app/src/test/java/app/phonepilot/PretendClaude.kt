package app.phonepilot

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

/**
 * A local stand-in for the Claude API. It plays back prepared answers, and rejects any request that breaks the rules
 * the real API documents, so that a mistake fails a test here instead of a task on someone's phone.
 */
class PretendClaude(private vararg val answers: Answer) : AutoCloseable {
    class Answer(val status: Int, val body: String)

    class Seen(val body: JsonNode, val betas: Set<String>)

    val seen = CopyOnWriteArrayList<Seen>()
    val problems = CopyOnWriteArrayList<String>()

    /** The conversation as the API would remember it: the last request plus the answer to it. */
    private var remembered: List<JsonNode> = emptyList()
    private var fixedParts: List<JsonNode?>? = null
    private var next = 0

    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val betas = request.headers.values("anthropic-beta").flatMap { it.split(',') }.map { it.trim() }.toSet()
                val answer = synchronized(this@PretendClaude) {
                    if (request.requestUrl?.encodedPath == "/v1/messages") {
                        if (request.getHeader("authorization") != "Bearer $KEY") problems += "wrong key"
                        respond(json.readTree(request.body.readUtf8()), betas)
                    } else {
                        Answer(404, error("not_found_error", "${request.path}"))
                    }
                }
                return MockResponse().setResponseCode(answer.status).setHeader("content-type", "application/json").setBody(answer.body)
            }
        }
        start()
    }

    val url = "http://127.0.0.1:${server.port}"

    private fun respond(request: JsonNode, betas: Set<String>): Answer {
        val answer = answers.getOrNull(next++) ?: return Answer(500, error("api_error", "no more answers prepared"))
        seen += Seen(request, betas)
        // Requests the server turns away aren't part of the conversation.
        if (answer.status != 200) return answer
        check(request, betas)
        val reply = json.readTree(answer.body)
        remembered = request["messages"].toList()
        if (reply["stop_reason"].asText() != "refusal") {
            // Wrapped in a list, because Kotlin would otherwise add the message's fields one by one.
            remembered = remembered + listOf(json.createObjectNode().put("role", "assistant").set<JsonNode>("content", reply["content"]))
        }
        return answer
    }

    private fun check(request: JsonNode, betas: Set<String>) {
        fun rule(ok: Boolean, problem: String) {
            if (!ok) problems += "request ${seen.size}: $problem"
        }
        val messages = request["messages"].toList()

        for (forbidden in listOf("tool_choice", "temperature", "top_p", "top_k")) rule(!request.has(forbidden), "has $forbidden")
        rule(messages.first()["role"].asText() == "user", "starts with ${messages.first()["role"]}")
        rule(messages.last()["role"].asText() == "user", "ends with an assistant message")
        if (request.has("fallbacks")) rule("server-side-fallback-2026-07-01" in betas, "fallbacks without its beta")
        if (request.at("/thinking/display").asText() == "updates") {
            rule("thinking-display-updates-2026-08-18" in betas, "updates without its beta")
        }

        val toolsets = request["tools"].filter { it["type"]?.asText() == "computer_toolset_20260801" }
        rule(toolsets.size == 1, "${toolsets.size} toolsets")
        rule(toolsets.all { set -> set.fieldNames().asSequence().all { it in setOf("type", "configs", "cache_control") } }, "bad toolset")
        rule(request["tools"].none { it["name"]?.asText() == "computer" }, "a tool named computer")

        // Nothing that was sent before may change, and Claude's own messages must come back as they were.
        val fixed = listOf(request["system"], request["tools"])
        fixedParts?.let { rule(it == fixed, "system prompt or tools changed") }
        fixedParts = fixed
        rule(messages.take(remembered.size).map(::withoutNulls) == remembered.map(::withoutNulls), "history changed")

        messages.forEachIndexed { i, message ->
            val calls = message["content"].filter { it.isObject && it["type"].asText() == "tool_use" }
            if (message["role"].asText() != "assistant" || calls.isEmpty()) return@forEachIndexed
            val results = messages.getOrNull(i + 1)?.get("content")?.filter { it["type"].asText() == "tool_result" }.orEmpty()
            rule(results.map { it["tool_use_id"] } == calls.map { it["id"] }, "message $i: actions and results don't match up")
            calls.zip(results).forEach { (call, result) ->
                rule(call["toolset_name"] == result["toolset_name"], "result of ${call["name"]} has the wrong toolset")
                val pictures = result["content"].count { it.isObject && it["type"].asText() == "image" }
                val failed = result["is_error"]?.asBoolean() == true
                rule(!failed || pictures == 0, "failed result of ${call["name"]} has a picture")
                val looks = call["name"].asText() in setOf("screenshot", "zoom")
                rule(!looks || failed || pictures == 1, "${call["name"]} has $pictures pictures")
            }
        }
    }

    private fun withoutNulls(node: JsonNode): JsonNode = when {
        node.isObject -> json.createObjectNode().also { copy ->
            node.properties().forEach { (key, value) -> if (!value.isNull) copy.set<JsonNode>(key, withoutNulls(value)) }
        }
        node.isArray -> json.createArrayNode().also { copy -> node.forEach { copy.add(withoutNulls(it)) } }
        else -> node
    }

    override fun close() {
        server.shutdown()
    }

    companion object {
        const val KEY = "test-key"
        val json = ObjectMapper()
        private var ids = 0

        fun text(text: String) = mapOf("type" to "text", "text" to text)

        fun note(text: String) = mapOf("type" to "thinking", "thinking" to text, "signature" to "signature-${ids++}")

        /** One of the computer tools. */
        fun act(name: String, vararg input: Pair<String, Any>) =
            mapOf("type" to "tool_use", "id" to "toolu_${ids++}", "name" to name, "toolset_name" to "computer", "input" to input.toMap())

        /** One of the app's own tools. */
        fun use(name: String, vararg input: Pair<String, Any>) =
            mapOf("type" to "tool_use", "id" to "toolu_${ids++}", "name" to name, "input" to input.toMap())

        fun says(vararg content: Map<String, Any>, stop: String? = null, model: String = "claude-opus-5-6", extra: Map<String, Any?> = emptyMap()) =
            Answer(
                200,
                json.writeValueAsString(
                    mapOf(
                        "id" to "msg_${ids++}", "type" to "message", "role" to "assistant", "model" to model,
                        "content" to content.toList(),
                        "stop_reason" to (stop ?: if (content.any { it["type"] == "tool_use" }) "tool_use" else "end_turn"),
                        "stop_sequence" to null, "stop_details" to null,
                        "usage" to mapOf(
                            "input_tokens" to 100, "output_tokens" to 50,
                            "cache_creation_input_tokens" to 2000, "cache_read_input_tokens" to 5000,
                        ),
                    ) + extra,
                ),
            )

        fun fails(status: Int, type: String, message: String) = Answer(status, error(type, message))

        private fun error(type: String, message: String) =
            json.writeValueAsString(mapOf("type" to "error", "error" to mapOf("type" to type, "message" to message)))
    }
}
