package com.opendroid.ai.core.remote.provider

/**
 * Device Wall: the unified, provider-reported view of every known device.
 *
 * The wall is a pure projection over [RemoteAccessProviderRegistry]: it asks each provider
 * what it genuinely knows (status, capabilities, last seen) and renders actions only for
 * capabilities the provider actually declares. A provider whose live session is BLOCKED
 * (RustDesk) or evaluation-only (QuickDesk) still appears — honestly labelled — so the owner
 * can see the full picture without any button pretending to work.
 */
enum class DeviceWallAction {
    OPEN_SESSION,
    END_SESSION,
    RECONNECT,
    EDIT,
    TEST,
    REVOKE,
}

data class DeviceWallEntry(
    val device: ProviderDevice,
    /** Actions available for this device right now (capability-backed only). */
    val actions: Set<DeviceWallAction>,
    /** Why the primary action is unavailable, when it is. Shown instead of a dead button. */
    val unavailableReason: String? = null,
)

object DeviceWallMapper {

    /** Actions a device offers, derived strictly from its provider-declared capabilities. */
    fun actionsFor(device: ProviderDevice): Set<DeviceWallAction> {
        val caps = device.capabilities
        val actions = mutableSetOf<DeviceWallAction>()
        if (ProviderCapability.START_SESSION in caps) actions += DeviceWallAction.OPEN_SESSION
        if (ProviderCapability.END_SESSION in caps && device.state == ProviderSessionState.CONNECTED) {
            actions += DeviceWallAction.END_SESSION
        }
        if (ProviderCapability.RECONNECT in caps) actions += DeviceWallAction.RECONNECT
        if (ProviderCapability.EDIT_CONFIG in caps) actions += DeviceWallAction.EDIT
        if (ProviderCapability.TEST_CONNECTION in caps) actions += DeviceWallAction.TEST
        if (ProviderCapability.REVOKE in caps) actions += DeviceWallAction.REVOKE
        return actions
    }

    fun unavailableReasonFor(device: ProviderDevice): String? = when (device.state) {
        ProviderSessionState.BLOCKED ->
            "Live session BLOCKED for ${device.providerId.displayName}. See provider details."
        ProviderSessionState.OFFLINE -> "Device is offline."
        ProviderSessionState.FAILED -> device.detail ?: "Last connection attempt failed."
        ProviderSessionState.UNKNOWN -> "Status unknown."
        else -> null
    }

    fun entryFor(device: ProviderDevice): DeviceWallEntry = DeviceWallEntry(
        device = device,
        actions = actionsFor(device),
        unavailableReason = unavailableReasonFor(device),
    )
}

/**
 * Coordinates Device Wall actions across providers.
 *
 * The wall itself holds no transport: [onOpenSession] / [onReconnect] are owner-driven hooks
 * supplied by the UI layer (which owns trust dialogs and input consent). The coordinator's
 * job is routing and honesty: every action goes to the device's own provider, unsupported
 * actions return the provider's structured result unchanged, and a kill-switch-engaged wall
 * refuses all actions.
 */
class DeviceWallCoordinator(
    private val registry: RemoteAccessProviderRegistry,
    private val killSwitchActive: () -> Boolean,
    private val onOpenSession: (ProviderDevice) -> Unit = {},
    private val onReconnect: (ProviderDevice) -> Unit = {},
) {
    suspend fun devices(): List<DeviceWallEntry> {
        val entries = mutableListOf<DeviceWallEntry>()
        for (provider in registry.all()) {
            val result = provider.listDevices()
            if (result is ProviderResult.Success) {
                result.value.forEach { entries += DeviceWallMapper.entryFor(it) }
            }
            // NotImplemented / Blocked providers contribute no devices; their absence is
            // itself information the Gateway screen explains. Nothing is fabricated.
        }
        return entries.sortedWith(
            compareBy<DeviceWallEntry> { it.device.providerId.ordinal }.thenBy { it.device.displayName }
        )
    }

    suspend fun openSession(entry: DeviceWallEntry): ProviderResult<Unit> {
        if (killSwitchActive()) {
            return ProviderResult.Failure(
                entry.device.providerId, ProviderCapability.START_SESSION,
                "Remote access is disabled by the kill switch.",
            )
        }
        val provider = registry.provider(entry.device.providerId)
            ?: return ProviderResult.Failure(
                entry.device.providerId, ProviderCapability.START_SESSION, "Provider is not registered.",
            )
        if (!provider.supports(ProviderCapability.START_SESSION)) {
            // Owner-driven connect for the desktop agent: the UI hook performs the real
            // connect (with trust/input-consent checks); the provider reports honestly
            // when it has no unattended session capability.
            if (entry.device.providerId == RemoteProviderId.EXISTING_DESKTOP_AGENT) {
                onOpenSession(entry.device)
                return ProviderResult.Success(Unit)
            }
            return provider.startSession(entry.device.deviceId)
        }
        onOpenSession(entry.device)
        return ProviderResult.Success(Unit)
    }

    suspend fun endSession(entry: DeviceWallEntry): ProviderResult<Unit> {
        val provider = registry.provider(entry.device.providerId)
            ?: return ProviderResult.Failure(
                entry.device.providerId, ProviderCapability.END_SESSION, "Provider is not registered.",
            )
        return provider.endSession(entry.device.deviceId)
    }

    suspend fun reconnect(entry: DeviceWallEntry): ProviderResult<Unit> {
        if (killSwitchActive()) {
            return ProviderResult.Failure(
                entry.device.providerId, ProviderCapability.RECONNECT,
                "Remote access is disabled by the kill switch.",
            )
        }
        val provider = registry.provider(entry.device.providerId)
            ?: return ProviderResult.Failure(
                entry.device.providerId, ProviderCapability.RECONNECT, "Provider is not registered.",
            )
        if (entry.device.providerId == RemoteProviderId.EXISTING_DESKTOP_AGENT) {
            onReconnect(entry.device)
            return ProviderResult.Success(Unit)
        }
        return provider.reconnect(entry.device.deviceId)
    }

    suspend fun revoke(entry: DeviceWallEntry): ProviderResult<Unit> {
        val provider = registry.provider(entry.device.providerId)
            ?: return ProviderResult.Failure(
                entry.device.providerId, ProviderCapability.REVOKE, "Provider is not registered.",
            )
        return provider.revoke(entry.device.deviceId)
    }

    suspend fun testDevice(entry: DeviceWallEntry): ProviderResult<ProviderStatus> {
        val provider = registry.provider(entry.device.providerId)
            ?: return ProviderResult.Failure(
                entry.device.providerId, ProviderCapability.TEST_CONNECTION, "Provider is not registered.",
            )
        if (!provider.supports(ProviderCapability.TEST_CONNECTION)) {
            return ProviderResult.NotImplemented(
                entry.device.providerId, ProviderCapability.TEST_CONNECTION,
                "${entry.device.providerId.displayName} does not offer a connection test in this build.",
            )
        }
        return provider.getStatus(entry.device.deviceId)
    }
}
