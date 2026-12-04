package dev.smartrequest.mcp

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.smartrequest.model.KeyValue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

/**
 * End-to-end tests for template resolution in MCP requests.
 *
 * Each test stands up a tiny streamable-HTTP MCP server, records what actually arrived, and checks
 * that `{{…}}` templates were resolved before the request left the client.
 */
class McpTemplateVariablesTest {

    private lateinit var server: HttpServer

    /** Request bodies and headers the fake server received, in arrival order. */
    private val bodies = java.util.Collections.synchronizedList(ArrayList<String>())
    private val authHeaders = java.util.Collections.synchronizedList(ArrayList<String?>())

    @BeforeEach
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/mcp") { exchange -> handleMcp(exchange) }
        server.start()
        bodies.clear()
        authHeaders.clear()
    }

    @AfterEach
    fun stopServer() {
        server.stop(0)
    }

    private fun connection(vararg headers: Pair<String, String>) = McpConnectionConfig(
        name = "Test server",
        transport = McpTransport.STREAMABLE_HTTP,
        url = "http://127.0.0.1:${server.address.port}/mcp",
        headers = headers.map { KeyValue.of(it.first, it.second) }.toMutableList()
    )

    // ---------------------------------------------------------------- arguments

    @Test
    fun `concatenated function in arguments is resolved before sending`() {
        val client = McpClient(variables = mapOf("token" to "abc123"))

        client.callTool(
            connection(),
            "echo",
            """{"auth": "{{concat('Bearer ', token)}}"}"""
        ).get(10, TimeUnit.SECONDS)

        val callBody = bodies.last { it.contains("tools/call") }
        assertTrue(
            callBody.contains("\"auth\": \"Bearer abc123\""),
            "Expected the resolved header value, got: $callBody"
        )
        assertFalse(callBody.contains("{{"), "The literal template must not reach the server: $callBody")
    }

    @Test
    fun `plain variable in arguments is resolved`() {
        val client = McpClient(variables = mapOf("workspace" to "/repo"))

        client.callTool(connection(), "echo", """{"path": "{{workspace}}/src"}""")
            .get(10, TimeUnit.SECONDS)

        val callBody = bodies.last { it.contains("tools/call") }
        assertTrue(callBody.contains("\"/repo/src\""), "Got: $callBody")
    }

    @Test
    fun `unquoted placeholder keeps the JSON number type`() {
        val client = McpClient(variables = mapOf("limit" to "25"))

        client.callTool(connection(), "echo", """{"limit": {{limit}}}""")
            .get(10, TimeUnit.SECONDS)

        val callBody = bodies.last { it.contains("tools/call") }
        assertTrue(callBody.contains("\"limit\": 25"), "Got: $callBody")
        assertFalse(callBody.contains("\"25\""), "A number must not be quoted: $callBody")
    }

    @Test
    fun `unresolved variable fails fast without touching the network`() {
        val client = McpClient(variables = emptyMap())

        val error = runCatching {
            client.callTool(connection(), "echo", """{"token": "{{missing}}"}""")
                .get(10, TimeUnit.SECONDS)
        }.exceptionOrNull()

        assertTrue(error is ExecutionException, "Expected the call to fail, got: $error")
        val message = error!!.cause!!.message.orEmpty()
        assertTrue(message.contains("missing"), "Error should name the variable: $message")
        assertTrue(bodies.isEmpty(), "No request should be sent: $bodies")
    }

    @Test
    fun `invalid json after resolution reports a clear error`() {
        val client = McpClient(variables = mapOf("value" to "\"unterminated"))

        val error = runCatching {
            client.callTool(connection(), "echo", """{"text": "{{value}}"}""")
                .get(10, TimeUnit.SECONDS)
        }.exceptionOrNull()

        assertTrue(error is ExecutionException, "Expected a failure, got: $error")
        val message = error!!.cause!!.message.orEmpty()
        assertTrue(message.contains("not valid JSON"), "Got: $message")
    }

    @Test
    fun `blank tool name is rejected before any request`() {
        val client = McpClient()
        val error = runCatching {
            client.callTool(connection(), "", "{}").get(10, TimeUnit.SECONDS)
        }.exceptionOrNull()

        assertTrue(error is ExecutionException)
        assertTrue(bodies.isEmpty(), "No request should be sent: $bodies")
    }

    // ---------------------------------------------------------------- headers

    @Test
    fun `connection header template is resolved on every request`() {
        val client = McpClient(variables = mapOf("token" to "secret-token"))

        client.listTools(
            connection("Authorization" to "{{concat('Bearer ', token)}}")
        ).get(10, TimeUnit.SECONDS)

        assertTrue(authHeaders.isNotEmpty(), "The server received no requests")
        authHeaders.forEach { header ->
            assertEquals(
                "Bearer secret-token",
                header,
                "Every MCP request must carry the resolved Authorization header"
            )
        }
    }

    @Test
    fun `unresolved header variable fails the call`() {
        val client = McpClient(variables = emptyMap())

        val error = runCatching {
            client.listTools(connection("Authorization" to "Bearer {{token}}"))
                .get(10, TimeUnit.SECONDS)
        }.exceptionOrNull()

        assertTrue(error != null, "Expected the call to fail")
        val message = (error as? ExecutionException)?.cause?.message
            ?: error.toString()
        assertTrue(message.contains("token"), "Error should name the variable: $message")
    }

    // ---------------------------------------------------------------- fake server

    private fun handleMcp(exchange: HttpExchange) {
        val body = exchange.requestBody.use { String(it.readBytes(), StandardCharsets.UTF_8) }
        bodies.add(body)
        authHeaders.add(exchange.requestHeaders.getFirst("Authorization"))

        val response = when {
            body.contains("\"method\": \"initialize\"") ||
                body.contains("\"method\":\"initialize\"") -> """
                {"jsonrpc":"2.0","id":1,"result":{
                  "protocolVersion":"2024-11-05",
                  "capabilities":{},
                  "serverInfo":{"name":"fake","version":"1.0"}
                }}
            """.trimIndent()

            body.contains("tools/list") -> """
                {"jsonrpc":"2.0","id":2,"result":{"tools":[
                  {"name":"echo","description":"Echo arguments",
                   "inputSchema":{"type":"object","properties":{}}}
                ]}}
            """.trimIndent()

            body.contains("tools/call") -> """
                {"jsonrpc":"2.0","id":3,"result":{
                  "content":[{"type":"text","text":"ok"}],
                  "isError":false
                }}
            """.trimIndent()

            body.contains("notifications/initialized") -> ""
            else -> """{"jsonrpc":"2.0","id":0,"error":{"code":-32601,"message":"Method not found"}}"""
        }

        val bytes = response.toByteArray(StandardCharsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "application/json")
        if (bytes.isEmpty()) {
            exchange.sendResponseHeaders(202, -1)
        } else {
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        exchange.close()
    }
}