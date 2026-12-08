package `in`.digitalfoxstudio.maitri.data.auth

import android.net.Uri
import android.util.Base64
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
    private val redirectUrl = "maitri://auth/callback"

    suspend fun sendEmailSignInLink(email: String) = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("email", email)
            .put("create_user", true)
        val encodedRedirect = Uri.encode(redirectUrl)
        execute("/auth/v1/otp?redirect_to=$encodedRedirect", payload)
    }

    fun sessionFromRedirect(uri: Uri?): AuthSession? {
        if (uri == null || uri.scheme != "maitri" || uri.host != "auth") return null

        val fragment = uri.encodedFragment.orEmpty().removePrefix("#")
        val fragmentParams = Uri.parse("https://callback.invalid/?$fragment")
        fun value(key: String): String =
            uri.getQueryParameter(key) ?: fragmentParams.getQueryParameter(key).orEmpty()

        val access = value("access_token")
        val refresh = value("refresh_token")
        if (access.isBlank() || refresh.isBlank()) return null

        val claims = runCatching {
            val payload = access.split(".").getOrNull(1) ?: return@runCatching JSONObject()
            val decoded = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            JSONObject(String(decoded, Charsets.UTF_8))
        }.getOrDefault(JSONObject())

        return AuthSession(
            accessToken = access,
            refreshToken = refresh,
            email = claims.optString("email"),
            userId = claims.optString("sub")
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
                    .ifBlank { "Authentication failed (HTTP ${response.code}). Please try again." }
                throw IOException(message)
            }
            return json ?: throw IOException("The server returned an invalid response.")
        }
    }
}
