package com.tarjem.xbox.data.xbox

import android.content.Context
import android.graphics.Bitmap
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
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Manages the live Xbox Remote Play WebRTC peer connection:
 *  - Performs the Xbox `control` & `message` DataChannel handshake so the console
 *    recognizes Remote Play as active and doesn't drop the session.
 *  - Sends non-blocking keepalives every 20 seconds.
 *  - Converts I420 frames to Bitmap off the WebRTC decoder thread (fast direct YUV→RGB,
 *    no JPEG compress/decode bottleneck, zero lag/freeze!).
 */
class XboxWebRtcManager(
    context: Context,
    private val xHomeClient: XboxXHomeClient
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val frameScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

    val eglBase: EglBase = EglBase.create()
    private val peerConnectionFactory: PeerConnectionFactory

    private var peerConnection: PeerConnection? = null
    private var remoteVideoTrack: VideoTrack? = null
    private var previewRenderer: SurfaceViewRenderer? = null
    private var activeSessionId: String? = null
    private var keepAliveJob: Job? = null

    private var controlChannel: DataChannel? = null
    private var messageChannel: DataChannel? = null
    private var inputChannel: DataChannel? = null

    private val localIceCandidates = CopyOnWriteArrayList<RemoteIceCandidatePayload>()
    private val lastFrameCapturedAtMs = AtomicLong(0L)
    private val isConvertingFrame = AtomicBoolean(false)

    @Volatile
    var captureIntervalMs: Long = 750L

    @Volatile
    var onFrameBitmap: ((Bitmap) -> Unit)? = null

    private val _connectionState = MutableStateFlow<StreamConnectionState>(StreamConnectionState.Idle)
    val connectionState: StateFlow<StreamConnectionState> = _connectionState.asStateFlow()

    /**
     * Ultra-lightweight VideoSink: never blocks the WebRTC decoder thread.
     * Drops frames whenever conversion/OCR is already running.
     */
    private val frameTapSink = VideoSink { frame: VideoFrame ->
        val callback = onFrameBitmap ?: return@VideoSink
        val now = System.currentTimeMillis()
        val prev = lastFrameCapturedAtMs.get()
        if (now - prev < captureIntervalMs) return@VideoSink
        if (!isConvertingFrame.compareAndSet(false, true)) return@VideoSink
        if (!lastFrameCapturedAtMs.compareAndSet(prev, now)) {
            isConvertingFrame.set(false)
            return@VideoSink
        }

        frame.retain()
        frameScope.launch {
            try {
                val bitmap = i420ToScaledBitmap(frame, targetMaxWidth = 960)
                if (bitmap != null) {
                    callback(bitmap)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Frame convert error", t)
            } finally {
                frame.release()
                isConvertingFrame.set(false)
            }
        }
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

        // Receive-only video & audio transceivers
        pc.addTransceiver(
            MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,
            RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
        )
        pc.addTransceiver(
            MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO,
            RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
        )

        // Official Xbox streaming data channels + observers for active session handshake
        val control = pc.createDataChannel("control", DataChannel.Init().apply {
            ordered = true; protocol = "controlV1"
        })
        val message = pc.createDataChannel("message", DataChannel.Init().apply {
            ordered = true; protocol = "messageV1"
        })
        val input = pc.createDataChannel("input", DataChannel.Init().apply {
            ordered = true; protocol = "1.0"
        })
        pc.createDataChannel("chat", DataChannel.Init().apply {
            ordered = true; protocol = "chatV1"
        })

        controlChannel = control
        messageChannel = message
        inputChannel = input
        registerChannelObservers(control, message)

        val offer = createLocalOffer(pc)
        setLocalDescription(pc, offer)

        _connectionState.value = StreamConnectionState.Connecting("جارٍ تبادل إعدادات البث مع الجهاز…")
        val remoteAnswerSdp = xHomeClient.sendSdpOffer(session.sessionId, offer.description).getOrThrow()
        setRemoteDescription(pc, SessionDescription(SessionDescription.Type.ANSWER, remoteAnswerSdp))

        // Gather initial ICE candidates and relay via HTTP
        delay(1_200L)
        val remoteCandidates = xHomeClient.exchangeIceCandidates(
            session.sessionId,
            localIceCandidates.toList()
        ).getOrDefault(emptyList())

        remoteCandidates.forEach { cand ->
            pc.addIceCandidate(IceCandidate(cand.sdpMid, cand.sdpMLineIndex ?: 0, cand.candidate))
        }

        // Send immediate keepalive and repeat every 20 seconds
        xHomeClient.sendKeepAlive(session.sessionId)
        startKeepAliveLoop(session.sessionId)
        _connectionState.value = StreamConnectionState.Connected(console.deviceName, session.sessionId)
    }.onFailure { err ->
        Log.e(TAG, "xHome connection failed", err)
        _connectionState.value = StreamConnectionState.Error(err.message ?: "تعذّر الاتصال بجهاز Xbox")
        disconnect(resetState = false)
    }

    /**
     * Sends the minimal `control` authorizationRequest and `message` handshake packets
     * so Xbox marks the Remote Play stream as an active session instead of timing out.
     */
    private fun registerChannelObservers(control: DataChannel, message: DataChannel) {
        control.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(prev: Long) = Unit
            override fun onStateChange() {
                if (control.state() == DataChannel.State.OPEN) {
                    val authReq = """{"message":"authorizationRequest","accessKey":"4f199c8e-5234-4f0c-9514-319f8961f478"}"""
                    sendJsonText(control, authReq)
                    val keyframeReq = """{"message":"videoKeyframeRequested","ifrRequested":true}"""
                    sendJsonText(control, keyframeReq)
                }
            }
            override fun onMessage(buffer: DataChannel.Buffer) = Unit
        })

        message.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(prev: Long) = Unit
            override fun onStateChange() {
                if (message.state() == DataChannel.State.OPEN) {
                    val cv = UUID.randomUUID().toString()
                    val handshake = """{"type":"Handshake","version":"messageV1","id":"${UUID.randomUUID()}","cv":"$cv"}"""
                    sendJsonText(message, handshake)
                }
            }
            override fun onMessage(buffer: DataChannel.Buffer) {
                val data = ByteArray(buffer.data.remaining())
                buffer.data.get(data)
                val text = String(data, StandardCharsets.UTF_8)
                // Respond to Xbox TransactionStart / HandshakeAck if needed
                if (text.contains("\"HandshakeAck\"")) {
                    Log.i(TAG, "Xbox message channel HandshakeAck received")
                }
            }
        })
    }

    private fun sendJsonText(channel: DataChannel, text: String) {
        runCatching {
            val bytes = text.toByteArray(StandardCharsets.UTF_8)
            channel.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
        }
    }

    fun disconnect(resetState: Boolean = true) {
        keepAliveJob?.cancel()
        keepAliveJob = null

        remoteVideoTrack?.removeSink(frameTapSink)
        previewRenderer?.let { remoteVideoTrack?.removeSink(it) }
        remoteVideoTrack = null

        runCatching { controlChannel?.close() }
        runCatching { messageChannel?.close() }
        runCatching { inputChannel?.close() }
        controlChannel = null
        messageChannel = null
        inputChannel = null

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
                delay(20_000L)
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
     * Direct downscaled I420 → ARGB_8888 conversion on CPU without JPEG encode/decode.
     * Orders of magnitude faster than YuvImage + BitmapFactory and never stalls playback!
     */
    private fun i420ToScaledBitmap(frame: VideoFrame, targetMaxWidth: Int): Bitmap? {
        val i420 = frame.buffer.toI420() ?: return null
        return try {
            val srcW = i420.width
            val srcH = i420.height
            val step = if (srcW > targetMaxWidth) (srcW / targetMaxWidth).coerceAtLeast(2) else 1
            val outW = (srcW / step).coerceAtLeast(1)
            val outH = (srcH / step).coerceAtLeast(1)

            val yBuf = i420.dataY
            val uBuf = i420.dataU
            val vBuf = i420.dataV
            val yStride = i420.strideY
            val uStride = i420.strideU
            val vStride = i420.strideV

            val pixels = IntArray(outW * outH)
            var idx = 0
            for (y in 0 until outH) {
                val sy = y * step
                val yRow = sy * yStride
                val uvRowU = (sy shr 1) * uStride
                val uvRowV = (sy shr 1) * vStride
                for (x in 0 until outW) {
                    val sx = x * step
                    val yVal = (yBuf.get(yRow + sx).toInt() and 0xFF) - 16
                    val uvX = sx shr 1
                    val uVal = (uBuf.get(uvRowU + uvX).toInt() and 0xFF) - 128
                    val vVal = (vBuf.get(uvRowV + uvX).toInt() and 0xFF) - 128

                    val c = if (yVal < 0) 0 else yVal
                    val r = (1192 * c + 1634 * vVal) shr 10
                    val g = (1192 * c - 833 * vVal - 400 * uVal) shr 10
                    val b = (1192 * c + 2066 * uVal) shr 10

                    pixels[idx++] = (0xFF shl 24) or
                        (r.coerceIn(0, 255) shl 16) or
                        (g.coerceIn(0, 255) shl 8) or
                        b.coerceIn(0, 255)
                }
            }
            Bitmap.createBitmap(pixels, outW, outH, Bitmap.Config.ARGB_8888)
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
