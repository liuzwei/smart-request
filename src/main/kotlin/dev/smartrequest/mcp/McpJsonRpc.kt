package dev.smartrequest.mcp

import dev.smartrequest.extract.JsonNode
import dev.smartrequest.extract.JsonReader

/**
 * JSON-RPC 2.0 messages exchanged between an MCP client and server.
 *
 * MCP uses JSON-RPC 2.0 over SSE (Server-Sent Events) or stdio. The protocol has three
 * message kinds: request, response (success) and error. Notifications (requests without an id)
 * are not sent by the client, but the server may send them.
 *
 * @see <a href="https://spec.modelcontextprotocol.io/specification/2025-06-18/basic/transports/">MCP Transports</a>
 */
sealed interface JsonRpcMessage

/**
 * An outgoing JSON-RPC request.
 *
 * [params] is serialized as a JSON object. Pass an empty map when the method needs no parameters
 * (e.g. `tools/list`).
 */
data class JsonRpcRequest(
    val id: Int,
    val method: String,
    val params: Map<String, Any?> = emptyMap()
) : JsonRpcMessage {

    /**
     * Serializes this request to a single-line JSON string. Numbers, booleans and nested maps/lists
     * in [params] are written as their JSON equivalents; strings are properly quoted.
     */
    fun encode(): String {
        val root = linkedMapOf<String, Any?>(
            "jsonrpc" to "2.0",
            "id" to id,
            "method" to method,
            "params" to params
        )
        return dev.smartrequest.scenario.JsonText.write(root).trimEnd()
    }
}

/**
 * A parsed JSON-RPC response.
 *
 * [resultJson] is the raw JSON text of the result field (or null when the response has an error).
 * Use [parseResult] to obtain a [JsonNode] tree for further inspection when you need to traverse
 * the result object.
 */
data class JsonRpcResponse(
    val id: Int,
    /** Raw JSON text of the result, null when the response is an error. */
    val resultJson: String? = null,
    val error: JsonRpcError? = null
) : JsonRpcMessage {

    val isError: Boolean get() = error != null

    /** Parses the raw result JSON into a [JsonNode] tree, or returns null on parse failure. */
    internal fun parseResult(): JsonNode? =
        if (resultJson != null) JsonReader.parse(resultJson) else null

    /**
     * Decodes a single JSON-RPC response from [text]. Returns null when the input is not a
     * recognisable single-object JSON-RPC response.
     */
    companion object {
        fun decode(text: String): JsonRpcResponse? {
            val root = JsonReader.parse(text) ?: return null
            val obj = (root as? JsonNode.Obj)?.entries ?: return null

            val id = (obj["id"] as? JsonNode.Num)?.raw?.toDoubleOrNull()?.toInt() ?: return null
            val resultNode = obj["result"]
            val resultJson = when {
                resultNode == null -> null
                resultNode is JsonNode.Null -> "null"
                else -> dev.smartrequest.extract.JsonText.compact(resultNode)
            }
            val errorObj = obj["error"] as? JsonNode.Obj
            val error = if (errorObj != null) decodeError(errorObj.entries) else null

            if (resultJson == null && error == null) return null
            return JsonRpcResponse(id = id, resultJson = resultJson, error = error)
        }

        private fun decodeError(entries: LinkedHashMap<String, JsonNode>): JsonRpcError {
            val code = (entries["code"] as? JsonNode.Num)?.raw?.toDoubleOrNull()?.toInt() ?: 0
            val message = (entries["message"] as? JsonNode.Str)?.value ?: "Unknown error"
            val dataNode = entries["data"]
            val data = if (dataNode != null && dataNode !is JsonNode.Null) {
                dev.smartrequest.extract.JsonText.scalarOrNull(dataNode)
            } else null
            return JsonRpcError(code = code, message = message, data = data)
        }
    }
}

/**
 * A JSON-RPC error object.
 *
 * [code] uses the standard JSON-RPC ranges: parse errors ≤ -32700, invalid request -32600,
 * method-not-found -32601, invalid params -32602, internal error -32603. Server-defined codes
 * range from -32099 to -32000.
 */
data class JsonRpcError(
    val code: Int,
    val message: String,
    val data: String? = null
) {
    override fun toString(): String = buildString {
        append("[$code] $message")
        if (data != null) append(" ($data)")
    }
}

/**
 * Builds a sequence of JSON-RPC request messages that make up an MCP protocol session.
 */
object McpProtocol {
    private var counter = AtomicInteger(1)

    /** Returns the next unused request id. */
    fun nextId(): Int = counter.getAndIncrement()

    /** Resets the id counter for a fresh session. */
    fun resetIds() { counter.set(1) }

    // ---- MCP lifecycle ----

    /** Protocol version advertised by the client. Used by older Streamable HTTP servers too. */
    const val PROTOCOL_VERSION = "2025-06-18"

    fun initialize(
        name: String = "Smart Request",
        version: String = "1.0.0"
    ): String = JsonRpcRequest(
        id = nextId(),
        method = "initialize",
        params = mapOf(
            "protocolVersion" to PROTOCOL_VERSION,
            "capabilities" to emptyMap<String, Any>(),
            "clientInfo" to mapOf(
                "name" to name,
                "version" to version
            )
        )
    ).encode()

    // ---- tools ----

    fun listTools(): String = JsonRpcRequest(
        id = nextId(),
        method = "tools/list",
        params = emptyMap()
    ).encode()

    fun callTool(name: String, arguments: Map<String, Any?>): String = JsonRpcRequest(
        id = nextId(),
        method = "tools/call",
        params = mapOf(
            "name" to name,
            "arguments" to arguments
        )
    ).encode()

    // ---- resources ----

    fun listResources(): String = JsonRpcRequest(
        id = nextId(),
        method = "resources/list",
        params = emptyMap()
    ).encode()

    // ---- prompts ----

    fun listPrompts(): String = JsonRpcRequest(
        id = nextId(),
        method = "prompts/list",
        params = emptyMap()
    ).encode()

    // ---- helpers ----

    /** Writes a JSON-RPC notification: a request message without an id field. */
    @JvmStatic
    fun buildJsonNotification(method: String, params: Map<String, Any?>): String {
        val root = linkedMapOf<String, Any?>(
            "jsonrpc" to "2.0",
            "method" to method,
            "params" to params
        )
        return dev.smartrequest.scenario.JsonText.write(root).trimEnd()
    }
}

/** Minimal atomic wrapper so [McpProtocol] stays thread-safe. */
private class AtomicInteger(initial: Int) {
    private var value = initial
    @Synchronized fun getAndIncrement(): Int = value.also { value++ }
    @Synchronized fun set(newValue: Int) { value = newValue }
}