package com.opendroid.ai.core.remote.provider

import com.opendroid.ai.core.remote.TailscaleDetector

/**
 * The observed VPN-slot state the gateway screen needs.
 *
 * Production binds this to [TailscaleDetector.inspect]; tests supply a fixed observation.
 * Keeping the seam here (rather than opening the detector) leaves the Android detector
 * untouched and makes the conflict logic pure and JVM-testable.
 */
fun interface VpnSlotObserver {
    fun observe(): TailscaleDetector.State
}

/** Production observer backed by the real Android detector. */
class AndroidVpnSlotObserver(private val detector: TailscaleDetector) : VpnSlotObserver {
    override fun observe(): TailscaleDetector.State = detector.inspect()
}

/**
 * What the Gateway screen shows about the Headscale-via-Tailscale-client setup.
 *
 * Android allows exactly one VPN app at a time. When the external Tailscale client holds the
 * VPN slot, this app's own WireGuard gateway cannot start — that conflict is surfaced here as
 * data, never worked around by terminating another app's VPN.
 */
data class GatewayUiState(
    val config: HeadscaleGatewayConfig,
    val validationProblems: List<String> = emptyList(),
    val tailscaleInstalled: Boolean = false,
    val vpnActive: Boolean = false,
    /** True when another VPN holds the slot, so our own gateway cannot start. */
    val vpnConflict: Boolean = false,
    val conflictExplanation: String? = null,
    val lastError: String? = null,
    /** Exit-node / route guidance from the stored config (display only). */
    val exitNode: String = "",
    val routes: List<String> = emptyList(),
    val dnsNotes: String = "",
) {
    val isConfigured: Boolean get() = config.isConfigured
    val canEdit: Boolean get() = true
}

/**
 * Coordinates the Headscale gateway configuration and the VPN-slot conflict.
 *
 * Responsibilities and hard limits:
 *  - validates and persists [HeadscaleGatewayConfig] through [ProviderConfigStore];
 *  - reads the observed VPN state via [TailscaleDetector] and derives the conflict;
 *  - [disconnectLocalState] clears only this app's local gateway state. It NEVER terminates
 *    the Tailscale client or any other VPN app — Android gives no such right, and attempting
 *    it would break the owner's mesh.
 *
 * The "connect" action is guidance only: it tells the owner to open the external Tailscale
 * app and confirm the Headscale server there. No app link is presented as completing
 * authentication or registration.
 */
class GatewayCoordinator(
    private val configStore: ProviderConfigStore,
    private val vpnSlotObserver: VpnSlotObserver,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Last error text for the Gateway screen; redaction-safe by construction. */
    @Volatile
    var lastError: String? = null
        private set

    fun state(): GatewayUiState {
        val config = configStore.loadHeadscale()
        val problems = HeadscaleGatewayConfig.validate(config)
        val observed = vpnSlotObserver.observe()
        val conflict = observed.blocksGateway
        return GatewayUiState(
            config = config,
            validationProblems = problems,
            tailscaleInstalled = observed.installed,
            vpnActive = observed.vpnActive,
            vpnConflict = conflict,
            conflictExplanation = if (conflict) {
                "Another VPN is using Android's single VPN slot, so this app's own WireGuard " +
                    "gateway cannot start. That is expected while the Tailscale client is " +
                    "connected to Headscale. Disconnect the other VPN in its own app to use " +
                    "the built-in gateway instead. ${observed.detail}"
            } else null,
            lastError = lastError,
            exitNode = config.exitNode,
            routes = config.routes,
            dnsNotes = config.dnsNotes,
        )
    }

    /**
     * Persist a new gateway config. Returns the validation problems; an invalid config is
     * NOT saved, and the problems are returned for display.
     */
    fun saveConfig(config: HeadscaleGatewayConfig): List<String> {
        val problems = HeadscaleGatewayConfig.validate(config)
        if (problems.isNotEmpty()) {
            lastError = problems.first()
            return problems
        }
        return try {
            configStore.saveHeadscale(config)
            lastError = null
            emptyList()
        } catch (e: Exception) {
            lastError = CredentialRedactor.redact(e.message ?: "Gateway configuration could not be saved.")
            listOf(lastError!!)
        }
    }

    /**
     * Safe teardown of LOCAL state only: clears this app's stored gateway intent error and
     * any ephemeral note. It does not — and must not — stop the Tailscale client or any
     * other VPN. The return value tells the owner exactly that.
     */
    fun disconnectLocalState(): String {
        lastError = null
        return "Local gateway state cleared. The Tailscale app was not touched; if it is " +
            "connected to Headscale, it stays connected. Manage it in the Tailscale app."
    }

    /** Guidance for connecting: an instruction, never a fake automated connect. */
    fun connectGuidance(): String {
        val config = configStore.loadHeadscale()
        return if (!config.isConfigured) {
            "Set the Headscale server URL below, then open the Tailscale app, choose " +
                "\"Use custom server\" (or sign in), enter the same URL, and finish sign-in there. " +
                "This app cannot complete that sign-in for you."
        } else {
            "Open the Tailscale app and confirm it is signed in to ${config.serverUrl} as " +
                "\"${config.deviceName.ifBlank { "this phone" }}\". This app observes the VPN " +
                "slot but does not control the Tailscale client."
        }
    }

    /** Redaction-safe one-line status for logs/audit. */
    fun statusSummary(): String {
        val s = state()
        return CredentialRedactor.redact(
            "gateway configured=${s.isConfigured} server=${s.config.serverUrl} " +
                "vpnActive=${s.vpnActive} conflict=${s.vpnConflict} error=${s.lastError ?: "none"} " +
                "at=${clock()}"
        )
    }
}
