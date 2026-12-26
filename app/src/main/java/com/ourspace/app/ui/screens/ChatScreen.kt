package com.ourspace.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ourspace.app.core.Dates
import com.ourspace.app.data.Msg
import com.ourspace.app.data.SpaceRepository
import com.ourspace.app.ui.components.AvatarView
import com.ourspace.app.ui.components.CuteBackground
import com.ourspace.app.ui.components.EmojiRound
import com.ourspace.app.ui.components.PillTag
import com.ourspace.app.ui.components.relativeTime
import com.ourspace.app.ui.theme.LocalCute

@Composable
fun ChatScreen(repo: SpaceRepository, onBack: () -> Unit) {
    val c = LocalCute.current
    val state by repo.state.collectAsState()
    val partnerOnline by repo.partnerOnline.collectAsState()
    val myId = repo.myId
    val partner = repo.partnerProfile()
    var text by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    val msgs = state.messages.filter { it.type != "film" }
    LaunchedEffect(Unit) { repo.markMessagesSeen() }
    LaunchedEffect(msgs.size) {
        repo.markMessagesSeen()
        if (msgs.isNotEmpty()) {
            try {
                listState.animateScrollToItem(msgs.size - 1)
            } catch (e: Exception) {
            }
        }
    }

    CuteBackground {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                EmojiRound("‹", 38.dp, onClick = onBack)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("我们的悄悄话", color = c.text, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                    Text(
                        if (partner == null) "等待 TA 加入" else if (partnerOnline) "TA 在线 💗" else "TA 离线 · ${relativeTime(repo.partnerPresence.value?.ts ?: 0L)}",
                        color = c.sub, fontSize = 11.sp
                    )
                }
                PillTag("🔒 端到端加密", c.secondary)
            }

            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item { Spacer(Modifier.padding(top = 4.dp)) }
                items(msgs) { m -> MessageBubble(repo, m) }
                item { Spacer(Modifier.padding(bottom = 8.dp)) }
            }

            // 快捷互动 + 输入
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                CuteQuickChip("💗 想你", onClick = {
                    repo.pokePartner()
                })
                Spacer(Modifier.width(8.dp))
                CuteQuickChip("✅ 签到", onClick = { repo.checkinToday() })
                Spacer(Modifier.weight(1f))
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(50)).background(c.card.copy(alpha = 0.95f)).padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicTextField(
                    value = text, onValueChange = { text = it.take(120) },
                    textStyle = TextStyle(color = c.text, fontSize = 14.sp),
                    maxLines = 4,
                    modifier = Modifier.weight(1f)
                )
                Text("发送", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(c.primaryDeep)
                        .clickable {
                            if (text.isNotBlank()) {
                                repo.sendMessage(text)
                                text = ""
                            }
                        }.padding(horizontal = 16.dp, vertical = 8.dp))
            }
        }
    }
}

@Composable
private fun CuteQuickChip(text: String, onClick: () -> Unit) {
    val c = LocalCute.current
    Text(text, color = c.primaryDeep, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(c.card.copy(alpha = 0.9f)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp))
}

@Composable
private fun MessageBubble(repo: SpaceRepository, m: Msg) {
    val c = LocalCute.current
    val mine = m.from == repo.myId
    val partner = repo.partnerProfile()
    val text = when (m.type) {
        "poke" -> "想你了 💗"
        "checkin" -> "完成了今天的签到 ✅"
        "photo" -> "上传了照片「${m.text}」"
        else -> m.text
    }
    if (m.type == "system") {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(text, color = c.sub, fontSize = 11.sp,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(c.card.copy(alpha = 0.7f)).padding(horizontal = 12.dp, vertical = 5.dp))
        }
        return
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top
    ) {
        if (!mine) {
            AvatarView(repo, partner?.avatar ?: "cat", 32.dp, ring = c.secondary)
            Spacer(Modifier.width(8.dp))
        }
        Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            Box(
                Modifier.clip(
                    RoundedCornerShape(
                        topStart = 18.dp, topEnd = 18.dp,
                        bottomStart = if (mine) 18.dp else 4.dp,
                        bottomEnd = if (mine) 4.dp else 18.dp
                    )
                ).background(if (mine) c.bubbleMe else c.bubbleOther).padding(horizontal = 13.dp, vertical = 9.dp)
            ) {
                Text(text, color = if (mine) Color.White else c.text, fontSize = 14.sp)
            }
            Text(Dates.dateTimeShort(m.ts), color = c.sub.copy(alpha = 0.8f), fontSize = 9.sp, modifier = Modifier.padding(top = 3.dp, start = 4.dp, end = 4.dp))
        }
        if (mine) {
            Spacer(Modifier.width(8.dp))
            AvatarView(repo, repo.myProfile().avatar, 32.dp)
        }
    }
}
