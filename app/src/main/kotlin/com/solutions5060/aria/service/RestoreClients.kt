package com.solutions5060.aria.service

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CreateRestoreCredentialRequest
import androidx.credentials.CreateRestoreCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetRestoreCredentialOption
import androidx.credentials.RestoreCredential
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.restorecredential.E2eeUnavailableException
import com.solutions5060.aria.provisioning.DEFAULT_API_URL
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class PlayRestoreKeys(private val context: Context) : RestoreKeys {
    private val manager by lazy { CredentialManager.create(context) }

    override suspend fun create(options: JSONObject): CreatedKey {
        val request = options.toString()
        suspend fun issue(cloud: Boolean): CreatedKey {
            val response = manager.createCredential(context, CreateRestoreCredentialRequest(request, cloud))
                as CreateRestoreCredentialResponse
            return CreatedKey(JSONObject(response.responseJson), cloud)
        }
        return try {
            issue(true)
        } catch (_: E2eeUnavailableException) {
            // With no encrypted Google backup, only an Android device-to-device transfer can carry it.
            issue(false)
        }
    }

    override suspend fun sign(options: JSONObject): JSONObject {
        val request = GetCredentialRequest(listOf(GetRestoreCredentialOption(options.toString())))
        val response = try {
            manager.getCredential(context, request).credential as RestoreCredential
        } catch (_: NoCredentialException) {
            // A first installation usually has no key. Never request another
            // credential type or show a Google sign-in sheet for this case.
            throw MissingRestoreKey()
        }
        return JSONObject(response.authenticationResponseJson)
    }

    override suspend fun clear(): Boolean {
        suspend fun clear(request: ClearCredentialStateRequest) = try {
            manager.clearCredentialState(request)
            true
        } catch (_: ClearCredentialException) {
            false
        }
        val session = clear(ClearCredentialStateRequest())
        val restore = clear(ClearCredentialStateRequest(ClearCredentialStateRequest.TYPE_CLEAR_RESTORE_CREDENTIAL))
        return session && restore
    }
}

/**
 * This credential is issued by exactly one RP. Never follow redirects, forward a
 * token to another PBX, or put response bodies in errors, diagnostics or logs.
 */
internal object CloudRestoreServer : RestoreServer {
    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(6, TimeUnit.SECONDS)
        .build()

    override suspend fun manage(primary: String, jwt: String, body: JSONObject): JSONObject {
        require(lineUUID(primary) == primary && jwt.isNotEmpty())
        return post("devices/$primary/android-restore", body, jwt)
    }

    override suspend fun restore(body: JSONObject) = post("auth/android-restore", body, null)

    private suspend fun post(path: String, body: JSONObject, jwt: String?): JSONObject =
        suspendCancellableCoroutine { continuation ->
            val request = Request.Builder()
                .url("$DEFAULT_API_URL/api/v1/$path")
                .header("Cache-Control", "no-store")
                .apply { if (jwt != null) header("Authorization", "Bearer $jwt") }
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWith(Result.failure(IOException("Restore service unavailable")))
                }
                override fun onResponse(call: Call, response: Response) {
                    val answer = runCatching {
                        response.use {
                            if (!it.isSuccessful) throw RestoreRefused(it.code)
                            val source = it.body.source()
                            if (source.request(256L * 1024)) throw IOException("Restore response too large")
                            try {
                                JSONObject(source.readUtf8())
                            } catch (_: Exception) {
                                throw IOException("Invalid restore response")
                            }
                        }
                    }
                    continuation.resumeWith(answer)
                }
            })
        }
}

internal class MissingRestoreKey : IOException("No Android transfer key")
internal class RestoreRefused(val status: Int) : IOException("Restore service HTTP $status")
