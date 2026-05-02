/*
 * Bearer-token + tenant-header interceptor.
 *
 * The PAT is sourced from settings (Burp Persistence) at every request;
 * we deliberately don't capture it in a closure so a token rotation in
 * the Settings tab takes effect on the next request without an extension
 * reload.
 */
package com.innavoto.utem.burp.api

import okhttp3.Interceptor
import okhttp3.Response

/**
 * @param tokenProvider returns the current PAT, or `null` if the
 *   operator hasn't configured one yet (we still send the request —
 *   the BE will 401 and the UI surfaces a "configure your token"
 *   banner).
 * @param tenantProvider optional X-Tenant-Id header value. UTEM's
 *   findings router falls back to DEFAULT_TENANT_ID when the header
 *   is absent, so this stays optional.
 */
class AuthInterceptor(
    private val tokenProvider: () -> String?,
    private val tenantProvider: () -> String? = { null },
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val builder = chain.request().newBuilder()
            .header("User-Agent", "utem-burp-extension/0.1.0")
            .header("Accept", "application/json")

        tokenProvider()?.takeIf { it.isNotBlank() }?.let { token ->
            builder.header("Authorization", "Bearer $token")
        }
        tenantProvider()?.takeIf { it.isNotBlank() }?.let { tenant ->
            builder.header("X-Tenant-Id", tenant)
        }
        // Tag every call with the operator's identity so audit logs can
        // attribute. The BE's _resolve_actor reads X-Operator first.
        builder.header("X-Operator", "burp-extension")

        return chain.proceed(builder.build())
    }
}
