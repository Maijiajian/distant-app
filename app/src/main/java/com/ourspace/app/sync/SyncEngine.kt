package com.ourspace.app.sync

import android.util.Log
import com.ourspace.app.core.Crypto
import com.ourspace.app.core.Topics
import com.ourspace.app.data.AppJson
import com.ourspace.app.data.AdminRegMember
import com.ourspace.app.data.AdminRegStats
import com.ourspace.app.data.BindPayload
import com.ourspace.app.data.BlobAck
import com.ourspace.app.data.JoinRequest
import com.ourspace.app.data.JoinResponse
import com.ourspace.app.data.Presence
import com.ourspace.app.data.RoomMsg
import com.ourspace.app.data.SpaceAdmin
import com.ourspace.app.data.SpaceRepository
import com.ourspace.app.data.Profile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 同步引擎：所有数据都通过公共 MQTT Broker 的“主题”中转，载荷使用情侣空间密钥做 AES-256-GCM 端到端加密。
 * - 共享状态：保留消息 + CRDT 合并（离线也能最终一致）
 * - 在线状态：遗嘱消息 + 心跳保留消息
 * - 照片：分片加密传输 + ACK 重发队列
 * - 绑定握手：邀请码派生主题 + ECDH 会话密钥（一次性、双方确认）
 */
class SyncEngine(private val repo: SpaceRepository) {
    private val tag = "OurSpaceSync"
    private var client: MqttClient? = null
    private var presenceJob: Job? = null
    private var onlineWatchJob: Job? = null
    private var publishJob: Job? = null
    private var blobLoopJob: Job? = null
    private var joinJob: Job? = null

    private var currentSpaceId: String? = null
    private var currentKey: ByteArray? = null
    private var currentInviteCode: String? = null
    private var currentPartnerId: String? = null

    // 加入方握手上下文
    @Volatile private var joinCode: String? = null
    @Volatile private var joinKey: Crypto.EcKey? = null
    @Volatile private var joinRequestBytes: ByteArray? = null
    @Volatile private var joinRequestTs: Long = 0
    private val recentlyApproved = HashMap<String, Pair<Long, ByteArray>>() // userId -> (ts, responseBytes)
    @Volatile private var lastExpiredNoticeAt = 0L
    @Volatile private var lastAdminRegAt = 0L
    private val blobSentAt = ConcurrentHashMap<String, Long>()
    private val sendingNow = HashSet<String>()

    val liveSender: LiveVideoSender by lazy {
        LiveVideoSender(repo) { streamId, idx, total, data -> sendLiveChunk(streamId, idx, total, data) }
    }

    /** 本地视频实时同看：如果当前房间是我发起的本地视频，就启动边播边传 */
    fun syncLiveSenderForRoom(room: com.ourspace.app.data.FilmRoomState) {
        val isLiveOwner = room.active && room.kind == "local" &&
            room.videoId.startsWith(LiveConst.PREFIX) && room.videoOwner == repo.myId
        if (isLiveOwner) {
            if (liveSender.streamId != room.videoId || !liveSender.isActive()) liveSender.start(room)
        } else if (liveSender.isActive()) {
            liveSender.stop()
        }
    }

    private suspend fun sendLiveChunk(streamId: String, idx: Int, total: Int, data: ByteArray) {
        val sid = currentSpaceId ?: return
        val key = currentKey ?: return
        val c = client ?: return
        if (!c.isConnected()) return
        val plain = ByteArray(2 + data.size)
        plain[0] = ((total shr 8) and 0xFF).toByte()
        plain[1] = (total and 0xFF).toByte()
        System.arraycopy(data, 0, plain, 2, data.size)
        val enc = Crypto.encrypt(key, plain, "blob|$streamId|$idx")
        c.publish(Topics.blob(sid, streamId, idx), enc, retain = false)
    }
    private val assemblies = HashMap<String, ChunkAssembly>()
    @Volatile private var lastPublishAt = 0L

    private class ChunkAssembly(val total: Int) {
        val parts = arrayOfNulls<ByteArray>(total)
        var have = 0
        fun put(i: Int, data: ByteArray) {
            if (i !in 0 until total) return
            if (parts[i] == null) have++
            parts[i] = data
        }
        fun complete(): Boolean = have == total && parts.all { it != null }
        fun join(): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            parts.forEach { out.write(it!!) }
            return out.toByteArray()
        }
    }

    private fun elog(msg: String, e: Throwable? = null) {
        Log.w(tag, msg, e)
    }

    /** 根据当前 store 状态（重）建连接。必须在 repo.io 线程调用。 */
    fun configure() {
        stopClientOnly()
        val store = repo.store
        val spaceId = store.spaceId
        val keyB64 = store.spaceKeyB64
        currentSpaceId = spaceId
        currentKey = keyB64?.let { Crypto.b64d(it) }
        currentInviteCode = store.inviteCode.takeIf { store.inviteActive }
        currentPartnerId = store.partnerId

        val clientId = "os_${repo.myId}_${Crypto.hex(Crypto.randomBytes(3))}"

        if (spaceId != null && currentKey != null) {
            val key = currentKey!!
            val myPresenceTopic = Topics.presence(spaceId, repo.myId)
            val willPayload = buildPresencePayload(online = false, ts = System.currentTimeMillis() + 1)
            val c = MqttClient(
                url = store.brokerUrl,
                clientId = clientId,
                willTopic = myPresenceTopic,
                willPayload = willPayload,
                willRetain = true
            )
            val topics = mutableListOf(
                Topics.state(spaceId),
                "os/v1/s/$spaceId/p/+",
                "os/v1/s/$spaceId/b/#",
                Topics.room(spaceId),
                Topics.ack(spaceId)
            )
            currentInviteCode?.let { topics.add(Topics.invite(it)) }
            c.subscribe(topics)
            c.listener = object : MqttClient.Listener {
                override fun onConnected() {
                    repo.scope.launch { handleConnected() }
                }

                override fun onDisconnected(reason: String) {
                    repo.scope.launch {
                        Log.i(tag, "disconnected: $reason")
                        repo.connState.value = com.ourspace.app.data.ConnState.CONNECTING
                        repo.syncing.value = true
                        repo.connError.value = reason
                    }
                }

                override fun onMessage(topic: String, payload: ByteArray, retained: Boolean) {
                    repo.scope.launch { handleMessage(topic, payload, retained) }
                }
            }
            client = c
            repo.connState.value = com.ourspace.app.data.ConnState.CONNECTING
            repo.syncing.value = true
            c.start()
            startBackgroundLoops()
        } else {
            repo.connState.value = com.ourspace.app.data.ConnState.DISCONNECTED
            repo.syncing.value = false
        }
    }

    private fun stopClientOnly() {
        presenceJob?.cancel(); presenceJob = null
        onlineWatchJob?.cancel(); onlineWatchJob = null
        publishJob?.cancel(); publishJob = null
        blobLoopJob?.cancel(); blobLoopJob = null
        client?.stop()
        client = null
        assemblies.clear()
    }

    fun shutdown() {
        stopClientOnly()
        liveSender.stop()
        joinJob?.cancel(); joinJob = null
        joinCode = null; joinKey = null; joinRequestBytes = null
    }

    private suspend fun handleConnected() {
        repo.connState.value = com.ourspace.app.data.ConnState.ONLINE
        repo.syncing.value = false
        repo.connError.value = ""
        Log.i(tag, "connected")
        // 上线后：发布在线状态 + 重新发布本机状态（保证离线期间的数据尽快收敛）
        publishPresenceNow()
        publishStateNow()
        kickBlobs()
        publishAdminReg(false)
        joinCode?.let { publishJoinRequestNow() }
    }

    private fun startBackgroundLoops() {
        presenceJob?.cancel()
        presenceJob = repo.scope.launch {
            while (isActive) {
                delay(20_000)
                try {
                    publishPresenceNow()
                } catch (e: Exception) {
                    elog("presence loop", e)
                }
            }
        }
        onlineWatchJob?.cancel()
        onlineWatchJob = repo.scope.launch {
            while (isActive) {
                delay(4_000)
                repo.recomputePartnerOnline()
            }
        }
        blobLoopJob?.cancel()
        blobLoopJob = repo.scope.launch {
            while (isActive) {
                delay(4_000)
                try {
                    kickBlobs()
                } catch (e: Exception) {
                    elog("blob loop", e)
                }
                try {
                    publishAdminReg(false)
                } catch (e: Exception) {
                    elog("admin reg loop", e)
                }
            }
        }
    }

    // ---------------- presence ----------------
    private fun buildPresencePayload(online: Boolean, ts: Long): ByteArray {
        val key = currentKey ?: return ByteArray(0)
        val profile = repo.state.value.profiles[repo.myId]
        val p = Presence(
            userId = repo.myId,
            online = online,
            status = profile?.status ?: "online",
            statusText = profile?.statusText ?: "",
            tz = java.util.TimeZone.getDefault().id,
            city = repo.store.cachedCity,
            ts = ts,
            battery = repo.myBatteryLevel(),
            charging = repo.myCharging()
        )
        val plain = AppJson.encodeToString(Presence.serializer(), p).toByteArray()
        return Crypto.encrypt(key, plain, "presence")
    }

    suspend fun publishPresenceNow() {
        val sid = currentSpaceId ?: return
        val key = currentKey ?: return
        val now = System.currentTimeMillis()
        val topic = Topics.presence(sid, repo.myId)
        val payload = buildPresencePayload(online = true, ts = now)
        client?.publish(topic, payload, retain = true)
        repo.myPresence.value = Presence(
            userId = repo.myId,
            online = true,
            status = repo.state.value.profiles[repo.myId]?.status ?: "online",
            statusText = repo.state.value.profiles[repo.myId]?.statusText ?: "",
            tz = java.util.TimeZone.getDefault().id,
            city = repo.store.cachedCity,
            ts = now
        )
        // 本地也缓存一份用于伙伴离线时展示
        repo.recomputePartnerOnline()
    }

    // ---------------- shared state ----------------

    fun schedulePublishState(delayMs: Long = 250) {
        publishJob?.cancel()
        publishJob = repo.scope.launch {
            delay(delayMs)
            publishStateNow()
        }
    }

    suspend fun publishStateNow() {
        val sid = currentSpaceId ?: return
        val key = currentKey ?: return
        if (client?.isConnected() != true) return
        val bytes = AppJson.encodeToString(com.ourspace.app.data.SharedState.serializer(), repo.state.value).toByteArray()
        if (bytes.size > 900_000) {
            Log.w(tag, "state too large: ${bytes.size}")
        }
        val enc = Crypto.encrypt(key, bytes, "state")
        client?.publish(Topics.state(sid), enc, retain = true)
        lastPublishAt = System.currentTimeMillis()
        publishAdminReg(false)
    }

    /**
     * 把「空间编号 + 空间密钥 + 基本信息」用管理口令加密后保留发布到管理登记主题。
     * 只有知道管理口令的人才能解开；没设置管理口令时什么都不发（保持纯端到端加密）。
     */
    suspend fun publishAdminReg(force: Boolean) {
        val sid = currentSpaceId ?: return
        val keyB64 = repo.store.spaceKeyB64 ?: return
        val pwd = repo.store.adminPwd
        if (pwd.isEmpty()) return
        if (client?.isConnected() != true) return
        val now = System.currentTimeMillis()
        if (!force && now - lastAdminRegAt < 30_000L) return
        try {
            val st = repo.state.value
            val uids = listOfNotNull(repo.myId, repo.store.partnerId)
            val members = uids.map { uid ->
                val p = st.profiles[uid]
                AdminRegMember(
                    id = uid,
                    nick = p?.nickname?.takeIf { it.isNotBlank() } ?: repo.store.nickname.ifBlank { "TA" },
                    av = p?.avatar ?: repo.store.avatar
                )
            }
            val stats = AdminRegStats(
                photos = st.photos.count { !it.deleted },
                msgs = st.messages.size,
                annivs = st.anniversaries.count { !it.deleted },
                events = st.events.count { !it.deleted },
                places = st.places.count { !it.deleted }
            )
            val info = SpaceAdmin.buildRegInfo(
                spaceId = sid, spaceKeyB64 = keyB64,
                spaceName = st.meta.spaceName.ifBlank { repo.store.spaceName },
                boundAt = repo.store.boundAt, members = members, stats = stats, device = "app", regAt = now
            )
            val payload = SpaceAdmin.encryptReg(info, pwd)
            if (client?.publish(SpaceAdmin.regTopic(sid), payload, retain = true) == true) lastAdminRegAt = now
        } catch (e: Exception) {
            elog("publishAdminReg", e)
        }
    }

    /**
     * 让这个空间在中转节点上「消失」：把 state / 在线状态的保留消息清空（MQTT 约定：保留消息发空负载即删除）。
     * 两人都退出空间后调用，旧数据和旧位置就不会再被任何人收到。
     */
    suspend fun wipeRetained(spaceId: String, userIds: List<String>) {
        val c = client ?: return
        if (spaceId.isEmpty() || !c.isConnected()) return
        try {
            c.publish(Topics.state(spaceId), ByteArray(0), retain = true)
            for (u in userIds) {
                if (u.isNotEmpty()) c.publish(Topics.presence(spaceId, u), ByteArray(0), retain = true)
            }
        } catch (e: Exception) {
            elog("wipeRetained", e)
        }
    }

    /** 只清掉我自己的在线保留状态（例如我先退出、对方还在用） */
    suspend fun clearMyPresence(spaceId: String, userId: String) {
        val c = client ?: return
        if (spaceId.isEmpty() || userId.isEmpty() || !c.isConnected()) return
        try {
            c.publish(Topics.presence(spaceId, userId), ByteArray(0), retain = true)
        } catch (e: Exception) {
            elog("clearMyPresence", e)
        }
    }

    private suspend fun handleRemoteState(enc: ByteArray) {
        val key = currentKey ?: return
        val plain = Crypto.decrypt(key, enc, "state") ?: return
        val remote = try {
            AppJson.decodeFromString(com.ourspace.app.data.SharedState.serializer(), plain.toString(Charsets.UTF_8))
        } catch (e: Exception) {
            elog("bad state", e); return
        }
        repo.onRemoteState(remote)
    }

    // ---------------- init / invite / join ----------------

    /** 重新生成邀请：更新订阅 */
    fun refreshInviteSubscription() {
        // 最稳妥的方式：直接重连
        repo.scope.launch { configure() }
    }

    /** 加入方：开始监听邀请码通道并发送加入申请 */
    fun beginJoin(code: String, profile: Profile) {
        joinJob?.cancel()
        joinJob = repo.scope.launch {
            stopClientOnly()
            currentSpaceId = null
            currentKey = null
            joinCode = code
            joinKey = Crypto.genEcKey()
            val req = JoinRequest(
                userId = repo.myId,
                nickname = profile.nickname,
                avatar = profile.avatar,
                signature = profile.signature,
                ecdhPub = Crypto.b64(joinKey!!.pub),
                nonce = Crypto.b64(Crypto.randomBytes(16)),
                ts = System.currentTimeMillis()
            )
            joinRequestBytes = AppJson.encodeToString(JoinRequest.serializer(), req).toByteArray()
            joinRequestTs = req.ts
            repo.connState.value = com.ourspace.app.data.ConnState.CONNECTING
            repo.syncing.value = true
            val c = MqttClient(
                url = repo.store.brokerUrl,
                clientId = "os_${repo.myId}_${Crypto.hex(Crypto.randomBytes(3))}"
            )
            c.subscribe(listOf(Topics.inviteResp(code, repo.myId)))
            c.listener = object : MqttClient.Listener {
                override fun onConnected() {
                    repo.scope.launch {
                        repo.connState.value = com.ourspace.app.data.ConnState.ONLINE
                        repo.syncing.value = false
                        publishJoinRequestNow()
                    }
                }

                override fun onDisconnected(reason: String) {
                    repo.scope.launch {
                        repo.connState.value = com.ourspace.app.data.ConnState.CONNECTING
                        repo.syncing.value = true
                    }
                }

                override fun onMessage(topic: String, payload: ByteArray, retained: Boolean) {
                    repo.scope.launch { handleJoinResponse(payload) }
                }
            }
            client = c
            c.start()
            // 定期重发申请（对方可能还没打开 App / 重连后）
            while (isActive && joinCode == code) {
                delay(5_000)
                publishJoinRequestNow()
            }
        }
    }

    fun retryJoinRequest() {
        repo.scope.launch { publishJoinRequestNow() }
    }

    private fun publishJoinRequestNow() {
        val code = joinCode ?: return
        val bytes = joinRequestBytes ?: return
        if (client?.isConnected() == true) {
            client?.publish(Topics.invite(code), bytes, retain = false)
        }
    }

    fun cancelJoin() {
        joinJob?.cancel(); joinJob = null
        joinCode = null; joinKey = null; joinRequestBytes = null
        stopClientOnly()
        repo.connState.value = com.ourspace.app.data.ConnState.DISCONNECTED
        repo.syncing.value = false
    }

    private suspend fun handleJoinRequest(payload: ByteArray) {
        val req = try {
            AppJson.decodeFromString(JoinRequest.serializer(), payload.toString(Charsets.UTF_8))
        } catch (e: Exception) {
            return
        }
        if (req.userId.isEmpty() || req.userId == repo.myId) return
        if (req.ts <= 0) return

        // 已绑定：只对 60 秒内刚同意过的同一个人重发结果，其他人一律忽略（第三人无法加入）
        if (repo.store.partnerId != null) {
            if (req.userId == repo.store.partnerId) {
                val cached = recentlyApproved[req.userId]
                val code = currentInviteCode
                if (cached != null && code != null && System.currentTimeMillis() - cached.first < 120_000) {
                    client?.publish(Topics.inviteResp(code, req.userId), cached.second)
                }
            } else {
                // 告诉申请的人：这边已经和别人绑定啦（避免对方一直傻等）
                val code0 = currentInviteCode ?: repo.store.inviteCode
                if (code0 != null) publishJoinReject(code0, req.userId, "对方已经和别人绑定啦，没法再加入")
            }
            return
        }
        val code = currentInviteCode ?: return
        if (!repo.store.inviteActive) {
            publishJoinReject(code, req.userId, "对方的邀请码已撤销，请让 TA 重新生成一个")
            return
        }
        if (System.currentTimeMillis() > repo.store.inviteExpiresAt) {
            publishJoinReject(code, req.userId, "邀请码已过期，请让 TA 点「换一个」再把新码发给你")
            if (System.currentTimeMillis() - lastExpiredNoticeAt > 60_000) {
                lastExpiredNoticeAt = System.currentTimeMillis()
                repo.toasts.tryEmit("你的邀请码已过期，${req.nickname.ifEmpty { "TA" }} 想加入但进不来，点「换一个」再发一次吧")
            }
            return
        }
        if (req.ts > System.currentTimeMillis() + 10 * 60_000) return
        repo.pendingRequest.value = req
        // 提醒界面
        repo.boundEvents.emit("request:${req.nickname}")
    }

    /** 邀请方：同意绑定。返回是否成功发布响应。 */
    suspend fun approveJoin(req: JoinRequest): Boolean {
        val code = currentInviteCode ?: repo.store.inviteCode ?: return false
        val sid = currentSpaceId ?: repo.store.spaceId ?: return false
        val key = currentKey ?: repo.store.spaceKeyB64?.let { Crypto.b64d(it) } ?: return false
        return try {
            val peerPub = Crypto.b64d(req.ecdhPub)
            val ephemeral = Crypto.genEcKey()
            val shared = Crypto.ecdh(ephemeral.priv, peerPub)
            // 会话密钥统一用「响应里的 nonce」（邀请方生成）派生：加入方解密时用的就是 resp.nonce
            val respNonce = Crypto.randomBytes(16)
            val sessionKey = Crypto.hkdf(shared, respNonce, "ourspace-bind-v1", 32)
            val myProfile = repo.state.value.profiles[repo.myId] ?: Profile(userId = repo.myId)
            val payload = BindPayload(
                spaceId = sid,
                spaceKey = Crypto.b64(key),
                inviter = myProfile,
                meta = repo.state.value.meta,
                ts = System.currentTimeMillis()
            )
            val plain = AppJson.encodeToString(BindPayload.serializer(), payload).toByteArray()
            val cipher = Crypto.encrypt(sessionKey, plain, "bind-v1")
            val resp = JoinResponse(
                ok = true,
                ecdhPub = Crypto.b64(ephemeral.pub),
                nonce = Crypto.b64(respNonce),
                payload = Crypto.b64(cipher)
            )
            val respBytes = AppJson.encodeToString(JoinResponse.serializer(), resp).toByteArray()
            recentlyApproved[req.userId] = System.currentTimeMillis() to respBytes
            val topic = Topics.inviteResp(code, req.userId)
            repeat(3) {
                client?.publish(topic, respBytes, retain = false)
                delay(350)
            }
            true
        } catch (e: Exception) {
            elog("approveJoin", e)
            false
        }
    }

    private fun publishJoinReject(code: String, toUser: String, reason: String) {
        try {
            val resp = JoinResponse(ok = false, reason = reason)
            val bytes = AppJson.encodeToString(JoinResponse.serializer(), resp).toByteArray(Charsets.UTF_8)
            client?.publish(Topics.inviteResp(code, toUser), bytes, retain = false)
        } catch (_: Exception) {
        }
    }

    suspend fun rejectJoin(req: JoinRequest, reason: String) {
        val code = currentInviteCode ?: return
        val resp = JoinResponse(ok = false, reason = reason)
        val bytes = AppJson.encodeToString(JoinResponse.serializer(), resp).toByteArray()
        client?.publish(Topics.inviteResp(code, req.userId), bytes, retain = false)
    }

    private suspend fun handleJoinResponse(payload: ByteArray) {
        val resp = try {
            AppJson.decodeFromString(JoinResponse.serializer(), payload.toString(Charsets.UTF_8))
        } catch (e: Exception) {
            return
        }
        // 已经处理过并成功绑定
        if (repo.store.partnerId != null) return
        if (!resp.ok) {
            repo.onJoinFailed(resp.reason.ifEmpty { "对方暂时无法绑定" })
            return
        }
        val keyPair = joinKey ?: return
        try {
            val peerPub = Crypto.b64d(resp.ecdhPub)
            val shared = Crypto.ecdh(keyPair.priv, peerPub)
            val sessionKey = Crypto.hkdf(shared, Crypto.b64d(resp.nonce), "ourspace-bind-v1", 32)
            val plain = Crypto.decrypt(sessionKey, Crypto.b64d(resp.payload), "bind-v1") ?: return
            val bind = AppJson.decodeFromString(BindPayload.serializer(), plain.toString(Charsets.UTF_8))
            if (bind.spaceId.isEmpty() || bind.spaceKey.isEmpty() || bind.inviter.userId.isEmpty()) return
            joinJob?.cancel(); joinJob = null
            joinCode = null; joinKey = null; joinRequestBytes = null
            repo.applyBoundSpace(bind)
        } catch (e: Exception) {
            elog("handleJoinResponse", e)
        }
    }

    // ---------------- message dispatch ----------------

    private suspend fun handleMessage(topic: String, payload: ByteArray, retained: Boolean) {
        val sid = currentSpaceId ?: return
        val key = currentKey ?: return
        try {
            when {
                topic == Topics.state(sid) -> handleRemoteState(payload)
                topic.startsWith("os/v1/s/$sid/p/") -> {
                    val plain = Crypto.decrypt(key, payload, "presence") ?: return
                    val p = AppJson.decodeFromString(Presence.serializer(), plain.toString(Charsets.UTF_8))
                    if (p.userId != repo.myId) repo.onPartnerPresence(p)
                }
                topic.startsWith("os/v1/s/$sid/b/") -> {
                    val rest = topic.removePrefix("os/v1/s/$sid/b/")
                    val slash = rest.lastIndexOf('/')
                    if (slash <= 0) return
                    val blobId = rest.substring(0, slash)
                    val idx = rest.substring(slash + 1).toIntOrNull() ?: return
                    handleBlobChunk(blobId, idx, payload)
                }
                topic == Topics.ack(sid) -> {
                    val plain = Crypto.decrypt(key, payload, "ack") ?: return
                    val ack = AppJson.decodeFromString(BlobAck.serializer(), plain.toString(Charsets.UTF_8))
                    if (ack.from != repo.myId && ack.photoId.isNotEmpty()) repo.onBlobAcked(ack.photoId)
                }
                topic == Topics.room(sid) -> {
                    val plain = Crypto.decrypt(key, payload, "room") ?: return
                    val msg = AppJson.decodeFromString(RoomMsg.serializer(), plain.toString(Charsets.UTF_8))
                    if (msg.from == repo.myId) return
                    when (msg.type) {
                        "poke" -> {
                            repo.pokes.tryEmit(msg.from)
                            if (!com.ourspace.app.core.AppState.foreground) {
                                com.ourspace.app.core.Notifications.post(
                                    repo.app, 1003,
                                    "💗 TA 想你了",
                                    "${repo.partnerProfile()?.nickname ?: "TA"} 刚刚点了「想你」"
                                )
                            }
                        }
                        "danmaku" -> repo.danmaku.tryEmit(msg)
                        "buffering" -> repo.partnerBuffering.value = System.currentTimeMillis()
                        "blobreq" -> {
                            repo.scope.launch { sendBlobNow(msg.extra) }
                        }
                        "lvneed" -> {
                            val idx = msg.extra.substringAfter(":", "").toIntOrNull()
                            if (idx != null) liveSender.request(idx)
                        }
                        "lvmiss" -> {
                            val parts = msg.extra.split(":")
                            val from = parts.getOrNull(1)?.toIntOrNull()
                            val to = parts.getOrNull(2)?.toIntOrNull()
                            if (from != null && to != null) liveSender.requestRange(from, to)
                        }
                        "movie_invite" -> {
                            val title = msg.text.ifBlank { "一部电影" }
                            repo.movieInvites.tryEmit(title)
                            if (!com.ourspace.app.core.AppState.foreground) {
                                com.ourspace.app.core.Notifications.post(
                                    repo.app, 1001,
                                    "🎬 电影开始啦",
                                    "TA 开始了《$title》，快来一起看！",
                                    openCinema = true
                                )
                            }
                        }
                        "joined" -> {
                            val name = repo.partnerProfile()?.nickname ?: "TA"
                            repo.toasts.tryEmit("$name 来一起看啦 💗")
                        }
                        // 视频通话信令（offer / answer / ice / need / bye）
                        "rtc_offer", "rtc_answer", "rtc_ice", "rtc_need", "rtc_bye" ->
                            repo.call.onSignal(msg.type, msg.from, msg.text)
                        // 桌面小组件的轻互动（摸头 / 爱心 / 抱抱 / 戳一戳 / 想你了 / 自定义短句）
                        "touch" -> {
                            val kind = msg.text.ifBlank { "heart" }
                            val label = com.ourspace.app.widget.TouchKinds.label(kind)
                            val name = repo.partnerProfile()?.nickname ?: "TA"
                            repo.touches.tryEmit(kind)
                            repo.store.lastTouchText = "$name 给你$label"
                            repo.toasts.tryEmit("💞 $name 给你$label")
                            repo.scope.launch { com.ourspace.app.widget.OurSpaceWidgetProvider.updateAll(repo.app) }
                            if (!com.ourspace.app.core.AppState.foreground) {
                                com.ourspace.app.core.Notifications.post(
                                    repo.app, 1004,
                                    "💞 $name 给你$label",
                                    "来自桌面小组件的互动"
                                )
                            }
                        }
                    }
                }
                currentInviteCode != null && topic == Topics.invite(currentInviteCode!!) -> {
                    handleJoinRequest(payload)
                }
            }
        } catch (e: Exception) {
            elog("handleMessage $topic", e)
        }
    }

    // ---------------- room ----------------

    fun sendRoom(type: String, text: String = "", extra: String = "") {
        repo.scope.launch {
            val sid = currentSpaceId ?: return@launch
            val key = currentKey ?: return@launch
            val msg = RoomMsg(type = type, from = repo.myId, ts = System.currentTimeMillis(), text = text, extra = extra)
            val enc = Crypto.encrypt(key, AppJson.encodeToString(RoomMsg.serializer(), msg).toByteArray(), "room")
            client?.publish(Topics.room(sid), enc, retain = false)
        }
    }

    // ---------------- blobs ----------------

    /** 正在边播边传本地视频（实时同看）？这时候照片/头像要让路，否则同一条连接被抢爆、视频必卡 */
    private fun liveVideoBusy(): Boolean {
        val r = repo.state.value.filmRoom
        return r.active && r.kind == "local" && r.videoId.startsWith(LiveConst.PREFIX) && r.videoOwner == repo.myId
    }

    private suspend fun kickBlobs() {
        if (client?.isConnected() != true) return
        repo.retryMissingPartnerBlobs()
        val pending = repo.store.pendingBlobs.toList()
        if (pending.isEmpty()) return
        val now = System.currentTimeMillis()
        // 以前要求「TA 在线」才补发：对方在线状态一旦没收到（或刚上线那一下丢了包），照片就永远卡在「同步中」
        val online = repo.partnerOnline.value
        val liveBusy = liveVideoBusy()
        for (id in pending) {
            if (liveBusy && !id.startsWith("vid_")) continue   // 边看边传期间照片让路（对方 blobreq 仍会立刻补）
            val last = blobSentAt[id] ?: 0L
            val throttle = when {
                id.startsWith("vid_") -> 45_000L
                online -> 5_000L
                else -> 20_000L
            }
            if (now - last < throttle) continue
            sendBlobNow(id)
        }
    }

    suspend fun sendBlobNow(blobId: String) {
        if (blobId.isEmpty()) return
        if (sendingNow.contains(blobId)) return
        val sid = currentSpaceId ?: return
        val key = currentKey ?: return
        val c = client ?: return
        if (!c.isConnected()) return
        val f: File = repo.blobFile(blobId)
        if (!f.exists()) return
        sendingNow.add(blobId)
        try {
            blobSentAt[blobId] = System.currentTimeMillis()
            val bytes = f.readBytes()
            val isVideo = blobId.startsWith("vid_")
            val chunkSize = if (isVideo) 120 * 1024 else 96 * 1024
            val total = (bytes.size + chunkSize - 1) / chunkSize
            if (total == 0) return
            if (total > 60000) {
                Log.w(tag, "blob too large to transfer: $blobId ($total chunks)")
                repo.toasts.tryEmit("视频太大，无法通过免费节点传输（建议 300MB 以内）")
                return
            }
            for (i in 0 until total) {
                val start = i * chunkSize
                val end = minOf(bytes.size, start + chunkSize)
                val part = bytes.copyOfRange(start, end)
                val plain = ByteArray(2 + part.size)
                plain[0] = ((total shr 8) and 0xFF).toByte()
                plain[1] = (total and 0xFF).toByte()
                System.arraycopy(part, 0, plain, 2, part.size)
                val enc = Crypto.encrypt(key, plain, "blob|$blobId|$i")
                c.publish(Topics.blob(sid, blobId, i), enc, retain = false)
                repo.setBlobProgress(blobId, (i + 1).toFloat() / total)
                // 边播边传期间，照片分片放慢（150ms/片），把带宽留给实时视频
                val gap = when {
                    isVideo -> 25L
                    liveVideoBusy() -> 150L
                    else -> 8L
                }
                if (i < total - 1) delay(gap)
            }
        } finally {
            sendingNow.remove(blobId)
        }
    }

    private suspend fun handleBlobChunk(blobId: String, idx: Int, payload: ByteArray) {
        val key = currentKey ?: return
        val dec = Crypto.decrypt(key, payload, "blob|$blobId|$idx") ?: return
        if (dec.size < 3) return
        val total = ((dec[0].toInt() and 0xFF) shl 8) or (dec[1].toInt() and 0xFF)
        if (total <= 0 || total > 60000) return
        val data = dec.copyOfRange(2, dec.size)
        if (blobId.startsWith(LiveConst.PREFIX)) {
            // 实时同看分片：直接写入分片缓存，供 ExoPlayer 按需读取
            repo.onStreamChunk(blobId, idx, total, data)
            return
        }
        val asm = assemblies.getOrPut(blobId) { ChunkAssembly(total) }
        if (asm.total != total) {
            assemblies[blobId] = ChunkAssembly(total)
            assemblies[blobId]!!.put(idx, data)
        } else {
            asm.put(idx, data)
        }
        val cur = assemblies[blobId] ?: return
        repo.setBlobProgress(blobId, cur.have.toFloat() / cur.total)
        if (cur.complete()) {
            val bytes = cur.join()
            assemblies.remove(blobId)
            val ok = repo.onBlobReceived(blobId, bytes)
            if (ok) {
                repo.clearBlobProgress(blobId)
                val sid = currentSpaceId ?: return
                val ack = BlobAck(from = repo.myId, photoId = blobId, ts = System.currentTimeMillis())
                val enc = Crypto.encrypt(key, AppJson.encodeToString(BlobAck.serializer(), ack).toByteArray(), "ack")
                client?.publish(Topics.ack(sid), enc, retain = false)
            } else {
                assemblies[blobId] = ChunkAssembly(total)
            }
        }
    }

    fun requestBlob(blobId: String) {
        sendRoom("blobreq", extra = blobId)
    }
}
