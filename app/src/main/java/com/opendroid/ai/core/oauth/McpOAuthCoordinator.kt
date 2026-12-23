package com.opendroid.ai.core.oauth

import android.content.Context
import android.content.Intent
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import com.google.gson.JsonParser
import com.opendroid.ai.core.service.McpConfigStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** Owns the native-app OAuth 2.0 authorization-code + PKCE transaction. */
@Singleton
class McpOAuthCoordinator @Inject constructor(
    private val tokenVault: OAuthTokenVault,
    private val configStore: McpConfigStore,
    private val httpClient: OkHttpClient,
) {
    private val authorizationClient = OAuthAuthorizationClient()
    private val pending = mutableMapOf<String, PendingAttempt>()

    suspend fun start(context: Context, endpoint: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val provider = discoverProvider(endpoint)
            val transaction = authorizationClient.begin(provider)
            synchronized(pending) { pending[transaction.state] = PendingAttempt(provider, transaction, endpoint) }
            val intent = CustomTabsIntent.Builder().build()
            withContext(Dispatchers.Main) {
                intent.launchUrl(context, authorizationClient.authorizationUrl(provider, transaction).toUri())
            }
        }
    }

    /** Called by MainActivity when the app-link intent carries the registered callback URI. */
    suspend fun handleRedirect(intent: Intent): Result<Unit> = withContext(Dispatchers.IO) {
        val uri = intent.data ?: return@withContext Result.failure(IllegalArgumentException("OAuth redirect is missing"))
        val state = uri.getQueryParameter("state")
            ?: return@withContext Result.failure(IllegalArgumentException("OAuth redirect is missing state"))
        val attempt = synchronized(pending) { pending.remove(state) }
            ?: return@withContext Result.failure(IllegalArgumentException("OAuth session is unknown or expired"))
        val parsed = authorizationClient.parseRedirect(attempt.transaction, uri.toString())
        val code = when (parsed) {
            is OAuthResult.Success -> parsed.tokens.scope
            is OAuthResult.Failure -> return@withContext Result.failure(IllegalArgumentException(parsed.error.toString()))
        } ?: return@withContext Result.failure(IllegalArgumentException("OAuth redirect is missing authorization code"))
        val request = Request.Builder()
            .url(attempt.provider.tokenEndpoint)
            .header("Accept", "application/json")
            .post(authorizationClient.tokenExchangeForm(attempt.provider, attempt.transaction, code)
                .toRequestBody("application/x-www-form-urlencoded".toMediaType()))
            .build()
        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            val result = OAuthTokenParser.parse(body, response.code, System.currentTimeMillis())
            val tokens = (result as? OAuthResult.Success)?.tokens
                ?: return@withContext Result.failure(IllegalStateException((result as OAuthResult.Failure).error.toString()))
            val providerId = providerIdForEndpoint(attempt.endpoint)
            tokenVault.save(providerId, tokens)
            configStore.upsert(com.opendroid.ai.core.service.McpEndpointConfig(
                name = providerId,
                url = attempt.endpoint,
                enabled = true,
                headers = mapOf("Authorization" to tokens.authorizationHeader()),
            ))
            Result.success(Unit)
        }
    }

    fun bearerForEndpoint(endpoint: String): String? =
        tokenVault.load(providerIdForEndpoint(endpoint))?.takeIf { !it.isExpired(System.currentTimeMillis()) }?.accessToken

    fun providerIdForEndpoint(endpoint: String): String = "mcp_oauth_" + sha256(endpoint).take(32)

    private suspend fun discoverProvider(endpoint: String): OAuthProvider = withContext(Dispatchers.IO) {
        val uri = URI(endpoint)
        require(uri.scheme == "https") { "OAuth MCP endpoints must use HTTPS" }
        val base = "${uri.scheme}://${uri.authority}"
        val request = Request.Builder().url("$base/.well-known/oauth-authorization-server").get().build()
        httpClient.newCall(request).execute().use { response ->
            require(response.isSuccessful) { "OAuth metadata discovery failed (HTTP ${response.code})" }
            val json = JsonParser.parseString(response.body?.string().orEmpty()).asJsonObject
            OAuthProvider(
                id = providerIdForEndpoint(endpoint),
                displayName = "MCP server",
                authorizationEndpoint = json.get("authorization_endpoint")?.asString
                    ?: error("OAuth metadata has no authorization_endpoint"),
                tokenEndpoint = json.get("token_endpoint")?.asString
                    ?: error("OAuth metadata has no token_endpoint"),
                redirectUri = REDIRECT_URI,
                clientId = json.get("client_id")?.asString ?: CLIENT_ID,
                scopes = json.get("scopes_supported")?.asJsonArray?.map { it.asString }?.ifEmpty { listOf("openid") }
                    ?: listOf("openid"),
                resource = endpoint,
            )
        }
    }

    private data class PendingAttempt(val provider: OAuthProvider, val transaction: PkceTransaction, val endpoint: String)

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        const val REDIRECT_URI = "com.opendroid.ai://oauth/callback"
        const val CLIENT_ID = "com.usmanandumar.app"
    }
}
