package com.opendroid.ai.core.remote.provider

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URI

/**
 * Headscale gateway configuration for the HEADSCALE_VIA_TAILSCALE_CLIENT decision.
 *
 * The external Tailscale Android app owns the VPN slot and performs the actual connection to
 * a self-hosted Headscale server. This app only stores the owner's intended configuration,
 * validates it, and surfaces guidance (server URL, device name, exit-node choice, DNS notes).
 * It never embeds a VPN, never terminates another VPN app, and never claims an app link
 * completes authentication or registration.
 */
@Serializable
data class HeadscaleGatewayConfig(
    /** Headscale server URL, e.g. https://headscale.example.com. Blank = not configured. */
    val serverUrl: String = "",
    /** Name this phone registers under on the Headscale server. */
    val deviceName: String = "",
    /** Preferred exit-node name or tailnet IP, once the owner picks one. Blank = none chosen. */
    val exitNode: String = "",
    /** Routes the owner intends to advertise/accept, in CIDR form. Stored as guidance only. */
    val routes: List<String> = emptyList(),
    /** DNS notes shown to the owner (Headscale serves MagicDNS through the Tailscale client). */
    val dnsNotes: String = "",
) {
    val isConfigured: Boolean get() = serverUrl.isNotBlank()

    fun redactedSummary(): String = "HeadscaleGatewayConfig(serverUrl=$serverUrl, deviceName=$deviceName, " +
        "exitNode=$exitNode, routes=${routes.size}, dnsNotes=${CredentialRedactor.describeSecret(dnsNotes)})"

    fun toJson(): String = JSON.encodeToString(this)

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        fun fromJson(text: String): HeadscaleGatewayConfig = JSON.decodeFromString(text)

        /**
         * Validate [config], returning every problem found (empty list = valid).
         * A blank server URL is valid-but-unconfigured; a non-blank one must be an
         * https URL with a host, because the Tailscale client cannot use plain http
         * Headscale endpoints for registration in this setup.
         */
        fun validate(config: HeadscaleGatewayConfig): List<String> {
            val problems = mutableListOf<String>()
            if (config.serverUrl.isNotBlank() && !isValidServerUrl(config.serverUrl)) {
                problems += "Server URL '${config.serverUrl}' must be an https URL with a host, " +
                    "for example https://headscale.example.com."
            }
            if (config.deviceName.isNotBlank() && !isValidDeviceName(config.deviceName)) {
                problems += "Device name '${config.deviceName}' may contain only letters, digits, " +
                    "hyphens, underscores and dots (1-63 characters)."
            }
            for (route in config.routes) {
                if (!isCidrLike(route)) {
                    problems += "Route '$route' is not a CIDR range such as 192.168.10.0/24."
                }
            }
            return problems
        }

        fun isValidServerUrl(url: String): Boolean {
            val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
            if (!uri.scheme.equals("https", ignoreCase = true)) return false
            val host = uri.host ?: return false
            return host.isNotBlank() && RustDeskConfig.isValidHost(host)
        }

        fun isValidDeviceName(name: String): Boolean {
            val value = name.trim()
            if (value.length !in 1..63) return false
            return value.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' }
        }

        /** Accepts IPv4/IPv6 CIDR notation with a sane prefix length. */
        fun isCidrLike(route: String): Boolean {
            val parts = route.trim().split('/')
            if (parts.size != 2) return false
            val prefix = parts[1].toIntOrNull() ?: return false
            val address = parts[0]
            val isIpv4 = address.split('.').size == 4 &&
                address.split('.').all { it.toIntOrNull()?.let { n -> n in 0..255 } == true }
            val isIpv6 = address.contains(':') && address.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }
            return when {
                isIpv4 -> prefix in 0..32
                isIpv6 -> prefix in 0..128
                else -> false
            }
        }
    }
}
