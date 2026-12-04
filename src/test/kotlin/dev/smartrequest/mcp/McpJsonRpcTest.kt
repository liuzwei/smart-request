package dev.smartrequest.mcp

import dev.smartrequest.extract.JsonNode
import dev.smartrequest.extract.JsonReader
import org.junit.Assert.*
import org.junit.Test

class McpJsonRpcTest {

    // ---------------------------------------------------------------- request encoding

    @Test
    fun `request encode produces valid JSON`() {
        McpProtocol.resetIds()
        val json = McpProtocol.listTools()
        assertTrue("Should start with '{'", json.startsWith("{"))
        assertTrue("Should contain jsonrpc", json.contains("\"jsonrpc\""))
        assertTrue("Should contain method", json.contains("\"tools/list\""))
        assertTrue("Should contain id", json.contains("\"id\""))
        assertTrue("Should contain params", json.contains("\"params\""))

        val parsed = JsonReader.parse(json)
        assertNotNull("Should be valid JSON", parsed)
        val obj = (parsed as? JsonNode.Obj)?.entries
        assertNotNull("Should be a JSON object", obj)
        assertEquals("2.0", (obj?.get("jsonrpc") as? JsonNode.Str)?.value)
        assertEquals("tools/list", (obj?.get("method") as? JsonNode.Str)?.value)
    }

    @Test
    fun `request ids increment monotonically`() {
        McpProtocol.resetIds()
        val first = JsonRpcRequest(id = McpProtocol.nextId(), method = "a", params = emptyMap()).encode()
        val second = JsonRpcRequest(id = McpProtocol.nextId(), method = "b", params = emptyMap()).encode()
        assertTrue("Ids should differ", first != second)
        assertTrue("Second json contains id:2", second.contains("\"id\": 2"))
    }

    @Test
    fun `initialize request includes client info`() {
        McpProtocol.resetIds()
        val json = McpProtocol.initialize("TestClient", "2.0.0")
        assertTrue(json.contains("\"initialize\""))
        assertTrue(json.contains("\"protocolVersion\""))
        assertTrue(json.contains("\"2025-06-18\""))
        assertTrue(json.contains("\"clientInfo\""))
        assertTrue(json.contains("\"TestClient\""))
        assertTrue(json.contains("\"2.0.0\""))
    }

    @Test
    fun `callTool request includes name and arguments`() {
        McpProtocol.resetIds()
        val json = McpProtocol.callTool("read", mapOf("path" to "/tmp"))
        assertTrue(json.contains("\"tools/call\""))
        assertTrue(json.contains("\"name\""))
        assertTrue(json.contains("\"read\""))
        assertTrue(json.contains("\"arguments\""))
        assertTrue(json.contains("\"path\""))
        assertTrue(json.contains("\"/tmp\""))
    }

    @Test
    fun `notification has no id field`() {
        val json = McpProtocol.buildJsonNotification("notifications/initialized", emptyMap())
        assertFalse("Notification must not have an id field", json.contains("\"id\""))
        assertTrue(json.contains("\"jsonrpc\""))
        assertTrue(json.contains("\"notifications/initialized\""))
    }

    // ---------------------------------------------------------------- response decoding

    @Test
    fun `decode successful response`() {
        val json = """{"jsonrpc":"2.0","id":1,"result":{"tools":[]}}"""
        val response = JsonRpcResponse.decode(json)
        assertNotNull(response)
        assertEquals(1, response!!.id)
        assertNotNull(response!!.resultJson)
        assertNull(response.error)
    }

    @Test
    fun `decode error response`() {
        val json = """{"jsonrpc":"2.0","id":2,"error":{"code":-32601,"message":"Method not found"}}"""
        val response = JsonRpcResponse.decode(json)
        assertNotNull(response)
        assertEquals(2, response!!.id)
        assertNotNull(response.error)
        assertEquals(-32601, response.error!!.code)
        assertEquals("Method not found", response.error!!.message)
        assertTrue(response.isError)
    }

    @Test
    fun `decode error with data`() {
        val json = """{"jsonrpc":"2.0","id":3,"error":{"code":-32602,"message":"Invalid params","data":"Missing name"}}"""
        val response = JsonRpcResponse.decode(json)
        assertNotNull(response)
        assertEquals("Missing name", response!!.error!!.data)
    }

    @Test
    fun `decode returns null for invalid json`() {
        assertNull(JsonRpcResponse.decode("not json"))
        assertNull(JsonRpcResponse.decode(""))
        assertNull(JsonRpcResponse.decode("[]"))
    }

    @Test
    fun `decode returns null when both result and error are missing`() {
        val json = """{"jsonrpc":"2.0","id":5}"""
        assertNull(JsonRpcResponse.decode(json))
    }

    @Test
    fun `decode handles null result`() {
        val json = """{"jsonrpc":"2.0","id":6,"result":null}"""
        val response = JsonRpcResponse.decode(json)
        // result is present but null — decode preserves it as "null"
        assertNotNull(response)
        assertEquals(6, response!!.id)
    }

    // ---------------------------------------------------------------- JsonRpcError toString

    @Test
    fun `error toString includes code and message`() {
        val error = JsonRpcError(code = -32603, message = "Internal error")
        val s = error.toString()
        assertTrue(s.contains("-32603"))
        assertTrue(s.contains("Internal error"))
    }

    @Test
    fun `error toString includes data when present`() {
        val error = JsonRpcError(code = -32000, message = "Server error", data = "details")
        assertTrue(error.toString().contains("details"))
    }

    // ---------------------------------------------------------------- message types

    @Test
    fun `request and response are JsonRpcMessage`() {
        val request: JsonRpcMessage = JsonRpcRequest(1, "test", emptyMap())
        val response: JsonRpcMessage = JsonRpcResponse(1, resultJson = "true")
        assertTrue(request is JsonRpcMessage)
        assertTrue(response is JsonRpcMessage)
    }

    // ---------------------------------------------------------------- AtomicInteger (internal)

    @Test
    fun `client id sequence resets`() {
        McpProtocol.resetIds()
        assertEquals(1, McpProtocol.nextId())
        assertEquals(2, McpProtocol.nextId())
        McpProtocol.resetIds()
        assertEquals(1, McpProtocol.nextId())
    }

    // ---------------------------------------------------------------- Streamable HTTP

    @Test
    fun `streamable http is the default transport`() {
        val config = McpConnectionConfig()
        assertEquals(McpTransport.STREAMABLE_HTTP, config.transport)
    }

    @Test
    fun `streamable http discovery needs no round-trip`() {
        val url = "http://127.0.0.1:9410/studio/mcp?tenantCode=zoogooy"
        val config = McpConnectionConfig(url = url)
        val endpoint = McpClient().discover(config).get()
        assertEquals("query parameters are preserved", url, endpoint)
    }

    @Test
    fun `initialize advertises the current protocol version`() {
        McpProtocol.resetIds()
        assertTrue(McpProtocol.initialize().contains(McpProtocol.PROTOCOL_VERSION))
    }
}