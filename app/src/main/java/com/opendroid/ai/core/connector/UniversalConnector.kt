package com.opendroid.ai.core.connector

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.net.URLEncoder
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import javax.inject.Inject
import javax.inject.Singleton

/** Connector families are intentionally generic so new services do not require agent changes. */
enum class ConnectorKind { MCP, REST, OAUTH, CLI, WEBHOOK, DEVELOPER_PLATFORM, CLOUD, HOSTING, DEVICE }
enum class ConnectorRisk(val severity: Int) { READ_ONLY(1), REVERSIBLE(2), SENSITIVE(3), HIGH(4), CRITICAL(5), DESTRUCTIVE(5) }

data class ConnectorCredentialRef(val id: String, val kind: String = "api_key")

data class ConnectorTool(
    val connectorId: String,
    val name: String,
    val description: String,
    val parametersJsonSchema: String,
    val risk: ConnectorRisk = ConnectorRisk.READ_ONLY,
    val credential: ConnectorCredentialRef? = null,
    /** Stable model-facing function name, set only by the trusted registry. */
    val toolNameOverride: String? = null,
    /** Trusted resource host bound by registration, never sourced from model arguments. */
    val host: String? = null,
) {
    /** Canonical registry name; provider-safe aliases are built and collision-checked per request. */
    val qualifiedName: String get() = toolNameOverride ?: if (connectorId == "colab") "colab.$name" else "connector_${connectorId}__${name}"
}

data class ConnectorInvocation(
    val invocationId: String = UUID.randomUUID().toString(),
    val tool: ConnectorTool,
    val argumentsJson: String,
    val credential: ConnectorCredentialRef? = tool.credential,
    val approvedByUser: Boolean = false,
)

data class ConnectorResult(
    val success: Boolean,
    val output: String = "",
    val error: String? = null,
    val redacted: Boolean = true
)

/**
 * Classifies a failed connector call. A user denial is a deliberate owner decision, not a
 * tool failure: it must not be reported as "failed", and it must not count toward the
 * stop-after-two-consecutive-failures rule in the unified agent loop.
 */
internal object ToolOutcome {
    const val USER_DENIAL_ERROR = "user denied"

    fun isUserDenial(error: String?): Boolean = error?.trim().equals(USER_DENIAL_ERROR, ignoreCase = true)
}

enum class ApprovalDecision { ALLOW, DENY, NEEDS_USER_APPROVAL }

interface ConnectorApprovalGate {
    suspend fun decide(invocation: ConnectorInvocation): ApprovalDecision
}

/** Default-safe gate: only read-only and reversible actions can run unattended. */
object DefaultConnectorApprovalGate : ConnectorApprovalGate {
    override suspend fun decide(invocation: ConnectorInvocation): ApprovalDecision = when {
        invocation.tool.risk.severity <= ConnectorRisk.REVERSIBLE.severity -> ApprovalDecision.ALLOW
        else -> ApprovalDecision.NEEDS_USER_APPROVAL
    }
}

/** The secret value is available only inside this callback and is never passed to Needle. */
interface ConnectorCredentialResolver {
    suspend fun <T> withSecret(ref: ConnectorCredentialRef?, block: suspend (String?) -> T): T
}

interface UniversalConnector {
    val id: String
    val displayName: String
    val kind: ConnectorKind
    fun tools(): List<ConnectorTool>
    suspend fun execute(invocation: ConnectorInvocation, credentials: ConnectorCredentialResolver): ConnectorResult
}

interface ConnectorExecutionLog {
    fun append(record: ConnectorExecutionRecord)
    fun recent(limit: Int = 50): List<ConnectorExecutionRecord>
}

data class ConnectorExecutionRecord(
    val invocationId: String,
    val connectorId: String,
    val toolName: String,
    val risk: ConnectorRisk,
    val status: String,
    val error: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
    val argumentSummary: String? = null,
)

/** In-memory log for the process; callers can persist redacted records through Room later. */
@Singleton
class InMemoryConnectorExecutionLog @Inject constructor() : ConnectorExecutionLog {
    private val records = ArrayDeque<ConnectorExecutionRecord>()
    @Synchronized override fun append(record: ConnectorExecutionRecord) {
        records.addLast(record)
        while (records.size > 200) records.removeFirst()
    }
    @Synchronized override fun recent(limit: Int): List<ConnectorExecutionRecord> =
        records.toList().takeLast(limit.coerceIn(1, 200))
}

internal fun summarizeToolArguments(raw: String): String = runCatching {
    val obj = JsonParser.parseString(raw).asJsonObject
    obj.entrySet().sortedBy { it.key }.joinToString(prefix = "{", postfix = "}") { (key, value) ->
        val rendered = when {
            Regex("(?i)(token|secret|password|api.?key|authorization|credential)").containsMatchIn(key) -> "\"[REDACTED]\""
            Regex("(?i)(text|content|prompt|message|markdown)").containsMatchIn(key) -> "\"[text length=${value.toString().length}]\""
            else -> value.toString().take(160)
        }
        "\"${key.take(80)}\":$rendered"
    }.take(2_000)
}.getOrDefault("[unavailable argument summary]")

@Singleton
class UniversalToolRegistry @Inject constructor() {
    private val connectors = LinkedHashMap<String, UniversalConnector>()

    @Synchronized fun register(connector: UniversalConnector) {
        require(connector.id.matches(Regex("[a-z0-9][a-z0-9._-]{0,63}"))) { "Invalid connector id" }
        val proposedTools = connectors.filterKeys { it != connector.id }.values.flatMap { it.tools() } + connector.tools()
        require(proposedTools.map { it.qualifiedName }.distinct().size == proposedTools.size) {
            "Connector tool names must be unique"
        }
        // This validates provider-safe spelling and the reverse map before the connector
        // becomes visible. Dynamic FMHY tools are checked again when each request is built.
        ProviderToolNameMapping.fromCanonicalNames(proposedTools.map { it.qualifiedName })
        connectors[connector.id] = connector
    }

    @Synchronized fun unregister(id: String) { connectors.remove(id) }
    @Synchronized fun all(): List<UniversalConnector> = connectors.values.toList()
    @Synchronized fun allTools(): List<ConnectorTool> = connectors.values.flatMap { it.tools() }
    @Synchronized fun findTool(qualifiedName: String): ConnectorTool? = allTools().find { it.qualifiedName == qualifiedName }
    @Synchronized fun connectorFor(id: String): UniversalConnector? = connectors[id]

    /** Register a generic HTTP-backed manifest; no agent or model code changes are required. */
    fun registerHttpManifest(
        id: String,
        displayName: String,
        kind: ConnectorKind,
        baseUrl: String,
        tools: List<ConnectorTool>,
        methodByTool: Map<String, String> = emptyMap(),
        pathByTool: Map<String, String> = emptyMap(),
        staticHeaders: Map<String, String> = emptyMap()
    ) = register(HttpConnector(id, displayName, kind, baseUrl, tools, methodByTool, pathByTool, staticHeaders))

    fun registerMcp(
        id: String,
        displayName: String,
        endpoint: String,
        tools: List<ConnectorTool>,
        bearer: String? = null,
    ) = register(McpConnector(id, displayName, endpoint, tools, bearer = bearer))

    suspend fun execute(
        invocation: ConnectorInvocation,
        credentials: ConnectorCredentialResolver,
        approval: ConnectorApprovalGate = DefaultConnectorApprovalGate,
        log: ConnectorExecutionLog = InMemoryConnectorExecutionLog()
    ): ConnectorResult {
        val argumentLimit = if (invocation.tool.connectorId == "colab" && invocation.tool.name == "files_write") {
            OpenSwarmToolCatalog.MAX_FILE_ARGUMENT_CHARS
        } else 64_000
        if (invocation.argumentsJson.length > argumentLimit) {
            return ConnectorResult(false, error = "Tool arguments exceed the safety limit")
        }
        val registeredTool = findTool(invocation.tool.qualifiedName)
        if (registeredTool == null || registeredTool.connectorId != invocation.tool.connectorId) {
            log.append(ConnectorExecutionRecord(invocation.invocationId, invocation.tool.connectorId, invocation.tool.name, invocation.tool.risk, "rejected", "Tool is not registered", argumentSummary = summarizeToolArguments(invocation.argumentsJson)))
            return ConnectorResult(false, error = "Tool is not registered")
        }
        val arguments = runCatching { JsonParser.parseString(invocation.argumentsJson) }.getOrNull()
        if (arguments == null || !arguments.isJsonObject) {
            return ConnectorResult(false, error = "Tool arguments must be a JSON object")
        }
        val canonicalInvocation = invocation.copy(tool = registeredTool, credential = registeredTool.credential)
        if (!KillSwitch.isEnabled) {
            val blocked = "Action blocked by Kill Switch"
            log.append(ConnectorExecutionRecord(invocation.invocationId, invocation.tool.connectorId, invocation.tool.name, invocation.tool.risk, "blocked", blocked, argumentSummary = summarizeToolArguments(invocation.argumentsJson)))
            return ConnectorResult(false, error = blocked)
        }
        val decision = approval.decide(canonicalInvocation)
        if (decision != ApprovalDecision.ALLOW) {
            val status = if (decision == ApprovalDecision.DENY) "denied" else "approval_required"
            log.append(ConnectorExecutionRecord(invocation.invocationId, invocation.tool.connectorId, invocation.tool.name, invocation.tool.risk, status, argumentSummary = summarizeToolArguments(invocation.argumentsJson)))
            return ConnectorResult(false, error = if (decision == ApprovalDecision.DENY) "user denied" else "User approval required")
        }
        val connector = connectorFor(registeredTool.connectorId)
            ?: return ConnectorResult(false, error = "Connector is not registered")
        return try {
            val authorizedInvocation = canonicalInvocation.copy(approvedByUser = canonicalInvocation.approvedByUser || requiresExplicitApproval(registeredTool))
            connector.execute(authorizedInvocation, credentials).also {
                log.append(ConnectorExecutionRecord(invocation.invocationId, connector.id, invocation.tool.name, invocation.tool.risk, if (it.success) "success" else "failed", it.error, argumentSummary = summarizeToolArguments(invocation.argumentsJson)))
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            log.append(ConnectorExecutionRecord(invocation.invocationId, connector.id, invocation.tool.name, invocation.tool.risk, "cancelled", argumentSummary = summarizeToolArguments(invocation.argumentsJson)))
            throw cancelled
        } catch (t: Throwable) {
            log.append(ConnectorExecutionRecord(invocation.invocationId, connector.id, invocation.tool.name, invocation.tool.risk, "failed", t.message ?: "connector error", argumentSummary = summarizeToolArguments(invocation.argumentsJson)))
            ConnectorResult(false, error = t.message ?: "Connector execution failed")
        }
    }
}

/** Generic REST/webhook connector. Secrets are added only to the transport request. */
class HttpConnector(
    override val id: String,
    override val displayName: String,
    override val kind: ConnectorKind,
    private val baseUrl: String,
    private val definitions: List<ConnectorTool>,
    private val methodByTool: Map<String, String> = emptyMap(),
    private val pathByTool: Map<String, String> = emptyMap(),
    private val staticHeaders: Map<String, String> = emptyMap()
) : UniversalConnector {
    override fun tools(): List<ConnectorTool> = definitions
    private val gson = Gson()

    override suspend fun execute(invocation: ConnectorInvocation, credentials: ConnectorCredentialResolver): ConnectorResult =
        withContext(Dispatchers.IO) {
            credentials.withSecret(invocation.credential) { secret ->
                val pathTemplate = pathByTool[invocation.tool.name] ?: "/"
                val method = methodByTool[invocation.tool.name]?.uppercase() ?: "POST"
                val args = runCatching { gson.fromJson(invocation.argumentsJson, JsonObject::class.java) }.getOrNull()
                    ?: return@withSecret ConnectorResult(false, error = "Tool arguments were not a JSON object")
                val placeholderNames = PLACEHOLDER.findAll(pathTemplate).map { it.groupValues[1] }.toList()
                val missing = placeholderNames.firstOrNull { args.get(it)?.asString.isNullOrBlank() }
                if (missing != null) {
                    return@withSecret ConnectorResult(false, error = "Required parameter is missing: $missing")
                }
                val path = PLACEHOLDER.replace(pathTemplate) { match ->
                    val value = args.get(match.groupValues[1]).asString
                    require(value.length <= 2_000 && value.none { it.isISOControl() }) { "Parameter is invalid" }
                    URLEncoder.encode(value, "UTF-8").replace("+", "%20")
                }
                val requestUrl = baseUrl.trimEnd('/') + "/" + path.trimStart('/')
                val bodyJson = buildBody(args, placeholderNames)
                val connection = (URL(requestUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    doInput = true
                    if (method != "GET" && method != "DELETE") doOutput = true
                    staticHeaders.forEach { (key, value) -> setRequestProperty(key, value) }
                    if (!secret.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $secret")
                    setRequestProperty("Content-Type", "application/json")
                }
                try {
                    if (connection.doOutput) connection.outputStream.use { it.write(bodyJson.toByteArray()) }
                    val code = connection.responseCode
                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty().take(32_000)
                    if (code in 200..299) ConnectorResult(true, body) else ConnectorResult(false, error = "HTTP $code: $body")
                } finally { connection.disconnect() }
            }
        }

    /**
     * The request body is the `body` argument when the importer produced one (the request body
     * schema), otherwise every argument that was not consumed as a path or query placeholder.
     * This keeps a hand-registered connector behaving exactly as before.
     */
    private fun buildBody(args: JsonObject, placeholders: List<String>): String {
        val explicitBody = args.get("body")
        if (explicitBody != null && explicitBody.isJsonObject) return explicitBody.toString()
        val body = JsonObject()
        args.entrySet().forEach { (key, value) ->
            if (key !in placeholders && key != "body") body.add(key, value)
        }
        return body.toString()
    }

    private companion object {
        val PLACEHOLDER = Regex("\\{([A-Za-z0-9_]+)}")
    }
}
