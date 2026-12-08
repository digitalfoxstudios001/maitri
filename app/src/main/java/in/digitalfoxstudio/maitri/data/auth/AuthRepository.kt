package `in`.digitalfoxstudio.maitri.data.auth

import `in`.digitalfoxstudio.maitri.BuildConfig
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

class AuthRepository(
    private val client: OkHttpClient = OkHttpClient()
) {
    private val jsonType = "application/json".toMediaType()

    suspend fun sendEmailOtp(email: String) = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("email", email.trim())
            .put("create_user", true)
        execute("/auth/v1/otp", payload)
    }

    suspend fun verifyEmailOtp(email: String, token: String): AuthSession =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("email", email.trim())
                .put("token", token.trim())
                .put("type", "email")
            val result = execute("/auth/v1/verify", payload)
            val user = result.optJSONObject("user")
                ?: throw IOException("The server did not return a user account.")
            val access = result.optString("access_token")
            val refresh = result.optString("refresh_token")
            if (access.isBlank() || refresh.isBlank()) {
                throw IOException("Verification succeeded but no sign-in session was returned.")
            }
            AuthSession(
                accessToken = access,
                refreshToken = refresh,
                email = user.optString("email", email),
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
                    .ifBlank { "Authentication failed (HTTP ${response.code}). Please check the code and try again." }
                throw IOException(message)
            }
            return json ?: throw IOException("The server returned an invalid response.")
        }
    }
}
