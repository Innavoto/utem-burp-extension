/*
 * UtemClient — async OkHttp wrapper around utem-websecurity REST.
 *
 * Design notes:
 *   * Every public method is a `suspend fun` — we never block Burp's
 *     Swing EDT. Callers dispatch to `Dispatchers.IO` via the helper.
 *   * Retries: 5xx + connection failures are retried with exponential
 *     backoff (200ms, 400ms, 800ms; 3 attempts total). 4xx is fatal —
 *     the BE error envelope is surfaced as `UtemApiException`.
 *   * JSON: `ignoreUnknownKeys = true` so a BE schema add-on never
 *     breaks the client mid-engagement.
 *   * Base URL is mutable (re-configured from the Settings tab); we
 *     normalise trailing slashes so both `https://utem.innavoto.com`
 *     and `https://utem.innavoto.com/` work.
 */
package com.innavoto.utem.burp.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Surfaced when the BE returns 4xx. Carries the error_code so callers
 * can branch on `unauthorized`, `engagement_inactive`, etc. */
class UtemApiException(
    val statusCode: Int,
    val errorCode: String?,
    message: String,
) : IOException(message)

class UtemClient(
    /** Mutable so the Settings tab can swap the base URL at runtime. */
    @Volatile var baseUrl: String,
    tokenProvider: () -> String?,
    tenantProvider: () -> String? = { null },
    httpClient: OkHttpClient? = null,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val client: OkHttpClient = httpClient ?: OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .addInterceptor(AuthInterceptor(tokenProvider, tenantProvider))
        .build()

    private val jsonMedia = "application/json".toMediaType()

    // --- public surface -----------------------------------------------------

    /** GET /v1/engagements?status=active — populates the engagement picker. */
    suspend fun listEngagements(): List<Engagement> = withContext(Dispatchers.IO) {
        val url = url("v1/engagements").newBuilder()
            .addQueryParameter("status", "active")
            .addQueryParameter("page_size", "200")
            .build()
        val req = Request.Builder().url(url).get().build()
        val body = execute(req)
        runCatching {
            json.decodeFromString<EngagementsList>(body).items
        }.getOrElse {
            // Some early BE deployments returned a bare list rather than
            // a paginated envelope; tolerate that for forward-compat.
            json.decodeFromString<List<Engagement>>(body)
        }
    }

    /**
     * GET /v1/findings — the operator's open queue, filtered server-side
     * to the current engagement when one is set. Pull direction.
     */
    suspend fun listOpenFindings(
        engagementId: String? = null,
        page: Int = 1,
        pageSize: Int = 100,
    ): FindingsList = withContext(Dispatchers.IO) {
        val builder = url("v1/findings").newBuilder()
            .addQueryParameter("status", "open")
            .addQueryParameter("page", page.toString())
            .addQueryParameter("page_size", pageSize.toString())
        engagementId?.takeIf { it.isNotBlank() }
            ?.let { builder.addQueryParameter("engagement_id", it) }
        val req = Request.Builder().url(builder.build()).get().build()
        json.decodeFromString(execute(req))
    }

    /** POST /v1/findings/import — push direction (Burp issue → UTEM). */
    suspend fun importFinding(body: ImportRequest): ImportResponse = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(url("v1/findings/import"))
            .post(json.encodeToString(body).toRequestBody(jsonMedia))
            .build()
        json.decodeFromString(execute(req))
    }

    /** GET /healthz — used by the Settings "Test connection" button. */
    suspend fun healthCheck(): Boolean = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url("healthz")).get().build()
        try {
            executeRaw(req).use { it.isSuccessful }
        } catch (_: IOException) {
            false
        }
    }

    // --- internals ----------------------------------------------------------

    private fun url(path: String): okhttp3.HttpUrl {
        val base = baseUrl.trimEnd('/')
        return "$base/${path.trimStart('/')}".toHttpUrl()
    }

    /**
     * Run an HTTP call with retry-on-5xx (3 attempts, 200/400/800 ms
     * exponential backoff). 4xx never retries — those are operator
     * errors (bad PAT, missing engagement, etc.) and burning quota
     * doesn't help.
     */
    private suspend fun execute(req: Request): String {
        val maxAttempts = 3
        var lastError: IOException? = null
        repeat(maxAttempts) { attempt ->
            try {
                executeRaw(req).use { resp ->
                    val payload = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) return payload
                    if (resp.code in 500..599 && attempt < maxAttempts - 1) {
                        lastError = IOException("HTTP ${resp.code}: $payload")
                    } else {
                        throw decodeError(resp.code, payload)
                    }
                }
            } catch (io: IOException) {
                if (io is UtemApiException) throw io
                lastError = io
                if (attempt == maxAttempts - 1) throw io
            }
            // Exponential backoff between retries.
            delay(200L shl attempt)
        }
        throw lastError ?: IOException("UTEM request failed after $maxAttempts attempts")
    }

    private suspend fun executeRaw(req: Request): Response = suspendCancellableCoroutine { cont ->
        val call = client.newCall(req)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) cont.resume(response)
                else response.close()
            }
        })
    }

    private fun decodeError(status: Int, body: String): UtemApiException {
        val envelope = runCatching {
            json.decodeFromString<ErrorEnvelope>(body)
        }.getOrNull()
        val detail = envelope?.detail?.toString() ?: body.take(500)
        return UtemApiException(
            statusCode = status,
            errorCode = envelope?.errorCode,
            message = "UTEM HTTP $status: $detail",
        )
    }
}
