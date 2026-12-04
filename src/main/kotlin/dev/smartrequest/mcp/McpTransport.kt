package dev.smartrequest.mcp

import dev.smartrequest.extract.JsonNode
import dev.smartrequest.extract.JsonText
import dev.smartrequest.http.HttpResponseData
import dev.smartrequest.http.HttpTransport
import dev.smartrequest.http.PreparedRequest
import dev.smartrequest.template.FunctionRegistry
import dev.smartrequest.template.TemplateEngine
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Sends MCP JSON-RPC calls over HTTP.
 *
 * ## Protocol flow
 *
 * - **Streamable HTTP** ([McpTransport.STREAMABLE_HTTP], the default): every JSON-RPC message is
 *   `POST`ed to [McpConnectionConfig.url] and the reply is returned inline, either as
 *   `application/json` or as a short `text/event-stream` body. No discovery round-trip happens.
 * - **Legacy HTTP+SSE** ([McpTransport.LEGACY_SSE], deprecated): `GET` the URL with
 *   `Accept: text/event-stream`, read the `event: endpoint` frame for the POST URL, then POST there.
 *
 * Both flows then send `initialize`. Streamable HTTP servers do not require the
 * `notifications/initialized` follow-up (this client sends it best-effort), while legacy SSE servers
 * do.
 *
 * Connections are not kept alive between calls; every `listTools` / `callTool` invocation performs
 * one `initialize`. Future work may pool sessions for latency-sensitive use cases.
 *
 * ## Authentication
 *
 * Every request carries [McpConnectionConfig.headers], so `Authorization: Bearer …` (or any other
 * credential) configured on the connection goes to the discovery GET and to every POST alike.
 *
 * ## Template variables
 *
 * MCP sends the same `{{variable}}` templates the HTTP side uses. Two layers are resolved through
 * [TemplateEngine] before a request leaves the client:
 *
 * - connection header values, e.g. `Authorization: {{concat('Bearer ', token)}}`;
 * - tool-call arguments, e.g. `{"token": "{{token}}"}`.
 *
 * Variables are supplied per call as a plain map (the active environment's variables), which keeps
 * [McpClient] independent of project state. Unresolved variables or template errors fail the call
 * with an [McpException] instead of sending a literal `{{…}}` to the server.
 *
 * ## Thread safety
 *
 * Every public method returns a [CompletableFuture] and runs the HTTP exchange on [executor].
 * Results are delivered on the same executor; callers that need UI updates must switch to the EDT
 * themselves (same contract as [HttpTransport]).
 */
class McpClient(
    private val httpTransport: HttpTransport = HttpTransport(),
    private val executor: Executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "smart-request-mcp").apply { isDaemon = true }
    },
    /** Functions available to `{{…}}` templates; the HTTP side passes the project's registry. */
    private val functions: FunctionRegistry = FunctionRegistry.builtIns(),
    /** Variables available to `{{…}}` templates, normally the active environment's. */
    private val variables: Map<String, String> = emptyMap()
) {
    /** Active discovery / call futures, keyed by connection id so a cancel can target one session. */
    private val pending = ConcurrentHashMap<String, CompletableFuture<*>>()

    // ---------------------------------------------------------------- discovery

    /**
     * Resolves the URL that JSON-RPC messages must be `POST`ed to.
     *
     * Streamable HTTP needs no round-trip, so this returns [McpConnectionConfig.url] immediately.
     * Legacy SSE performs the `GET` handshake and returns the URL named by the `endpoint` frame.
     * Throws [McpDiscoveryException] when that frame is missing.
     */
    fun discover(connection: McpConnectionConfig): CompletableFuture<String> {
        if (connection.transport == McpTransport.STDIO) {
            return CompletableFuture.failedFuture(
                McpException("STDIO transport is not yet supported. Use an HTTP endpoint URL instead.")
            )
        }
        if (connection.transport == McpTransport.STREAMABLE_HTTP) {
            return CompletableFuture.completedFuture(connection.url)
        }
        val future: CompletableFuture<String> = CompletableFuture.supplyAsync({
            discoverLegacyEndpoint(connection)
        }, executor)
        track(connection.id, future)
        return future
    }

    /**
     * Discovers the endpoint, then initializes the session. This is the normal entry point:
     * callers that only need to list tools or call them can use [listTools] or [callTool]
     * directly, which run discovery + initialization internally.
     */
    fun discoverAndInitialize(connection: McpConnectionConfig): CompletableFuture<String> {
        val future: CompletableFuture<String> = discover(connection).thenCompose { endpoint ->
            sendInitialize(connection, endpoint)
        }
        track(connection.id, future)
        return future
    }

    // ---------------------------------------------------------------- MCP methods

    /**
     * Lists the tools advertised by [connection]. Runs discovery and initialization first.
     * Returns a parsed list of [McpToolDef] on success.
     */
    fun listTools(connection: McpConnectionConfig): CompletableFuture<List<McpToolDef>> {
        val future: CompletableFuture<List<McpToolDef>> = discoverAndInitialize(connection)
            .thenCompose { endpoint ->
                sendRequest(connection, endpoint, McpProtocol.listTools())
            }
            .thenApply { responseText ->
                val resultJson = decodeResult(responseText, "tools/list")
                McpToolDef.fromListResponse(resultJson).getOrThrow()
            }
        track(connection.id, future)
        return future
    }

    /**
     * Calls a tool on [connection] and returns the structured result.
     *
     * [argumentsJson] is a JSON object string whose values may be templates, e.g.
     * `{"path": "/tmp", "auth": "{{concat('Bearer ', token)}}"}`. Templates are resolved here, before
     * any network traffic, so a typo in a variable name never costs a round trip.
     */
    fun callTool(
        connection: McpConnectionConfig,
        toolName: String,
        argumentsJson: String
    ): CompletableFuture<McpToolCallResult> {
        if (toolName.isBlank()) {
            return CompletableFuture.failedFuture(McpException("Choose a tool to call"))
        }
        // Resolve and validate locally first: header templates are resolved the same way later, but
        // argument errors are the common mistake and should not pay for discovery.
        val arguments = runCatching { parseArguments(argumentsJson) }
            .getOrElse { error ->
                return CompletableFuture.failedFuture(
                    if (error is McpException) error
                    else McpException(error.message ?: "Tool arguments could not be resolved")
                )
            }
        val startedAt = System.nanoTime()
        val future: CompletableFuture<McpToolCallResult> = discoverAndInitialize(connection)
            .thenCompose { endpoint ->
                sendRequest(connection, endpoint, McpProtocol.callTool(toolName, arguments))
            }
            .thenApply { responseText ->
                val response = JsonRpcResponse.decode(responseText)
                    ?: throw McpException("Could not parse JSON-RPC response")
                if (response.error != null) {
                    throw McpException("MCP server returned error: ${response.error}")
                }
                val result = response.parseResult()
                val contentJson = extractContent(result)
                // 工具级失败：JSON-RPC 本身成功，但 isError=true（参数校验、业务拒绝等）。
                val isError = (result as? JsonNode.Obj)
                    ?.entries
                    ?.get("isError")
                    .let { it is JsonNode.Bool && it.value }
                McpToolCallResult(
                    toolCallId = "",
                    toolName = toolName,
                    connectionName = connection.name,
                    contentJson = contentJson,
                    isError = isError,
                    durationMs = (System.nanoTime() - startedAt) / 1_000_000
                )
            }
        track(connection.id, future)
        return future
    }

    // ---------------------------------------------------------------- internal

    /** Legacy HTTP+SSE: GET the URL and read the `event: endpoint` frame. */
    private fun discoverLegacyEndpoint(connection: McpConnectionConfig): String {
        val response = httpTransport.send(
            PreparedRequest(
                method = "GET",
                url = connection.url,
                headers = requestHeaders(connection, accept = "text/event-stream"),
                body = null,
                timeoutMs = connection.timeoutMs,
                followRedirects = true
            )
        ).get()

        if (!response.successful) {
            throw McpDiscoveryException(
                connection.name,
                "the server answered HTTP ${response.statusCode} for the SSE discovery GET. " +
                    "This URL probably speaks Streamable HTTP only — switch the transport to " +
                    "${McpTransport.STREAMABLE_HTTP.name}."
            )
        }
        return extractEndpoint(response.body)
            ?: throw McpDiscoveryException(
                connection.name,
                "The server did not return an endpoint event. " +
                    "Make sure the URL is a legacy SSE endpoint, or switch the transport to " +
                    "${McpTransport.STREAMABLE_HTTP.name}."
            )
    }

    /**
     * Sends `initialize` (plus the `notifications/initialized` follow-up) and returns [endpoint]
     * on success. The endpoint URL is used as a session identifier for correlation.
     */
    private fun sendInitialize(
        connection: McpConnectionConfig,
        endpoint: String
    ): CompletableFuture<String> {
        val body = McpProtocol.initialize("Smart Request", "1.0.0")
        return sendRequest(connection, endpoint, body).thenCompose { responseText ->
            val response = JsonRpcResponse.decode(responseText)
                ?: throw McpException("Could not parse initialize response")
            if (response.error != null) {
                throw McpException("MCP server rejected initialization: ${response.error}")
            }
            notifiedInitialized(connection, endpoint)
            CompletableFuture.completedFuture(endpoint)
        }
    }

    /**
     * Best-effort `notifications/initialized`.
     *
     * Streamable HTTP servers accept it and stateless ones may answer 202/204; a server that does
     * not implement it returns 404/405 for an unknown method. Neither is a reason to fail a call
     * that already initialized successfully, so the outcome is discarded on purpose.
     */
    private fun notifiedInitialized(connection: McpConnectionConfig, endpoint: String): Unit {
        runCatching {
            httpTransport.send(
                PreparedRequest(
                    method = "POST",
                    url = endpoint,
                    headers = requestHeaders(connection, accept = ACCEPT_JSON_OR_SSE),
                    body = McpProtocol.buildJsonNotification("notifications/initialized", emptyMap()),
                    timeoutMs = connection.timeoutMs,
                    followRedirects = true
                )
            )
        }
    }

    /** Sends [requestBody] as an HTTP POST to [endpoint] and returns the decoded response text. */
    private fun sendRequest(
        connection: McpConnectionConfig,
        endpoint: String,
        requestBody: String
    ): CompletableFuture<String> {
        return httpTransport.send(
            PreparedRequest(
                method = "POST",
                url = endpoint,
                headers = requestHeaders(connection, accept = ACCEPT_JSON_OR_SSE),
                body = requestBody,
                timeoutMs = connection.timeoutMs,
                followRedirects = true
            )
        ).thenApply { response ->
            if (!response.successful) {
                throw McpException(describeHttpFailure(response))
            }
            unwrapTransportBody(response)
        }
    }

    /**
     * Returns the JSON-RPC text carried by [response].
     *
     * Streamable HTTP servers may answer either `application/json` or `text/event-stream`. In the
     * SSE case the JSON-RPC message is the `data:` payload of an event frame, so the frames are
     * flattened back into one JSON string before decoding.
     */
    private fun unwrapTransportBody(response: HttpResponseData): String {
        val contentType = response.contentType.orEmpty()
        val body = response.body
        if (!contentType.contains("event-stream", ignoreCase = true) && !looksLikeSse(body)) {
            return body
        }
        return extractSseData(body)
            ?: throw McpException("MCP server returned an SSE response without a data frame")
    }

    /** Legacy SSE and `endpoint` frames: `event:` / `data:` lines. */
    private fun looksLikeSse(text: String): Boolean =
        text.lineSequence().any { it.startsWith("data:") || it.startsWith("event:") }

    /**
     * Collects every `data:` payload of [sseText] into one JSON text.
     *
     * A JSON-RPC message may be split over several `data:` lines (each line adds `\n`), and a
     * stream may carry notifications around the response. The first frame that decodes as a
     * JSON-RPC object wins; otherwise the concatenated payload is returned for the caller to
     * report as unparsable.
     */
    private fun extractSseData(sseText: String): String? {
        val payloads = ArrayList<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.isNotEmpty()) {
                payloads.add(current.toString())
                current.setLength(0)
            }
        }
        for (rawLine in sseText.lines()) {
            val line = rawLine.trimEnd('\r')
            when {
                line.isEmpty() -> flush()
                line.startsWith("data:") -> {
                    if (current.isNotEmpty()) current.append('\n')
                    current.append(line.removePrefix("data:").removePrefix(" "))
                }
                // `event:`, `id:`, `retry:` and comment lines carry no JSON-RPC payload.
            }
        }
        flush()
        return payloads.firstOrNull { JsonRpcResponse.decode(it) != null }
            ?: payloads.firstOrNull { it.trimStart().startsWith("{") }
            ?: payloads.firstOrNull()
    }

    /** Decodes a JSON-RPC envelope and returns its compact `result`, raising the server error. */
    private fun decodeResult(responseText: String, method: String): String {
        val response = JsonRpcResponse.decode(responseText)
            ?: throw McpException("Could not parse the $method response")
        if (response.error != null) {
            throw McpException("MCP server rejected $method: ${response.error}")
        }
        return response.resultJson ?: "null"
    }

    /**
     * Builds the header list for one MCP request.
     *
     * Connection header values are templates: `Authorization: {{concat('Bearer ', token)}}` resolves
     * against the variables handed to this client. A template that cannot be resolved fails the call
     * rather than sending the literal braces, which the server would only reject as a bad token.
     */
    private fun requestHeaders(connection: McpConnectionConfig, accept: String): List<Pair<String, String>> {
        val allHeaders = ArrayList<Pair<String, String>>()
        allHeaders.add("Content-Type" to "application/json")
        allHeaders.add("Accept" to accept)
        allHeaders.add("User-Agent" to "Smart-Request-MCP/1.0")
        connection.headers
            .filter { it.enabled && it.key.isNotBlank() }
            .forEach { header ->
                val resolvedKey = TemplateEngine.resolve(header.key, variables, functions)
                ensureResolved(resolvedKey, "header name")
                val resolvedValue = TemplateEngine.resolve(header.value, variables, functions)
                ensureResolved(resolvedValue, "header '${resolvedKey.text.trim()}'")
                allHeaders.add(resolvedKey.text.trim() to resolvedValue.text)
            }
        return allHeaders
    }

    /** Fails the call when a template still carries an unresolved variable or a function error. */
    private fun ensureResolved(resolution: dev.smartrequest.template.TemplateResolution, where: String) {
        if (resolution.errors.isNotEmpty()) {
            throw McpException("Cannot resolve $where: ${resolution.errors.distinct().joinToString("; ")}")
        }
        if (resolution.unresolved.isNotEmpty()) {
            throw McpException(
                "Unresolved variable(s) in $where: ${resolution.unresolved.joinToString(", ")}"
            )
        }
    }

    /** Turns an unsuccessful HTTP answer into an actionable message instead of a bare status. */
    private fun describeHttpFailure(response: HttpResponseData): String {
        val head = "MCP server returned HTTP ${response.statusCode} ${response.statusText}".trimEnd()
        val hint = when (response.statusCode) {
            401, 403 -> " — check the Authorization header on the connection (e.g. 'Authorization: Bearer …')."
            405 -> " — the endpoint refused this method. For an SSE-style endpoint the transport is " +
                "right; streamable HTTP servers are usually reached by POST alone."
            404 -> " — check the endpoint path in the URL."
            500 -> " — the server failed while handling the request" +
                describeServerDetail(response.body)
            else -> ""
        }
        return head + hint
    }

    /** Echoes a short JSON error body so auth/session problems are visible in the UI. */
    private fun describeServerDetail(body: String): String {
        val compact = body.trim().replace(Regex("\\s+"), " ")
        if (compact.isEmpty()) return ""
        return " (${compact.take(200)})"
    }

    /**
     * Parses a JSON object string into a flat map suitable for JSON-RPC params.
     *
     * The text is a template: `{"path": "{{baseUrl}}/logs", "auth": "{{concat('Bearer ', token)}}"}`
     * is resolved before parsing. Variables are substituted as plain text, so a value that must stay
     * a number or boolean should be written without quotes (`{"limit": {{pageSize}}}`); a quoted
     * placeholder always produces a JSON string.
     */
    private fun parseArguments(json: String): Map<String, Any?> {
        val trimmed = json.trim()
        if (trimmed.isEmpty() || trimmed == "{}") return emptyMap()
        val resolved = TemplateEngine.resolve(trimmed, variables, functions)
        ensureResolved(resolved, "tool arguments")
        val text = resolved.text
        val root = dev.smartrequest.extract.JsonReader.parse(text)
            ?: throw McpException(
                "Tool arguments are not valid JSON after variable resolution: " + text.compress().take(200)
            )
        val obj = (root as? JsonNode.Obj)?.entries
            ?: throw McpException("Tool arguments must be a JSON object")
        return obj.mapValues { (_, value) -> jsonToAny(value) }
    }

    private fun String.compress(): String = trim().replace(Regex("\\s+"), " ")

    /** Round-trips a schema value so nested objects and arrays keep their JSON types. */
    private fun jsonToAny(value: JsonNode): Any? = when (value) {
        is JsonNode.Str -> value.value
        is JsonNode.Num -> {
            value.raw.toDoubleOrNull()?.let { d ->
                if (d == d.toLong().toDouble()) d.toLong() else d
            } ?: value.raw
        }
        is JsonNode.Bool -> value.value
        JsonNode.Null -> null
        is JsonNode.Obj -> value.entries.mapValues { (_, v) -> jsonToAny(v) }
        is JsonNode.Arr -> value.items.map { jsonToAny(it) }
    }

    /**
     * Returns the display text of a successful tool call.
     *
     * Prefers `structuredContent` (what this project's servers return), falls back to the `content`
     * array, and finally returns the whole result so nothing is silently swallowed.
     */
    private fun extractContent(result: JsonNode?): String {
        val obj = (result as? JsonNode.Obj)?.entries
            ?: return result?.let { JsonText.compact(it) } ?: ""
        val structured = obj["structuredContent"]
        if (structured != null && structured !is JsonNode.Null) {
            return JsonText.compact(structured)
        }
        val content = obj["content"]
        if (content != null && content !is JsonNode.Null) {
            return JsonText.compact(content)
        }
        return JsonText.compact(result)
    }

    /** Parses an SSE `event: endpoint` line and returns the data URL. */
    private fun extractEndpoint(sseText: String): String? {
        var eventType: String? = null
        for (line in sseText.lines()) {
            val trimmed = line.trim()
            when {
                trimmed.startsWith("event:") -> eventType = trimmed.removePrefix("event:").trim()
                trimmed.startsWith("data:") && eventType == "endpoint" -> {
                    return trimmed.removePrefix("data:").trim()
                }
            }
        }
        return null
    }

    private fun track(connectionId: String, future: CompletableFuture<*>) {
        pending[connectionId] = future
        future.whenComplete { _, _ -> pending.remove(connectionId, future) }
    }

    /** Cancels every in-flight future. Call when the tool window is disposed. */
    fun cancelAll() {
        pending.values.forEach { it.cancel(true) }
        pending.clear()
    }

    companion object {
        /** Streamable HTTP requires both media types so the server may pick either. */
        const val ACCEPT_JSON_OR_SSE = "application/json, text/event-stream"

        fun describeError(error: Throwable): String {
            val cause = unwrap(error)
            val message = cause.message?.takeIf { it.isNotBlank() } ?: cause.javaClass.simpleName
            return when (cause) {
                is CancellationException -> "Cancelled"
                is McpDiscoveryException -> "Discovery failed: $message"
                is McpException -> message
                is java.net.http.HttpConnectTimeoutException -> "Connection timed out: $message"
                is java.net.ConnectException -> "Could not connect" +
                    (cause.message?.let { ": $it" } ?: " (connection refused)")
                else -> message
            }
        }

        private fun unwrap(error: Throwable): Throwable {
            var current = error
            while ((current is CompletionException || current is java.util.concurrent.ExecutionException) &&
                current.cause != null
            ) {
                current = current.cause!!
            }
            return current
        }
    }
}

/** Thrown when MCP server discovery fails. */
class McpDiscoveryException(val connectionName: String, message: String) : Exception(message)

/** Generic MCP protocol or transport error. */
class McpException(message: String) : Exception(message)