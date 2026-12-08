package \`in\`.digitalfoxstudio.maitri.notifications

import android.content.Context
import com.google.firebase.messaging.FirebaseMessaging
import \`in\`.digitalfoxstudio.maitri.BuildConfig
import \`in\`.digitalfoxstudio.maitri.data.auth.AuthSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object PushTokenRegistrar {
    private val client = OkHttpClient()
    private val json = "application/json".toMediaType()

    suspend fun register(context: Context, session: AuthSession) = withContext(Dispatchers.IO) {
        val token = suspendCancellableCoroutine<String> { continuation ->
            FirebaseMessaging.getInstance().token
                .addOnSuccessListener { if (continuation.isActive) continuation.resume(it) }
                .addOnFailureListener { if (continuation.isActive) continuation.resumeWithException(it) }
        }
        context.getSharedPreferences("maitri_push", Context.MODE_PRIVATE)
            .edit().putString("fcm_token", token).apply()
        val payload = JSONObject()
            .put("user_id", session.userId)
            .put("token", token)
            .put("platform", "android")
        val request = Request.Builder()
            .url(BuildConfig.SUPABASE_URL.trimEnd('/') + "/rest/v1/device_push_tokens?on_conflict=user_id,token")
            .addHeader("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            .addHeader("Authorization", "Bearer \${session.accessToken}")
            .addHeader("Content-Type", "application/json")
            .addHeader("Prefer", "resolution=merge-duplicates,return=minimal")
            .post(payload.toString().toRequestBody(json))
            .build()
        client.newCall(request).execute().use {
            if (!it.isSuccessful) throw IOException("Could not register notification token (\${it.code}).")
        }
    }
}
