package com.ourspace.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ourspace.app.core.ApkUpdater
import com.ourspace.app.data.SpaceRepository
import com.ourspace.app.sync.GitHubCloud
import com.ourspace.app.ui.components.AvatarView
import com.ourspace.app.ui.components.CuteDialog
import com.ourspace.app.ui.screens.AccountLoginScreen
import com.ourspace.app.ui.screens.AccountUpgradeScreen
import com.ourspace.app.ui.screens.BindSuccessScreen
import com.ourspace.app.ui.screens.ChatScreen
import com.ourspace.app.ui.screens.CreateSpaceScreen
import com.ourspace.app.ui.screens.InviteScreen
import com.ourspace.app.ui.screens.JoinScreen
import com.ourspace.app.ui.screens.MainScaffold
import com.ourspace.app.ui.screens.WelcomeScreen
import com.ourspace.app.ui.theme.CuteTheme
import com.ourspace.app.ui.theme.LocalCute
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    private var deepLinkCode by mutableStateOf("")
    private var pendingOpenCinema by mutableStateOf(false)

    override fun onStart() {
        super.onStart()
        com.ourspace.app.core.AppState.foreground = true
        (application as App).repo.autoCheckUpdate()
    }

    override fun onStop() {
        super.onStop()
        com.ourspace.app.core.AppState.foreground = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        setContent {
            val repo = (application as App).repo
            LaunchedEffect(pendingOpenCinema) {
                if (pendingOpenCinema) {
                    pendingOpenCinema = false
                    repo.openCinema()
                }
            }
            OurSpaceApp(repo, deepLinkCode, onConsumed = { deepLinkCode = "" })
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra("open_cinema", false)) {
            intent.removeExtra("open_cinema")
            pendingOpenCinema = true
        }
        val data = intent.data ?: return
        if (data.scheme == "ourspace") {
            val code = data.getQueryParameter("code")
            if (!code.isNullOrEmpty()) deepLinkCode = code
        }
    }
}

@Composable
fun OurSpaceApp(repo: SpaceRepository, initialCode: String, onConsumed: () -> Unit) {
    val uiTick by repo.uiTick.collectAsState()
    val themeId = remember(uiTick) { repo.store.themeId }
    val accent = remember(uiTick) { repo.store.accentHex }
    val reduce = remember(uiTick) { repo.store.reduceMotion }

    CuteTheme(themeId, accent, reduce) {
        val hasSpace by repo.hasSpace.collectAsState()
        val partnerId by repo.partnerIdFlow.collectAsState()
        val pending by repo.pendingRequest.collectAsState()
        var onboard by remember { mutableStateOf("welcome") }
        var enteredAnyway by remember { mutableStateOf(repo.store.enteredAnyway) }
        val enterAnyway: () -> Unit = {
            enteredAnyway = true
            repo.store.enteredAnyway = true
        }
        var showSuccess by remember { mutableStateOf(false) }
        var infoMsg by remember { mutableStateOf("") }
        var showChat by remember { mutableStateOf(false) }
        var joinCode by remember { mutableStateOf("") }
        var showJoinByMe by remember { mutableStateOf(false) }
        var joinAfterLeave by remember { mutableStateOf(false) }
        var movieInviteTitle by remember { mutableStateOf<String?>(null) }
        val account = remember(uiTick) { repo.store.acctAccount }
        val acctSkipped = remember(uiTick) { repo.store.acctUpgradeSkipped }

        // 对方开始了电影：邀请弹窗
        LaunchedEffect(Unit) {
            repo.movieInvites.collect { title ->
                if (repo.cinemaTabVisible.value) {
                    repo.toasts.tryEmit("TA 开始了《$title》🎬")
                } else {
                    movieInviteTitle = title
                }
            }
        }

        LaunchedEffect(Unit) {
            repo.boundEvents.collect { ev ->
                when {
                    ev == "bound" -> {
                        showSuccess = true
                        enteredAnyway = false
                        showJoinByMe = false
                        joinAfterLeave = false
                        repo.store.enteredAnyway = false
                    }
                    ev.startsWith("unbound:") -> {
                        showSuccess = false
                        enteredAnyway = false
                        repo.store.enteredAnyway = false
                        showChat = false
                        showJoinByMe = false
                        // 从「我有 TA 的邀请码」进来：退出旧空间后直接跳到输入邀请码页
                        onboard = if (joinAfterLeave) "join" else "welcome"
                        joinAfterLeave = false
                        infoMsg = ev.removePrefix("unbound:")
                    }
                }
            }
        }
        LaunchedEffect(initialCode) {
            if (initialCode.isNotEmpty()) {
                joinCode = initialCode
                onboard = "join"
                onConsumed()
            }
        }

        Box(Modifier.fillMaxSize()) {
            when {
                showSuccess -> BindSuccessScreen(repo) {
                    showSuccess = false
                    enteredAnyway = true
                }
                // 老用户（已有世界但还没有 OS- 账号）：打开新版先做一次「账号升级」，只设一次密码
                hasSpace && account.isEmpty() && !acctSkipped -> AccountUpgradeScreen(
                    repo,
                    onDone = { repo.touchUi() },
                    onSkip = if (onboard == "upgrade-force") null else ({ repo.skipAccountUpgrade() })
                )
                !hasSpace -> when (onboard) {
                    "login" -> AccountLoginScreen(
                        repo,
                        onBack = { onboard = "welcome" },
                        onSuccess = { onboard = "welcome"; repo.touchUi() }
                    )
                    "create" -> CreateSpaceScreen(repo, onBack = { onboard = "welcome" }, onCreated = { onboard = "invite" })
                    "join" -> JoinScreen(repo, joinCode, onBack = {
                        joinCode = ""
                        onboard = "welcome"
                    })
                    "invite" -> InviteScreen(
                        repo, onEnterAnyway = enterAnyway,
                        onJoinOther = {
                            joinAfterLeave = true
                            repo.leaveSpace()
                        }
                    )
                    else -> WelcomeScreen(
                        repo, infoMsg,
                        onCreate = { onboard = "create" },
                        onJoin = { onboard = "join" },
                        onLogin = { onboard = "login" }
                    )
                }
                showJoinByMe -> JoinScreen(repo, "", onBack = { showJoinByMe = false })
                partnerId == null && !enteredAnyway -> InviteScreen(
                    repo, onEnterAnyway = enterAnyway,
                    onJoinOther = {
                        joinAfterLeave = true
                        repo.leaveSpace()
                    }
                )
                showChat -> ChatScreen(repo, onBack = { showChat = false })
                else -> MainScaffold(
                    repo,
                    onOpenChat = { showChat = true },
                    onOpenInvite = {
                        enteredAnyway = false
                        repo.store.enteredAnyway = false
                    },
                    onOpenJoin = { showJoinByMe = true }
                )
            }
        }

        movieInviteTitle?.let { title ->
            val c = LocalCute.current
            CuteDialog(
                title = "电影开始啦", emoji = "🎬",
                text = "TA 开始了《$title》，正在影院里等你～\n快来吧，你们可以一起看、一起聊天发弹幕 💗",
                confirmText = "马上加入", dismissText = "等会儿再去",
                onConfirm = {
                    movieInviteTitle = null
                    repo.openCinema()
                },
                onDismiss = { movieInviteTitle = null }
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 10.dp)) {
                    Text("🍿", fontSize = 26.sp)
                    Spacer(Modifier.width(10.dp))
                    Text(title, color = c.text, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                }
            }
        }

        val updateInfo by repo.updateAvailable.collectAsState()
        updateInfo?.let { info -> UpdateDialog(repo, info) }

        pending?.let { req ->
            val c = LocalCute.current
            CuteDialog(
                title = "收到绑定申请", emoji = "💌",
                text = "对方希望和你绑定情侣空间。同意后你们会成为彼此唯一的绑定对象，第三个人将无法加入。",
                confirmText = "同意绑定 💗", dismissText = "拒绝",
                onConfirm = { repo.approvePendingRequest() },
                onDismiss = { repo.rejectPendingRequest() }
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 10.dp)) {
                    AvatarView(repo, req.avatar, 52.dp)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(req.nickname.ifEmpty { "TA" }, color = c.text, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                        if (req.signature.isNotEmpty()) Text(req.signature, color = c.sub, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

/** 自动更新提醒：启动/回到前台时检查 GitHub Release，有新版本就弹窗，一键下载并覆盖安装（数据保留） */
@Composable
fun UpdateDialog(repo: SpaceRepository, info: GitHubCloud.UpdateInfo) {
    val ctx = LocalContext.current
    val c = LocalCute.current
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var msg by remember { mutableStateOf("") }
    val sizeMb = "%.1f".format(info.size / 1048576.0)
    CuteDialog(
        title = "发现新版本 v${info.version}", emoji = "🎉",
        text = "有新的安装包可以更新啦～覆盖安装即可，聊天 / 照片 / 空间数据都会保留 💗" +
            (if (info.notes.isNotBlank()) "\n\n" + info.notes.take(220) else ""),
        confirmText = if (downloading) "正在下载 ${(progress * 100).toInt()}%" else "立即更新（${sizeMb} MB）",
        dismissText = "稍后提醒",
        onConfirm = {
            if (downloading) return@CuteDialog
            downloading = true
            progress = 0f
            msg = ""
            val repoStr = repo.store.ghRepo.ifBlank { SpaceRepository.DEFAULT_GH_REPO }
            repo.scope.launch {
                val dest = File(ctx.cacheDir, "update/OurSpace-${info.version}.apk")
                when (val r = GitHubCloud.downloadApk(repoStr, repo.store.ghToken, info, dest, { p -> progress = p })) {
                    is GitHubCloud.Result.Ok -> {
                        downloading = false
                        val need = ApkUpdater.install(ctx, dest)
                        if (need != null) msg = need else repo.dismissUpdate()
                    }
                    is GitHubCloud.Result.Fail -> {
                        downloading = false
                        msg = r.reason
                    }
                }
            }
        },
        onDismiss = { if (!downloading) repo.snoozeUpdate() }
    ) {
        if (msg.isNotEmpty()) {
            Text(msg, color = c.sub, fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp))
        }
    }
}
