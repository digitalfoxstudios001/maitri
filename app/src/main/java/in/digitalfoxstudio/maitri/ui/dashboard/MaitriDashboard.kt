package `in`.digitalfoxstudio.maitri.ui.dashboard

import `in`.digitalfoxstudio.maitri.R

import android.content.Intent
import android.net.Uri
import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.io.File
import android.provider.Settings
import android.content.Context
import android.Manifest
import android.os.Build
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.delay
import java.time.format.DateTimeFormatter
import java.time.ZoneId
import java.time.Instant
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import androidx.compose.runtime.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.digitalfoxstudio.maitri.BuildConfig
import `in`.digitalfoxstudio.maitri.data.auth.AuthSession
import `in`.digitalfoxstudio.maitri.data.home.DashboardRepository
import `in`.digitalfoxstudio.maitri.data.calls.CallSignalingRepository
import `in`.digitalfoxstudio.maitri.ui.calls.PeerCallScreen
import `in`.digitalfoxstudio.maitri.data.home.DashboardSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

private val Navy = Color(0xFF24483F)
private val Blue = Color(0xFF527B6A)
private val Gold = Color(0xFFC58A45)
private val Cream = Color(0xFFFAF7F0)
private val Muted = Color(0xFF7D8278)
private val Green = Color(0xFF367A5D)

@Composable
fun MaitriDashboard(session: AuthSession, repository: DashboardRepository, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<DashboardSnapshot?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableIntStateOf(0) }
    var friendsInitialQuery by remember { mutableStateOf("") }
    var openConversation by remember { mutableStateOf<JSONObject?>(null) }
    var selectedProfile by remember { mutableStateOf<JSONObject?>(null) }
    var showComposer by remember { mutableStateOf(false) }
    var postText by remember { mutableStateOf("") }
    var postAttachments by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var previewAttachmentIndex by remember { mutableIntStateOf(-1) }
    var posting by remember { mutableStateOf(false) }
    var updateDialog by remember { mutableStateOf(false) }
    var updateChecking by remember { mutableStateOf(false) }
    var updateInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var updateError by remember { mutableStateOf<String?>(null) }
    var activeCall by remember { mutableStateOf<JSONObject?>(null) }
    var incomingCall by remember { mutableStateOf<JSONObject?>(null) }
    val callSignaling = remember { CallSignalingRepository() }
    val currentActiveCall by rememberUpdatedState(activeCall)
    val currentIncomingCall by rememberUpdatedState(incomingCall)
    val context = LocalContext.current

    LaunchedEffect(session.userId) {
        while (true) {
            if (currentActiveCall == null && currentIncomingCall == null) {
                runCatching { callSignaling.incomingCalls(session).firstOrNull() }
                    .onSuccess { if (it != null) incomingCall = it }
            }
            delay(4500)
        }
    }


    val galleryPostPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        postAttachments = (postAttachments + uris).distinct().take(10)
    }
    val mediaPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        galleryPostPicker.launch("image/*")
    }
    val filePostPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        postAttachments = (postAttachments + uris).distinct().take(10)
    }
    val cameraPostPicker = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) {
            val bytes = ByteArrayOutputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
                out.toByteArray()
            }
            val file = File(context.cacheDir, "maitri-post-${System.currentTimeMillis()}.jpg")
            file.writeBytes(bytes)
            postAttachments = (postAttachments + Uri.fromFile(file)).take(10)
        }
    }

    fun checkForUpdates() {
        scope.launch {
            updateChecking = true
            updateError = null
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val request = Request.Builder()
                        .url("https://api.github.com/repos/digitalfoxstudios001/maitri/releases/latest")
                        .header("Accept", "application/vnd.github+json")
                        .header("X-GitHub-Api-Version", "2022-11-28")
                        .build()
                    OkHttpClient().newCall(request).execute().use { response ->
                        if (response.code == 404) return@withContext null
                        if (!response.isSuccessful) throw IllegalStateException("Update check failed (HTTP ${response.code}).")
                        val json = JSONObject(response.body?.string() ?: "{}")
                        val assets = json.optJSONArray("assets")
                        var apkUrl: String? = null
                        if (assets != null) {
                            for (i in 0 until assets.length()) {
                                val asset = assets.optJSONObject(i) ?: continue
                                if (asset.optString("name").endsWith(".apk", ignoreCase = true)) {
                                    apkUrl = asset.optString("browser_download_url").takeIf { it.startsWith("https://") }
                                    break
                                }
                            }
                        }
                        UpdateInfo(
                            version = json.optString("tag_name").removePrefix("v"),
                            title = json.optString("name").ifBlank { "Maitri update" },
                            notes = json.optString("body").ifBlank { "This release includes improvements and fixes." },
                            downloadUrl = apkUrl,
                            releaseUrl = json.optString("html_url")
                        )
                    }
                }
            }
            result.onSuccess { info ->
                updateInfo = info
                if (info == null) updateError = "No published update is available yet."
                else if (!isNewerVersion(info.version, BuildConfig.VERSION_NAME)) updateError = "You're using the latest published version."
            }.onFailure { updateError = it.message ?: "Could not check for updates." }
            updateChecking = false
            updateDialog = true
        }
    }

    fun reload() {
        scope.launch {
            loading = true
            error = null
            runCatching { repository.load(session) }
                .onSuccess { snapshot = it }
                .onFailure { error = it.message ?: "Unable to load Maitri right now." }
            loading = false
        }
    }
    LaunchedEffect(session.userId) { reload() }
    LaunchedEffect(selected, session.userId) {
        if (selected == 1 || selected == 2) {
            while (true) {
                delay(3500)
                if (selected == 1) {
                    runCatching { repository.loadFriendRequests(session) }
                        .onSuccess { latest -> snapshot = snapshot?.copy(friendRequests = latest) }
                } else if (selected == 2) {
                    runCatching { repository.loadDirectConversations(session) }
                        .onSuccess { latest -> snapshot = snapshot?.copy(conversations = latest) }
                }
            }
        }
    }

    fun openFriendChat(person: JSONObject) {
        val peerId = person.optString("id")
        if (peerId.isBlank()) { error = "This friend's profile is unavailable."; return }
        scope.launch {
            runCatching { repository.getOrCreateDirectConversation(session, peerId) }
                .onSuccess { conversationId ->
                    openConversation = JSONObject()
                        .put("conversation_id", conversationId)
                        .put("peer_id", peerId)
                        .put("peer_name", person.optString("display_name").ifBlank { person.optString("username").ifBlank { "Maitri friend" } })
                        .put("peer_avatar_url", person.optString("avatar_url"))
                    selected = 2
                    reload()
                }
                .onFailure { error = it.message ?: "Could not open chat." }
        }
    }
    BackHandler(enabled = selectedProfile != null || (selected == 2 && openConversation != null)) { if (selectedProfile != null) selectedProfile = null else openConversation = null }

    if (updateDialog) {
        val info = updateInfo
        AlertDialog(
            onDismissRequest = { if (!updateChecking) updateDialog = false },
            title = { Text("Maitri app updates", color = Navy, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (updateChecking) {
                        CircularProgressIndicator(color = Navy)
                        Text("Checking GitHub for a new version…")
                    } else if (info != null && isNewerVersion(info.version, BuildConfig.VERSION_NAME)) {
                        Text("Version ${info.version} is available.", color = Green, fontWeight = FontWeight.SemiBold)
                        Text(info.title, color = Navy, fontWeight = FontWeight.Bold)
                        Text(info.notes.take(1200), color = Muted, fontSize = 13.sp)
                        if (info.downloadUrl == null) Text("APK not attached to this release yet.", color = Muted, fontSize = 12.sp)
                    } else {
                        Text(updateError ?: "You're using Maitri ${BuildConfig.VERSION_NAME}.")
                        Text("Installed version: ${BuildConfig.VERSION_NAME}", color = Muted, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                if (info != null && isNewerVersion(info.version, BuildConfig.VERSION_NAME) && info.downloadUrl != null) {
                    TextButton(onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.downloadUrl)))
                        updateDialog = false
                    }) { Text("Download APK") }
                } else {
                    TextButton(onClick = { updateDialog = false }) { Text("Close") }
                }
            },
            dismissButton = {
                if (!updateChecking) TextButton(onClick = { checkForUpdates() }) { Text("Check again") }
            },
            containerColor = Cream
        )
    }

    if (showComposer) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { if (!posting) showComposer = false }) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = Cream,
                shadowElevation = 18.dp
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(shape = CircleShape, color = Gold.copy(alpha = .2f), modifier = Modifier.size(42.dp)) {
                            Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.EditNote, null, tint = Navy, modifier = Modifier.size(23.dp)) }
                        }
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Create a post", color = Navy, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                            Text("Share a thought or moment with your community", color = Muted, fontSize = 11.sp)
                        }
                        IconButton(onClick = { if (!posting) showComposer = false }, enabled = !posting) {
                            Icon(Icons.Default.Close, "Close", tint = Muted)
                        }
                    }
                    HorizontalDivider(color = Color(0xFFE8DDF8))
                    OutlinedTextField(
                        value = postText, onValueChange = { postText = it.take(5000) },
                        modifier = Modifier.fillMaxWidth(), minLines = 4, maxLines = 7,
                        placeholder = { Text("What's on your mind? Share something positive…") },
                        shape = RoundedCornerShape(18.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Gold, unfocusedBorderColor = Color(0xFFE2D7F5),
                            focusedContainerColor = Color.White, unfocusedContainerColor = Color.White
                        )
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("ADD TO YOUR POST", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        Spacer(Modifier.weight(1f))
                        Text("${postText.length}/5000", color = Muted, fontSize = 10.sp)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (Build.VERSION.SDK_INT <= 32 && context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
                                    mediaPermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
                                else galleryPostPicker.launch("image/*")
                            },
                            shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 9.dp)
                        ) {
                            Icon(Icons.Default.PhotoLibrary, null, tint = Navy, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(5.dp)); Text("Photo", fontSize = 11.sp)
                        }
                        OutlinedButton(
                            modifier = Modifier.weight(1f), onClick = { cameraPostPicker.launch(null) },
                            shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 9.dp)
                        ) {
                            Icon(Icons.Default.CameraAlt, null, tint = Navy, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(5.dp)); Text("Camera", fontSize = 11.sp)
                        }
                        OutlinedButton(
                            modifier = Modifier.weight(1f), onClick = { filePostPicker.launch(arrayOf("*/*")) },
                            shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 9.dp)
                        ) {
                            Icon(Icons.Default.AttachFile, null, tint = Navy, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(5.dp)); Text("File", fontSize = 11.sp)
                        }
                    }
                    if (postAttachments.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("MEDIA PREVIEW", color = Navy, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                                Text("${postAttachments.size} item(s) selected · Tap a photo to preview", color = Muted, fontSize = 10.sp)
                            }
                            TextButton(onClick = { postAttachments = emptyList() }, enabled = !posting) {
                                Text("Remove all", color = Color(0xFF9C3D32), fontSize = 11.sp)
                            }
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            color = Color.White,
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE8DDF8))
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                postAttachments.forEachIndexed { index, uri ->
                                    val isImage = context.contentResolver.getType(uri)?.startsWith("image/") == true
                                    Box(
                                        modifier = Modifier.width(132.dp).height(158.dp).clip(RoundedCornerShape(14.dp))
                                            .background(Color(0xFFF3EFF9))
                                    ) {
                                        if (isImage) {
                                            AsyncImage(
                                                model = uri,
                                                contentDescription = "Preview selected photo",
                                                modifier = Modifier.fillMaxSize().clickable { previewAttachmentIndex = index },
                                                contentScale = ContentScale.Crop
                                            )
                                            Surface(
                                                modifier = Modifier.align(Alignment.BottomStart).padding(7.dp),
                                                color = Color.Black.copy(alpha = .58f),
                                                shape = RoundedCornerShape(8.dp)
                                            ) {
                                                Text("Preview", modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = Color.White, fontSize = 10.sp)
                                            }
                                        } else {
                                            Column(
                                                Modifier.fillMaxSize().padding(10.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.Center
                                            ) {
                                                Icon(Icons.Default.InsertDriveFile, null, tint = Navy, modifier = Modifier.size(34.dp))
                                                Text("File attachment", color = Muted, fontSize = 10.sp)
                                            }
                                        }
                                        IconButton(
                                            onClick = { postAttachments = postAttachments.filterIndexed { i, _ -> i != index } },
                                            modifier = Modifier.align(Alignment.TopEnd).padding(3.dp).size(30.dp)
                                                .background(Color.White.copy(alpha = .92f), CircleShape),
                                            enabled = !posting
                                        ) {
                                            Icon(Icons.Default.Close, "Remove attachment", tint = Color(0xFF9C3D32), modifier = Modifier.size(17.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { showComposer = false }, enabled = !posting,
                            modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(15.dp)
                        ) { Text("Cancel") }
                        Button(
                            enabled = (postText.isNotBlank() || postAttachments.isNotEmpty()) && !posting,
                            onClick = {
                                posting = true
                                scope.launch {
                                    runCatching { repository.createPostWithAttachments(session, postText, context, postAttachments) }
                                        .onSuccess { postText = ""; postAttachments = emptyList(); showComposer = false; reload() }
                                        .onFailure { error = it.message ?: "Could not publish your post." }
                                    posting = false
                                }
                            },
                            modifier = Modifier.weight(1.4f).height(48.dp), shape = RoundedCornerShape(15.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Navy)
                        ) {
                            if (posting) {
                                CircularProgressIndicator(Modifier.size(17.dp), color = Color.White, strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp)); Text("Publishing…")
                            } else {
                                Icon(Icons.Default.Send, null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(7.dp)); Text("Publish post", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
    if (previewAttachmentIndex in postAttachments.indices &&
        context.contentResolver.getType(postAttachments[previewAttachmentIndex])?.startsWith("image/") == true
    ) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { previewAttachmentIndex = -1 },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = .96f)),
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = postAttachments[previewAttachmentIndex],
                    contentDescription = "Full-screen selected photo preview",
                    modifier = Modifier.fillMaxWidth().fillMaxHeight(.82f).padding(horizontal = 12.dp)
                        .clip(RoundedCornerShape(16.dp)),
                    contentScale = ContentScale.Fit
                )
                IconButton(
                    onClick = { previewAttachmentIndex = -1 },
                    modifier = Modifier.align(Alignment.TopEnd).padding(18.dp)
                        .background(Color.White.copy(alpha = .16f), CircleShape)
                ) { Icon(Icons.Default.Close, "Close preview", tint = Color.White) }
                Row(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { previewAttachmentIndex = (previewAttachmentIndex - 1 + postAttachments.size) % postAttachments.size },
                        enabled = postAttachments.size > 1
                    ) { Icon(Icons.Default.ChevronLeft, "Previous image", tint = Color.White, modifier = Modifier.size(32.dp)) }
                    Text("${previewAttachmentIndex + 1} / ${postAttachments.size}", color = Color.White, fontWeight = FontWeight.SemiBold)
                    IconButton(
                        onClick = { previewAttachmentIndex = (previewAttachmentIndex + 1) % postAttachments.size },
                        enabled = postAttachments.size > 1
                    ) { Icon(Icons.Default.ChevronRight, "Next image", tint = Color.White, modifier = Modifier.size(32.dp)) }
                }
            }
        }
    }

    Scaffold(
        containerColor = Cream,
        bottomBar = {
            NavigationBar(containerColor = Color(0xFFFFFEFB), tonalElevation = 2.dp) {
                val destinations = listOf(
                    Triple("Home", Icons.Default.Home, 0),
                    Triple("Friends", Icons.Default.Groups, 1),
                    Triple("Create", Icons.Default.Add, -1),
                    Triple("Chats", Icons.Default.Forum, 2),
                    Triple("Profile", Icons.Default.Person, 3)
                )
                destinations.forEach { (label, icon, index) ->
                    if (index == -1) {
                        NavigationBarItem(
                            selected = false,
                            onClick = { showComposer = true },
                            icon = {
                                Surface(
                                    shape = CircleShape,
                                    color = Navy,
                                    shadowElevation = 5.dp,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Default.Add, contentDescription = "Create a post", tint = Color.White, modifier = Modifier.size(27.dp))
                                    }
                                }
                            },
                            label = { Text(label, fontSize = 10.sp, maxLines = 1, color = Navy) },
                            colors = NavigationBarItemDefaults.colors(indicatorColor = Color.Transparent)
                        )
                    } else {
                        NavigationBarItem(
                            selected = selected == index,
                            onClick = { selected = index },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label, fontSize = 10.sp, maxLines = 1) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Navy,
                                selectedTextColor = Navy,
                                indicatorColor = Color(0xFFE6EEE6),
                                unselectedIconColor = Muted
                            )
                        )
                    }
                }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            DashboardHeader(
                title = when (selected) {
                    1 -> "Friends"
                    2 -> if (openConversation == null) "Messages" else "Conversation"
                    3 -> "My profile"
                    else -> "Maitri community"
                },
                onRefresh = { reload() },
                onCheckUpdates = { checkForUpdates() },
                updateChecking = updateChecking
            )
            if (activeCall != null) {
                val call = activeCall!!
                PeerCallScreen(
                    session = session,
                    peerId = call.optString("peer_id"),
                    peerName = call.optString("peer_name").ifBlank { "Maitri member" },
                    callType = call.optString("call_type", "voice"),
                    incomingCallId = call.optString("incoming_call_id").takeIf { it.isNotBlank() },
                    onClose = { activeCall = null }
                )
            } else if (loading && snapshot == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Navy)
                }
            } else if (error != null && snapshot == null) {
                EmptyState(
                    icon = Icons.Default.CloudOff,
                    title = "Couldn't load your dashboard",
                    detail = error ?: "Please try again.",
                    action = "Try again",
                    onAction = { reload() }
                )
            } else {
                val data = snapshot
                if (data == null) {
                    EmptyState(Icons.Default.Home, "Welcome to Maitri", "Your community is getting ready.", null, {})
                } else {
                    when (selected) {
                        0 -> HomeContent(
                            data = data,
                            session = session,
                            repository = repository,
                            onRefresh = { reload() },
                            onSearchFriends = { query -> friendsInitialQuery = query; selected = 1 },
                            onOpenProfile = { selectedProfile = it }
                        )
                        1 -> FriendsContent(
                            requests = data.friendRequests,
                            session = session,
                            repository = repository,
                            initialQuery = friendsInitialQuery,
                            onRefresh = { reload() },
                            onOpenProfile = { selectedProfile = it },
                            onOpenChat = { openFriendChat(it) }
                        )
                        2 -> {
                            val active = openConversation
                            if (active == null) ChatsContent(data.conversations) { openConversation = it }
                            else ChatThreadContent(
                                session = session,
                                repository = repository,
                                conversation = active,
                                onBack = { openConversation = null },
                                onCall = { peerId, type ->
                                    activeCall = JSONObject().put("peer_id", peerId)
                                        .put("peer_name", active.optString("peer_name")).put("call_type", type)
                                }
                            )
                        }
                        else -> ProfileContent(data.profile, data.posts, session, repository, onRefresh = { reload() }, onLogout = onLogout)
                    }
                }
            }
        }
    }
    incomingCall?.let { call ->
        AlertDialog(
            onDismissRequest = { },
            title = { Text(if (call.optString("call_type") == "video") "Incoming video call" else "Incoming voice call", color = Navy) },
            text = { Text("A Maitri member is calling you.", color = Muted) },
            confirmButton = {
                TextButton(onClick = {
                    activeCall = JSONObject().put("peer_id", call.optString("caller_id")).put("peer_name", "Maitri member")
                        .put("call_type", call.optString("call_type", "voice")).put("incoming_call_id", call.optString("id"))
                    incomingCall = null
                }) { Text("Accept") }
            },
            dismissButton = {
                TextButton(onClick = {
                    scope.launch { runCatching { callSignaling.setStatus(session, call.optString("id"), "rejected") }; incomingCall = null }
                }) { Text("Decline") }
            },
            containerColor = Cream
        )
    }
    selectedProfile?.let { PublicProfileDialog(it, session, repository) { selectedProfile = null } }

}

@Composable
private fun DashboardHeader(
    title: String,
    onRefresh: () -> Unit,
    onCheckUpdates: () -> Unit,
    updateChecking: Boolean
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color(0xFFFFFEFB),
        shadowElevation = 1.dp
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(15.dp),
                color = Color(0xFFEAF0E8),
                modifier = Modifier.size(44.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.launcher_lotus_foreground),
                    contentDescription = "Maitri lotus logo",
                    modifier = Modifier.padding(5.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text("मैत्री  MAITRI", color = Navy, fontWeight = FontWeight.Bold, fontSize = 17.sp, letterSpacing = .2.sp)
                Text(title, color = Muted, fontSize = 11.sp)
            }
            IconButton(onClick = onCheckUpdates, enabled = !updateChecking) {
                if (updateChecking) CircularProgressIndicator(Modifier.size(19.dp), color = Gold, strokeWidth = 2.dp)
                else Icon(Icons.Default.SystemUpdateAlt, "Check for app updates", tint = Muted)
            }
            IconButton(onClick = onRefresh) {
                Icon(Icons.Default.Refresh, "Refresh", tint = Navy)
            }
        }
    }
}

@Composable
private fun HomeContent(
    data: DashboardSnapshot,
    session: AuthSession,
    repository: DashboardRepository,
    onRefresh: () -> Unit,
    onSearchFriends: (String) -> Unit,
    onOpenProfile: (JSONObject) -> Unit
) {
    var friendQuery by remember { mutableStateOf("") }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(26.dp),
                color = Navy
            ) {
                Box(
                    Modifier.background(Brush.linearGradient(listOf(Color(0xFF24483F), Color(0xFF527B6A))))
                        .padding(horizontal = 20.dp, vertical = 22.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("नमो बुद्धाय  🙏", color = Color(0xFFE8C58E), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = .5.sp)
                        Text("A little more kindness.\nA little more connection.", color = Color.White, fontSize = 23.sp, lineHeight = 29.sp, fontWeight = FontWeight.SemiBold)
                        Text("Your Maitri community is here.", color = Color.White.copy(alpha = .78f), fontSize = 12.sp)
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = friendQuery, onValueChange = { friendQuery = it },
                    modifier = Modifier.weight(1f).height(52.dp), singleLine = true, shape = RoundedCornerShape(14.dp),
                    placeholder = { Text("Search friends") },
                    leadingIcon = { Icon(Icons.Default.Search, null, tint = Navy, modifier = Modifier.size(19.dp)) },
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp))
                FilledIconButton(onClick = { onSearchFriends(friendQuery.trim()) }, modifier = Modifier.size(48.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = Navy)) {
                    Icon(Icons.Default.Search, "Search friends", tint = Color.White)
                }
            }
        }
        item {
        }
        item { SectionHeading("Posts", "Updates from your Maitri community") }
        if (data.posts.isEmpty()) {
            item { EmptyCard(Icons.Default.DynamicFeed, "Your feed is waiting", "Be the first to share a thought, photo or moment.") }
        } else {
            items(data.posts, key = { it.optString("id") }) { post ->
                PostCard(post, session, data.profile, repository, onOpenProfile, onRefresh)
            }
        }
        item { Text("A community rooted in friendship and compassion", color = Muted, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) }
    }
}

@Composable
private fun StatCard(label: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier) {
    Card(modifier, shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(12.dp)) {
            Icon(icon, null, tint = Gold, modifier = Modifier.size(20.dp))
            Spacer(Modifier.height(8.dp))
            Text(value, color = Navy, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Text(label, color = Muted, fontSize = 10.sp)
        }
    }
}

@Composable
private fun Shortcut(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Card(modifier.clickable(onClick = onClick), shape = RoundedCornerShape(15.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFF0E8FF))) {
        Column(Modifier.padding(vertical = 13.dp, horizontal = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = Navy, modifier = Modifier.size(22.dp))
            Spacer(Modifier.height(6.dp))
            Text(label, color = Navy, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun SectionHeading(title: String, subtitle: String) {
    Column {
        Text(title, color = Navy, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(subtitle, color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun PostCard(post: JSONObject, session: AuthSession, currentProfile: JSONObject, repository: DashboardRepository, onOpenProfile: (JSONObject) -> Unit, onRefresh: () -> Unit) {
    val currentUserId = session.userId
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var clockNow by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            clockNow = System.currentTimeMillis()
        }
    }
    val likes = post.optJSONArray("likes")
    val mine = (0 until (likes?.length() ?: 0)).mapNotNull { likes?.optJSONObject(it) }.firstOrNull { it.optString("user_id") == currentUserId }?.optString("reaction").orEmpty().ifBlank { "" }
    var selectedReaction by remember(post.optString("id")) { mutableStateOf(mine) }
    var reactionCount by remember(post.optString("id")) { mutableIntStateOf(likes?.length() ?: 0) }
    val comments = post.optJSONArray("comments")
    var commentCount by remember(post.optString("id")) { mutableIntStateOf(comments?.length() ?: 0) }
    var showComments by remember { mutableStateOf(false) }
    var fullScreenImage by remember { mutableStateOf<String?>(null) }
    var imageScale by remember { mutableFloatStateOf(1f) }
    var imageOffsetX by remember { mutableFloatStateOf(0f) }
    var imageOffsetY by remember { mutableFloatStateOf(0f) }
    var commentText by remember { mutableStateOf("") }
    var commentBusy by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var showReactionPicker by remember { mutableStateOf(false) }
    var showPostMenu by remember { mutableStateOf(false) }
    var showEditPost by remember { mutableStateOf(false) }
    var confirmDeletePost by remember { mutableStateOf(false) }
    var postBusy by remember { mutableStateOf(false) }
    var editedBody by remember(post.optString("id")) { mutableStateOf(post.optString("body")) }
    val author = post.optJSONObject("author") ?: post.optJSONObject("profiles")
    val isOwnPost = post.optString("author_id") == currentUserId
    val name = author?.optString("display_name").orEmpty().ifBlank { if (isOwnPost) currentProfile.optString("display_name") else "" }.ifBlank { author?.optString("username").orEmpty().ifBlank { if (isOwnPost) currentProfile.optString("username").ifBlank { "Maitri member" } else "Maitri member" } }
    val avatar = author?.optString("avatar_display_url").orEmpty().ifBlank { author?.optString("avatar_url").orEmpty() }.ifBlank { if (isOwnPost) currentProfile.optString("avatar_display_url").ifBlank { currentProfile.optString("avatar_url") } else "" }
    val body = post.optString("body")
    val attachments = post.optJSONArray("attachments")
    val imageAttachments = (0 until (attachments?.length() ?: 0)).mapNotNull { index ->
        attachments?.optJSONObject(index)?.let { item ->
            val mime = item.optString("mime_type")
            val url = item.optString("signed_url")
            if (mime.startsWith("image/") && url.isNotBlank()) item else null
        }
    }
    val imagePagerState = rememberPagerState(pageCount = { imageAttachments.size })
    val textOnly = (attachments == null || attachments.length() == 0) && body.isNotBlank()
    val variant = post.optString("id").hashCode().ushr(1) % 3
    val paper = when (variant) { 0 -> Color.White; 1 -> Color(0xFFF1F4EC); else -> Color(0xFFFAF0E4) }
    val reactionOptions = listOf("👍" to "thumbs_up", "❤️" to "love", "😂" to "laugh", "😭" to "sad", "😘" to "kiss", "🔥" to "fire")
    val reactionEmoji = reactionOptions.firstOrNull { it.second == selectedReaction }?.first ?: "☺"
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(if (textOnly) 25.dp else 20.dp), colors = CardDefaults.cardColors(containerColor = paper), elevation = CardDefaults.cardElevation(1.dp)) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 13.dp, top = 15.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = Navy.copy(alpha = .1f), modifier = Modifier.size(42.dp).clickable { author?.let(onOpenProfile) }) {
                    if (avatar.isNotBlank()) AsyncImage(model = avatar, contentDescription = "Post author profile picture", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Person, null, tint = Navy) }
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).clickable { author?.let(onOpenProfile) }) {
                    Text(name, color = Navy, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text("@${author?.optString("username").orEmpty().ifBlank { if (isOwnPost) currentProfile.optString("username") else "maitri_member" }}  ·  ${formatSocialTimestamp(post.optString("created_at"), clockNow)}", color = Muted, fontSize = 10.sp)
                }
                if (isOwnPost) {
                    Box {
                        IconButton(onClick = { showPostMenu = true }) { Icon(Icons.Default.MoreVert, "Post options", tint = Muted) }
                        DropdownMenu(expanded = showPostMenu, onDismissRequest = { showPostMenu = false }) {
                            DropdownMenuItem(text = { Text("Edit post") }, leadingIcon = { Icon(Icons.Default.Edit, null) },
                                onClick = { showPostMenu = false; editedBody = body; showEditPost = true })
                            DropdownMenuItem(text = { Text("Delete post", color = Color(0xFFB3261E)) },
                                leadingIcon = { Icon(Icons.Default.Delete, null, tint = Color(0xFFB3261E)) },
                                onClick = { showPostMenu = false; confirmDeletePost = true })
                        }
                    }
                }
            }
            if (body.isNotBlank()) {
                if (textOnly) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 17.dp, vertical = 6.dp)) {
                        if (variant == 1) Text("✦  A THOUGHT TO SHARE", color = Color(0xFF527B6A), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        if (variant == 2) Text("A LITTLE MOMENT", color = Color(0xFFB47B4C), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        Text(body, color = Color(0xFF26364A), fontSize = if (body.length < 100) 21.sp else 16.sp, lineHeight = if (body.length < 100) 29.sp else 24.sp, fontWeight = if (body.length < 100) FontWeight.Medium else FontWeight.Normal, modifier = Modifier.padding(top = 5.dp, bottom = 17.dp))
                    }
                } else Text(body, color = Color(0xFF26364A), fontSize = 14.sp, lineHeight = 21.sp, modifier = Modifier.padding(horizontal = 17.dp, vertical = 7.dp))
            }
            if (imageAttachments.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalPager(
                        state = imagePagerState,
                        modifier = Modifier.fillMaxWidth().height(300.dp),
                        pageSpacing = 8.dp
                    ) { page ->
                        val image = imageAttachments[page]
                        val url = image.optString("signed_url")
                        AsyncImage(
                            model = url,
                            contentDescription = image.optString("file_name").ifBlank { "Post image ${page + 1}" },
                            modifier = Modifier.fillMaxSize()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable {
                                    fullScreenImage = url
                                    imageScale = 1f
                                    imageOffsetX = 0f
                                    imageOffsetY = 0f
                                },
                            contentScale = ContentScale.Crop
                        )
                    }
                    if (imageAttachments.size > 1) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                            repeat(imageAttachments.size) { page ->
                                Box(
                                    Modifier.padding(horizontal = 3.dp).size(if (imagePagerState.currentPage == page) 8.dp else 6.dp)
                                        .clip(CircleShape)
                                        .background(if (imagePagerState.currentPage == page) Navy else Muted.copy(alpha = .35f))
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text("${imagePagerState.currentPage + 1}/${imageAttachments.size}", color = Muted, fontSize = 10.sp)
                        }
                    }
                }
            }
            if (attachments != null && attachments.length() > 0) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    for (index in 0 until attachments.length()) {
                        val attachment = attachments.optJSONObject(index) ?: continue
                        val mime = attachment.optString("mime_type")
                        val url = attachment.optString("signed_url")
                        if (!mime.startsWith("image/") && url.isNotBlank()) {
                            TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), mime)) }) {
                                Icon(if (mime.startsWith("video/")) Icons.Default.PlayCircle else Icons.Default.AttachFile, null)
                                Text(attachment.optString("file_name").ifBlank { "Open attachment" })
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (reactionCount > 0) { Text("❤️", fontSize = 12.sp); Text("  $reactionCount reactions", color = Muted, fontSize = 10.sp) }
                Spacer(Modifier.weight(1f))
                Text("$commentCount comments", color = Muted, fontSize = 10.sp, modifier = Modifier.clickable { showComments = true })
            }
            HorizontalDivider(color = Color(0xFFECECF0))
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                Box {
                    TextButton(onClick = { showReactionPicker = true }) {
                        Text(reactionEmoji, fontSize = 19.sp); Spacer(Modifier.width(4.dp)); Text(if (selectedReaction.isBlank()) "React" else "Reacted", color = if (selectedReaction.isBlank()) Muted else Color(0xFFCA4B54), fontSize = 11.sp)
                    }
                    DropdownMenu(expanded = showReactionPicker, onDismissRequest = { showReactionPicker = false }) {
                        reactionOptions.forEach { option ->
                            DropdownMenuItem(text = { Text(option.first, fontSize = 22.sp) }, onClick = {
                                showReactionPicker = false
                                val old = selectedReaction
                                val next = if (old == option.second) "" else option.second
                                selectedReaction = next
                                reactionCount = (reactionCount + if (old.isBlank() && next.isNotBlank()) 1 else if (old.isNotBlank() && next.isBlank()) -1 else 0).coerceAtLeast(0)
                                scope.launch { runCatching { repository.setReaction(session, post.optString("id"), if (next.isBlank()) null else next) }.onFailure { selectedReaction = old; actionError = it.message ?: "Could not save reaction." } }
                            })
                        }
                    }
                }
                TextButton(onClick = { showComments = true }) { Icon(Icons.Default.ModeComment, null, tint = Muted, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(4.dp)); Text("Comment", color = Muted, fontSize = 11.sp) }
                TextButton(onClick = {
                    val share = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, "${post.optString("body")}\n\nJoin me on Maitri: https://github.com/digitalfoxstudios001/maitri/releases/latest") }
                    context.startActivity(Intent.createChooser(share, "Share Maitri post"))
                }) { Icon(Icons.Default.Share, null, tint = Muted, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(4.dp)); Text("Share", color = Muted, fontSize = 11.sp) }
            }
            actionError?.let { Text(it, color = Color(0xFF9C3D32), fontSize = 10.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) }
        }
    }
    if (showEditPost) {
        AlertDialog(onDismissRequest = { if (!postBusy) showEditPost = false },
            title = { Text("Edit post", color = Navy, fontWeight = FontWeight.Bold) },
            text = { OutlinedTextField(editedBody, { editedBody = it.take(5000) }, modifier = Modifier.fillMaxWidth(),
                minLines = 3, maxLines = 7, label = { Text("Caption") }) },
            confirmButton = { TextButton(enabled = !postBusy && editedBody.trim().isNotBlank(), onClick = {
                postBusy = true
                scope.launch {
                    runCatching { repository.updatePost(session, post.optString("id"), editedBody) }
                        .onSuccess { showEditPost = false; onRefresh() }
                        .onFailure { actionError = it.message ?: "Could not update this post." }
                    postBusy = false
                }
            }) { Text(if (postBusy) "Saving…" else "Save") } },
            dismissButton = { TextButton(enabled = !postBusy, onClick = { showEditPost = false }) { Text("Cancel") } },
            containerColor = Cream)
    }
    if (confirmDeletePost) {
        AlertDialog(onDismissRequest = { if (!postBusy) confirmDeletePost = false },
            title = { Text("Delete this post?", color = Navy, fontWeight = FontWeight.Bold) },
            text = { Text("This will permanently delete your post and its attached media.") },
            confirmButton = { TextButton(enabled = !postBusy, onClick = {
                postBusy = true
                scope.launch {
                    runCatching { repository.deletePost(session, post.optString("id")) }
                        .onSuccess { confirmDeletePost = false; onRefresh() }
                        .onFailure { actionError = it.message ?: "Could not delete this post." }
                    postBusy = false
                }
            }) { Text(if (postBusy) "Deleting…" else "Delete", color = Color(0xFFB3261E)) } },
            dismissButton = { TextButton(enabled = !postBusy, onClick = { confirmDeletePost = false }) { Text("Cancel") } },
            containerColor = Cream)
    }
    fullScreenImage?.let { imageUrl ->
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { fullScreenImage = null },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false
            )
        ) {
            Box(
                Modifier.fillMaxSize().background(Color.Black)
            ) {
                AsyncImage(
                    model = imageUrl,
                    contentDescription = "Full-screen post image. Pinch to zoom.",
                    modifier = Modifier.fillMaxSize()
                        .pointerInput(imageUrl) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                imageScale = (imageScale * zoom).coerceIn(1f, 5f)
                                imageOffsetX += pan.x
                                imageOffsetY += pan.y
                            }
                        }
                        .graphicsLayer {
                            scaleX = imageScale
                            scaleY = imageScale
                            translationX = imageOffsetX
                            translationY = imageOffsetY
                        },
                    contentScale = ContentScale.Fit
                )
                Surface(
                    modifier = Modifier.align(Alignment.TopEnd).padding(18.dp).size(44.dp)
                        .clickable { fullScreenImage = null },
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = .62f)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Close, contentDescription = "Close full-screen image", tint = Color.White)
                    }
                }
                Text(
                    "Pinch to zoom · Tap × to close",
                    color = Color.White.copy(alpha = .8f),
                    fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp)
                )
            }
        }
    }
    if (showComments) {
        AlertDialog(
            onDismissRequest = { if (!commentBusy) showComments = false },
            title = { Text("Comments", color = Navy, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (comments == null || comments.length() == 0) {
                        Text("Be the first to comment.", color = Muted, fontSize = 12.sp)
                    } else {
                        Column(Modifier.heightIn(max = 220.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                            for (index in 0 until comments.length()) {
                                val comment = comments.optJSONObject(index) ?: continue
                                val authorName = comment.optJSONObject("author")?.optString("display_name").orEmpty()
                                    .ifBlank { comment.optJSONObject("author")?.optString("username").orEmpty().ifBlank { "Maitri member" } }
                                Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                                    Text(authorName, color = Navy, fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                                    Text(comment.optString("body"), color = Muted, fontSize = 12.sp)
                                }
                                HorizontalDivider(color = Color(0xFFE9E2D4))
                            }
                        }
                    }
                    OutlinedTextField(
                        value = commentText, onValueChange = { commentText = it },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Write a comment") },
                        maxLines = 3
                    )
                    if (commentBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    actionError?.let { Text(it, color = Color(0xFF9C3D32), fontSize = 10.sp) }
                }
            },
            confirmButton = {
                TextButton(enabled = commentText.isNotBlank() && !commentBusy, onClick = {
                    commentBusy = true
                    scope.launch {
                        runCatching { repository.addComment(session, post.optString("id"), commentText) }
                            .onSuccess { commentCount += 1; commentText = ""; showComments = false }
                            .onFailure { actionError = it.message ?: "Could not add comment." }
                        commentBusy = false
                    }
                }) { Text("Post comment") }
            },
            dismissButton = { TextButton(onClick = { showComments = false }) { Text("Close") } },
            containerColor = Cream
        )
    }

}

@Composable
private fun FriendsContent(
    requests: List<JSONObject>,
    session: AuthSession,
    repository: DashboardRepository,
    initialQuery: String,
    onRefresh: () -> Unit,
    onOpenProfile: (JSONObject) -> Unit,
    onOpenChat: (JSONObject) -> Unit
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(initialQuery) }
    var results by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var suggestions by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var busy by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(if (initialQuery.isNotBlank()) 2 else 0) }
    val incoming = requests.filter { it.optString("receiver_id") == session.userId && it.optString("status") == "pending" }
    val outgoing = requests.filter { it.optString("sender_id") == session.userId && it.optString("status") == "pending" }
    val friends = requests.filter { it.optString("status") == "accepted" }
    val relations = requests.asReversed().associateBy { if (it.optString("sender_id") == session.userId) it.optString("receiver_id") else it.optString("sender_id") }

    fun searchMembers() {
        val term = query.trim()
        if (term.length < 2) { results = emptyList(); return }
        scope.launch {
            searching = true
            error = null
            runCatching { repository.searchProfiles(session, term) }
                .onSuccess { results = it }
                .onFailure { error = it.message ?: "Member search failed." }
            searching = false
        }
    }
    LaunchedEffect(query) { delay(350); searchMembers() }
    LaunchedEffect(session.userId) {
        runCatching { repository.suggestedProfiles(session) }.onSuccess { suggestions = it }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionHeading("Friends", "Find people and manage your connections") }
        item {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
                singleLine = true, shape = RoundedCornerShape(16.dp),
                label = { Text("Search by name or @username") },
                leadingIcon = { Icon(Icons.Default.Search, null) }
            )
            if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = Color(0xFFB3261E), fontSize = 11.sp) }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("Friends ${friends.size}") })
                FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("Requests ${incoming.size + outgoing.size}") })
                FilterChip(selected = tab == 2, onClick = { tab = 2 }, label = { Text("Suggestions") })
            }
        }
        if (query.trim().length >= 2) {
            item { Text("Search results", color = Navy, fontWeight = FontWeight.Bold) }
            if (!searching && results.isEmpty() && error == null) item { EmptyCard(Icons.Default.PersonSearch, "No members found", "Try another name or username.") }
            items(results, key = { "search-" + it.optString("id") }) { person ->
                val id = person.optString("id")
                val rel = relations[id]
                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { onOpenProfile(person) }) {
                            Text(person.optString("display_name", "Maitri member"), color = Navy, fontWeight = FontWeight.Bold)
                            Text("@${person.optString("username")}", color = Muted, fontSize = 10.sp)
                        }
                        when (rel?.optString("status")) {
                            "accepted" -> TextButton(onClick = { onOpenChat(person) }) { Text("Message") }
                            "pending" -> if (rel.optString("receiver_id") == session.userId) {
                                TextButton(enabled = busy != id, onClick = {
                                    busy = id
                                    scope.launch {
                                        runCatching { repository.respondToFriendRequest(session, rel.optString("id"), "accepted") }
                                            .onSuccess { notice = "Friend request accepted."; onRefresh() }
                                            .onFailure { notice = it.message }
                                        busy = null
                                    }
                                }) { Text("Accept") }
                            } else Text("Requested", color = Muted, fontSize = 11.sp)
                            else -> Button(enabled = busy != id, onClick = {
                                busy = id
                                scope.launch {
                                    runCatching { repository.sendFriendRequest(session, id) }
                                        .onSuccess { notice = "Friend request sent."; onRefresh(); searchMembers() }
                                        .onFailure { notice = it.message }
                                    busy = null
                                }
                            }) { Text(if (busy == id) "Sending…" else "Add friend") }
                        }
                    }
                }
            }
        }
        if (tab == 0) {
            item { Text("Your friends", color = Navy, fontWeight = FontWeight.Bold) }
            if (friends.isEmpty()) item { EmptyCard(Icons.Default.Groups, "No friends yet", "Accept a request or add someone from suggestions.") }
            items(friends, key = { "friend-" + it.optString("id") }) { relation ->
                val person = if (relation.optString("sender_id") == session.userId) relation.optJSONObject("receiver") ?: JSONObject() else relation.optJSONObject("sender") ?: JSONObject()
                Card(Modifier.fillMaxWidth().clickable { onOpenChat(person) }, shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(1.dp)) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(shape = CircleShape, color = Color(0xFFE8EDF5), modifier = Modifier.size(44.dp)) {
                            val avatar = person.optString("avatar_display_url").ifBlank { person.optString("avatar_url") }
                            if (avatar.isNotBlank()) AsyncImage(avatar, "Friend profile", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            else Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Person, null, tint = Navy) }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(person.optString("display_name", "Maitri member"), color = Navy, fontWeight = FontWeight.Bold)
                            Text("@${person.optString("username")} · Tap to chat", color = Muted, fontSize = 10.sp)
                        }
                        Icon(Icons.Default.ChatBubbleOutline, "Open chat", tint = Navy)
                    }
                }
            }
        } else if (tab == 1) {
            item { Text("Incoming requests", color = Navy, fontWeight = FontWeight.Bold) }
            if (incoming.isEmpty()) item { EmptyCard(Icons.Default.PersonAdd, "No new requests", "New friend requests appear here.") }
            items(incoming, key = { "incoming-" + it.optString("id") }) { req ->
                val person = req.optJSONObject("sender") ?: JSONObject()
                Row(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(16.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable { onOpenProfile(person) }) { Text(person.optString("display_name", "Maitri member"), color = Navy, fontWeight = FontWeight.SemiBold); Text("@${person.optString("username")}", color = Muted, fontSize = 10.sp) }
                    TextButton(enabled = busy != req.optString("id"), onClick = {
                        busy = req.optString("id")
                        scope.launch { runCatching { repository.respondToFriendRequest(session, req.optString("id"), "accepted") }.onSuccess { notice = "Request accepted."; onRefresh() }.onFailure { notice = it.message }; busy = null }
                    }) { Text("Accept") }
                    TextButton(enabled = busy != req.optString("id"), onClick = {
                        busy = req.optString("id")
                        scope.launch { runCatching { repository.respondToFriendRequest(session, req.optString("id"), "declined") }.onSuccess { notice = "Request declined."; onRefresh() }.onFailure { notice = it.message }; busy = null }
                    }) { Text("Decline") }
                }
            }
            item { Text("Sent requests", color = Navy, fontWeight = FontWeight.Bold) }
            if (outgoing.isEmpty()) item { EmptyCard(Icons.Default.Send, "No pending sent requests", "Requests you send appear here.") }
            items(outgoing, key = { "outgoing-" + it.optString("id") }) { req ->
                val person = req.optJSONObject("receiver") ?: JSONObject()
                Row(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(16.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(person.optString("display_name", "Maitri member"), color = Navy); Text("@${person.optString("username")}", color = Muted, fontSize = 10.sp) }
                    TextButton(enabled = busy != req.optString("id"), onClick = {
                        busy = req.optString("id")
                        scope.launch { runCatching { repository.respondToFriendRequest(session, req.optString("id"), "cancelled") }.onSuccess { notice = "Request cancelled."; onRefresh() }.onFailure { notice = it.message }; busy = null }
                    }) { Text("Cancel") }
                }
            }
        } else {
            item { Text("Suggested friends", color = Navy, fontWeight = FontWeight.Bold) }
            if (suggestions.isEmpty()) item { EmptyCard(Icons.Default.Explore, "No suggestions yet", "New members will appear here as they join Maitri.") }
            items(suggestions, key = { "suggest-" + it.optString("id") }) { person ->
                Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { onOpenProfile(person) }) {
                            Text(person.optString("display_name", "Maitri member"), color = Navy, fontWeight = FontWeight.Bold)
                            Text("@${person.optString("username")}", color = Muted, fontSize = 10.sp)
                        }
                        Button(enabled = busy != person.optString("id"), onClick = {
                            busy = person.optString("id")
                            scope.launch {
                                runCatching { repository.sendFriendRequest(session, person.optString("id")) }
                                    .onSuccess { notice = "Friend request sent."; suggestions = suggestions.filterNot { it.optString("id") == person.optString("id") }; onRefresh() }
                                    .onFailure { notice = it.message }
                                busy = null
                            }
                        }) { Text("Add friend") }
                    }
                }
            }
        }
        notice?.let { item { Text(it, color = Green, fontSize = 11.sp) } }
    }
}

@Composable
private fun PublicProfileDialog(profile: JSONObject, session: AuthSession, repository: DashboardRepository, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onClose, title = { Text("Member profile", color = Navy) },
        text = { Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val photo = profile.optString("avatar_display_url").ifBlank { profile.optString("avatar_url") }
            if (photo.isNotBlank()) AsyncImage(photo, "Profile picture", Modifier.size(84.dp).clip(CircleShape), contentScale = ContentScale.Crop)
            else Icon(Icons.Default.AccountCircle, null, Modifier.size(84.dp), tint = Gold)
            Text(profile.optString("display_name", "Maitri member"), color = Navy, fontWeight = FontWeight.Bold)
            Text("@" + profile.optString("username"), color = Muted)
            Text(profile.optString("bio"), color = Navy)
            listOf(
                "Date of birth" to if (profile.optBoolean("show_date_of_birth")) profile.optString("date_of_birth") else "",
                "Anniversary" to if (profile.optBoolean("show_anniversary_date")) profile.optString("anniversary_date") else "",
                "Relationship" to if (profile.optBoolean("show_relationship_status")) profile.optString("relationship_status") + if (profile.optString("partner_name").isNotBlank()) " · " + profile.optString("partner_name") else "" else "",
                "Hometown" to if (profile.optBoolean("show_hometown")) profile.optString("hometown") else "",
                "Current city" to if (profile.optBoolean("show_current_city")) profile.optString("current_city") else "",
                "Education" to if (profile.optBoolean("show_education")) profile.optString("education") else "",
                "Work" to if (profile.optBoolean("show_work")) profile.optString("work") else "",
                "Interests" to if (profile.optBoolean("show_interests")) profile.optString("interests") else ""
            ).filter { it.second.isNotBlank() && it.second != "null" }.forEach { (label, value) ->
                Text("$label: $value", color = Muted, fontSize = 11.sp)
            }
            message?.let { Text(it, color = Green) }
        } },
        confirmButton = {
            if (profile.optString("id") == session.userId) {
                TextButton(onClick = onClose) { Text("Your profile") }
            } else {
                TextButton(enabled = !busy, onClick = { busy = true; scope.launch { runCatching { repository.sendFriendRequest(session, profile.optString("id")) }.onSuccess { message = "Friend request sent." }.onFailure { message = it.message }; busy = false } }) { Text(if (busy) "Sending…" else "Add friend") }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } }, containerColor = Cream)
}

@Composable
private fun ChatsContent(conversations: List<JSONObject>, onOpen: (JSONObject) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { SectionHeading("Chats", "Private conversations with your friends") }
        if (conversations.isEmpty()) item { EmptyCard(Icons.Default.Forum, "No conversations yet", "Open Friends and tap a friend to start chatting.") }
        items(conversations, key = { it.optString("conversation_id") }) { row ->
            Card(Modifier.fillMaxWidth().clickable { onOpen(row) }, shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(1.dp)) {
                Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                    val avatar = row.optString("peer_avatar_display_url")
                    Surface(shape = CircleShape, color = Color(0xFFE8EDF5), modifier = Modifier.size(50.dp)) {
                        if (avatar.isNotBlank()) AsyncImage(avatar, "Friend profile", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        else Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Person, null, tint = Navy) }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(row.optString("peer_name").ifBlank { "Maitri friend" }, color = Navy, fontWeight = FontWeight.Bold)
                        Text(row.optString("last_message").ifBlank { "Tap to start a conversation" }, color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(formatSocialTimestamp(row.optString("last_message_at").ifBlank { row.optString("created_at") }), color = Blue, fontSize = 9.sp)
                    }
                    Icon(Icons.Default.ChevronRight, null, tint = Muted)
                }
            }
        }
    }
}

@Composable
private fun ChatThreadContent(
    session: AuthSession,
    repository: DashboardRepository,
    conversation: JSONObject,
    onBack: () -> Unit,
    onCall: (String, String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val chatId = conversation.optString("conversation_id")
    val peerId = conversation.optString("peer_id")
    val title = conversation.optString("peer_name").ifBlank { "Maitri friend" }
    var messages by remember(chatId) { mutableStateOf<List<JSONObject>>(emptyList()) }
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var showAttachmentMenu by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    suspend fun loadNow() {
        runCatching { repository.loadMessages(session, chatId) }
            .onSuccess { messages = it; errorText = null }
            .onFailure { errorText = it.message ?: "Could not load messages." }
    }
    fun refreshMessages() { scope.launch { loadNow() } }
    val attachmentMimeTypes = arrayOf("image/*", "video/*", "application/pdf", "text/plain", "application/msword", "application/vnd.openxmlformats-officedocument.wordprocessingml.document")
    val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                runCatching { repository.sendMessageAttachment(session, chatId, draft, context, uri) }
                    .onSuccess { draft = ""; refreshMessages() }
                    .onFailure { errorText = it.message ?: "Attachment could not be sent." }
                busy = false
            }
        }
    }
    val chatStoragePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        attachmentPicker.launch(arrayOf("image/*"))
    }
    LaunchedEffect(chatId) {
        loadNow()
        while (true) { delay(2500); loadNow() }
    }
    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex) }
    Column(Modifier.fillMaxSize().background(Cream)) {
        Row(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 5.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back", tint = Navy) }
            Column(Modifier.weight(1f)) {
                Text(title, color = Navy, fontWeight = FontWeight.Bold)
                Text("Maitri friend", color = Muted, fontSize = 10.sp)
            }
            IconButton(onClick = { onCall(peerId, "voice") }) { Icon(Icons.Default.Call, "Voice call", tint = Green) }
            IconButton(onClick = { onCall(peerId, "video") }) { Icon(Icons.Default.Videocam, "Video call", tint = Navy) }
        }
        HorizontalDivider(color = Navy.copy(alpha = .1f))
        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            if (messages.isEmpty()) item { Text("Say hello and start your conversation.", color = Muted, modifier = Modifier.fillMaxWidth().padding(24.dp)) }
            items(messages, key = { it.optString("id") }) { msg ->
                val mine = msg.optString("sender_id") == session.userId
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                    Surface(color = if (mine) Navy else Color.White, shape = RoundedCornerShape(18.dp), shadowElevation = 1.dp, modifier = Modifier.widthIn(max = 310.dp)) {
                        Column(Modifier.padding(horizontal = 13.dp, vertical = 9.dp)) {
                            val mediaUrl = msg.optString("media_url")
                            val mime = msg.optString("media_type")
                            if (mediaUrl.isNotBlank() && mime.startsWith("image/")) AsyncImage(mediaUrl, msg.optString("file_name"), Modifier.fillMaxWidth().heightIn(max = 230.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                            else if (mediaUrl.isNotBlank()) TextButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(mediaUrl), mime.ifBlank { "*/*" }).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } }) { Icon(Icons.Default.AttachFile, null); Text(msg.optString("file_name").ifBlank { "Open attachment" }) }
                            if (msg.optString("body").isNotBlank()) Text(msg.optString("body"), color = if (mine) Color.White else Navy, fontSize = 14.sp)
                            Text(formatSocialTimestamp(msg.optString("created_at")), color = if (mine) Color.White.copy(alpha = .7f) else Muted, fontSize = 9.sp, modifier = Modifier.align(Alignment.End).padding(top = 5.dp))
                        }
                    }
                }
            }
        }
        errorText?.let { Text(it, color = Color(0xFF9C3D32), fontSize = 11.sp, modifier = Modifier.padding(horizontal = 12.dp)) }
        Row(Modifier.fillMaxWidth().background(Color.White).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                IconButton(enabled = !busy, onClick = { showAttachmentMenu = true }) {
                    Icon(Icons.Default.AttachFile, "Attach photo, video or file", tint = Navy)
                }
                DropdownMenu(expanded = showAttachmentMenu, onDismissRequest = { showAttachmentMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Photo") }, leadingIcon = { Icon(Icons.Default.Photo, null) },
                        onClick = {
                            showAttachmentMenu = false
                            if (Build.VERSION.SDK_INT <= 32 && context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) chatStoragePermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
                            else attachmentPicker.launch(arrayOf("image/*"))
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Video") }, leadingIcon = { Icon(Icons.Default.VideoLibrary, null) },
                        onClick = { showAttachmentMenu = false; attachmentPicker.launch(arrayOf("video/*")) }
                    )
                    DropdownMenuItem(
                        text = { Text("Document") }, leadingIcon = { Icon(Icons.Default.InsertDriveFile, null) },
                        onClick = { showAttachmentMenu = false; attachmentPicker.launch(arrayOf("application/pdf", "text/plain", "application/msword", "application/vnd.openxmlformats-officedocument.wordprocessingml.document")) }
                    )
                }
            }
            OutlinedTextField(value = draft, onValueChange = { draft = it }, modifier = Modifier.weight(1f), placeholder = { Text("Message") }, maxLines = 4, enabled = !busy, shape = RoundedCornerShape(22.dp))
            Spacer(Modifier.width(7.dp))
            FilledIconButton(enabled = draft.isNotBlank() && !busy, onClick = {
                val outgoing = draft
                busy = true
                scope.launch {
                    runCatching { repository.sendMessage(session, chatId, outgoing) }
                        .onSuccess { draft = ""; loadNow() }
                        .onFailure { errorText = it.message ?: "Message could not be sent." }
                    busy = false
                }
            }) { if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White) else Icon(Icons.Default.Send, "Send") }
        }
    }
}

@Composable
private fun ProfileContent(
    profile: JSONObject,
    posts: List<JSONObject>,
    session: AuthSession,
    repository: DashboardRepository,
    onRefresh: () -> Unit,
    onLogout: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appDownloadUrl = "https://github.com/digitalfoxstudios001/maitri/releases/latest"
    val photoUrl = profile.optString("avatar_display_url").ifBlank {
        profile.optString("avatar_url").ifBlank { session.googlePhotoUrl }
    }
    val fullName = profile.optString("display_name").ifBlank { session.fullName.ifBlank { session.email.substringBefore("@") } }
    var showSettings by remember { mutableStateOf(false) }
    var showPhotoOptions by remember { mutableStateOf(false) }
    var showLogoutConfirm by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var bio by remember(profile.optString("bio")) { mutableStateOf(profile.optString("bio")) }
    var privateProfile by remember(profile.optBoolean("is_private")) { mutableStateOf(profile.optBoolean("is_private")) }
    var language by remember(profile.optString("preferred_language")) { mutableStateOf(profile.optString("preferred_language").ifBlank { "hi" }) }
    var dateOfBirth by remember(profile.optString("date_of_birth")) { mutableStateOf(profile.optString("date_of_birth").take(10).takeUnless { it == "null" }.orEmpty()) }
    var anniversaryDate by remember(profile.optString("anniversary_date")) { mutableStateOf(profile.optString("anniversary_date").take(10).takeUnless { it == "null" }.orEmpty()) }
    var relationshipStatus by remember(profile.optString("relationship_status")) { mutableStateOf(profile.optString("relationship_status")) }
    var partnerName by remember(profile.optString("partner_name")) { mutableStateOf(profile.optString("partner_name")) }
    var hometown by remember(profile.optString("hometown")) { mutableStateOf(profile.optString("hometown")) }
    var currentCity by remember(profile.optString("current_city")) { mutableStateOf(profile.optString("current_city")) }
    var education by remember(profile.optString("education")) { mutableStateOf(profile.optString("education")) }
    var work by remember(profile.optString("work")) { mutableStateOf(profile.optString("work")) }
    var interests by remember(profile.optString("interests")) { mutableStateOf(profile.optString("interests")) }
    var showDateOfBirth by remember(profile.optBoolean("show_date_of_birth")) { mutableStateOf(profile.optBoolean("show_date_of_birth")) }
    var showAnniversaryDate by remember(profile.optBoolean("show_anniversary_date")) { mutableStateOf(profile.optBoolean("show_anniversary_date")) }
    var showRelationshipStatus by remember(profile.optBoolean("show_relationship_status")) { mutableStateOf(profile.optBoolean("show_relationship_status")) }
    var showHometown by remember(profile.optBoolean("show_hometown")) { mutableStateOf(profile.optBoolean("show_hometown")) }
    var showCurrentCity by remember(profile.optBoolean("show_current_city")) { mutableStateOf(profile.optBoolean("show_current_city")) }
    var showEducation by remember(profile.optBoolean("show_education")) { mutableStateOf(profile.optBoolean("show_education")) }
    var showWork by remember(profile.optBoolean("show_work")) { mutableStateOf(profile.optBoolean("show_work")) }
    var showInterests by remember(profile.optBoolean("show_interests")) { mutableStateOf(profile.optBoolean("show_interests")) }
    var receiveBirthdayGreetings by remember(profile.optBoolean("receive_birthday_greetings")) { mutableStateOf(profile.optBoolean("receive_birthday_greetings")) }
    var receiveAnniversaryGreetings by remember(profile.optBoolean("receive_anniversary_greetings")) { mutableStateOf(profile.optBoolean("receive_anniversary_greetings")) }
    var galleryImages by remember { mutableStateOf<List<String>>(emptyList()) }
    var galleryPreview by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(session.userId, posts.size) {
        runCatching { repository.loadMyGallery(session) }
            .onSuccess { rows -> galleryImages = rows.mapNotNull { it.optString("signed_url").takeIf(String::isNotBlank) } }
    }

    val galleryPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            saving = true
            runCatching { repository.uploadAvatar(session, context, uri) }
                .onSuccess { message = "Profile photo updated."; onRefresh() }
                .onFailure { message = it.message ?: "Photo upload failed." }
            saving = false
        }
    }
    val profileStoragePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        galleryPicker.launch("image/*")
    }
    val cameraPicker = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) scope.launch {
            saving = true
            val bytes = ByteArrayOutputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
                out.toByteArray()
            }
            runCatching { repository.uploadAvatarBytes(session, bytes, "image/jpeg") }
                .onSuccess { message = "Profile photo updated."; onRefresh() }
                .onFailure { message = it.message ?: "Camera photo upload failed." }
            saving = false
        }
    }

    if (showPhotoOptions) {
        AlertDialog(
            onDismissRequest = { showPhotoOptions = false },
            title = { Text("Change profile picture", color = Navy) },
            text = { Text("Choose a photo from your gallery or take a new photo with your camera.") },
            confirmButton = {
                TextButton(onClick = {
                    showPhotoOptions = false
                    if (Build.VERSION.SDK_INT <= 32 && context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) profileStoragePermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
                    else galleryPicker.launch("image/*")
                }) { Text("Gallery") }
            },
            dismissButton = {
                TextButton(onClick = { showPhotoOptions = false; cameraPicker.launch(null) }) { Text("Camera") }
            },
            containerColor = Cream
        )
    }

    if (showSettings) {
        AlertDialog(
            onDismissRequest = { if (!saving) showSettings = false },
            title = { Text("Profile settings", color = Navy, fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.heightIn(max = 520.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = bio, onValueChange = { bio = it.take(500) },
                        label = { Text("About you") }, placeholder = { Text("Write a short introduction") },
                        modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Private profile", color = Navy, fontWeight = FontWeight.SemiBold)
                            Text("Only accepted friends should see private profile details.", color = Muted, fontSize = 11.sp)
                        }
                        Switch(checked = privateProfile, onCheckedChange = { privateProfile = it })
                    }
                    OutlinedTextField(dateOfBirth, { dateOfBirth = it.take(10) }, label = { Text("Date of birth (YYYY-MM-DD)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(anniversaryDate, { anniversaryDate = it.take(10) }, label = { Text("Anniversary date (YYYY-MM-DD)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(relationshipStatus, { relationshipStatus = it.take(40) }, label = { Text("Relationship status") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(partnerName, { partnerName = it.take(100) }, label = { Text("Partner name (optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(hometown, { hometown = it.take(120) }, label = { Text("Hometown") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(currentCity, { currentCity = it.take(120) }, label = { Text("Current city") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(education, { education = it.take(160) }, label = { Text("Education") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(work, { work = it.take(160) }, label = { Text("Work") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(interests, { interests = it.take(500) }, label = { Text("Interests and hobbies") }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 3)
                    Text("Choose which details friends and other members can see", color = Navy, fontWeight = FontWeight.SemiBold)
                    listOf(
                        "Show date of birth" to (showDateOfBirth to { value: Boolean -> showDateOfBirth = value }),
                        "Show anniversary" to (showAnniversaryDate to { value: Boolean -> showAnniversaryDate = value }),
                        "Show relationship" to (showRelationshipStatus to { value: Boolean -> showRelationshipStatus = value }),
                        "Show hometown" to (showHometown to { value: Boolean -> showHometown = value }),
                        "Show current city" to (showCurrentCity to { value: Boolean -> showCurrentCity = value }),
                        "Show education" to (showEducation to { value: Boolean -> showEducation = value }),
                        "Show work" to (showWork to { value: Boolean -> showWork = value }),
                        "Show interests" to (showInterests to { value: Boolean -> showInterests = value })
                    ).forEach { (label, setting) ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(label, color = Navy, modifier = Modifier.weight(1f), fontSize = 13.sp)
                            Switch(checked = setting.first, onCheckedChange = setting.second)
                        }
                    }
                    Text("Birthday and anniversary greetings", color = Navy, fontWeight = FontWeight.SemiBold)
                    Text("Allow Maitri to notify your accepted friends on these dates. Both are off until you opt in.", color = Muted, fontSize = 11.sp)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Birthday greetings", color = Navy, modifier = Modifier.weight(1f), fontSize = 13.sp)
                        Switch(checked = receiveBirthdayGreetings, onCheckedChange = { receiveBirthdayGreetings = it })
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Anniversary greetings", color = Navy, modifier = Modifier.weight(1f), fontSize = 13.sp)
                        Switch(checked = receiveAnniversaryGreetings, onCheckedChange = { receiveAnniversaryGreetings = it })
                    }
                    Text("Timezone: ${java.util.TimeZone.getDefault().id}", color = Muted, fontSize = 11.sp)
                    Text("Dates use YYYY-MM-DD. Leave a date blank if you do not want to share it.", color = Muted, fontSize = 10.sp)
                    Text("Time zone", color = Navy, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${java.util.TimeZone.getDefault().id} · Automatically follows your device location/time-zone setting",
                        color = Muted, fontSize = 11.sp
                    )
                    Text("App language", color = Navy, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("hi" to "हिन्दी", "en" to "English", "pi" to "Pāli").forEach { (code, label) ->
                            FilterChip(selected = language == code, onClick = { language = code }, label = { Text(label) })
                        }
                    }
                    if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                    message?.let { Text(it, color = Muted, fontSize = 11.sp) }
                }
            },
            confirmButton = {
                TextButton(enabled = !saving, onClick = {
                    saving = true
                    scope.launch {
                        runCatching { repository.updateProfile(session, bio, privateProfile, language, dateOfBirth, anniversaryDate, relationshipStatus, partnerName, hometown, currentCity, education, work, interests, showDateOfBirth, showAnniversaryDate, showRelationshipStatus, showHometown, showCurrentCity, showEducation, showWork, showInterests, receiveBirthdayGreetings, receiveAnniversaryGreetings, java.util.TimeZone.getDefault().id) }
                            .onSuccess { message = "Profile settings saved."; showSettings = false; onRefresh() }
                            .onFailure { message = it.message ?: "Could not save profile settings." }
                        saving = false
                    }
                }) { Text("Save changes") }
            },
            dismissButton = { TextButton(onClick = { showSettings = false }) { Text("Cancel") } },
            containerColor = Cream
        )
    }

    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            title = { Text("Log out of Maitri?", color = Navy) },
            text = { Text("You will stay signed in until you choose this option. You can sign in again with Google.") },
            confirmButton = {
                TextButton(onClick = { showLogoutConfirm = false; onLogout() }) { Text("Log out") }
            },
            dismissButton = { TextButton(onClick = { showLogoutConfirm = false }) { Text("Cancel") } },
            containerColor = Cream
        )
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(16.dp))
        Surface(shape = CircleShape, color = Gold.copy(alpha = .2f), modifier = Modifier.size(112.dp)) {
            if (photoUrl.isNotBlank()) {
                AsyncImage(model = photoUrl, contentDescription = "Profile picture", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Person, null, tint = Navy, modifier = Modifier.size(54.dp)) }
            }
        }
        TextButton(onClick = { showPhotoOptions = true }, enabled = !saving) {
            Icon(Icons.Default.CameraAlt, null, tint = Navy)
            Spacer(Modifier.width(6.dp))
            Text("Change profile picture")
        }
        Spacer(Modifier.height(8.dp))
        Text(fullName, color = Navy, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("@${profile.optString("username").takeUnless { it.isBlank() || it == "null" } ?: "creating_id"}", color = Muted, fontSize = 12.sp)
        Text(session.email, color = Muted, fontSize = 12.sp)
        Text("Google account", color = Green, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        message?.let { Text(it, color = Green, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)) }
        Spacer(Modifier.height(16.dp))
        Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(1.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                ProfileRow("About", bio.ifBlank { "Add a short introduction about yourself." })
                if (dateOfBirth.isNotBlank()) { HorizontalDivider(color = Color(0xFFE9E2D4)); ProfileRow("Date of birth", dateOfBirth) }
                if (anniversaryDate.isNotBlank()) { HorizontalDivider(color = Color(0xFFE9E2D4)); ProfileRow("Anniversary", anniversaryDate) }
                if (relationshipStatus.isNotBlank()) { HorizontalDivider(color = Color(0xFFE9E2D4)); ProfileRow("Relationship", relationshipStatus + if (partnerName.isNotBlank()) " · $partnerName" else "") }
                if (hometown.isNotBlank()) { HorizontalDivider(color = Color(0xFFE9E2D4)); ProfileRow("Hometown", hometown) }
                if (currentCity.isNotBlank()) { HorizontalDivider(color = Color(0xFFE9E2D4)); ProfileRow("Current city", currentCity) }
                if (education.isNotBlank()) { HorizontalDivider(color = Color(0xFFE9E2D4)); ProfileRow("Education", education) }
                if (work.isNotBlank()) { HorizontalDivider(color = Color(0xFFE9E2D4)); ProfileRow("Work", work) }
                if (interests.isNotBlank()) { HorizontalDivider(color = Color(0xFFE9E2D4)); ProfileRow("Interests", interests) }
                HorizontalDivider(color = Color(0xFFE9E2D4))
                ProfileRow("Language", when (language) { "en" -> "English"; "pi" -> "Pāli"; else -> "हिन्दी" })
                HorizontalDivider(color = Color(0xFFE9E2D4))
                ProfileRow("Privacy", if (privateProfile) "Private profile" else "Public profile")
            }
        }
        Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("My Gallery", color = Navy, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text("${galleryImages.size} photos from your posts", color = Muted, fontSize = 11.sp)
                    }
                    Icon(Icons.Default.PhotoLibrary, null, tint = Gold)
                }
                if (galleryImages.isEmpty()) Text("Images you share in posts will appear here.", color = Muted, fontSize = 12.sp)
                else galleryImages.chunked(3).forEach { rowImages ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        rowImages.forEach { image ->
                            AsyncImage(model = image, contentDescription = "Your shared post image",
                                modifier = Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp)).clickable { galleryPreview = image },
                                contentScale = ContentScale.Crop)
                        }
                        repeat(3 - rowImages.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        galleryPreview?.let { image ->
            androidx.compose.ui.window.Dialog(onDismissRequest = { galleryPreview = null },
                properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AsyncImage(image, "Full-screen gallery photo", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    IconButton(onClick = { galleryPreview = null }, modifier = Modifier.align(Alignment.TopEnd).padding(14.dp)) {
                        Icon(Icons.Default.Close, "Close gallery", tint = Color.White)
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ProfileAction("Edit profile & privacy", Icons.Default.ManageAccounts) { showSettings = true }
                HorizontalDivider(color = Color(0xFFE9E2D4))
                ProfileAction("App permissions", Icons.Default.Security) {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                }
                HorizontalDivider(color = Color(0xFFE9E2D4))
                ProfileAction("Date & time / automatic time zone", Icons.Default.Public) {
                    context.startActivity(Intent(Settings.ACTION_DATE_SETTINGS))
                }
                HorizontalDivider(color = Color(0xFFE9E2D4))
                ProfileAction("App notifications", Icons.Default.Notifications) {
                    context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                }
                HorizontalDivider(color = Color(0xFFE9E2D4))
                ProfileAction("About Maitri • Version ${BuildConfig.VERSION_NAME}", Icons.Default.Info) {
                    message = "Maitri — a community rooted in friendship, wisdom and compassion."
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Download, contentDescription = null, tint = Gold)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Get Maitri app", color = Navy, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text("Share the official download page with friends.", color = Muted, fontSize = 11.sp)
                    }
                }
                Text(appDownloadUrl, color = Blue, fontSize = 11.sp)
                Button(
                    onClick = {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "Download Maitri app")
                            putExtra(Intent.EXTRA_TEXT, "Join me on Maitri – a community rooted in friendship, wisdom and compassion. Download the app here: $appDownloadUrl")
                        }
                        context.startActivity(Intent.createChooser(shareIntent, "Share Maitri app"))
                    },
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Navy)
                ) {
                    Icon(Icons.Default.Share, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Share app download link")
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        OutlinedButton(
            onClick = { showLogoutConfirm = true },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF9C3D32))
        ) {
            Icon(Icons.Default.Logout, null)
            Spacer(Modifier.width(8.dp))
            Text("Log out")
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ProfileAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Icon(icon, null, tint = Gold)
        Spacer(Modifier.width(12.dp))
        Text(label, color = Navy, modifier = Modifier.weight(1f))
        Icon(Icons.Default.ChevronRight, null, tint = Muted)
    }
}

@Composable
private fun ProfileRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(label, color = Muted, fontSize = 10.sp)
        Text(value, color = Navy, fontSize = 13.sp)
    }
}

@Composable
private fun EmptyState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    detail: String,
    action: String?,
    onAction: () -> Unit
) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = Gold, modifier = Modifier.size(46.dp))
            Spacer(Modifier.height(12.dp))
            Text(title, color = Navy, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.height(6.dp))
            Text(detail, color = Muted, fontSize = 12.sp)
            if (action != null) {
                Spacer(Modifier.height(14.dp))
                Button(onClick = onAction) { Text(action) }
            }
        }
    }
}

@Composable
private fun EmptyCard(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, detail: String) {
    Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = Gold, modifier = Modifier.size(38.dp))
            Spacer(Modifier.height(10.dp))
            Text(title, color = Navy, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(5.dp))
            Text(detail, color = Muted, fontSize = 11.sp)
        }
    }
}

private data class UpdateInfo(
    val version: String,
    val title: String,
    val notes: String,
    val downloadUrl: String?,
    val releaseUrl: String
)


private fun formatSocialTimestamp(raw: String, nowMillis: Long = System.currentTimeMillis()): String {
    if (raw.isBlank() || raw == "null") return "Time unavailable"
    return runCatching {
        DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm", Locale.getDefault())
            .withZone(ZoneId.systemDefault()).format(Instant.parse(raw))
    }.getOrElse { raw.take(19).replace("T", " ") }
}

private fun isNewerVersion(remote: String, installed: String): Boolean {
    fun parts(value: String) = value.substringBefore("-").split(".").map { it.toIntOrNull() ?: 0 }
    val a = parts(remote)
    val b = parts(installed)
    for (i in 0 until maxOf(a.size, b.size)) {
        val left = a.getOrElse(i) { 0 }
        val right = b.getOrElse(i) { 0 }
        if (left != right) return left > right
    }
    return false
}
