package com.opendroid.ai.core.remote.provider

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Self-hosted RustDesk server configuration.
 *
 * This is configuration only: it records where the owner's ID server and relay server are,
 * and validates the shape. It does not speak the RustDesk protocol. A live session requires
 * the upstream RustDesk Android client (see [RustDeskProvider]), which is BLOCKED in this
 * build; this config is what that client will consume without another storage migration.
 *
 * Serialisation uses kotlinx.serialization (the same pattern as [ReconnectState]) so the
 * type is exercisable on a plain JVM, unlike the Android org.json stubs.
 */
@Serializable
data class RustDeskConfig(
    /** ID server host (hbbs). Blank means the public RustDesk servers are implied. */
    val idServer: String = "",
    /** Relay server host (hbbr). Blank falls back to the ID server host. */
    val relayServer: String = "",
    /** Relay port. RustDesk relays commonly listen on 21117. */
    val relayPort: Int = DEFAULT_RELAY_PORT,
    /** Base64 public key of the self-hosted server pair; blank for public servers. */
    val publicKey: String = "",
    /** This device's RustDesk ID, once registered. Blank until registration. */
    val deviceId: String = "",
    /** Session password for unattended access. Secret: stored encrypted, always redacted. */
    val sessionPassword: String = "",
) {
    /** The relay host a client should use: explicit relay, else the ID server. */
    val effectiveRelayServer: String get() = relayServer.ifBlank { idServer }

    val isConfigured: Boolean get() = idServer.isNotBlank()

    /** Log-safe rendering: the session password and public key never appear. */
    fun redactedSummary(): String = "RustDeskConfig(idServer=$idServer, relayServer=$effectiveRelayServer, " +
        "relayPort=$relayPort, publicKey=${CredentialRedactor.describeSecret(publicKey)}, " +
        "deviceId=$deviceId, sessionPassword=${CredentialRedactor.describeSecret(sessionPassword)})"

    fun toJson(): String = JSON.encodeToString(this)

    companion object {
        const val DEFAULT_RELAY_PORT = 21117
        const val MIN_PORT = 1
        const val MAX_PORT = 65535

        private val JSON = Json { ignoreUnknownKeys = true }

        fun fromJson(text: String): RustDeskConfig = JSON.decodeFromString(text)

        /**
         * Validate [config], returning every problem found (empty list = valid).
         * A config with no ID server is valid (public servers) but relay/public-key
         * settings without an ID server are reported, because they cannot take effect.
         */
        fun validate(config: RustDeskConfig): List<String> {
            val problems = mutableListOf<String>()
            if (config.idServer.isBlank() && config.relayServer.isNotBlank()) {
                problems += "A relay server is set but no ID server is; the relay would be ignored."
            }
            if (config.idServer.isBlank() && config.publicKey.isNotBlank()) {
                problems += "A public key is set but no ID server is; the key would be ignored."
            }
            for ((label, host) in listOf("ID server" to config.idServer, "Relay server" to config.relayServer)) {
                if (host.isNotBlank() && !isValidHost(host)) {
                    problems += "$label '$host' is not a valid host name or IP address."
                }
            }
            if (config.relayPort !in MIN_PORT..MAX_PORT) {
                problems += "Relay port ${config.relayPort} is outside $MIN_PORT..$MAX_PORT."
            }
            if (config.publicKey.isNotBlank() && !isBase64KeyLike(config.publicKey)) {
                problems += "Public key does not look like a base64 key."
            }
            return problems
        }

        fun isValidHost(host: String): Boolean {
            val value = host.trim()
            if (value.isEmpty() || value.length > 253) return false
            if (value.any { it.isWhitespace() || it == '/' || it == ':' }) return false
            // IPv4 literal.
            val ipv4 = value.split('.')
            if (ipv4.size == 4 && ipv4.all { it.toIntOrNull()?.let { n -> n in 0..255 } == true }) return true
            // Host name labels.
            return value.split('.').all { label ->
                label.length in 1..63 && label.first().isLetterOrDigit() && label.last().isLetterOrDigit() &&
                    label.all { it.isLetterOrDigit() || it == '-' }
            }
        }

        /** RustDesk server public keys are base64 (44 chars for a 32-byte key). */
        fun isBase64KeyLike(value: String): Boolean {
            val trimmed = value.trim()
            if (trimmed.length < 20) return false
            return trimmed.all { it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' }
        }
    }
}
