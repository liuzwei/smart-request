package dev.smartrequest.mcp

import dev.smartrequest.model.KeyValue
import org.junit.Test

/**
 * Manual end-to-end probe against a live MCP server. Ignored by default: it needs a running
 * server and a real token. Enable with -Dsmartrequest.mcp.e2e=true.
 */
class McpLiveProbeTest {

    @Test
    fun `probe live streamable http server`() {
        if (System.getProperty("smartrequest.mcp.e2e") != "true") return
        val token = System.getenv("MCP_TOKEN") ?: error("MCP_TOKEN not set")
        val url = System.getProperty("smartrequest.mcp.url")
            ?: "http://127.0.0.1:9410/studio/mcp?tenantCode=zoogooy"
        val conn = McpConnectionConfig(
            name = "digital-studio",
            transport = McpTransport.STREAMABLE_HTTP,
            url = url,
            headers = mutableListOf(KeyValue.of("Authorization", "Bearer $token")),
            timeoutMs = 20_000
        )
        val client = McpClient()
        try {
            val tools = client.listTools(conn).get()
            println("PROBE TOOLS=" + tools.size + " -> " + tools.joinToString { it.name })
            for (t in tools) {
                val args = when (t.name) {
                    "get_workshop_by_name" -> """{"workshopName":"\u4e0d\u5b58\u5728\u7684\u5de5\u574a"}"""
                    "list_workshops" -> """{"page":1,"size":3,"scope":"ALL"}"""
                    else -> "{}"
                }
                val r = client.callTool(conn, t.name, args).get()
                println(
                    "PROBE CALL " + t.name + " isError=" + r.isError + " " + r.durationMs + "ms -> " +
                        r.contentJson.take(300).replace("\n", " ")
                )
            }
            println("PROBE RESULT=PASS")
        } catch (e: Throwable) {
            println("PROBE RESULT=FAIL " + McpClient.describeError(e))
            throw e
        }
    }
}
