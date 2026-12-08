package `in`.digitalfoxstudio.maitri.data.auth

import `in`.digitalfoxstudio.maitri.BuildConfig
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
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
    val userId: String,
    val fullName: String = "",
    val googlePhotoUrl: String = ""
)

class AuthRepository(
    private val context: Context,
    private val client: OkHttpClient = OkHttpClient()
) {
    private val oauthPrefs = context.getSharedPreferences("maitri_oauth", Context.MODE_PRIVATE)
    private val redirectUri = "in.digitalfoxstudio.maitri://login-callback"

    fun startGoogleSignIn(activity: Context) {
        val random = ByteArray(64).also { SecureRandom().nextBytes(it) }
        val verifier = Base64.encodeToString(random, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val challenge = Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        oauthPrefs.edit().putString("verifier", verifier).apply()
        val authorizeUrl = Uri.parse(BuildConfig.SUPABASE_URL + "/auth/v1/authorize")
            .buildUpon()
            .appendQueryParameter("provider", "google")
            .appendQueryParameter("redirect_to", redirectUri)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "s256")
            .build()
        activity.startActivity(Intent(Intent.ACTION_VIEW, authorizeUrl))
    }

    suspend fun exchangeGoogleCode(code: String): AuthSession = withContext(Dispatchers.IO) {
        val verifier = oauthPrefs.getString("verifier", null)
            ?: throw IOException("Google sign-in expired. Please try again.")
        val result = execute(
            "/auth/v1/token?grant_type=pkce",
            JSONObject().put("auth_code", code).put("code_verifier", verifier)
        )
        oauthPrefs.edit().remove("verifier").apply()
        sessionFrom(result, "")
    }

    suspend fun signOut(session: AuthSession) = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(BuildConfig.SUPABASE_URL + "/auth/v1/logout")
            .addHeader("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            .addHeader("Authorization", "Bearer ${session.accessToken}")
            .post(ByteArray(0).toRequestBody(jsonType))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Server sign-out failed (${response.code}).")
        }
    }


    suspend fun refreshIfNeeded(session: AuthSession): AuthSession {
        val expiring = runCatching {
            val payload = session.accessToken.split(".").getOrNull(1)
                ?: return@runCatching true
            val decoded = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val expiry = JSONObject(String(decoded, Charsets.UTF_8)).optLong("exp", 0L)
            expiry <= System.currentTimeMillis() / 1000L + 300L
        }.getOrDefault(true)
        return if (expiring) refreshSession(session) else session
    }

    suspend fun refreshSession(session: AuthSession): AuthSession = withContext(Dispatchers.IO) {
        val result = execute(
            "/auth/v1/token?grant_type=refresh_token",
            JSONObject().put("refresh_token", session.refreshToken)
        )
        val refreshed = sessionFrom(result, session.email)
        refreshed.copy(
            fullName = refreshed.fullName.ifBlank { session.fullName },
            googlePhotoUrl = refreshed.googlePhotoUrl.ifBlank { session.googlePhotoUrl }
        )
    }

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
        val metadata = user.optJSONObject("user_metadata") ?: JSONObject()
        val identityData = user.optJSONArray("identities")?.optJSONObject(0)
            ?.optJSONObject("identity_data") ?: JSONObject()
        val fullName = metadata.optString("full_name").ifBlank {
            metadata.optString("name").ifBlank {
                identityData.optString("name").ifBlank { identityData.optString("full_name") }
            }
        }
        val googlePhoto = metadata.optString("avatar_url").ifBlank {
            metadata.optString("picture").ifBlank {
                identityData.optString("avatar_url").ifBlank { identityData.optString("picture") }
            }
        }
        return AuthSession(
            accessToken = access,
            refreshToken = refresh,
            email = user.optString("email").ifBlank { user.optString("phone", identifier) },
            userId = user.optString("id"),
            fullName = fullName,
            googlePhotoUrl = googlePhoto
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
