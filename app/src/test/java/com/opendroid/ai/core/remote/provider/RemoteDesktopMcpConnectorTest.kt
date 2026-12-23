package com.opendroid.ai.core.remote.provider

import com.opendroid.ai.core.connector.ConnectorInvocation
import com.opendroid.ai.core.connector.ConnectorCredentialResolver
import com.opendroid.ai.core.connector.ConnectorCredentialRef
import com.opendroid.ai.core.connector.ConnectorRisk
import com.opendroid.ai.core.connector.DefaultConnectorApprovalGate
import com.opendroid.ai.core.connector.KillSwitch
import com.opendroid.ai.core.connector.UniversalToolRegistry
import com.opendroid.ai.core.remote.PairedDesktop
import com.opendroid.ai.core.remote.RemoteDesktopClient
import com.opendroid.ai.core.remote.TailscaleDetector
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Phase 3 contract tests:
 *  - mutating tools refuse to run without the Human Approval marker, even when the connector
 *    is invoked directly (bypassing UniversalToolRegistry);
 *  - through the real UniversalToolRegistry, SENSITIVE/HIGH tools are stopped by the default
 *    approval gate and by the Kill Switch;
 *  - RustDesk live operations return structured BLOCKED, QuickDesk NOT_IMPLEMENTED;
 *  - outputs and audit events are redaction-safe.
 */
class RemoteDesktopMcpConnectorTest {

    private val credentials = object : ConnectorCredentialResolver {
        override suspend fun <T> withSecret(ref: ConnectorCredentialRef?, block: suspend (String?) -> T): T = block(null)
    }

    @Before fun enableAutomation() { KillSwitch.enable() }
    @After fun disableAutomation() { KillSwitch.disable() }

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

    private class Fixture(
        val connector: RemoteDesktopMcpConnector,
        val audit: HybridAuditLog,
        val configStore: InMemoryProviderConfigStore,
        val registry: RemoteAccessProviderRegistry,
    )

    private fun fixture(inputBlocked: () -> Boolean = { false }): Fixture {
        val configStore = InMemoryProviderConfigStore()
        configStore.saveRustDesk(RustDeskConfig(idServer = "hbbs.example.com", deviceId = "rust-1", sessionPassword = "s3cr3t-rustdesk-password"))
        configStore.saveHeadscale(
            HeadscaleGatewayConfig(
                serverUrl = "https://headscale.example.com",
                deviceName = "galaxy-m10",
                exitNode = "home-exit",
                routes = listOf("192.168.10.0/24"),
            )
        )
        val client = fakeClient()
        val paired = listOf(
            PairedDesktop("192.168.1.20", 8777, "desktop-1", "Office PC", byteArrayOf(1, 2, 3))
        )
        val registry = RemoteAccessProviderRegistry(
            listOf(
                ExistingDesktopAgentProvider(client, { paired }, { "desktop-1" }),
                RustDeskProvider(configStore),
                QuickDeskProvider(),
                HeadscaleGatewayProvider(configStore),
            )
        )
        val observer = VpnSlotObserver {
            TailscaleDetector.State(installed = true, vpnActive = false, tailnetAddress = null, detail = "Tailscale is installed but not connected.")
        }
        val gateway = GatewayCoordinator(configStore, observer) { 7L }
        val audit = HybridAuditLog(clock = { 9L }, idGenerator = { "evt" })
        val connector = RemoteDesktopMcpConnector(
            registry = registry,
            gateway = gateway,
            configStore = configStore,
            auditLog = audit,
            inputBlocked = inputBlocked,
            onGatewayConnect = { ProviderResult.Success(Unit) },
            onGatewayDisconnect = { gateway.disconnectLocalState(); ProviderResult.Success(Unit) },
        )
        return Fixture(connector, audit, configStore, registry)
    }

    private fun Fixture.tool(name: String) = connector.tools().single { it.name == name }

    @Test
    fun `tool list is honest about risks`() {
        val f = fixture()
        assertEquals(12, f.connector.tools().size)
        assertEquals(ConnectorRisk.READ_ONLY, f.tool("list_devices").risk)
        assertEquals(ConnectorRisk.READ_ONLY, f.tool("gateway_status").risk)
        assertTrue(f.tool("capture_screenshot").risk.severity >= ConnectorRisk.SENSITIVE.severity)
        assertEquals(ConnectorRisk.HIGH, f.tool("send_input").risk)
        assertEquals(ConnectorRisk.HIGH, f.tool("start_session").risk)
        assertTrue(f.tool("gateway_select_exit_node").risk.severity >= ConnectorRisk.SENSITIVE.severity)
    }

    @Test
    fun `mutating tool without approval marker is rejected before reaching any provider`() = runBlocking {
        val f = fixture()
        val invocation = ConnectorInvocation(
            tool = f.tool("send_input"),
            argumentsJson = """{"deviceId":"desktop-1","kind":"mouse_move","x":10,"y":20}""",
            approvedByUser = false,
        )
        val result = f.connector.execute(invocation, credentials)
        assertFalse(result.success)
        assertTrue(result.error!!.contains("approval", ignoreCase = true))
        // Audit records the rejection with approval state not_approved.
        val event = f.audit.recent().last()
        assertEquals("send_input", event.action)
        assertEquals("not_approved", event.approvalState)
    }

    @Test
    fun `end session without approval marker is rejected`() = runBlocking {
        val f = fixture()
        val invocation = ConnectorInvocation(
            tool = f.tool("end_session"),
            argumentsJson = """{"deviceId":"desktop-1"}""",
            approvedByUser = false,
        )
        assertFalse(f.connector.execute(invocation, credentials).success)
    }

    @Test
    fun `read only tools run without approval marker`() = runBlocking {
        val f = fixture()
        val invocation = ConnectorInvocation(tool = f.tool("gateway_status"), argumentsJson = "{}")
        val result = f.connector.execute(invocation, credentials)
        assertTrue(result.success)
        assertTrue(result.output.contains("headscale.example.com"))
        assertTrue(result.output.contains("\"configured\":true"))
    }

    @Test
    fun `list devices shows desktop and blocked rustdesk, no quickdesk devices`() = runBlocking {
        val f = fixture()
        val invocation = ConnectorInvocation(tool = f.tool("list_devices"), argumentsJson = "{}")
        val result = f.connector.execute(invocation, credentials)
        assertTrue(result.success)
        assertTrue(result.output.contains("desktop-1"))
        assertTrue(result.output.contains("rust-1"))
        assertTrue(result.output.contains("BLOCKED"))
        assertFalse(result.output.contains("s3cr3t-rustdesk-password"))
    }

    @Test
    fun `rustdesk start session returns structured blocked with evidence`() = runBlocking {
        val f = fixture()
        val invocation = ConnectorInvocation(
            tool = f.tool("start_session"),
            argumentsJson = """{"deviceId":"rust-1"}""",
            approvedByUser = true,
        )
        val result = f.connector.execute(invocation, credentials)
        assertFalse(result.success)
        assertTrue(result.error!!.startsWith("BLOCKED:"))
        assertTrue(result.error!!.contains("Evidence:"))
    }

    @Test
    fun `quickdesk get status returns structured not implemented`() = runBlocking {
        val f = fixture()
        val invocation = ConnectorInvocation(
            tool = f.tool("get_status"),
            argumentsJson = """{"deviceId":"anything","provider":"QUICKDESK"}""",
        )
        val result = f.connector.execute(invocation, credentials)
        assertFalse(result.success)
        assertTrue(result.error!!.startsWith("NOT_IMPLEMENTED:"))
    }

    @Test
    fun `unknown device is an ACL style rejection, not a crash`() = runBlocking {
        val f = fixture()
        val invocation = ConnectorInvocation(
            tool = f.tool("get_status"),
            argumentsJson = """{"deviceId":"no-such-device"}""",
        )
        val result = f.connector.execute(invocation, credentials)
        assertFalse(result.success)
        assertTrue(result.error!!.contains("No provider knows"))
    }

    @Test
    fun `send input is refused while input is blocked even with approval`() = runBlocking {
        val f = fixture(inputBlocked = { true })
        val invocation = ConnectorInvocation(
            tool = f.tool("send_input"),
            argumentsJson = """{"deviceId":"desktop-1","kind":"key_down","keyCode":29}""",
            approvedByUser = true,
        )
        val result = f.connector.execute(invocation, credentials)
        assertFalse(result.success)
        assertTrue(result.error!!.contains("kill switch", ignoreCase = true))
    }

    @Test
    fun `invalid input kind is rejected`() = runBlocking {
        val f = fixture()
        val invocation = ConnectorInvocation(
            tool = f.tool("send_input"),
            argumentsJson = """{"deviceId":"desktop-1","kind":"teleport"}""",
            approvedByUser = true,
        )
        assertFalse(f.connector.execute(invocation, credentials).success)
    }

    @Test
    fun `gateway exit nodes list saved selection and declare live enumeration not implemented`() = runBlocking {
        val f = fixture()
        val invocation = ConnectorInvocation(tool = f.tool("gateway_list_exit_nodes"), argumentsJson = "{}")
        val result = f.connector.execute(invocation, credentials)
        assertTrue(result.success)
        assertTrue(result.output.contains("home-exit"))
        assertTrue(result.output.contains("NOT_IMPLEMENTED"))
    }

    @Test
    fun `gateway select exit node requires approval then saves guidance only`() = runBlocking {
        val f = fixture()
        val denied = ConnectorInvocation(
            tool = f.tool("gateway_select_exit_node"),
            argumentsJson = """{"exitNode":"office-exit"}""",
            approvedByUser = false,
        )
        assertFalse(f.connector.execute(denied, credentials).success)
        assertEquals("home-exit", f.configStore.loadHeadscale().exitNode)

        val approved = denied.copy(approvedByUser = true)
        val result = f.connector.execute(approved, credentials)
        assertTrue(result.success)
        assertEquals("office-exit", f.configStore.loadHeadscale().exitNode)
    }

    @Test
    fun `gateway routes list comes from saved config`() = runBlocking {
        val f = fixture()
        val invocation = ConnectorInvocation(tool = f.tool("gateway_list_routes"), argumentsJson = "{}")
        val result = f.connector.execute(invocation, credentials)
        assertTrue(result.success)
        assertTrue(result.output.contains("192.168.10.0/24"))
    }

    @Test
    fun `gateway disconnect clears local state and says tailscale was not touched`() = runBlocking {
        val f = fixture()
        val invocation = ConnectorInvocation(
            tool = f.tool("gateway_disconnect"),
            argumentsJson = "{}",
            approvedByUser = true,
        )
        val result = f.connector.execute(invocation, credentials)
        assertTrue(result.success)
        assertTrue(result.output.contains("was not touched"))
    }

    @Test
    fun `audit events carry contracted fields and no secrets`() = runBlocking {
        val f = fixture()
        f.connector.execute(
            ConnectorInvocation(tool = f.tool("list_devices"), argumentsJson = "{}"),
            credentials,
        )
        f.connector.execute(
            ConnectorInvocation(
                tool = f.tool("start_session"),
                argumentsJson = """{"deviceId":"rust-1"}""",
                approvedByUser = true,
            ),
            credentials,
        )
        val events = f.audit.recent()
        assertEquals(2, events.size)
        assertTrue(events.all { it.eventId.isNotBlank() && it.timestampMs == 9L })
        assertTrue(events.none { it.result.contains("s3cr3t-rustdesk-password") })
        assertTrue(events.none { CredentialRedactor.containsSecret(it.result) })
        assertEquals(RemoteProviderId.RUSTDESK_SELF_HOSTED, events.last().providerId)
    }

    // ---- through the real UniversalToolRegistry (Human Approval gate) ----

    @Test
    fun `registry approval gate stops sensitive tool before execution`() = runBlocking {
        val f = fixture()
        val registry = UniversalToolRegistry().apply { register(f.connector) }
        val invocation = ConnectorInvocation(
            tool = f.tool("capture_screenshot"),
            argumentsJson = """{"deviceId":"desktop-1"}""",
        )
        val result = registry.execute(invocation, credentials, approval = DefaultConnectorApprovalGate)
        assertFalse(result.success)
        assertTrue(result.error!!.contains("approval", ignoreCase = true))
    }

    @Test
    fun `registry kill switch blocks even read only tools`() = runBlocking {
        val f = fixture()
        val registry = UniversalToolRegistry().apply { register(f.connector) }
        KillSwitch.disable()
        val invocation = ConnectorInvocation(tool = f.tool("gateway_status"), argumentsJson = "{}")
        val result = registry.execute(invocation, credentials, approval = DefaultConnectorApprovalGate)
        assertFalse(result.success)
        assertEquals("Action blocked by Kill Switch", result.error)
    }

    @Test
    fun `registry rejects unregistered tool forgery`() = runBlocking {
        val f = fixture()
        val registry = UniversalToolRegistry().apply { register(f.connector) }
        val unknown = ConnectorInvocation(
            tool = f.tool("gateway_status").copy(name = "drop_table"),
            argumentsJson = "{}",
        )
        val result = registry.execute(unknown, credentials, approval = DefaultConnectorApprovalGate)
        assertFalse(result.success)
        assertTrue(result.error!!.contains("not registered", ignoreCase = true))
    }
}
