package com.fieldos.core.network

import com.fieldos.core.auth.AuthService
import io.ktor.client.HttpClient
import io.ktor.http.HttpMethod
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.plugins.sse.sse
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.request
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.io.IOException
import kotlinx.serialization.json.Json

/** Failures from the FieldOS API, mapped from HTTP status. */
sealed class ApiException(message: String) : Exception(message) {
    class Unauthorized : ApiException("401")
    class Forbidden : ApiException("403")
    class NotFound : ApiException("404")
    class Conflict : ApiException("409")
    /** 402: the plan's limit is reached, or the trial is over and the company is read-only. */
    class PaymentRequired(val readOnly: Boolean) : ApiException("402")
    class Server(val status: Int) : ApiException("HTTP $status")
    class Network(cause: Throwable) : ApiException(cause.message ?: "network")
}

/**
 * HTTP client for the FieldOS backend. Attaches the current Firebase ID token and retries once
 * with a forced token refresh on 401 (e.g. right after custom claims changed).
 */
private val Idempotent = setOf(HttpMethod.Get, HttpMethod.Head, HttpMethod.Put, HttpMethod.Delete, HttpMethod.Options)

class ApiClient(baseUrl: String, httpClient: HttpClient, private val auth: AuthService) {

    @PublishedApi
    internal val http = httpClient.config {
        install(ContentNegotiation) { json(ApiJson) }
        install(HttpRequestRetry) {
            // Only requests that are safe to repeat: a POST that timed out on the client may still
            // have been applied by the server (message, transition, fault report) and must not run twice.
            maxRetries = 2
            retryIf { request, response -> request.method in Idempotent && response.status.value >= 500 }
            retryOnExceptionIf { request, _ -> request.method in Idempotent }
            exponentialDelay()
        }
        install(SSE)
        defaultRequest { url(baseUrl.trimEnd('/') + "/") }
        expectSuccess = false
    }

    suspend fun send(block: HttpRequestBuilder.() -> Unit): HttpResponse {
        var response = execute(auth.idToken(), block)
        if (response.status == HttpStatusCode.Unauthorized) {
            response = execute(auth.idToken(forceRefresh = true), block)
        }
        if (!response.status.isSuccess()) {
            throw when (response.status.value) {
                401 -> ApiException.Unauthorized()
                403 -> ApiException.Forbidden()
                404 -> ApiException.NotFound()
                409 -> ApiException.Conflict()
                402 -> ApiException.PaymentRequired(readOnly = "read_only" in response.bodyAsText())
                else -> ApiException.Server(response.status.value)
            }
        }
        return response
    }

    private suspend fun execute(token: String?, block: HttpRequestBuilder.() -> Unit): HttpResponse =
        try {
            http.request {
                contentType(ContentType.Application.Json)
                if (token != null) bearerAuth(token)
                block()
            }
        } catch (e: IOException) {
            throw ApiException.Network(e)
        }

    /**
     * Server-Sent Events stream (e.g. `v1/stream`). Suspends while connected; [onEvent] receives
     * (event name, data). Throws when the connection drops so the caller can reconnect.
     */
    suspend fun events(path: String, onEvent: suspend (String, String) -> Unit) {
        val token = auth.idToken()
        try {
            http.sse(path, request = { if (token != null) bearerAuth(token) }) {
                incoming.collect { e -> onEvent(e.event ?: "message", e.data.orEmpty()) }
            }
        } catch (e: IOException) {
            throw ApiException.Network(e)
        }
    }

    companion object {
        val ApiJson = Json { ignoreUnknownKeys = true; explicitNulls = false }
    }
}
