package com.ourspace.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ourspace.app.data.SpaceRepository
import com.ourspace.app.ui.components.HeartsOverlay
import com.ourspace.app.ui.theme.LocalCute
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun MainScaffold(repo: SpaceRepository, onOpenChat: () -> Unit, onOpenInvite: () -> Unit, onOpenJoin: () -> Unit = {}) {
    val c = LocalCute.current
    var tab by remember { mutableStateOf(0) }
    var inCinemaRoom by remember { mutableStateOf(false) }
    val state by repo.state.collectAsState()
    var toastText by remember { mutableStateOf("") }
    var pokeTrigger by remember { mutableStateOf(0) }
    val openCinemaReq by repo.openCinemaRequest.collectAsState()
    val cinemaFull by repo.cinemaFullscreen.collectAsState()

    LaunchedEffect(openCinemaReq) {
        if (openCinemaReq > 0) tab = 2
    }
    LaunchedEffect(tab) {
        repo.cinemaTabVisible.value = tab == 2
    }

    LaunchedEffect(Unit) {
        repo.toasts.collect { msg ->
            launch {
                toastText = msg
                delay(2800)
                if (toastText == msg) toastText = ""
            }
        }
    }
    LaunchedEffect(Unit) {
        repo.pokes.collect {
            pokeTrigger++
            launch {
                toastText = "TA 想你了 💗"
                delay(2400)
                if (toastText == "TA 想你了 💗") toastText = ""
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        when (tab) {
            0 -> HomeScreen(
                repo = repo, onOpenChat = onOpenChat, onGoTab = { tab = it },
                onOpenSettings = { tab = 4 }, onOpenInvite = onOpenInvite
            )
            1 -> FootprintScreen(repo)
            2 -> {
                if (state.filmRoom.active || inCinemaRoom) {
                    CinemaRoomScreen(repo, onExit = { inCinemaRoom = false })
                } else {
                    CinemaScreen(repo, onEnterRoom = { inCinemaRoom = true })
                }
            }
            3 -> MemoriesScreen(repo)
            else -> UsScreen(repo, onOpenChat = onOpenChat, onOpenInvite = onOpenInvite, onOpenJoin = onOpenJoin)
        }

        HeartsOverlay(trigger = pokeTrigger, modifier = Modifier.fillMaxSize())

        // 顶部轻提示
        AnimatedVisibility(
            visible = toastText.isNotEmpty() && !cinemaFull,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp)
        ) {
            Row(
                Modifier.padding(horizontal = 20.dp).shadow(8.dp, RoundedCornerShape(50))
                    .clip(RoundedCornerShape(50)).background(c.card.copy(alpha = 0.97f))
                    .border(1.5.dp, c.primary.copy(alpha = 0.5f), RoundedCornerShape(50))
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("💗", fontSize = 14.sp)
                Spacer(Modifier.width(6.dp))
                Text(toastText, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        // 全局刷新按钮：任何页面都能点一下重新同步（不等自动刷新）
        if (!cinemaFull && !(tab == 2 && state.filmRoom.active)) {
            Row(
                Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 46.dp, end = 12.dp)
                    .shadow(8.dp, RoundedCornerShape(50))
                    .clip(RoundedCornerShape(50))
                    .background(c.card.copy(alpha = 0.95f))
                    .border(1.2.dp, c.primary.copy(alpha = 0.55f), RoundedCornerShape(50))
                    .clickable { repo.refreshSync() }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("🔄", fontSize = 13.sp)
                Spacer(Modifier.width(4.dp))
                Text("刷新", color = c.text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }

        // 有正在进行的观影房间：常驻“点击进入”条幅
        val room = state.filmRoom
        if (room.active && tab != 2 && !cinemaFull) {
            Row(
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 34.dp).padding(bottom = 90.dp)
                    .shadow(10.dp, RoundedCornerShape(50), ambientColor = c.primary.copy(alpha = 0.5f), spotColor = c.primary.copy(alpha = 0.5f))
                    .clip(RoundedCornerShape(50))
                    .background(Brush.horizontalGradient(listOf(c.primary, c.secondary)))
                    .clickable { tab = 2 }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("🎬", fontSize = 14.sp)
                Spacer(Modifier.width(6.dp))
                Text(
                    "正在一起看《${room.title.ifBlank { "电影" }}》· 点击进入",
                    color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }

        // 悬浮底部导航（全屏观影时隐藏）
        if (!cinemaFull) Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 14.dp).padding(bottom = 10.dp)
                .fillMaxWidth()
                .shadow(16.dp, RoundedCornerShape(50), ambientColor = c.primary.copy(alpha = 0.45f), spotColor = c.primary.copy(alpha = 0.45f))
                .clip(RoundedCornerShape(50))
                .background(c.navBg.copy(alpha = 0.97f))
                .border(1.5.dp, c.cardBorder.copy(alpha = 0.6f), RoundedCornerShape(50))
                .padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val items = listOf("🏠" to "首页", "🗺️" to "足迹", "🎬" to "影院", "📖" to "回忆", "💞" to "我们")
            items.forEachIndexed { i, (emoji, label) ->
                val sel = tab == i
                val sc by animateFloatAsState(if (sel) 1.14f else 1f, label = "navScale")
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(50))
                        .then(
                            if (sel) Modifier.background(Brush.horizontalGradient(listOf(c.primary, c.secondary)))
                            else Modifier
                        )
                        .clickable {
                            tab = i
                            if (i != 2) inCinemaRoom = false
                        }
                        .padding(vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(emoji, fontSize = 18.sp, modifier = Modifier.scale(sc))
                    Text(
                        label,
                        color = if (sel) Color.White else c.sub,
                        fontSize = 10.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}
