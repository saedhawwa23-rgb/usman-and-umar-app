package com.opendroid.ai.core.remote.provider

/**
 * Redacts credentials and secrets from text before it reaches logs, audit events, crash
 * reports, or any model-visible output.
 *
 * Two layers:
 *  - key-shaped values (`password=...`, `"pin": "..."`, `Bearer ...`, WireGuard
 *    `PrivateKey = ...`) are replaced by key name, whatever the value;
 *  - exact secret values supplied by the caller are replaced wherever they appear, so a
 *    configured session password can never leak through a formatted message.
 *
 * Non-sensitive text is returned unchanged so misconfigurations stay diagnosable.
 */
object CredentialRedactor {

    const val REDACTED = "<redacted>"

    /** Key names (normalised: lower-case, separators removed) whose values are always secrets. */
    private val SENSITIVE_KEYS = setOf(
        "password", "passwd", "pwd", "pin", "sessionpassword", "devicepassword",
        "secret", "clientsecret", "token", "accesstoken", "refreshtoken", "idtoken",
        "privatekey", "presharedkey", "apikey", "authorization", "cookie",
        "pairingcode", "sessionpin",
    )

    private val KEY_VALUE = Regex(
        // Matches bare keys (password=...) and quoted JSON keys ("sessionPassword":...).
        // The optional quote is part of the match so the value after a quoted key is caught;
        // the replacement re-emits group 1 (the bare key name) followed by =<redacted>.
        """(?i)["']?([A-Za-z0-9_.\-]*?(?:password|passwd|pwd|secret|token|private[_-]?key|preshared[_-]?key|api[_-]?key|authorization|cookie|pairing[_-]?code)[A-Za-z0-9_.\-]*)\s*["']?\s*[:=]\s*("[^"]*"|'[^']*'|[^\s,;\]\}]+)""",
    )

    /**
     * Bare `pin` as a whole key word (for example `pin=1234`). Kept separate from [KEY_VALUE]
     * so ordinary words ending in "pin" (spin, shipping) are never treated as secrets.
     */
    private val BARE_PIN = Regex(
        """(?i)\b(pin)\s*[:=]\s*("[^"]*"|'[^']*'|[^\s,;\]\}]+)""",
    )

    private val BEARER = Regex("""(?i)\bBearer\s+\S+""")

    fun isSensitiveKey(key: String): Boolean {
        val normalised = key.lowercase().replace("_", "").replace("-", "").replace(".", "")
        return normalised in SENSITIVE_KEYS ||
            SENSITIVE_KEYS.any { normalised.endsWith(it) && normalised.length > it.length }
    }

    /** Redacts every secret-shaped value in [text]. Null-safe. */
    fun redact(text: String?): String {
        if (text.isNullOrEmpty()) return text.orEmpty()
        // Bearer first: a key-value pass would otherwise consume only "Bearer" as the value
        // of an Authorization key and leave the token itself behind.
        var result = BEARER.replace(text, "Bearer $REDACTED")
        result = KEY_VALUE.replace(result) { match -> "${match.groupValues[1]}=$REDACTED" }
        result = BARE_PIN.replace(result) { match -> "${match.groupValues[1]}=$REDACTED" }
        return result
    }

    /**
     * Redacts [text] and also replaces each exact secret in [secrets] (values of at least
     * four characters, to avoid mangling ordinary words that happen to be short).
     */
    fun redact(text: String?, vararg secrets: String?): String {
        var result = redact(text)
        for (secret in secrets) {
            if (!secret.isNullOrBlank() && secret.length >= 4) {
                result = result.replace(secret, REDACTED)
            }
        }
        return result
    }

    /** Redacts a single key/value pair for structured logging. */
    fun redactValue(key: String, value: String?): String =
        if (isSensitiveKey(key)) REDACTED else redact(value)

    /** True when [text] still contains a secret-shaped value after redaction should have run. */
    fun containsSecret(text: String?): Boolean {
        if (text.isNullOrEmpty()) return false
        // The redacted placeholder itself is not a secret.
        if (text.replace(REDACTED, "").let { KEY_VALUE.containsMatchIn(it) || BARE_PIN.containsMatchIn(it) }) return true
        if (BEARER.containsMatchIn(text)) return true
        return false
    }

    /**
     * A short, log-safe identifier for a secret-bearing value: its length only.
     * Useful in audit events that must prove a credential existed without revealing it.
     */
    fun describeSecret(value: String?): String =
        if (value.isNullOrEmpty()) "absent" else "present(len=${value.length})"
}
