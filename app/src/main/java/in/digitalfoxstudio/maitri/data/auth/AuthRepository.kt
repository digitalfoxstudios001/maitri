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
            .put("email", email)
            .put("create_user", true)
        execute("/auth/v1/otp", payload) 
    }

    suspend fun verifyEmailOtp(email: String, code: String): AuthSession =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("type", "email")
                .put("email", email)
                .put("token", code)
            val response = execute("/auth/v1/verify", payload)
            val user = response.optJSONObject("user")
            AuthSession(
                accessToken = response.optString("access_token"),
                refreshToken = response.optString("refresh_token"),
                email = user?.optString("email").orEmpty().ifBlank { email },
                userId = user?.optString("id").orEmpty()
            ).also {
                if (it.accessToken.isBlank() || it.refreshToken.isBlank()) {
                    throw IOException("The verification response was incomplete. Please try again.")
                }
            }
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
                    .ifBlank { "Authentication failed (HTTP ${response.code}). Please try again." }
                throw IOException(message)
            }
            return json ?: throw IOException("The server returned an invalid response.")
        }
    }
}
