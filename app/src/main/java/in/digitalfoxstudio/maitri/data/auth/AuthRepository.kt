package \`in\`.digitalfoxstudio.maitri.data.auth

import \`in\`.digitalfoxstudio.maitri.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

data class AuthSession(val accessToken: String, val refreshToken: String, val email: String, val userId: String)

class AuthRepository(private val client: OkHttpClient = OkHttpClient()) {
    private val jsonType = "application/json".toMediaType()

    suspend fun sendOtp(identifier: String, usePhone: Boolean) = withContext(Dispatchers.IO) {
        val clean = identifier.trim()
        if (usePhone && !clean.matches(Regex("^\\+[1-9][0-9]{7,14}$"))) throw IOException("Enter phone with country code, e.g. +919876543210.")
        if (!usePhone && (!clean.contains("@") || !clean.substringAfter("@").contains("."))) throw IOException("Enter a valid email address.")
        execute("/auth/v1/otp", JSONObject().put(if (usePhone) "phone" else "email", clean).put("create_user", true))
    }

    suspend fun verifyOtp(identifier: String, token: String, usePhone: Boolean): AuthSession = withContext(Dispatchers.IO) {
        val clean = identifier.trim()
        if (!token.trim().matches(Regex("^[0-9]{6}$"))) throw IOException("Enter the 6-digit code.")
        val result = execute("/auth/v1/verify", JSONObject()
            .put(if (usePhone) "phone" else "email", clean)
            .put("token", token.trim())
            .put("type", if (usePhone) "sms" else "email"))
        val user = result.optJSONObject("user") ?: throw IOException("No user account was returned.")
        val access = result.optString("access_token")
        val refresh = result.optString("refresh_token")
        if (access.isBlank() || refresh.isBlank()) throw IOException("No sign-in session was returned.")
        AuthSession(access, refresh, user.optString("email").ifBlank { user.optString("phone", clean) }, user.optString("id"))
    }

    private fun execute(path: String, payload: JSONObject): JSONObject {
        val request = Request.Builder().url(BuildConfig.SUPABASE_URL + path)
            .addHeader("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonType)).build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(body) }.getOrNull()
            if (!response.isSuccessful) {
                val message = json?.optString("msg").orEmpty().ifBlank { json?.optString("message").orEmpty() }
                    .ifBlank { json?.optString("error_description").orEmpty() }.ifBlank { "Authentication failed. Please try again." }
                throw IOException(message)
            }
            return json ?: throw IOException("Invalid server response.")
        }
    }
}
