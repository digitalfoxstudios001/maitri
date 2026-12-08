package `in`.digitalfoxstudio.maitri.data.home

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

data class DashboardSnapshot(
    val profile: JSONObject,
    val posts: List<JSONObject>,
    val friendRequests: List<JSONObject>,
    val conversations: List<JSONObject>,
    val places: List<JSONObject>,
    val events: List<JSONObject>
)

class DashboardRepository(private val client: OkHttpClient = OkHttpClient()) {
    private val base = BuildConfig.SUPABASE_URL.trimEnd('/')
    private val apiKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY
    private val jsonType = "application/json".toMediaType()

    suspend fun load(session: AuthSession): DashboardSnapshot = withContext(Dispatchers.IO) {
        val profile = ensureProfile(session)
        val posts = getArray(
            "posts?select=id,author_id,body,media_path,visibility,created_at,author:profiles!posts_author_id_fkey(display_name,username,avatar_url)&order=created_at.desc&limit=30",
            session.accessToken
        ).toObjectList()
        val requests = getArray(
            "friend_requests?select=id,sender_id,receiver_id,status,created_at&or=(sender_id.eq.${session.userId},receiver_id.eq.${session.userId})&order=created_at.desc&limit=50",
            session.accessToken
        ).toObjectList()
        val conversations = getArray(
            "conversation_members?select=conversation_id,conversations!conversation_members_conversation_id_fkey(id,title,is_group,created_at)&user_id=eq.${session.userId}&order=joined_at.desc&limit=30",
            session.accessToken
        ).toObjectList()
        val places = getArray(
            "buddhist_places?select=id,name,description,history,state,city,address,latitude,longitude,image_urls&is_published=eq.true&order=name.asc&limit=100",
            session.accessToken
        ).toObjectList()
        val events = getArray(
            "calendar_events?select=id,title,title_hi,title_pali,description,event_date,event_type,tradition_note,source_name&is_published=eq.true&order=event_date.asc&limit=100",
            session.accessToken
        ).toObjectList()
        DashboardSnapshot(profile, posts, requests, conversations, places, events)
    }

    suspend fun createPost(session: AuthSession, body: String) = withContext(Dispatchers.IO) {
        val clean = body.trim()
        if (clean.isBlank()) throw IOException("Write something before posting.")
        val payload = JSONObject()
            .put("author_id", session.userId)
            .put("body", clean)
            .put("visibility", "public")
        request("posts", session.accessToken, "POST", payload.toString(), "return=minimal")
    }

    private fun ensureProfile(session: AuthSession): JSONObject {
        val existing = getArray(
            "profiles?select=id,username,display_name,bio,avatar_url,preferred_language,is_private,location&id=eq.${session.userId}&limit=1",
            session.accessToken
        )
        val baseName = session.fullName.ifBlank { session.email.substringBefore("@") }
        val baseHandle = baseName.lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(24)
            .ifBlank { "maitri_member" }
        val stableSuffix = session.userId.replace("-", "").takeLast(6).lowercase()

        if (existing.length() > 0) {
            val current = existing.getJSONObject(0)
            val updates = JSONObject()
            val oldName = current.optString("display_name")
            val emailName = session.email.substringBefore("@").replace(Regex("[._-]+"), " ").trim()
            if (session.fullName.isNotBlank() &&
                (oldName.isBlank() || oldName.equals(emailName, ignoreCase = true) || oldName == current.optString("username"))
            ) updates.put("display_name", session.fullName)

            val oldHandle = current.optString("username").takeUnless { it.isBlank() || it == "null" }
            if (oldHandle == null) {
                val preferred = baseHandle
                val candidate = runCatching {
                    request("profiles?id=eq.${session.userId}", session.accessToken, "PATCH",
                        JSONObject().put("username", preferred).toString(), "return=minimal")
                    preferred
                }.getOrElse {
                    val unique = "${baseHandle.take(17)}_${stableSuffix}"
                    request("profiles?id=eq.${session.userId}", session.accessToken, "PATCH",
                        JSONObject().put("username", unique).toString(), "return=minimal")
                    unique
                }
                updates.put("username", candidate)
            }
            val oldAvatar = current.optString("avatar_url").takeUnless { it.isBlank() || it == "null" }.orEmpty()
            val isGoogleAvatar = oldAvatar.contains("googleusercontent.com") || oldAvatar.contains("google.com")
            if (session.googlePhotoUrl.isNotBlank() && (oldAvatar.isBlank() || isGoogleAvatar) && oldAvatar != session.googlePhotoUrl) {
                updates.put("avatar_url", session.googlePhotoUrl)
            }
            if (updates.length() > 0) {
                request("profiles?id=eq.${session.userId}", session.accessToken, "PATCH", updates.toString(), "return=minimal")
                for (key in listOf("display_name", "username", "avatar_url")) {
                    if (updates.has(key)) current.put(key, updates.optString(key))
                }
            }
            return current
        }

        val payload = JSONObject()
            .put("id", session.userId)
            .put("username", baseHandle)
            .put("display_name", baseName.ifBlank { "Maitri Member" })
            .put("avatar_url", session.googlePhotoUrl.ifBlank { JSONObject.NULL })
            .put("preferred_language", "hi")
        val response = runCatching {
            request("profiles", session.accessToken, "POST", payload.toString(), "return=representation")
        }.getOrElse {
            payload.put("username", "${baseHandle.take(17)}_${stableSuffix}")
            request("profiles", session.accessToken, "POST", payload.toString(), "return=representation")
        }
        val rows = JSONArray(response)
        if (rows.length() > 0) return rows.getJSONObject(0)
        throw IOException("Your account is signed in, but Maitri could not create your profile.")
    }

    private fun getArray(path: String, token: String): JSONArray {
        val body = request(path, token, "GET")
        return JSONArray(body)
    }

    private fun request(
        path: String,
        token: String,
        method: String,
        body: String? = null,
        prefer: String? = null
    ): String {
        val builder = Request.Builder()
            .url("$base/rest/v1/$path")
            .addHeader("apikey", apiKey)
            .addHeader("Authorization", "Bearer $token")
            .addHeader("Accept", "application/json")
        if (prefer != null) builder.addHeader("Prefer", prefer)
        when (method) {
            "POST" -> builder.post((body ?: "{}").toRequestBody(jsonType))
            "PATCH" -> builder.patch((body ?: "{}").toRequestBody(jsonType))
            else -> builder.get()
        }
        client.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = runCatching { JSONObject(text).optString("message") }.getOrNull().orEmpty()
                throw IOException(detail.ifBlank { "Maitri data request failed (${response.code})." })
            }
            return text
        }
    }
}

private fun JSONArray.toObjectList(): List<JSONObject> =
    (0 until length()).mapNotNull { index -> optJSONObject(index) }
