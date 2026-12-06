package com.alline.advice

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Everything the app needs from the advice-staff endpoints. See server/src/advicestaff.ts. */
object Network {
    private const val BASE = "https://allinechat.com"

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    private val client = HttpClient(OkHttp) {
        install(ContentNegotiation) { json(json) }
    }

    private suspend fun authed(builder: io.ktor.client.request.HttpRequestBuilder) {
        SessionStore.token?.let { builder.header("Authorization", "Bearer $it") }
    }

    sealed class Result<out T> {
        data class Ok<T>(val value: T) : Result<T>()
        data class Err(val message: String) : Result<Nothing>()
    }

    private suspend fun errorMessage(r: HttpResponse, fallback: String): String = try {
        json.decodeFromString(ErrorResponse.serializer(), r.bodyAsText()).error ?: fallback
    } catch (_: Exception) { fallback }

    suspend fun login(password: String): Result<String> = try {
        val r: HttpResponse = client.post("$BASE/advice/staff/login") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("password", password)
                put("deviceLabel", SessionStore.deviceLabel())
            }.toString())
        }
        when {
            r.status.isSuccess() -> {
                val body = r.body<LoginResponse>()
                if (body.token != null) Result.Ok(body.token) else Result.Err("Login failed.")
            }
            r.status.value == 503 -> Result.Err("Not set up yet — add ADVICE_STAFF_PASSWORD to the server .env.")
            r.status.value == 429 -> Result.Err("Too many attempts. Wait a bit and try again.")
            else -> Result.Err(errorMessage(r, "Incorrect password."))
        }
    } catch (e: Exception) { Result.Err("Can't reach the server.") }

    suspend fun logout() {
        try {
            client.post("$BASE/advice/staff/logout") { authed(this) }
        } catch (_: Exception) { }
    }

    suspend fun threads(type: String?, status: String?, q: String?): Result<ThreadListResponse> = try {
        val qs = buildString {
            val parts = mutableListOf<String>()
            if (!type.isNullOrBlank()) parts += "type=$type"
            if (!status.isNullOrBlank()) parts += "status=$status"
            if (!q.isNullOrBlank()) parts += "q=${java.net.URLEncoder.encode(q, "UTF-8")}"
            if (parts.isNotEmpty()) append("?").append(parts.joinToString("&"))
        }
        val r: HttpResponse = client.get("$BASE/advice/staff/threads$qs") { authed(this) }
        if (r.status.isSuccess()) Result.Ok(r.body()) else Result.Err(errorMessage(r, "Couldn't load the inbox."))
    } catch (e: Exception) { Result.Err("Can't reach the server.") }

    suspend fun thread(id: String): Result<ThreadDetail> = try {
        val r: HttpResponse = client.get("$BASE/advice/staff/threads/$id") { authed(this) }
        if (r.status.isSuccess()) Result.Ok(r.body<ThreadDetailResponse>().thread)
        else Result.Err(errorMessage(r, "Couldn't load this thread."))
    } catch (e: Exception) { Result.Err("Can't reach the server.") }

    suspend fun reply(id: String, text: String): Result<ThreadDetail> = try {
        val r: HttpResponse = client.post("$BASE/advice/staff/threads/$id/reply") {
            authed(this)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("text", text) }.toString())
        }
        if (r.status.isSuccess()) Result.Ok(r.body<ThreadDetailResponse>().thread)
        else Result.Err(errorMessage(r, "Couldn't send that reply."))
    } catch (e: Exception) { Result.Err("Can't reach the server.") }

    suspend fun setStatus(id: String, status: String): Result<ThreadDetail> = try {
        val r: HttpResponse = client.post("$BASE/advice/staff/threads/$id/status") {
            authed(this)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("status", status) }.toString())
        }
        if (r.status.isSuccess()) Result.Ok(r.body<ThreadDetailResponse>().thread)
        else Result.Err(errorMessage(r, "Couldn't change the status."))
    } catch (e: Exception) { Result.Err("Can't reach the server.") }

    suspend fun registerFcmToken(token: String): Boolean = try {
        val r: HttpResponse = client.post("$BASE/advice/staff/fcm-token") {
            authed(this)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("token", token) }.toString())
        }
        r.status.isSuccess()
    } catch (_: Exception) { false }
}
