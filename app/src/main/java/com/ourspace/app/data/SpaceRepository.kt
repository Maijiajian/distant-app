package com.ourspace.app.data

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.Log
import com.ourspace.app.App
import com.ourspace.app.core.Account
import com.ourspace.app.core.AccountDevice
import com.ourspace.app.core.AccountProfile
import com.ourspace.app.core.AccountVault
import com.ourspace.app.core.Crypto
import com.ourspace.app.core.VaultEnvelope
import com.ourspace.app.media.PhotoUtils
import com.ourspace.app.sync.SyncEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.resume

enum class ConnState { DISCONNECTED, CONNECTING, ONLINE }

sealed class JoinUi {
    object Idle : JoinUi()
    data class Waiting(val code: String) : JoinUi()
    data class Failed(val reason: String) : JoinUi()
    object Success : JoinUi()
}

@OptIn(ExperimentalCoroutinesApi::class)
class SpaceRepository(app: Application) {
    private val tag = "OurSpaceRepo"
    val app: Application = app

    /** 上次崩溃留下的日志（App.kt 里写的），空串表示没有 */
    fun crashLog(): String = try {
        val f = File(app.filesDir, "crash/last-crash.txt")
        if (f.exists()) f.readText().take(8000) else ""
    } catch (e: Exception) {
        ""
    }

    fun clearCrashLog() {
        try {
            File(app.filesDir, "crash/last-crash.txt").delete()
        } catch (e: Exception) {
        }
    }

    val store = LocalStore(app)
    val io = Dispatchers.IO.limitedParallelism(1)
    val scope = CoroutineScope(SupervisorJob() + io)

    private val spaceDir = File(app.filesDir, "space").apply { mkdirs() }
    private val blobsDir = File(spaceDir, "blobs").apply { mkdirs() }
    val videosDir = File(spaceDir, "videos").apply { mkdirs() }
    val streamStore = com.ourspace.app.sync.StreamStore(File(spaceDir, "streams").apply { mkdirs() })
    /** 主线程每 500ms 更新的播放快照（ExoPlayer 只能在主线程访问，发送端只读这个快照） */
    @Volatile var livePlayback: com.ourspace.app.sync.LivePlayback? = null
    /** 影院是否处于全屏（MainScaffold 据此隐藏底部导航） */
    val cinemaFullscreen = MutableStateFlow(false)
    private val stateFile = File(spaceDir, "state.json")

    val myId: String get() = store.userId

    private val _state = MutableStateFlow(SharedState())
    val state: StateFlow<SharedState> = _state

    val connState = MutableStateFlow(ConnState.DISCONNECTED)
    val syncing = MutableStateFlow(false)
    val hasSpace = MutableStateFlow(store.spaceId != null)
    val partnerIdFlow = MutableStateFlow(store.partnerId)
    val myPresence = MutableStateFlow(Presence())
    val partnerPresence = MutableStateFlow<Presence?>(null)
    val partnerOnline = MutableStateFlow(false)
    val pendingRequest = MutableStateFlow<JoinRequest?>(null)
    val joinUi = MutableStateFlow<JoinUi>(JoinUi.Idle)
    val pokes = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toasts = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val danmaku = MutableSharedFlow<RoomMsg>(extraBufferCapacity = 64)
    /** 对方开始了电影（电影名称），用于弹窗/通知邀请 */
    val movieInvites = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** 请求切换到影院页签（点击通知/邀请弹窗时触发） */
    val openCinemaRequest = MutableStateFlow(0)
    /** 当前是否正停留在影院页签（用于避免重复弹窗打扰） */
    val cinemaTabVisible = MutableStateFlow(false)

    fun openCinema() {
        openCinemaRequest.value = openCinemaRequest.value + 1
    }
    val blobEvents = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val boundEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val partnerBuffering = MutableStateFlow(0L)
    val clockOffset = MutableStateFlow(0L)
    val seenTs = MutableStateFlow(store.lastSeenMsgTs)
    val inviteTick = MutableStateFlow(0L)
    val uiTick = MutableStateFlow(0)
    /** blobId → 传输进度 0..1（照片与视频共用，仅本机视角） */
    val blobProgress = MutableStateFlow<Map<String, Float>>(emptyMap())
    /** 待发送给对方的 blob（照片/视频），完成 ACK 后移除 */
    val pendingBlobsFlow = MutableStateFlow<Set<String>>(store.pendingBlobs)
    /** 最近一次同步连接断开/失败原因 */
    val connError = MutableStateFlow("")
    /** 本地视频导入进度（0..1），用于界面展示 */
    val videoImportProgress = MutableStateFlow(-1f)

    fun touchUi() {
        uiTick.value = uiTick.value + 1
    }

    /** 这个空间的 8 位编号（由 spaceId 派生，两台手机一致） */
    val spaceNo: String get() = store.spaceId?.let { SpaceAdmin.spaceNo(it) } ?: ""

    /** 设置/清空管理口令：设置后立刻把这个空间登记到管理后台（密钥用口令加密） */
    fun setAdminPwd(pwd: String) {
        store.adminPwd = pwd.trim()
        scope.launch {
            store.spaceId?.let { sync.publishAdminReg(true) }
        }
        touchUi()
    }

    /** 手动刷新：重连同步通道 + 立刻重发状态/在线状态 + 追回缺失的照片与头像（避免「同步不及时」） */
    fun refreshSync(silent: Boolean = false) {
        scope.launch {
            if (::sync.isInitialized) sync.configure()
            touchUi()
            if (!silent) toasts.tryEmit("🔄 已重新同步")
        }
    }

    fun setBlobProgress(id: String, p: Float) {
        val cur = blobProgress.value.toMutableMap()
        cur[id] = p.coerceIn(0f, 1f)
        blobProgress.value = cur
    }

    fun clearBlobProgress(id: String) {
        val cur = blobProgress.value.toMutableMap()
        cur.remove(id)
        blobProgress.value = cur
    }

    lateinit var sync: SyncEngine
    private var initialized = false

    fun init() {
        if (initialized) return
        initialized = true
        sync = SyncEngine(this)
        loadState()
        if (store.spaceId != null && store.spaceKeyB64 != null) {
            _state.value = _state.value.copy(
                profiles = _state.value.profiles + (myId to myProfile().copy(
                    tz = TimeZone.getDefault().id
                ))
            )
            scope.launch { sync.configure() }
        }
        // 每 5 秒驱动一次“邀请倒计时/在线判定”
        scope.launch {
            while (true) {
                delay(1000)
                inviteTick.value = System.currentTimeMillis()
                recomputePartnerOnline()
            }
        }
        // 启动后自动检查新版本（节流 6 小时）
        autoCheckUpdate()
        // 打开 App 时顺手把桌面小组件刷新一遍（拿到最新数据）
        scope.launch { runCatching { com.ourspace.app.widget.OurSpaceWidgetProvider.updateAll(app) } }
    }

    private fun loadState() {
        try {
            if (stateFile.exists() && store.spaceId != null) {
                val s = AppJson.decodeFromString(SharedState.serializer(), stateFile.readText(Charsets.UTF_8))
                _state.value = s
            }
            val pp = store.cachedPartnerPresence
            if (pp.isNotEmpty()) {
                partnerPresence.value = AppJson.decodeFromString(Presence.serializer(), pp)
            }
        } catch (e: Exception) {
            Log.w(tag, "loadState failed", e)
        }
    }

    private fun saveState(s: SharedState) {
        try {
            stateFile.writeText(AppJson.encodeToString(SharedState.serializer(), s), Charsets.UTF_8)
            store.togetherSince = s.meta.togetherSince
            com.ourspace.app.widget.OurSpaceWidgetProvider.updateAll(app)
            scheduleCloudBackup()
        } catch (e: Exception) {
            Log.w(tag, "saveState failed", e)
        }
    }

    // ================= GitHub 云备份 & 恢复 & 更新 =================

    /** 自动检查到的新版本（非空时全局弹「发现新版本」提醒） */
    val updateAvailable = MutableStateFlow<com.ourspace.app.sync.GitHubCloud.UpdateInfo?>(null)
    private var updateCheckJob: Job? = null

    /**
     * 自动检查更新：每 20 分钟最多查一次（force=true 可强制刷新）。
     * 读取仓库 latest Release；发现比当前 versionName 新的版本就提醒，同一版本点过「稍后」就不再打扰。
     */
    /** 自动检查更新的最小间隔：发版比较勤的时候 6 小时会让人以为「软件没更新」 */
    private val UPDATE_CHECK_INTERVAL_MS = 20 * 60_000L

    fun autoCheckUpdate(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - store.updateLastCheckAt < UPDATE_CHECK_INTERVAL_MS) return
        if (updateCheckJob?.isActive == true) return
        val repoStr = store.ghRepo.ifBlank { DEFAULT_GH_REPO }
        updateCheckJob = scope.launch {
            when (val r = com.ourspace.app.sync.GitHubCloud.checkLatestRelease(repoStr, store.ghToken)) {
                is com.ourspace.app.sync.GitHubCloud.Result.Ok -> {
                    // 只有真的查成功了才记时间，免得网络不好时被「刚查过」挡住很久
                    store.updateLastCheckAt = System.currentTimeMillis()
                    val info = r.value
                    // 手动检查（force）时无视「稍后提醒」，有新版本就一定弹窗
                    if (info != null && (force || info.version != store.updateSkippedVersion)) {
                        updateAvailable.value = info
                    } else if (force) {
                        val report = com.ourspace.app.sync.GitHubCloud.lastReport
                        toasts.tryEmit(
                            "✅ 已经是最新版本 v${com.ourspace.app.BuildConfig.VERSION_NAME}" +
                                if (report.isNotBlank()) "（$report）" else ""
                        )
                    }
                }
                is com.ourspace.app.sync.GitHubCloud.Result.Fail -> {
                    if (force) toasts.tryEmit("检查更新失败：${r.reason}")
                }
            }
        }
    }

    /** 稍后提醒：记住这个版本，下个新版本再提醒 */
    fun snoozeUpdate() {
        updateAvailable.value?.let { store.updateSkippedVersion = it.version }
        updateAvailable.value = null
    }

    fun dismissUpdate() {
        updateAvailable.value = null
    }

    private var cloudJob: Job? = null

    /** 自动云备份（防抖 20 秒）：仅当用户在云备份面板里开启且配置了仓库/Token */
    fun scheduleCloudBackup() {
        if (!store.ghAutoBackup || store.ghRepo.isBlank() || store.ghToken.isBlank() || store.spaceId == null) return
        cloudJob?.cancel()
        cloudJob = scope.launch {
            delay(20_000)
            cloudBackupNow(silent = true)
        }
    }

    fun cloudBackupNow(silent: Boolean = false) {
        scope.launch {
            if (store.ghRepo.isBlank() || store.ghToken.isBlank()) {
                toasts.tryEmit("☁️ 请先填写 GitHub 仓库与 Token 并保存")
                return@launch
            }
            if (store.spaceId == null) {
                toasts.tryEmit("☁️ 还没有情侣空间")
                return@launch
            }
            when (val r = com.ourspace.app.sync.GitHubCloud.backupState(this@SpaceRepository)) {
                is com.ourspace.app.sync.GitHubCloud.Result.Ok -> {
                    var photoMsg = ""
                    if (store.ghBackupPhotos) {
                        val (ok, total, err) = com.ourspace.app.sync.GitHubCloud.backupPhotos(this@SpaceRepository, 8)
                        if (total > 0) photoMsg = "，照片 $ok/$total 张" + if (err.isNotEmpty()) "（${err}）" else ""
                        // 照片较多时分批继续
                        if (total > 8 && err.isEmpty()) scheduleCloudBackup()
                    }
                    toasts.tryEmit(if (silent) "☁️ 已自动备份到 GitHub$photoMsg" else "☁️ 云端备份成功 ✓$photoMsg")
                    touchUi()
                }
                is com.ourspace.app.sync.GitHubCloud.Result.Fail -> toasts.tryEmit("☁️ 备份失败：${r.reason}")
            }
        }
    }

    /** 生成恢复码（包含空间 ID 与空间密钥，相当于找回数据的钥匙，请妥善保管） */
    fun generateRecoveryCode(): String? {
        val spaceId = store.spaceId ?: return null
        val keyB64 = store.spaceKeyB64 ?: return null
        return "OS1." + Crypto.b64("$spaceId|$keyB64".toByteArray(Charsets.UTF_8))
    }

    fun restoreFromCloud(recoveryCode: String) {
        scope.launch {
            if (store.ghRepo.isBlank() || store.ghToken.isBlank()) {
                toasts.tryEmit("☁️ 请先填写 GitHub 仓库与 Token 并保存")
                return@launch
            }
            val raw = recoveryCode.trim().removePrefix("OS1.")
            val decoded = try {
                String(Crypto.b64d(raw), Charsets.UTF_8)
            } catch (e: Exception) {
                ""
            }
            val parts = decoded.split("|")
            if (parts.size != 2 || parts[0].isEmpty() || parts[1].isEmpty()) {
                toasts.tryEmit("恢复码格式不对（应以 OS1. 开头）")
                return@launch
            }
            val (spaceId, keyB64) = parts
            val key = try {
                Crypto.b64d(keyB64)
            } catch (e: Exception) {
                toasts.tryEmit("恢复码损坏")
                return@launch
            }
            when (val r = com.ourspace.app.sync.GitHubCloud.fetchStateForRestore(spaceId, key, store.ghRepo, store.ghToken, store.ghBranch)) {
                is com.ourspace.app.sync.GitHubCloud.Result.Fail -> toasts.tryEmit("☁️ 恢复失败：${r.reason}")
                is com.ourspace.app.sync.GitHubCloud.Result.Ok -> {
                    val state = r.value
                    store.spaceId = spaceId
                    store.spaceKeyB64 = keyB64
                    val partner = state.profiles.keys.firstOrNull { it != myId }
                    store.partnerId = partner
                    store.togetherSince = state.meta.togetherSince
                    state.meta.spaceName.let { if (it.isNotBlank()) store.spaceName = it }
                    _state.value = state
                    stateFile.parentFile?.mkdirs()
                    stateFile.writeText(AppJson.encodeToString(SharedState.serializer(), state), Charsets.UTF_8)
                    hasSpace.value = true
                    partnerIdFlow.value = partner
                    if (::sync.isInitialized) sync.configure()
                    toasts.tryEmit("☁️ 数据已从云端恢复 ✓ 正在找回照片…")
                    // 后台把云端照片也恢复到本地
                    val restored = com.ourspace.app.sync.GitHubCloud.restorePhotos(this@SpaceRepository, state, 40)
                    if (restored > 0) toasts.tryEmit("🖼️ 已恢复 $restored 张照片")
                    touchUi()
                }
            }
        }
    }

    // ================= 视频通话（WebRTC，与网页版互通）=================

    val call: com.ourspace.app.sync.CallManager by lazy { com.ourspace.app.sync.CallManager(this) }

    /** 收到对方的桌面组件轻互动（touch 类型） */
    val touches = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /** 发一个轻互动给对方（摸头 / 爱心 / 抱抱 / 戳一戳 / 想你了 / 自定义短句） */
    fun sendTouch(kind: String) {
        sync.sendRoom("touch", kind, "")
    }

    fun myBatteryLevel(): Int = try {
        val bm = app.getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager
        bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
    } catch (e: Exception) {
        -1
    }

    fun myCharging(): Boolean = try {
        val i = app.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        val st = i?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
        st == android.os.BatteryManager.BATTERY_STATUS_CHARGING || st == android.os.BatteryManager.BATTERY_STATUS_FULL
    } catch (e: Exception) {
        false
    }

    /** 对方最近一次上报的电量（-1 表示没有 / 对方是网页或旧版） */
    fun partnerBattery(): Int {
        partnerPresence.value?.let { if (it.battery >= 0) return it.battery }
        val cached = store.cachedPartnerPresence
        if (cached.isEmpty()) return -1
        return runCatching { AppJson.decodeFromString(Presence.serializer(), cached).battery }.getOrDefault(-1)
    }

    fun partnerCharging(): Boolean {
        partnerPresence.value?.let { if (it.battery >= 0) return it.charging }
        val cached = store.cachedPartnerPresence
        if (cached.isEmpty()) return false
        return runCatching { AppJson.decodeFromString(Presence.serializer(), cached).charging }.getOrDefault(false)
    }

    // ================= 账号（OS-XXXXXX）=================
    // 账号只做索引；访问必须靠密码。凭证包（userId/spaceId/spaceKey/资料）用 PBKDF2 派生的
    // 密码密钥加密后发布到 os/v1/acct/{hash}（保留消息，broker 上只有密文）。

    private val acctClient = com.ourspace.app.sync.AccountClient()

    private fun acctDeviceId(): String = Crypto.hex(
        Crypto.sha256((android.os.Build.MANUFACTURER + "|" + android.os.Build.MODEL + "|" + android.os.Build.ID).toByteArray())
    ).take(12)

    private fun buildVault(account: String): AccountVault = AccountVault(
        account = account,
        userId = myId,
        spaceId = store.spaceId ?: "",
        spaceKey = store.spaceKeyB64 ?: "",
        profile = AccountProfile(store.nickname, store.avatar, store.signature),
        devices = listOf(
            AccountDevice(
                id = acctDeviceId(),
                name = android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL,
                platform = "android",
                lastSeenAt = System.currentTimeMillis()
            )
        ),
        updatedAt = System.currentTimeMillis()
    )

    /** 老用户升级：生成 OS-XXXXXX 账号 + 设密码 → 发布凭证包 + 生成一次性恢复码（幂等，重复调用不换账号） */
    fun upgradeToAccount(password: String, onDone: (ok: Boolean, account: String, recovery: String, err: String) -> Unit) {
        val bad = Account.passwordProblem(password)
        if (bad != null) {
            onDone(false, "", "", bad)
            return
        }
        scope.launch {
            var account = store.acctAccount
            if (account.isEmpty()) {
                account = Account.genAccount()
                var tries = 0
                while (tries < 8) {
                    if (acctClient.fetch(Account.accountTopic(account), 6000) == null) break
                    account = Account.genAccount()
                    tries++
                }
            }
            val salt = store.acctSalt.ifEmpty { Account.genSalt() }
            val key = Account.pwKey(password, salt)
            val vault = buildVault(account)
            val ok = acctClient.publishVerified(Account.accountTopic(account), Account.sealVault(key, vault, salt))
            if (!ok) {
                onDone(false, account, "", "连不上账号节点（公共 MQTT），检查网络后重试")
                return@launch
            }
            val rc = Account.genRecoveryCode()
            acctClient.publish(Account.accountRcTopic(account), Account.sealRecovery(rc, vault, Account.genSalt()))
            store.acctAccount = account
            store.acctSalt = salt
            store.acctPwCheck = Account.pwCheck(key)
            store.acctUpgradeSkipped = false
            touchUi()
            toasts.tryEmit("✅ 专属账号已生成：$account")
            onDone(true, account, rc, "")
        }
    }

    /** 账号 + 密码登录（换手机 / 清缓存找回；多设备登录互不挤下线） */
    fun loginWithAccount(accountRaw: String, password: String, onDone: (ok: Boolean, err: String) -> Unit) {
        val account = Account.normalizeAccount(accountRaw)
        if (!Account.isAccount(account)) {
            onDone(false, "账号格式：OS- 加 6 位数字，例如 OS-123456")
            return
        }
        if (password.isEmpty()) {
            onDone(false, "请输入密码")
            return
        }
        scope.launch {
            val envJson = acctClient.fetch(Account.accountTopic(account))
            val env = envJson?.let {
                runCatching { AppJson.decodeFromString(VaultEnvelope.serializer(), it) }.getOrNull()
            }
            // 账号不存在 / 密码不对 给同一句提示，不泄露账号是否存在
            if (env == null || env.salt.isEmpty()) {
                onDone(false, "账号或密码不对")
                return@launch
            }
            val key = Account.pwKey(password, env.salt)
            val vault = Account.openVault(key, envJson)
            if (vault == null) {
                onDone(false, "账号或密码不对")
                return@launch
            }
            applyAccount(vault, account, env.salt, key)
            toasts.tryEmit("✅ 登录成功，欢迎回来")
            onDone(true, "")
        }
    }

    /** 忘记密码：用恢复码解出凭证包 → 用新密码重写凭证包 + 换一个新恢复码（旧的作废） */
    fun resetPasswordByRecovery(
        accountRaw: String, recoveryCode: String, newPassword: String,
        onDone: (ok: Boolean, newRecovery: String, err: String) -> Unit
    ) {
        val account = Account.normalizeAccount(accountRaw)
        if (!Account.isAccount(account)) {
            onDone(false, "", "账号格式：OS- 加 6 位数字，例如 OS-123456")
            return
        }
        val bad = Account.passwordProblem(newPassword)
        if (bad != null) {
            onDone(false, "", bad)
            return
        }
        scope.launch {
            val rcJson = acctClient.fetch(Account.accountRcTopic(account))
            val vault = if (rcJson == null) null else Account.openRecovery(recoveryCode, rcJson)
            if (vault == null) {
                onDone(false, "", "账号或恢复码不对")
                return@launch
            }
            val salt = Account.genSalt()
            val key = Account.pwKey(newPassword, salt)
            val fresh = vault.copy(account = account, updatedAt = System.currentTimeMillis())
            val ok = acctClient.publishVerified(Account.accountTopic(account), Account.sealVault(key, fresh, salt))
            if (!ok) {
                onDone(false, "", "连不上账号节点（公共 MQTT），检查网络后重试")
                return@launch
            }
            val rc = Account.genRecoveryCode()
            acctClient.publish(Account.accountRcTopic(account), Account.sealRecovery(rc, fresh, Account.genSalt()))
            store.acctAccount = account
            store.acctSalt = salt
            store.acctPwCheck = Account.pwCheck(key)
            applyAccount(fresh, account, salt, key)
            toasts.tryEmit("✅ 密码已重设，旧恢复码已作废")
            onDone(true, rc, "")
        }
    }

    /** 改密码：先本地校验旧密码（pwCheck），再用新密码重写凭证包（恢复码保持不变） */
    fun changeAccountPassword(oldPwd: String, newPwd: String, onDone: (ok: Boolean, err: String) -> Unit) {
        val account = store.acctAccount
        if (account.isEmpty()) {
            onDone(false, "还没有账号，请先升级账号")
            return
        }
        val bad = Account.passwordProblem(newPwd)
        if (bad != null) {
            onDone(false, bad)
            return
        }
        val oldKey = Account.pwKey(oldPwd, store.acctSalt)
        if (store.acctPwCheck.isNotEmpty() && Account.pwCheck(oldKey) != store.acctPwCheck) {
            onDone(false, "旧密码不对")
            return
        }
        scope.launch {
            val envJson = acctClient.fetch(Account.accountTopic(account))
            val vault = envJson?.let { Account.openVault(oldKey, it) } ?: buildVault(account)
            val devices = vault.devices.filter { it.id != acctDeviceId() } + AccountDevice(
                id = acctDeviceId(),
                name = android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL,
                platform = "android",
                lastSeenAt = System.currentTimeMillis()
            )
            val fresh = vault.copy(account = account, devices = devices, updatedAt = System.currentTimeMillis())
            val salt = Account.genSalt()
            val key = Account.pwKey(newPwd, salt)
            val ok = acctClient.publishVerified(Account.accountTopic(account), Account.sealVault(key, fresh, salt))
            if (!ok) {
                onDone(false, "连不上账号节点（公共 MQTT），检查网络后重试")
                return@launch
            }
            store.acctSalt = salt
            store.acctPwCheck = Account.pwCheck(key)
            toasts.tryEmit("✅ 密码已修改")
            onDone(true, "")
        }
    }

    /** 把凭证包里的身份 / 世界装回本机（登录 / 恢复之后） */
    private suspend fun applyAccount(vault: AccountVault, account: String, salt: String, key: ByteArray) {
        store.acctAccount = account
        store.acctSalt = salt
        store.acctPwCheck = Account.pwCheck(key)
        if (vault.userId.isNotEmpty()) store.userId = vault.userId
        if (vault.profile.nickname.isNotEmpty()) store.nickname = vault.profile.nickname
        if (vault.profile.avatar.isNotEmpty()) store.avatar = vault.profile.avatar
        if (vault.profile.signature.isNotEmpty()) store.signature = vault.profile.signature
        if (vault.spaceId.isNotEmpty() && vault.spaceKey.isNotEmpty()) {
            val changed = store.spaceId != vault.spaceId
            store.spaceId = vault.spaceId
            store.spaceKeyB64 = vault.spaceKey
            if (changed) {
                store.partnerId = null
                runCatching { stateFile.delete() }
                _state.value = SharedState()
            }
            hasSpace.value = true
            sync.configure()
        }
        touchUi()
    }

    /** 升级提示被「稍后」了（不再主动弹，但「我们」页里随时能升级） */
    fun skipAccountUpgrade() {
        store.acctUpgradeSkipped = true
        touchUi()
    }

    // ================= profile =================

    fun myProfile(): Profile {
        val existing = _state.value.profiles[myId]
        if (existing != null) return existing
        return Profile(
            userId = myId,
            nickname = store.nickname.ifEmpty { "我" },
            avatar = store.avatar,
            signature = store.signature,
            tz = TimeZone.getDefault().id
        )
    }

    fun partnerProfile(): Profile? {
        val pid = store.partnerId ?: return null
        return _state.value.profiles[pid]
    }

    fun updateMyProfile(transform: (Profile) -> Profile) {
        scope.launch {
            val cur = myProfile()
            val next = transform(cur).copy(userId = myId, updatedAt = System.currentTimeMillis())
            store.nickname = next.nickname
            store.avatar = next.avatar
            store.signature = next.signature
            updateStateSuspend { it.copy(profiles = it.profiles + (myId to next)) }
            if (next.avatar.startsWith("p:")) {
                requestBlobIfMissing(next.avatar.removePrefix("p:"))
            }
            sync.publishPresenceNow()
        }
    }

    fun setStatus(status: String, statusText: String = "") {
        updateMyProfile { it.copy(status = status, statusText = statusText) }
    }

    // ================= generic state mutation =================

    fun updateState(transform: (SharedState) -> SharedState) {
        scope.launch {
            try {
                updateStateSuspend(transform)
            } catch (e: Exception) {
                Log.w(tag, "updateState failed", e)
            }
        }
    }

    suspend fun updateStateSuspend(transform: (SharedState) -> SharedState) {
        val cur = _state.value
        val next = transform(cur)
        if (next != cur) {
            _state.value = next
            saveState(next)
            if (::sync.isInitialized) {
                sync.schedulePublishState()
                sync.syncLiveSenderForRoom(next.filmRoom)
                if (!next.filmRoom.active && next.filmRoom.videoId.isNotEmpty()) {
                    streamStore.cancel(next.filmRoom.videoId)
                }
            }
        }
    }

    suspend fun onRemoteState(remote: SharedState) {
        if (remote.unbound && remote.unboundAt > 0 && store.partnerId != null) {
            // 对方已经退出 → 我也退出，两人都退出后空间自动消失：清掉中转节点上的保留消息
            val sid = store.spaceId
            val pid = store.partnerId
            val who = partnerProfile()?.nickname?.ifEmpty { "TA" } ?: "TA"
            val now = System.currentTimeMillis()
            _state.value = _state.value.copy(
                unbound = true, unboundAt = now,
                leftUsers = (remote.leftUsers + _state.value.leftUsers + myId).filter { it.isNotEmpty() }.distinct()
            )
            sync.publishStateNow()
            delay(500)
            if (sid != null) sync.wipeRetained(sid, listOf(myId, pid ?: ""))
            delay(400)
            cleanupLocalSpace("$who 退出了，你们俩都退出了，这个空间已自动消失 💫")
            return
        }
        val local = _state.value
        val merged = Merge.merge(local, remote)
        // 合并完把自己的本地副本对齐到合并结果：另一边（网页 / 换机）改过昵称头像，这里显示的才是同一个名字
        merged.profiles[myId]?.let { me ->
            if (me.nickname.isNotBlank() && me.nickname != store.nickname) store.nickname = me.nickname
            if (me.signature != store.signature) store.signature = me.signature
        }
        if (merged != local) {
            val oldMax = local.messages.filter { it.from != myId }.maxOfOrNull { it.ts } ?: 0L
            _state.value = merged
            saveState(merged)
            val newPartnerMsgs = merged.messages.filter { it.from != myId && it.ts > oldMax && it.ts > seenTs.value }
            if (newPartnerMsgs.isNotEmpty()) {
                val last = newPartnerMsgs.last()
                val text = when (last.type) {
                    "poke" -> "${partnerProfile()?.nickname ?: "TA"} 想你了 💗"
                    "checkin" -> "${partnerProfile()?.nickname ?: "TA"} 完成了今日签到"
                    "photo" -> "${partnerProfile()?.nickname ?: "TA"} 上传了一张新照片"
                    "film" -> last.text
                    else -> "${partnerProfile()?.nickname ?: "TA"}：${last.text}"
                }
                toasts.tryEmit(text)
                if (!com.ourspace.app.core.AppState.foreground) {
                    com.ourspace.app.core.Notifications.post(
                        app, 1002,
                        "${partnerProfile()?.nickname ?: "TA"} 发来新消息 💌",
                        if (last.type == "text" || last.type == "film") last.text else text,
                        openCinema = last.type == "film"
                    )
                }
            }
            // 回写合并结果，让双方最终一致
            sync.publishStateNow()
        }
        // 对方换了头像（p:av_<uid>_<rev>）：本地还没有就立刻去要，保证头像第一时间同步
        val pidNow = store.partnerId
        val pAv = if (pidNow != null) merged.profiles[pidNow]?.avatar else null
        if (pAv != null && pAv.startsWith("p:")) requestBlobIfMissing(pAv.removePrefix("p:"))
        // 对方新发的照片：本地还没有就立刻去要（不用等打开「回忆」页才拉）
        runCatching {
            merged.photos.filter { it.from != myId && !it.deleted }.takeLast(12).forEach { p ->
                if (!blobFile(p.id).exists()) requestBlobIfMissing(p.id)
            }
        }
    }

    fun markMessagesSeen() {
        val maxTs = _state.value.messages.maxOfOrNull { it.ts } ?: 0L
        if (maxTs > seenTs.value) {
            seenTs.value = maxTs
            store.lastSeenMsgTs = maxTs
        }
    }

    // ================= presence =================

    fun recomputePartnerOnline() {
        val p = partnerPresence.value ?: run {
            partnerOnline.value = false
            return
        }
        val online = p.online && System.currentTimeMillis() - p.ts < 80_000
        partnerOnline.value = online
    }

    suspend fun onPartnerPresence(p: Presence) {
        partnerPresence.value = p
        store.cachedPartnerPresence = AppJson.encodeToString(Presence.serializer(), p)
        if (p.tz.isNotEmpty()) store.partnerTz = p.tz
        partnerProfile()?.let { store.partnerName = it.nickname }
        com.ourspace.app.widget.OurSpaceWidgetProvider.updateAll(app)
        if (p.online) {
            val sample = p.ts - System.currentTimeMillis()
            clockOffset.value = if (clockOffset.value == 0L) sample else (clockOffset.value * 0.8 + sample * 0.2).toLong()
        }
        recomputePartnerOnline()
        // 对方一上线就把还没送达的照片 / 头像马上发出去（不用等 12 秒的补发循环）
        if (partnerOnline.value) {
            val pending = store.pendingBlobs.filter { !it.startsWith("vid_") }
            if (pending.isNotEmpty()) scope.launch { pending.forEach { sync.sendBlobNow(it) } }
        }
    }

    // ================= photos & blobs =================

    fun blobFile(id: String): File =
        if (id.startsWith("vid_")) File(videosDir, "$id.mp4") else File(blobsDir, "$id.jpg")

    fun videoFile(videoId: String): File = File(videosDir, "$videoId.mp4")

    fun enqueueBlobSend(blobId: String) {
        scope.launch {
            store.pendingBlobs = store.pendingBlobs + blobId
            pendingBlobsFlow.value = store.pendingBlobs
            if (partnerOnline.value) sync.sendBlobNow(blobId)
        }
    }

    private val blobReqAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** 定时补拉：对方照片 / 头像本地还没有就再去要一次（本身有 3 秒节流，不会刷屏） */
    fun retryMissingPartnerBlobs() {
        val st = _state.value
        val pid = store.partnerId ?: return
        val pAv = st.profiles[pid]?.avatar
        if (pAv != null && pAv.startsWith("p:")) requestBlobIfMissing(pAv.removePrefix("p:"))
        st.photos.filter { it.from != myId && !it.deleted }.takeLast(12).forEach { p ->
            if (!blobFile(p.id).exists()) requestBlobIfMissing(p.id)
        }
        // 观影纪念卡的那一帧：记录里带了 frame（对方抓到的画面）而本地还没有 → 去要一次
        st.filmHistory.filter { it.frame.isNotBlank() && !blobFile(it.frame).exists() }.takeLast(3).forEach { f ->
            requestBlobIfMissing(f.frame)
        }
    }

    fun requestBlobIfMissing(blobId: String) {
        scope.launch {
            if (!blobFile(blobId).exists()) {
                val now = System.currentTimeMillis()
                val last = blobReqAt[blobId] ?: 0L
                if (now - last < 3_000L) return@launch
                blobReqAt[blobId] = now
                sync.requestBlob(blobId)
            }
        }
    }

    suspend fun onBlobReceived(blobId: String, bytes: ByteArray): Boolean {
        val expectedHash = when {
            blobId.startsWith("vid_") -> {
                val room = _state.value.filmRoom
                if (room.videoId == blobId) room.videoHash else ""
            }
            else -> _state.value.photos.find { it.id == blobId }?.hash ?: ""
        }
        if (expectedHash.isNotEmpty() && Crypto.hex(Crypto.sha256(bytes)) != expectedHash) {
            Log.w(tag, "blob hash mismatch $blobId")
            return false
        }
        try {
            val f = blobFile(blobId)
            f.parentFile?.mkdirs()
            val tmp = File(f.absolutePath + ".part")
            tmp.writeBytes(bytes)
            if (f.exists()) f.delete()
            tmp.renameTo(f)
            blobEvents.tryEmit(blobId)
            return true
        } catch (e: Exception) {
            Log.w(tag, "write blob failed", e)
            return false
        }
    }

    suspend fun onBlobAcked(blobId: String) {
        store.pendingBlobs = store.pendingBlobs - blobId
        pendingBlobsFlow.value = store.pendingBlobs
        clearBlobProgress(blobId)
        blobEvents.tryEmit("ack:$blobId")
        scheduleCloudBackup()
    }

    /** 本地视频实时同看：不拷贝、不下载，边播放边加密分片实时传给对方 */
    fun startLiveLocalVideoRoom(uri: Uri, onDone: (Boolean) -> Unit = {}) {
        scope.launch {
            try {
                val resolver = app.contentResolver
                var name = "本地视频"
                var size = 0L
                try {
                    resolver.query(uri, null, null, null, null)?.use { cur ->
                        if (cur.moveToFirst()) {
                            val ni = cur.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            if (ni >= 0) cur.getString(ni)?.let { if (it.isNotBlank()) name = it }
                            val si = cur.getColumnIndex(android.provider.OpenableColumns.SIZE)
                            if (si >= 0) size = cur.getLong(si)
                        }
                    }
                } catch (_: Exception) {
                }
                if (size <= 0) {
                    size = try {
                        resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
                    } catch (e: Exception) {
                        0L
                    }
                }
                if (size <= 0) {
                    toasts.tryEmit("无法读取这个视频文件")
                    onDone(false)
                    return@launch
                }
                // 校验能否随机读取（实时传输需要按分片读取）
                val readable = try {
                    resolver.openFileDescriptor(uri, "r")?.use { true } ?: false
                } catch (e: Exception) {
                    false
                }
                if (!readable) {
                    toasts.tryEmit("这个视频无法实时读取，请换一个本地视频")
                    onDone(false)
                    return@launch
                }
                val videoId = com.ourspace.app.sync.LiveConst.PREFIX + Crypto.genId()
                streamStore.clearAllExcept(videoId)
                val now = System.currentTimeMillis()
                filmOp {
                    it.copy(
                        active = true,
                        title = name.substringBeforeLast('.').ifEmpty { name },
                        url = uri.toString(),
                        kind = "local",
                        videoId = videoId,
                        videoHash = "",
                        videoSize = size,
                        videoOwner = myId,
                        fileSig = "live_$size",
                        playing = false, posMs = 0, anchorTs = now, speed = 1f, ended = false
                    )
                }
                onDone(true)
            } catch (e: Exception) {
                Log.w(tag, "startLiveLocalVideoRoom", e)
                toasts.tryEmit("打开本地视频失败：${e.message}")
                onDone(false)
            }
        }
    }

    // ================= 实时视频流（接收端） =================

    private val streamNeedAt = java.util.concurrent.ConcurrentHashMap<Int, Long>()

    fun onStreamChunk(streamId: String, idx: Int, total: Int, data: ByteArray) {
        streamStore.put(streamId, idx, total, data)
    }

    /** ExoPlayer 的数据源线程调用：阻塞直到对应分片到达 */
    fun streamReadAt(streamId: String, offset: Long, want: Int): ByteArray? {
        var calls = 0
        // 等分片超时 30s → 8s：丢包时宁可让播放器重试，也不要「卡住 30 秒」像死机
        return streamStore.readAt(streamId, offset, want, 8_000) { idx ->
            val now = System.currentTimeMillis()
            val last = streamNeedAt[idx] ?: 0L
            if (now - last > 400) {
                streamNeedAt[idx] = now
                if (::sync.isInitialized) {
                    sync.sendRoom("lvneed", extra = "$streamId:$idx")
                    // 每次都顺手要一段连续范围（idx..idx+10），少一次往返就少一次卡
                    if (calls % 2 == 0) sync.sendRoom("lvmiss", extra = "$streamId:$idx:${idx + 10}")
                }
            }
            calls++
        }
    }

    fun clearStreams(keepId: String? = null) {
        streamStore.clearAllExcept(keepId)
    }

    /** 测试同步节点连通性，结果通过 toasts 提示 */
    fun testBrokerConnection() {
        scope.launch {
            val ok = try {
                kotlinx.coroutines.withTimeoutOrNull(9000) {
                    kotlinx.coroutines.suspendCancellableCoroutine<Boolean> { cont ->
                        val probe = com.ourspace.app.sync.MqttClient(
                            store.brokerUrl, "os_probe_${Crypto.hex(Crypto.randomBytes(4))}"
                        )
                        probe.listener = object : com.ourspace.app.sync.MqttClient.Listener {
                            override fun onConnected() {
                                probe.stop()
                                if (cont.isActive) cont.resume(true)
                            }
                            override fun onDisconnected(reason: String) {
                                if (cont.isActive) cont.resume(false)
                            }
                            override fun onMessage(topic: String, payload: ByteArray, retained: Boolean) {}
                        }
                        probe.start()
                    }
                } ?: false
            } catch (e: Exception) {
                false
            }
            toasts.tryEmit(
                if (ok) "✅ 同步节点连接正常，联网没问题" else "❌ 节点连接失败：请检查网络/尝试切换备用节点"
            )
        }
    }

    fun addPhoto(uri: Uri, title: String = "", desc: String = "", category: String = "日常", takenDate: String = "", place: String = "") {
        scope.launch {
            try {
                val id = Crypto.genId()
                val file = blobFile(id)
                val size = PhotoUtils.compressToJpeg(app, uri, file) ?: run {
                    toasts.tryEmit("图片处理失败，请换一张试试")
                    return@launch
                }
                val bytes = file.readBytes()
                val hash = Crypto.hex(Crypto.sha256(bytes))
                val now = System.currentTimeMillis()
                val meta = PhotoMeta(
                    id = id, from = myId, ts = now, title = title, desc = desc,
                    takenDate = takenDate.ifEmpty { PhotoUtils.todayString() },
                    place = place, category = category,
                    rot = listOf(-3f, 2f, -2f, 4f, -4f, 3f).random(),
                    z = (_state.value.photos.size + 1),
                    w = size.first, h = size.second, hash = hash, updatedAt = now
                )
                updateStateSuspend { s ->
                    s.copy(
                        photos = (s.photos + meta).takeLast(Merge.MAX_PHOTOS),
                        messages = (s.messages + Msg(
                            id = Crypto.genId(), from = myId, ts = now, type = "photo",
                            text = title.ifEmpty { "新照片" }, extra = id
                        )).takeLast(Merge.MAX_MESSAGES)
                    )
                }
                enqueueBlobSend(id)
            } catch (e: Exception) {
                Log.w(tag, "addPhoto", e)
                toasts.tryEmit("图片处理失败：${e.message}")
            }
        }
    }

    fun updatePhoto(id: String, transform: (PhotoMeta) -> PhotoMeta) {
        updateState { s ->
            s.copy(photos = s.photos.map { if (it.id == id) transform(it).copy(updatedAt = System.currentTimeMillis()) else it })
        }
    }

    fun deletePhoto(id: String) {
        val now = System.currentTimeMillis()
        updateState { s ->
            s.copy(
                photos = s.photos.map { if (it.id == id) it.copy(deleted = true, updatedAt = now) else it }.filter { !it.deleted },
                tombstones = (s.tombstones + Tombstone("photo:$id", now)).takeLast(400)
            )
        }
        scope.launch {
            blobFile(id).delete()
            store.pendingBlobs = store.pendingBlobs - id
            pendingBlobsFlow.value = store.pendingBlobs
            clearBlobProgress(id)
        }
    }

    fun setCoverPhoto(id: String) {
        updateState { s -> s.copy(meta = s.meta.copy(coverPhotoId = id, updatedAt = System.currentTimeMillis())) }
    }

    /**
     * 用相册照片当头像。
     * 头像 blobId 带版本号（av_<uid>_<rev>），这样对方看到新的 blobId 就知道要重新拉取，
     * 不会因为本地已有旧的 av_<uid>.jpg 而一直显示旧头像。
     */
    fun setAvatarPhoto(uri: Uri, onReady: (String) -> Unit = {}) {
        scope.launch {
            try {
                val rev = Crypto.hex(Crypto.randomBytes(3))
                val blobId = "av_${myId}_$rev"
                val file = blobFile(blobId)
                PhotoUtils.compressToJpeg(app, uri, file, maxDim = 512, quality = 86) ?: return@launch
                // 清掉自己以前的旧头像文件，避免占空间
                runCatching {
                    blobsDir.listFiles()?.forEach { f ->
                        if (f.name.startsWith("av_${myId}") && f.name != "$blobId.jpg") f.delete()
                    }
                }
                val avatarStr = "p:$blobId"
                updateMyProfile { it.copy(avatar = avatarStr) }
                blobEvents.tryEmit(blobId)
                enqueueBlobSend(blobId)
                withContext(Dispatchers.Main) { onReady(avatarStr) }
            } catch (e: Exception) {
                Log.w(tag, "setAvatarPhoto", e)
            }
        }
    }

    // ================= places / events / anniversaries =================

    fun addPlace(name: String, lat: Double, lon: Double, note: String, date: String, category: String) {
        val now = System.currentTimeMillis()
        updateState { s ->
            s.copy(places = s.places + Place(
                id = Crypto.genId(), name = name, lat = lat, lon = lon, note = note, date = date,
                category = category, from = myId, ts = now, updatedAt = now
            ))
        }
    }

    fun deletePlace(id: String) {
        val now = System.currentTimeMillis()
        updateState { s ->
            s.copy(
                places = s.places.map { if (it.id == id) it.copy(deleted = true, updatedAt = now) else it }.filter { !it.deleted },
                tombstones = (s.tombstones + Tombstone("place:$id", now)).takeLast(400)
            )
        }
    }

    fun addEvent(title: String, note: String, ts: Long, photoId: String = "") {
        val now = System.currentTimeMillis()
        updateState { s ->
            s.copy(events = (s.events + TimelineEvent(
                id = Crypto.genId(), ts = ts, title = title, note = note, photoId = photoId,
                from = myId, updatedAt = now
            )).takeLast(Merge.MAX_EVENTS))
        }
    }

    fun deleteEvent(id: String) {
        val now = System.currentTimeMillis()
        updateState { s ->
            s.copy(
                events = s.events.map { if (it.id == id) it.copy(deleted = true, updatedAt = now) else it }.filter { !it.deleted },
                tombstones = (s.tombstones + Tombstone("event:$id", now)).takeLast(400)
            )
        }
    }

    fun addAnniversary(title: String, date: String, yearly: Boolean = true) {
        val now = System.currentTimeMillis()
        updateState { s ->
            s.copy(anniversaries = s.anniversaries + Anniv(
                id = Crypto.genId(), title = title, date = date, yearly = yearly, from = myId, ts = now, updatedAt = now
            ))
        }
    }

    fun updateAnniversary(id: String, transform: (Anniv) -> Anniv) {
        updateState { s ->
            s.copy(anniversaries = s.anniversaries.map { if (it.id == id) transform(it).copy(updatedAt = System.currentTimeMillis()) else it })
        }
    }

    fun deleteAnniversary(id: String) {
        val now = System.currentTimeMillis()
        updateState { s ->
            s.copy(
                anniversaries = s.anniversaries.map { if (it.id == id) it.copy(deleted = true, updatedAt = now) else it }.filter { !it.deleted },
                tombstones = (s.tombstones + Tombstone("anniv:$id", now)).takeLast(400)
            )
        }
    }

    fun saveMeta(transform: (SharedMeta) -> SharedMeta) {
        updateState { s -> s.copy(meta = transform(s.meta).copy(updatedAt = System.currentTimeMillis())) }
    }

    // ================= quick actions / checkin / poke =================

    fun setQuickOrder(order: List<String>) {
        val now = System.currentTimeMillis()
        updateState { s -> s.copy(quickPrefs = s.quickPrefs + (myId to QuickPref(order, now))) }
    }

    fun pokePartner() {
        scope.launch {
            val now = System.currentTimeMillis()
            updateStateSuspend { s ->
                s.copy(messages = (s.messages + Msg(
                    id = Crypto.genId(), from = myId, ts = now, type = "poke", text = "想你了 💗"
                )).takeLast(Merge.MAX_MESSAGES))
            }
            sync.sendRoom("poke")
            sync.publishStateNow()
        }
    }

    fun sendMessage(text: String) {
        if (text.isBlank()) return
        scope.launch {
            val now = System.currentTimeMillis()
            updateStateSuspend { s ->
                s.copy(messages = (s.messages + Msg(
                    id = Crypto.genId(), from = myId, ts = now, type = "text", text = text.trim()
                )).takeLast(Merge.MAX_MESSAGES))
            }
            sync.publishStateNow()
        }
    }

    fun checkinToday() {
        scope.launch {
            val today = todayString()
            if (_state.value.checkins.any { it.userId == myId && it.date == today }) return@launch
            val now = System.currentTimeMillis()
            updateStateSuspend { s ->
                s.copy(
                    checkins = s.checkins + Checkin(id = "${myId}_$today", userId = myId, date = today, ts = now),
                    messages = (s.messages + Msg(
                        id = Crypto.genId(), from = myId, ts = now, type = "checkin", text = "完成了今日签到"
                    )).takeLast(Merge.MAX_MESSAGES)
                )
            }
            sync.publishStateNow()
        }
    }

    // ================= locations =================

    fun myLocationShare(): LocationShare? = _state.value.locations[myId]
    fun partnerLocationShare(): LocationShare? = store.partnerId?.let { _state.value.locations[it] }

    fun saveMyLocationShare(mode: String, point: GeoPoint?, minutes: Int) {
        scope.launch {
            val now = System.currentTimeMillis()
            val until = if (minutes <= 0) 0L else now + minutes * 60_000L
            updateStateSuspend { s ->
                val old = s.locations[myId]
                s.copy(locations = s.locations + (myId to LocationShare(
                    userId = myId, mode = mode, until = until, point = point ?: old?.point, updatedAt = now
                )))
            }
            if (!point?.city.isNullOrEmpty()) store.cachedCity = point!!.city
            sync.publishStateNow()
            sync.publishPresenceNow()
        }
    }

    fun stopMyLocationShare() {
        scope.launch {
            updateStateSuspend { s ->
                val old = s.locations[myId] ?: return@updateStateSuspend s
                s.copy(locations = s.locations + (myId to old.copy(mode = "off", updatedAt = System.currentTimeMillis())))
            }
            sync.publishStateNow()
        }
    }

    // ================= film =================

    fun filmRoom(): FilmRoomState = _state.value.filmRoom

    fun currentFilmPosMs(now: Long = System.currentTimeMillis()): Long {
        val r = _state.value.filmRoom
        if (!r.playing || r.anchorTs <= 0) return r.posMs
        val nowInActorClock = if (r.actor == myId) now else now + clockOffset.value
        val elapsed = (nowInActorClock - r.anchorTs).coerceAtLeast(0)
        return r.posMs + (elapsed * r.speed).toLong()
    }

    fun filmOp(transform: (FilmRoomState) -> FilmRoomState) {
        scope.launch {
            var startedTitle: String? = null
            updateStateSuspend { s ->
                val old = s.filmRoom
                val next = transform(old).copy(
                    version = old.version + 1,
                    updatedAt = System.currentTimeMillis(),
                    actor = myId
                )
                if (!old.active && next.active) startedTitle = next.title
                s.copy(filmRoom = next)
            }
            // 电影开始：提醒对方“快来一起看”
            startedTitle?.let { title ->
                sync.sendRoom("movie_invite", text = title)
                sync.publishStateNow()
            }
        }
    }

    fun sendFilmChat(text: String) {
        if (text.isBlank()) return
        scope.launch {
            val now = System.currentTimeMillis()
            updateStateSuspend { s ->
                s.copy(messages = (s.messages + Msg(
                    id = Crypto.genId(), from = myId, ts = now, type = "film", text = text.trim()
                )).takeLast(Merge.MAX_MESSAGES))
            }
            sync.publishStateNow()
        }
    }

    /**
     * 发弹幕：一边飘上屏（房间短消息，不走历史），一边写进观影聊天记录里（type=film），
     * 这样「边看边聊」里能看到以前发过的弹幕，两台手机看到的也是同一份历史。
     */
    fun sendDanmaku(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        sync.sendRoom("danmaku", t)
        sendFilmChat(t)
    }

    fun addFilmRecord(title: String, url: String, durationSec: Long): String {
        val now = System.currentTimeMillis()
        val id = Crypto.genId()
        updateState { s ->
            s.copy(filmHistory = (s.filmHistory + FilmRecord(
                id = id, title = title, url = url, date = todayString(),
                durationSec = durationSec, from = myId, ts = now, updatedAt = now
            )).takeLast(Merge.MAX_FILMS))
        }
        return id
    }

    /**
     * 观影记录 id：跟网页 djb2 同算法（title|date），
     * 这样 App 和网页各自为同一场观影写记录时也会落到同一个 id，合并后不会重复。
     */
    fun filmRecordId(title: String, date: String = todayString()): String {
        var h = 5381L
        for (ch in "$title|$date") h = (h * 33 + ch.code) and 0xFFFFFFFFL
        return "fh_" + java.lang.Long.toHexString(h)
    }

    /**
     * 写观影记录：同一部片同一天只写一条（幂等）。
     * watchedBoth=true 表示双方都看完了；已经有一条没标记「一起看完」的记录时顺手补上标记。
     */
    fun ensureFilmRecord(title: String, url: String, watchedSec: Long, watchedBoth: Boolean = true): String {
        val date = todayString()
        val id = filmRecordId(title, date)
        val now = System.currentTimeMillis()
        val sec = watchedSec.coerceAtLeast(0)
        updateState { s ->
            val cur = s.filmHistory.firstOrNull { it.id == id }
            when {
                cur == null -> s.copy(
                    filmHistory = (s.filmHistory + FilmRecord(
                        id = id, title = title, url = url, date = date, durationSec = sec,
                        watchedBoth = watchedBoth, watchedSec = sec, from = myId, ts = now, updatedAt = now
                    )).takeLast(Merge.MAX_FILMS)
                )
                watchedBoth && !cur.watchedBoth -> s.copy(
                    filmHistory = s.filmHistory.map {
                        if (it.id == id) it.copy(
                            watchedBoth = true, watchedSec = maxOf(it.watchedSec, sec), updatedAt = now
                        ) else it
                    }
                )
                else -> s
            }
        }
        return id
    }

    /** 观影纪念卡里用的「视频画面」截图（本地缓存目录） */
    private val filmFramesDir = File(spaceDir, "filmframes").apply { mkdirs() }

    fun filmFrameFile(recordId: String): File = File(filmFramesDir, "$recordId.jpg")

    /** 纪念卡画面在 blob 通道里的 id：跟着观影记录 id，走照片同一条通道同步，两边看到的是同一帧 */
    fun frameBlobId(recordId: String): String = "frm_$recordId"

    fun saveFilmFrame(recordId: String, bmp: android.graphics.Bitmap): Boolean {
        if (recordId.isEmpty()) return false
        return try {
            filmFramesDir.mkdirs()
            filmFrameFile(recordId).outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it) }
            val id = frameBlobId(recordId)
            val shared = blobFile(id)
            shared.parentFile?.mkdirs()
            shared.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, it) }
            enqueueBlobSend(id)
            markFilmFrame(recordId, id)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** 把「这次观影的封面帧」写进记录，对方看到 frame 字段后就会来要这一帧 */
    private fun markFilmFrame(recordId: String, blobId: String) {
        updateState { s ->
            if (s.filmHistory.none { it.id == recordId && it.frame != blobId }) return@updateState s
            s.copy(filmHistory = s.filmHistory.map {
                if (it.id == recordId) it.copy(frame = blobId, updatedAt = System.currentTimeMillis()) else it
            })
        }
    }

    fun filmFrame(recordId: String): android.graphics.Bitmap? {
        if (recordId.isEmpty()) return null
        for (f in listOf(filmFrameFile(recordId), blobFile(frameBlobId(recordId)))) {
            try {
                if (f.exists() && f.length() > 0) {
                    android.graphics.BitmapFactory.decodeFile(f.absolutePath)?.let { return it }
                }
            } catch (_: Exception) {
            }
        }
        requestBlobIfMissing(frameBlobId(recordId))
        return null
    }

    fun rateFilm(id: String, score: Int? = null, note: String? = null) {
        updateState { s ->
            s.copy(filmHistory = s.filmHistory.map { f ->
                if (f.id != id) f else {
                    val scores = if (score != null) f.scores + (myId to score) else f.scores
                    val notes = if (note != null) f.notes + (myId to note) else f.notes
                    f.copy(scores = scores, notes = notes, updatedAt = System.currentTimeMillis())
                }
            })
        }
    }

    // ================= binding =================

    fun createSpace(nickname: String, avatar: String, signature: String, spaceName: String, togetherSince: String) {
        scope.launch {
            val now = System.currentTimeMillis()
            val uid = myId
            store.nickname = nickname
            store.avatar = avatar
            store.signature = signature
            store.spaceName = spaceName
            val spaceId = Crypto.genSpaceId()
            val key = Crypto.genSpaceKey()
            val code = Crypto.genInviteCode()
            store.spaceId = spaceId
            store.spaceKeyB64 = Crypto.b64(key)
            store.inviteCode = code
            store.inviteExpiresAt = now + 24 * 3600_000L
            store.inviteActive = true
            store.partnerId = null
            store.boundAt = 0
            val me = Profile(
                userId = uid, nickname = nickname, avatar = avatar, signature = signature,
                tz = TimeZone.getDefault().id, updatedAt = now
            )
            val state = SharedState(
                meta = SharedMeta(spaceName = spaceName, togetherSince = togetherSince, updatedAt = now),
                profiles = mapOf(uid to me),
                messages = listOf(Msg(
                    id = Crypto.genId(), from = uid, ts = now, type = "system",
                    text = "「${spaceName}」创建成功，等待 TA 加入～"
                ))
            )
            _state.value = state
            saveState(state)
            hasSpace.value = true
            partnerIdFlow.value = null
            sync.configure()
        }
    }

    fun regenerateInvite() {
        scope.launch {
            store.inviteCode = Crypto.genInviteCode()
            store.inviteExpiresAt = System.currentTimeMillis() + 24 * 3600_000L
            store.inviteActive = true
            sync.configure()
        }
    }

    fun revokeInvite() {
        scope.launch {
            store.inviteActive = false
            store.inviteCode = null
            sync.configure()
        }
    }

    fun joinWithCode(rawCode: String) {
        val code = Crypto.extractInviteCode(rawCode)
        if (code.length != 8) {
            joinUi.value = JoinUi.Failed("邀请码格式不对哦，应为 8 位字母数字")
            return
        }
        val formatted = Crypto.formatInviteCode(code)
        joinUi.value = JoinUi.Waiting(formatted)
        sync.beginJoin(formatted, Profile(
            userId = myId,
            nickname = store.nickname.ifEmpty { "我" },
            avatar = store.avatar,
            signature = store.signature
        ))
    }

    fun cancelJoin() {
        sync.cancelJoin()
        joinUi.value = JoinUi.Idle
    }

    suspend fun onJoinFailed(reason: String) {
        joinUi.value = JoinUi.Failed(reason)
        if (reason.contains("拒绝") || reason.contains("失效") || reason.contains("过期") || reason.contains("撤销") ||
            reason.contains("满") || reason.contains("绑定")
        ) {
            sync.cancelJoin()
        }
    }

    fun approvePendingRequest() {
        scope.launch {
            val req = pendingRequest.value ?: return@launch
            pendingRequest.value = null
            val ok = sync.approveJoin(req)
            if (!ok) {
                toasts.tryEmit("同意失败，请检查网络后重试")
                pendingRequest.value = req
                return@launch
            }
            val now = System.currentTimeMillis()
            store.partnerId = req.userId
            store.boundAt = now
            store.inviteActive = false
            store.inviteCode = null
            val partnerProfile = Profile(
                userId = req.userId, nickname = req.nickname.ifEmpty { "TA" }, avatar = req.avatar,
                signature = req.signature, tz = TimeZone.getDefault().id, updatedAt = now
            )
            val s = _state.value
            val next = s.copy(
                profiles = s.profiles + (req.userId to partnerProfile),
                messages = s.messages + Msg(
                    id = Crypto.genId(), from = req.userId, ts = now, type = "system",
                    text = "从今天开始，这里只属于我们两个人。"
                ),
                events = s.events + TimelineEvent(
                    id = Crypto.genId(), ts = now, title = "我们绑定啦 💗",
                    note = "${myProfile().nickname} 和 ${partnerProfile.nickname} 的小窝正式营业",
                    from = req.userId, updatedAt = now
                )
            )
            _state.value = next
            saveState(next)
            partnerIdFlow.value = req.userId
            sync.configure()
            boundEvents.emit("bound")
        }
    }

    fun rejectPendingRequest() {
        scope.launch {
            val req = pendingRequest.value ?: return@launch
            pendingRequest.value = null
            sync.rejectJoin(req, "对方拒绝了这次绑定")
        }
    }

    suspend fun applyBoundSpace(bind: BindPayload) {
        val now = System.currentTimeMillis()
        // 换绑到另一个空间时，先清掉旧空间的本地缓存，避免两边数据混在一起
        if (store.spaceId != null && store.spaceId != bind.spaceId) {
            blobsDir.listFiles()?.forEach { it.delete() }
            videosDir.listFiles()?.forEach { it.delete() }
            filmFramesDir.listFiles()?.forEach { it.delete() }
            clearStreams(null)
            pendingBlobsFlow.value = emptySet()
            store.pendingBlobs = emptySet()
        }
        store.spaceId = bind.spaceId
        store.spaceKeyB64 = bind.spaceKey
        store.partnerId = bind.inviter.userId
        store.partnerName = bind.inviter.nickname
        store.togetherSince = bind.meta.togetherSince
        store.boundAt = now
        store.inviteActive = false
        store.inviteCode = null
        val me = myProfile().copy(userId = myId, updatedAt = now)
        val state = SharedState(
            meta = bind.meta,
            profiles = mapOf(myId to me, bind.inviter.userId to bind.inviter),
            messages = listOf(Msg(
                id = Crypto.genId(), from = bind.inviter.userId, ts = now, type = "system",
                text = "从今天开始，这里只属于我们两个人。"
            )),
            events = listOf(TimelineEvent(
                id = Crypto.genId(), ts = now, title = "我们绑定啦 💗",
                note = "${bind.inviter.nickname} 和 ${me.nickname} 的小窝正式营业",
                from = bind.inviter.userId, updatedAt = now
            ))
        )
        _state.value = state
        saveState(state)
        hasSpace.value = true
        partnerIdFlow.value = bind.inviter.userId
        joinUi.value = JoinUi.Success
        sync.configure()
        boundEvents.emit("bound")
    }

    fun unbindByMe() {
        scope.launch {
            val sid = store.spaceId
            val pid = store.partnerId
            val partnerLeftAlready = _state.value.unbound || _state.value.leftUsers.any { it == pid }
            val now = System.currentTimeMillis()
            updateStateSuspend {
                it.copy(unbound = true, unboundAt = now, leftUsers = (it.leftUsers + myId).filter { u -> u.isNotEmpty() }.distinct())
            }
            sync.publishStateNow()
            delay(700)
            if (partnerLeftAlready && sid != null) {
                // 对方之前已经退出 → 现在两人都退了：让这个空间自动消失
                sync.wipeRetained(sid, listOf(myId, pid ?: ""))
                delay(400)
                cleanupLocalSpace("你们俩都退出了，这个空间已经自动消失 💫")
            } else {
                if (sid != null) sync.clearMyPresence(sid, myId)
                delay(300)
                cleanupLocalSpace("已完成解绑，原空间数据已从本机清除")
            }
        }
    }

    /**
     * 退出当前空间：
     * - 已经和 TA 绑定 → 走解绑流程（会通知对方）
     * - 只是自己创建、还没绑定另一半 → 直接退出并清掉中转节点上的旧数据
     */
    fun leaveSpace() {
        if (store.partnerId != null) { unbindByMe(); return }
        scope.launch {
            val sid = store.spaceId
            if (sid != null) {
                sync.wipeRetained(sid, listOf(myId))
                delay(400)
            }
            cleanupLocalSpace("已退出当前空间，现在可以加入 TA 的空间啦")
        }
    }

    private suspend fun cleanupLocalSpace(reason: String) {
        sync.shutdown()
        store.clearSpace()
        stateFile.delete()
        blobsDir.listFiles()?.forEach { it.delete() }
        videosDir.listFiles()?.forEach { it.delete() }
        filmFramesDir.listFiles()?.forEach { it.delete() }
        clearStreams(null)
        blobProgress.value = emptyMap()
        pendingBlobsFlow.value = emptySet()
        videoImportProgress.value = -1f
        _state.value = SharedState()
        partnerPresence.value = null
        partnerOnline.value = false
        hasSpace.value = false
        partnerIdFlow.value = null
        joinUi.value = JoinUi.Idle
        pendingRequest.value = null
        connState.value = ConnState.DISCONNECTED
        boundEvents.emit("unbound:$reason")
    }

    // ================= export =================

    suspend fun exportZip(): File? {
        return try {
            val dir = File(app.cacheDir, "exports").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val out = File(dir, "OurSpace_$stamp.zip")
            ZipOutputStream(out.outputStream().buffered()).use { zos ->
                zos.putNextEntry(ZipEntry("state.json"))
                zos.write(AppJson.encodeToString(SharedState.serializer(), _state.value).toByteArray(Charsets.UTF_8))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("README.txt"))
                zos.write("OurSpace 数据导出：state.json 为加密前的明文数据（仅本地导出），blobs/ 为照片与头像原图。".toByteArray(Charsets.UTF_8))
                zos.closeEntry()
                blobsDir.listFiles()?.forEach { f ->
                    if (f.isFile) {
                        zos.putNextEntry(ZipEntry("blobs/${f.name}"))
                        f.inputStream().use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
            }
            out
        } catch (e: Exception) {
            Log.w(tag, "exportZip", e)
            null
        }
    }

    companion object {
        const val DEFAULT_GH_REPO = "Maijiajian/distant-app"
        fun todayString(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }
}

private fun todayString(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

val Context.repo: SpaceRepository get() = (applicationContext as App).repo
