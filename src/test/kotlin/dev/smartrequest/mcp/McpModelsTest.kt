package dev.smartrequest.mcp

import dev.smartrequest.extract.JsonNode
import dev.smartrequest.extract.JsonReader
import dev.smartrequest.extract.JsonText
import dev.smartrequest.model.KeyValue
import dev.smartrequest.model.ResponseExtractor
import dev.smartrequest.model.SmartRequestState
import org.junit.Assert.*
import org.junit.Test

class McpModelsTest {

    // ---------------------------------------------------------------- McpConnectionConfig

    @Test
    fun `connection config normalizes blank name`() {
        val config = McpConnectionConfig(name = "  ")
        config.normalize()
        assertEquals("MCP Server", config.name)
    }

    @Test
    fun `connection config clamps timeout`() {
        val config = McpConnectionConfig(timeoutMs = 10)
        config.normalize()
        assertEquals(McpConnectionConfig.MIN_TIMEOUT_MS, config.timeoutMs)

        val tooHigh = McpConnectionConfig(timeoutMs = 999_999_999)
        tooHigh.normalize()
        assertEquals(McpConnectionConfig.MAX_TIMEOUT_MS, tooHigh.timeoutMs)
    }

    @Test
    fun `connection config removes blank-key headers`() {
        val config = McpConnectionConfig(
            headers = mutableListOf(
                KeyValue.of("", "value only"),
                KeyValue.of("Auth", "token"),
                KeyValue.of("  ", "more")
            )
        )
        config.normalize()
        assertEquals(1, config.headers.size)
        assertEquals("Auth", config.headers[0].key)
    }

    @Test
    fun `deep copy is independent`() {
        val original = McpConnectionConfig(
            name = "Test",
            url = "http://example.com/mcp",
            timeoutMs = 5000,
            headers = mutableListOf(KeyValue.of("X-Test", "value")),
            enabled = false
        )
        val copy = original.deepCopy()
        assertEquals(original.name, copy.name)
        assertEquals(original.url, copy.url)
        assertEquals(original.timeoutMs, copy.timeoutMs)
        assertNotSame(original.headers, copy.headers)

        // Mutate copy — original stays unchanged.
        copy.name = "Changed"
        copy.headers.clear()
        assertEquals("Test", original.name)
        assertEquals(1, original.headers.size)
    }

    // ---------------------------------------------------------------- McpToolDef.fromListResponse

    @Test
    fun `parse empty tools list`() {
        val json = """{"tools":[]}"""
        val result = McpToolDef.fromListResponse(json)
        assertTrue(result.isSuccess)
        assertTrue(result.getOrThrow().isEmpty())
    }

    @Test
    fun `parse null tools`() {
        val json = """{"tools":null}"""
        val result = McpToolDef.fromListResponse(json)
        assertTrue(result.isSuccess)
        assertTrue(result.getOrThrow().isEmpty())
    }

    @Test
    fun `parse tools list with entries`() {
        val json = """{
            "tools": [
                {
                    "name": "read_file",
                    "description": "Read a file",
                    "inputSchema": {
                        "type": "object",
                        "properties": {
                            "path": {"type": "string", "description": "File path"}
                        },
                        "required": ["path"]
                    }
                },
                {
                    "name": "list_directory",
                    "description": "List directory contents"
                }
            ]
        }"""
        val result = McpToolDef.fromListResponse(json)
        assertTrue(result.isSuccess)
        val tools = result.getOrThrow()
        assertEquals(2, tools.size)

        assertEquals("read_file", tools[0].name)
        assertEquals("Read a file", tools[0].description)
        assertTrue("Should parse inputSchema", tools[0].inputSchema.isNotEmpty())
        assertEquals("object", tools[0].inputSchema["type"])

        assertEquals("list_directory", tools[1].name)
        assertEquals("List directory contents", tools[1].description)
        assertTrue("No inputSchema means empty map", tools[1].inputSchema.isEmpty())
    }

    @Test
    fun `parse fails for non-object root`() {
        val result = McpToolDef.fromListResponse("[]")
        assertTrue(result.isFailure)
    }

    @Test
    fun `parse fails for missing tools field`() {
        val result = McpToolDef.fromListResponse("""{"other": 1}""")
        assertTrue(result.isFailure)
    }

    @Test
    fun `parse fails for invalid json`() {
        val result = McpToolDef.fromListResponse("not json")
        assertTrue(result.isFailure)
    }

    @Test
    fun `parse skips entries without name`() {
        val json = """{"tools": [{"description": "no name"}]}"""
        val result = McpToolDef.fromListResponse(json)
        assertTrue(result.isSuccess)
        assertTrue(result.getOrThrow().isEmpty())
    }

    // ---------------------------------------------------------------- McpToolCallConfig

    @Test
    fun `tool call normalizes blank name`() {
        val config = McpToolCallConfig(name = "   ")
        config.normalize()
        assertEquals("New Tool Call", config.name)
    }

    @Test
    fun `tool call removes blank extractors`() {
        val config = McpToolCallConfig(
            extractors = mutableListOf(
                ResponseExtractor(variable = "", source = ""),
                ResponseExtractor(variable = "token", source = "data.token")
            )
        )
        config.normalize()
        assertEquals(1, config.extractors.size)
        assertEquals("token", config.extractors[0].variable)
    }

    @Test
    fun `deep copy of tool call is independent`() {
        val original = McpToolCallConfig(
            name = "Call read_file",
            connectionId = "conn-1",
            toolName = "read_file",
            arguments = """{"path": "/tmp"}""",
            extractors = mutableListOf(ResponseExtractor(variable = "result", source = "data"))
        )
        val copy = original.deepCopy()
        assertEquals(original.name, copy.name)
        assertEquals(original.connectionId, copy.connectionId)
        assertEquals(original.toolName, copy.toolName)
        assertEquals(original.arguments, copy.arguments)
        assertNotSame(original.extractors, copy.extractors)

        // newId = true assigns a fresh id.
        val freshCopy = original.deepCopy(newId = true)
        assertNotEquals(original.id, freshCopy.id)
        assertEquals(original.name, freshCopy.name)
    }

    // ---------------------------------------------------------------- McpToolCallResult

    @Test
    fun `call result is successful when no error`() {
        val result = McpToolCallResult(
            toolCallId = "t1",
            toolName = "read",
            connectionName = "Test",
            contentJson = """[{"type":"text","text":"hello"}]""",
            durationMs = 42
        )
        assertTrue(result.successful)
    }

    @Test
    fun `call result is failed when isError is true`() {
        val result = McpToolCallResult(
            toolCallId = "t1",
            toolName = "read",
            connectionName = "Test",
            contentJson = "",
            isError = true
        )
        assertFalse(result.successful)
    }

    @Test
    fun `call result is failed when errorMessage is set`() {
        val result = McpToolCallResult(
            toolCallId = "t1",
            toolName = "read",
            connectionName = "Test",
            contentJson = "",
            errorMessage = "Something went wrong"
        )
        assertFalse(result.successful)
    }

    // ---------------------------------------------------------------- SmartRequestState integration

    @Test
    fun `state carries mcp connections and tool calls`() {
        val state = SmartRequestState()
        state.normalize()

        assertNotNull(state.mcpConnections)
        assertNotNull(state.mcpToolCalls)
        assertTrue(state.mcpConnections.isEmpty())
        assertTrue(state.mcpToolCalls.isEmpty())
    }

    @Test
    fun `state normalizes mcp connections`() {
        val state = SmartRequestState()
        val conn = McpConnectionConfig(name = "   ", timeoutMs = 10)
        state.mcpConnections.add(conn)
        state.normalize()
        assertEquals("MCP Server", conn.name)
        assertEquals(McpConnectionConfig.MIN_TIMEOUT_MS, conn.timeoutMs)
    }

    @Test
    fun `state normalizes mcp tool calls`() {
        val state = SmartRequestState()
        val call = McpToolCallConfig(
            name = "  ",
            extractors = mutableListOf(ResponseExtractor(variable = "", source = ""))
        )
        state.mcpToolCalls.add(call)
        state.normalize()
        assertEquals("New Tool Call", call.name)
        assertTrue(call.extractors.isEmpty())
    }

    // ---------------------------------------------------------------- McpClient (describeError)

    @Test
    fun `describeError returns cancelled for CancellationException`() {
        val error = java.util.concurrent.CancellationException()
        assertEquals("Cancelled", McpClient.describeError(error))
    }

    @Test
    fun `describeError returns discovery message`() {
        val error = McpDiscoveryException("Test", "No endpoint")
        assertTrue(McpClient.describeError(error).contains("Discovery failed"))
        assertTrue(McpClient.describeError(error).contains("No endpoint"))
    }

    @Test
    fun `describeError returns mcp exception message`() {
        val error = McpException("Bad request")
        assertEquals("Bad request", McpClient.describeError(error))
    }
}