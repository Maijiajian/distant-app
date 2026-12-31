package com.ourspace.app.sync

import com.ourspace.app.data.SpaceRepository
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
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
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.concurrent.Executors

/**
 * 一起看片时的实时视频通话（WebRTC，与网页版互通）。
 * 信令复用现有加密房间通道（type = rtc_offer / rtc_answer / rtc_ice / rtc_bye），
 * 只有同一个空间里的两个成员才拿得到密钥，外人无法加入。
 * 摄像头 / 麦克风默认关闭，只有用户点了开关才会采集。
 */
class CallManager(private val repo: SpaceRepository) {
    data class Ui(
        val active: Boolean = false,
        val camOn: Boolean = false,
        val micOn: Boolean = false,
        val front: Boolean = true,
        val partnerCam: Boolean = false,
        val partnerMic: Boolean = false,
        val conn: String = "",
        val err: String = ""
    )

    val state = MutableStateFlow(Ui())

    private var egl: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var pc: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var audioSender: RtpSender? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var videoSender: RtpSender? = null
    private var capturer: CameraVideoCapturer? = null
    private var remoteVideo: VideoTrack? = null
    private var localRenderer: SurfaceViewRenderer? = null
    private var remoteRenderer: SurfaceViewRenderer? = null
    private var textureHelper: SurfaceTextureHelper? = null
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile private var remoteDescSet = false
    private val pendingIce = ArrayList<JSONObject>()

    /** STUN 服务器在真正建连时才创建（构造 CallManager 时完全不碰 WebRTC，避免开影院就崩） */
    private fun iceServers(): List<PeerConnection.IceServer> = listOf(
        PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder("stun:stun.qq.com:3478").createIceServer(),
        PeerConnection.IceServer.builder("stun:stun.miwifi.com:3478").createIceServer()
    )

    private fun ensureFactory() {
        if (factory != null) return
        val ctx = repo.app
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(ctx).createInitializationOptions()
        )
        val e = EglBase.create()
        egl = e
        val adm = JavaAudioDeviceModule.builder(ctx)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .createAudioDeviceModule()
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(e.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(e.eglBaseContext))
            .setAudioDeviceModule(adm)
            .createPeerConnectionFactory()
    }

    fun eglContext(): EglBase.Context? {
        ensureFactory()
        return egl?.eglBaseContext
    }

    fun attachLocal(v: SurfaceViewRenderer?) {
        localRenderer = v
        if (v != null) runCatching { videoTrack?.addSink(v) }
    }

    fun attachRemote(v: SurfaceViewRenderer?) {
        remoteRenderer = v
        if (v != null) runCatching { remoteVideo?.addSink(v) }
    }

    private fun sdp(onCreate: (SessionDescription) -> Unit, onFail: (String) -> Unit) = object : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription?) {
            if (desc != null) onCreate(desc)
        }

        override fun onSetSuccess() {}
        override fun onCreateFailure(err: String?) {
            onFail(err ?: "sdp 失败")
        }

        override fun onSetFailure(err: String?) {
            onFail(err ?: "sdp 失败")
        }
    }

    private fun setLocal(p: PeerConnection, desc: SessionDescription, onOk: () -> Unit) {
        p.setLocalDescription(object : SdpObserver {
            override fun onCreateSuccess(d: SessionDescription?) {}
            override fun onSetSuccess() {
                onOk()
            }

            override fun onCreateFailure(e: String?) {}
            override fun onSetFailure(e: String?) {
                U { it.copy(err = "本地描述设置失败：${e ?: ""}") }
            }
        }, desc)
    }

    private fun setRemote(p: PeerConnection, desc: SessionDescription, onOk: () -> Unit) {
        p.setRemoteDescription(object : SdpObserver {
            override fun onCreateSuccess(d: SessionDescription?) {}
            override fun onSetSuccess() {
                remoteDescSet = true
                flushIce(p)
                onOk()
            }

            override fun onCreateFailure(e: String?) {}
            override fun onSetFailure(e: String?) {
                U { it.copy(err = "对方描述解析失败：${e ?: ""}") }
            }
        }, desc)
    }

    private fun ensurePc() {
        if (pc != null) return
        ensureFactory()
        val cfg = PeerConnection.RTCConfiguration(iceServers()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        pc = factory!!.createPeerConnection(cfg, object : PeerConnection.Observer {
            override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) {
                val label = when (s) {
                    PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> "connected"
                    PeerConnection.IceConnectionState.DISCONNECTED -> "reconnecting"
                    PeerConnection.IceConnectionState.FAILED -> "failed"
                    PeerConnection.IceConnectionState.CHECKING -> "connecting"
                    else -> null
                } ?: return
                U { it.copy(conn = label) }
            }

            override fun onIceConnectionReceivingChange(b: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidate(c: IceCandidate?) {
                if (c == null) return
                val o = JSONObject()
                o.put("candidate", c.sdp)
                o.put("sdpMid", c.sdpMid)
                o.put("sdpMLineIndex", c.sdpMLineIndex)
                repo.sync.sendRoom("rtc_ice", o.toString(), "")
            }

            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
            override fun onAddStream(s: MediaStream?) {}
            override fun onRemoveStream(s: MediaStream?) {}
            override fun onDataChannel(d: org.webrtc.DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                receiver?.track()?.let { onRemoteTrack(it) }
            }

            override fun onTrack(t: RtpTransceiver?) {
                t?.receiver?.track()?.let { onRemoteTrack(it) }
            }
        })
    }

    private fun onRemoteTrack(t: MediaStreamTrack) {
        when (t.kind()) {
            "video" -> {
                val vt = t as VideoTrack
                remoteVideo = vt
                remoteRenderer?.let { r -> runCatching { vt.addSink(r) } }
                U { it.copy(partnerCam = true, active = true) }
            }
            "audio" -> {
                runCatching { t.setEnabled(true) }
                U { it.copy(partnerMic = true, active = true) }
            }
        }
    }

    private fun U(f: (Ui) -> Ui) {
        state.value = f(state.value)
    }

    /** 打开 / 关闭摄像头（默认关；打开时才采集） */
    fun setCam(on: Boolean) {
        if (!on) {
            stopCamera()
            U { it.copy(camOn = false) }
            if (!state.value.micOn) maybeEnd() else renegotiate()
            return
        }
        try {
            ensurePc()
            startCapture(state.value.front)
            U { it.copy(camOn = true, active = true, err = "") }
            renegotiate()
        } catch (e: Throwable) {
            U { it.copy(err = "摄像头打开失败：${e.message ?: "权限被拒绝或无可用摄像头"}") }
        }
    }

    private fun stopCamera() {
        runCatching { capturer?.stopCapture() }
        runCatching { capturer?.dispose() }
        capturer = null
        videoSender?.let { s -> runCatching { pc?.removeTrack(s) } }
        videoSender = null
        localRenderer?.let { r -> runCatching { videoTrack?.removeSink(r) } }
        runCatching { videoTrack?.dispose() }
        videoTrack = null
        runCatching { videoSource?.dispose() }
        videoSource = null
        runCatching { textureHelper?.dispose() }
        textureHelper = null
    }

    private fun startCapture(front: Boolean) {
        val ctx = repo.app
        val en = Camera2Enumerator(ctx)
        val name = en.deviceNames.firstOrNull { if (front) en.isFrontFacing(it) else en.isBackFacing(it) }
            ?: en.deviceNames.firstOrNull()
            ?: throw IllegalStateException("没有可用摄像头")
        val cap: CameraVideoCapturer = en.createCapturer(name, null)
        val vs = factory!!.createVideoSource(false)
        val track = factory!!.createVideoTrack("video0", vs)
        val helper = SurfaceTextureHelper.create("os_capture", egl!!.eglBaseContext)
        cap.initialize(helper, ctx, vs.capturerObserver)
        cap.startCapture(640, 480, 20)
        capturer = cap
        videoSource = vs
        videoTrack = track
        textureHelper = helper
        localRenderer?.let { r -> runCatching { track.addSink(r) } }
        videoSender = pc?.addTrack(track, listOf("stream0"))
    }

    fun switchCamera() {
        val cap = capturer ?: return
        cap.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFront: Boolean) {
                U { it.copy(front = isFront) }
            }

            override fun onCameraSwitchError(msg: String?) {}
        })
    }

    /** 麦克风开关（回声消除 / 降噪由 JavaAudioDeviceModule 打开） */
    fun setMic(on: Boolean) {
        if (!on) {
            audioTrack?.let { t -> runCatching { t.setEnabled(false) } }
            U { it.copy(micOn = false) }
            if (!state.value.camOn) maybeEnd() else renegotiate()
            return
        }
        try {
            ensurePc()
            if (audioTrack == null) {
                val src = factory!!.createAudioSource(MediaConstraints())
                val track = factory!!.createAudioTrack("audio0", src)
                audioSource = src
                audioTrack = track
                audioSender = pc?.addTrack(track, listOf("stream0"))
            }
            audioTrack?.setEnabled(true)
            U { it.copy(micOn = true, active = true, err = "") }
            renegotiate()
        } catch (e: Throwable) {
            U { it.copy(err = "麦克风打开失败：${e.message ?: "权限被拒绝"}") }
        }
    }

    /** 本地音轨 / 视频轨变化后重新协商 */
    private fun renegotiate() {
        val p = pc ?: return
        if (!state.value.camOn && !state.value.micOn) return
        exec.execute {
            p.createOffer(sdp(onCreate = { desc ->
                setLocal(p, desc) {
                    repo.sync.sendRoom(
                        "rtc_offer",
                        JSONObject().put("type", "offer").put("sdp", desc.description).toString(), ""
                    )
                }
            }, onFail = { e -> U { it.copy(err = "通话连接失败：$e") } }), MediaConstraints())
        }
    }

    /** 收到对方的信令 */
    fun onSignal(type: String, from: String, payload: String) {
        if (from == repo.myId) return
        try {
            when (type) {
                "rtc_offer" -> {
                    ensurePc()
                    U { it.copy(active = true) }
                    val sdpText = JSONObject(payload).optString("sdp")
                    val p = pc ?: return
                    exec.execute {
                        setRemote(p, SessionDescription(SessionDescription.Type.OFFER, sdpText)) {
                            p.createAnswer(sdp(onCreate = { ans ->
                                setLocal(p, ans) {
                                    repo.sync.sendRoom(
                                        "rtc_answer",
                                        JSONObject().put("type", "answer").put("sdp", ans.description).toString(), ""
                                    )
                                }
                            }, onFail = { e -> U { it.copy(err = "接听失败：$e") } }), MediaConstraints())
                        }
                    }
                }
                "rtc_answer" -> {
                    val sdpText = JSONObject(payload).optString("sdp")
                    val p = pc ?: return
                    exec.execute {
                        setRemote(p, SessionDescription(SessionDescription.Type.ANSWER, sdpText)) {}
                    }
                }
                "rtc_ice" -> {
                    val o = JSONObject(payload)
                    val p = pc ?: return
                    val cand = IceCandidate(o.optString("sdpMid"), o.optInt("sdpMLineIndex"), o.optString("candidate"))
                    exec.execute {
                        if (!remoteDescSet) synchronized(pendingIce) { pendingIce.add(o) }
                        else runCatching { p.addIceCandidate(cand) }
                    }
                }
                "rtc_bye" -> partnerHungUp()
            }
        } catch (e: Throwable) {
        }
    }

    private fun flushIce(p: PeerConnection) {
        val list = synchronized(pendingIce) { ArrayList(pendingIce).also { pendingIce.clear() } }
        list.forEach { o ->
            runCatching {
                p.addIceCandidate(IceCandidate(o.optString("sdpMid"), o.optInt("sdpMLineIndex"), o.optString("candidate")))
            }
        }
    }

    private fun partnerHungUp() {
        val had = state.value.camOn || state.value.micOn || state.value.active
        stopLocal()
        if (had) repo.toasts.tryEmit("📴 对方的视频通话已结束")
    }

    /** 我自己挂断（通知对方） */
    fun hangUp() {
        repo.sync.sendRoom("rtc_bye", "", "")
        stopLocal()
    }

    private fun maybeEnd() {
        if (!state.value.camOn && !state.value.micOn) {
            repo.sync.sendRoom("rtc_bye", "", "")
            stopLocal()
        }
    }

    private fun stopLocal() {
        stopCamera()
        audioSender?.let { s -> runCatching { pc?.removeTrack(s) } }
        audioSender = null
        runCatching { audioTrack?.dispose() }
        audioTrack = null
        runCatching { audioSource?.dispose() }
        audioSource = null
        remoteVideo = null
        runCatching { pc?.close() }
        runCatching { pc?.dispose() }
        pc = null
        remoteDescSet = false
        synchronized(pendingIce) { pendingIce.clear() }
        state.value = Ui()
    }

    /** 退出观影 / 离开页面：彻底释放摄像头、麦克风与连接 */
    fun release() {
        val had = state.value.camOn || state.value.micOn
        if (had) repo.sync.sendRoom("rtc_bye", "", "")
        stopLocal()
        runCatching { factory?.dispose() }
        factory = null
        runCatching { egl?.release() }
        egl = null
        runCatching { exec.shutdown() }
    }
}
