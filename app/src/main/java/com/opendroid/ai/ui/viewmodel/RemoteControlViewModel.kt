package com.opendroid.ai.ui.viewmodel

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.opendroid.ai.core.remote.DesktopSessionState
import com.opendroid.ai.core.remote.DesktopTrustRequest
import com.opendroid.ai.core.remote.LanRemoteClient
import com.opendroid.ai.core.remote.PairedDesktop
import com.opendroid.ai.core.remote.PairedDesktopStore
import com.opendroid.ai.core.remote.RemoteApprovalGate
import com.opendroid.ai.core.remote.RemoteDesktopClient
import com.opendroid.ai.core.remote.RemoteControlCoordinator
import com.opendroid.ai.core.remote.RemoteRisk
import com.opendroid.ai.core.remote.RemoteSession
import com.opendroid.ai.core.remote.RemoteTlsMode
import com.opendroid.ai.core.remote.gateway.ExitIpVerifier
import com.opendroid.ai.core.remote.RemoteTransportController
import com.opendroid.ai.core.remote.provider.DeviceWallAction
import com.opendroid.ai.core.remote.provider.DeviceWallCoordinator
import com.opendroid.ai.core.remote.provider.DeviceWallEntry
import com.opendroid.ai.core.remote.provider.EphemeralCredentialVault
import com.opendroid.ai.core.remote.provider.GatewayCoordinator
import com.opendroid.ai.core.remote.provider.GatewayUiState
import com.opendroid.ai.core.remote.provider.HeadscaleGatewayConfig
import com.opendroid.ai.core.remote.provider.HybridKillSwitchCoordinator
import com.opendroid.ai.core.remote.provider.ProviderConfigStore
import com.opendroid.ai.core.remote.provider.ProviderResult
import com.opendroid.ai.core.remote.provider.RemoteProviderId
import com.opendroid.ai.core.remote.provider.RustDeskConfig
import com.opendroid.ai.remote.protocol.AppEntry
import com.opendroid.ai.remote.protocol.AppLaunchResult
import com.opendroid.ai.remote.protocol.AppList
import com.opendroid.ai.remote.protocol.ClipboardSet
import com.opendroid.ai.remote.protocol.ClipboardValue
import com.opendroid.ai.remote.protocol.FileEntry
import com.opendroid.ai.remote.protocol.FileList
import com.opendroid.ai.remote.protocol.InputEvent
import com.opendroid.ai.remote.protocol.ProtocolError
import com.opendroid.ai.remote.protocol.RemoteMessage
import com.opendroid.ai.remote.protocol.ScreenFrameCodec
import com.opendroid.ai.remote.protocol.ScreenInfo
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Backs the Remote Control screen. It holds only presentation state and forwards every
 * decision to [RemoteControlCoordinator]; no cryptography or key handling happens here.
 */
@HiltViewModel
class RemoteControlViewModel @Inject constructor(
    private val coordinator: RemoteControlCoordinator,
    private val transport: RemoteTransportController,
    private val approvalGate: RemoteApprovalGate,
    private val client: LanRemoteClient,
    private val desktopClient: RemoteDesktopClient,
    private val desktopStore: PairedDesktopStore,
    private val internetSharing: com.opendroid.ai.core.remote.InternetSharingController,
    private val gateway: com.opendroid.ai.core.remote.gateway.InternetGatewayController,
    private val gatewayKeys: com.opendroid.ai.core.remote.gateway.GatewayKeyStore,
    private val exitIpVerifier: com.opendroid.ai.core.remote.gateway.ExitIpVerifier,
    private val tailscaleDetector: com.opendroid.ai.core.remote.TailscaleDetector,
    private val deviceWall: DeviceWallCoordinator,
    private val gatewayCoordinator: GatewayCoordinator,
    private val hybridKillSwitch: HybridKillSwitchCoordinator,
    private val providerConfigStore: ProviderConfigStore,
    private val ephemeralVault: EphemeralCredentialVault,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
) : ViewModel() {

    /** What the screen shows. [pairingCode] is non-null only while a code is live. */
    data class UiState(
        val pairingCode: String? = null,
        val pairingDeviceId: String? = null,
        val pairingExpiresAtMs: Long = 0L,
        val pairedDevices: List<String> = emptyList(),
        val sessions: List<RemoteSession> = emptyList(),
        val killSwitchActive: Boolean = false,
        val listening: Boolean = false,
        val listenPort: Int? = null,
        val pendingApproval: RemoteApprovalGate.Pending? = null,
        val message: String? = null,
        val messageIsError: Boolean = false,
        /** Non-null while a first-use desktop certificate awaits owner confirmation. */
        val trustRequest: DesktopTrustRequest? = null,
        // Desktop companion agent
        val pairedDesktops: List<PairedDesktop> = emptyList(),
        val desktopConnected: Boolean = false,
        val desktopReconnecting: Boolean = false,
        /** A selected VPN route requires the existing WireGuard gateway to be up. */
        val routeDesktopThroughVpn: Boolean = false,
        val desktopName: String? = null,
        val desktopStreaming: Boolean = false,
        val desktopInputAuthorized: Boolean = false,
        val desktopMonitorCount: Int = 1,
        val desktopMonitor: Int = 0,
        val desktopScreenWidth: Int = 0,
        val desktopScreenHeight: Int = 0,
        val lastScreenFrame: ScreenFrameCodec.ScreenFrame? = null,
        val desktopApplications: List<AppEntry> = emptyList(),
        /** The last clipboard text the desktop reported; null until asked for. */
        val desktopClipboard: String? = null,
        /** True while the phone's own clipboard is pushed to the desktop automatically. */
        val clipboardSyncEnabled: Boolean = false,
        /** Bytes received so far in the current download, for the progress line. */
        val transferProgress: Long = 0L,
        // Secure file transfer (desktop agent)
        val remotePath: String = ".",
        val remoteEntries: List<FileEntry> = emptyList(),
        // Remote terminal (executed as an authorized remote action on this phone)
        val terminalOutput: String? = null,
        // Internet sharing: this phone's traffic leaving through a paired desktop
        val sharingRunning: Boolean = false,
        /** Loopback HTTP proxy the owner points a browser at, e.g. 127.0.0.1:41234. */
        val sharingProxyAddress: String? = null,
        val sharingDesktopName: String? = null,
        val sharingRequests: Long = 0,
        val sharingBytes: Long = 0,
        val sharingError: String? = null,
        // Internet gateway: full-tunnel VPN so every app leaves through the paired desktop
        val gatewayRunning: Boolean = false,
        val gatewayFullTunnel: Boolean = true,
        val gatewayEndpoint: String? = null,
        val gatewayDesktopName: String? = null,
        val gatewayBytesIn: Long = 0,
        val gatewayBytesOut: Long = 0,
        val gatewayConnectedSinceMs: Long = 0,
        val gatewayLastHandshakeMs: Long = 0,
        val gatewayError: String? = null,
        val gatewayNeedsPermission: Boolean = false,
        /** This phone's public key, shown so it can be pasted into the desktop's config. */
        val gatewayPhonePublicKey: String? = null,
        /** Exit IP measured with the tunnel down, or null before a check has run. */
        val gatewayExitIpBefore: String? = null,
        /** Exit IP measured with the tunnel up; differs from [gatewayExitIpBefore] when routing works. */
        val gatewayExitIpAfter: String? = null,
        val gatewayExitIpError: String? = null,
        val gatewayExitIpChecking: Boolean = false,
        /** What the phone can see about Tailscale; observed only, never controlled. */
        val tailscale: com.opendroid.ai.core.remote.TailscaleDetector.State =
            com.opendroid.ai.core.remote.TailscaleDetector.State(),
        // Hybrid task orchestrator (Phases 1-3): Device Wall + Headscale gateway + provider config
        val deviceWallEntries: List<DeviceWallEntry> = emptyList(),
        val gatewayUi: GatewayUiState? = null,
        val rustDeskConfig: RustDeskConfig = RustDeskConfig(),
        val headscaleConfig: HeadscaleGatewayConfig = HeadscaleGatewayConfig(),
        /** Validation problems for the provider/gateway forms, shown inline. */
        val providerFormProblems: List<String> = emptyList(),
    )

    private val mutableState = MutableStateFlow(
        UiState(
            pairedDevices = coordinator.pairedKeyIds(),
            sessions = coordinator.sessions(),
            killSwitchActive = coordinator.isKillSwitchActive(),
            listening = transport.state.value.running,
            listenPort = transport.state.value.port,
            pairedDesktops = desktopStore.load(),
            sharingRunning = internetSharing.state.value.running,
            sharingProxyAddress = internetSharing.state.value.proxyAddress,
            sharingDesktopName = internetSharing.state.value.desktopName,
        )
    )
    val state: StateFlow<UiState> = mutableState.asStateFlow()

    init {
        desktopClient.onTrustRequested = { request ->
            mutableState.value = mutableState.value.copy(trustRequest = request)
        }
        // Files land in the app's own external files dir, which needs no storage permission and is
        // removed with the app. Nothing is written anywhere else.
        desktopClient.onDownloadComplete = { path, bytes ->
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val name = path.substringAfterLast('/').ifBlank { "download.bin" }
                val dir = java.io.File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "remote-downloads")
                dir.mkdirs()
                val out = java.io.File(dir, name)
                runCatching { out.writeBytes(bytes) }.fold(
                    onSuccess = {
                        mutableState.value = mutableState.value.copy(
                            message = "Saved ${bytes.size / 1024} KB to ${out.name}.",
                            messageIsError = false,
                        )
                    },
                    onFailure = {
                        mutableState.value = mutableState.value.copy(
                            message = "Could not save ${out.name}: ${it.message ?: "unknown error"}",
                            messageIsError = true,
                        )
                    },
                )
            }
        }
        desktopClient.onDownloadProgress = { _, received ->
            mutableState.value = mutableState.value.copy(transferProgress = received)
        }
        viewModelScope.launch {
            transport.state.collect { s ->
                mutableState.value = mutableState.value.copy(listening = s.running, listenPort = s.port)
            }
        }
        viewModelScope.launch {
            approvalGate.current.collect { pending ->
                mutableState.value = mutableState.value.copy(pendingApproval = pending)
            }
        }
        // Evaluate session policy once a second so an inactivity or max-duration end is shown with
        // its reason, and so a reconnecting session is visible while it recovers.
        viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(1_000)
                coordinator.tickSessions()
                mutableState.value = mutableState.value.copy(sessions = coordinator.sessions())
            }
        }
    }

    private val desktopConnected: Boolean get() = mutableState.value.desktopConnected

    private val pairedDesktops: List<PairedDesktop> get() = mutableState.value.pairedDesktops

    @Volatile private var activeDesktopHost: String? = null
    @Volatile private var activeDesktopPort: Int = 8777
    private var desktopReconnectJob: Job? = null
    private var userRequestedDesktopDisconnect = false

    /** Turn the LAN listener on so a paired device can reach this phone. */
    fun startListening() {
        if (mutableState.value.killSwitchActive) {
            setMessage("Remote control is disabled by the kill switch.", isError = true)
            return
        }
        val result = transport.start()
        setMessage(result, isError = !transport.state.value.running)
    }

    fun stopListening() {
        transport.stop()
        setMessage("Stopped listening. Paired devices can no longer reach this phone.", isError = false)
    }

    /**
     * Turn on internet sharing through [desktop]: this phone's browser traffic then leaves via that
     * machine's connection. Refused while the kill switch is engaged, like every other remote path.
     */
    fun startInternetSharing(desktop: PairedDesktop) {
        if (mutableState.value.killSwitchActive) {
            setMessage("Internet sharing is disabled by the kill switch.", isError = true)
            return
        }
        val result = internetSharing.start(desktop)
        val state = internetSharing.state.value
        mutableState.value = mutableState.value.copy(
            sharingRunning = state.running,
            sharingProxyAddress = state.proxyAddress,
            sharingDesktopName = state.desktopName,
            sharingRequests = 0,
            sharingBytes = 0,
            sharingError = state.error,
        )
        setMessage(result, isError = !state.running)
    }

    fun stopInternetSharing() {
        internetSharing.stop()
        mutableState.value = mutableState.value.copy(
            sharingRunning = false,
            sharingProxyAddress = null,
            sharingDesktopName = null,
            sharingRequests = 0,
            sharingBytes = 0,
            sharingError = null,
        )
        setMessage("Internet sharing is off. Traffic uses this phone's own connection again.", isError = false)
    }

    /** Pull the live counters while sharing is running, for the status card. */
    fun refreshSharingStats() {
        if (!mutableState.value.sharingRunning) return
        internetSharing.refreshStats()
        val state = internetSharing.state.value
        mutableState.value = mutableState.value.copy(
            sharingRequests = state.requestsServed,
            sharingBytes = state.bytesRelayed,
        )
    }

    /**
     * Start the full-tunnel gateway through [desktop].
     *
     * Refused while the kill switch is engaged, and refused with a specific reason when the phone
     * still has no VPN consent or the desktop has not published its gateway key. A half-started
     * tunnel would black-hole the phone's traffic, so every precondition is checked first.
     */
    fun startGateway(desktop: PairedDesktop, fullTunnel: Boolean = true) {
        if (mutableState.value.killSwitchActive) {
            setMessage("Internet sharing is disabled by the kill switch.", isError = true)
            return
        }
        gateway.setMode(
            if (fullTunnel) com.opendroid.ai.core.remote.gateway.InternetGatewayController.Mode.FULL
            else com.opendroid.ai.core.remote.gateway.InternetGatewayController.Mode.SPLIT,
        )

        // A peer minted for a different computer (or for a key the desktop has since rotated)
        // would never handshake, and WireGuard reports that only as silence. Rebuild it instead.
        val expectedEndpoint =
            "${desktop.host}:${desktop.gatewayPort ?: com.opendroid.ai.remote.gateway.GatewayConfig.DEFAULT_LISTEN_PORT}"
        val stored = gatewayKeys.load()?.takeIf {
            it.desktopPublicKey == desktop.gatewayPublicKey && it.endpoint == expectedEndpoint
        }
        val peer = when {
            stored != null -> stored
            desktop.gatewayPublicKey.isNullOrBlank() -> {
                setMessage(
                    "This computer has not published a gateway key yet. Update the desktop agent " +
                        "and re-pair, then try again.",
                    isError = true,
                )
                return
            }
            else -> {
                // First use on this phone: mint the phone key and keep the desktop's public half.
                val generated = com.opendroid.ai.core.remote.gateway.GatewayKeys.generate()
                val created = com.opendroid.ai.remote.gateway.GatewayPeer(
                    privateKey = generated.privateKeyBase64,
                    desktopPublicKey = desktop.gatewayPublicKey!!,
                    endpoint = expectedEndpoint,
                )
                gatewayKeys.save(created)
                created
            }
        }

        // A baseline is only meaningful while the tunnel is down, so take it before starting.
        if (mutableState.value.gatewayExitIpBefore == null) captureGatewayExitBaseline()

        val started = gateway.start(peer, desktop.serverName)
        val gs = gateway.state.value
        mutableState.value = mutableState.value.copy(
            gatewayRunning = gs.running,
            gatewayFullTunnel = fullTunnel,
            gatewayEndpoint = gs.endpoint,
            gatewayDesktopName = gs.desktopName,
            gatewayError = gs.error,
            gatewayNeedsPermission = gs.needsPermission,
            gatewayPhonePublicKey = runCatching {
                com.opendroid.ai.core.remote.gateway.GatewayKeys.publicKeyOf(peer.privateKey)
            }.getOrNull(),
        )
        if (started) {
            setMessage("Internet gateway is starting through ${desktop.serverName}.", isError = false)
        } else {
            setMessage(gs.error ?: "The gateway could not start.", isError = true)
        }
    }

    fun stopGateway() {
        gateway.stop()
        mutableState.value = mutableState.value.copy(
            gatewayRunning = false,
            gatewayBytesIn = 0,
            gatewayBytesOut = 0,
            gatewayConnectedSinceMs = 0,
            gatewayLastHandshakeMs = 0,
            gatewayError = null,
            gatewayNeedsPermission = false,
        )
        setMessage("Gateway is off. All apps use this phone's own connection again.", isError = false)
    }

    /**
     * Record the exit IP with the tunnel down, so a later reading can be compared against it.
     *
     * Without a baseline a changed address proves nothing.
     */
    fun captureGatewayExitBaseline() {
        if (mutableState.value.gatewayExitIpChecking) return
        mutableState.value = mutableState.value.copy(
            gatewayExitIpChecking = true,
            gatewayExitIpError = null,
            gatewayExitIpAfter = null,
        )
        viewModelScope.launch {
            when (val result = exitIpVerifier.fetch()) {
                is ExitIpVerifier.Result.Success -> mutableState.value = mutableState.value.copy(
                    gatewayExitIpBefore = result.ip,
                    gatewayExitIpChecking = false,
                )
                is ExitIpVerifier.Result.Failure -> mutableState.value = mutableState.value.copy(
                    gatewayExitIpError = result.reason,
                    gatewayExitIpChecking = false,
                )
            }
        }
    }

    /**
     * Re-read the exit IP with the tunnel up and compare it with the baseline.
     *
     * A tunnel that is up and handshaking still routes nothing if the desktop does not forward, so
     * this is the only check that answers "does my traffic actually leave through the computer".
     */
    fun verifyGatewayExit() {
        if (mutableState.value.gatewayExitIpChecking) return
        mutableState.value = mutableState.value.copy(gatewayExitIpChecking = true, gatewayExitIpError = null)
        viewModelScope.launch {
            when (val result = exitIpVerifier.fetch()) {
                is ExitIpVerifier.Result.Success -> {
                    val before = mutableState.value.gatewayExitIpBefore
                    val problem = when {
                        before == null ->
                            "No baseline was recorded before the tunnel started, so the address cannot " +
                                "be compared. Stop the gateway, record the baseline, then try again."
                        !ExitIpVerifier.changed(before, result.ip) ->
                            "The exit address is unchanged, so traffic is still leaving through this " +
                                "phone. The tunnel is up but the computer is not forwarding it."
                        else -> null
                    }
                    mutableState.value = mutableState.value.copy(
                        gatewayExitIpAfter = result.ip,
                        gatewayExitIpChecking = false,
                        gatewayExitIpError = problem,
                    )
                }
                is ExitIpVerifier.Result.Failure -> mutableState.value = mutableState.value.copy(
                    gatewayExitIpError = result.reason,
                    gatewayExitIpChecking = false,
                )
            }
        }
    }

    /** Re-read Tailscale's state. The app observes it and never changes it. */
    fun refreshTailscale() {
        mutableState.value = mutableState.value.copy(tailscale = tailscaleDetector.inspect())
    }

    /** Pull live tunnel counters for the status card. */
    fun refreshGatewayStats() {
        if (!mutableState.value.gatewayRunning) return
        val gs = gateway.state.value
        mutableState.value = mutableState.value.copy(
            gatewayRunning = gs.running,
            gatewayBytesIn = gs.bytesIn,
            gatewayBytesOut = gs.bytesOut,
            gatewayConnectedSinceMs = gs.connectedSinceMs,
            gatewayLastHandshakeMs = gs.lastHandshakeMs,
            gatewayError = gs.error,
        )
    }

    /** The consent dialog to show, or null when the OS has already granted VPN permission. */
    fun gatewayConsentIntent(): android.content.Intent? = gateway.consentIntent()

    /** Choose whether the tunnel carries everything or only the selected routes. */
    fun setGatewayMode(fullTunnel: Boolean) {
        mutableState.value = mutableState.value.copy(gatewayFullTunnel = fullTunnel)
        gateway.setMode(
            if (fullTunnel) com.opendroid.ai.core.remote.gateway.InternetGatewayController.Mode.FULL
            else com.opendroid.ai.core.remote.gateway.InternetGatewayController.Mode.SPLIT,
        )
    }

    fun clearGatewayError() {
        gateway.clearError()
        mutableState.value = mutableState.value.copy(gatewayError = null, gatewayNeedsPermission = false)
    }

    /** The owner's answer to an inbound remote action. */
    fun approvePending() = approvalGate.decide(true)

    fun denyPending() = approvalGate.decide(false)

    /** Show the transfer code for a paired device so the owner can move it to the controller. */
    fun exportTransferCode(keyId: String) {
        val code = coordinator.exportTransferCode(keyId)
        setMessage(code ?: "That device is not paired.", isError = code == null)
    }

    /** Import a transfer code from the other device so this phone can control it. */
    fun importTransferCode(blob: String) {
        when (val result = coordinator.importTransferCode("key-" + UUID.randomUUID().toString().take(8), blob)) {
            is RemoteControlCoordinator.StepResult.Success ->
                mutableState.value = mutableState.value.copy(
                    pairedDevices = coordinator.pairedKeyIds(),
                    message = result.message,
                    messageIsError = false,
                )
            is RemoteControlCoordinator.StepResult.Rejected -> setMessage(result.reason, isError = true)
        }
    }

    /**
     * Send one signed action to a paired device. Requires a paired key and the device's address.
     * The action is signed here; nothing leaves unsigned.
     */
    fun sendAction(host: String, toolName: String, argumentsJson: String) {
        val keyId = mutableState.value.pairedDevices.firstOrNull()
        if (keyId == null) {
            setMessage("Pair a device first; there is no key to sign with.", isError = true)
            return
        }
        viewModelScope.launch {
            val signed = runCatching {
                coordinator.sign(keyId, toolName, argumentsJson, RemoteRisk.HIGH)
            }.getOrElse {
                setMessage("Could not sign the request: ${it.message ?: "unknown error"}", isError = true)
                return@launch
            }
            val reply = client.send(host, request = signed)
            reply.fold(
                onSuccess = { setMessage("${it.toolName}: ${it.detail}", isError = !it.executed) },
                onFailure = { setMessage("Send failed: ${it.message ?: "unknown error"}", isError = true) },
            )
        }
    }

    /** Start a pairing session for this device. The code is shown to the owner to read out. */
    fun startPairing() {
        if (mutableState.value.killSwitchActive) {
            setMessage("Remote control is disabled by the kill switch.", isError = true)
            return
        }
        val start = coordinator.startPairing(
            deviceId = "this-device-" + UUID.randomUUID().toString().take(8),
            deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "This device" },
        )
        mutableState.value = mutableState.value.copy(
            pairingCode = start.code,
            pairingDeviceId = start.deviceId,
            pairingExpiresAtMs = start.expiresAtMs,
            message = "Enter this code on the controlling device.",
            messageIsError = false,
        )
    }

    /** Complete pairing with the code shown on the controlling device. */
    fun completePairing(code: String) {
        when (val result = coordinator.completePairing(code, keyId = "key-" + UUID.randomUUID().toString().take(8))) {
            is RemoteControlCoordinator.StepResult.Success -> {
                mutableState.value = mutableState.value.copy(
                    pairingCode = null,
                    pairingDeviceId = null,
                    pairingExpiresAtMs = 0L,
                    pairedDevices = coordinator.pairedKeyIds(),
                    sessions = coordinator.sessions(),
                    message = result.message,
                    messageIsError = false,
                )
            }
            is RemoteControlCoordinator.StepResult.Rejected ->
                setMessage(result.reason, isError = true)
        }
    }

    fun unpair(keyId: String) {
        when (val result = coordinator.unpair(keyId)) {
            is RemoteControlCoordinator.StepResult.Success ->
                mutableState.value = mutableState.value.copy(
                    pairedDevices = coordinator.pairedKeyIds(),
                    sessions = coordinator.sessions(),
                    message = result.message,
                    messageIsError = false,
                )
            is RemoteControlCoordinator.StepResult.Rejected -> setMessage(result.reason, isError = true)
        }
    }

    /** Disconnect a live session immediately; the reason is shown to the owner. */
    fun disconnectSession(deviceId: String) {
        when (val result = coordinator.disconnectSession(deviceId)) {
            is RemoteControlCoordinator.StepResult.Success ->
                mutableState.value = mutableState.value.copy(
                    sessions = coordinator.sessions(),
                    message = result.message,
                    messageIsError = false,
                )
            is RemoteControlCoordinator.StepResult.Rejected -> setMessage(result.reason, isError = true)
        }
    }

    fun engageKillSwitch() {
        val result = coordinator.engageKillSwitch()
        // Hybrid orchestrator: also halt reconnect backoff for every provider target, clear
        // ephemeral in-memory credentials, block pending input, and write the audit event.
        // Persisted pairings/configs are kept — the switch stops activity, it does not forget.
        hybridKillSwitch.engage()
        desktopReconnectJob?.cancel()
        desktopReconnectJob = null
        userRequestedDesktopDisconnect = true
        desktopClient.disconnect("kill switch engaged")
        // Stop accepting remote requests immediately; authentication rejection alone would leave
        // the listener exposed and its status misleadingly marked as on.
        transport.stopForKillSwitch()
        // Sharing must not outlive the kill switch: an open tunnel would keep carrying traffic
        // after the owner has asked every remote path to stop.
        internetSharing.stopForKillSwitch()
        // The VPN is the widest remote path of all: it carries every app's traffic, so it goes down
        // with the kill switch too.
        gateway.stop()
        mutableState.value = mutableState.value.copy(
            pairingCode = null,
            pairingDeviceId = null,
            pairingExpiresAtMs = 0L,
            trustRequest = null,
            killSwitchActive = true,
            desktopConnected = false,
            desktopStreaming = false,
            desktopInputAuthorized = false,
            clipboardSyncEnabled = false,
            lastScreenFrame = null,
            sharingRunning = false,
            gatewayRunning = false,
            gatewayBytesIn = 0,
            gatewayBytesOut = 0,
            gatewayConnectedSinceMs = 0,
            sharingProxyAddress = null,
            sharingDesktopName = null,
            listening = transport.state.value.running,
            listenPort = transport.state.value.port,
            sessions = coordinator.sessions(),
            message = (result as? RemoteControlCoordinator.StepResult.Success)?.message,
            messageIsError = false,
        )
        refreshDeviceWall()
        refreshGateway()
    }

    /**
     * Owner re-enable path for the hybrid Kill Switch. Called when the owner explicitly
     * turns automation back on (Settings / Chat global toggle delegates here via the
     * screen, or a future Remote-screen control). Unblocks hybrid input and writes the
     * audit event; it does not by itself enable the process-wide automation gate —
     * that remains the existing explicit [com.opendroid.ai.core.connector.KillSwitch]
     * owner action. Sessions are not auto-resumed: reconnect targets stay undesired
     * until the owner connects again.
     */
    fun disengageHybridKillSwitch() {
        hybridKillSwitch.disengage()
        mutableState.value = mutableState.value.copy(killSwitchActive = false)
        refreshDeviceWall()
    }

    fun secondsRemaining(): Long =
        mutableState.value.pairingExpiresAtMs.takeIf { it > 0 }?.let(coordinator::secondsRemaining) ?: 0L

    // ---- Hybrid task orchestrator: Device Wall, gateway, provider config ----

    /** Refresh the Device Wall from provider-reported state. Never fabricates a connection. */
    fun refreshDeviceWall() {
        viewModelScope.launch {
            val entries = deviceWall.devices()
            mutableState.value = mutableState.value.copy(
                deviceWallEntries = entries,
                rustDeskConfig = providerConfigStore.loadRustDesk(),
                headscaleConfig = providerConfigStore.loadHeadscale(),
            )
        }
    }

    /** Perform a Device Wall action against the device's own provider. */
    fun deviceWallAction(entry: DeviceWallEntry, action: DeviceWallAction) {
        viewModelScope.launch {
            if (mutableState.value.killSwitchActive && action != DeviceWallAction.END_SESSION) {
                setMessage("Remote access is disabled by the kill switch.", isError = true)
                return@launch
            }
            when (action) {
                DeviceWallAction.OPEN_SESSION, DeviceWallAction.RECONNECT -> {
                    val desktop = desktopStore.load().firstOrNull { it.deviceId == entry.device.deviceId }
                    if (desktop != null) connectToDesktop(desktop.host, desktop.port)
                    else setMessage("That device has no connectable desktop endpoint.", isError = true)
                }
                DeviceWallAction.END_SESSION -> {
                    deviceWall.endSession(entry)
                    disconnectDesktop()
                }
                DeviceWallAction.EDIT -> setMessage(
                    "Edit provider settings in the Gateway tab (RustDesk / Headscale sections).",
                    isError = false,
                )
                DeviceWallAction.TEST -> {
                    when (val result = deviceWall.testDevice(entry)) {
                        is ProviderResult.Success ->
                            setMessage("Test OK: ${result.value.state} — ${result.value.detail ?: "no detail"}", isError = false)
                        is ProviderResult.NotImplemented ->
                            setMessage(result.reason, isError = true)
                        is ProviderResult.Blocked ->
                            setMessage("${result.reason} ${result.evidence ?: ""}".trim(), isError = true)
                        is ProviderResult.Failure ->
                            setMessage(result.reason, isError = true)
                    }
                }
                DeviceWallAction.REVOKE -> {
                    deviceWall.revoke(entry)
                    mutableState.value = mutableState.value.copy(pairedDesktops = desktopStore.load())
                    setMessage("Device revoked.", isError = false)
                    refreshDeviceWall()
                }
            }
        }
    }

    /** Refresh the Headscale gateway state (config + observed VPN slot). */
    fun refreshGateway() {
        mutableState.value = mutableState.value.copy(
            gatewayUi = gatewayCoordinator.state(),
            headscaleConfig = providerConfigStore.loadHeadscale(),
            rustDeskConfig = providerConfigStore.loadRustDesk(),
        )
    }

    /** Save the Headscale gateway form. Invalid configs are rejected with inline problems. */
    fun saveHeadscaleConfig(config: HeadscaleGatewayConfig) {
        val problems = gatewayCoordinator.saveConfig(config)
        mutableState.value = mutableState.value.copy(
            providerFormProblems = problems,
            headscaleConfig = providerConfigStore.loadHeadscale(),
            gatewayUi = gatewayCoordinator.state(),
        )
        if (problems.isEmpty()) setMessage("Headscale gateway settings saved.", isError = false)
        else setMessage(problems.first(), isError = true)
    }

    /** Clear local gateway state only. Never touches the Tailscale app or any other VPN. */
    fun disconnectGatewayLocalState() {
        val message = gatewayCoordinator.disconnectLocalState()
        mutableState.value = mutableState.value.copy(gatewayUi = gatewayCoordinator.state())
        setMessage(message, isError = false)
    }

    /** Show the owner the manual Tailscale-app steps. No automated connect is claimed. */
    fun showGatewayConnectGuidance() {
        setMessage(gatewayCoordinator.connectGuidance(), isError = false)
    }

    /** Save the RustDesk server form (configuration only; live sessions remain BLOCKED). */
    fun saveRustDeskConfig(config: RustDeskConfig) {
        val problems = RustDeskConfig.validate(config)
        if (problems.isNotEmpty()) {
            mutableState.value = mutableState.value.copy(providerFormProblems = problems)
            setMessage(problems.first(), isError = true)
            return
        }
        providerConfigStore.saveRustDesk(config)
        // Keep the session password available ephemerally for a future live client without
        // re-reading storage per action; the vault is cleared by the Kill Switch.
        if (config.sessionPassword.isNotBlank()) {
            ephemeralVault.put(EphemeralCredentialVault.KEY_RUSTDESK_SESSION_PASSWORD, config.sessionPassword)
        }
        mutableState.value = mutableState.value.copy(
            providerFormProblems = emptyList(),
            rustDeskConfig = providerConfigStore.loadRustDesk(),
        )
        setMessage(
            "RustDesk settings saved. Live RustDesk sessions are BLOCKED in this build " +
                "(upstream Android client not integrated).",
            isError = false,
        )
        refreshDeviceWall()
    }

    // ---- Desktop companion agent ----

    /**
     * Pair with a desktop agent running on a computer. The code is the one the agent printed when it
     * started; nothing is stored unless the agent accepts it.
     */
    fun pairWithDesktop(host: String, port: Int, code: String) {
        if (mutableState.value.killSwitchActive) {
            setMessage("Remote desktop access is disabled by the kill switch.", isError = true)
            return
        }
        if (desktopConnected) {
            setMessage("Disconnect the current desktop before pairing with another.", isError = true)
            return
        }
        if (host.trim().isBlank()) {
            setMessage("Enter the computer address first.", isError = true)
            return
        }
        if (code.trim().isBlank()) {
            setMessage("Open Advanced security to enter the one-time pairing code.", isError = true)
            return
        }
        if (mutableState.value.routeDesktopThroughVpn && !mutableState.value.gatewayRunning) {
            setMessage("Start the WireGuard gateway before using the VPN route.", isError = true)
            return
        }
        userRequestedDesktopDisconnect = false
        activeDesktopHost = host.trim()
        activeDesktopPort = port
        mutableState.value = mutableState.value.copy(
            desktopInputAuthorized = false,
            clipboardSyncEnabled = false,
            desktopStreaming = false,
            lastScreenFrame = null,
            desktopScreenWidth = 0,
            desktopScreenHeight = 0,
            desktopMonitorCount = 1,
            desktopMonitor = 0,
        )
        desktopClient.tlsMode = RemoteTlsMode.TrustOnFirstUse
        viewModelScope.launch {
            desktopClient.connect(
                host = host.trim(),
                port = port,
                pairingCode = code.trim().uppercase(),
                onState = ::onDesktopState,
                onScreenFrame = { frame ->
                    mutableState.value = mutableState.value.copy(
                        desktopStreaming = true,
                        lastScreenFrame = frame,
                        desktopScreenWidth = frame.width,
                        desktopScreenHeight = frame.height,
                    )
                },
                onMessage = ::onDesktopMessage,
            )
        }
    }

    /** Connect to a desktop that has already been paired. */
    fun connectToDesktop(host: String, port: Int) {
        if (mutableState.value.killSwitchActive) {
            setMessage("Remote desktop access is disabled by the kill switch.", isError = true)
            return
        }
        if (desktopConnected) return
        val trimmedHost = host.trim()
        if (trimmedHost.isBlank()) {
            setMessage("Enter the computer address first.", isError = true)
            return
        }
        if (mutableState.value.routeDesktopThroughVpn && !mutableState.value.gatewayRunning) {
            setMessage("Start the WireGuard gateway before using the VPN route.", isError = true)
            return
        }
        userRequestedDesktopDisconnect = false
        activeDesktopHost = trimmedHost
        activeDesktopPort = port
        mutableState.value = mutableState.value.copy(
            desktopInputAuthorized = false,
            clipboardSyncEnabled = false,
            desktopStreaming = false,
            lastScreenFrame = null,
            desktopScreenWidth = 0,
            desktopScreenHeight = 0,
            desktopMonitorCount = 1,
            desktopMonitor = 0,
        )
        // Tailscale already encrypts and authenticates the mesh. Do not require a second
        // certificate fingerprint or pairing secret for this trusted-network path.
        desktopClient.tlsMode = RemoteTlsMode.Tailscale
        viewModelScope.launch {
            desktopClient.connect(
                host = host.trim(),
                port = port,
                pairingCode = null,
                onState = ::onDesktopState,
                onScreenFrame = { frame ->
                    mutableState.value = mutableState.value.copy(
                        desktopStreaming = true,
                        lastScreenFrame = frame,
                        desktopScreenWidth = frame.width,
                        desktopScreenHeight = frame.height,
                    )
                },
                onMessage = ::onDesktopMessage,
            )
        }
    }

    /** Resolve the blocking first-use trust dialog without exposing the fingerprint as an input. */
    fun resolveDesktopTrust(accepted: Boolean) {
        mutableState.value = mutableState.value.copy(
            trustRequest = null,
            message = if (accepted) "Computer trusted. Completing secure connection…" else "Connection cancelled.",
            messageIsError = !accepted,
        )
        desktopClient.resolveTrust(accepted)
    }

    fun disconnectDesktop() {
        userRequestedDesktopDisconnect = true
        desktopReconnectJob?.cancel()
        desktopReconnectJob = null
        desktopClient.disconnect("disconnected from the phone")
        mutableState.value = mutableState.value.copy(
            desktopInputAuthorized = false,
            clipboardSyncEnabled = false,
            desktopStreaming = false,
            lastScreenFrame = null,
            desktopScreenWidth = 0,
            desktopScreenHeight = 0,
            desktopMonitorCount = 1,
            desktopMonitor = 0,
            desktopReconnecting = false,
            message = "Disconnected from the desktop.",
            messageIsError = false,
        )
    }

    fun startDesktopStream(width: Int, quality: Int, monitor: Int = mutableState.value.desktopMonitor) {
        if (mutableState.value.killSwitchActive) return
        if (!desktopConnected) {
            setMessage("Connect to a desktop before viewing its screen.", isError = true)
            return
        }
        val selected = monitor.coerceIn(0, (mutableState.value.desktopMonitorCount - 1).coerceAtLeast(0))
        desktopClient.requestScreen(width.coerceIn(320, 7680), quality.coerceIn(1, 100), selected)
        mutableState.value = mutableState.value.copy(desktopStreaming = true, desktopMonitor = selected)
    }

    fun selectDesktopMonitor(monitor: Int, width: Int, quality: Int) {
        val selected = monitor.coerceIn(0, (mutableState.value.desktopMonitorCount - 1).coerceAtLeast(0))
        mutableState.value = mutableState.value.copy(desktopMonitor = selected, lastScreenFrame = null)
        if (desktopConnected && mutableState.value.desktopStreaming) startDesktopStream(width, quality, selected)
    }

    /** Local owner consent is required every time a desktop session is established. */
    fun setDesktopInputAuthorized(enabled: Boolean) {
        val current = mutableState.value
        val authorized = enabled && current.desktopConnected && !current.killSwitchActive
        mutableState.value = current.copy(
            desktopInputAuthorized = authorized,
            clipboardSyncEnabled = current.clipboardSyncEnabled && authorized,
        )
        setMessage(
            if (authorized) "Remote input enabled for this session. The desktop agent can still refuse it."
            else "Remote input disabled.",
            isError = false,
        )
    }

    fun reconnectDesktop() {
        if (mutableState.value.killSwitchActive) return
        val host = activeDesktopHost ?: return setMessage("No desktop endpoint is available to reconnect.", isError = true)
        val port = activeDesktopPort
        userRequestedDesktopDisconnect = false
        desktopReconnectJob?.cancel()
        desktopClient.disconnect("reconnecting")
        mutableState.value = mutableState.value.copy(
            desktopConnected = false, desktopStreaming = false, desktopInputAuthorized = false, lastScreenFrame = null,
            desktopReconnecting = true,
        )
        viewModelScope.launch {
            kotlinx.coroutines.delay(300)
            connectToDesktop(host, port)
        }
    }

    /** Select direct LAN access or the already-running embedded WireGuard route. */
    fun setDesktopRouteThroughVpn(enabled: Boolean) {
        if (enabled && !mutableState.value.gatewayRunning) {
            setMessage("Start the WireGuard gateway first; the VPN route was not enabled.", isError = true)
            return
        }
        mutableState.value = mutableState.value.copy(routeDesktopThroughVpn = enabled)
        setMessage(
            if (enabled) "Desktop connections will use the active WireGuard route."
            else "Desktop connections will use the direct LAN route.",
            isError = false,
        )
    }

    fun stopDesktopStream() {
        desktopClient.stopScreen()
        mutableState.value = mutableState.value.copy(desktopStreaming = false, lastScreenFrame = null)
    }

    fun sendDesktopInput(event: InputEvent) {
        val current = mutableState.value
        if (current.killSwitchActive || !current.desktopConnected || !current.desktopInputAuthorized) return
        desktopClient.sendInput(event.copy(monitor = current.desktopMonitor))
    }

    // ---- Clipboard ----

    /** Ask the desktop for its current clipboard text. */
    fun requestDesktopClipboard() {
        if (mutableState.value.killSwitchActive || !mutableState.value.desktopInputAuthorized) {
            setMessage("Enable remote input for this session before reading the desktop clipboard.", isError = true)
            return
        }
        if (!desktopConnected) {
            setMessage("Connect to a desktop before syncing the clipboard.", isError = true)
            return
        }
        desktopClient.requestClipboard()
    }

    /**
     * Send text to the desktop clipboard. [text] usually comes from this phone's clipboard, which
     * the screen reads; the view model never touches the Android clipboard itself so it stays
     * testable off-device.
     */
    fun sendToDesktopClipboard(text: String) {
        if (mutableState.value.killSwitchActive || !mutableState.value.desktopInputAuthorized) {
            setMessage("Enable remote input for this session before writing to the desktop clipboard.", isError = true)
            return
        }
        if (!desktopConnected) {
            setMessage("Connect to a desktop before syncing the clipboard.", isError = true)
            return
        }
        if (text.isBlank()) {
            setMessage("There is no text to send.", isError = true)
            return
        }
        val sent = desktopClient.setClipboard(text)
        setMessage(
            if (sent) "Sent ${text.length} characters to the desktop clipboard."
            else "That text is too large for the clipboard (limit ${ClipboardSet.CLIPBOARD_TEXT_LIMIT} characters).",
            isError = !sent,
        )
    }

    fun setClipboardSyncEnabled(enabled: Boolean) {
        if (enabled && (!desktopConnected || !mutableState.value.desktopInputAuthorized || mutableState.value.killSwitchActive)) {
            setMessage("Enable remote input and connect before turning on clipboard sync.", isError = true)
            return
        }
        mutableState.value = mutableState.value.copy(
            clipboardSyncEnabled = enabled,
            message = if (enabled) "Clipboard sync is on: text you copy here is sent to the desktop."
            else "Clipboard sync is off.",
            messageIsError = false,
        )
    }

    fun listDesktopApplications() {
        if (!desktopConnected) {
            setMessage("Connect to a desktop before listing its applications.", isError = true)
            return
        }
        desktopClient.listApplications()
    }

    fun launchDesktopApplication(id: String) {
        if (mutableState.value.killSwitchActive || !desktopConnected || !mutableState.value.desktopInputAuthorized) {
            setMessage("Enable remote input for this session before launching desktop apps.", isError = true)
            return
        }
        desktopClient.launchApplication(id)
    }

    /** Forget every paired desktop on this phone. The desktops are told as well. */
    fun forgetDesktops() {
        val count = pairedDesktops.size
        desktopClient.revoke()
        mutableState.value = mutableState.value.copy(
            pairedDesktops = emptyList(),
            desktopConnected = false,
            desktopInputAuthorized = false,
            clipboardSyncEnabled = false,
            desktopStreaming = false,
            lastScreenFrame = null,
            desktopApplications = emptyList(),
            message = if (count == 0) "No desktops were paired." else "Forgot $count paired desktop(s).",
            messageIsError = false,
        )
    }

    /** Browse a folder on the paired computer. Empty path lists the agent's shared folder root. */
    fun listRemoteFiles(path: String) {
        if (!desktopConnected) {
            setMessage("Connect to the computer first.", isError = true)
            return
        }
        val target = path.trim().ifBlank { "." }
        desktopClient.listFiles(target)
        mutableState.value = mutableState.value.copy(remotePath = target)
    }

    /**
     * Download a file from the paired computer into this phone's app storage. The bytes travel over
     * the already-authenticated desktop session; nothing is uploaded to a third party.
     */
    fun downloadRemoteFile(path: String) {
        if (!desktopConnected) {
            setMessage("Connect to the computer first.", isError = true)
            return
        }
        desktopClient.downloadFile(path)
        setMessage("Requested '$path' from the computer.", isError = false)
    }

    /**
     * Upload a file the user picked to the desktop's shared folder.
     *
     * The bytes are read on an IO dispatcher and streamed in chunks; the desktop is the authority on
     * where the file may be written, so a path outside its shared folder is refused by the agent.
     */
    fun uploadToDesktop(file: java.io.File, remotePath: String? = null) {
        if (!desktopConnected) {
            setMessage("Connect to the desktop before uploading a file.", isError = true)
            return
        }
        if (!file.isFile) {
            setMessage("That file could not be read.", isError = true)
            return
        }
        viewModelScope.launch {
            val bytes = runCatching { file.readBytes() }.getOrElse {
                setMessage("Could not read ${file.name}: ${it.message ?: "unknown error"}", isError = true)
                return@launch
            }
            val target = remotePath ?: "${mutableState.value.remotePath.trimEnd('.', '/')}/${file.name}".replace("//", "/")
            setMessage("Uploading ${file.name} (${bytes.size / 1024} KB)…", isError = false)
            desktopClient.uploadFile(target, bytes).fold(
                onSuccess = { setMessage("Uploaded ${file.name} to $target.", isError = false) },
                onFailure = { setMessage("Upload failed: ${it.message ?: "unknown error"}", isError = true) },
            )
        }
    }

    /**
     * Run an authorized remote terminal command on THIS phone, sent from a paired controller.
     * It uses the same signed-action path as every other remote request: the owner is asked to
     * approve, the kill switch and approval gate apply, and nothing runs before approval.
     */
    fun runRemoteTerminal(command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) {
            setMessage("Enter a command to send.", isError = true)
            return
        }
        val keyId = mutableState.value.pairedDevices.firstOrNull()
        if (keyId == null) {
            setMessage("Pair a device first; there is no key to sign with.", isError = true)
            return
        }
        viewModelScope.launch {
            val signed = runCatching {
                coordinator.sign(keyId, "shell", """{"command":${jsonString(trimmed)}}""", RemoteRisk.HIGH)
            }.getOrElse {
                setMessage("Could not sign the request: ${it.message ?: "unknown error"}", isError = true)
                return@launch
            }
            val reply = client.send(host = "127.0.0.1", request = signed)
            reply.fold(
                onSuccess = { mutableState.value = mutableState.value.copy(terminalOutput = it.detail) },
                onFailure = { setMessage("Remote terminal failed: ${it.message ?: "unknown error"}", isError = true) },
            )
        }
    }

    private fun jsonString(value: String): String =
        com.google.gson.JsonPrimitive(value).toString()

    private fun onDesktopState(newState: DesktopSessionState) {
        val current = mutableState.value
        mutableState.value = when (newState) {
            is DesktopSessionState.Connected -> current.copy(
                desktopConnected = true,
                desktopReconnecting = false,
                desktopStreaming = true,
                desktopMonitor = 0,
                lastScreenFrame = null,
                desktopInputAuthorized = false,
                desktopName = newState.serverName,
                message = "Connected to ${newState.serverName}.",
                messageIsError = false,
            ).also {
                // ScreenInfo is sent by the agent immediately after authentication. Requesting the
                // stream here makes connection itself enter the live-view path; the UI shows a
                // waiting surface until that metadata and the first real frame arrive.
                desktopClient.requestScreen(AUTO_STREAM_WIDTH, AUTO_STREAM_QUALITY, 0)
            }
            is DesktopSessionState.Connecting -> current.copy(
                message = "Connecting to the desktop…",
                messageIsError = false,
            )
            is DesktopSessionState.AwaitingPairing -> current.copy(
                message = newState.message,
                messageIsError = false,
            )
            is DesktopSessionState.Failed -> current.copy(
                desktopConnected = false,
                desktopReconnecting = false,
                desktopStreaming = false,
                desktopInputAuthorized = false,
                clipboardSyncEnabled = false,
                lastScreenFrame = null,
                pairedDesktops = desktopStore.load(),
                message = newState.reason,
                messageIsError = true,
            )
            is DesktopSessionState.Closed -> current.copy(
                desktopConnected = false,
                desktopReconnecting = false,
                desktopStreaming = false,
                desktopInputAuthorized = false,
                clipboardSyncEnabled = false,
                lastScreenFrame = null,
                message = if (shouldAutoReconnect(current)) "Connection lost. Reconnecting…" else newState.reason,
                messageIsError = false,
            ).also {
                if (shouldAutoReconnect(current)) scheduleDesktopReconnect()
            }
            DesktopSessionState.Idle -> current
        }
    }

    private fun onDesktopMessage(message: RemoteMessage) {
        val current = mutableState.value
        when (message) {
            is ScreenInfo -> mutableState.value = current.copy(
                desktopScreenWidth = message.width,
                desktopScreenHeight = message.height,
                desktopMonitorCount = message.monitorCount.coerceIn(1, 32),
                desktopMonitor = current.desktopMonitor.coerceIn(0, message.monitorCount.coerceAtLeast(1) - 1),
            )
            is AppList -> mutableState.value = current.copy(
                desktopApplications = message.entries,
                message = "${message.entries.size} application(s) on the desktop.",
                messageIsError = false,
            )
            is AppLaunchResult -> mutableState.value = current.copy(
                message = if (message.accepted) "The desktop started the application."
                else "The desktop refused to start it: ${message.reason ?: "no reason given"}",
                messageIsError = !message.accepted,
            )
            is FileList -> mutableState.value = current.copy(
                remotePath = message.path,
                remoteEntries = message.entries,
                message = if (message.entries.isEmpty()) "No files in ${message.path}."
                else "${message.entries.size} item(s) in ${message.path}.",
                messageIsError = false,
            )
            is ClipboardValue -> mutableState.value = current.copy(
                desktopClipboard = if (message.available) message.text else null,
                message = if (message.available) "Received the desktop clipboard (${message.text.length} characters)."
                else "The desktop clipboard holds no text.",
                messageIsError = false,
            )
            is ProtocolError -> mutableState.value = current.copy(
                message = "The desktop reported ${message.code}: ${message.message}",
                messageIsError = true,
            )
            else -> Unit
        }
    }

    private fun setMessage(text: String, isError: Boolean) {
        mutableState.value = mutableState.value.copy(message = text, messageIsError = isError)
    }

    private fun shouldAutoReconnect(current: UiState): Boolean =
        !userRequestedDesktopDisconnect &&
            !current.killSwitchActive &&
            activeDesktopHost != null &&
            desktopStore.load().any { it.host == activeDesktopHost && it.port == activeDesktopPort }

    private fun scheduleDesktopReconnect() {
        if (desktopReconnectJob?.isActive == true) return
        val host = activeDesktopHost ?: return
        val port = activeDesktopPort
        desktopReconnectJob = viewModelScope.launch {
            mutableState.value = mutableState.value.copy(desktopReconnecting = true)
            var delayMs = 2_000L
            repeat(8) {
                if (mutableState.value.killSwitchActive || userRequestedDesktopDisconnect) return@launch
                kotlinx.coroutines.delay(delayMs)
                if (mutableState.value.killSwitchActive || userRequestedDesktopDisconnect) return@launch
                setMessage("Connection lost. Reconnecting…", isError = false)
                connectToDesktop(host, port)
                kotlinx.coroutines.delay(1_000L)
                if (mutableState.value.desktopConnected) {
                    mutableState.value = mutableState.value.copy(desktopReconnecting = false)
                    return@launch
                }
                delayMs = (delayMs * 2).coerceAtMost(120_000L)
            }
            mutableState.value = mutableState.value.copy(desktopReconnecting = false)
            setMessage("Could not reconnect to the desktop. You can try again.", isError = true)
        }
    }

    private companion object {
        const val AUTO_STREAM_WIDTH = 1280
        const val AUTO_STREAM_QUALITY = 65
    }
}
