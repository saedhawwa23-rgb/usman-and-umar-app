package com.opendroid.ai.core.connector

import com.google.gson.JsonParser
import java.util.Locale

/**
 * Requirement 5, MCP half: talk to an external MCP server, discover the tools it offers, and
 * register them so they can be executed.
 *
 * Discovery is a JSON-RPC `tools/list` call. Execution reuses [McpConnector], which issues
 * `tools/call` over the same endpoint and returns the server's JSON result. Once registered, an MCP
 * tool is invoked through [UniversalToolRegistry.execute], so the kill switch, the approval gate and
 * the execution log apply exactly as they do to every other connector.
 */
class McpToolDiscovery(
    private val transport: HttpConnectorTransport = HttpConnectorTransport(),
) {

    sealed interface Result {
        data class Success(val tools: List<ConnectorTool>) : Result
        data class Failure(val reason: String) : Result
    }

    /** Calls `tools/list` on [endpoint] and maps each remote tool into a [ConnectorTool]. */
    suspend fun discover(
        connectorId: String,
        endpoint: String,
        bearer: String? = null,
    ): Result {
        if (!endpoint.startsWith("https://") && !endpoint.startsWith("http://")) {
            return Result.Failure("MCP endpoint must be an http(s) URL")
        }
        // DeepWiki and other streamable HTTP MCP servers accept this JSON-RPC tools/list shape.
        val request = """
            {"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}
        """.trimIndent()
        val response = runCatching { transport.post(endpoint, request, bearer) }
            .getOrElse { return Result.Failure("MCP discovery request failed: ${it.message ?: it::class.simpleName}") }
        if (response.code !in 200..299) {
            val accept = HttpConnectorTransport.MCP_ACCEPT_HEADER
            return if (response.code == 401 || response.code == 403) {
                Result.Failure(McpConnector.AUTH_FAILURE_MESSAGE)
            } else if (response.code == 406) {
                Result.Failure("MCP server returned HTTP 406 (Accept: $accept)")
            } else {
                Result.Failure("MCP server returned HTTP ${response.code}")
            }
        }
        val responseBody = response.body
            .takeIf { !response.contentType.orEmpty().lowercase(Locale.US).startsWith("text/event-stream") }
            ?: parseSseData(response.body)
        val root = runCatching { JsonParser.parseString(responseBody).asJsonObject }
            .getOrElse { return Result.Failure("MCP response was not a JSON object") }
        root.getAsJsonObject("error")?.let {
            return Result.Failure("MCP error: ${it.get("message")?.asString ?: it.toString()}")
        }
        val remoteTools = root.getAsJsonObject("result")?.getAsJsonArray("tools")
            ?: return Result.Failure("MCP response had no result.tools array")
        val tools = remoteTools.mapNotNull { element ->
            val obj = runCatching { element.asJsonObject }.getOrNull() ?: return@mapNotNull null
            val name = obj.get("name")?.asString?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            ConnectorTool(
                connectorId = connectorId,
                name = name,
                description = obj.get("description")?.asString ?: "MCP tool $name",
                // Copy the server's declared input schema through unchanged; a server that omits it
                // gets an empty object schema rather than an invented one.
                parametersJsonSchema = obj.get("inputSchema")?.toString() ?: "{}",
                risk = ConnectorRisk.READ_ONLY,
            )
        }
        if (tools.isEmpty()) return Result.Failure("MCP server declared no tools")
        return Result.Success(tools)
    }

    /** Extract the first JSON-RPC event from an MCP SSE response. SSE payloads use `data:` lines. */
    private fun parseSseData(body: String): String = body.lineSequence()
        .map { it.trim() }
        .filter { it.startsWith("data:") }
        .map { it.removePrefix("data:").trim() }
        .firstOrNull { it.isNotBlank() && it != "[DONE]" }
        ?: body

    /** Discovers and registers in one step. Returns the qualified names now available. */
    suspend fun discoverAndRegister(
        registry: UniversalToolRegistry,
        connectorId: String,
        displayName: String,
        endpoint: String,
        bearer: String? = null,
    ): kotlin.Result<List<String>> = when (val result = discover(connectorId, endpoint, bearer)) {
        is Result.Success -> {
            registry.registerMcp(connectorId, displayName, endpoint, result.tools, bearer)
            kotlin.Result.success(result.tools.map { it.qualifiedName })
        }
        is Result.Failure -> kotlin.Result.failure(IllegalStateException(result.reason))
    }
}
