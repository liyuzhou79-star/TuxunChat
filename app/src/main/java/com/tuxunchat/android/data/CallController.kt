package com.tuxunchat.android.data

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import com.tuxunchat.android.util.AppLog
import com.tuxunchat.android.util.CallResendLogic
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.realtime.broadcast.BroadcastPayload
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
    data class Outgoing(
        val peerId: String,
        val video: Boolean,
        /** §79: a screen-share session (§79), not a call — no audio/camera tracks. */
        val shareOnly: Boolean = false
    ) : CallState
    data class Incoming(
        val peerId: String,
        val video: Boolean,
        val shareOnly: Boolean = false
    ) : CallState
    data class InCall(
        val peerId: String,
        val video: Boolean,
        val startedMs: Long,
        val shareOnly: Boolean = false
    ) : CallState

    /** Transient end marker; the controller returns to [Idle] right away. */
    data class Ended(val reason: EndReason) : CallState
}

enum class EndReason { HUNG_UP, REJECTED, MISSED, CANCELLED, BUSY, FAILED, DROPPED }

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
 * Call-log events ([callLogEvents]): exactly one row per outcome.
 * Rejected / cancelled / busy / no-answer outcomes are emitted by the
 * CALLER side only (kinds "rejected" / "cancelled" / "missed"); the
 * callee emits nothing for an unanswered call. Established calls
 * follow the same rule since §57: the CALLER side alone emits
 * "ended" (its own locally counted duration) — when it hangs up
 * itself, and when the callee's hangup lands. Before §57 both sides
 * emitted, so every finished call wrote two "ended" rows with two
 * different durations. If the hangup signal is lost, the caller's
 * own ICE-failure path still emits, so the record survives.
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

    /**
     * §76.2: the in-call page collapsed into the floating mini
     * window. The truth lives here, not in page memory, for the
     * same reason as the other toggles (§57): pages are recreated,
     * the call is not. The host clears it whenever the state leaves
     * InCall.
     */
    private val _minimized = MutableStateFlow(false)
    val minimized: StateFlow<Boolean> = _minimized

    fun setMinimized(minimized: Boolean) {
        _minimized.value = minimized
    }

    private val _callLogEvents = MutableSharedFlow<CallLogEvent>(extraBufferCapacity = 16)
    val callLogEvents: SharedFlow<CallLogEvent> = _callLogEvents

    /**
     * §79: one screen-share session's lifecycle facts for the
     * conversation's share rows. The sharer side (the session's
     * caller) emits exactly one "started" (when the session
     * connects) and exactly one terminal event ("ended" /
     * "failed"); the main agent turns them into the sharebegin /
     * shareend envelope rows — the same single-writer convention
     * as [callLogEvents].
     */
    data class ShareSessionEvent(
        val peerId: String,
        val requestId: String,
        val outcome: String
    )

    private val _shareSessionEvents =
        MutableSharedFlow<ShareSessionEvent>(extraBufferCapacity = 16)
    val shareSessionEvents: SharedFlow<ShareSessionEvent> = _shareSessionEvents

    /** §79: the chat request row id of the live share session, if any. */
    private var shareRequestId: String? = null

    private val _shareHost = MutableStateFlow(false)

    /** §79: true on the side whose screen is being shared in a share session. */
    val shareHost: StateFlow<Boolean> = _shareHost

    /**
     * §71 F1: the controller→UI outcome channel (§57 left this on
     * the books as 留帳④ — the Ended state was declared but never
     * wired, and every failure exit used to be a silent endLocally).
     * Emitted ONLY for outcomes the person staring at the call page
     * cannot otherwise tell apart: the peer rejected / was busy /
     * never answered, the call never connected, or an established
     * call's connection dropped. My own hangup/cancel and a callee's
     * vanished ring emit nothing — stopping is its own feedback.
     * The chat-row kinds and copy are untouched by this channel.
     */
    private val _notices = MutableSharedFlow<EndReason>(extraBufferCapacity = 8)
    val notices: SharedFlow<EndReason> = _notices

    /**
     * §71 F2: true while the peer's screen share is the live remote
     * video of an AUDIO call (in a video call the share simply rides
     * the existing remote track and needs no separate truth). Set
     * when a remote video track lands mid-audio-call, corrected by
     * the renegotiation SDP check, cleared at teardown.
     */
    private val _remoteSharing = MutableStateFlow(false)
    val remoteSharing: StateFlow<Boolean> = _remoteSharing

    // ---- signaling (Realtime broadcast) ----

    private var inboxChannel: io.github.jan.supabase.realtime.RealtimeChannel? = null
    private var listenJob: Job? = null
    /** §71 F7: the inbox setup itself, so stopListening can cancel a setup still in flight. */
    private var listenSetupJob: Job? = null
    private var listeningFor: String? = null

    // ---- WebRTC ----

    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    @Volatile private var peerConnection: PeerConnection? = null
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

    /**
     * §57: true when I placed this call (sent the invite). The caller
     * side alone writes the "ended" call-log row ([callLogEvents]).
     */
    private var iAmCaller: Boolean = false

    /**
     * §57: my uid captured when this call started. Every signal for
     * the call claims this identity, not whatever account happens to
     * be signed in when the signal is sent — after an account switch
     * the auth uid has already changed, and a teardown signal wearing
     * the new uid would fail the peer's peer check and be ignored.
     */
    private var callOwnerId: String? = null

    /** §57: the ringing deadline for Outgoing/Incoming (see armRingTimeout). */
    private var ringTimeoutJob: Job? = null

    // ---- in-call toggle truth (§57: the controller, not the page,
    // owns these — the activity is recreated on rotation, and a page
    // that re-remembers "unmuted" while the track stays disabled
    // would invert every button) ----

    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted

    private val _speakerOn = MutableStateFlow(false)
    val speakerOn: StateFlow<Boolean> = _speakerOn

    private val _cameraOn = MutableStateFlow(true)
    val cameraOn: StateFlow<Boolean> = _cameraOn

    /** Offer SDP kept between the invite landing and accept(). */
    private var pendingOfferSdp: String? = null

    /**
     * §124.1: the callee tapped accept before the offer landed
     * (push-woken ring) — the accept waits for the offer instead
     * of failing. Cleared by [endLocally] with the rest of the
     * call's state; the incoming page reads it to show
     * "connecting" and disable its accept button.
     */
    private val _acceptPending = MutableStateFlow(false)
    val acceptPending: StateFlow<Boolean> = _acceptPending

    /**
     * §153 F2: accept() flips to InCall only inside the async
     * createAnswer callback, so a fast double-tap on the green
     * accept button would run buildPeerConnection twice — the
     * second run overwrites the peerConnection field and leaks
     * the first PeerConnection (never closed, its audio track
     * keeps capturing) while sending a second accept signal.
     * This flag closes that window; [endLocally] — the single
     * teardown funnel every failure path goes through — clears it.
     */
    private var acceptInFlight = false

    /**
     * §119: the offer SDP of my Outgoing call, re-sent while it
     * rings — a single broadcast invite is lost whenever the
     * callee's process is dead at that moment (FCM wake-up).
     */
    private var pendingLocalOfferSdp: String? = null

    /** §119: the 5s invite re-send job for an Outgoing call (never share sessions). */
    private var inviteResendJob: Job? = null

    /** §119: the one-shot offer-please job for a push-woken Incoming call. */
    private var offerPleaseJob: Job? = null

    /** §174.2: bumped by endLocally; SDP success callbacks capture it. */
    @Volatile private var callGeneration = 0

    // §175.2: one renegotiation round at a time; a second request
    // while one is in flight merges into a single follow-up round.
    @Volatile private var renegotiating = false
    @Volatile private var renegotiatePending = false

    // §175.6: ICE DISCONNECTED grace timer (see pcObserver).
    private var iceDisconnectJob: Job? = null

    // §175.3: the consent is bound to the call that asked for it.
    private var screenConsentPeerId: String? = null
    private var screenConsentStartedMs: Long = 0L
    private var screenConsentGeneration: Int = -1

    // §175.1: outbound signals leave through one serial queue so
    // invite/ICE/accept/hangup keep the order they were issued in.
    private data class OutboundSignal(
        val peerId: String,
        val message: JsonObject,
        val critical: Boolean
    )
    private val signalQueue =
        kotlinx.coroutines.channels.Channel<OutboundSignal>(capacity = 256)
    private var signalPumpStarted = false

    @Volatile private var remoteDescriptionSet = false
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
        listenSetupJob = scope.launch {
            runCatching { client.realtime.connect() }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                AppLog.record("call-inbox-connect", it)
            }
            val channel = client.channel("call-inbox-$me")
            inboxChannel = channel
            val flow = channel.broadcastFlow(EVENT_SIGNAL)
            runCatching { channel.subscribe() }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                AppLog.record("call-inbox-subscribe", it)
            }
            // §71 F7: a stopListening that landed while this setup
            // was in flight (fast logout→login / account switch)
            // must not leave this account's inbox subscribed behind
            // it — bail out and take the channel back down.
            if (listeningFor != me) {
                runCatching { channel.unsubscribe() }
                runCatching { client.realtime.removeChannel(channel) }
                if (inboxChannel === channel) inboxChannel = null
                return@launch
            }
            listenJob = scope.launch {
                // §174.2: a dead collector used to mute every
                // future call silently (listeningFor stayed set).
                try {
                    flow.collect { broadcast ->
                        val payload = broadcast.payload as? BroadcastPayload.Json
                            ?: return@collect
                        val message = payload.value as? JsonObject ?: return@collect
                        runCatching { onSignal(message) }.onFailure {
                            AppLog.record("call-signal", it)
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.record("call-inbox-collect", e)
                    if (listeningFor == me) {
                        listeningFor = null
                        inboxChannel = null
                        delay(3_000)
                        if (myId() == me) startListening()
                    }
                }
            }
        }
    }

    /** Drops the inbox subscription (logout). */
    fun stopListening() {
        listenSetupJob?.cancel()
        listenSetupJob = null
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
        val pc = buildPeerConnection(video) ?: run {
            // §71 F1: the tap used to die in silence when the media
            // stack would not even build.
            _notices.tryEmit(EndReason.FAILED)
            return
        }
        activePeerId = peerId
        iAmCaller = true
        callOwnerId = myId()
        enterCallAudioMode(speaker = video)
        _state.value = CallState.Outgoing(peerId, video)
        armRingTimeout()
        val generation = callGeneration
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(desc: SessionDescription?) {
                // §174.2: cancelled while the offer was building —
                // never send an invite for a dead call.
                if (generation != callGeneration || activePeerId != peerId) return
                if (desc == null) {
                    _notices.tryEmit(EndReason.FAILED)
                    endLocally()
                    return
                }
                pc.setLocalDescription(SimpleSdpObserver(), desc)
                pendingLocalOfferSdp = desc.description
                sendSignal(peerId) {
                    put("type", "invite")
                    put("video", video)
                    put("sdp", desc.description)
                    put("sdpType", desc.type.canonicalForm())
                }
                // §119: re-send the invite while the callee rings —
                // one broadcast is lost whenever their process is
                // dead at that moment.
                startInviteResend(peerId, shareOnly = false)
            }

            override fun onCreateFailure(error: String?) {
                if (activePeerId == peerId) {
                    _notices.tryEmit(EndReason.FAILED)
                    endLocally()
                }
            }
        }, MediaConstraints())
    }

    /**
     * Rings an incoming call that arrived as a push notification
     * (§119, FCM): the process was dead when the invite was sent,
     * so there is no offer SDP yet — the state is Incoming with a
     * pending offer, and the caller is asked once for a fresh one
     * ([CallResendLogic.OFFER_PLEASE_DELAY_MS] later). No-op unless
     * idle. The caller also re-sends its invite every 5s while the
     * callee rings, so the offer lands even if the ask is lost.
     */
    fun ringFromPush(peerId: String, video: Boolean) {
        if (_state.value !is CallState.Idle) return
        activePeerId = peerId
        iAmCaller = false
        callOwnerId = myId()
        _state.value = CallState.Incoming(peerId, video)
        armRingTimeout()
        offerPleaseJob = scope.launch {
            delay(CallResendLogic.OFFER_PLEASE_DELAY_MS)
            val current = _state.value as? CallState.Incoming ?: return@launch
            if (current.peerId != peerId) return@launch
            requestOfferResend(peerId)
        }
    }

    /** Asks the caller to re-send its offer SDP now (§119). */
    fun requestOfferResend(peerId: String) {
        sendSignal(peerId) { put("type", "offer-please") }
    }

    /** Re-sends this call's invite every 5s while it rings (§119). */
    private fun startInviteResend(peerId: String, shareOnly: Boolean) {
        // Share sessions never re-send: the viewer already agreed
        // in chat and the session is not a call.
        if (!CallResendLogic.shouldResend(shareOnly)) return
        stopInviteResend()
        inviteResendJob = scope.launch {
            while (true) {
                delay(CallResendLogic.RESEND_INTERVAL_MS)
                val sdp = pendingLocalOfferSdp ?: return@launch
                val current = _state.value as? CallState.Outgoing ?: return@launch
                if (current.peerId != peerId) return@launch
                sendSignal(peerId) {
                    put("type", "invite")
                    put("video", current.video)
                    put("sdp", sdp)
                }
            }
        }
    }

    private fun stopInviteResend() {
        inviteResendJob?.cancel()
        inviteResendJob = null
    }

    /** Answers a ringing incoming call. */
    fun accept() {
        val incoming = _state.value as? CallState.Incoming ?: return
        if (CallAcceptLogic.waitForOffer(pendingOfferSdp)) {
            // §124.1: push-woken ring — no offer yet. Queue the
            // accept instead of failing: the offer lands within
            // ~1.5–5s (offer-please / 5s resend) and onSignal
            // adopts it, then takes this accept.
            _acceptPending.value = true
            return
        }
        // Defensive: waitForOffer already returned for a null
        // offer; this only guards the mutable field moving under us.
        val offerSdp = pendingOfferSdp ?: return
        // §153 F2: one accept per incoming call — a double-tap
        // inside the async answer window must not build a second
        // PeerConnection (the state only flips to InCall inside
        // the createAnswer callback, so the button stays live
        // until then).
        if (acceptInFlight) return
        acceptInFlight = true
        val peerId = incoming.peerId
        val pc = buildPeerConnection(incoming.video, shareOnly = incoming.shareOnly) ?: run {
            // §174.2: tell the caller, or its invite re-send
            // rings this ended call again.
            sendSignal(peerId, critical = true) { put("type", "reject") }
            _notices.tryEmit(EndReason.FAILED)
            endLocally()
            return
        }
        activePeerId = peerId
        val generation = callGeneration
        // §79: a share session never takes the call audio mode.
        if (!incoming.shareOnly) enterCallAudioMode(speaker = incoming.video)
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                if (generation != callGeneration || activePeerId != peerId) return
                remoteDescriptionSet = true
                flushQueuedRemoteCandidates()
                pc.createAnswer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(desc: SessionDescription?) {
                        if (generation != callGeneration || activePeerId != peerId) return
                        if (desc == null) {
                            sendSignal(peerId, critical = true) {
                                put("type", "reject")
                            }
                            _notices.tryEmit(EndReason.FAILED)
                            endLocally()
                            return
                        }
                        pc.setLocalDescription(SimpleSdpObserver(), desc)
                        sendSignal(peerId, critical = true) {
                            put("type", "accept")
                            put("video", incoming.video)
                            put("sdp", desc.description)
                            put("sdpType", desc.type.canonicalForm())
                        }
                        cancelRingTimeout()
                        _state.value = CallState.InCall(
                            peerId, incoming.video, System.currentTimeMillis(),
                            shareOnly = incoming.shareOnly
                        )
                    }

                    override fun onCreateFailure(error: String?) {
                        if (activePeerId == peerId) {
                            sendSignal(peerId, critical = true) {
                                put("type", "reject")
                            }
                            _notices.tryEmit(EndReason.FAILED)
                            endLocally()
                        }
                    }
                }, MediaConstraints())
            }

            override fun onSetFailure(error: String?) {
                if (activePeerId == peerId) {
                    sendSignal(peerId, critical = true) {
                        put("type", "reject")
                    }
                    _notices.tryEmit(EndReason.FAILED)
                    endLocally()
                }
            }
        }, SessionDescription(SessionDescription.Type.OFFER, offerSdp))
    }

    // §175.5: dialog callbacks (permission / consent) capture the
    // call they were opened for; if that call ended and another
    // one is ringing, the stale callback must not act on it.
    fun acceptFor(peerId: String) {
        val incoming = _state.value as? CallState.Incoming ?: return
        if (incoming.peerId != peerId) return
        accept()
    }

    fun rejectFor(peerId: String) {
        val incoming = _state.value as? CallState.Incoming ?: return
        if (incoming.peerId != peerId) return
        reject()
    }

    /** Declines a ringing incoming call (the caller logs "rejected"). */
    fun reject() {
        val incoming = _state.value as? CallState.Incoming ?: return
        sendSignal(incoming.peerId, critical = true) { put("type", "reject") }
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
                sendSignal(current.peerId, critical = true) { put("type", "cancel") }
                // §79: a share session writes share rows, never call-log rows.
                if (current.shareOnly) {
                    emitShareEvent("failed")
                } else {
                    _callLogEvents.tryEmit(CallLogEvent(current.peerId, "cancelled", 0))
                }
                endLocally()
            }
            is CallState.InCall -> {
                sendSignal(current.peerId, critical = true) { put("type", "hangup") }
                // §57: only the caller side writes the "ended" row;
                // when the callee hangs up, the caller writes it as
                // this hangup lands (see onSignal). §79: in a share
                // session the caller is the sharer — same single
                // writer, share row instead of call-log row.
                if (iAmCaller) {
                    if (current.shareOnly) {
                        emitShareEvent("ended")
                    } else {
                        _callLogEvents.tryEmit(
                            CallLogEvent(
                                current.peerId, "ended", durationSec(current.startedMs)
                            )
                        )
                    }
                }
                endLocally()
            }
            is CallState.Incoming -> reject()
            else -> Unit
        }
    }

    /**
     * §57: the account that owns any live call is going away (account
     * switch or logout — TuxunChatApp.bindAccount calls this on an
     * actual account change). Best-effort teardown signal per state,
     * then a local end. Deliberately NO call-log event: the account
     * is already gone, and an event emitted now would be written
     * under the next account's binding, into the wrong conversation.
     * The signals still claim [callOwnerId], so the peer honours them.
     */
    fun endForAccountChange() {
        when (val current = _state.value) {
            is CallState.Outgoing ->
                sendSignal(current.peerId) { put("type", "cancel") }
            is CallState.Incoming ->
                sendSignal(current.peerId) { put("type", "reject") }
            is CallState.InCall ->
                sendSignal(current.peerId) { put("type", "hangup") }
            else -> return
        }
        endLocally()
    }

    /**
     * Registers the renderers the call UI created (it owns them; this
     * controller only inits them against its EglBase, binds the video
     * tracks as sinks, and releases them again in [detachSurfaces]).
     */
    fun attachSurfaces(local: SurfaceViewRenderer, remote: SurfaceViewRenderer) {
        ensureWebRtc()
        // §77 F7: the slots are global to the controller while the
        // renderers belong to whichever surface (full page / mini
        // window) is composed. If a different pair is still
        // registered, release it before taking the new one — a
        // stale pair must never keep the tracks' sinks.
        if (localRenderer != null && localRenderer !== local) {
            detachSurfaces()
        }
        localRenderer = local
        remoteRenderer = remote
        val eglContext = eglBase?.eglBaseContext ?: return
        if (!surfacesInitialized) {
            // §174.2: only mark done when BOTH sides init —
            // one failure used to wedge a black renderer forever.
            val localOk = runCatching {
                local.init(eglContext, null)
                local.setEnableHardwareScaler(true)
                local.setMirror(true)
            }.onFailure { AppLog.record("call-renderer-local", it) }.isSuccess
            val remoteOk = runCatching {
                remote.init(eglContext, null)
                remote.setEnableHardwareScaler(true)
                remote.setMirror(false)
            }.onFailure { AppLog.record("call-renderer-remote", it) }.isSuccess
            surfacesInitialized = localOk && remoteOk
        }
        runCatching { localVideoTrack?.addSink(local) }
            .onFailure { AppLog.record("call-sink-local", it) }
        runCatching { remoteVideoTrack?.addSink(remote) }
            .onFailure { AppLog.record("call-sink-remote", it) }
    }

    /**
     * §77 F7: identity-checked detach — only the surface that
     * attached a pair may release it. The full page and the mini
     * window swap through these slots; if their effect ordering
     * ever flips, an unconditional detach from the leaving side
     * would release the LIVE side's renderers (black picture, or a
     * released renderer reused as a sink).
     */
    fun detachSurfaces(local: SurfaceViewRenderer, remote: SurfaceViewRenderer) {
        if (localRenderer !== local || remoteRenderer !== remote) return
        detachSurfaces()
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
        // §174.2: state follows the track, never leads it —
        // showing "muted" while still capturing is a privacy lie.
        val track = audioTrack
        if (track == null) {
            _muted.value = muted
            return
        }
        runCatching { track.setEnabled(!muted) }
            .onSuccess { _muted.value = muted }
            .onFailure { AppLog.record("call-mute", it) }
    }

    @Suppress("DEPRECATION") // isSpeakerphoneOn: fine for this app's routing needs.
    fun setSpeaker(on: Boolean) {
        val manager = audioManager ?: run {
            _speakerOn.value = on
            return
        }
        runCatching {
            manager.mode = AudioManager.MODE_IN_COMMUNICATION
            manager.isSpeakerphoneOn = on
        }.onSuccess { _speakerOn.value = on }
            .onFailure { AppLog.record("call-speaker", it) }
    }

    fun setCameraEnabled(on: Boolean) {
        val track = localVideoTrack
        if (track == null) {
            _cameraOn.value = on
            return
        }
        runCatching { track.setEnabled(on) }
            .onSuccess { _cameraOn.value = on }
            .onFailure { AppLog.record("call-camera", it) }
    }

    fun switchCamera() {
        val capturer = videoCapturer as? CameraVideoCapturer ?: return
        runCatching {
            capturer.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
                override fun onCameraSwitchDone(isFrontCamera: Boolean) = Unit
                override fun onCameraSwitchError(errorDescription: String?) {
                    AppLog.record(
                        "call-switch-camera",
                        IllegalStateException(errorDescription ?: "switch failed")
                    )
                }
            })
        }
    }

    // ---- screen sharing (§59.12) ----

    private val _screenSharing = MutableStateFlow(false)
    val screenSharing: StateFlow<Boolean> = _screenSharing

    /** True while a payment app is in front and the share is auto-paused. */
    private val _screenSharePaused = MutableStateFlow(false)
    val screenSharePaused: StateFlow<Boolean> = _screenSharePaused

    private var screenCapturer: org.webrtc.ScreenCapturerAndroid? = null
    private var screenSource: VideoSource? = null
    private var screenTrack: VideoTrack? = null
    /** §71 F4: the capture's texture helper owns a thread — it must be disposed with the share. */
    private var screenTextureHelper: SurfaceTextureHelper? = null
    private var screenSender: org.webrtc.RtpSender? = null
    private var screenConsent: Pair<Int, android.content.Intent?>? = null

    /**
     * Begins a screen share inside the live call. [resultCode] /
     * [data] come from the system's MediaProjection consent (the
     * page runs it every time — the platform gives no standing
     * grant). The foreground service starts first; the capturer
     * is created from its onReady callback.
     */
    fun startScreenShare(resultCode: Int, data: android.content.Intent?) {
        val inCall = _state.value as? CallState.InCall ?: return
        startScreenShareFor(resultCode, data, inCall.peerId, inCall.startedMs)
    }

    // §175.3/175.5: the consent dialog was opened for one call;
    // only that call (same peer, same start stamp) may spend it.
    fun startScreenShareFor(
        resultCode: Int,
        data: android.content.Intent?,
        peerId: String,
        startedMs: Long
    ) {
        val inCall = _state.value as? CallState.InCall ?: return
        if (inCall.peerId != peerId || inCall.startedMs != startedMs) return
        if (_screenSharing.value) return
        if (peerConnection == null || factory == null) return
        screenConsent = resultCode to data
        screenConsentPeerId = peerId
        screenConsentStartedMs = startedMs
        screenConsentGeneration = callGeneration
        armShareCapture()
    }

    /**
     * Starts the foreground service that hosts the capture; its
     * onReady builds the screen track. Shared by the in-call share
     * (§59.12) and the share-only session (§79) — the consent pair
     * must already sit in [screenConsent].
     */
    private fun armShareCapture() {
        ScreenShareService.onReady = { createScreenTrack() }
        ScreenShareService.onStopRequested = { onCaptureRevoked() }
        ScreenShareService.onPaymentForeground = { foreground ->
            // §174.2: if the pause does not take, stop the share
            // outright — never show "paused" over a live payment page.
            val ok = runCatching { screenTrack?.setEnabled(!foreground) }
                .onFailure { AppLog.record("call-share-pause", it) }.isSuccess
            if (ok) {
                _screenSharePaused.value = foreground
            } else if (foreground) {
                stopScreenShare()
            }
        }
        ScreenShareService.start(appContext)
    }

    /**
     * The capture's own stop doors (the service's stop action, the
     * system revoking the projection): inside a call they end just
     * the share; in a share-only session (§79) the share IS the
     * session, so they end the session.
     */
    private fun onCaptureRevoked() {
        val inCall = _state.value as? CallState.InCall
        if (inCall?.shareOnly == true) {
            hangup()
        } else {
            stopScreenShare()
        }
    }

    private fun createScreenTrack() {
        // §153 F3: a second start while the first capture is
        // already up is a no-op — otherwise the second create
        // overwrites capturer/helper/source and leaks the first
        // set (only the second set ever reaches stopScreenShare).
        // No flag is needed: the first create sets _screenSharing
        // true and stopScreenShare clears it, so this gate can
        // never wedge the share button.
        if (_screenSharing.value) return
        // §175.3: the FGS onReady can land after hangup (or into
        // the NEXT call) — the consent only spends on its own call.
        val inCall = _state.value as? CallState.InCall ?: return
        if (screenConsentGeneration != callGeneration ||
            screenConsentPeerId != inCall.peerId ||
            screenConsentStartedMs != inCall.startedMs
        ) return
        val (resultCode, data) = screenConsent ?: return
        val pc = peerConnection ?: return
        val currentFactory = factory ?: return
        val started = runCatching {
            val capturer = org.webrtc.ScreenCapturerAndroid(
                data,
                object : android.media.projection.MediaProjection.Callback() {
                    override fun onStop() {
                        // The system revoked the projection (user
                        // stopped it from the system UI): end the
                        // share cleanly instead of freezing.
                        onCaptureRevoked()
                    }
                }
            )
            val helper = SurfaceTextureHelper.create(
                "ScreenCaptureThread", eglBase?.eglBaseContext
            ) ?: return@runCatching false
            val source = currentFactory.createVideoSource(true)
            // §71 F4: every piece lands in its field BEFORE the step
            // that can throw (startCapture), so a failure unwinds
            // through stopScreenShare instead of leaking the
            // capturer, the source and the helper's thread.
            screenCapturer = capturer
            screenTextureHelper = helper
            screenSource = source
            capturer.initialize(helper, appContext, source.capturerObserver)
            // §82.4: the share's capture shape is defined once,
            // in data/share/ShareCaptureSpec — not by the call
            // camera's constants below (same numbers, different
            // source on purpose; see that file).
            capturer.startCapture(
                com.tuxunchat.android.data.share.ShareCaptureSpec.WIDTH,
                com.tuxunchat.android.data.share.ShareCaptureSpec.HEIGHT,
                com.tuxunchat.android.data.share.ShareCaptureSpec.FPS
            )
            val track = currentFactory.createVideoTrack(
                com.tuxunchat.android.data.share.ShareCaptureSpec.TRACK_ID,
                source
            )
            screenTrack = track
            localRenderer?.let { renderer -> runCatching { track.addSink(renderer) } }
            val videoSender = pc.senders.firstOrNull {
                it.track()?.kind() == "video"
            }
            if (videoSender != null) {
                // A video call already has a video sender: swapping
                // its track needs no renegotiation.
                videoSender.setTrack(track, false)
                screenSender = videoSender
            } else {
                // Audio-only call: a new sender plus a renegotiation
                // round through the signal channel (reoffer/reanswer).
                screenSender = pc.addTrack(track, listOf(STREAM_ID))
                renegotiate()
            }
            _screenSharing.value = true
            true
        }.getOrDefault(false)
        if (!started) {
            // §165 F2: the capture never started — a share-only
            // session whose screen never appears must end instead
            // of leaving both sides on a running timer with no
            // picture. Same door as a revoked projection
            // (onCaptureRevoked): in a share session the share IS
            // the session, so it hangs up (the hangup signal drops
            // the viewer out too and the shareend row lands for
            // both sides); inside a call it just ends the share
            // and the call goes on.
            onCaptureRevoked()
        }
    }

    /**
     * Ends the share: camera (or nothing) goes back on the sender,
     * capturer dies, service stops. With [teardown] the whole call
     * is ending (§71 F5): the sender surgery and its renegotiation
     * are skipped — the peer has already been told (hangup/cancel
     * precedes every teardown path) and the peer connection is
     * about to be disposed.
     */
    fun stopScreenShare(teardown: Boolean = false) {
        if (!_screenSharing.value && screenTrack == null &&
            screenCapturer == null && screenSource == null
        ) {
            ScreenShareService.stop(appContext)
            return
        }
        _screenSharing.value = false
        _screenSharePaused.value = false
        val pc = peerConnection
        runCatching { localRenderer?.let { screenTrack?.removeSink(it) } }
        val sender = screenSender
        if (!teardown && sender != null && pc != null) {
            if (localVideoTrack != null && sender.track() != localVideoTrack) {
                // Video call: hand the sender back to the camera.
                runCatching { sender.setTrack(localVideoTrack, false) }
                localRenderer?.let { renderer ->
                    runCatching { localVideoTrack?.addSink(renderer) }
                }
            } else if (localVideoTrack == null) {
                // Audio call: drop the sender and renegotiate.
                runCatching { pc.removeTrack(sender) }
                renegotiate()
            }
        }
        screenSender = null
        runCatching { screenCapturer?.stopCapture() }
        runCatching { screenCapturer?.dispose() }
        screenCapturer = null
        runCatching { screenTrack?.dispose() }
        screenTrack = null
        runCatching { screenSource?.dispose() }
        screenSource = null
        // §71 F4: the helper's thread dies with the share.
        runCatching { screenTextureHelper?.dispose() }
        screenTextureHelper = null
        screenConsent = null
        ScreenShareService.stop(appContext)
        // §71 F6: the service's doors into this share close with
        // it — a late stop action or a stray restart must not
        // re-enter a share that no longer exists. The next
        // startScreenShare sets all three again.
        ScreenShareService.onReady = null
        ScreenShareService.onStopRequested = null
        ScreenShareService.onPaymentForeground = null
    }

    /** One renegotiation round: my new offer goes out as "reoffer". */
    private fun renegotiate() {
        // §175.2: overlapping rounds corrupt the signaling state;
        // merge repeats into one follow-up round.
        if (renegotiating) {
            renegotiatePending = true
            return
        }
        val pc = peerConnection ?: return
        val peer = activePeerId ?: return
        renegotiating = true
        val generation = callGeneration
        fun finish() {
            renegotiating = false
            if (renegotiatePending) {
                renegotiatePending = false
                if (generation == callGeneration &&
                    _state.value is CallState.InCall
                ) renegotiate()
            }
        }
        fun rollback(why: String) {
            AppLog.record(
                "call-renegotiate",
                IllegalStateException(why)
            )
            // §175.2: back out of have-local-offer so the next
            // round (or the peer's reoffer) can proceed.
            runCatching {
                pc.setLocalDescription(
                    SimpleSdpObserver(),
                    SessionDescription(SessionDescription.Type.ROLLBACK, "")
                )
            }
            finish()
        }
        runCatching {
            pc.createOffer(object : SimpleSdpObserver() {
                override fun onCreateSuccess(desc: SessionDescription?) {
                    if (generation != callGeneration || activePeerId != peer) {
                        renegotiating = false
                        renegotiatePending = false
                        return
                    }
                    if (desc == null) {
                        rollback("reoffer desc null")
                        return
                    }
                    pc.setLocalDescription(object : SimpleSdpObserver() {
                        override fun onSetSuccess() {
                            sendSignal(peer) {
                                put("type", "reoffer")
                                put("sdp", desc.description)
                            }
                            finish()
                        }
                        override fun onSetFailure(error: String?) {
                            rollback(error ?: "setLocal reoffer failed")
                        }
                    }, desc)
                }
                override fun onCreateFailure(error: String?) {
                    if (generation == callGeneration) {
                        rollback(error ?: "createOffer reoffer failed")
                    } else {
                        renegotiating = false
                        renegotiatePending = false
                    }
                }
            }, MediaConstraints())
        }.onFailure {
            AppLog.record("call-renegotiate", it)
            renegotiating = false
            renegotiatePending = false
        }
    }

    // ================= signaling =================

    private fun sendSignal(
        peerId: String,
        critical: Boolean = false,
        build: JsonObjectBuilder.() -> Unit
    ) {
        val client = Backend.client ?: return
        // §57: a live call's signals claim the identity the call
        // started under (see callOwnerId), never a drifted login.
        val me = callOwnerId ?: myId() ?: return
        val message = buildJsonObject {
            put("from", me)
            put("to", peerId)
            build()
        }
        // §175.1: enqueue; one pump broadcasts in issue order.
        ensureSignalPump(client)
        val queued = signalQueue.trySend(
            OutboundSignal(peerId, message, critical)
        )
        if (queued.isFailure && critical) {
            // A full queue is ICE flooding; a critical signal must
            // still leave — send it directly rather than drop it.
            scope.launch { broadcastSignal(client, peerId, message, true) }
        }
    }

    private fun ensureSignalPump(
        client: io.github.jan.supabase.SupabaseClient
    ) {
        synchronized(this) {
            if (signalPumpStarted) return
            signalPumpStarted = true
        }
        scope.launch {
            for (signal in signalQueue) {
                broadcastSignal(
                    client, signal.peerId, signal.message, signal.critical
                )
            }
        }
    }

    private suspend fun broadcastSignal(
        client: io.github.jan.supabase.SupabaseClient,
        peerId: String,
        message: JsonObject,
        critical: Boolean
    ) {
        // §174.2: critical signals (accept/reject/cancel/
        // hangup) retry once and log; a lost accept used to
        // leave both sides in different worlds for 60s.
        var attempt = 0
        while (true) {
            attempt++
            val sent = runCatching {
                val channel = client.channel("call-inbox-$peerId")
                try {
                    channel.subscribe()
                    channel.broadcast(
                        event = EVENT_SIGNAL,
                        payload = BroadcastPayload.Json(message)
                    )
                } finally {
                    runCatching { channel.unsubscribe() }
                    runCatching { client.realtime.removeChannel(channel) }
                }
            }
            if (sent.isSuccess) break
            val error = sent.exceptionOrNull()!!
            if (error is kotlinx.coroutines.CancellationException) throw error
            AppLog.record("call-signal-send", error)
            if (!critical || attempt >= 2) break
            delay(500)
        }
    }

    private fun onSignal(message: JsonObject) {
        val type = message["type"]?.jsonPrimitive?.contentOrNull ?: return
        val from = message["from"]?.jsonPrimitive?.contentOrNull ?: return
        if (from == myId()) return // never react to my own broadcasts
        when (type) {
            "invite" -> {
                val offerSdp =
                    message["sdp"]?.jsonPrimitive?.contentOrNull ?: return
                val video = message["video"]?.jsonPrimitive?.booleanOrNull ?: false
                // §79: a share-session invite. The viewer already
                // agreed in chat (and the sharer passed the risk
                // gate), so an idle device answers it itself — no
                // ringing, no call page.
                val isShareInvite =
                    message["kind"]?.jsonPrimitive?.contentOrNull == "share"
                when (val current = _state.value) {
                    is CallState.Idle -> {
                        pendingOfferSdp = offerSdp
                        // Set early so the caller's first ICE candidates queue
                        // up instead of being dropped before accept() runs.
                        activePeerId = from
                        iAmCaller = false
                        callOwnerId = myId()
                        if (isShareInvite) {
                            shareRequestId =
                                message["sr"]?.jsonPrimitive?.contentOrNull
                            _shareHost.value = false
                            _state.value = CallState.Incoming(
                                from, video = false, shareOnly = true
                            )
                            accept()
                        } else {
                            _state.value = CallState.Incoming(from, video)
                            armRingTimeout()
                        }
                    }
                    is CallState.Outgoing -> {
                        if (current.peerId != from) {
                            sendSignal(from) { put("type", "busy") }
                            return
                        }
                        // §57 glare: we are calling each other. The
                        // side CallGlarePolicy picks yields — it drops
                        // its own outgoing call silently (no signal,
                        // no log) and adopts the other's offer as an
                        // incoming call. The other side ignores this
                        // invite entirely, so exactly one offer stands.
                        val me = myId() ?: return
                        if (CallGlarePolicy.yields(me, from)) {
                            cleanupMedia()
                            pendingOfferSdp = offerSdp
                            activePeerId = from
                            iAmCaller = false
                            callOwnerId = me
                            _state.value = CallState.Incoming(from, video)
                            armRingTimeout()
                        }
                    }
                    is CallState.Incoming -> {
                        // §57: a duplicate invite from the peer who is
                        // already ringing me must never be answered
                        // "busy" — the caller would take that as a
                        // busy rejection and end a call I am still
                        // being rung for. A different peer gets busy.
                        if (current.peerId != from) {
                            sendSignal(from) { put("type", "busy") }
                        } else if (CallResendLogic.shouldAdoptOffer(pendingOfferSdp)) {
                            // §119: the offer was lost (push-woken
                            // ring) and the caller re-sent it — take
                            // the offer, nothing else changes: the
                            // ring keeps ringing, no busy reply.
                            pendingOfferSdp = offerSdp
                            // §124.1: the callee already tapped
                            // accept while the offer was missing —
                            // take it now.
                            if (_acceptPending.value) {
                                _acceptPending.value = false
                                accept()
                            }
                        }
                    }
                    is CallState.InCall -> {
                        if (current.peerId != from) {
                            sendSignal(from) { put("type", "busy") }
                        }
                    }
                    is CallState.Ended -> Unit
                }
            }
            "offer-please" -> {
                // §119: the callee was woken by a push and has no
                // offer yet — re-send the invite at once, but only
                // while I am still the Outgoing caller with the
                // offer in hand. A share session never re-sends.
                val outgoing = _state.value as? CallState.Outgoing ?: return
                if (outgoing.peerId != from || outgoing.shareOnly) return
                val sdp = pendingLocalOfferSdp ?: return
                sendSignal(from) {
                    put("type", "invite")
                    put("video", outgoing.video)
                    put("sdp", sdp)
                }
            }
            "accept" -> {
                val outgoing = _state.value as? CallState.Outgoing ?: return
                if (outgoing.peerId != from) return
                val sdp = message["sdp"]?.jsonPrimitive?.contentOrNull ?: return
                val pc = peerConnection ?: return
                val generation = callGeneration
                pc.setRemoteDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        if (generation != callGeneration ||
                            activePeerId != from
                        ) return
                        remoteDescriptionSet = true
                        flushQueuedRemoteCandidates()
                        cancelRingTimeout()
                        // §119: the call connected — the invite
                        // re-send has done its job.
                        stopInviteResend()
                        _state.value = CallState.InCall(
                            from, outgoing.video, System.currentTimeMillis(),
                            shareOnly = outgoing.shareOnly
                        )
                        if (outgoing.shareOnly) {
                            // §79: the session is connected — only
                            // NOW does the screen capture start and
                            // the sharebegin row get written. Before
                            // this moment the peer saw nothing.
                            emitShareEvent("started")
                            // §175.3: bind the stored consent to
                            // this session before arming capture.
                            val now = _state.value as? CallState.InCall
                            screenConsentPeerId = from
                            screenConsentStartedMs = now?.startedMs ?: 0L
                            screenConsentGeneration = callGeneration
                            armShareCapture()
                        }
                    }

                    override fun onSetFailure(error: String?) {
                        if (activePeerId == from) {
                            _notices.tryEmit(EndReason.FAILED)
                            endLocally()
                        }
                    }
                }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
            }
            "reject" -> {
                val outgoing = _state.value as? CallState.Outgoing ?: return
                if (outgoing.peerId != from) return
                if (outgoing.shareOnly) {
                    emitShareEvent("failed")
                } else {
                    _callLogEvents.tryEmit(CallLogEvent(from, "rejected", 0))
                    _notices.tryEmit(EndReason.REJECTED)
                }
                endLocally()
            }
            "cancel" -> {
                when (val current = _state.value) {
                    is CallState.Incoming -> {
                        if (current.peerId != from) return
                        // The caller logs "cancelled"; the callee logs nothing.
                        endLocally()
                    }
                    is CallState.InCall -> {
                        if (current.peerId != from) return
                        // §57: the cancel crossed with my accept() —
                        // the caller already ended and logged
                        // "cancelled", I am holding a call that will
                        // never connect. Honour the cancel, but only
                        // while the call is young (CallRacePolicy): an
                        // older cancel is a stale signal, and acting on
                        // it could kill a healthy established call.
                        if (CallRacePolicy.cancelEndsYoungCall(
                                current.startedMs, System.currentTimeMillis()
                            )
                        ) {
                            endLocally()
                        }
                    }
                    else -> return
                }
            }
            "hangup" -> {
                val inCall = _state.value as? CallState.InCall ?: return
                if (inCall.peerId != from) return
                // §57: the caller side alone writes "ended" — that is
                // me exactly when the callee is the one hanging up.
                // §79: share sessions write the share row instead.
                if (iAmCaller) {
                    if (inCall.shareOnly) {
                        emitShareEvent("ended")
                    } else {
                        _callLogEvents.tryEmit(
                            CallLogEvent(from, "ended", durationSec(inCall.startedMs))
                        )
                    }
                }
                endLocally()
            }
            "busy" -> {
                val outgoing = _state.value as? CallState.Outgoing ?: return
                if (outgoing.peerId != from) return
                if (outgoing.shareOnly) {
                    emitShareEvent("failed")
                } else {
                    _callLogEvents.tryEmit(CallLogEvent(from, "missed", 0))
                    _notices.tryEmit(EndReason.BUSY)
                }
                endLocally()
            }
            "reoffer" -> {
                // §59.12: mid-call renegotiation (the peer added or
                // removed a screen track). Only inside a live call,
                // only from the call's peer.
                val inCall = _state.value as? CallState.InCall ?: return
                if (inCall.peerId != from) return
                val sdp = message["sdp"]?.jsonPrimitive?.contentOrNull ?: return
                val pc = peerConnection ?: return
                val generation = callGeneration
                pc.setRemoteDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        if (generation != callGeneration ||
                            activePeerId != from
                        ) return
                        remoteDescriptionSet = true
                        flushQueuedRemoteCandidates()
                        // §71 F2: in an audio call the renegotiated
                        // SDP is the share's truth — an active video
                        // section means the peer's screen is live, a
                        // port-0 section means they stopped.
                        if (!inCall.video) {
                            _remoteSharing.value =
                                CallSdpLogic.hasActiveVideoSection(sdp)
                        }
                        pc.createAnswer(object : SimpleSdpObserver() {
                            override fun onCreateSuccess(desc: SessionDescription?) {
                                if (generation != callGeneration ||
                                    activePeerId != from
                                ) return
                                if (desc == null) {
                                    AppLog.record(
                                        "call-renegotiate",
                                        IllegalStateException("reanswer desc null")
                                    )
                                    return
                                }
                                pc.setLocalDescription(object : SimpleSdpObserver() {
                                    override fun onSetFailure(error: String?) {
                                        AppLog.record(
                                            "call-renegotiate",
                                            IllegalStateException(
                                                error ?: "setLocal reanswer failed"
                                            )
                                        )
                                    }
                                }, desc)
                                sendSignal(from) {
                                    put("type", "reanswer")
                                    put("sdp", desc.description)
                                }
                            }
                            override fun onCreateFailure(error: String?) {
                                AppLog.record(
                                    "call-renegotiate",
                                    IllegalStateException(
                                        error ?: "createAnswer reoffer failed"
                                    )
                                )
                            }
                        }, MediaConstraints())
                    }
                    override fun onSetFailure(error: String?) {
                        // §175.2: a refused reoffer must not wedge
                        // the call — log it; media keeps the old
                        // description and the peer can retry.
                        AppLog.record(
                            "call-renegotiate",
                            IllegalStateException(error ?: "setRemote reoffer failed")
                        )
                    }
                }, SessionDescription(SessionDescription.Type.OFFER, sdp))
            }
            "reanswer" -> {
                val inCall = _state.value as? CallState.InCall ?: return
                if (inCall.peerId != from) return
                val sdp = message["sdp"]?.jsonPrimitive?.contentOrNull ?: return
                val pc = peerConnection ?: return
                pc.setRemoteDescription(
                    object : SimpleSdpObserver() {
                        override fun onSetFailure(error: String?) {
                            AppLog.record(
                                "call-renegotiate",
                                IllegalStateException(
                                    error ?: "setRemote reanswer failed"
                                )
                            )
                            // §175.2: my reoffer was refused by the
                            // state machine — roll the local offer
                            // back so renegotiation can retry.
                            runCatching {
                                pc.setLocalDescription(
                                    SimpleSdpObserver(),
                                    SessionDescription(
                                        SessionDescription.Type.ROLLBACK, ""
                                    )
                                )
                            }
                        }
                    },
                    SessionDescription(SessionDescription.Type.ANSWER, sdp)
                )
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

    private fun buildPeerConnection(video: Boolean, shareOnly: Boolean = false): PeerConnection? {
        ensureWebRtc()
        val currentFactory = factory ?: return null
        val pc = runCatching {
            // §175.4: observer identity is per-PC (see below);
            // the field is set right after creation, and every
            // callback re-checks it before touching call state.
            currentFactory.createPeerConnection(
                PeerConnection.RTCConfiguration(STUN_SERVERS + TURN_SERVERS),
                makePcObserver()
            )
        }.getOrNull() ?: return null
        peerConnection = pc
        pcObserverHolder.set(pc)
        remoteDescriptionSet = false
        // §57: every new call starts from the same toggle truth.
        _muted.value = false
        _cameraOn.value = true
        // §79: a share session carries no microphone and no camera —
        // the only track it ever gets is the screen track.
        if (!shareOnly) {
            runCatching {
                audioSource = currentFactory.createAudioSource(MediaConstraints())
                audioTrack = currentFactory.createAudioTrack(AUDIO_TRACK_ID, audioSource)
                audioTrack?.let { pc.addTrack(it, listOf(STREAM_ID)) }
            }
        }
        if (video) startVideoCapture(currentFactory, pc)
        return pc
    }

    /**
     * §79: starts a share-only session as the SHARER (the chat
     * request was agreed and risk-confirmed, and the system's
     * MediaProjection consent just came back in [resultCode] /
     * [data]). The peer connection carries no audio and no camera;
     * the screen track joins once the peer's answer lands (see
     * the "accept" signal). Returns false without touching
     * anything when a call or session already owns the controller,
     * or when the media stack will not build — the caller reports
     * the failure honestly and no share row claims a start.
     */
    fun startShareSession(
        peerId: String,
        requestId: String,
        resultCode: Int,
        data: android.content.Intent?
    ): Boolean {
        if (_state.value !is CallState.Idle) return false
        val pc = buildPeerConnection(video = false, shareOnly = true) ?: run {
            _notices.tryEmit(EndReason.FAILED)
            return false
        }
        activePeerId = peerId
        iAmCaller = true
        callOwnerId = myId()
        shareRequestId = requestId
        _shareHost.value = true
        screenConsent = resultCode to data
        _state.value = CallState.Outgoing(peerId, video = false, shareOnly = true)
        armRingTimeout()
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(desc: SessionDescription?) {
                if (desc == null) return
                pc.setLocalDescription(SimpleSdpObserver(), desc)
                sendSignal(peerId) {
                    put("type", "invite")
                    put("kind", "share")
                    put("sr", requestId)
                    put("video", false)
                    put("sdp", desc.description)
                    put("sdpType", desc.type.canonicalForm())
                }
            }

            override fun onCreateFailure(error: String?) {
                if (activePeerId == peerId) {
                    emitShareEvent("failed")
                    endLocally()
                }
            }
        }, MediaConstraints())
        return true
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

    // §175.4: one observer per PeerConnection. The holder is
    // filled in buildPeerConnection; callbacks from a disposed
    // PC (identity mismatch) are dropped instead of ending or
    // feeding the NEXT call.
    private val pcObserverHolder =
        java.util.concurrent.atomic.AtomicReference<PeerConnection?>(null)

    private fun makePcObserver(): PeerConnection.Observer =
        object : PeerConnection.Observer {
        private fun isLivePc(): Boolean {
            val mine = pcObserverHolder.get()
            return mine != null && peerConnection === mine
        }

        override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
            if (!isLivePc()) return
            // §175.6: DISCONNECTED gets a grace deadline instead
            // of hanging forever; recovery cancels it.
            when (state) {
                PeerConnection.IceConnectionState.DISCONNECTED -> {
                    if (iceDisconnectJob?.isActive != true) {
                        val generation = callGeneration
                        iceDisconnectJob = scope.launch {
                            delay(ICE_DISCONNECT_GRACE_MS)
                            if (generation != callGeneration) return@launch
                            if (!isLivePc()) return@launch
                            val current = _state.value
                            if (current is CallState.InCall) {
                                if (current.shareOnly) {
                                    if (iAmCaller) emitShareEvent("failed")
                                } else {
                                    if (iAmCaller) {
                                        _callLogEvents.tryEmit(
                                            CallLogEvent(
                                                current.peerId, "ended",
                                                durationSec(current.startedMs)
                                            )
                                        )
                                    }
                                    _notices.tryEmit(EndReason.DROPPED)
                                }
                                sendSignal(current.peerId) {
                                    put("type", "hangup")
                                }
                                endLocally()
                            }
                        }
                    }
                    return
                }
                PeerConnection.IceConnectionState.CONNECTED,
                PeerConnection.IceConnectionState.COMPLETED -> {
                    iceDisconnectJob?.cancel()
                    iceDisconnectJob = null
                    return
                }
                else -> Unit
            }
            if (state == PeerConnection.IceConnectionState.FAILED) {
                // Media path dead (e.g. NAT pair with no route and no
                // TURN to relay): close the call out honestly — and
                // §57: tell the peer, instead of leaving them in a
                // call whose other end is gone until their own ICE
                // gives up too. The "ended" row stays caller-only:
                // if I am the callee, the hangup I send makes the
                // caller write it; if I am the caller, I write it here.
                when (val current = _state.value) {
                    is CallState.InCall -> {
                        // §79: a dropped share session reports the
                        // share "failed" fact, not a call record.
                        if (current.shareOnly) {
                            if (iAmCaller) emitShareEvent("failed")
                        } else {
                            if (iAmCaller) {
                                _callLogEvents.tryEmit(
                                    CallLogEvent(
                                        current.peerId, "ended",
                                        durationSec(current.startedMs)
                                    )
                                )
                            }
                            // §71 F1: a dropped connection must not read
                            // as the peer hanging up.
                            _notices.tryEmit(EndReason.DROPPED)
                        }
                        sendSignal(current.peerId) { put("type", "hangup") }
                    }
                    is CallState.Outgoing -> {
                        if (current.shareOnly) {
                            emitShareEvent("failed")
                        } else {
                            _notices.tryEmit(EndReason.FAILED)
                        }
                        sendSignal(current.peerId) { put("type", "cancel") }
                    }
                    else -> Unit
                }
                endLocally()
            }
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit

        override fun onIceCandidate(candidate: IceCandidate?) {
            if (!isLivePc()) return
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
            if (!isLivePc()) return
            stream?.videoTracks?.firstOrNull()?.let { setRemoteVideoTrack(it) }
        }

        override fun onRemoveStream(stream: MediaStream?) = Unit

        override fun onDataChannel(channel: DataChannel?) = Unit

        override fun onRenegotiationNeeded() = Unit

        override fun onAddTrack(receiver: RtpReceiver?, streams: Array<MediaStream>?) {
            if (!isLivePc()) return
            (receiver?.track() as? VideoTrack)?.let { setRemoteVideoTrack(it) }
        }
    }

    private fun setRemoteVideoTrack(track: VideoTrack) {
        remoteVideoTrack = track
        runCatching { track.setEnabled(true) }
        remoteRenderer?.let { renderer -> runCatching { track.addSink(renderer) } }
        // §71 F2: a video track arriving inside an audio call can
        // only be the peer's screen share — surface it so the page
        // can put the (already-bound) remote renderer on screen.
        val current = _state.value
        if (current is CallState.InCall && !current.video) {
            _remoteSharing.value = true
        }
    }

    private fun addRemoteCandidate(candidate: IceCandidate) {
        val pc = peerConnection
        if (pc != null && remoteDescriptionSet) {
            runCatching { pc.addIceCandidate(candidate) }
        } else {
            // §175.4/175.6: callbacks arrive on WebRTC threads;
            // the queue is synchronized and capped.
            synchronized(queuedRemoteCandidates) {
                if (queuedRemoteCandidates.size < MAX_QUEUED_CANDIDATES) {
                    queuedRemoteCandidates += candidate
                }
            }
        }
    }

    private fun flushQueuedRemoteCandidates() {
        val pc = peerConnection ?: return
        val queued = synchronized(queuedRemoteCandidates) {
            val copy = queuedRemoteCandidates.toList()
            queuedRemoteCandidates.clear()
            copy
        }
        queued.forEach { runCatching { pc.addIceCandidate(it) } }
    }

    // ================= teardown =================

    private fun durationSec(startedMs: Long): Int =
        ((System.currentTimeMillis() - startedMs) / 1000).toInt().coerceAtLeast(0)

    /** Back to Idle: closes the peer connection and all capture. */
    private fun endLocally() {
        // §174.2: invalidate every in-flight SDP callback.
        callGeneration++
        cancelRingTimeout()
        // §119: the ring is over — stop the invite re-send, the
        // one-shot offer ask, and the call notification, if any.
        stopInviteResend()
        offerPleaseJob?.cancel()
        offerPleaseJob = null
        pendingLocalOfferSdp = null
        runCatching {
            com.tuxunchat.android.util.IncomingCallNotifier(appContext).cancel()
        }
        cleanupMedia()
        activePeerId = null
        iAmCaller = false
        callOwnerId = null
        pendingOfferSdp = null
        // §124.1: a queued accept dies with the call — it must
        // never leak into the next ring.
        _acceptPending.value = false
        // §153 F2: the in-flight accept flag dies with the call
        // too — every failure path funnels through here.
        acceptInFlight = false
        shareRequestId = null
        _shareHost.value = false
        // §175.2/175.3/175.6: no renegotiation, consent or ICE
        // deadline survives into the next call.
        renegotiating = false
        renegotiatePending = false
        iceDisconnectJob?.cancel()
        iceDisconnectJob = null
        screenConsent = null
        screenConsentPeerId = null
        screenConsentStartedMs = 0L
        screenConsentGeneration = -1
        ScreenShareService.onReady = null
        ScreenShareService.onStopRequested = null
        ScreenShareService.onPaymentForeground = null
        _state.value = CallState.Idle
    }

    /** §79: the sharer side reports a share-session fact (see [shareSessionEvents]). */
    private fun emitShareEvent(outcome: String) {
        val peer = activePeerId ?: return
        val request = shareRequestId ?: return
        _shareSessionEvents.tryEmit(ShareSessionEvent(peer, request, outcome))
    }

    /**
     * §57: (re)arms the ringing deadline for the current state. The
     * timeout job re-reads the state when it fires, so a call that
     * connected in the meantime is never touched by a stale timer.
     */
    private fun armRingTimeout() {
        cancelRingTimeout()
        if (!CallTimeoutPolicy.appliesTo(_state.value)) return
        ringTimeoutJob = scope.launch {
            delay(CallTimeoutPolicy.RING_TIMEOUT_MS)
            when (val current = _state.value) {
                is CallState.Outgoing -> {
                    // No answer: the caller side closes the ring and
                    // writes the record ("missed", the same kind the
                    // busy path uses — the callee reads it as the
                    // missed call it was).
                    // §79: a share session times out into a share
                    // "failed" fact instead — no call-log row, no
                    // missed-call toast for a screen share.
                    sendSignal(current.peerId) { put("type", "cancel") }
                    if (current.shareOnly) {
                        emitShareEvent("failed")
                    } else {
                        _callLogEvents.tryEmit(CallLogEvent(current.peerId, "missed", 0))
                        _notices.tryEmit(EndReason.MISSED)
                    }
                    endLocally()
                }
                is CallState.Incoming -> {
                    // The caller vanished without a cancel reaching
                    // me (app killed, signal lost). The callee writes
                    // no record for an unanswered call (§18.16).
                    endLocally()
                }
                else -> Unit
            }
        }
    }

    private fun cancelRingTimeout() {
        ringTimeoutJob?.cancel()
        ringTimeoutJob = null
    }

    private fun cleanupMedia() {
        // §59.12: a share never survives its call. §71 F5: teardown
        // form — no sender surgery, no renegotiation on a dying PC.
        if (_screenSharing.value || screenTrack != null ||
            screenCapturer != null || screenSource != null
        ) {
            stopScreenShare(teardown = true)
        }
        _remoteSharing.value = false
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
        pcObserverHolder.set(null)
        remoteDescriptionSet = false
        synchronized(queuedRemoteCandidates) {
            queuedRemoteCandidates.clear()
        }
        restoreAudioMode()
    }

    /**
     * §71 F8: the call holds audio focus for its whole life. Before
     * this, nothing in the call stack touched focus: other apps'
     * audio fought the call, and when another call stole the audio
     * mode and later handed focus back, nobody re-asserted
     * MODE_IN_COMMUNICATION or the speaker choice. On regain (and
     * only while a call is still up) the listener re-applies both
     * from the controller's own truths.
     */
    private var callFocusRequest: AudioFocusRequest? = null

    @Suppress("DEPRECATION") // isSpeakerphoneOn: see setSpeaker.
    private val callFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_GAIN &&
            _state.value !is CallState.Idle
        ) {
            val manager = audioManager ?: return@OnAudioFocusChangeListener
            runCatching {
                manager.mode = AudioManager.MODE_IN_COMMUNICATION
                manager.isSpeakerphoneOn = _speakerOn.value
            }
        }
    }

    /**
     * §129.1: a real call takes the audio — the Application wires
     * this to the music player so a call never lets a song resume
     * by itself afterwards. Fires only from [enterCallAudioMode]
     * (dial / accept, never share-only sessions).
     */
    var onCallAudioStarted: (() -> Unit)? = null

    @Suppress("DEPRECATION") // isSpeakerphoneOn: see setSpeaker.
    private fun enterCallAudioMode(speaker: Boolean) {
        _speakerOn.value = speaker
        val manager = audioManager ?: return
        runCatching {
            manager.mode = AudioManager.MODE_IN_COMMUNICATION
            manager.isSpeakerphoneOn = speaker
        }
        // §71 F8: (re)take focus for this call — any previous
        // request is abandoned first so calls never stack requests.
        callFocusRequest?.let {
            runCatching { manager.abandonAudioFocusRequest(it) }
        }
        val request = AudioFocusRequest.Builder(
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setOnAudioFocusChangeListener(callFocusListener)
            .build()
        callFocusRequest = request
        runCatching { manager.requestAudioFocus(request) }
        // §129.1: the call just took transient focus — the music
        // player would treat that loss as brief and resume on
        // GAIN if the call ends within 60 s. A call start is a
        // deliberate pause instead, so nothing auto-resumes after
        // the call (64's acceptance: music never restarts itself
        // after a call, the user taps play). Guarded: a listener
        // failure must never break the call setup above it.
        runCatching { onCallAudioStarted?.invoke() }
    }

    @Suppress("DEPRECATION") // isSpeakerphoneOn: see setSpeaker.
    private fun restoreAudioMode() {
        val manager = audioManager ?: return
        callFocusRequest?.let {
            runCatching { manager.abandonAudioFocusRequest(it) }
        }
        callFocusRequest = null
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
        // §175.6: ICE disconnect grace before the call is
        // declared dropped.
        private const val ICE_DISCONNECT_GRACE_MS = 15_000L
        private const val MAX_QUEUED_CANDIDATES = 100
        private const val STREAM_ID = "tuxunchat-call"
        private const val AUDIO_TRACK_ID = "audio1"
        private const val VIDEO_TRACK_ID = "video1"
        // The screen track id moved to ShareCaptureSpec (§82.4).
        // The CALL CAMERA's capture shape (startVideoCapture).
        // The screen share's shape lives in
        // data/share/ShareCaptureSpec (§82.4) — same numbers,
        // different source on purpose; do not merge.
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
