package `in`.digitalfoxstudio.maitri.data.calls

import `in`.digitalfoxstudio.maitri.BuildConfig
import `in`.digitalfoxstudio.maitri.data.auth.AuthSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant

/**
 * Free call signalling over the existing Supabase REST API.
 * Media is intended to travel peer-to-peer via WebRTC; no media server is used.
 */
class CallSignalingRepository(private val client: OkHttpClient = OkHttpClient()) {
    private val base = BuildConfig.SUPABASE_URL.trimEnd('/')
    private val key = BuildConfig.SUPABASE_PUBLISHABLE_KEY
    private val json = "application/json".toMediaType()

    suspend fun startCall(session: AuthSession, peerId: String, type: String, offer: JSONObject): String =
        withContext(Dispatchers.IO) {
            require(type == "voice" || type == "video") { "Unsupported call type." }
            val row = JSONObject()
                .put("caller_id", session.userId)
                .put("callee_id", peerId)
                .put("call_type", type)
                .put("status", "ringing")
                .put("offer_sdp", offer)
            val result = JSONArray(request("calls", session, "POST", row, "return=representation"))
            if (result.length() == 0) throw IOException("Could not start the call.")
            result.getJSONObject(0).getString("id")
        }

    suspend fun incomingCalls(session: AuthSession): List<JSONObject> = withContext(Dispatchers.IO) {
        val uid = enc(session.userId)
        JSONArray(request("calls?select=*&callee_id=eq.$uid&status=eq.ringing&order=created_at.desc&limit=10", session))
            .objects()
    }

    suspend fun getCall(session: AuthSession, callId: String): JSONObject? = withContext(Dispatchers.IO) {
        JSONArray(request("calls?select=*&id=eq.${enc(callId)}&limit=1", session)).optJSONObject(0)
    }

    suspend fun setAnswer(session: AuthSession, callId: String, answer: JSONObject) = withContext(Dispatchers.IO) {
        patchCall(session, callId, JSONObject().put("answer_sdp", answer).put("status", "accepted"))
    }

    suspend fun setStatus(session: AuthSession, callId: String, status: String) = withContext(Dispatchers.IO) {
        require(status in setOf("rejected", "cancelled", "ended", "missed"))
        patchCall(session, callId, JSONObject().put("status", status).put("ended_at", Instant.now().toString()))
    }

    suspend fun addIceCandidate(session: AuthSession, callId: String, candidate: JSONObject) = withContext(Dispatchers.IO) {
        val row = JSONObject(candidate.toString()).put("call_id", callId).put("user_id", session.userId)
        request("call_ice_candidates", session, "POST", row)
    }

    suspend fun iceCandidates(session: AuthSession, callId: String, after: String? = null): List<JSONObject> =
        withContext(Dispatchers.IO) {
            var path = "call_ice_candidates?select=id,user_id,candidate,sdp_mid,sdp_mline_index,created_at&call_id=eq.${enc(callId)}&user_id=neq.${enc(session.userId)}&order=created_at.asc&limit=100"
            if (after != null) path += "&created_at=gt.${enc(after)}"
            JSONArray(request(path, session)).objects()
        }

    private fun patchCall(session: AuthSession, id: String, body: JSONObject) {
        request("calls?id=eq.${enc(id)}", session, "PATCH", body)
    }

    private fun request(path: String, session: AuthSession, method: String = "GET", body: JSONObject? = null, prefer: String? = null): String {
        val builder = Request.Builder().url("$base/rest/v1/$path")
            .addHeader("apikey", key)
            .addHeader("Authorization", "Bearer ${session.accessToken}")
            .addHeader("Accept", "application/json")
        if (prefer != null) builder.addHeader("Prefer", prefer)
        when (method) {
            "POST" -> builder.post((body ?: JSONObject()).toString().toRequestBody(json))
            "PATCH" -> builder.patch((body ?: JSONObject()).toString().toRequestBody(json))
            else -> builder.get()
        }
        client.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = runCatching { JSONObject(text).optString("message") }.getOrNull().orEmpty()
                throw IOException(detail.ifBlank { "Call service request failed (${response.code})." })
            }
            return text
        }
    }

    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
}
