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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ourspace.app.data.SpaceRepository
import com.ourspace.app.ui.components.AvatarView
import com.ourspace.app.ui.components.CuteDialog
import com.ourspace.app.ui.screens.BindSuccessScreen
import com.ourspace.app.ui.screens.ChatScreen
import com.ourspace.app.ui.screens.CreateSpaceScreen
import com.ourspace.app.ui.screens.InviteScreen
import com.ourspace.app.ui.screens.JoinScreen
import com.ourspace.app.ui.screens.MainScaffold
import com.ourspace.app.ui.screens.WelcomeScreen
import com.ourspace.app.ui.theme.CuteTheme
import com.ourspace.app.ui.theme.LocalCute

class MainActivity : ComponentActivity() {
    private var deepLinkCode by mutableStateOf("")
    private var pendingOpenCinema by mutableStateOf(false)

    override fun onStart() {
        super.onStart()
        com.ourspace.app.core.AppState.foreground = true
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
        var enteredAnyway by remember { mutableStateOf(false) }
        var showSuccess by remember { mutableStateOf(false) }
        var infoMsg by remember { mutableStateOf("") }
        var showChat by remember { mutableStateOf(false) }
        var joinCode by remember { mutableStateOf("") }
        var movieInviteTitle by remember { mutableStateOf<String?>(null) }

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
                    }
                    ev.startsWith("unbound:") -> {
                        showSuccess = false
                        enteredAnyway = false
                        showChat = false
                        onboard = "welcome"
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
                !hasSpace -> when (onboard) {
                    "create" -> CreateSpaceScreen(repo, onBack = { onboard = "welcome" }, onCreated = { onboard = "invite" })
                    "join" -> JoinScreen(repo, joinCode, onBack = {
                        joinCode = ""
                        onboard = "welcome"
                    })
                    "invite" -> InviteScreen(repo, onEnterAnyway = { enteredAnyway = true })
                    else -> WelcomeScreen(
                        repo, infoMsg,
                        onCreate = { onboard = "create" },
                        onJoin = { onboard = "join" }
                    )
                }
                partnerId == null && !enteredAnyway -> InviteScreen(repo, onEnterAnyway = { enteredAnyway = true })
                showChat -> ChatScreen(repo, onBack = { showChat = false })
                else -> MainScaffold(repo, onOpenChat = { showChat = true }, onOpenInvite = { enteredAnyway = false })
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
