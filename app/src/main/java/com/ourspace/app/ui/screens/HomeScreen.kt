package com.ourspace.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ourspace.app.core.Dates
import com.ourspace.app.data.Msg
import com.ourspace.app.data.SpaceRepository
import com.ourspace.app.ui.components.AvatarView
import com.ourspace.app.ui.components.CuteBackground
import com.ourspace.app.ui.components.CuteButton
import com.ourspace.app.ui.components.CuteTextField
import com.ourspace.app.ui.components.EmojiRound
import com.ourspace.app.ui.components.GlassCard
import com.ourspace.app.ui.components.HeartsOverlay
import com.ourspace.app.ui.components.PillTag
import com.ourspace.app.ui.components.SectionTitle
import com.ourspace.app.ui.components.Statuses
import com.ourspace.app.ui.components.relativeTime
import com.ourspace.app.ui.theme.LocalCute
import kotlinx.coroutines.delay
import java.time.Instant

val QUICK_DEFAULT = listOf("poke", "location", "cinema", "photo", "message", "checkin")
val QUICK_META = mapOf(
    "poke" to Triple("💗", "一键想你", "想你了"),
    "location" to Triple("📍", "共享位置", "看看TA在哪"),
    "cinema" to Triple("🎬", "开始观影", "一起看电影"),
    "photo" to Triple("📷", "上传照片", "记录此刻"),
    "message" to Triple("💌", "发送留言", "悄悄话"),
    "checkin" to Triple("✅", "共同签到", "今天也打卡")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    repo: SpaceRepository,
    onOpenChat: () -> Unit,
    onGoTab: (Int) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenInvite: () -> Unit
) {
    val c = LocalCute.current
    val state by repo.state.collectAsState()
    val partnerOnline by repo.partnerOnline.collectAsState()
    val partnerPresence by repo.partnerPresence.collectAsState()
    val bound = repo.partnerIdFlow.collectAsState().value != null
    val myId = repo.myId
    val me = state.profiles[myId] ?: repo.myProfile()
    val partner = state.profiles[repo.partnerIdFlow.value] ?: repo.partnerProfile()
    var nowSec by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            nowSec = Instant.now()
        }
    }
    var pokeTrigger by remember { mutableStateOf(0) }
    var showStatusSheet by remember { mutableStateOf(false) }
    var showQuickEditor by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        repo.pokes.collect { pokeTrigger++ }
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) repo.addPhoto(uri)
    }

    val myZone = java.util.TimeZone.getDefault().id
    val partnerTz = partnerPresence?.takeIf { it.tz.isNotEmpty() }?.tz ?: partner?.tz ?: ""
    val partnerCity = partnerPresence?.city?.takeIf { it.isNotEmpty() } ?: partner?.city ?: ""
    val myCity = repo.store.cachedCity.ifEmpty { me.city }

    val myShare = state.locations[myId]
    val partnerShare = state.locations[repo.partnerIdFlow.value]

    CuteBackground(bgImagePath = repo.store.homeBgUri.takeIf { it.isNotEmpty() }) {
        HeartsOverlay(trigger = pokeTrigger, modifier = Modifier.fillMaxSize())
        Column(
            Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 110.dp)
        ) {
            // ---------- 顶部 ----------
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val (g, g2) = Dates.greeting(Dates.hourInZone(myZone, nowSec))
                    Text(state.meta.spaceName.ifBlank { "我们的星河小屋" }, color = c.text, fontSize = 21.sp, fontWeight = FontWeight.Black)
                    Text("$g，$g2", color = c.sub, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
                }
                val unread = state.messages.count { it.from != myId && it.ts > repo.seenTs.collectAsState().value }
                Box {
                    EmojiRound("💌", onClick = onOpenChat)
                    if (unread > 0) {
                        Box(
                            Modifier.align(Alignment.TopEnd).size(16.dp).clip(CircleShape)
                                .background(Color(0xFFFF5C7A)), contentAlignment = Alignment.Center
                        ) { Text(if (unread > 9) "9+" else "$unread", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold) }
                    }
                }
                Spacer(Modifier.width(8.dp))
                EmojiRound("⚙️", onClick = onOpenSettings)
            }

            if (!bound) {
                Spacer(Modifier.height(10.dp))
                GlassCard(Modifier.fillMaxWidth(), onClick = onOpenInvite, padding = 14.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("⏳", fontSize = 22.sp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("TA 还没加入，快去分享邀请码吧", color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("当前邀请码：${repo.store.inviteCode ?: "已失效"} · 点这里查看", color = c.primaryDeep, fontSize = 12.sp)
                        }
                        Text("›", color = c.sub, fontSize = 20.sp)
                    }
                }
            }

            // ---------- 纪念卡片 ----------
            Spacer(Modifier.height(12.dp))
            val since = state.meta.togetherSince
            val days = Dates.daysSince(since)
            val hours = Dates.hoursSince(since)
            val animDays by animateIntAsState(targetValue = (days ?: 0).coerceAtLeast(0).toInt().coerceAtMost(Int.MAX_VALUE), animationSpec = tween(900), label = "days")
            Box(
                Modifier.fillMaxWidth()
                    .shadow(12.dp, RoundedCornerShape(32.dp), ambientColor = c.primary.copy(alpha = 0.45f), spotColor = c.primary.copy(alpha = 0.45f))
                    .clip(RoundedCornerShape(32.dp))
                    .background(Brush.linearGradient(listOf(c.primary, c.secondary)))
            ) {
                val cover = state.photos.firstOrNull { it.id == state.meta.coverPhotoId }
                if (cover != null) {
                    val f = remember(cover.id) { repo.blobFile(cover.id) }
                    if (f.exists()) {
                        AsyncImage(model = f, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
                            Color(0x33000000), Color(0x66FF6E9C), Color(0xCC6A3F86)
                        ))))
                    }
                }
                Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AvatarView(repo, me.avatar, 54.dp, ring = Color.White)
                        Text(" 💞 ", fontSize = 20.sp, color = Color.White)
                        if (partner != null) {
                            AvatarView(repo, partner.avatar, 54.dp, ring = Color.White)
                        } else {
                            Box(
                                Modifier.size(54.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.3f))
                                    .border(2.dp, Color.White.copy(alpha = 0.7f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) { Text("?", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("我们已经在一起", color = Color.White.copy(alpha = 0.92f), fontSize = 13.sp)
                    if (days != null) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text("$animDays", color = Color.White, fontSize = 58.sp, fontWeight = FontWeight.Black)
                            Text(" 天", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 12.dp))
                        }
                        Text(
                            "自 ${Dates.parse(since)?.format(Dates.CN) ?: since} · 共 ${"%,d".format(hours ?: 0)} 个小时",
                            color = Color.White.copy(alpha = 0.88f), fontSize = 12.sp
                        )
                    } else {
                        Text("还没有设置在一起的日子", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.22f)).padding(10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            val d = Dates.daysUntil(state.meta.nextMeet)
                            Text(
                                if (d == null) "还没设置下次见面 🥺" else if (d >= 0) "下次见面倒计时 $d 天" else "已经见面第 ${-d} 天 💗",
                                color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                            )
                        }
                        Box(
                            Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.22f)).padding(10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            val next = Dates.nextAnniversary(since)
                            Text(
                                if (next == null) "添加一个纪念日吧 🎀" else if (next.first == 0L) "今天是 ${next.second} 周年纪念日 🎉" else "${next.second} 周年还有 ${next.first} 天",
                                color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // ---------- 双人时钟 ----------
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    SectionTitle("双人时钟", "⏰", trailing = {
                        PillTag("时区自动更新", c.secondary)
                    })
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ClockCell(
                            repo = repo, label = "我 · ${me.nickname}", tz = myZone, city = myCity,
                            time = Dates.timeInZone(myZone, nowSec), date = Dates.dateInZone(myZone, nowSec),
                            daytime = Dates.isDaytime(myZone, nowSec), avatar = me.avatar,
                            diffMinutes = if (partnerTz.isNotEmpty()) Dates.offsetDiffMinutes(partnerTz, myZone, nowSec) else null,
                            modifier = Modifier.weight(1f)
                        )
                        ClockCell(
                            repo = repo, label = "TA · ${partner?.nickname ?: "未绑定"}", tz = partnerTz,
                            city = partnerCity,
                            time = if (partnerTz.isEmpty()) "--:--:--" else Dates.timeInZone(partnerTz, nowSec),
                            date = if (partnerTz.isEmpty()) "加入后自动同步" else Dates.dateInZone(partnerTz, nowSec),
                            daytime = if (partnerTz.isEmpty()) true else Dates.isDaytime(partnerTz, nowSec),
                            avatar = partner?.avatar ?: "bunny",
                            diffMinutes = null,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    if (partnerTz.isNotEmpty()) {
                        val diff = Dates.offsetDiffMinutes(partnerTz, myZone, nowSec)
                        val text = when {
                            diff == 0 -> "☁️ 你们在同一个时区，没有时差"
                            diff > 0 -> "🌏 TA 的当地时间比你快 ${kotlin.math.abs(diff) / 60} 小时 ${kotlin.math.abs(diff) % 60} 分"
                            else -> "🌏 TA 的当地时间比你慢 ${kotlin.math.abs(diff) / 60} 小时 ${kotlin.math.abs(diff) % 60} 分"
                        }
                        Text(text, color = c.sub, fontSize = 12.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    }
                }
            }

            // ---------- 实时状态 ----------
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).clickable { showStatusSheet = true }.padding(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("我", color = c.sub, fontSize = 11.sp)
                            Spacer(Modifier.width(6.dp))
                            PillTag("点我换状态 ✏️", c.primary)
                        }
                        Spacer(Modifier.height(6.dp))
                        val s = Statuses.of(me.status)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(s.first, fontSize = 20.sp)
                            Spacer(Modifier.width(6.dp))
                            Text(me.statusText.ifEmpty { s.second }, color = c.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                    }
                    Box(Modifier.width(1.dp).height(46.dp).background(c.sub.copy(alpha = 0.25f)))
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(8.dp).clip(CircleShape)
                                    .background(if (partnerOnline) Color(0xFF4ED49A) else c.sub.copy(alpha = 0.5f))
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                if (partner == null) "等待 TA 加入" else if (partnerOnline) "TA 在线" else "TA 离线",
                                color = if (partnerOnline) Color(0xFF33B586) else c.sub, fontSize = 11.sp, fontWeight = FontWeight.SemiBold
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        val ps = Statuses.of(partnerPresence?.status?.takeIf { partnerOnline } ?: partner?.status ?: "online")
                        val psText = (partnerPresence?.statusText?.takeIf { partnerOnline && it.isNotEmpty() }) ?: partner?.statusText ?: ""
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(ps.first, fontSize = 20.sp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (partner == null) "——" else psText.ifEmpty { ps.second },
                                color = c.text, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            if (partner == null) "绑定后实时同步" else "最后活跃：${relativeTime(partnerPresence?.ts ?: 0L)}",
                            color = c.sub, fontSize = 11.sp
                        )
                    }
                }
            }

            // ---------- 快捷入口 ----------
            Spacer(Modifier.height(14.dp))
            SectionTitle("小日常", "🧸", trailing = {
                Text("编辑", color = c.primaryDeep, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable { showQuickEditor = true }.padding(horizontal = 8.dp, vertical = 4.dp))
            })
            Spacer(Modifier.height(8.dp))
            val order = state.quickPrefs[myId]?.order?.takeIf { it.isNotEmpty() } ?: QUICK_DEFAULT
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                order.chunked(3).forEach { rowKeys ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        rowKeys.forEach { key ->
                            val meta = QUICK_META[key] ?: return@forEach
                            GlassCard(
                                modifier = Modifier.weight(1f),
                                padding = 12.dp,
                                shape = RoundedCornerShape(24.dp),
                                onClick = {
                                    when (key) {
                                        "poke" -> {
                                            repo.pokePartner()
                                            pokeTrigger++
                                        }
                                        "location" -> onGoTab(1)
                                        "cinema" -> onGoTab(2)
                                        "photo" -> photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                        "message" -> onOpenChat()
                                        "checkin" -> repo.checkinToday()
                                    }
                                }
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                                    Box(
                                        Modifier.size(44.dp).clip(CircleShape)
                                            .background(Brush.linearGradient(listOf(c.primary.copy(alpha = 0.22f), c.secondary.copy(alpha = 0.22f)))),
                                        contentAlignment = Alignment.Center
                                    ) { Text(meta.first, fontSize = 21.sp) }
                                    Spacer(Modifier.height(6.dp))
                                    Text(meta.second, color = c.text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    Text(meta.third, color = c.sub, fontSize = 10.sp)
                                }
                            }
                        }
                        while (rowKeys.size < 3) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }

            // ---------- 今日签到 ----------
            Spacer(Modifier.height(12.dp))
            val today = Dates.todayStr()
            val myChecked = state.checkins.any { it.userId == myId && it.date == today }
            val partnerId = repo.partnerIdFlow.value
            val partnerChecked = partnerId != null && state.checkins.any { it.userId == partnerId && it.date == today }
            GlassCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("今日份的共同签到", color = c.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            when {
                                myChecked && partnerChecked -> "今天两个人都签到啦，贴贴 🎉"
                                myChecked -> "我已签到，等 TA 也来打卡～"
                                partnerChecked -> "TA 已经签到啦，就等你咯 ✨"
                                else -> "新的一天，一起打个卡吧"
                            },
                            color = c.sub, fontSize = 12.sp
                        )
                    }
                    PillTag(if (myChecked) "已签到 ✓" else "TA: ${if (partnerChecked) "已签" else "未签"}", if (myChecked) Color(0xFF4ED49A) else c.accent)
                    Spacer(Modifier.width(8.dp))
                    if (!myChecked) {
                        CuteButton("签到", { repo.checkinToday() }, small = true)
                    }
                }
            }

            // ---------- 最近留言 ----------
            val recent = state.messages.filter { it.type == "text" || it.type == "poke" }.takeLast(3).reversed()
            if (recent.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                SectionTitle("最近的悄悄话", "💌", trailing = {
                    Text("全部 ›", color = c.primaryDeep, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(50)).clickable { onOpenChat() }.padding(horizontal = 6.dp, vertical = 4.dp))
                })
                Spacer(Modifier.height(8.dp))
                GlassCard(Modifier.fillMaxWidth(), onClick = onOpenChat, padding = 14.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        recent.forEach { m -> MiniMessage(repo, m) }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (showStatusSheet) {
        ModalBottomSheet(onDismissRequest = { showStatusSheet = false }, containerColor = c.card) {
            StatusPickerContent(
                current = me.status, currentText = me.statusText,
                onPick = { key, text ->
                    repo.setStatus(key, text)
                    showStatusSheet = false
                },
                onDismiss = { showStatusSheet = false }
            )
        }
    }
    if (showQuickEditor) {
        ModalBottomSheet(onDismissRequest = { showQuickEditor = false }, containerColor = c.card) {
            QuickEditorContent(
                current = state.quickPrefs[myId]?.order?.takeIf { it.isNotEmpty() } ?: QUICK_DEFAULT,
                onSave = { list ->
                    repo.setQuickOrder(list)
                    showQuickEditor = false
                },
                onDismiss = { showQuickEditor = false }
            )
        }
    }
}

@Composable
private fun ClockCell(
    repo: SpaceRepository, label: String, tz: String, city: String, time: String, date: String,
    daytime: Boolean, avatar: String, diffMinutes: Int?, modifier: Modifier = Modifier
) {
    val c = LocalCute.current
    val bg = if (tz.isEmpty()) Brush.verticalGradient(listOf(c.card.copy(alpha = 0.6f), c.card.copy(alpha = 0.6f))) else if (daytime) {
        Brush.verticalGradient(listOf(Color(0xFFFFF3C9).copy(alpha = if (c.dark) 0.35f else 0.9f), Color(0xFFFFE7F0).copy(alpha = if (c.dark) 0.4f else 0.9f)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFF3B3670).copy(alpha = if (c.dark) 0.7f else 0.9f), Color(0xFF56498F).copy(alpha = if (c.dark) 0.7f else 0.9f)))
    }
    val textColor = if (tz.isNotEmpty() && !daytime) Color.White else c.text
    val subColor = if (tz.isNotEmpty() && !daytime) Color.White.copy(alpha = 0.75f) else c.sub
    Column(
        modifier.clip(RoundedCornerShape(22.dp)).background(bg).padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AvatarView(repo, avatar, 26.dp, ring = if (tz.isNotEmpty() && !daytime) Color.White.copy(alpha = 0.8f) else c.primary)
            Spacer(Modifier.width(6.dp))
            Text(label, color = textColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (daytime) "☀️" else "🌙", fontSize = 15.sp)
            Spacer(Modifier.width(4.dp))
            Text(time, color = textColor, fontSize = 22.sp, fontWeight = FontWeight.Black)
        }
        Text(date, color = subColor, fontSize = 11.sp)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
            Text(city.ifEmpty { "未设置城市" }, color = subColor, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (tz.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                Text("· ${Dates.offsetLabel(tz)}", color = subColor.copy(alpha = 0.8f), fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun MiniMessage(repo: SpaceRepository, m: Msg) {
    val c = LocalCute.current
    val mine = m.from == repo.myId
    val name = if (mine) "我" else (repo.partnerProfile()?.nickname ?: "TA")
    val text = when (m.type) {
        "poke" -> "想你了 💗"
        else -> m.text
    }
    Row(verticalAlignment = Alignment.Top) {
        AvatarView(repo, if (mine) repo.myProfile().avatar else (repo.partnerProfile()?.avatar ?: "cat"), 28.dp,
            ring = if (mine) c.primary else c.secondary)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, color = c.text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(6.dp))
                Text(Dates.dateTimeShort(m.ts), color = c.sub, fontSize = 10.sp)
            }
            Text(text, color = c.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun StatusPickerContent(
    current: String, currentText: String,
    onPick: (String, String) -> Unit, onDismiss: () -> Unit
) {
    val c = LocalCute.current
    var custom by remember { mutableStateOf(currentText) }
    var sel by remember { mutableStateOf(current) }
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 26.dp)) {
        Text("现在的状态是？", color = c.text, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.height(12.dp))
        Statuses.list.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (key, pair) ->
                    val selected = sel == key
                    Row(
                        Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                            .background(if (selected) c.primary.copy(alpha = 0.22f) else c.bgMid.copy(alpha = 0.7f))
                            .then(if (selected) Modifier.border(2.dp, c.primary, RoundedCornerShape(18.dp)) else Modifier)
                            .clickable { sel = key }
                            .padding(vertical = 9.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
                    ) {
                        Text(pair.first, fontSize = 15.sp)
                        Spacer(Modifier.width(4.dp))
                        Text(pair.second, color = if (selected) c.primaryDeep else c.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        CuteTextField(value = custom, onValueChange = { custom = it.take(20) }, label = "自定义状态（选填）", placeholder = "比如：在想你哦")
        Spacer(Modifier.height(12.dp))
        CuteButton("更新我的状态", { onPick(sel, custom.trim()) }, icon = "✨", modifier = Modifier.fillMaxWidth())
    }
}

@Composable
fun QuickEditorContent(current: List<String>, onSave: (List<String>) -> Unit, onDismiss: () -> Unit) {
    val c = LocalCute.current
    var list by remember { mutableStateOf(current.filter { it in QUICK_META }.ifEmpty { QUICK_DEFAULT }) }
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 26.dp)) {
        Text("调整首页小日常的顺序", color = c.text, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
        Text("用 ↑ ↓ 调整位置，保存后立即生效", color = c.sub, fontSize = 12.sp)
        Spacer(Modifier.height(12.dp))
        list.forEachIndexed { idx, key ->
            val meta = QUICK_META[key] ?: return@forEachIndexed
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(18.dp))
                    .background(c.bgMid.copy(alpha = 0.65f)).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(meta.first, fontSize = 20.sp)
                Spacer(Modifier.width(10.dp))
                Text(meta.second, color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                EmojiRound("↑", 34.dp, bg = if (idx > 0) c.card else c.card.copy(alpha = 0.4f), onClick = {
                    if (idx > 0) list = list.toMutableList().also { val t = it[idx]; it[idx] = it[idx - 1]; it[idx - 1] = t }
                })
                Spacer(Modifier.width(6.dp))
                EmojiRound("↓", 34.dp, bg = if (idx < list.size - 1) c.card else c.card.copy(alpha = 0.4f), onClick = {
                    if (idx < list.size - 1) list = list.toMutableList().also { val t = it[idx]; it[idx] = it[idx + 1]; it[idx + 1] = t }
                })
            }
        }
        Spacer(Modifier.height(14.dp))
        CuteButton("保存顺序", { onSave(list) }, icon = "💾", modifier = Modifier.fillMaxWidth())
    }
}
