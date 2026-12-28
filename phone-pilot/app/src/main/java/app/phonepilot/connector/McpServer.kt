package app.phonepilot.connector

import app.phonepilot.phone.Shot
import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** What Claude gets back from one tool call. */
class Reply(val text: String, val shot: Shot? = null, val failed: Boolean = false)

/**
 * The connector itself: speaks the Model Context Protocol, which is how Claude's apps talk to services outside.
 *
 * Every request stands on its own, so there is no session to keep or to lose when the phone goes offline for a moment.
 */
class McpServer(
    private val scope: CoroutineScope,
    private val version: String,
    private val key: () -> String,
    private val call: suspend (tool: String, arguments: Arguments) -> Reply,
    /** Claude has been in touch, with the right key. */
    private val onContact: () -> Unit = {},
    private val patienceMs: Long = 8_000,
) {
    suspend fun answer(request: Request): Response {
        if (request.path == "/" && request.method == "GET") return Response.Whole(200, "Phone Pilot is running.")
        if (request.path.trimEnd('/') != PATH) return Response.Whole(404, "There is nothing here.")
        if (!hasKey(request)) {
            return Response.Whole(401, "The key is missing or wrong.", headers = mapOf("WWW-Authenticate" to "Bearer"))
        }
        if (request.method != "POST") return Response.Whole(405, headers = mapOf("Allow" to "POST"))
        val message = try {
            JSONObject(String(request.body))
        } catch (_: JSONException) {
            return json(error(JSONObject.NULL, -32700, "This is not a JSON-RPC message."), status = 400)
        }
        onContact()
        val id = message.opt("id")
        val method = message.opt("method") as? String
        // Notifications need no answer.
        if (method == null || id == null || id == JSONObject.NULL) return Response.Whole(202)
        val parameters = message.optJSONObject("params") ?: JSONObject()
        return when (method) {
            "initialize" -> json(result(id, introduction(parameters)))
            "ping" -> json(result(id, JSONObject()))
            "tools/list" -> json(result(id, JSONObject().put("tools", Tools.list())))
            "tools/call" -> runTool(request, id, parameters)
            else -> json(error(id, -32601, "Phone Pilot has no method $method."))
        }
    }

    /** People may choose another way to send the key, or type it by hand, so be generous about its form. */
    private fun hasKey(request: Request): Boolean {
        val wanted = plain(key())
        return listOf("authorization", "x-api-key", "x-auth-token").any { header ->
            val sent = request.headers[header]?.trim().orEmpty()
            val value = if (sent.startsWith("Bearer ", ignoreCase = true)) sent.drop(7) else sent
            MessageDigest.isEqual(plain(value).toByteArray(), wanted.toByteArray())
        }
    }

    private fun plain(key: String) = key.filter { it.isLetterOrDigit() }.lowercase()

    private fun introduction(parameters: JSONObject): JSONObject {
        val wanted = parameters.optString("protocolVersion")
        return JSONObject()
            .put("protocolVersion", if (wanted in VERSIONS) wanted else VERSIONS.first())
            .put("capabilities", JSONObject().put("tools", JSONObject()))
            .put("serverInfo", JSONObject().put("name", "phone-pilot").put("title", "Phone Pilot").put("version", version))
            .put("instructions", Tools.INSTRUCTIONS)
    }

    private suspend fun runTool(request: Request, id: Any, parameters: JSONObject): Response {
        val work = scope.async {
            val reply = try {
                call(parameters.optString("name"), Arguments(parameters.optJSONObject("arguments") ?: JSONObject()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Reply("Phone Pilot ran into a problem: ${e.message ?: e.javaClass.simpleName}", failed = true)
            }
            result(id, content(reply))
        }
        withTimeoutOrNull(patienceMs) { work.await() }?.let { return json(it) }
        if ("text/event-stream" !in request.headers["accept"].orEmpty()) return json(work.await())
        // Waiting for the user can take minutes. A sign of life now and then keeps the connection open.
        return Response.Stream("text/event-stream") { send ->
            try {
                while (true) {
                    val done = withTimeoutOrNull(patienceMs) { work.await() }
                    if (done != null) {
                        send("event: message\ndata: $done\n\n")
                        break
                    }
                    send(": still working\n\n")
                }
            } finally {
                // When Claude has hung up, there is nobody left to do it for.
                work.cancel()
            }
        }
    }

    private fun content(reply: Reply): JSONObject {
        val parts = JSONArray().put(JSONObject().put("type", "text").put("text", reply.text))
        reply.shot?.let { shot ->
            parts.put(
                JSONObject()
                    .put("type", "image")
                    .put("data", Base64.getEncoder().encodeToString(shot.jpeg))
                    .put("mimeType", "image/jpeg"),
            )
        }
        return JSONObject().put("content", parts).put("isError", reply.failed)
    }

    private fun result(id: Any, result: JSONObject) = JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result)

    private fun error(id: Any, code: Int, message: String) = JSONObject()
        .put("jsonrpc", "2.0")
        .put("id", id)
        .put("error", JSONObject().put("code", code).put("message", message))

    private fun json(message: JSONObject, status: Int = 200) =
        Response.Whole(status, message.toString(), "application/json")

    companion object {
        const val PATH = "/mcp"

        /** The versions of the protocol that this works with, newest first. */
        private val VERSIONS = listOf("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05")
    }
}
