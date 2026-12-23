package com.opendroid.ai.core.remote.provider

import com.opendroid.ai.core.security.FakeSecretBytesStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The provider config store persists through the Keystore-backed [com.opendroid.ai.core.security.SecretBytesStore]
 * boundary. These tests pin: round-trip through a fresh store instance (process restart),
 * fail-closed reads when the underlying record is unreadable, and clearAll forgetting both
 * configs.
 */
class ProviderConfigStoreTest {

    @Test
    fun `rustdesk config survives a fresh store instance`() {
        val secrets = FakeSecretBytesStore()
        val config = RustDeskConfig(
            idServer = "hbbs.example.com",
            relayServer = "hbbr.example.com",
            relayPort = 21118,
            publicKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            deviceId = "987654321",
            sessionPassword = "s3cr3t-session-value",
        )
        SecureProviderConfigStore(secrets).saveRustDesk(config)

        val restored = SecureProviderConfigStore(secrets).loadRustDesk()
        assertEquals(config, restored)
    }

    @Test
    fun `headscale config survives a fresh store instance`() {
        val secrets = FakeSecretBytesStore()
        val config = HeadscaleGatewayConfig(
            serverUrl = "https://headscale.example.com",
            deviceName = "galaxy-m10",
            exitNode = "home-exit",
            routes = listOf("192.168.10.0/24"),
            dnsNotes = "MagicDNS on.",
        )
        SecureProviderConfigStore(secrets).saveHeadscale(config)

        assertEquals(config, SecureProviderConfigStore(secrets).loadHeadscale())
    }

    @Test
    fun `unreadable rustdesk record reads as absent config`() {
        val secrets = FakeSecretBytesStore()
        SecureProviderConfigStore(secrets).saveRustDesk(RustDeskConfig(idServer = "hbbs.example.com"))
        secrets.setAvailable(false)

        assertEquals(RustDeskConfig(), SecureProviderConfigStore(secrets).loadRustDesk())
    }

    @Test
    fun `corrupt rustdesk record reads as absent config`() {
        val secrets = FakeSecretBytesStore()
        secrets.write(SecureProviderConfigStore.KEY_RUSTDESK, "not json".toByteArray(Charsets.UTF_8))

        assertEquals(RustDeskConfig(), SecureProviderConfigStore(secrets).loadRustDesk())
    }

    @Test
    fun `clearAll forgets both configs`() {
        val secrets = FakeSecretBytesStore()
        val store = SecureProviderConfigStore(secrets)
        store.saveRustDesk(RustDeskConfig(idServer = "hbbs.example.com", deviceId = "1"))
        store.saveHeadscale(HeadscaleGatewayConfig(serverUrl = "https://headscale.example.com"))

        store.clearAll()

        assertEquals(RustDeskConfig(), store.loadRustDesk())
        assertEquals(HeadscaleGatewayConfig(), store.loadHeadscale())
    }

    @Test
    fun `in memory store round trips and clears`() {
        val store = InMemoryProviderConfigStore()
        store.saveRustDesk(RustDeskConfig(idServer = "hbbs.example.com"))
        store.saveHeadscale(HeadscaleGatewayConfig(deviceName = "m10"))
        assertEquals("hbbs.example.com", store.loadRustDesk().idServer)
        assertEquals("m10", store.loadHeadscale().deviceName)

        store.clearAll()
        assertTrue(store.loadRustDesk().idServer.isEmpty())
        assertTrue(store.loadHeadscale().deviceName.isEmpty())
    }

    @Test
    fun `ephemeral vault holds values until cleared`() {
        val vault = EphemeralCredentialVault()
        assertTrue(vault.isEmpty())
        vault.put(EphemeralCredentialVault.KEY_RUSTDESK_SESSION_PASSWORD, "temp-secret")
        assertEquals("temp-secret", vault.get(EphemeralCredentialVault.KEY_RUSTDESK_SESSION_PASSWORD))

        vault.clearAll()
        assertTrue(vault.isEmpty())
        assertEquals(null, vault.get(EphemeralCredentialVault.KEY_RUSTDESK_SESSION_PASSWORD))
    }
}
