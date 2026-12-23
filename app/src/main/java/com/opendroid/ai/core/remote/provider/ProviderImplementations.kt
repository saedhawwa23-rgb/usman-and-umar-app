package com.opendroid.ai.core.remote.provider

import com.opendroid.ai.core.remote.PairedDesktop
import com.opendroid.ai.core.remote.RemoteDesktopClient
import com.opendroid.ai.remote.protocol.InputEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The existing desktop-agent provider, wrapping the live [RemoteDesktopClient].
 *
 * This is the only provider with a real transport in this build. Screenshot capture uses the
 * client's existing screen-stream: it requests one frame and completes with the first frame
 * the agent sends. If the agent never replies, the result is a structured Failure after the
 * timeout — never a fabricated image.
 */
class ExistingDesktopAgentProvider(
    private val client: RemoteDesktopClient,
    private val pairedDesktops: () -> List<PairedDesktop>,
    private val connectedDeviceId: () -> String? = { null },
    private val screenshotTimeoutMs: Long = DEFAULT_SCREENSHOT_TIMEOUT_MS,
) : RemoteAccessProvider {

    override val id: RemoteProviderId = RemoteProviderId.EXISTING_DESKTOP_AGENT

    override val capabilities: Set<ProviderCapability> = setOf(
        ProviderCapability.LIST_DEVICES,
        ProviderCapability.GET_STATUS,
        ProviderCapability.CAPTURE_SCREENSHOT,
        ProviderCapability.SEND_INPUT,
        ProviderCapability.START_SESSION,
        ProviderCapability.END_SESSION,
        ProviderCapability.RECONNECT,
        ProviderCapability.REVOKE,
    )

    override suspend fun listDevices(): ProviderResult<List<ProviderDevice>> {
        val connectedId = connectedDeviceId()
        val devices = pairedDesktops().map { desktop ->
            val isConnected = connectedId != null && connectedId == desktop.deviceId
            ProviderDevice(
                deviceId = desktop.deviceId,
                displayName = desktop.serverName.ifBlank { desktop.host },
                providerId = id,
                state = if (isConnected) ProviderSessionState.CONNECTED else ProviderSessionState.AVAILABLE,
                capabilities = capabilities,
                detail = "${desktop.host}:${desktop.port}",
            )
        }
        return ProviderResult.Success(devices)
    }

    override suspend fun getStatus(deviceId: String): ProviderResult<ProviderStatus> {
        val known = pairedDesktops().firstOrNull { it.deviceId == deviceId }
            ?: return ProviderResult.Failure(
                id, ProviderCapability.GET_STATUS,
                "No paired desktop with id '$deviceId'.",
            )
        val isConnected = connectedDeviceId() == deviceId
        return ProviderResult.Success(
            ProviderStatus(
                deviceId = deviceId,
                providerId = id,
                state = if (isConnected) ProviderSessionState.CONNECTED else ProviderSessionState.AVAILABLE,
                detail = "${known.serverName} at ${known.host}:${known.port}",
            )
        )
    }

    override suspend fun captureScreenshot(
        deviceId: String,
        maxWidth: Int,
        quality: Int,
    ): ProviderResult<ProviderScreenshot> {
        if (connectedDeviceId() != deviceId) {
            return ProviderResult.Failure(
                id, ProviderCapability.CAPTURE_SCREENSHOT,
                "The desktop '$deviceId' is not connected, so no screenshot can be captured.",
            )
        }
        val frame = CompletableDeferred<com.opendroid.ai.remote.protocol.ScreenFrameCodec.ScreenFrame?>()
        val previous = client.onScreenFrameForProvider
        client.onScreenFrameForProvider = { incoming ->
            previous(incoming)
            if (!frame.isCompleted) frame.complete(incoming)
        }
        return try {
            client.requestScreen(maxWidth.coerceIn(320, 7680), quality.coerceIn(1, 100))
            val received = withTimeoutOrNull(screenshotTimeoutMs) { frame.await() }
                ?: return ProviderResult.Failure(
                    id, ProviderCapability.CAPTURE_SCREENSHOT,
                    "The desktop did not send a screen frame within ${screenshotTimeoutMs}ms.",
                )
            ProviderResult.Success(
                ProviderScreenshot(
                    width = received.width,
                    height = received.height,
                    format = received.format,
                    capturedAtMs = received.capturedAtMs,
                    data = received.data,
                )
            )
        } finally {
            client.onScreenFrameForProvider = previous
        }
    }

    override suspend fun sendInput(deviceId: String, event: InputEvent): ProviderResult<Unit> {
        if (connectedDeviceId() != deviceId) {
            return ProviderResult.Failure(
                id, ProviderCapability.SEND_INPUT,
                "The desktop '$deviceId' is not connected, so input cannot be sent.",
            )
        }
        client.sendInput(event)
        return ProviderResult.Success(Unit)
    }

    override suspend fun startSession(deviceId: String): ProviderResult<Unit> =
        ProviderResult.Failure(
            id, ProviderCapability.START_SESSION,
            "Starting a desktop session is owner-driven from the Remote screen; this provider " +
                "does not open sessions unattended.",
        )

    override suspend fun endSession(deviceId: String): ProviderResult<Unit> {
        client.disconnect("ended by provider request")
        return ProviderResult.Success(Unit)
    }

    override suspend fun reconnect(deviceId: String): ProviderResult<Unit> =
        ProviderResult.Failure(
            id, ProviderCapability.RECONNECT,
            "Reconnect is owner-driven from the Remote screen so trust and input consent are re-checked.",
        )

    override suspend fun revoke(deviceId: String): ProviderResult<Unit> {
        client.revoke()
        return ProviderResult.Success(Unit)
    }

    companion object {
        const val DEFAULT_SCREENSHOT_TIMEOUT_MS = 8_000L
    }
}

/**
 * RustDesk (self-hosted) provider.
 *
 * Configuration is real and validated (see [RustDeskConfig] / [ProviderConfigStore]), but a
 * live session is BLOCKED: this build does not embed the upstream RustDesk Android client,
 * and no native RustDesk library is fabricated. Every live operation returns
 * [ProviderResult.Blocked] with the upstream gap as evidence.
 */
class RustDeskProvider(
    private val configStore: ProviderConfigStore,
) : RemoteAccessProvider {

    override val id: RemoteProviderId = RemoteProviderId.RUSTDESK_SELF_HOSTED

    /** Honest capability set: configuration can be listed/validated, but no live session exists. */
    override val capabilities: Set<ProviderCapability> = setOf(
        ProviderCapability.LIST_DEVICES,
        ProviderCapability.GET_STATUS,
    )

    private fun blocked(capability: ProviderCapability): ProviderResult.Blocked =
        ProviderResult.Blocked(
            providerId = id,
            capability = capability,
            reason = "Live RustDesk sessions are not available in this build: the upstream RustDesk " +
                "Android client is not integrated and no RustDesk native library is bundled.",
            evidence = UPSTREAM_GAP_EVIDENCE,
        )

    override suspend fun listDevices(): ProviderResult<List<ProviderDevice>> {
        val config = configStore.loadRustDesk()
        if (config.deviceId.isBlank()) {
            return ProviderResult.Success(emptyList())
        }
        return ProviderResult.Success(
            listOf(
                ProviderDevice(
                    deviceId = config.deviceId,
                    displayName = "RustDesk device ${config.deviceId}",
                    providerId = id,
                    state = ProviderSessionState.BLOCKED,
                    capabilities = capabilities,
                    detail = "Configured (ID server ${config.idServer.ifBlank { "public" }}); " +
                        "live session BLOCKED — upstream RustDesk Android client not integrated.",
                )
            )
        )
    }

    override suspend fun getStatus(deviceId: String): ProviderResult<ProviderStatus> {
        val config = configStore.loadRustDesk()
        if (config.deviceId.isBlank() || config.deviceId != deviceId) {
            return ProviderResult.Failure(
                id, ProviderCapability.GET_STATUS,
                "No RustDesk device '$deviceId' is configured.",
            )
        }
        return blocked(ProviderCapability.GET_STATUS)
    }

    override suspend fun captureScreenshot(
        deviceId: String,
        maxWidth: Int,
        quality: Int,
    ): ProviderResult<ProviderScreenshot> = blocked(ProviderCapability.CAPTURE_SCREENSHOT)

    override suspend fun sendInput(deviceId: String, event: InputEvent): ProviderResult<Unit> =
        blocked(ProviderCapability.SEND_INPUT)

    override suspend fun startSession(deviceId: String): ProviderResult<Unit> =
        blocked(ProviderCapability.START_SESSION)

    override suspend fun endSession(deviceId: String): ProviderResult<Unit> =
        blocked(ProviderCapability.END_SESSION)

    override suspend fun reconnect(deviceId: String): ProviderResult<Unit> =
        blocked(ProviderCapability.RECONNECT)

    override suspend fun revoke(deviceId: String): ProviderResult<Unit> =
        blocked(ProviderCapability.REVOKE)

    companion object {
        /**
         * The upstream gap, stated plainly so a BLOCKED result is auditable:
         * integrating the full upstream RustDesk Android client is out of scope for this
         * session, and fabricating a native .so/JNI bridge would be a false claim.
         */
        const val UPSTREAM_GAP_EVIDENCE =
            "No RustDesk Android client AAR/.so is vendored in third_party/, app/build.gradle " +
                "declares no RustDesk dependency, and no JNI bridge exists in the tree. " +
                "Configuration/storage/UI are implemented; the live client session is BLOCKED."
    }
}

/**
 * QuickDesk provider — evaluation only.
 *
 * Declares no capabilities. Every operation returns structured NOT_IMPLEMENTED so the UI and
 * MCP layers can show it as an evaluated option without registering it as working.
 */
class QuickDeskProvider : RemoteAccessProvider {

    override val id: RemoteProviderId = RemoteProviderId.QUICKDESK
    override val capabilities: Set<ProviderCapability> = emptySet()

    private fun notImplemented(capability: ProviderCapability): ProviderResult.NotImplemented =
        ProviderResult.NotImplemented(
            providerId = id,
            capability = capability,
            reason = "QuickDesk is evaluation-only in this build and is not integrated.",
        )

    override suspend fun listDevices(): ProviderResult<List<ProviderDevice>> =
        notImplemented(ProviderCapability.LIST_DEVICES)

    override suspend fun getStatus(deviceId: String): ProviderResult<ProviderStatus> =
        notImplemented(ProviderCapability.GET_STATUS)

    override suspend fun captureScreenshot(
        deviceId: String,
        maxWidth: Int,
        quality: Int,
    ): ProviderResult<ProviderScreenshot> = notImplemented(ProviderCapability.CAPTURE_SCREENSHOT)

    override suspend fun sendInput(deviceId: String, event: InputEvent): ProviderResult<Unit> =
        notImplemented(ProviderCapability.SEND_INPUT)

    override suspend fun startSession(deviceId: String): ProviderResult<Unit> =
        notImplemented(ProviderCapability.START_SESSION)

    override suspend fun endSession(deviceId: String): ProviderResult<Unit> =
        notImplemented(ProviderCapability.END_SESSION)

    override suspend fun reconnect(deviceId: String): ProviderResult<Unit> =
        notImplemented(ProviderCapability.RECONNECT)

    override suspend fun revoke(deviceId: String): ProviderResult<Unit> =
        notImplemented(ProviderCapability.REVOKE)
}

/**
 * Headscale-via-Tailscale-client gateway provider (decision HEADSCALE_VIA_TAILSCALE_CLIENT).
 *
 * The external Tailscale app owns the VPN. This provider therefore has no remote-desktop
 * device capabilities at all: it reports the configured gateway intent and the observed
 * VPN-slot state through the gateway layer (Phase 2/3), and every desktop operation is
 * structured NOT_IMPLEMENTED. It never starts, stops, or reconfigures another VPN app.
 */
class HeadscaleGatewayProvider(
    private val configStore: ProviderConfigStore,
) : RemoteAccessProvider {

    override val id: RemoteProviderId = RemoteProviderId.HEADSCALE_VIA_TAILSCALE_CLIENT
    override val capabilities: Set<ProviderCapability> = emptySet()

    private fun notImplemented(capability: ProviderCapability): ProviderResult.NotImplemented =
        ProviderResult.NotImplemented(
            providerId = id,
            capability = capability,
            reason = "The Headscale gateway provider has no remote-desktop session capability; " +
                "the external Tailscale client owns the VPN and desktop access goes through a desktop provider.",
        )

    override suspend fun listDevices(): ProviderResult<List<ProviderDevice>> =
        notImplemented(ProviderCapability.LIST_DEVICES)

    override suspend fun getStatus(deviceId: String): ProviderResult<ProviderStatus> =
        notImplemented(ProviderCapability.GET_STATUS)

    override suspend fun captureScreenshot(
        deviceId: String,
        maxWidth: Int,
        quality: Int,
    ): ProviderResult<ProviderScreenshot> = notImplemented(ProviderCapability.CAPTURE_SCREENSHOT)

    override suspend fun sendInput(deviceId: String, event: InputEvent): ProviderResult<Unit> =
        notImplemented(ProviderCapability.SEND_INPUT)

    override suspend fun startSession(deviceId: String): ProviderResult<Unit> =
        notImplemented(ProviderCapability.START_SESSION)

    override suspend fun endSession(deviceId: String): ProviderResult<Unit> =
        notImplemented(ProviderCapability.END_SESSION)

    override suspend fun reconnect(deviceId: String): ProviderResult<Unit> =
        notImplemented(ProviderCapability.RECONNECT)

    override suspend fun revoke(deviceId: String): ProviderResult<Unit> =
        notImplemented(ProviderCapability.REVOKE)

    /** The configured gateway intent, for the Gateway screen. */
    fun configuredGateway(): HeadscaleGatewayConfig = configStore.loadHeadscale()
}

/** Registry of every remote-access provider in this build, keyed by [RemoteProviderId]. */
class RemoteAccessProviderRegistry(
    providers: List<RemoteAccessProvider>,
) {
    private val byId: Map<RemoteProviderId, RemoteAccessProvider> = providers.associateBy { it.id }

    fun provider(id: RemoteProviderId): RemoteAccessProvider? = byId[id]

    fun all(): List<RemoteAccessProvider> = byId.values.toList()

    fun ids(): Set<RemoteProviderId> = byId.keys

    /** Providers that can actually perform [capability] in this build. */
    fun providersFor(capability: ProviderCapability): List<RemoteAccessProvider> =
        byId.values.filter { it.supports(capability) }

    init {
        require(byId.size == providers.size) { "Duplicate provider ids in registry" }
    }
}
