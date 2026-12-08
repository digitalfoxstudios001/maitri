package `in`.digitalfoxstudio.maitri.data.calls

import android.content.Context
import android.media.AudioManager
import org.webrtc.Camera2Enumerator
import org.webrtc.Camera1Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoTrack
import org.webrtc.AudioTrack
import org.webrtc.VideoSource
import org.json.JSONObject
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.Closeable
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Peer-to-peer media engine. Uses public STUN only: no paid media relay/service.
 * Some carrier/NAT combinations may prevent a direct connection without TURN.
 */
class PeerCallEngine(
    private val context: Context,
    private val videoEnabled: Boolean,
    private val onLocalIceCandidate: (IceCandidate) -> Unit,
    private val onRemoteVideoTrack: (VideoTrack) -> Unit,
    private val onConnectionState: (PeerConnection.IceConnectionState) -> Unit
) : Closeable {
    val eglBase: EglBase = EglBase.create()
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var capturer: CameraVideoCapturer? = null
    private var textureHelper: SurfaceTextureHelper? = null
    private var videoSource: VideoSource? = null
    private var peer: PeerConnection? = null
    private val factory: PeerConnectionFactory
    private val audioTrack: AudioTrack
    val localVideoTrack: VideoTrack?

    init {
        initializeWebRtc(context.applicationContext)
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()

        val audioSource = factory.createAudioSource(MediaConstraints())
        audioTrack = factory.createAudioTrack("maitri_audio", audioSource)
        audioTrack.setEnabled(true)

        localVideoTrack = if (videoEnabled) runCatching { createCameraTrack() }.getOrNull() else null
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audioManager.isSpeakerphoneOn = true
        createPeer()
    }

    private fun createCameraTrack(): VideoTrack? {
        val camera2 = runCatching { Camera2Enumerator(context) }.getOrNull()
        val camera2Name = camera2?.let { enumerator ->
            enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) } ?: enumerator.deviceNames.firstOrNull()
        }
        val videoCapturer = if (camera2 != null && camera2Name != null) camera2.createCapturer(camera2Name, null)
        else {
            val camera1 = Camera1Enumerator(true)
            val name = camera1.deviceNames.firstOrNull { camera1.isFrontFacing(it) } ?: camera1.deviceNames.firstOrNull()
            name?.let { camera1.createCapturer(it, null) }
        } ?: return null
        capturer = videoCapturer
        val helper = SurfaceTextureHelper.create("MaitriVideoCapture", eglBase.eglBaseContext)
        textureHelper = helper
        val source = factory.createVideoSource(videoCapturer.isScreencast)
        videoSource = source
        videoCapturer.initialize(helper, context, source.capturerObserver)
        videoCapturer.startCapture(640, 480, 24)
        return factory.createVideoTrack("maitri_video", source).also { it.setEnabled(true) }
    }

    private fun createPeer() {
        val iceServers = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer()
        )
        val config = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }
        peer = factory.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState) {}
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) { onConnectionState(state) }
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {}
            override fun onIceCandidate(candidate: IceCandidate) { onLocalIceCandidate(candidate) }
            override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) {}
            override fun onAddStream(stream: MediaStream) { stream.videoTracks.firstOrNull()?.let(onRemoteVideoTrack) }
            override fun onRemoveStream(stream: MediaStream) {}
            override fun onDataChannel(channel: DataChannel) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) {
                (receiver.track() as? VideoTrack)?.let(onRemoteVideoTrack)
            }
            override fun onTrack(transceiver: org.webrtc.RtpTransceiver) {
                (transceiver.receiver.track() as? VideoTrack)?.let(onRemoteVideoTrack)
            }
        }) ?: throw IllegalStateException("Could not initialize the peer-to-peer connection.")

        peer?.addTrack(audioTrack, listOf("maitri_stream"))
        localVideoTrack?.let { peer?.addTrack(it, listOf("maitri_stream")) }
    }

    suspend fun createOffer(): JSONObject = createDescription { observer ->
        peer?.createOffer(observer, MediaConstraints())
            ?: throw IllegalStateException("Call connection is not ready.")
    }

    suspend fun acceptOffer(offer: JSONObject): JSONObject {
        setRemote(offer)
        return createDescription { observer ->
            peer?.createAnswer(observer, MediaConstraints())
                ?: throw IllegalStateException("Call connection is not ready.")
        }
    }

    suspend fun setAnswer(answer: JSONObject) { setRemote(answer) }

    fun addRemoteCandidate(value: JSONObject) {
        val candidate = IceCandidate(
            value.optString("sdp_mid").takeIf { it != "null" },
            value.optInt("sdp_mline_index"),
            value.optString("candidate")
        )
        peer?.addIceCandidate(candidate)
    }

    fun setMuted(muted: Boolean) { audioTrack.setEnabled(!muted) }
    fun setCameraEnabled(enabled: Boolean) { localVideoTrack?.setEnabled(enabled) }
    fun setSpeakerEnabled(enabled: Boolean) { audioManager.isSpeakerphoneOn = enabled }

    private suspend fun createDescription(create: (SdpObserver) -> Unit): JSONObject =
        suspendCancellableCoroutine { continuation ->
            create(object : SdpObserver {
                override fun onCreateSuccess(description: SessionDescription) {
                    peer?.setLocalDescription(object : SdpObserver {
                        override fun onSetSuccess() {
                            if (continuation.isActive) continuation.resume(
                                JSONObject().put("type", description.type.canonicalForm()).put("sdp", description.description)
                            )
                        }
                        override fun onSetFailure(error: String) {
                            if (continuation.isActive) continuation.resumeWithException(IllegalStateException(error))
                        }
                        override fun onCreateSuccess(description: SessionDescription) {}
                        override fun onCreateFailure(error: String) {}
                    }, description) ?: if (continuation.isActive) continuation.resumeWithException(
                        IllegalStateException("Call connection was closed.")
                    ) else Unit
                }
                override fun onSetSuccess() {}
                override fun onCreateFailure(error: String) {
                    if (continuation.isActive) continuation.resumeWithException(IllegalStateException(error))
                }
                override fun onSetFailure(error: String) {
                    if (continuation.isActive) continuation.resumeWithException(IllegalStateException(error))
                }
            })
        }

    private suspend fun setRemote(value: JSONObject) = suspendCancellableCoroutine<Unit> { continuation ->
        val type = if (value.optString("type") == "offer") SessionDescription.Type.OFFER else SessionDescription.Type.ANSWER
        val description = SessionDescription(type, value.optString("sdp"))
        peer?.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() { if (continuation.isActive) continuation.resume(Unit) }
            override fun onSetFailure(error: String) { if (continuation.isActive) continuation.resumeWithException(IllegalStateException(error)) }
            override fun onCreateSuccess(description: SessionDescription) {}
            override fun onCreateFailure(error: String) {}
        }, description) ?: if (continuation.isActive) continuation.resumeWithException(IllegalStateException("Call connection was closed.")) else Unit
    }

    override fun close() {
        runCatching { capturer?.stopCapture() }
        runCatching { capturer?.dispose() }
        runCatching { textureHelper?.dispose() }
        runCatching { peer?.close() }
        runCatching { peer?.dispose() }
        runCatching { videoSource?.dispose() }
        runCatching { audioTrack.dispose() }
        runCatching { factory.dispose() }
        runCatching { eglBase.release() }
        audioManager.mode = AudioManager.MODE_NORMAL
        audioManager.isSpeakerphoneOn = false
    }
    companion object {
        @Volatile private var webRtcInitialized = false
        private fun initializeWebRtc(context: Context) {
            if (webRtcInitialized) return
            synchronized(PeerCallEngine::class.java) {
                if (!webRtcInitialized) {
                    PeerConnectionFactory.initialize(
                        PeerConnectionFactory.InitializationOptions.builder(context)
                            .createInitializationOptions()
                    )
                    webRtcInitialized = true
                }
            }
        }
    }
}
