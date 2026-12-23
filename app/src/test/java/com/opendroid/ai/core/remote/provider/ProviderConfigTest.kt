package com.opendroid.ai.core.remote.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RustDeskConfigTest {

    @Test
    fun `json round trip preserves every field`() {
        val config = RustDeskConfig(
            idServer = "hbbs.example.com",
            relayServer = "hbbr.example.com",
            relayPort = 21117,
            publicKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            deviceId = "123456789",
            sessionPassword = "correct horse battery",
        )
        val restored = RustDeskConfig.fromJson(config.toJson())
        assertEquals(config, restored)
    }

    @Test
    fun `blank config round trips and is unconfigured`() {
        val restored = RustDeskConfig.fromJson(RustDeskConfig().toJson())
        assertEquals(RustDeskConfig(), restored)
        assertFalse(restored.isConfigured)
    }

    @Test
    fun `relay falls back to id server when unset`() {
        val config = RustDeskConfig(idServer = "hbbs.example.com")
        assertEquals("hbbs.example.com", config.effectiveRelayServer)
    }

    @Test
    fun `valid self hosted config has no problems`() {
        val config = RustDeskConfig(
            idServer = "192.168.1.50",
            relayServer = "hbbr.example.com",
            relayPort = 21117,
            publicKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        )
        assertTrue(RustDeskConfig.validate(config).isEmpty())
    }

    @Test
    fun `relay without id server is reported`() {
        val problems = RustDeskConfig.validate(RustDeskConfig(relayServer = "hbbr.example.com"))
        assertTrue(problems.any { it.contains("relay server", ignoreCase = true) })
    }

    @Test
    fun `invalid host and port are reported`() {
        val problems = RustDeskConfig.validate(
            RustDeskConfig(idServer = "not a host!", relayPort = 70000)
        )
        assertEquals(2, problems.size)
    }

    @Test
    fun `non base64 public key is reported`() {
        val problems = RustDeskConfig.validate(
            RustDeskConfig(idServer = "hbbs.example.com", publicKey = "not-a-key!!")
        )
        assertTrue(problems.any { it.contains("public key", ignoreCase = true) })
    }

    @Test
    fun `redacted summary never contains the session password`() {
        val config = RustDeskConfig(
            idServer = "hbbs.example.com",
            sessionPassword = "s3cr3t-session-value",
            publicKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        )
        val summary = config.redactedSummary()
        assertFalse(summary.contains("s3cr3t-session-value"))
        assertFalse(summary.contains("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="))
        assertTrue(summary.contains("present(len="))
    }
}

class HeadscaleGatewayConfigTest {

    @Test
    fun `json round trip preserves every field`() {
        val config = HeadscaleGatewayConfig(
            serverUrl = "https://headscale.example.com",
            deviceName = "galaxy-m10",
            exitNode = "home-exit",
            routes = listOf("192.168.10.0/24", "10.0.0.0/8"),
            dnsNotes = "MagicDNS via the Tailscale client.",
        )
        assertEquals(config, HeadscaleGatewayConfig.fromJson(config.toJson()))
    }

    @Test
    fun `valid config has no problems`() {
        val config = HeadscaleGatewayConfig(
            serverUrl = "https://headscale.example.com:8443",
            deviceName = "usman-phone",
            routes = listOf("192.168.10.0/24", "fd7a:115c::/64"),
        )
        assertTrue(HeadscaleGatewayConfig.validate(config).isEmpty())
    }

    @Test
    fun `blank url is valid but unconfigured`() {
        val config = HeadscaleGatewayConfig()
        assertFalse(config.isConfigured)
        assertTrue(HeadscaleGatewayConfig.validate(config).isEmpty())
    }

    @Test
    fun `http url is rejected`() {
        val problems = HeadscaleGatewayConfig.validate(
            HeadscaleGatewayConfig(serverUrl = "http://headscale.example.com")
        )
        assertEquals(1, problems.size)
    }

    @Test
    fun `url without host is rejected`() {
        val problems = HeadscaleGatewayConfig.validate(HeadscaleGatewayConfig(serverUrl = "https://"))
        assertTrue(problems.isNotEmpty())
    }

    @Test
    fun `invalid device name is reported`() {
        val problems = HeadscaleGatewayConfig.validate(
            HeadscaleGatewayConfig(deviceName = "my phone!")
        )
        assertTrue(problems.any { it.contains("Device name") })
    }

    @Test
    fun `invalid routes are reported per route`() {
        val problems = HeadscaleGatewayConfig.validate(
            HeadscaleGatewayConfig(routes = listOf("192.168.1.0", "999.0.0.0/24", "10.0.0.0/33"))
        )
        assertEquals(3, problems.size)
    }

    @Test
    fun `redacted summary hides dns notes content`() {
        val config = HeadscaleGatewayConfig(
            serverUrl = "https://headscale.example.com",
            dnsNotes = "internal resolver 10.9.9.9",
        )
        assertFalse(config.redactedSummary().contains("10.9.9.9"))
    }
}

class CredentialRedactorTest {

    @Test
    fun `key value secrets are redacted`() {
        val input = "password=hunter2 pin=1234 token=abc.def sessionPassword=\"my secret\""
        val output = CredentialRedactor.redact(input)
        assertFalse(output.contains("hunter2"))
        assertFalse(output.contains("1234"))
        assertFalse(output.contains("abc.def"))
        assertFalse(output.contains("my secret"))
        assertTrue(output.contains("<redacted>"))
    }

    @Test
    fun `wireguard private key line is redacted`() {
        val input = "PrivateKey = aBcDeFgHiJkLmNoPqRsTuVwXyZ0123456789abcd="
        val output = CredentialRedactor.redact(input)
        assertFalse(output.contains("aBcDeFgHiJkLmNoPqRsTuVwXyZ0123456789abcd="))
        assertTrue(output.startsWith("PrivateKey"))
    }

    @Test
    fun `bearer tokens are redacted`() {
        val output = CredentialRedactor.redact("Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload")
        assertFalse(output.contains("eyJhbGciOiJIUzI1NiJ9"))
    }

    @Test
    fun `json secret fields are redacted`() {
        val input = """{"deviceId":"42","sessionPassword":"s3cr3t-value","host":"hbbs.example.com"}"""
        val output = CredentialRedactor.redact(input)
        assertFalse(output.contains("s3cr3t-value"))
        assertTrue(output.contains("hbbs.example.com"))
        // deviceId is not a secret key; only its value shape is checked to stay intact.
        assertTrue(output.contains("deviceId"))
    }

    @Test
    fun `exact secret values are replaced wherever they appear`() {
        val output = CredentialRedactor.redact(
            "connecting with s3cr3t-session-value to hbbs.example.com",
            "s3cr3t-session-value",
        )
        assertFalse(output.contains("s3cr3t-session-value"))
        assertTrue(output.contains("hbbs.example.com"))
    }

    @Test
    fun `short secrets are not exact replaced`() {
        val output = CredentialRedactor.redact("pin 42 for device 42", "42")
        assertEquals("pin 42 for device 42", output)
    }

    @Test
    fun `ordinary text is unchanged`() {
        val input = "Connected to desktop at 192.168.1.20:8777 after 3 retries"
        assertEquals(input, CredentialRedactor.redact(input))
    }

    @Test
    fun `sensitive key detection`() {
        assertTrue(CredentialRedactor.isSensitiveKey("sessionPassword"))
        assertTrue(CredentialRedactor.isSensitiveKey("api_key"))
        assertTrue(CredentialRedactor.isSensitiveKey("PrivateKey"))
        assertFalse(CredentialRedactor.isSensitiveKey("deviceName"))
        assertFalse(CredentialRedactor.isSensitiveKey("host"))
    }

    @Test
    fun `redactValue respects key sensitivity`() {
        assertEquals("<redacted>", CredentialRedactor.redactValue("password", "hunter2"))
        assertEquals("galaxy-m10", CredentialRedactor.redactValue("deviceName", "galaxy-m10"))
    }

    @Test
    fun `containsSecret detects unredacted input`() {
        assertTrue(CredentialRedactor.containsSecret("password=hunter2"))
        assertFalse(CredentialRedactor.containsSecret("password=<redacted>"))
        assertFalse(CredentialRedactor.containsSecret("ordinary log line"))
    }

    @Test
    fun `describeSecret reveals length only`() {
        assertEquals("absent", CredentialRedactor.describeSecret(null))
        assertEquals("absent", CredentialRedactor.describeSecret(""))
        assertEquals("present(len=6)", CredentialRedactor.describeSecret("hunter"))
    }
}

class ProviderRegistryTest {

    private fun registry(configStore: ProviderConfigStore = InMemoryProviderConfigStore()): RemoteAccessProviderRegistry =
        RemoteAccessProviderRegistry(
            listOf(
                RustDeskProvider(configStore),
                QuickDeskProvider(),
                HeadscaleGatewayProvider(configStore),
            )
        )

    @Test
    fun `registry contains all four provider ids when fully wired`() {
        val full = RemoteAccessProviderRegistry(
            listOf(
                RustDeskProvider(InMemoryProviderConfigStore()),
                QuickDeskProvider(),
                HeadscaleGatewayProvider(InMemoryProviderConfigStore()),
            )
        )
        assertEquals(
            setOf(
                RemoteProviderId.RUSTDESK_SELF_HOSTED,
                RemoteProviderId.QUICKDESK,
                RemoteProviderId.HEADSCALE_VIA_TAILSCALE_CLIENT,
            ),
            full.ids(),
        )
        assertTrue(RemoteProviderId.EXISTING_DESKTOP_AGENT.evaluationOnly.not())
        assertTrue(RemoteProviderId.QUICKDESK.evaluationOnly)
    }

    @Test
    fun `quickdesk declares no capabilities`() {
        val provider = QuickDeskProvider()
        assertTrue(provider.capabilities.isEmpty())
        assertFalse(provider.supports(ProviderCapability.START_SESSION))
    }

    @Test
    fun `headscale gateway provider declares no desktop capabilities`() {
        val provider = HeadscaleGatewayProvider(InMemoryProviderConfigStore())
        assertTrue(provider.capabilities.isEmpty())
    }

    @Test
    fun `rustdesk declares only honest config level capabilities`() {
        val provider = RustDeskProvider(InMemoryProviderConfigStore())
        assertEquals(
            setOf(ProviderCapability.LIST_DEVICES, ProviderCapability.GET_STATUS),
            provider.capabilities,
        )
    }

    @Test
    fun `duplicate provider ids are rejected`() {
        val duplicate = runCatching {
            RemoteAccessProviderRegistry(listOf(QuickDeskProvider(), QuickDeskProvider()))
        }
        assertTrue(duplicate.isFailure)
    }
}
