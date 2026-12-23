package com.opendroid.ai.core.remote.provider

import com.opendroid.ai.core.security.SecretBytesStore

/**
 * Persistence for provider configuration.
 *
 * Storage note (documented replacement): the brief allows an encrypted-preferences store or a
 * documented replacement. This app's secure-storage standard is the Keystore-backed
 * [SecretBytesStore] already used for pairing secrets and reconnect state, with no plaintext
 * fallback. Provider configs — which carry the RustDesk session password — use that same
 * store, so there is exactly one encryption mechanism to audit. A record that cannot be
 * decrypted reads as absent (fail closed), never as plaintext.
 */
interface ProviderConfigStore {
    fun loadRustDesk(): RustDeskConfig
    fun saveRustDesk(config: RustDeskConfig)
    fun loadHeadscale(): HeadscaleGatewayConfig
    fun saveHeadscale(config: HeadscaleGatewayConfig)
    fun clearAll()
}

/** [SecretBytesStore]-backed store. [write] may throw if encryption/storage is unavailable. */
class SecureProviderConfigStore(
    private val secrets: SecretBytesStore,
) : ProviderConfigStore {

    override fun loadRustDesk(): RustDeskConfig {
        val raw = secrets.read(KEY_RUSTDESK) ?: return RustDeskConfig()
        return runCatching { RustDeskConfig.fromJson(String(raw, Charsets.UTF_8)) }
            .getOrDefault(RustDeskConfig())
    }

    override fun saveRustDesk(config: RustDeskConfig) {
        secrets.write(KEY_RUSTDESK, config.toJson().toByteArray(Charsets.UTF_8))
    }

    override fun loadHeadscale(): HeadscaleGatewayConfig {
        val raw = secrets.read(KEY_HEADSCALE) ?: return HeadscaleGatewayConfig()
        return runCatching { HeadscaleGatewayConfig.fromJson(String(raw, Charsets.UTF_8)) }
            .getOrDefault(HeadscaleGatewayConfig())
    }

    override fun saveHeadscale(config: HeadscaleGatewayConfig) {
        secrets.write(KEY_HEADSCALE, config.toJson().toByteArray(Charsets.UTF_8))
    }

    override fun clearAll() {
        runCatching { secrets.remove(KEY_RUSTDESK) }
        runCatching { secrets.remove(KEY_HEADSCALE) }
    }

    companion object {
        const val KEY_RUSTDESK = "provider-rustdesk-config-v1"
        const val KEY_HEADSCALE = "provider-headscale-config-v1"
    }
}

/** In-memory store for tests and previews. Not for production secrets. */
class InMemoryProviderConfigStore : ProviderConfigStore {
    private var rustDesk = RustDeskConfig()
    private var headscale = HeadscaleGatewayConfig()

    @Synchronized override fun loadRustDesk(): RustDeskConfig = rustDesk
    @Synchronized override fun saveRustDesk(config: RustDeskConfig) { rustDesk = config }
    @Synchronized override fun loadHeadscale(): HeadscaleGatewayConfig = headscale
    @Synchronized override fun saveHeadscale(config: HeadscaleGatewayConfig) { headscale = config }
    @Synchronized override fun clearAll() {
        rustDesk = RustDeskConfig()
        headscale = HeadscaleGatewayConfig()
    }
}

/**
 * Ephemeral (in-memory only) credentials for one live session.
 *
 * The Kill Switch clears these immediately. They are never persisted: anything that must
 * survive a restart belongs in [ProviderConfigStore], and anything here exists only so a
 * running session can authenticate without re-reading storage on every action.
 */
class EphemeralCredentialVault {
    private val values = HashMap<String, String>()

    @Synchronized
    fun put(key: String, value: String) {
        values[key] = value
    }

    @Synchronized
    fun get(key: String): String? = values[key]

    @Synchronized
    fun clearAll() {
        values.clear()
    }

    @Synchronized
    fun isEmpty(): Boolean = values.isEmpty()

    companion object {
        const val KEY_RUSTDESK_SESSION_PASSWORD = "rustdesk.sessionPassword"
        const val KEY_DESKTOP_SESSION = "desktop.session"
    }
}
