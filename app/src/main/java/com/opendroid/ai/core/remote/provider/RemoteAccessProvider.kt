package com.opendroid.ai.core.remote.provider

import com.opendroid.ai.remote.protocol.InputEvent

/**
 * Provider abstraction for remote-desktop access.
 *
 * Every provider is declared with the capabilities it genuinely implements in this build.
 * A capability that is not implemented returns a structured [ProviderResult.NotImplemented]
 * (or [ProviderResult.Blocked] where an upstream gap prevents a live session) instead of
 * pretending to work. The MCP layer maps those results to structured errors and never
 * registers an unsupported capability as a working tool.
 */
enum class RemoteProviderId(
    val displayName: String,
    val description: String,
    val evaluationOnly: Boolean = false,
) {
    EXISTING_DESKTOP_AGENT(
        displayName = "Desktop agent",
        description = "The existing paired desktop companion agent over the trusted mesh/LAN transport.",
    ),
    RUSTDESK_SELF_HOSTED(
        displayName = "RustDesk (self-hosted)",
        description = "Self-hosted RustDesk ID/relay servers. Configuration is stored and validated; " +
            "a live session needs the upstream RustDesk Android client and is BLOCKED in this build.",
    ),
    QUICKDESK(
        displayName = "QuickDesk",
        description = "Evaluation only. Not integrated in this build.",
        evaluationOnly = true,
    ),
    HEADSCALE_VIA_TAILSCALE_CLIENT(
        displayName = "Headscale via Tailscale client",
        description = "The external Tailscale Android app owns the VPN slot and connects to a " +
            "self-hosted Headscale server. This app configures and observes only; it never runs an embedded VPN.",
    ),
}

/** Operations a remote-desktop provider may offer. */
enum class ProviderCapability {
    LIST_DEVICES,
    GET_STATUS,
    CAPTURE_SCREENSHOT,
    SEND_INPUT,
    START_SESSION,
    END_SESSION,
    RECONNECT,
    EDIT_CONFIG,
    TEST_CONNECTION,
    REVOKE,
}

/** Provider-reported session state for one device. */
enum class ProviderSessionState {
    UNKNOWN,
    OFFLINE,
    AVAILABLE,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    FAILED,
    BLOCKED,
}

/** One device as reported by a provider, for the Device Wall. */
data class ProviderDevice(
    val deviceId: String,
    val displayName: String,
    val providerId: RemoteProviderId,
    val state: ProviderSessionState,
    val capabilities: Set<ProviderCapability> = emptySet(),
    val lastSeenMs: Long? = null,
    val detail: String? = null,
)

/** Point status for one device. */
data class ProviderStatus(
    val deviceId: String,
    val providerId: RemoteProviderId,
    val state: ProviderSessionState,
    val detail: String? = null,
    val lastSeenMs: Long? = null,
)

/** A captured screenshot. [data] is the encoded frame bytes exactly as received. */
data class ProviderScreenshot(
    val width: Int,
    val height: Int,
    val format: String,
    val capturedAtMs: Long,
    val data: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        other is ProviderScreenshot && width == other.width && height == other.height &&
            format == other.format && capturedAtMs == other.capturedAtMs && data.contentEquals(other.data)

    override fun hashCode(): Int =
        listOf(width, height, format, capturedAtMs, data.contentHashCode()).hashCode()
}

/**
 * Structured outcome of a provider operation.
 *
 * [NotImplemented] and [Blocked] are first-class results, not exceptions: callers (UI and MCP)
 * must surface them honestly and must not present the operation as working.
 */
sealed interface ProviderResult<out T> {
    data class Success<T>(val value: T) : ProviderResult<T>

    data class NotImplemented(
        val providerId: RemoteProviderId,
        val capability: ProviderCapability,
        val reason: String,
    ) : ProviderResult<Nothing>

    data class Blocked(
        val providerId: RemoteProviderId,
        val capability: ProviderCapability,
        val reason: String,
        val evidence: String? = null,
    ) : ProviderResult<Nothing>

    data class Failure(
        val providerId: RemoteProviderId,
        val capability: ProviderCapability,
        val reason: String,
    ) : ProviderResult<Nothing>
}

val ProviderResult<*>.isSuccess: Boolean get() = this is ProviderResult.Success

/**
 * A remote-desktop provider. Implementations declare [capabilities] honestly; the default
 * implementations return [ProviderResult.NotImplemented] so a new provider cannot silently
 * claim a capability it does not have.
 */
interface RemoteAccessProvider {
    val id: RemoteProviderId
    val capabilities: Set<ProviderCapability>

    fun supports(capability: ProviderCapability): Boolean = capability in capabilities

    suspend fun listDevices(): ProviderResult<List<ProviderDevice>> =
        ProviderResult.NotImplemented(id, ProviderCapability.LIST_DEVICES, "$id does not list devices in this build.")

    suspend fun getStatus(deviceId: String): ProviderResult<ProviderStatus> =
        ProviderResult.NotImplemented(id, ProviderCapability.GET_STATUS, "$id does not report status in this build.")

    suspend fun captureScreenshot(
        deviceId: String,
        maxWidth: Int = 1280,
        quality: Int = 70,
    ): ProviderResult<ProviderScreenshot> =
        ProviderResult.NotImplemented(id, ProviderCapability.CAPTURE_SCREENSHOT, "$id cannot capture screenshots in this build.")

    suspend fun sendInput(deviceId: String, event: InputEvent): ProviderResult<Unit> =
        ProviderResult.NotImplemented(id, ProviderCapability.SEND_INPUT, "$id cannot send input in this build.")

    suspend fun startSession(deviceId: String): ProviderResult<Unit> =
        ProviderResult.NotImplemented(id, ProviderCapability.START_SESSION, "$id cannot start sessions in this build.")

    suspend fun endSession(deviceId: String): ProviderResult<Unit> =
        ProviderResult.NotImplemented(id, ProviderCapability.END_SESSION, "$id cannot end sessions in this build.")

    suspend fun reconnect(deviceId: String): ProviderResult<Unit> =
        ProviderResult.NotImplemented(id, ProviderCapability.RECONNECT, "$id does not reconnect in this build.")

    suspend fun revoke(deviceId: String): ProviderResult<Unit> =
        ProviderResult.NotImplemented(id, ProviderCapability.REVOKE, "$id does not revoke devices in this build.")
}
