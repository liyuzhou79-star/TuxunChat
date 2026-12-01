package com.tuxunchat.android.data

import android.content.Context
import android.media.AudioManager
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.realtime.broadcast.BroadcastPayload
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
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
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

/** Call lifecycle, driven entirely by [CallController.state]. */
sealed interface CallState {
    data object Idle : CallState
    data class Outgoing(val peerId: String, val video: Boolean) : CallState
    data class Incoming(val peerId: String, val video: Boolean) : CallState
    data class InCall(val peerId: String, val video: Boolean, val startedMs: Long) : CallState

    /** Transient end marker; the controller returns to [Idle] right away. */
    data class Ended(val reason: EndReason) : CallState
}

enum class EndReason { HUNG_UP, REJECTED, MISSED, CANCELLED, BUSY, FAILED }

/**
 * One finished-call fact for the conversation's system line. The main
 * agent turns these into the `callog` envelope rows; this controller
 * only emits them (see the class doc for who emits what).
 */
data class CallLogEvent(val peerId: String, val kind: String, val durationSec: Int)

/**
 * 1:1 voice/video calls (design card §18.16): WebRTC media with
 * signaling over Supabase Realtime broadcast.
 *
 * Signaling: every user listens on their own inbox channel
 * `call-inbox-<myUid>` for event "signal" (a JsonObject with fields
 * type/from/to/video/sdp/sdpType/candidate/sdpMid/sdpMLineIndex).
 * Sending uses a short-lived channel to the peer's inbox: subscribe,
 * broadcast, unsubscribe. SDP travels in plaintext through Realtime —
 * the server can see SDP metadata; the media itself is DTLS-SRTP
 * encrypted by WebRTC. That is the honest §18.16 口径: signaling is
 * NOT end-to-end encrypted here.
 *
 * Call-log events ([callLogEvents]): whoever hangs up an established
 * call emits "ended" with their own locally counted duration, and the
 * peer emits its own "ended" when the hangup signal lands. Rejected /
 * cancelled / busy outcomes are emitted by the CALLER side only
 * (kinds "rejected" / "cancelled" / "missed"); the callee emits
 * nothing for an unanswered call.
 *
 * ICE: public STUN only, plus an empty [TURN_SERVERS] slot. HONEST
 * LIMIT: without a TURN relay, calls between two devices behind
 * different NATs are NOT guaranteed to connect (symmetric NAT pairs
 * will fail outright) — no success rate can be promised, and CI
 * cannot verify the media path at all; this needs a two-device real
 * test. The fallback, once the 站长 decides, is a self-hosted coturn
 * or Cloudflare TURN: fill [TURN_SERVERS] and nothing else changes.
 */
class CallController(context: Context) {

    private val appContext: Context = context.applicationContext
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            com.tuxunchat.android.util.CrashGuard.backgroundHandler
    )
    private val audioManager: AudioManager? =
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val _state = MutableStateFlow<CallState>(CallState.Idle)
    val state: StateFlow<CallState> = _state

    private val _callLogEvents = MutableSharedFlow<CallLogEvent>(extraBufferCapacity = 16)
    val callLogEvents: SharedFlow<CallLogEvent> = _callLogEvents

    // ---- signaling (Realtime broadcast) ----

    private var inboxChannel: io.github.jan.supabase.realtime.RealtimeChannel? = null
    private var listenJob: Job? = null
    private var listeningFor: String? = null

    // ---- WebRTC ----

    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var remoteVideoTrack: VideoTrack? = null
    private var videoCapturer: VideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null

    private var localRenderer: SurfaceViewRenderer? = null
    private var remoteRenderer: SurfaceViewRenderer? = null
    private var surfacesInitialized = false

    /** The peer of the live (or ringing) call, for ICE forwarding. */
    @Volatile
    private var activePeerId: String? = null

    /** Offer SDP kept between the invite landing and accept(). */
    private var pendingOfferSdp: String? = null

    private var remoteDescriptionSet = false
    private val queuedRemoteCandidates = mutableListOf<IceCandidate>()

    private fun myId(): String? = Backend.client?.auth?.currentUserOrNull()?.id

    // ================= public API =================

    /**
     * Starts (or restarts) the inbox subscription for the signed-in
     * account. MainActivity calls this after login; safe to call
     * repeatedly — it is a no-op while already listening for the
     * same uid.
     */
    fun startListening() {
        val client = Backend.client ?: return
        val me = myId() ?: return
        if (listeningFor == me && inboxChannel != null) return
        stopListening()
        listeningFor = me
        scope.launch {
            runCatching { client.realtime.connect() }
            val channel = client.channel("call-inbox-$me")
            inboxChannel = channel
            val flow = channel.broadcastFlow(EVENT_SIGNAL)
            runCatching { channel.subscribe() }
            listenJob = scope.launch {
                flow.collect { broadcast ->
                    val payload = broadcast.payload as? BroadcastPayload.Json
                        ?: return@collect
                    val message = payload.value as? JsonObject ?: return@collect
                    runCatching { onSignal(message) }
                }
            }
        }
    }

    /** Drops the inbox subscription (logout). */
    fun stopListening() {
        listenJob?.cancel()
        listenJob = null
        val channel = inboxChannel
        inboxChannel = null
        listeningFor = null
        if (channel != null) {
            scope.launch { runCatching { channel.unsubscribe() } }
        }
    }

    /** Rings [peerId]. No-op unless idle. */
    fun startCall(peerId: String, video: Boolean) {
        if (_state.value !is CallState.Idle) return
        val pc = buildPeerConnection(video) ?: return
        activePeerId = peerId
        enterCallAudioMode(speaker = video)
        _state.value = CallState.Outgoing(peerId, video)
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(desc: SessionDescription?) {
                if (desc == null) return
                pc.setLocalDescription(SimpleSdpObserver(), desc)
                sendSignal(peerId) {
                    put("type", "invite")
                    put("video", video)
                    put("sdp", desc.description)
                    put("sdpType", desc.type.canonicalForm())
                }
            }

            override fun onCreateFailure(error: String?) {
                if (activePeerId == peerId) endLocally()
            }
        }, MediaConstraints())
    }

    /** Answers a ringing incoming call. */
    fun accept() {
        val incoming = _state.value as? CallState.Incoming ?: return
        val offerSdp = pendingOfferSdp ?: run { endLocally(); return }
        val peerId = incoming.peerId
        val pc = buildPeerConnection(incoming.video) ?: run { endLocally(); return }
        activePeerId = peerId
        enterCallAudioMode(speaker = incoming.video)
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                remoteDescriptionSet = true
                flushQueuedRemoteCandidates()
                pc.createAnswer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(desc: SessionDescription?) {
                        if (desc == null) return
                        pc.setLocalDescription(SimpleSdpObserver(), desc)
                        sendSignal(peerId) {
                            put("type", "accept")
                            put("video", incoming.video)
                            put("sdp", desc.description)
                            put("sdpType", desc.type.canonicalForm())
                        }
                        _state.value = CallState.InCall(
                            peerId, incoming.video, System.currentTimeMillis()
                        )
                    }

                    override fun onCreateFailure(error: String?) {
                        if (activePeerId == peerId) endLocally()
                    }
                }, MediaConstraints())
            }

            override fun onSetFailure(error: String?) {
                if (activePeerId == peerId) endLocally()
            }
        }, SessionDescription(SessionDescription.Type.OFFER, offerSdp))
    }

    /** Declines a ringing incoming call (the caller logs "rejected"). */
    fun reject() {
        val incoming = _state.value as? CallState.Incoming ?: return
        sendSignal(incoming.peerId) { put("type", "reject") }
        endLocally()
    }

    /**
     * Ends whatever is on screen: cancels an outgoing ring (the
     * caller logs "cancelled"), hangs up an established call (both
     * sides log "ended"), and declines a ringing call.
     */
    fun hangup() {
        when (val current = _state.value) {
            is CallState.Outgoing -> {
                sendSignal(current.peerId) { put("type", "cancel") }
                _callLogEvents.tryEmit(CallLogEvent(current.peerId, "cancelled", 0))
                endLocally()
            }
            is CallState.InCall -> {
                sendSignal(current.peerId) { put("type", "hangup") }
                _callLogEvents.tryEmit(
                    CallLogEvent(current.peerId, "ended", durationSec(current.startedMs))
                )
                endLocally()
            }
            is CallState.Incoming -> reject()
            else -> Unit
        }
    }

    /**
     * Registers the renderers the call UI created (it owns them; this
     * controller only inits them against its EglBase, binds the video
     * tracks as sinks, and releases them again in [detachSurfaces]).
     */
    fun attachSurfaces(local: SurfaceViewRenderer, remote: SurfaceViewRenderer) {
        ensureWebRtc()
        localRenderer = local
        remoteRenderer = remote
        val eglContext = eglBase?.eglBaseContext ?: return
        if (!surfacesInitialized) {
            runCatching {
                local.init(eglContext, null)
                local.setEnableHardwareScaler(true)
                local.setMirror(true)
            }
            runCatching {
                remote.init(eglContext, null)
                remote.setEnableHardwareScaler(true)
                remote.setMirror(false)
            }
            surfacesInitialized = true
        }
        runCatching { localVideoTrack?.addSink(local) }
        runCatching { remoteVideoTrack?.addSink(remote) }
    }

    /** Unbinds and releases the renderers registered by [attachSurfaces]. */
    fun detachSurfaces() {
        runCatching { localRenderer?.let { localVideoTrack?.removeSink(it) } }
        runCatching { remoteRenderer?.let { remoteVideoTrack?.removeSink(it) } }
        runCatching { localRenderer?.release() }
        runCatching { remoteRenderer?.release() }
        localRenderer = null
        remoteRenderer = null
        surfacesInitialized = false
    }

    fun setMuted(muted: Boolean) {
        runCatching { audioTrack?.setEnabled(!muted) }
    }

    @Suppress("DEPRECATION") // isSpeakerphoneOn: fine for this app's routing needs.
    fun setSpeaker(on: Boolean) {
        val manager = audioManager ?: return
        runCatching {
            manager.mode = AudioManager.MODE_IN_COMMUNICATION
            manager.isSpeakerphoneOn = on
        }
    }

    fun setCameraEnabled(on: Boolean) {
        runCatching { localVideoTrack?.setEnabled(on) }
    }

    fun switchCamera() {
        val capturer = videoCapturer as? CameraVideoCapturer ?: return
        runCatching {
            capturer.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
                override fun onCameraSwitchDone(isFrontCamera: Boolean) = Unit
                override fun onCameraSwitchError(errorDescription: String?) = Unit
            })
        }
    }

    // ================= signaling =================

    private fun sendSignal(peerId: String, build: JsonObjectBuilder.() -> Unit) {
        val client = Backend.client ?: return
        val me = myId() ?: return
        val message = buildJsonObject {
            put("from", me)
            put("to", peerId)
            build()
        }
        scope.launch {
            runCatching {
                val channel = client.channel("call-inbox-$peerId")
                runCatching { channel.subscribe() }
                runCatching {
                    channel.broadcast(
                        event = EVENT_SIGNAL,
                        payload = BroadcastPayload.Json(message)
                    )
                }
                runCatching { channel.unsubscribe() }
                // Audit P12: unsubscribe alone keeps the channel
                // object registered with the realtime client; every
                // signal used to leak one. Remove it for real.
                runCatching { client.realtime.removeChannel(channel) }
            }
        }
    }

    private fun onSignal(message: JsonObject) {
        val type = message["type"]?.jsonPrimitive?.contentOrNull ?: return
        val from = message["from"]?.jsonPrimitive?.contentOrNull ?: return
        if (from == myId()) return // never react to my own broadcasts
        when (type) {
            "invite" -> {
                if (_state.value !is CallState.Idle) {
                    sendSignal(from) { put("type", "busy") }
                    return
                }
                pendingOfferSdp =
                    message["sdp"]?.jsonPrimitive?.contentOrNull ?: return
                val video = message["video"]?.jsonPrimitive?.booleanOrNull ?: false
                // Set early so the caller's first ICE candidates queue
                // up instead of being dropped before accept() runs.
                activePeerId = from
                _state.value = CallState.Incoming(from, video)
            }
            "accept" -> {
                val outgoing = _state.value as? CallState.Outgoing ?: return
                if (outgoing.peerId != from) return
                val sdp = message["sdp"]?.jsonPrimitive?.contentOrNull ?: return
                val pc = peerConnection ?: return
                pc.setRemoteDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        remoteDescriptionSet = true
                        flushQueuedRemoteCandidates()
                        _state.value = CallState.InCall(
                            from, outgoing.video, System.currentTimeMillis()
                        )
                    }

                    override fun onSetFailure(error: String?) {
                        if (activePeerId == from) endLocally()
                    }
                }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
            }
            "reject" -> {
                val outgoing = _state.value as? CallState.Outgoing ?: return
                if (outgoing.peerId != from) return
                _callLogEvents.tryEmit(CallLogEvent(from, "rejected", 0))
                endLocally()
            }
            "cancel" -> {
                val incoming = _state.value as? CallState.Incoming ?: return
                if (incoming.peerId != from) return
                // The caller logs "cancelled"; the callee logs nothing.
                endLocally()
            }
            "hangup" -> {
                val inCall = _state.value as? CallState.InCall ?: return
                if (inCall.peerId != from) return
                _callLogEvents.tryEmit(
                    CallLogEvent(from, "ended", durationSec(inCall.startedMs))
                )
                endLocally()
            }
            "busy" -> {
                val outgoing = _state.value as? CallState.Outgoing ?: return
                if (outgoing.peerId != from) return
                _callLogEvents.tryEmit(CallLogEvent(from, "missed", 0))
                endLocally()
            }
            "ice" -> {
                if (from != activePeerId) return
                val candidate = message["candidate"]?.jsonPrimitive?.contentOrNull
                    ?: return
                val sdpMid = message["sdpMid"]?.jsonPrimitive?.contentOrNull
                val sdpMLineIndex = message["sdpMLineIndex"]?.jsonPrimitive?.intOrNull ?: 0
                addRemoteCandidate(IceCandidate(sdpMid, sdpMLineIndex, candidate))
            }
        }
    }

    // ================= WebRTC plumbing =================

    private fun ensureWebRtc() {
        if (factory != null) return
        runCatching {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(appContext)
                    .createInitializationOptions()
            )
            val egl = EglBase.create()
            eglBase = egl
            factory = PeerConnectionFactory.builder()
                .setVideoEncoderFactory(
                    DefaultVideoEncoderFactory(egl.eglBaseContext, true, true)
                )
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
                .createPeerConnectionFactory()
        }
    }

    private fun buildPeerConnection(video: Boolean): PeerConnection? {
        ensureWebRtc()
        val currentFactory = factory ?: return null
        val pc = runCatching {
            currentFactory.createPeerConnection(
                PeerConnection.RTCConfiguration(STUN_SERVERS + TURN_SERVERS),
                pcObserver
            )
        }.getOrNull() ?: return null
        peerConnection = pc
        remoteDescriptionSet = false
        runCatching {
            audioSource = currentFactory.createAudioSource(MediaConstraints())
            audioTrack = currentFactory.createAudioTrack(AUDIO_TRACK_ID, audioSource)
            audioTrack?.let { pc.addTrack(it, listOf(STREAM_ID)) }
        }
        if (video) startVideoCapture(currentFactory, pc)
        return pc
    }

    /**
     * Camera capture for a video call. NOTE: runtime permission is
     * requested by the caller-side entry point (main agent), not
     * here — if CAMERA is not granted, capturer creation/start fails
     * and the call silently degrades to audio-only (the audio track
     * above is already live) instead of crashing.
     */
    private fun startVideoCapture(currentFactory: PeerConnectionFactory, pc: PeerConnection) {
        val started = runCatching {
            val enumerator = Camera2Enumerator(appContext)
            val deviceName = enumerator.deviceNames.firstOrNull {
                enumerator.isFrontFacing(it)
            } ?: enumerator.deviceNames.firstOrNull() ?: return@runCatching false
            val capturer = enumerator.createCapturer(deviceName, null)
                ?: return@runCatching false
            val helper = SurfaceTextureHelper.create(
                "CallCaptureThread", eglBase?.eglBaseContext
            ) ?: return@runCatching false
            val source = currentFactory.createVideoSource(false)
            capturer.initialize(helper, appContext, source.capturerObserver)
            capturer.startCapture(CAPTURE_WIDTH, CAPTURE_HEIGHT, CAPTURE_FPS)
            videoCapturer = capturer
            surfaceTextureHelper = helper
            videoSource = source
            val track = currentFactory.createVideoTrack(VIDEO_TRACK_ID, source)
            localVideoTrack = track
            pc.addTrack(track, listOf(STREAM_ID))
            localRenderer?.let { renderer -> runCatching { track.addSink(renderer) } }
            true
        }.getOrDefault(false)
        if (!started) {
            // Audio-only fallback (no camera / no permission): nothing
            // else to do — the peer simply sees no video track.
        }
    }

    private val pcObserver = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
            if (state == PeerConnection.IceConnectionState.FAILED) {
                // Media path dead (e.g. NAT pair with no route and no
                // TURN to relay): close the call out honestly.
                val inCall = _state.value as? CallState.InCall
                if (inCall != null) {
                    _callLogEvents.tryEmit(
                        CallLogEvent(inCall.peerId, "ended", durationSec(inCall.startedMs))
                    )
                }
                endLocally()
            }
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit

        override fun onIceCandidate(candidate: IceCandidate?) {
            val peerId = activePeerId ?: return
            if (candidate == null) return
            sendSignal(peerId) {
                put("type", "ice")
                put("candidate", candidate.sdp)
                candidate.sdpMid?.let { put("sdpMid", it) }
                put("sdpMLineIndex", candidate.sdpMLineIndex)
            }
        }

        override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>?) = Unit

        override fun onAddStream(stream: MediaStream?) {
            stream?.videoTracks?.firstOrNull()?.let { setRemoteVideoTrack(it) }
        }

        override fun onRemoveStream(stream: MediaStream?) = Unit

        override fun onDataChannel(channel: DataChannel?) = Unit

        override fun onRenegotiationNeeded() = Unit

        override fun onAddTrack(receiver: RtpReceiver?, streams: Array<MediaStream>?) {
            (receiver?.track() as? VideoTrack)?.let { setRemoteVideoTrack(it) }
        }
    }

    private fun setRemoteVideoTrack(track: VideoTrack) {
        remoteVideoTrack = track
        runCatching { track.setEnabled(true) }
        remoteRenderer?.let { renderer -> runCatching { track.addSink(renderer) } }
    }

    private fun addRemoteCandidate(candidate: IceCandidate) {
        val pc = peerConnection
        if (pc != null && remoteDescriptionSet) {
            runCatching { pc.addIceCandidate(candidate) }
        } else {
            queuedRemoteCandidates += candidate
        }
    }

    private fun flushQueuedRemoteCandidates() {
        val pc = peerConnection ?: return
        val queued = queuedRemoteCandidates.toList()
        queuedRemoteCandidates.clear()
        queued.forEach { runCatching { pc.addIceCandidate(it) } }
    }

    // ================= teardown =================

    private fun durationSec(startedMs: Long): Int =
        ((System.currentTimeMillis() - startedMs) / 1000).toInt().coerceAtLeast(0)

    /** Back to Idle: closes the peer connection and all capture. */
    private fun endLocally() {
        cleanupMedia()
        activePeerId = null
        pendingOfferSdp = null
        _state.value = CallState.Idle
    }

    private fun cleanupMedia() {
        runCatching { localRenderer?.let { localVideoTrack?.removeSink(it) } }
        runCatching { remoteRenderer?.let { remoteVideoTrack?.removeSink(it) } }
        runCatching { videoCapturer?.stopCapture() }
        runCatching { videoCapturer?.dispose() }
        videoCapturer = null
        runCatching { surfaceTextureHelper?.dispose() }
        surfaceTextureHelper = null
        runCatching { localVideoTrack?.dispose() }
        localVideoTrack = null
        remoteVideoTrack = null
        runCatching { videoSource?.dispose() }
        videoSource = null
        runCatching { audioTrack?.dispose() }
        audioTrack = null
        runCatching { audioSource?.dispose() }
        audioSource = null
        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        peerConnection = null
        remoteDescriptionSet = false
        queuedRemoteCandidates.clear()
        restoreAudioMode()
    }

    @Suppress("DEPRECATION") // isSpeakerphoneOn: see setSpeaker.
    private fun enterCallAudioMode(speaker: Boolean) {
        val manager = audioManager ?: return
        runCatching {
            manager.mode = AudioManager.MODE_IN_COMMUNICATION
            manager.isSpeakerphoneOn = speaker
        }
    }

    @Suppress("DEPRECATION") // isSpeakerphoneOn: see setSpeaker.
    private fun restoreAudioMode() {
        val manager = audioManager ?: return
        runCatching {
            manager.isSpeakerphoneOn = false
            manager.mode = AudioManager.MODE_NORMAL
        }
    }

    /** SdpObserver with empty defaults; override only what a call site needs. */
    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription?) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String?) = Unit
        override fun onSetFailure(error: String?) = Unit
    }

    companion object {
        private const val EVENT_SIGNAL = "signal"
        private const val STREAM_ID = "tuxunchat-call"
        private const val AUDIO_TRACK_ID = "audio1"
        private const val VIDEO_TRACK_ID = "video1"
        private const val CAPTURE_WIDTH = 720
        private const val CAPTURE_HEIGHT = 1280
        private const val CAPTURE_FPS = 30

        /** Public STUN only — cheap and enough for same-network / easy-NAT pairs. */
        private val STUN_SERVERS: List<PeerConnection.IceServer> = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302")
                .createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302")
                .createIceServer()
        )

        /**
         * TURN relay slot, deliberately empty for now (§18.16): with
         * no relay, calls across different NATs are not guaranteed to
         * connect. When the 站长 picks a route (self-hosted coturn or
         * Cloudflare TURN), add its IceServer entries here — nothing
         * else in this file needs to change.
         */
        private val TURN_SERVERS: List<PeerConnection.IceServer> = emptyList()
    }
}
