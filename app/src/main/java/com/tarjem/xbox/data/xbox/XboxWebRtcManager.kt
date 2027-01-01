package com.tarjem.xbox.data.xbox

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoTrack
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * Manages the live Xbox Remote Play WebRTC peer connection and taps decoded video frames
 * directly in memory for on-device OCR — no screen-recording permission needed!
 */
class XboxWebRtcManager(
    context: Context,
    private val xHomeClient: XboxXHomeClient
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val eglBase: EglBase = EglBase.create()
    private val peerConnectionFactory: PeerConnectionFactory

    private var peerConnection: PeerConnection? = null
    private var remoteVideoTrack: VideoTrack? = null
    private var previewRenderer: SurfaceViewRenderer? = null
    private var activeSessionId: String? = null
    private var keepAliveJob: Job? = null

    private val localIceCandidates = CopyOnWriteArrayList<RemoteIceCandidatePayload>()
    private val lastFrameCapturedAtMs = AtomicLong(0L)

    @Volatile
    var captureIntervalMs: Long = 650L // ~1.5 FPS default for fast, battery-friendly OCR

    @Volatile
    var onFrameBitmap: ((Bitmap) -> Unit)? = null

    private val _connectionState = MutableStateFlow<StreamConnectionState>(StreamConnectionState.Idle)
    val connectionState: StateFlow<StreamConnectionState> = _connectionState.asStateFlow()

    private val frameTapSink = VideoSink { frame: VideoFrame ->
        val callback = onFrameBitmap ?: return@VideoSink
        val now = System.currentTimeMillis()
        val prev = lastFrameCapturedAtMs.get()
        if (now - prev < captureIntervalMs) return@VideoSink
        if (!lastFrameCapturedAtMs.compareAndSet(prev, now)) return@VideoSink

        val bitmap = videoFrameToBitmap(frame) ?: return@VideoSink
        callback(bitmap)
    }

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(appContext)
                .setEnableInternalTracer(false)
                .createInitializationOptions()
        )
        peerConnectionFactory = PeerConnectionFactory.builder()
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .createPeerConnectionFactory()
    }

    fun attachPreviewRenderer(renderer: SurfaceViewRenderer?) {
        val old = previewRenderer
        if (old != null) {
            remoteVideoTrack?.removeSink(old)
        }
        previewRenderer = renderer
        if (renderer != null) {
            remoteVideoTrack?.addSink(renderer)
        }
    }

    suspend fun connectToConsole(console: XboxConsole): Result<Unit> = runCatching {
        disconnect()
        _connectionState.value = StreamConnectionState.Connecting("جارٍ تشغيل جلسة اللعب عن بُعد على ${console.deviceName}…")

        val session = xHomeClient.startSession(console.serverId).getOrThrow()
        activeSessionId = session.sessionId

        _connectionState.value = StreamConnectionState.Connecting("بانتظار استجابة جهاز Xbox…")
        xHomeClient.waitUntilReadyToConnect(session.sessionId).getOrThrow()

        _connectionState.value = StreamConnectionState.Connecting("جارٍ إنشاء اتصال الفيديو المباشر (WebRTC)…")
        val pc = createPeerConnection(console.deviceName, session.sessionId)
        peerConnection = pc

        // Mandatory receive-only video & audio transceivers + Xbox channels
        pc.addTransceiver(
            MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,
            RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
        )
        pc.addTransceiver(
            MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO,
            RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
        )

        val orderedInit = DataChannel.Init().apply { ordered = true; protocol = "1.0" }
        pc.createDataChannel("control", orderedInit)
        pc.createDataChannel("message", orderedInit)
        pc.createDataChannel("input", DataChannel.Init().apply { ordered = true; protocol = "messageV1" })
        pc.createDataChannel("chat", DataChannel.Init().apply { ordered = true; protocol = "chatV1" })

        val offer = createLocalOffer(pc)
        setLocalDescription(pc, offer)

        _connectionState.value = StreamConnectionState.Connecting("جارٍ تبادل إعدادات البث مع الجهاز…")
        val remoteAnswerSdp = xHomeClient.sendSdpOffer(session.sessionId, offer.description).getOrThrow()
        setRemoteDescription(pc, SessionDescription(SessionDescription.Type.ANSWER, remoteAnswerSdp))

        // Wait briefly for initial ICE candidate gathering, then relay via HTTP
        delay(1_200L)
        val remoteCandidates = xHomeClient.exchangeIceCandidates(
            session.sessionId,
            localIceCandidates.toList()
        ).getOrDefault(emptyList())

        remoteCandidates.forEach { cand ->
            pc.addIceCandidate(IceCandidate(cand.sdpMid, cand.sdpMLineIndex ?: 0, cand.candidate))
        }

        startKeepAliveLoop(session.sessionId)
        _connectionState.value = StreamConnectionState.Connected(console.deviceName, session.sessionId)
    }.onFailure { err ->
        Log.e(TAG, "xHome connection failed", err)
        _connectionState.value = StreamConnectionState.Error(err.message ?: "تعذّر الاتصال بجهاز Xbox")
        disconnect(resetState = false)
    }

    fun disconnect(resetState: Boolean = true) {
        keepAliveJob?.cancel()
        keepAliveJob = null

        remoteVideoTrack?.removeSink(frameTapSink)
        previewRenderer?.let { remoteVideoTrack?.removeSink(it) }
        remoteVideoTrack = null

        peerConnection?.close()
        peerConnection?.dispose()
        peerConnection = null
        localIceCandidates.clear()

        val oldSession = activeSessionId
        activeSessionId = null
        if (!oldSession.isNullOrBlank()) {
            scope.launch { xHomeClient.stopSession(oldSession) }
        }

        if (resetState) {
            _connectionState.value = StreamConnectionState.Idle
        }
    }

    private fun startKeepAliveLoop(sessionId: String) {
        keepAliveJob?.cancel()
        keepAliveJob = scope.launch {
            while (isActive) {
                delay(30_000L)
                xHomeClient.sendKeepAlive(sessionId)
            }
        }
    }

    private fun createPeerConnection(consoleName: String, sessionId: String): PeerConnection {
        val rtcConfig = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
        }

        return peerConnectionFactory.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                localIceCandidates.add(
                    RemoteIceCandidatePayload(
                        candidate = candidate.sdp,
                        sdpMid = candidate.sdpMid,
                        sdpMLineIndex = candidate.sdpMLineIndex
                    )
                )
            }

            override fun onTrack(transceiver: RtpTransceiver) {
                val track = transceiver.receiver.track()
                if (track is VideoTrack) {
                    remoteVideoTrack = track
                    track.addSink(frameTapSink)
                    previewRenderer?.let { track.addSink(it) }
                }
            }

            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState) {
                when (newState) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> {
                        _connectionState.value = StreamConnectionState.Connected(consoleName, sessionId)
                    }
                    PeerConnection.IceConnectionState.FAILED -> {
                        _connectionState.value = StreamConnectionState.Error("انقطع اتصال WebRTC مع جهاز Xbox.")
                    }
                    PeerConnection.IceConnectionState.DISCONNECTED -> {
                        _connectionState.value = StreamConnectionState.Connecting("جارٍ إعادة الاتصال بجهاز Xbox…")
                    }
                    else -> Unit
                }
            }

            override fun onSignalingChange(s: PeerConnection.SignalingState?) = Unit
            override fun onIceConnectionReceivingChange(b: Boolean) = Unit
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) = Unit
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) = Unit
            override fun onAddStream(s: MediaStream?) = Unit
            override fun onRemoveStream(s: MediaStream?) = Unit
            override fun onDataChannel(dc: DataChannel?) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onAddTrack(r: RtpReceiver?, s: Array<out MediaStream>?) = Unit
        }) ?: error("فشل إنشاء PeerConnection")
    }

    private suspend fun createLocalOffer(pc: PeerConnection): SessionDescription {
        val deferred = CompletableDeferred<SessionDescription>()
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
        }
        pc.createOffer(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription) { deferred.complete(desc) }
            override fun onCreateFailure(err: String?) { deferred.completeExceptionally(IllegalStateException(err)) }
            override fun onSetSuccess() = Unit
            override fun onSetFailure(err: String?) = Unit
        }, constraints)
        return deferred.await()
    }

    private suspend fun setLocalDescription(pc: PeerConnection, sdp: SessionDescription) {
        val deferred = CompletableDeferred<Unit>()
        pc.setLocalDescription(object : SdpObserver {
            override fun onSetSuccess() { deferred.complete(Unit) }
            override fun onSetFailure(err: String?) { deferred.completeExceptionally(IllegalStateException(err)) }
            override fun onCreateSuccess(desc: SessionDescription?) = Unit
            override fun onCreateFailure(err: String?) = Unit
        }, sdp)
        deferred.await()
    }

    private suspend fun setRemoteDescription(pc: PeerConnection, sdp: SessionDescription) {
        val deferred = CompletableDeferred<Unit>()
        pc.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() { deferred.complete(Unit) }
            override fun onSetFailure(err: String?) { deferred.completeExceptionally(IllegalStateException(err)) }
            override fun onCreateSuccess(desc: SessionDescription?) = Unit
            override fun onCreateFailure(err: String?) = Unit
        }, sdp)
        deferred.await()
    }

    /**
     * Converts a WebRTC VideoFrame (I420) to an Android ARGB Bitmap cleanly on device.
     */
    private fun videoFrameToBitmap(frame: VideoFrame): Bitmap? {
        val i420 = frame.buffer.toI420() ?: return null
        return try {
            val width = i420.width
            val height = i420.height
            val nv21 = ByteArray(width * height * 3 / 2)

            val yBuf = i420.dataY
            val uBuf = i420.dataU
            val vBuf = i420.dataV
            val yStride = i420.strideY
            val uStride = i420.strideU
            val vStride = i420.strideV

            var pos = 0
            for (row in 0 until height) {
                yBuf.position(row * yStride)
                yBuf.get(nv21, pos, width)
                pos += width
            }
            val uvHeight = height / 2
            val uvWidth = width / 2
            for (row in 0 until uvHeight) {
                for (col in 0 until uvWidth) {
                    nv21[pos++] = vBuf.get(row * vStride + col)
                    nv21[pos++] = uBuf.get(row * uStride + col)
                }
            }

            val yuv = YuvImage(nv21, ImageFormat.NV21, width, height, null)
            val out = ByteArrayOutputStream()
            yuv.compressToJpeg(Rect(0, 0, width, height), 80, out)
            val bytes = out.toByteArray()
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (t: Throwable) {
            Log.w(TAG, "Frame conversion failed", t)
            null
        } finally {
            i420.release()
        }
    }

    fun release() {
        disconnect()
        peerConnectionFactory.dispose()
        eglBase.release()
    }

    companion object {
        private const val TAG = "XboxWebRtcManager"
    }
}
