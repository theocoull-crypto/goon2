package app.phonepilot

import app.phonepilot.connector.McpServer
import app.phonepilot.connector.Reply
import app.phonepilot.connector.WebServer
import app.phonepilot.phone.Shot
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The connector as Claude sees it from outside, over a real connection. */
class ConnectorTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var contacts = 0
    private val hungUp = CompletableDeferred<Unit>()

    private val connector = McpServer(
        scope,
        version = "test",
        key = { "abcd-efgh-jkmn" },
        call = { tool, arguments ->
            when (tool) {
                "slow" -> {
                    delay(700)
                    Reply("Finally.")
                }
                "forever" -> try {
                    delay(60_000)
                    Reply("Never.")
                } finally {
                    hungUp.complete(Unit)
                }
                "broken" -> error("Oops")
                else -> Reply("$tool ${arguments.text("a")}", Shot(byteArrayOf(1, 2, 3), 10, 10))
            }
        },
        onContact = { contacts++ },
        patienceMs = 200,
    )
    private val server = WebServer(scope, 0, connector::answer)

    @After
    fun close() {
        server.close()
        scope.cancel()
    }

    private class Answer(val status: Int, val body: String, val type: String?)

    private fun send(
        body: String?,
        method: String = if (body == null) "GET" else "POST",
        path: String = "/mcp",
        headers: Map<String, String> = mapOf("Authorization" to "Bearer abcd-efgh-jkmn"),
        chunked: Boolean = false,
    ): Answer {
        val connection = URL("http://127.0.0.1:${server.port}$path").openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.setRequestProperty("Accept", "application/json, text/event-stream")
        headers.forEach(connection::setRequestProperty)
        if (body != null) {
            connection.doOutput = true
            if (chunked) connection.setChunkedStreamingMode(5)
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val status = connection.responseCode
        val stream = if (status < 400) connection.inputStream else connection.errorStream
        return Answer(status, stream?.use { String(it.readBytes()) }.orEmpty(), connection.contentType)
    }

    private fun call(tool: String, arguments: String = "{}") =
        """{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"$tool","arguments":$arguments}}"""

    @Test
    fun `introduces itself in a version the other side knows`() {
        fun version(wanted: String) = JSONObject(
            send("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"$wanted"}}""").body,
        ).getJSONObject("result").getString("protocolVersion")
        assertEquals("2025-06-18", version("2025-06-18"))
        assertEquals("2025-11-25", version("2099-01-01"))
        assertEquals(202, send("""{"jsonrpc":"2.0","method":"notifications/initialized"}""").status)
        assertTrue(contacts > 0)
    }

    @Test
    fun `lets nobody in without the key`() {
        for (headers in listOf(emptyMap(), mapOf("Authorization" to "Bearer wrong"), mapOf("Authorization" to "Bearer "), mapOf("X-Api-Key" to ""))) {
            assertEquals(401, send(call("tap"), headers = headers).status)
        }
        assertEquals(401, send(null, path = "/mcp?key=abcd-efgh-jkmn", headers = emptyMap()).status)
        assertEquals(0, contacts)
        for (headers in listOf(mapOf("Authorization" to "abcdefghjkmn"), mapOf("X-Api-Key" to "ABCD EFGH JKMN"), mapOf("X-Auth-Token" to "abcd-efgh-jkmn"))) {
            assertEquals(200, send("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", headers = headers).status)
        }
    }

    @Test
    fun `answers calls with text and pictures`() {
        val answer = JSONObject(send(call("echo", """{"a":"ä“b"}"""), chunked = true).body)
        assertEquals(7, answer.getInt("id"))
        val result = answer.getJSONObject("result")
        assertFalse(result.getBoolean("isError"))
        val content = result.getJSONArray("content")
        assertEquals("echo ä“b", content.getJSONObject(0).getString("text"))
        assertEquals("AQID", content.getJSONObject(1).getString("data"))
        assertEquals("image/jpeg", content.getJSONObject(1).getString("mimeType"))
    }

    @Test
    fun `keeps the line open during a long step`() {
        val answer = send(call("slow"))
        assertEquals("text/event-stream", answer.type)
        assertTrue(answer.body.startsWith(": still working\n\n"))
        val data = answer.body.lines().single { it.startsWith("data: ") }.removePrefix("data: ")
        assertTrue(JSONObject(data).getJSONObject("result").toString().contains("Finally."))
        // Some callers can't take that, and get their answer in one piece.
        val whole = send(call("slow"), headers = mapOf("Authorization" to "Bearer abcd-efgh-jkmn", "Accept" to "application/json"))
        assertEquals("application/json", whole.type)
        assertTrue(whole.body.contains("Finally."))
    }

    @Test
    fun `stops a step when Claude has hung up`() = runBlocking {
        Socket("127.0.0.1", server.port).use { socket ->
            val body = call("forever")
            socket.getOutputStream().write(
                ("POST /mcp HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer abcd-efgh-jkmn\r\nAccept: text/event-stream\r\n" +
                    "Content-Length: ${body.length}\r\n\r\n$body").toByteArray(),
            )
            delay(500)
        }
        withTimeout(5_000) { hungUp.await() }
    }

    @Test
    fun `reports problems without falling over`() {
        assertTrue(send(call("broken")).body.contains("ran into a problem: Oops"))
        assertEquals(400, send("not json").status)
        assertEquals(400, send("[]").status)
        assertTrue(send("""{"jsonrpc":"2.0","id":1,"method":"server/discover"}""").body.contains("-32601"))
        assertEquals(405, send(null).status)
        assertEquals(404, send(null, path = "/.well-known/oauth-protected-resource", headers = emptyMap()).status)
        assertEquals("Phone Pilot is running.", send(null, path = "/", headers = emptyMap()).body)
        Socket("127.0.0.1", server.port).use { socket ->
            socket.getOutputStream().write("POST /mcp HTTP/1.1\r\nContent-Length: 2000000\r\n\r\n".toByteArray())
            assertTrue(socket.getInputStream().bufferedReader().readLine().startsWith("HTTP/1.1 413 "))
        }
        Socket("127.0.0.1", server.port).use { it.getOutputStream().write("rubbish\r\n\r\n".toByteArray()) }
        assertEquals(200, send("""{"jsonrpc":"2.0","id":1,"method":"ping"}""").status)
    }

    @Test
    fun `describes every tool completely`() {
        val tools = JSONObject(send("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""").body).getJSONObject("result").getJSONArray("tools")
        assertEquals(15, tools.length())
        for (i in 0 until tools.length()) {
            val tool = tools.getJSONObject(i)
            val name = tool.getString("name")
            val schema = tool.getJSONObject("inputSchema")
            assertEquals("object", schema.getString("type"))
            val properties = schema.getJSONObject("properties")
            val required = schema.getJSONArray("required")
            for (j in 0 until required.length()) assertTrue(name, properties.has(required.getString(j)))
            assertTrue(name, tool.getString("description").length > 40)
            assertTrue(name, tool.getJSONObject("annotations").has("readOnlyHint"))
        }
    }
}
