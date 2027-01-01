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
import org.webrtc.RendererCommon
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 一起看片时的实时视频通话（WebRTC，与网页版互通）。
 *
 * 信令复用现有加密房间通道：rtc_offer / rtc_answer / rtc_ice / rtc_need / rtc_bye。
 *
 * 连接稳定的三条规矩（v1.3.29 重写）：
 *  1. **只有 userId 小的那一方发 offer**（谁小谁主叫）。另一方想开画面时发 `rtc_need` 请主叫方重新 offer，
 *     这样双方同时点「摄像头」也不会互相打断（以前两边都 createOffer → glare → 双双失败）。
 *  2. 创建连接时就预建 video / audio 两个 sendrecv 通道，之后开 / 关摄像头只做
 *     `sender.setTrack()` + `track.setEnabled()`，不再反复 renegotiate。
 *  3. **不再自动挂断**：一方关掉摄像头不会把整条连接拆掉（以前会直接发 rtc_bye 并 close），
 *     只有用户点「挂断」或离开页面才挂。
 *
 * ICE 除了 STUN 还加了几组公共 TURN 中继：国内手机网络大量是对称 NAT / CGNAT，
 * 纯 STUN 打洞经常失败，必须靠中继兜底。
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
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var capturer: CameraVideoCapturer? = null
    private var remoteVideo: VideoTrack? = null
    private var localRenderer: SurfaceViewRenderer? = null
    private var remoteRenderer: SurfaceViewRenderer? = null
    private var textureHelper: SurfaceTextureHelper? = null
    private val exec = Executors.newSingleThreadExecutor()
    private val sched = Executors.newSingleThreadScheduledExecutor()
    private var statsWatch: java.util.concurrent.ScheduledFuture<*>? = null
    @Volatile private var remoteDescSet = false
    private val pendingIce = ArrayList<JSONObject>()
    @Volatile private var offering = false

    /** 谁小谁主叫：双方同时点摄像头时只有一方发 offer，避免 glare */
    private fun iAmOfferer(): Boolean {
        val partner = repo.store.partnerId ?: ""
        return partner.isEmpty() || repo.myId < partner
    }

    /** STUN + 公共 TURN 中继（延迟创建，构造 CallManager 时完全不碰 WebRTC） */
    private fun iceServers(): List<PeerConnection.IceServer> {
        val list = ArrayList<PeerConnection.IceServer>()
        list.add(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
        list.add(PeerConnection.IceServer.builder("stun:stun.cloudflare.com:3478").createIceServer())
        list.add(PeerConnection.IceServer.builder("stun:stun.qq.com:3478").createIceServer())
        list.add(PeerConnection.IceServer.builder("stun:stun.miwifi.com:3478").createIceServer())
        // 公共 TURN 中继（openrelay / metered 免费节点），对称 NAT 下靠它把画面中继过去
        listOf(
            "turn:relay.metered.ca:80",
            "turn:relay.metered.ca:443?transport=tcp"
        ).forEach { url ->
            runCatching {
                list.add(
                    PeerConnection.IceServer.builder(url)
                        .setUsername("openrelayproject")
                        .setPassword("openrelayproject")
                        .createIceServer()
                )
            }
        }
        return list
    }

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

    /** 远端画面真的渲染出第一帧 → 才算「看到对方了」（比 onTrack 准：onTrack 只代表通道建好了） */
    private val remoteEvents = object : RendererCommon.RendererEvents {
        override fun onFirstFrameRendered() {
            U { it.copy(partnerCam = true, active = true) }
        }

        override fun onFrameResolutionChanged(width: Int, height: Int, rotation: Int) {}
    }

    fun remoteRendererEvents(): RendererCommon.RendererEvents = remoteEvents

    fun attachRemote(v: SurfaceViewRenderer?) {
        remoteRenderer = v
        if (v != null) runCatching { remoteVideo?.addSink(v) }
    }

    private fun sdp(onCreate: (SessionDescription) -> Unit, onFail: (String) -> Unit) = object : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription?) {
            if (desc != null) onCreate(desc)
        }

        override fun onSetSuccess() {}
        override fun onCreateFailure(err: String?) { onFail(err ?: "sdp 失败") }
        override fun onSetFailure(err: String?) { onFail(err ?: "sdp 失败") }
    }

    private fun setLocal(p: PeerConnection, desc: SessionDescription, onOk: () -> Unit) {
        p.setLocalDescription(object : SdpObserver {
            override fun onCreateSuccess(d: SessionDescription?) {}
            override fun onSetSuccess() { onOk() }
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
                attachLocalTracks(p)
                onOk()
            }

            override fun onCreateFailure(e: String?) {}
            override fun onSetFailure(e: String?) {
                U { it.copy(err = "对方描述解析失败：${e ?: ""}") }
            }
        }, desc)
    }

    /** offerer=true 时预建 video / audio 两个 sendrecv 通道（之后开关摄像头都不用再 renegotiate） */
    private fun ensurePc(offerer: Boolean) {
        if (pc != null) return
        ensureFactory()
        val cfg = PeerConnection.RTCConfiguration(iceServers()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            enableCpuOveruseDetection = true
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
                runCatching {
                    val o = JSONObject()
                    o.put("candidate", c.sdp ?: "")
                    o.put("sdpMid", c.sdpMid ?: "")
                    o.put("sdpMLineIndex", c.sdpMLineIndex)
                    repo.sync.sendRoom("rtc_ice", o.toString(), "")
                }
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
        if (offerer) {
            runCatching {
                val video = RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV)
                pc?.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, video)
                pc?.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO, video)
            }
            exec.execute {
                // 主叫方也允许接收对方的画面
                runCatching { pc?.transceivers?.forEach { it.direction = RtpTransceiver.RtpTransceiverDirection.SEND_RECV } }
            }
        }
        startStatsWatch()
    }

    /**
     * 远端画面「真的在收帧」才算看到对方：只连上但对方还没开摄像头时，
     * unify plan 下也会立刻回调 onTrack，以前会直接当成有画面 → 一片黑。
     */
    private var noVideoTicks = 0

    private fun startStatsWatch() {
        if (statsWatch != null) return
        statsWatch = sched.scheduleWithFixedDelay({
            val p = pc ?: return@scheduleWithFixedDelay
            runCatching {
                p.getStats { report ->
                    var video = false
                    var readable = false
                    try {
                        report.statsMap.values.forEach { st ->
                            val m = st.members
                            val kind = m["kind"] as? String
                            if (kind != null) readable = true
                            if (kind == "video" && ((m["framesDecoded"] as? Number)?.toInt() ?: 0) > 0) video = true
                        }
                    } catch (_: Throwable) {
                    }
                    // 只在确实读到统计时才判断，免得 API 差异把画面判没了
                    if (readable) {
                        if (video) noVideoTicks = 0 else noVideoTicks++
                        if (!video && noVideoTicks >= 3) U { if (it.partnerCam) it.copy(partnerCam = false) else it }
                    }
                }
            }
        }, 1200, 1200, TimeUnit.MILLISECONDS)
    }

    private fun onRemoteTrack(t: MediaStreamTrack) {
        when (t.kind()) {
            "video" -> {
                val vt = t as? VideoTrack ?: return
                remoteVideo = vt
                remoteRenderer?.let { r -> runCatching { vt.addSink(r) } }
                U { it.copy(active = true) }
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

    // ---------------- 本地轨 ----------------

    private fun ensureVideoTrack(): Boolean {
        if (videoTrack != null) return true
        ensureFactory()
        val ctx = repo.app
        val en = Camera2Enumerator(ctx)
        val name = en.deviceNames.firstOrNull { if (state.value.front) en.isFrontFacing(it) else en.isBackFacing(it) }
            ?: en.deviceNames.firstOrNull()
            ?: return false
        val cap = en.createCapturer(name, null)
        val vs = factory!!.createVideoSource(false)
        val track = factory!!.createVideoTrack("video0", vs)
        val helper = SurfaceTextureHelper.create("os_capture", egl!!.eglBaseContext)
        cap.initialize(helper, ctx, vs.capturerObserver)
        capturer = cap
        videoSource = vs
        videoTrack = track
        textureHelper = helper
        localRenderer?.let { r -> runCatching { track.addSink(r) } }
        return true
    }

    private fun ensureAudioTrack(): Boolean {
        if (audioTrack != null) return true
        ensureFactory()
        val src = runCatching { factory!!.createAudioSource(MediaConstraints()) }.getOrNull() ?: return false
        val track = factory!!.createAudioTrack("audio0", src)
        audioSource = src
        audioTrack = track
        return true
    }

    /** 把本地轨贴到已协商好的 transceiver 上（不新增 m-line，不用再 offer） */
    private fun attachLocalTracks(p: PeerConnection) {
        val trs = try {
            p.transceivers
        } catch (_: Throwable) {
            emptyList()
        }
        trs.forEach { t ->
            val kind = runCatching { t.receiver?.track()?.kind() }.getOrNull() ?: return@forEach
            runCatching {
                if (kind == "video") {
                    videoTrack?.let { vt -> t.sender.setTrack(vt, false) }
                    t.direction = RtpTransceiver.RtpTransceiverDirection.SEND_RECV
                } else if (kind == "audio") {
                    audioTrack?.let { at -> t.sender.setTrack(at, false) }
                    t.direction = RtpTransceiver.RtpTransceiverDirection.SEND_RECV
                }
            }
        }
    }

    // ---------------- 对外开关 ----------------

    fun setCam(on: Boolean) {
        if (!on) {
            runCatching { capturer?.stopCapture() }
            runCatching { videoTrack?.setEnabled(false) }
            U { it.copy(camOn = false) }
            return
        }
        try {
            if (!ensureVideoTrack()) {
                U { it.copy(err = "没有可用摄像头") }
                return
            }
            runCatching { capturer?.startCapture(640, 480, 20) }
            runCatching { videoTrack?.setEnabled(true) }
            U { it.copy(camOn = true, active = true, err = "") }
            startOrNegotiate()
        } catch (e: Throwable) {
            U { it.copy(err = "摄像头打开失败：${e.message ?: "权限被拒绝或无可用摄像头"}") }
        }
    }

    fun setMic(on: Boolean) {
        if (!on) {
            runCatching { audioTrack?.setEnabled(false) }
            U { it.copy(micOn = false) }
            return
        }
        try {
            if (!ensureAudioTrack()) {
                U { it.copy(err = "麦克风不可用") }
                return
            }
            runCatching { audioTrack?.setEnabled(true) }
            U { it.copy(micOn = true, active = true, err = "") }
            startOrNegotiate()
        } catch (e: Throwable) {
            U { it.copy(err = "麦克风打开失败：${e.message ?: "权限被拒绝"}") }
        }
    }

    fun switchCamera() {
        val cap = capturer ?: return
        runCatching {
            cap.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
                override fun onCameraSwitchDone(isFront: Boolean) { U { it.copy(front = isFront) } }
                override fun onCameraSwitchError(msg: String?) {}
            })
        }
    }

    // ---------------- 协商 ----------------

    /** 我这边第一次开画面：主叫方直接 offer，被叫方发 rtc_need 请主叫方 offer */
    private fun startOrNegotiate() {
        val p = pc
        if (p != null && remoteDescSet) {
            // 通道已经协商过了：贴上新轨之后要再协商一次，不然对方收不到（谁主叫谁重新 offer）
            exec.execute { runCatching { attachLocalTracks(p) } }
            if (iAmOfferer()) offer() else repo.sync.sendRoom("rtc_need", "", "")
            return
        }
        if (iAmOfferer()) {
            ensurePc(true)
            exec.execute { runCatching { attachLocalTracks(pc!!) } }
            offer()
        } else {
            ensurePc(false)
            repo.sync.sendRoom("rtc_need", "", "")
        }
    }

    private fun offer() {
        val p = pc ?: return
        if (offering) return
        offering = true
        exec.execute {
            try {
                if (p.signalingState() != PeerConnection.SignalingState.STABLE) {
                    offering = false
                    return@execute
                }
                p.createOffer(sdp(onCreate = { desc ->
                    setLocal(p, desc) {
                        offering = false
                        sendSdpWhenReady(p, "rtc_offer")
                    }
                }, onFail = { e ->
                    offering = false
                    U { it.copy(err = "通话连接失败：$e") }
                }), MediaConstraints())
            } catch (t: Throwable) {
                offering = false
                U { it.copy(err = "通话连接失败：${t.message ?: ""}") }
            }
        }
    }

    /** 等 ICE 候选收集完（最多 2.5 秒）再发 SDP：候选直接写进 SDP，公共节点偶尔吞 rtc_ice 消息也能连上 */
    private fun sendSdpWhenReady(p: PeerConnection, type: String) {
        val start = System.currentTimeMillis()
        fun poll() {
            if (pc !== p) return
            val gather = runCatching { p.iceGatheringState() }.getOrNull()
            val timedOut = System.currentTimeMillis() - start > 2500
            if (gather != PeerConnection.IceGatheringState.COMPLETE && !timedOut) {
                runCatching { sched.schedule({ poll() }, 250, TimeUnit.MILLISECONDS) }
                return
            }
            val sdp = runCatching { p.localDescription?.description }.getOrNull() ?: return
            val obj = JSONObject()
                .put("type", if (type == "rtc_offer") "offer" else "answer")
                .put("sdp", sdp)
            repo.sync.sendRoom(type, obj.toString(), "")
        }
        runCatching { sched.schedule({ poll() }, 250, TimeUnit.MILLISECONDS) }
    }

    /** 收到对方的信令 */
    fun onSignal(type: String, from: String, payload: String) {
        if (from == repo.myId) return
        try {
            when (type) {
                "rtc_need" -> {
                    // 对方想开画面 / 想让我重新协商：我是主叫方 → 我重新 offer（自己没开摄像头也能 offer，通道本来就是收发的）
                    if (iAmOfferer()) {
                        ensurePc(true)
                        exec.execute { runCatching { attachLocalTracks(pc!!) } }
                        offer()
                    }
                }
                "rtc_offer" -> {
                    if (iAmOfferer()) return // 我才是主叫方，忽略对方抢着发的 offer
                    ensurePc(false)
                    U { it.copy(active = true) }
                    val sdpText = JSONObject(payload).optString("sdp")
                    val p = pc ?: return
                    exec.execute {
                        setRemote(p, SessionDescription(SessionDescription.Type.OFFER, sdpText)) {
                            p.createAnswer(sdp(onCreate = { ans ->
                                setLocal(p, ans) { sendSdpWhenReady(p, "rtc_answer") }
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

    private fun stopLocal() {
        runCatching { statsWatch?.cancel(false) }
        statsWatch = null
        noVideoTicks = 0
        runCatching { capturer?.stopCapture() }
        runCatching { capturer?.dispose() }
        capturer = null
        runCatching { videoTrack?.dispose() }
        videoTrack = null
        runCatching { videoSource?.dispose() }
        videoSource = null
        runCatching { textureHelper?.dispose() }
        textureHelper = null
        runCatching { audioTrack?.dispose() }
        audioTrack = null
        runCatching { audioSource?.dispose() }
        audioSource = null
        remoteVideo = null
        runCatching { pc?.close() }
        runCatching { pc?.dispose() }
        pc = null
        remoteDescSet = false
        offering = false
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
        runCatching { sched.shutdown() }
        runCatching { exec.shutdown() }
    }
}
