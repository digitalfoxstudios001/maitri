package `in`.digitalfoxstudio.maitri.data.home

import `in`.digitalfoxstudio.maitri.BuildConfig
import `in`.digitalfoxstudio.maitri.data.auth.AuthSession
import `in`.digitalfoxstudio.maitri.notifications.PushDispatchRepository
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.util.UUID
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
    val conversations: List<JSONObject>
)

class DashboardRepository(private val client: OkHttpClient = OkHttpClient()) {
    private val base = BuildConfig.SUPABASE_URL.trimEnd('/')
    private val apiKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY
    private val jsonType = "application/json".toMediaType()

    suspend fun load(session: AuthSession): DashboardSnapshot = withContext(Dispatchers.IO) {
        // Keep the signed-in experience available even if one optional Supabase section
        // has a schema, RLS, or network issue. Each section is loaded independently.
        val profile = runCatching { ensureProfile(session) }.getOrElse {
            JSONObject()
                .put("id", session.userId)
                .put("display_name", session.fullName.ifBlank { session.email.substringBefore("@") })
                .put("username", session.email.substringBefore("@").lowercase().replace(Regex("[^a-z0-9]+"), "_"))
                .put("avatar_url", session.googlePhotoUrl)
                .put("preferred_language", "hi")
        }
        suspend fun safeRows(path: String): List<JSONObject> =
            runCatching { getArray(path, session.accessToken).toObjectList() }.getOrDefault(emptyList())

        val posts = safeRows(
            "posts?select=id,author_id,body,media_path,visibility,created_at,author:profiles!posts_author_id_fkey(display_name,username,avatar_url),attachments:post_attachments!post_attachments_post_id_fkey(id,storage_path,file_name,mime_type,file_size),likes:post_likes(user_id,reaction),comments:post_comments(id,body,created_at,author:profiles!post_comments_author_id_fkey(display_name,username))&order=created_at.desc&limit=30"
        )
        val requests = runCatching { loadFriendRequests(session) }.getOrDefault(emptyList())
        val conversations = runCatching { loadDirectConversations(session) }.getOrDefault(emptyList())
        hydrateAvatar(profile, session.accessToken)
        posts.forEach { post ->
            post.optJSONObject("author")?.let { hydrateAvatar(it, session.accessToken) }
            val attachments = post.optJSONArray("attachments")
            if (attachments != null) {
                for (i in 0 until attachments.length()) {
                    val attachment = attachments.optJSONObject(i) ?: continue
                    val path = attachment.optString("storage_path")
                    if (path.isNotBlank()) attachment.put("signed_url", signStorageObject(path, session.accessToken))
                }
            }
        }
        DashboardSnapshot(profile, posts, requests, conversations)
    }


    suspend fun loadFriendRequests(session: AuthSession): List<JSONObject> = withContext(Dispatchers.IO) {
        getArray(
            "friend_requests?select=id,sender_id,receiver_id,status,created_at,sender:profiles!friend_requests_sender_id_fkey(id,username,display_name,bio,avatar_url,date_of_birth,anniversary_date,relationship_status,partner_name,hometown,current_city,education,work,interests,timezone_name,receive_birthday_greetings,receive_anniversary_greetings,show_date_of_birth,show_anniversary_date,show_relationship_status,show_hometown,show_current_city,show_education,show_work,show_interests),receiver:profiles!friend_requests_receiver_id_fkey(id,username,display_name,bio,avatar_url,date_of_birth,anniversary_date,relationship_status,partner_name,hometown,current_city,education,work,interests,show_date_of_birth,show_anniversary_date,show_relationship_status,show_hometown,show_current_city,show_education,show_work,show_interests)&or=(sender_id.eq.${session.userId},receiver_id.eq.${session.userId})&order=created_at.desc&limit=100",
            session.accessToken
        ).toObjectList().onEach { row ->
            row.optJSONObject("sender")?.let { hydrateAvatar(it, session.accessToken) }
            row.optJSONObject("receiver")?.let { hydrateAvatar(it, session.accessToken) }
        }
    }

    suspend fun loadDirectConversations(session: AuthSession): List<JSONObject> = withContext(Dispatchers.IO) {
        getArray("rpc/get_my_direct_chats", session.accessToken).toObjectList().onEach { row ->
            val avatar = row.optString("peer_avatar_url")
            if (avatar.startsWith("maitri-media:")) row.put("peer_avatar_display_url", signStorageObject(avatar.removePrefix("maitri-media:"), session.accessToken))
            else row.put("peer_avatar_display_url", avatar)
        }
    }

    suspend fun searchProfiles(session: AuthSession, query: String): List<JSONObject> = withContext(Dispatchers.IO) {
        val term = URLEncoder.encode(query.trim().removePrefix("@"), "UTF-8")
        if (query.trim().removePrefix("@").length < 2) return@withContext emptyList()
        getArray("profiles?select=id,username,display_name,bio,avatar_url,date_of_birth,anniversary_date,relationship_status,partner_name,hometown,current_city,education,work,interests,show_date_of_birth,show_anniversary_date,show_relationship_status,show_hometown,show_current_city,show_education,show_work,show_interests&or=(display_name.ilike.*$term*,username.ilike.*$term*)&id=neq.${session.userId}&limit=30", session.accessToken).toObjectList().also { rows -> rows.forEach { hydrateAvatar(it, session.accessToken) } }
    }
    suspend fun suggestedProfiles(session: AuthSession): List<JSONObject> = withContext(Dispatchers.IO) {
        getArray("rpc/get_suggested_friends", session.accessToken).toObjectList().also { rows -> rows.forEach { hydrateAvatar(it, session.accessToken) } }
    }

    suspend fun getOrCreateDirectConversation(session: AuthSession, peerId: String): String = withContext(Dispatchers.IO) {
        if (peerId.isBlank() || peerId == session.userId) throw IOException("Choose a valid friend to chat with.")
        val response = request("rpc/get_or_create_direct_conversation", session.accessToken, "POST",
            JSONObject().put("p_peer_id", peerId).toString(), "return=representation")
        val value = runCatching { JSONArray(response).optString(0) }.getOrDefault(response.trim().removeSurrounding("\""))
        if (value.isBlank() || value == "null") throw IOException("Could not open this conversation.")
        value
    }

    suspend fun sendFriendRequest(session: AuthSession, receiverId: String) = withContext(Dispatchers.IO) {
        if (receiverId.isBlank() || receiverId == session.userId) throw IOException("Choose another member.")
        request(
            "rpc/send_friend_request",
            session.accessToken,
            "POST",
            JSONObject().put("p_receiver_id", receiverId).toString(),
            "return=representation"
        )
    }

    suspend fun respondToFriendRequest(session: AuthSession, requestId: String, status: String) = withContext(Dispatchers.IO) {
        if (status !in setOf("accepted", "declined", "cancelled")) throw IOException("Invalid friend request action.")
        request("friend_requests?id=eq.$requestId", session.accessToken, "PATCH", JSONObject().put("status", status).toString(), "return=minimal")
    }

    suspend fun loadMessages(session: AuthSession, conversationId: String): List<JSONObject> = withContext(Dispatchers.IO) {
        getArray(
            "messages?select=id,conversation_id,sender_id,body,media_path,media_type,file_name,created_at,edited_at,sender:profiles!messages_sender_id_fkey(display_name,username,avatar_url)&conversation_id=eq.$conversationId&order=created_at.asc&limit=300",
            session.accessToken
        ).toObjectList().onEach { message ->
            val mediaPath = message.optString("media_path")
            if (mediaPath.isNotBlank() && mediaPath != "null") message.put("media_url", signStorageObject(mediaPath, session.accessToken))
        }
    }

    suspend fun sendMessage(session: AuthSession, conversationId: String, body: String) = withContext(Dispatchers.IO) {
        val clean = body.trim()
        if (clean.isBlank()) throw IOException("Write a message first.")
        if (clean.length > 5000) throw IOException("Messages can be up to 5,000 characters.")
        val payload = JSONObject()
            .put("conversation_id", conversationId)
            .put("sender_id", session.userId)
            .put("body", clean)
        val response = request("messages", session.accessToken, "POST", payload.toString(), "return=representation")
        val messageId = JSONArray(response).optJSONObject(0)?.optString("id").orEmpty()
        if (messageId.isNotBlank()) runCatching { PushDispatchRepository.notify(session, "chat_message", messageId) }
    }

    suspend fun sendMessageAttachment(
        session: AuthSession,
        conversationId: String,
        body: String,
        context: Context,
        uri: Uri
    ) = withContext(Dispatchers.IO) {
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        val allowed = setOf("image/jpeg","image/png","image/webp","image/gif","video/mp4","video/webm","application/pdf","text/plain","application/msword","application/vnd.openxmlformats-officedocument.wordprocessingml.document")
        if (mime !in allowed) throw IOException("This attachment type is not supported.")
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("Could not read this attachment.")
        if (bytes.isEmpty() || bytes.size > 25 * 1024 * 1024) throw IOException("Attachments must be smaller than 25 MB.")
        var fileName = "attachment"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) fileName = cursor.getString(0) ?: fileName
        }
        val extension = when (mime) {
            "image/jpeg" -> "jpg"; "image/png" -> "png"; "image/webp" -> "webp"; "image/gif" -> "gif"
            "video/mp4" -> "mp4"; "video/webm" -> "webm"; "application/pdf" -> "pdf"
            "text/plain" -> "txt"; "application/msword" -> "doc"
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
            else -> "bin"
        }
        val path = "${session.userId}/messages/$conversationId/${UUID.randomUUID()}.$extension"
        val upload = Request.Builder().url("$base/storage/v1/object/maitri-media/$path")
            .addHeader("apikey", apiKey).addHeader("Authorization", "Bearer ${session.accessToken}")
            .addHeader("Content-Type", mime).addHeader("x-upsert", "false")
            .post(bytes.toRequestBody(mime.toMediaType())).build()
        client.newCall(upload).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Attachment upload failed (${response.code}).")
        }
        val payload = JSONObject().put("conversation_id", conversationId)
            .put("sender_id", session.userId).put("body", body.trim())
            .put("media_path", path).put("media_type", mime).put("file_name", fileName.take(180))
        val response = request("messages", session.accessToken, "POST", payload.toString(), "return=representation")
        val messageId = JSONArray(response).optJSONObject(0)?.optString("id").orEmpty()
        if (messageId.isNotBlank()) runCatching { PushDispatchRepository.notify(session, "chat_message", messageId) }
    }

    suspend fun updateProfile(
        session: AuthSession, bio: String, isPrivate: Boolean, language: String,
        dateOfBirth: String, anniversaryDate: String, relationshipStatus: String,
        partnerName: String, hometown: String, currentCity: String, education: String, work: String, interests: String,
        showDateOfBirth: Boolean, showAnniversaryDate: Boolean, showRelationshipStatus: Boolean,
        showHometown: Boolean, showCurrentCity: Boolean, showEducation: Boolean, showWork: Boolean, showInterests: Boolean,
        receiveBirthdayGreetings: Boolean, receiveAnniversaryGreetings: Boolean, timezoneName: String
    ) = withContext(Dispatchers.IO) {
        val payload = JSONObject()
            .put("bio", bio.trim().take(500)).put("is_private", isPrivate).put("preferred_language", language)
            .put("date_of_birth", dateOfBirth.trim().takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) } ?: JSONObject.NULL)
            .put("anniversary_date", anniversaryDate.trim().takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) } ?: JSONObject.NULL)
            .put("relationship_status", relationshipStatus.trim().take(40)).put("partner_name", partnerName.trim().take(100))
            .put("hometown", hometown.trim().take(120)).put("current_city", currentCity.trim().take(120))
            .put("education", education.trim().take(160)).put("work", work.trim().take(160)).put("interests", interests.trim().take(500))
            .put("show_date_of_birth", showDateOfBirth).put("show_anniversary_date", showAnniversaryDate)
            .put("show_relationship_status", showRelationshipStatus).put("show_hometown", showHometown)
            .put("show_current_city", showCurrentCity).put("show_education", showEducation)
            .put("show_work", showWork).put("show_interests", showInterests)
            .put("receive_birthday_greetings", receiveBirthdayGreetings)
            .put("receive_anniversary_greetings", receiveAnniversaryGreetings)
            .put("timezone_name", timezoneName.take(80))
        request("profiles?id=eq.${session.userId}", session.accessToken, "PATCH", payload.toString(), "return=minimal")
    }

    suspend fun uploadAvatar(
        session: AuthSession,
        context: Context,
        uri: Uri
    ): String = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException("Could not read the selected photo.")
        uploadAvatarBytes(session, bytes, context.contentResolver.getType(uri) ?: "image/jpeg")
    }

    suspend fun uploadAvatarBytes(
        session: AuthSession,
        bytes: ByteArray,
        mimeType: String = "image/jpeg"
    ): String = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) throw IOException("The selected image is empty.")
        if (bytes.size > 10 * 1024 * 1024) throw IOException("Choose an image smaller than 10 MB.")
        if (mimeType !in listOf("image/jpeg", "image/png", "image/webp", "image/gif")) {
            throw IOException("Choose a JPG, PNG, WEBP or GIF image.")
        }
        val ext = when (mimeType) { "image/png" -> "png"; "image/webp" -> "webp"; "image/gif" -> "gif"; else -> "jpg" }
        val path = "${session.userId}/avatars/${UUID.randomUUID()}.$ext"
        val upload = Request.Builder()
            .url("$base/storage/v1/object/maitri-media/$path")
            .addHeader("apikey", apiKey)
            .addHeader("Authorization", "Bearer ${session.accessToken}")
            .addHeader("Content-Type", mimeType)
            .addHeader("x-upsert", "false")
            .post(bytes.toRequestBody(mimeType.toMediaType()))
            .build()
        client.newCall(upload).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Photo upload failed (${response.code}).")
        }
        request("profiles?id=eq.${session.userId}", session.accessToken, "PATCH",
            JSONObject().put("avatar_url", "maitri-media:$path").toString(), "return=minimal")
        signAvatar(path, session.accessToken)
    }

    private fun hydrateAvatar(profile: JSONObject, token: String) {
        val stored = profile.optString("avatar_url")
        if (stored.startsWith("maitri-media:")) {
            val path = stored.removePrefix("maitri-media:")
            profile.put("avatar_display_url", signAvatar(path, token))
        } else {
            profile.put("avatar_display_url", stored)
        }
    }

    private fun signAvatar(path: String, token: String): String {
        val payload = JSONObject().put("expiresIn", 31536000)
        val request = Request.Builder()
            .url("$base/storage/v1/object/sign/maitri-media/$path")
            .addHeader("apikey", apiKey)
            .addHeader("Authorization", "Bearer $token")
            .post(payload.toString().toRequestBody(jsonType))
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("Could not load your profile photo (${response.code}).")
            val signed = JSONObject(body).optString("signedURL")
            if (signed.isBlank()) throw IOException("The photo service returned no image link.")
            return if (signed.startsWith("http")) signed else "$base/storage/v1$signed"
        }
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



    suspend fun updatePost(session: AuthSession, postId: String, body: String) = withContext(Dispatchers.IO) {
        val clean = body.trim()
        if (postId.isBlank()) throw IOException("Post not found.")
        if (clean.isBlank()) throw IOException("A post must contain text or an attachment.")
        if (clean.length > 5000) throw IOException("Posts can be up to 5,000 characters.")
        request("posts?id=eq.$postId&author_id=eq.${session.userId}", session.accessToken, "PATCH", JSONObject().put("body", clean).toString(), "return=minimal")
    }

    suspend fun deletePost(session: AuthSession, postId: String) = withContext(Dispatchers.IO) {
        if (postId.isBlank()) throw IOException("Post not found.")
        val rows = getArray("post_attachments?select=storage_path&post_id=eq.$postId&owner_id=eq.${session.userId}", session.accessToken)
        val paths = (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.optString("storage_path")?.takeIf { p -> p.isNotBlank() } }
        if (paths.isNotEmpty()) request("post_attachments?post_id=eq.$postId&owner_id=eq.${session.userId}", session.accessToken, "DELETE")
        request("posts?id=eq.$postId&author_id=eq.${session.userId}", session.accessToken, "DELETE")
        if (paths.isNotEmpty()) {
            val remove = Request.Builder().url("$base/storage/v1/object/maitri-media")
                .addHeader("apikey", apiKey).addHeader("Authorization", "Bearer ${session.accessToken}")
                .post(JSONObject().put("prefixes", JSONArray(paths)).toString().toRequestBody(jsonType)).build()
            client.newCall(remove).execute().use { response ->
                if (!response.isSuccessful) throw IOException("Post deleted, but media cleanup failed (${response.code}).")
            }
        }
    }

    suspend fun loadMyGallery(session: AuthSession): List<JSONObject> = withContext(Dispatchers.IO) {
        val postImages = getArray(
            "post_attachments?select=id,post_id,storage_path,file_name,mime_type,created_at,post:posts!inner(author_id)&owner_id=eq.${session.userId}&post.author_id=eq.${session.userId}&order=created_at.desc&limit=500",
            session.accessToken
        ).toObjectList().filter { it.optString("mime_type").startsWith("image/") }.onEach { item ->
            val path = item.optString("storage_path")
            item.put("source", "post")
            if (path.isNotBlank()) item.put("signed_url", signStorageObject(path, session.accessToken))
        }
        val chatImages = getArray(
            "messages?select=id,media_path,file_name,media_type,created_at&sender_id=eq.${session.userId}&media_type=like.image/*&order=created_at.desc&limit=500",
            session.accessToken
        ).toObjectList().onEach { item ->
            val path = item.optString("media_path")
            item.put("source", "chat")
            item.put("mime_type", item.optString("media_type"))
            if (path.isNotBlank()) item.put("signed_url", signStorageObject(path, session.accessToken))
        }
        (postImages + chatImages).sortedByDescending { it.optString("created_at") }
    }

    suspend fun setReaction(session: AuthSession, postId: String, reaction: String?) = withContext(Dispatchers.IO) {
        val existing = getArray("post_likes?select=post_id&post_id=eq.$postId&user_id=eq.${session.userId}&limit=1", session.accessToken)
        if (reaction == null) {
            if (existing.length() > 0) request("post_likes?post_id=eq.$postId&user_id=eq.${session.userId}", session.accessToken, "DELETE")
        } else {
            if (reaction !in setOf("like", "love", "laugh", "sad", "kiss", "fire", "thumbs_up")) throw IOException("Unsupported reaction.")
            val row = JSONObject().put("post_id", postId).put("user_id", session.userId).put("reaction", reaction)
            if (existing.length() > 0) request("post_likes?post_id=eq.$postId&user_id=eq.${session.userId}", session.accessToken, "PATCH", JSONObject().put("reaction", reaction).toString(), "return=minimal")
            else request("post_likes", session.accessToken, "POST", row.toString(), "return=minimal")
        }
    }

    suspend fun addComment(session: AuthSession, postId: String, body: String) = withContext(Dispatchers.IO) {
        val clean = body.trim()
        if (clean.isBlank()) throw IOException("Write a comment first.")
        val row = JSONObject().put("post_id", postId).put("author_id", session.userId).put("body", clean)
        request("post_comments", session.accessToken, "POST", row.toString(), "return=minimal")
    }

    suspend fun createPostWithAttachments(
        session: AuthSession,
        body: String,
        context: Context,
        attachmentUris: List<Uri>
    ) = withContext(Dispatchers.IO) {
        val clean = body.trim()
        if (clean.isBlank() && attachmentUris.isEmpty()) throw IOException("Write something or attach a file before posting.")
        if (attachmentUris.size > 10) throw IOException("You can attach up to 10 files to one post.")
        val files = attachmentUris.map { uri ->
            val mime = context.contentResolver.getType(uri) ?: if (uri.scheme == "file") "image/jpeg" else "application/octet-stream"
            val allowed = setOf(
                "image/jpeg", "image/png", "image/webp", "image/gif",
                "video/mp4", "video/webm", "application/pdf", "text/plain",
                "application/msword",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            )
            if (mime !in allowed) throw IOException("This file type is not supported: $mime")
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IOException("Could not read one of the selected files.")
            if (bytes.isEmpty() || bytes.size > 25 * 1024 * 1024) throw IOException("Each attachment must be smaller than 25 MB.")
            var fileName = "attachment"
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) fileName = cursor.getString(0) ?: fileName
            }
            Triple(bytes, mime, fileName.take(180))
        }
        val postPayload = JSONObject()
            .put("author_id", session.userId)
            .put("body", clean)
            .put("visibility", "public")
        val created = JSONArray(request("posts", session.accessToken, "POST", postPayload.toString(), "return=representation"))
        if (created.length() == 0) throw IOException("The post was not created.")
        val postId = created.getJSONObject(0).optString("id")
        files.forEachIndexed { index, file ->
            val (bytes, mime, fileName) = file
            val extension = when (mime) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/gif" -> "gif"
                "video/mp4" -> "mp4"
                "video/webm" -> "webm"
                "application/pdf" -> "pdf"
                "text/plain" -> "txt"
                "application/msword" -> "doc"
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
                else -> "jpg"
            }
            val path = "${session.userId}/posts/$postId/${UUID.randomUUID()}.$extension"
            val upload = Request.Builder()
                .url("$base/storage/v1/object/maitri-media/$path")
                .addHeader("apikey", apiKey)
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .addHeader("Content-Type", mime)
                .addHeader("x-upsert", "false")
                .post(bytes.toRequestBody(mime.toMediaType()))
                .build()
            client.newCall(upload).execute().use { response ->
                if (!response.isSuccessful) throw IOException("Attachment upload failed (${response.code}).")
            }
            val row = JSONObject()
                .put("post_id", postId)
                .put("owner_id", session.userId)
                .put("storage_path", path)
                .put("file_name", fileName)
                .put("mime_type", mime)
                .put("file_size", bytes.size)
            request("post_attachments", session.accessToken, "POST", row.toString(), "return=minimal")
            if (index == 0) {
                request("posts?id=eq.$postId", session.accessToken, "PATCH",
                    JSONObject().put("media_path", path).toString(), "return=minimal")
            }
        }
    }

    private fun signStorageObject(path: String, token: String): String {
        val payload = JSONObject().put("expiresIn", 31536000)
        val signRequest = Request.Builder()
            .url("$base/storage/v1/object/sign/maitri-media/$path")
            .addHeader("apikey", apiKey)
            .addHeader("Authorization", "Bearer $token")
            .post(payload.toString().toRequestBody(jsonType))
            .build()
        client.newCall(signRequest).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("Could not load attachment (${response.code}).")
            val signed = JSONObject(body).optString("signedURL")
            if (signed.isBlank()) throw IOException("The media service returned no file link.")
            return if (signed.startsWith("http")) signed else "$base/storage/v1$signed"
        }
    }

    private fun ensureProfile(session: AuthSession): JSONObject {
        val existing = getArray(
            "profiles?select=id,username,display_name,bio,avatar_url,preferred_language,is_private,location,date_of_birth,anniversary_date,relationship_status,partner_name,hometown,current_city,education,work,interests,show_date_of_birth,show_anniversary_date,show_relationship_status,show_hometown,show_current_city,show_education,show_work,show_interests&id=eq.${session.userId}&limit=1",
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
            "DELETE" -> builder.delete()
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
