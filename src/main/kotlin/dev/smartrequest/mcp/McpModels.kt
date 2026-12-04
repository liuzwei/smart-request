package dev.smartrequest.mcp

import dev.smartrequest.model.KeyValue
import dev.smartrequest.model.ResponseExtractor
import java.util.UUID

/**
 * Transport mechanism for an MCP connection.
 *
 * [STREAMABLE_HTTP] is the MCP `2025-06-18` Streamable HTTP transport: every JSON-RPC message is a
 * plain `POST` to a single endpoint, and the reply is either `application/json` or a short
 * `text/event-stream` body. No separate discovery round-trip is needed.
 *
 * [LEGACY_SSE] is the deprecated `2024-11-05` HTTP+SSE transport: the client first `GET`s the URL
 * with `Accept: text/event-stream` and waits for an `event: endpoint` frame naming the POST URL.
 * Kept for older servers that only implement that flow.
 *
 * [STDIO] launches the server as a child process and communicates over its standard input/output.
 */
enum class McpTransport { STREAMABLE_HTTP, LEGACY_SSE, STDIO }

/**
 * A persisted MCP server connection, stored in `.idea/smart-request.xml` next to HTTP environments.
 *
 * One project can define several connections — one per MCP server. Tool calls reference a connection
 * by its [id] instead of storing the URL inline, so changing the URL once updates every call.
 */
class McpConnectionConfig(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "My MCP Server",
    var transport: McpTransport = McpTransport.STREAMABLE_HTTP,
    /**
     * MCP endpoint URL, e.g. `http://localhost:8080/mcp` or
     * `http://127.0.0.1:9410/studio/mcp?tenantCode=zoogooy`. Query parameters are preserved.
     * Ignored for [McpTransport.STDIO].
     */
    var url: String = "http://localhost:8080/mcp",
    /** Program to launch when [transport] is [McpTransport.STDIO], e.g. `npx`. */
    var command: String = "",
    /** Arguments passed to the command, e.g. `["-y", "@modelcontextprotocol/server-filesystem", "."]`. */
    var args: List<String> = emptyList(),
    /** Extra headers sent on every HTTP request. Used for both POST and legacy SSE discovery. */
    var headers: MutableList<KeyValue> = mutableListOf(),
    /** Milliseconds before a JSON-RPC call times out. Shared by the entire connection. */
    var timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    /** Whether this connection is active; disabled connections are ignored at call time. */
    var enabled: Boolean = true
) {
    fun normalize() {
        if (name.isBlank()) name = "MCP Server"
        timeoutMs = timeoutMs.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
        headers.removeAll { it.key.isBlank() && it.value.isNotBlank() }
    }

    fun deepCopy(): McpConnectionConfig = McpConnectionConfig().also { copy ->
        copy.id = id
        copy.name = name
        copy.transport = transport
        copy.url = url
        copy.command = command
        copy.args = args.toList()
        copy.headers = headers.map { it.deepCopy() }.toMutableList()
        copy.timeoutMs = timeoutMs
        copy.enabled = enabled
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 30_000
        const val MIN_TIMEOUT_MS = 1_000
        const val MAX_TIMEOUT_MS = 600_000
    }
}

/**
 * A tool advertised by an MCP server. Obtained by decoding the `tools/list` response.
 *
 * [inputSchema] is the raw JSON Schema object that describes the tool's parameters. The UI
 * can render a form from it, or the user can pass free-form JSON.
 */
data class McpToolDef(
    val name: String,
    val description: String = "",
    val inputSchema: Map<String, Any?> = emptyMap()
) {
    companion object {
        /**
         * Parses a `tools/list` response body into a list of tools. Returns an empty list when the
         * JSON does not follow the expected shape so the caller can show a meaningful error.
         */
        fun fromListResponse(resultJson: String): Result<List<McpToolDef>> {
            val root = dev.smartrequest.extract.JsonReader.parse(resultJson)
                ?: return Result.failure(IllegalArgumentException("Response is not valid JSON"))
            val obj = (root as? dev.smartrequest.extract.JsonNode.Obj)?.entries
                ?: return Result.failure(IllegalArgumentException("Response is not a JSON object"))
            val toolsNode = obj["tools"]
                ?: return Result.failure(IllegalArgumentException("Response has no 'tools' field"))
            if (toolsNode is dev.smartrequest.extract.JsonNode.Null) return Result.success(emptyList())
            val items = (toolsNode as? dev.smartrequest.extract.JsonNode.Arr)?.items
                ?: return Result.failure(IllegalArgumentException("'tools' is not a JSON array"))

            val tools = items.mapNotNull { item ->
                val entry = (item as? dev.smartrequest.extract.JsonNode.Obj)?.entries ?: return@mapNotNull null
                val name = (entry["name"] as? dev.smartrequest.extract.JsonNode.Str)?.value ?: return@mapNotNull null
                val desc = (entry["description"] as? dev.smartrequest.extract.JsonNode.Str)?.value ?: ""
                val schema = extractSchema(entry["inputSchema"])
                McpToolDef(name, desc, schema)
            }
            return Result.success(tools)
        }

        private fun extractSchema(node: dev.smartrequest.extract.JsonNode?): Map<String, Any?> {
            if (node == null || node is dev.smartrequest.extract.JsonNode.Null) return emptyMap()
            val obj = (node as? dev.smartrequest.extract.JsonNode.Obj)?.entries ?: return emptyMap()
            return obj.mapValues { (_, value) -> jsonToAny(value) }
        }

        private fun jsonToAny(node: dev.smartrequest.extract.JsonNode): Any? = when (node) {
            is dev.smartrequest.extract.JsonNode.Obj ->
                node.entries.mapValues { (_, v) -> jsonToAny(v) }

            is dev.smartrequest.extract.JsonNode.Arr ->
                node.items.map { jsonToAny(it) }

            is dev.smartrequest.extract.JsonNode.Str -> node.value
            is dev.smartrequest.extract.JsonNode.Num -> {
                val d = node.raw.toDoubleOrNull() ?: return node.raw
                if (d == d.toLong().toDouble()) d.toLong() else d
            }

            is dev.smartrequest.extract.JsonNode.Bool -> node.value
            dev.smartrequest.extract.JsonNode.Null -> null
        }
    }
}

/**
 * A persisted tool-call saved alongside regular HTTP requests.
 *
 * Each call belongs to one [McpConnectionConfig] (via [connectionId]) and targets one
 * [toolName] with JSON [arguments]. The UI can organise calls into groups the same way
 * HTTP requests are grouped.
 */
class McpToolCallConfig(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "New Tool Call",
    /** Reference to [McpConnectionConfig.id]. */
    var connectionId: String = "",
    /** Must match a [McpToolDef.name] returned by the connected server. */
    var toolName: String = "",
    /** JSON-encoded arguments, e.g. `{"path": "/tmp", "pattern": "*.txt"}`. */
    var arguments: String = "{}",
    /** Extract rules applied to the JSON-RPC result, same as the Extract tab of an HTTP request. */
    var extractors: MutableList<ResponseExtractor> = mutableListOf(),
    /** Merge the connection's headers? Currently always true; reserved for future use. */
    var useConnectionHeaders: Boolean = true
) {
    fun normalize() {
        if (name.isBlank()) name = "New Tool Call"
        extractors.removeAll { it.variable.isBlank() && it.source.isBlank() }
    }

    fun deepCopy(newId: Boolean = false): McpToolCallConfig = McpToolCallConfig().also { copy ->
        copy.id = if (newId) UUID.randomUUID().toString() else id
        copy.name = name
        copy.connectionId = connectionId
        copy.toolName = toolName
        copy.arguments = arguments
        copy.extractors = extractors.map { it.deepCopy() }.toMutableList()
        copy.useConnectionHeaders = useConnectionHeaders
    }
}

/**
 * Result of a single MCP tool call.
 *
 * [content] carries the `content` array from the server's response, serialized as a JSON string
 * for display and extraction. [isError] is true when the server returned an `isError: true` flag
 * even though the JSON-RPC call itself succeeded.
 */
data class McpToolCallResult(
    val toolCallId: String,
    val toolName: String,
    val connectionName: String,
    val contentJson: String,
    val isError: Boolean = false,
    val errorMessage: String? = null,
    val durationMs: Long = 0
) {
    val successful: Boolean get() = !isError && errorMessage == null
}