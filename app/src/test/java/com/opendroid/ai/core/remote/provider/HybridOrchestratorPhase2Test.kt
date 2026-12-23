package com.opendroid.ai.core.remote.provider

import com.opendroid.ai.core.connector.KillSwitch
import com.opendroid.ai.core.remote.InMemoryReconnectStateStore
import com.opendroid.ai.core.remote.PairedDesktop
import com.opendroid.ai.core.remote.ReconnectReason
import com.opendroid.ai.core.remote.ReconnectionCoordinator
import com.opendroid.ai.core.remote.RemoteDesktopClient
import com.opendroid.ai.core.remote.RemoteSessionManager
import com.opendroid.ai.core.security.FakeSecretBytesStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HybridKillSwitchTest {

    @Before fun enableAutomation() { KillSwitch.enable() }
    @After fun disableAutomation() { KillSwitch.disable() }

    private fun coordinator(
        sessions: RemoteSessionManager = RemoteSessionManager(),
        reconnection: ReconnectionCoordinator = ReconnectionCoordinator(InMemoryReconnectStateStore()),
        vault: EphemeralCredentialVault = EphemeralCredentialVault(),
        audit: HybridAuditLog = HybridAuditLog(clock = { 1_700_000_000_000L }, idGenerator = { "evt-1" }),
    ) = HybridKillSwitchCoordinator(sessions, reconnection, vault, audit) { 1_700_000_000_000L }

    @Test
    fun `engage ends sessions, halts backoff, clears credentials, blocks input, audits`() {
        val sessions = RemoteSessionManager()
        sessions.markConnected("desktop-1", atMs = 1_000L)
        sessions.markConnected("desktop-2", atMs = 1_000L)
        val reconnection = ReconnectionCoordinator(InMemoryReconnectStateStore())
        reconnection.wantConnected("desktop-1", ReconnectReason.MANUAL)
        reconnection.wantConnected("desktop-2", ReconnectReason.APP_START)
        val vault = EphemeralCredentialVault()
        vault.put(EphemeralCredentialVault.KEY_RUSTDESK_SESSION_PASSWORD, "temp-secret-value")
        val audit = HybridAuditLog(clock = { 5_000L }, idGenerator = { "evt-ks" })
        val killSwitch = HybridKillSwitchCoordinator(sessions, reconnection, vault, audit) { 5_000L }

        val event = killSwitch.engage()

        assertFalse(sessions.session("desktop-1")!!.isLive)
        assertFalse(sessions.session("desktop-2")!!.isLive)
        assertEquals("KILL_SWITCH", sessions.session("desktop-1")!!.endReason.name)
        // Backoff halted: no target is desired any more, so nothing reconnects on startup.
        assertTrue(reconnection.all().none { it.desired })
        assertTrue(reconnection.targetsToReconnectOnStartup().isEmpty())
        // Ephemeral credentials gone.
        assertTrue(vault.isEmpty())
        // Input blocked and global automation gate disabled.
        assertTrue(killSwitch.inputBlocked)
        assertFalse(KillSwitch.isEnabled)
        // Audit event written, redaction-safe, with the contracted fields.
        assertEquals("evt-ks", event.eventId)
        assertEquals(5_000L, event.timestampMs)
        assertEquals("kill_switch_engage", event.action)
        assertFalse(event.result.contains("temp-secret-value"))
        assertEquals(1, audit.size())
    }

    @Test
    fun `engage with no sessions still blocks input and audits`() {
        val killSwitch = coordinator()
        val event = killSwitch.engage()
        assertTrue(killSwitch.inputBlocked)
        assertTrue(event.result.contains("0 session"))
    }

    @Test
    fun `disengage unblocks input but does not enable automation by itself`() {
        val killSwitch = coordinator()
        killSwitch.engage()
        assertFalse(KillSwitch.isEnabled)
        killSwitch.disengage()
        assertFalse(killSwitch.inputBlocked)
        // The global gate stays owner-controlled; disengage must not silently enable it.
        assertFalse(KillSwitch.isEnabled)
    }

    @Test
    fun `audit log is bounded and redacts secret shaped results`() {
        val audit = HybridAuditLog(maxEvents = 3, clock = { 1L }, idGenerator = { "e" })
        repeat(5) { audit.record("dev", "act", "owner", "password=hunter2 attempt $it", null) }
        assertEquals(3, audit.size())
        assertTrue(audit.recent().none { it.result.contains("hunter2") })
        assertTrue(audit.recent().all { it.result.contains("<redacted>") })
    }

    @Test
    fun `backoff schedule is bounded and monotonic`() {
        val backoff = com.opendroid.ai.core.remote.ReconnectBackoff()
        val delays = (1..10).map { backoff.delayForAttempt(it) }
        assertTrue(delays.zipWithNext().all { (a, b) -> b >= a })
        assertEquals(backoff.maxDelayMs, delays.last())
    }
}

class DeviceWallTest {

    private fun fakeClient(): RemoteDesktopClient = RemoteDesktopClient(
        store = object : com.opendroid.ai.core.remote.PairedDesktopStore {
            override fun load(): List<PairedDesktop> = listOf(
                PairedDesktop("192.168.1.20", 8777, "desktop-1", "Office PC", byteArrayOf(1, 2, 3))
            )
            override fun save(desktop: PairedDesktop) {}
            override fun remove(deviceId: String) {}
        },
        deviceName = "test-phone",
    )

    private fun registry(): RemoteAccessProviderRegistry {
        val configStore = InMemoryProviderConfigStore()
        configStore.saveRustDesk(RustDeskConfig(idServer = "hbbs.example.com", deviceId = "rust-1"))
        val client = fakeClient()
        return RemoteAccessProviderRegistry(
            listOf(
                ExistingDesktopAgentProvider(client, { client.storeForTest() }, { "desktop-1" }),
                RustDeskProvider(configStore),
                QuickDeskProvider(),
                HeadscaleGatewayProvider(configStore),
            )
        )
    }

    // Small test seam: the provider reads paired desktops through this lambda in prod wiring;
    // here the fake store above is reached via a local helper.
    private fun RemoteDesktopClient.storeForTest(): List<PairedDesktop> = listOf(
        PairedDesktop("192.168.1.20", 8777, "desktop-1", "Office PC", byteArrayOf(1, 2, 3))
    )

    @Test
    fun `wall lists desktop agent and blocked rustdesk devices honestly`() = runBlocking {
        val wall = DeviceWallCoordinator(registry(), killSwitchActive = { false })
        val entries = wall.devices()
        assertEquals(2, entries.size)

        val desktop = entries.first { it.device.providerId == RemoteProviderId.EXISTING_DESKTOP_AGENT }
        assertEquals(ProviderSessionState.CONNECTED, desktop.device.state)
        assertTrue(DeviceWallAction.END_SESSION in desktop.actions)
        assertTrue(DeviceWallAction.REVOKE in desktop.actions)

        val rust = entries.first { it.device.providerId == RemoteProviderId.RUSTDESK_SELF_HOSTED }
        assertEquals(ProviderSessionState.BLOCKED, rust.device.state)
        assertTrue(rust.unavailableReason!!.contains("BLOCKED"))
        // No fake session buttons for a blocked provider.
        assertFalse(DeviceWallAction.OPEN_SESSION in rust.actions)
    }

    @Test
    fun `open session is refused while kill switch is active`() = runBlocking {
        val wall = DeviceWallCoordinator(registry(), killSwitchActive = { true })
        val entry = wall.devices().first()
        val result = wall.openSession(entry)
        assertTrue(result is ProviderResult.Failure)
        assertTrue((result as ProviderResult.Failure).reason.contains("kill switch", ignoreCase = true))
    }

    @Test
    fun `quickdesk contributes no devices and no actions`() = runBlocking {
        val wall = DeviceWallCoordinator(registry(), killSwitchActive = { false })
        assertTrue(wall.devices().none { it.device.providerId == RemoteProviderId.QUICKDESK })
    }

    @Test
    fun `test on provider without test capability is structured not implemented`() = runBlocking {
        val wall = DeviceWallCoordinator(registry(), killSwitchActive = { false })
        val entry = wall.devices().first { it.device.providerId == RemoteProviderId.RUSTDESK_SELF_HOSTED }
        val result = wall.testDevice(entry)
        assertTrue(result is ProviderResult.NotImplemented)
    }
}

class GatewayCoordinatorTest {

    private fun coordinator(
        config: HeadscaleGatewayConfig = HeadscaleGatewayConfig(),
        vpnActive: Boolean = false,
        installed: Boolean = true,
    ): Pair<GatewayCoordinator, InMemoryProviderConfigStore> {
        val store = InMemoryProviderConfigStore()
        if (config.serverUrl.isNotBlank() || config.deviceName.isNotBlank()) store.saveHeadscale(config)
        val observer = VpnSlotObserver {
            com.opendroid.ai.core.remote.TailscaleDetector.State(
                installed = installed,
                vpnActive = vpnActive,
                tailnetAddress = if (vpnActive) "100.64.1.2" else null,
                detail = if (vpnActive) "Connected to a tailnet with address 100.64.1.2." else "Tailscale is installed but not connected.",
            )
        }
        return GatewayCoordinator(store, observer) { 42L } to store
    }

    @Test
    fun `vpn active surfaces the single slot conflict`() {
        val (gateway, _) = coordinator(vpnActive = true)
        val state = gateway.state()
        assertTrue(state.vpnConflict)
        assertTrue(state.conflictExplanation!!.contains("single VPN slot"))
        assertTrue(state.vpnActive)
    }

    @Test
    fun `no vpn means no conflict`() {
        val (gateway, _) = coordinator(vpnActive = false)
        val state = gateway.state()
        assertFalse(state.vpnConflict)
        assertEquals(null, state.conflictExplanation)
    }

    @Test
    fun `invalid config is rejected and not saved`() {
        val (gateway, store) = coordinator()
        val problems = gateway.saveConfig(HeadscaleGatewayConfig(serverUrl = "http://insecure.example.com"))
        assertTrue(problems.isNotEmpty())
        assertEquals("", store.loadHeadscale().serverUrl)
    }

    @Test
    fun `valid config is saved and shown in state`() {
        val (gateway, store) = coordinator()
        val problems = gateway.saveConfig(
            HeadscaleGatewayConfig(
                serverUrl = "https://headscale.example.com",
                deviceName = "galaxy-m10",
                exitNode = "home-exit",
                routes = listOf("192.168.10.0/24"),
                dnsNotes = "MagicDNS on",
            )
        )
        assertTrue(problems.isEmpty())
        val state = gateway.state()
        assertTrue(state.isConfigured)
        assertEquals("home-exit", state.exitNode)
        assertEquals(listOf("192.168.10.0/24"), state.routes)
        assertEquals("https://headscale.example.com", store.loadHeadscale().serverUrl)
    }

    @Test
    fun `disconnect local state never claims to stop the tailscale client`() {
        val (gateway, _) = coordinator(vpnActive = true)
        val message = gateway.disconnectLocalState()
        assertTrue(message.contains("was not touched"))
        assertTrue(message.contains("Local gateway state cleared"))
    }

    @Test
    fun `connect guidance is instruction only`() {
        val (gateway, _) = coordinator()
        val guidance = gateway.connectGuidance()
        assertTrue(guidance.contains("Tailscale app"))
        assertTrue(guidance.contains("cannot complete"))
    }

    @Test
    fun `status summary is redaction safe`() {
        val (gateway, _) = coordinator(config = HeadscaleGatewayConfig(serverUrl = "https://headscale.example.com"))
        val summary = gateway.statusSummary()
        assertTrue(summary.contains("headscale.example.com"))
        assertFalse(CredentialRedactor.containsSecret(summary))
    }

    @Test
    fun `secure store backs the gateway coordinator in production wiring`() {
        val secrets = FakeSecretBytesStore()
        val store = SecureProviderConfigStore(secrets)
        store.saveHeadscale(HeadscaleGatewayConfig(serverUrl = "https://hs.example.com", deviceName = "m10"))
        assertEquals("https://hs.example.com", store.loadHeadscale().serverUrl)
    }
}
