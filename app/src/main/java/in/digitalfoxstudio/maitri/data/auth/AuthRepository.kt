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

data class AuthSession(
    val accessToken: String,
    val refreshToken: String,
    val email: String,
    val userId: String
)

class AuthRepository(private val client: OkHttpClient = OkHttpClient()) {
    private val jsonType = "application/json".toMediaType()

    suspend fun signUp(identifier: String, password: String, usePhone: Boolean): AuthSession =
        withContext(Dispatchers.IO) {
            validate(identifier, password, usePhone)
            val payload = JSONObject()
                .put(if (usePhone) "phone" else "email", identifier.trim())
                .put("password", password)
            val result = execute("/auth/v1/signup", payload)
            sessionFrom(result, identifier.trim())
        }

    suspend fun signIn(identifier: String, password: String, usePhone: Boolean): AuthSession =
        withContext(Dispatchers.IO) {
            validate(identifier, password, usePhone)
            val payload = JSONObject()
                .put(if (usePhone) "phone" else "email", identifier.trim())
                .put("password", password)
            val result = execute("/auth/v1/token?grant_type=password", payload)
            sessionFrom(result, identifier.trim())
        }

    private fun validate(identifier: String, password: String, usePhone: Boolean) {
        val clean = identifier.trim()
        if (usePhone && !clean.matches(Regex("^\\+[1-9][0-9]{7,14}$"))) {
            throw IOException("Enter mobile number with country code, e.g. +919876543210.")
        }
        if (!usePhone && (!clean.contains("@") || !clean.substringAfter("@").contains("."))) {
            throw IOException("Enter a valid email address.")
        }
        if (password.length < 8) throw IOException("Password must contain at least 8 characters.")
    }

    private fun sessionFrom(result: JSONObject, identifier: String): AuthSession {
        val user = result.optJSONObject("user")
            ?: throw IOException("No account details were returned. Check Supabase Auth settings.")
        val access = result.optString("access_token")
        val refresh = result.optString("refresh_token")
        if (access.isBlank() || refresh.isBlank()) {
            throw IOException("Account created, but sign-in requires confirmation. Disable email and phone confirmations in Supabase Auth settings to use password-only login.")
        }
        return AuthSession(
            accessToken = access,
            refreshToken = refresh,
            email = user.optString("email").ifBlank { user.optString("phone", identifier) },
            userId = user.optString("id")
        )
    }

    private fun execute(path: String, payload: JSONObject): JSONObject {
        val request = Request.Builder()
            .url(BuildConfig.SUPABASE_URL + path)
            .addHeader("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonType))
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(body) }.getOrNull()
            if (!response.isSuccessful) {
                val message = json?.optString("msg").orEmpty()
                    .ifBlank { json?.optString("message").orEmpty() }
                    .ifBlank { json?.optString("error_description").orEmpty() }
                    .ifBlank { json?.optString("error").orEmpty() }
                    .ifBlank { "Authentication failed. Please check your details and try again." }
                throw IOException(message)
            }
            return json ?: throw IOException("Invalid server response.")
        }
    }
}
