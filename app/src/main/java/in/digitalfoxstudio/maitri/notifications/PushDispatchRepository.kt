package `in`.digitalfoxstudio.maitri.notifications

import `in`.digitalfoxstudio.maitri.BuildConfig
import `in`.digitalfoxstudio.maitri.data.auth.AuthSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

object PushDispatchRepository {
    private val client = OkHttpClient()
    private val json = "application/json".toMediaType()

    suspend fun notify(session: AuthSession, type: String, recordId: String) = withContext(Dispatchers.IO) {
        val body = JSONObject().put("type", type).put("record_id", recordId)
        val request = Request.Builder()
            .url(BuildConfig.SUPABASE_URL.trimEnd('/') + "/functions/v1/notify-user")
            .addHeader("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            .addHeader("Authorization", "Bearer ${session.accessToken}")
            .addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody(json))
            .build()
        client.newCall(request).execute().use {
            if (!it.isSuccessful) throw IOException("Push notification request failed (${it.code}).")
        }
    }
}
