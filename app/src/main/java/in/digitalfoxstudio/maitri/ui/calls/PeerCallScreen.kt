package `in`.digitalfoxstudio.maitri.ui.calls

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import `in`.digitalfoxstudio.maitri.BuildConfig
import `in`.digitalfoxstudio.maitri.data.auth.AuthSession
import `in`.digitalfoxstudio.maitri.data.calls.CallSignalingRepository
import `in`.digitalfoxstudio.maitri.data.calls.PeerCallEngine
import `in`.digitalfoxstudio.maitri.notifications.PushDispatchRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.json.JSONArray
import okhttp3.OkHttpClient
import okhttp3.Request
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack


private fun fetchMeteredIceServers(): List<PeerConnection.IceServer> {
    val apiKey = BuildConfig.METERED_CREDENTIAL_API_KEY
    check(apiKey.isNotBlank()) { "Call relay is not configured yet." }
    val url = "https://maitri.metered.live/api/v1/turn/credentials?apiKey=$apiKey"
    val request = Request.Builder().url(url).get().build()
    val response = OkHttpClient().newCall(request).execute()
    val body = response.use {
        check(it.isSuccessful) { "Could not load call relay credentials (HTTP ${it.code})." }
        it.body?.string() ?: error("Call relay returned an empty response.")
    }
    val entries = JSONArray(body)
    val result = mutableListOf<PeerConnection.IceServer>()
    var hasTurnRelay = false
    for (index in 0 until entries.length()) {
        val entry = entries.optJSONObject(index) ?: continue
        val urlsValue = entry.opt("urls")
        val urls = when (urlsValue) {
            is String -> listOf(urlsValue)
            is JSONArray -> (0 until urlsValue.length()).mapNotNull { urlsValue.optString(it).takeIf(String::isNotBlank) }
            else -> emptyList()
        }
        for (iceUrl in urls) {
            val builder = PeerConnection.IceServer.builder(iceUrl)
            val username = entry.optString("username")
            val credential = entry.optString("credential")
            if (username.isNotBlank() && username != "null") builder.setUsername(username)
            if (credential.isNotBlank() && credential != "null") builder.setPassword(credential)
            result += builder.createIceServer()
            if (iceUrl.startsWith("turn:", ignoreCase = true) || iceUrl.startsWith("turns:", ignoreCase = true)) {
                hasTurnRelay = true
            }
        }
    }
    check(result.isNotEmpty() && hasTurnRelay) { "Metered did not return a TURN relay. Check the credential's relay configuration." }
    return result
}

private val CallNavy = Color(0xFF102B52)

@Composable
fun PeerCallScreen(
    session: AuthSession,
    peerId: String,
    peerName: String,
    callType: String,
    incomingCallId: String? = null,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val signaling = remember { CallSignalingRepository() }
    var permissionReady by remember { mutableStateOf(false) }
    var callId by remember { mutableStateOf(incomingCallId.orEmpty()) }
    var engine by remember { mutableStateOf<PeerCallEngine?>(null) }
    var remoteVideo by remember { mutableStateOf<VideoTrack?>(null) }
    var localVideo by remember { mutableStateOf<VideoTrack?>(null) }
    var status by remember { mutableStateOf("Preparing call…") }
    var muted by remember { mutableStateOf(false) }
    var cameraOn by remember { mutableStateOf(callType == "video") }
    var speakerOn by remember { mutableStateOf(true) }
    val pendingIce = remember { mutableStateListOf<IceCandidate>() }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        permissionReady = result[Manifest.permission.RECORD_AUDIO] == true &&
            (callType == "voice" || result[Manifest.permission.CAMERA] == true)
        if (!permissionReady) status = "Microphone and camera permissions are required."
    }

    LaunchedEffect(Unit) {
        val needed = if (callType == "video") arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
            else arrayOf(Manifest.permission.RECORD_AUDIO)
        if (needed.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) {
            permissionReady = true
        } else permissions.launch(needed)
    }

    LaunchedEffect(permissionReady) {
        if (!permissionReady || engine != null) return@LaunchedEffect
        try {
            status = "Preparing secure relay…"
            val media = withContext(Dispatchers.IO) {
                val iceServers = fetchMeteredIceServers()
                PeerCallEngine(
                    context = context.applicationContext,
                    videoEnabled = callType == "video",
                    iceServers = iceServers,
                    onLocalIceCandidate = { candidate ->
                        mainHandler.post {
                            if (callId.isBlank()) pendingIce.add(candidate)
                            else scope.launch {
                                runCatching {
                                    signaling.addIceCandidate(session, callId, JSONObject()
                                        .put("candidate", candidate.sdp)
                                        .put("sdp_mid", candidate.sdpMid)
                                        .put("sdp_mline_index", candidate.sdpMLineIndex))
                                }
                            }
                        }
                    },
                    onRemoteVideoTrack = { track -> mainHandler.post { remoteVideo = track } },
                    onConnectionState = { state ->
                        mainHandler.post {
                            status = when (state) {
                                PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> "Connected"
                                PeerConnection.IceConnectionState.DISCONNECTED -> "Connection interrupted…"
                                PeerConnection.IceConnectionState.FAILED -> "Could not connect. A TURN relay may be required on this network."
                                PeerConnection.IceConnectionState.CLOSED -> "Call ended"
                                else -> "Connecting…"
                            }
                        }
                    }
                )
            }
            engine = media
            localVideo = media.localVideoTrack
            if (incomingCallId != null) {
                val call = signaling.getCall(session, incomingCallId) ?: error("This call is no longer available.")
                val offer = call.optJSONObject("offer_sdp") ?: error("The caller's connection offer is missing.")
                val answer = media.acceptOffer(offer)
                signaling.setAnswer(session, incomingCallId, answer)
                status = "Answer sent. Connecting…"
            } else {
                status = "Calling…"
                val offer = media.createOffer()
                callId = signaling.startCall(session, peerId, callType, offer)
                runCatching { PushDispatchRepository.notify(session, "incoming_call", callId) }
                pendingIce.toList().forEach { candidate ->
                    signaling.addIceCandidate(session, callId, JSONObject()
                        .put("candidate", candidate.sdp)
                        .put("sdp_mid", candidate.sdpMid)
                        .put("sdp_mline_index", candidate.sdpMLineIndex))
                }
                pendingIce.clear()
            }
        } catch (e: Exception) {
            status = e.message ?: "Could not start this call."
        }
    }

    LaunchedEffect(callId, engine) {
        val media = engine ?: return@LaunchedEffect
        if (callId.isBlank()) return@LaunchedEffect
        var remoteDescriptionSet = incomingCallId != null
        val seen = mutableSetOf<String>()
        val ringingStartedAt = System.currentTimeMillis()
        while (true) {
            try {
                val call = signaling.getCall(session, callId)
                if (call == null || call.optString("status") in setOf("ended", "rejected", "cancelled", "missed")) {
                    status = when (call?.optString("status")) {
                        "rejected" -> "Call declined"
                        "missed" -> "No answer"
                        else -> "Call ended"
                    }
                    break
                }
                if (incomingCallId == null && call.optString("status") == "ringing" && System.currentTimeMillis() - ringingStartedAt > 45_000) {
                    runCatching { signaling.setStatus(session, callId, "missed") }
                    status = "No answer — your friend may be offline."
                    break
                }
                if (!remoteDescriptionSet && call.optString("status") == "accepted") {
                    val answer = call.optJSONObject("answer_sdp")
                    if (answer != null) {
                        media.setAnswer(answer)
                        remoteDescriptionSet = true
                        status = "Connecting…"
                    }
                }
                if (remoteDescriptionSet) {
                    signaling.iceCandidates(session, callId).forEach { candidate ->
                        val id = candidate.optString("id")
                        if (id.isNotBlank() && seen.add(id)) media.addRemoteCandidate(candidate)
                    }
                }
            } catch (_: Exception) { }
            if (incomingCallId == null && System.currentTimeMillis() - ringingStartedAt > 45_000) {
                runCatching { signaling.setStatus(session, callId, "missed") }
                status = "No answer — your friend may be offline."
                break
            }
            delay(1400)
        }
        if (status == "Call ended" || status == "Call declined" || status.startsWith("No answer")) {
            delay(1400)
            onClose()
        }
    }

    DisposableEffect(engine) {
        onDispose {
            val activeEngine = engine
            if (activeEngine != null) {
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { runCatching { activeEngine.close() } }
            }
        }
    }

    Column(Modifier.fillMaxSize().background(CallNavy), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(28.dp))
        Text(if (callType == "video") "Video call" else "Voice call", color = Color.White, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(peerName, color = Color.White, style = MaterialTheme.typography.headlineSmall)
        Text(status, color = Color.White.copy(alpha = .75f), style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(22.dp))
        if (callType == "video") {
            Box(Modifier.weight(1f).fillMaxWidth().padding(12.dp)) {
                remoteVideo?.let { track ->
                    AndroidView(
                        factory = { ctx -> SurfaceViewRenderer(ctx).apply { init(engine?.eglBase?.eglBaseContext, null); setEnableHardwareScaler(true); track.addSink(this) } },
                        update = { track.addSink(it) },
                        onRelease = { view -> track.removeSink(view); view.release() },
                        modifier = Modifier.fillMaxSize()
                    )
                } ?: Box(Modifier.fillMaxSize().background(Color(0xFF1D3D66)), contentAlignment = Alignment.Center) {
                    Text("Waiting for video…", color = Color.White.copy(alpha = .8f))
                }
                localVideo?.let { track ->
                    AndroidView(
                        factory = { ctx -> SurfaceViewRenderer(ctx).apply { init(engine?.eglBase?.eglBaseContext, null); setEnableHardwareScaler(true); track.addSink(this) } },
                        update = { track.addSink(it) },
                        onRelease = { view -> track.removeSink(view); view.release() },
                        modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).size(width = 112.dp, height = 154.dp)
                    )
                }
            }
        } else {
            Spacer(Modifier.weight(1f))
            Surface(shape = CircleShape, color = Color.White.copy(alpha = .12f), modifier = Modifier.size(150.dp)) {
                Box(contentAlignment = Alignment.Center) { Text("मैत्री", color = Color.White, style = MaterialTheme.typography.headlineLarge) }
            }
            Spacer(Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 26.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(onClick = { muted = !muted; engine?.setMuted(muted) }, modifier = Modifier.size(58.dp)) {
                Icon(if (muted) Icons.Default.MicOff else Icons.Default.Mic, "Mute")
            }
            if (callType == "video") FilledTonalIconButton(onClick = { cameraOn = !cameraOn; engine?.setCameraEnabled(cameraOn) }, modifier = Modifier.size(58.dp)) {
                Icon(if (cameraOn) Icons.Default.Videocam else Icons.Default.VideocamOff, "Camera")
            }
            FilledTonalIconButton(onClick = { speakerOn = !speakerOn; engine?.setSpeakerEnabled(speakerOn) }, modifier = Modifier.size(58.dp)) {
                Icon(Icons.Default.VolumeUp, "Speaker")
            }
            FilledIconButton(
                onClick = {
                    scope.launch { if (callId.isNotBlank()) runCatching { signaling.setStatus(session, callId, "ended") }; onClose() }
                },
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xFFB3261E)),
                modifier = Modifier.size(64.dp)
            ) { Icon(Icons.Default.CallEnd, "End call", tint = Color.White) }
        }
    }
}
