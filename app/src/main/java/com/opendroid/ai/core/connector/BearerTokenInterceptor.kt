package com.opendroid.ai.core.connector

import okhttp3.Interceptor
import okhttp3.Response

/** Adds an Authorization header without exposing the token to request callers or logs. */
class BearerTokenInterceptor(
    private val tokenProvider: () -> String?,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val token = tokenProvider()?.trim()
        val request = if (token.isNullOrEmpty()) {
            chain.request()
        } else {
            chain.request().newBuilder()
                .header("Authorization", "Bearer $token")
                .build()
        }
        return chain.proceed(request)
    }
}
