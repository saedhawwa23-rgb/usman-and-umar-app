package com.opendroid.ai.core.remote.provider

import com.google.gson.JsonParser
import com.opendroid.ai.core.connector.ConnectorCredentialResolver
import com.opendroid.ai.core.connector.ConnectorInvocation
import com.opendroid.ai.core.connector.ConnectorKind
import com.opendroid.ai.core.connector.ConnectorResult
import com.opendroid.ai.core.connector.ConnectorRisk
import com.opendroid.ai.core.connector.ConnectorTool
import com.opendroid.ai.core.connector.UniversalConnector
import com.opendroid.ai.remote.protocol.InputEvent
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * MCP-facing remote-desktop and gateway tools for the hybrid orchestrator.
 *
 * Registration honesty (Phase 3 contract): a tool is listed in [tools] only when at least one
 * registered provider genuinely implements it in this build, or when the tool is a pure
 * configuration/status read over stored state. Capabilities no provider implements return a
 * structured NOT_IMPLEMENTED / BLOCKED result from the provider layer and are never
 * registered as working tools:
 *  - RustDesk live sessions (screenshot/input/start/end/reconnect/revoke for a RustDesk
 *    device) → BLOCKED with upstream-gap evidence, routed per-device at call time;
 *  - QuickDesk everything → not registered at all (evaluation only);
 *  - gateway exit-node listing/selection over a live mesh → NOT_IMPLEMENTED (the external
 *    Tailscale client owns the mesh; this app stores the owner's intended selection only).
 *
 * Approval: mutating/sensitive tools carry SENSITIVE/HIGH risk, so the existing
 * [com.opendroid.ai.core.connector.UniversalToolRegistry] approval gate (Human Approval)
 * must ALLOW before execution, and the registry marks the invocation approvedByUser. This
 * connector re-checks approvedByUser for every mutating tool as defense in depth: a direct
 * call that bypasses the registry still cannot mutate without approval.
 *
 * Every execution writes a redaction-safe [HybridAuditEvent] (event id, device id, action,
 * timestamp, approval state, result, provider). Arguments are never logged; outputs are
 * built from provider-reported state only and passed through [CredentialRedactor].
 */
class RemoteDesktopMcpConnector(
    private val registry: RemoteAccessProviderRegistry,
    private val gateway: GatewayCoordinator,
    private val configStore: ProviderConfigStore,
    private val auditLog: HybridAuditLog,
    private val inputBlocked: () -> Boolean = { false },
    private val onGatewayConnect: suspend () -> ProviderResult<Unit> = {
        ProviderResult.NotImplemented(
            RemoteProviderId.HEADSCALE_VIA_TAILSCALE_CLIENT,
            ProviderCapability.START_SESSION,
            "The external Tailscale app owns the VPN connection; this tool records intent " +
                "and returns guidance instead of connecting anything itself.",
        )
    },
    private val onGatewayDisconnect: suspend () -> ProviderResult<Unit> = {
        ProviderResult.Success(Unit)
    },
) : UniversalConnector {

    override val id: String = CONNECTOR_ID
    override val displayName: String = "Remote desktop & Headscale gateway"
    override val kind: ConnectorKind = ConnectorKind.MCP

    /**
     * The honest tool list. Remote-desktop tools are registered because the desktop-agent
     * provider implements them; per-device routing still returns BLOCKED/NOT_IMPLEMENTED for
     * devices whose provider cannot perform the operation.
     */
    override fun tools(): List<ConnectorTool> = listOf(
        ConnectorTool(
            connectorId = CONNECTOR_ID, name = "list_devices",
            description = "List devices reported by every remote-access provider (status, capabilities, last seen).",
            parametersJsonSchema = """{"type":"object","properties":{"provider":{"type":"string","enum":["EXISTING_DESKTOP_AGENT","RUSTDESK_SELF_HOSTED","QUICKDESK","HEADSCALE_VIA_TAILSCALE_CLIENT"]}},"additionalProperties":false}""",
            risk = ConnectorRisk.READ_ONLY,
        ),
        ConnectorTool(
            connectorId = CONNECTOR_ID, name = "get_status",
            description = "Get the provider-reported status of one device.",
            parametersJsonSchema = """{"type":"object","required":["deviceId"],"properties":{"deviceId":{"type":"string"},"provider":{"type":"string"}},"additionalProperties":false}""",
            risk = ConnectorRisk.READ_ONLY,
        ),
        ConnectorTool(
            connectorId = CONNECTOR_ID, name = "capture_screenshot",
            description = "Capture one screenshot frame from a connected desktop. Requires owner approval; returns image metadata and size, never raw pixels to the model.",
            parametersJsonSchema = """{"type":"object","required":["deviceId"],"properties":{"deviceId":{"type":"string"},"provider":{"type":"string"},"maxWidth":{"type":"integer"},"quality":{"type":"integer"}},"additionalProperties":false}""",
            risk = ConnectorRisk.SENSITIVE,
        ),
        ConnectorTool(
            connectorId = CONNECTOR_ID, name = "send_input",
            description = "Send one input event (mouse/key/text) to a connected desktop. Requires owner approval and an unblocked input path.",
            parametersJsonSchema = """{"type":"object","required":["deviceId","kind"],"properties":{"deviceId":{"type":"string"},"provider":{"type":"string"},"kind":{"type":"string","enum":["mouse_move","mouse_down","mouse_up","mouse_wheel","key_down","key_up","text"]},"x":{"type":"integer"},"y":{"type":"integer"},"button":{"type":"integer"},"keyCode":{"type":"integer"},"text":{"type":"string"},"wheel":{"type":"integer"}},"additionalProperties":false}""",
            risk = ConnectorRisk.HIGH,
        ),
        ConnectorTool(
            connectorId = CONNECTOR_ID, name = "start_session",
            description = "Start a session to a device. Requires owner approval. Desktop-agent sessions are owner-driven; RustDesk live sessions are BLOCKED in this build.",
            parametersJsonSchema = """{"type":"object","required":["deviceId"],"properties":{"deviceId":{"type":"string"},"provider":{"type":"string"}},"additionalProperties":false}""",
            risk = ConnectorRisk.HIGH,
        ),
        ConnectorTool(
            connectorId = CONNECTOR_ID, name = "end_session",
            description = "End the active session to a device. Requires owner approval.",
            parametersJsonSchema = """{"type":"object","required":["deviceId"],"properties":{"deviceId":{"type":"string"},"provider":{"type":"string"}},"additionalProperties":false}""",
            risk = ConnectorRisk.SENSITIVE,
        ),
        ConnectorTool(
            connectorId = CONNECTOR_ID, name = "gateway_status",
            description = "Status of the Headscale-via-Tailscale gateway: configured server, VPN-slot conflict, last error.",
            parametersJsonSchema = """{"type":"object","additionalProperties":false}""",
            risk = ConnectorRisk.READ_ONLY,
        ),
        ConnectorTool(
            connectorId = CONNECTOR_ID, name = "gateway_connect",
            description = "Record the intent to use the configured Headscale server and return the manual Tailscale-app steps. Never connects or reconfigures any VPN itself. Requires owner approval.",
            parametersJsonSchema = """{"type":"object","additionalProperties":false}""",
            risk = ConnectorRisk.SENSITIVE,
        ),
        ConnectorTool(
            connectorId = CONNECTOR_ID, name = "gateway_disconnect",
            description = "Clear this app's local gateway state only. Never stops the Tailscale app or any other VPN. Requires owner approval.",
            parametersJsonSchema = """{"type":"object","additionalProperties":false}""",
            risk = ConnectorRisk.SENSITIVE,
        ),
        ConnectorTool(
            connectorId = CONNECTOR_ID, name = "gateway_list_exit_nodes",
            description = "List exit-node choices known to this app (the owner's saved selection). Live mesh enumeration is NOT_IMPLEMENTED because the external Tailscale client owns the mesh.",
            parametersJsonSchema = """{"type":"object","additionalProperties":false}""",
            risk = ConnectorRisk.READ_ONLY,
        ),
        ConnectorTool(
            connectorId = CONNECTOR_ID, name = "gateway_select_exit_node",
            description = "Save the owner's preferred exit node in gateway configuration (guidance only; applied inside the Tailscale app). Requires owner approval.",
            parametersJsonSchema = """{"type":"object","required":["exitNode"],"properties":{"exitNode":{"type":"string"}},"additionalProperties":false}""",
            risk = ConnectorRisk.SENSITIVE,
        ),
        ConnectorTool(
            connectorId = CONNECTOR_ID, name = "gateway_list_routes",
            description = "List the routes saved in gateway configuration.",
            parametersJsonSchema = """{"type":"object","additionalProperties":false}""",
            risk = ConnectorRisk.READ_ONLY,
        ),
    )

    override suspend fun execute(
        invocation: ConnectorInvocation,
        credentials: ConnectorCredentialResolver,
    ): ConnectorResult {
        val args = parseArgs(invocation.argumentsJson)
            ?: return auditedFailure(invocation, null, null, "Arguments must be a JSON object.")
        val deviceId = args.string("deviceId")
        val providerId = args.string("provider")?.let { runCatching { RemoteProviderId.valueOf(it) }.getOrNull() }

        // Defense in depth: mutating tools require the Human Approval marker even when this
        // connector is invoked directly, bypassing UniversalToolRegistry.
        if (invocation.tool.risk.severity >= ConnectorRisk.SENSITIVE.severity && !invocation.approvedByUser) {
            return auditedFailure(
                invocation, deviceId, providerId,
                "Owner approval required for ${invocation.tool.name}.",
                approvalState = "not_approved",
            )
        }

        return try {
            when (invocation.tool.name) {
                "list_devices" -> listDevices(invocation, providerId)
                "get_status" -> getStatus(invocation, args, providerId)
                "capture_screenshot" -> captureScreenshot(invocation, args, providerId)
                "send_input" -> sendInput(invocation, args, providerId)
                "start_session" -> startSession(invocation, args, providerId)
                "end_session" -> endSession(invocation, args, providerId)
                "gateway_status" -> gatewayStatus(invocation)
                "gateway_connect" -> gatewayConnect(invocation)
                "gateway_disconnect" -> gatewayDisconnect(invocation)
                "gateway_list_exit_nodes" -> gatewayListExitNodes(invocation)
                "gateway_select_exit_node" -> gatewaySelectExitNode(invocation, args)
                "gateway_list_routes" -> gatewayListRoutes(invocation)
                else -> auditedFailure(invocation, deviceId, providerId, "Unknown tool ${invocation.tool.name}.")
            }
        } catch (e: Exception) {
            auditedFailure(invocation, deviceId, providerId, CredentialRedactor.redact(e.message ?: "Tool execution failed."))
        }
    }

    // ---- remote_desktop.* ----

    private suspend fun listDevices(invocation: ConnectorInvocation, providerId: RemoteProviderId?): ConnectorResult {
        val providers = if (providerId == null) registry.all() else listOfNotNull(registry.provider(providerId))
        val devices = buildJsonObject {
            put("devices", kotlinx.serialization.json.JsonArray(buildList {
                for (provider in providers) {
                    when (val result = provider.listDevices()) {
                        is ProviderResult.Success -> result.value.forEach { device ->
                            add(buildJsonObject {
                                put("deviceId", device.deviceId)
                                put("displayName", device.displayName)
                                put("provider", device.providerId.name)
                                put("state", device.state.name)
                                put("capabilities", kotlinx.serialization.json.JsonArray(device.capabilities.map { JsonPrimitive(it.name) }))
                                device.lastSeenMs?.let { put("lastSeenMs", it) }
                                device.detail?.let { put("detail", CredentialRedactor.redact(it)) }
                            })
                        }
                        is ProviderResult.NotImplemented -> Unit // evaluation-only: contributes no devices, honestly
                        is ProviderResult.Blocked -> Unit
                        is ProviderResult.Failure -> Unit
                    }
                }
            }))
        }
        return auditedSuccess(invocation, null, providerId, JSON.encodeToString(devices))
    }

    private suspend fun getStatus(invocation: ConnectorInvocation, args: JsonObject, providerId: RemoteProviderId?): ConnectorResult {
        val deviceId = args.string("deviceId")
            ?: return auditedFailure(invocation, null, providerId, "deviceId is required.")
        val provider = resolveProvider(deviceId, providerId)
            ?: return auditedFailure(invocation, deviceId, providerId, "No provider knows device '$deviceId'.")
        return when (val result = provider.getStatus(deviceId)) {
            is ProviderResult.Success -> auditedSuccess(
                invocation, deviceId, provider.id,
                JSON.encodeToString(buildJsonObject {
                    put("deviceId", result.value.deviceId)
                    put("provider", result.value.providerId.name)
                    put("state", result.value.state.name)
                    result.value.detail?.let { put("detail", CredentialRedactor.redact(it)) }
                    result.value.lastSeenMs?.let { put("lastSeenMs", it) }
                }),
            )
            else -> providerFailure(invocation, deviceId, result)
        }
    }

    private suspend fun captureScreenshot(invocation: ConnectorInvocation, args: JsonObject, providerId: RemoteProviderId?): ConnectorResult {
        val deviceId = args.string("deviceId")
            ?: return auditedFailure(invocation, null, providerId, "deviceId is required.")
        val provider = resolveProvider(deviceId, providerId)
            ?: return auditedFailure(invocation, deviceId, providerId, "No provider knows device '$deviceId'.")
        val maxWidth = args.int("maxWidth") ?: 1280
        val quality = args.int("quality") ?: 70
        return when (val result = provider.captureScreenshot(deviceId, maxWidth, quality)) {
            is ProviderResult.Success -> auditedSuccess(
                invocation, deviceId, provider.id,
                JSON.encodeToString(buildJsonObject {
                    put("deviceId", deviceId)
                    put("provider", provider.id.name)
                    put("width", result.value.width)
                    put("height", result.value.height)
                    put("format", result.value.format)
                    put("capturedAtMs", result.value.capturedAtMs)
                    put("byteCount", result.value.data.size)
                    put("note", "Screenshot captured; raw pixels are not returned to the model.")
                }),
            )
            else -> providerFailure(invocation, deviceId, result)
        }
    }

    private suspend fun sendInput(invocation: ConnectorInvocation, args: JsonObject, providerId: RemoteProviderId?): ConnectorResult {
        val deviceId = args.string("deviceId")
            ?: return auditedFailure(invocation, null, providerId, "deviceId is required.")
        if (inputBlocked()) {
            return auditedFailure(invocation, deviceId, providerId, "Input is blocked by the kill switch.")
        }
        val provider = resolveProvider(deviceId, providerId)
            ?: return auditedFailure(invocation, deviceId, providerId, "No provider knows device '$deviceId'.")
        val kind = args.string("kind")?.takeIf { it in InputEvent.KINDS }
            ?: return auditedFailure(invocation, deviceId, provider.id, "kind must be one of ${InputEvent.KINDS}.")
        val event = InputEvent(
            kind = kind,
            x = args.int("x") ?: 0,
            y = args.int("y") ?: 0,
            button = args.int("button") ?: 0,
            keyCode = args.int("keyCode") ?: 0,
            text = args.string("text") ?: "",
            wheel = args.int("wheel") ?: 0,
        )
        return when (val result = provider.sendInput(deviceId, event)) {
            is ProviderResult.Success -> auditedSuccess(
                invocation, deviceId, provider.id,
                JSON.encodeToString(buildJsonObject { put("sent", true); put("kind", kind) }),
            )
            else -> providerFailure(invocation, deviceId, result)
        }
    }

    private suspend fun startSession(invocation: ConnectorInvocation, args: JsonObject, providerId: RemoteProviderId?): ConnectorResult {
        val deviceId = args.string("deviceId")
            ?: return auditedFailure(invocation, null, providerId, "deviceId is required.")
        val provider = resolveProvider(deviceId, providerId)
            ?: return auditedFailure(invocation, deviceId, providerId, "No provider knows device '$deviceId'.")
        return when (val result = provider.startSession(deviceId)) {
            is ProviderResult.Success -> auditedSuccess(invocation, deviceId, provider.id, """{"started":true}""")
            else -> providerFailure(invocation, deviceId, result)
        }
    }

    private suspend fun endSession(invocation: ConnectorInvocation, args: JsonObject, providerId: RemoteProviderId?): ConnectorResult {
        val deviceId = args.string("deviceId")
            ?: return auditedFailure(invocation, null, providerId, "deviceId is required.")
        val provider = resolveProvider(deviceId, providerId)
            ?: return auditedFailure(invocation, deviceId, providerId, "No provider knows device '$deviceId'.")
        return when (val result = provider.endSession(deviceId)) {
            is ProviderResult.Success -> auditedSuccess(invocation, deviceId, provider.id, """{"ended":true}""")
            else -> providerFailure(invocation, deviceId, result)
        }
    }

    // ---- gateway.* ----

    private fun gatewayStatus(invocation: ConnectorInvocation): ConnectorResult {
        val state = gateway.state()
        return auditedSuccess(
            invocation, null, RemoteProviderId.HEADSCALE_VIA_TAILSCALE_CLIENT,
            JSON.encodeToString(buildJsonObject {
                put("configured", state.isConfigured)
                put("serverUrl", state.config.serverUrl)
                put("deviceName", state.config.deviceName)
                put("vpnActive", state.vpnActive)
                put("vpnConflict", state.vpnConflict)
                state.conflictExplanation?.let { put("conflict", CredentialRedactor.redact(it)) }
                state.lastError?.let { put("lastError", CredentialRedactor.redact(it)) }
                put("validationProblems", kotlinx.serialization.json.JsonArray(state.validationProblems.map { JsonPrimitive(it) }))
            }),
        )
    }

    private suspend fun gatewayConnect(invocation: ConnectorInvocation): ConnectorResult {
        return when (val result = onGatewayConnect()) {
            is ProviderResult.Success -> auditedSuccess(
                invocation, null, RemoteProviderId.HEADSCALE_VIA_TAILSCALE_CLIENT,
                JSON.encodeToString(buildJsonObject {
                    put("guidance", gateway.connectGuidance())
                    put("note", "No VPN was started or reconfigured by this app.")
                }),
            )
            else -> providerFailure(invocation, null, result)
        }
    }

    private suspend fun gatewayDisconnect(invocation: ConnectorInvocation): ConnectorResult {
        return when (val result = onGatewayDisconnect()) {
            is ProviderResult.Success -> auditedSuccess(
                invocation, null, RemoteProviderId.HEADSCALE_VIA_TAILSCALE_CLIENT,
                JSON.encodeToString(buildJsonObject {
                    put("message", gateway.disconnectLocalState())
                }),
            )
            else -> providerFailure(invocation, null, result)
        }
    }

    private fun gatewayListExitNodes(invocation: ConnectorInvocation): ConnectorResult {
        val config = configStore.loadHeadscale()
        val payload = buildJsonObject {
            put("exitNodes", kotlinx.serialization.json.JsonArray(buildList {
                if (config.exitNode.isNotBlank()) add(JsonPrimitive(config.exitNode))
            }))
            put("liveEnumeration", "NOT_IMPLEMENTED")
            put("detail", "Live mesh enumeration needs the external Tailscale client, which owns the VPN. " +
                "This app stores only the owner's saved selection.")
        }
        return auditedSuccess(invocation, null, RemoteProviderId.HEADSCALE_VIA_TAILSCALE_CLIENT, JSON.encodeToString(payload))
    }

    private fun gatewaySelectExitNode(invocation: ConnectorInvocation, args: JsonObject): ConnectorResult {
        val exitNode = args.string("exitNode")?.trim()
            ?: return auditedFailure(invocation, null, RemoteProviderId.HEADSCALE_VIA_TAILSCALE_CLIENT, "exitNode is required.")
        val current = configStore.loadHeadscale()
        val problems = gateway.saveConfig(current.copy(exitNode = exitNode))
        return if (problems.isEmpty()) {
            auditedSuccess(
                invocation, null, RemoteProviderId.HEADSCALE_VIA_TAILSCALE_CLIENT,
                JSON.encodeToString(buildJsonObject {
                    put("savedExitNode", exitNode)
                    put("note", "Saved as guidance. Apply it inside the Tailscale app; this app does not reconfigure any VPN.")
                }),
            )
        } else {
            auditedFailure(invocation, null, RemoteProviderId.HEADSCALE_VIA_TAILSCALE_CLIENT, problems.first())
        }
    }

    private fun gatewayListRoutes(invocation: ConnectorInvocation): ConnectorResult {
        val config = configStore.loadHeadscale()
        return auditedSuccess(
            invocation, null, RemoteProviderId.HEADSCALE_VIA_TAILSCALE_CLIENT,
            JSON.encodeToString(buildJsonObject {
                put("routes", kotlinx.serialization.json.JsonArray(config.routes.map { JsonPrimitive(it) }))
            }),
        )
    }

    // ---- routing + result mapping ----

    /**
     * Resolve the provider for [deviceId]: explicit provider id wins; otherwise the first
     * provider that lists the device. RustDesk devices resolve to the RustDesk provider, so
     * live operations on them return its structured BLOCKED result.
     */
    private suspend fun resolveProvider(deviceId: String, providerId: RemoteProviderId?): RemoteAccessProvider? {
        if (providerId != null) return registry.provider(providerId)
        for (provider in registry.all()) {
            val listed = provider.listDevices()
            if (listed is ProviderResult.Success && listed.value.any { it.deviceId == deviceId }) {
                return provider
            }
        }
        return null
    }

    private fun providerFailure(invocation: ConnectorInvocation, deviceId: String?, result: ProviderResult<*>): ConnectorResult =
        when (result) {
            is ProviderResult.NotImplemented -> auditedFailure(
                invocation, deviceId, result.providerId,
                "NOT_IMPLEMENTED: ${result.reason}",
            )
            is ProviderResult.Blocked -> auditedFailure(
                invocation, deviceId, result.providerId,
                "BLOCKED: ${result.reason}" + (result.evidence?.let { " Evidence: $it" } ?: ""),
            )
            is ProviderResult.Failure -> auditedFailure(invocation, deviceId, result.providerId, result.reason)
            is ProviderResult.Success -> auditedFailure(invocation, deviceId, null, "Unexpected success in failure mapping.")
        }

    private fun auditedSuccess(
        invocation: ConnectorInvocation,
        deviceId: String?,
        providerId: RemoteProviderId?,
        output: String,
    ): ConnectorResult {
        val redacted = CredentialRedactor.redact(output)
        auditLog.record(
            deviceId = deviceId,
            action = invocation.tool.name,
            approvalState = if (invocation.approvedByUser) "approved" else "not_required",
            result = "success",
            providerId = providerId,
        )
        return ConnectorResult(success = true, output = redacted)
    }

    private fun auditedFailure(
        invocation: ConnectorInvocation,
        deviceId: String?,
        providerId: RemoteProviderId?,
        error: String,
        approvalState: String = if (invocation.approvedByUser) "approved" else "not_required",
    ): ConnectorResult {
        val redacted = CredentialRedactor.redact(error)
        auditLog.record(
            deviceId = deviceId,
            action = invocation.tool.name,
            approvalState = approvalState,
            result = redacted,
            providerId = providerId,
        )
        return ConnectorResult(success = false, error = redacted)
    }

    private fun parseArgs(argumentsJson: String): JsonObject? {
        val element = runCatching { JsonParser.parseString(argumentsJson) }.getOrNull() ?: return null
        if (!element.isJsonObject) return null
        return runCatching { JSON.parseToJsonElement(element.toString()) as? JsonObject }.getOrNull()
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    companion object {
        const val CONNECTOR_ID = "remote-desktop"
        private val JSON = Json { ignoreUnknownKeys = true }
    }
}
