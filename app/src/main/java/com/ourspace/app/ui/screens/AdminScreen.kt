package com.ourspace.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.ourspace.app.core.Dates
import com.ourspace.app.data.SpaceRepository
import com.ourspace.app.sync.AdminClient
import com.ourspace.app.ui.components.CuteBackground
import com.ourspace.app.ui.components.CuteButton
import com.ourspace.app.ui.components.CuteTextField
import com.ourspace.app.ui.components.GlassCard
import com.ourspace.app.ui.components.PillTag
import com.ourspace.app.ui.components.SectionTitle
import com.ourspace.app.ui.theme.LocalCute
import kotlinx.coroutines.delay
import java.io.File

/** App 内的管理后台：管理口令 → 看所有登记过的空间（编号 / 内容 / 照片） */
@Composable
fun AdminConsoleDialog(repo: SpaceRepository, onDismiss: () -> Unit) {
    val c = LocalCute.current
    val ctx = LocalContext.current
    var pwd by remember { mutableStateOf(repo.store.adminPwd) }
    val client = remember { AdminClient(File(ctx.cacheDir, "admin_cache")) }
    val connected by client.connected.collectAsState()
    val spaces by client.spaces.collectAsState()
    val states by client.states.collectAsState()
    val photos by client.photos.collectAsState()
    val regFail by client.regFail.collectAsState()
    val selected by client.selected.collectAsState()

    DisposableEffect(Unit) { onDispose { client.stop() } }
    LaunchedEffect(Unit) {
        while (true) {
            delay(4000)
            client.requestMissing()
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        CuteBackground(animate = false) {
            Column(
                Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp).padding(bottom = 40.dp)
            ) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("🛠 管理后台", color = c.text, fontSize = 21.sp, fontWeight = FontWeight.Black)
                        Text("用管理口令看登记过的空间和里面的数据", color = c.sub, fontSize = 12.sp)
                    }
                    CuteButton("关闭", onDismiss, gradient = false, small = true)
                }

                Spacer(Modifier.height(12.dp))
                GlassCard(Modifier.fillMaxWidth(), padding = 14.dp) {
                    Column {
                        CuteTextField(pwd, { pwd = it }, placeholder = "管理口令（和网页里设置的一致）", label = "管理口令")
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CuteButton(if (connected) "重新连接" else "连接", {
                                repo.setAdminPwd(pwd)
                                client.connect(repo.store.brokerUrl, pwd.trim())
                            }, icon = "🔑", small = true, modifier = Modifier.weight(1f))
                            CuteButton("保存到本机", {
                                repo.setAdminPwd(pwd)
                                repo.toasts.tryEmit(if (pwd.isBlank()) "已清空管理口令：后台看不到这个空间" else "管理口令已保存，这个空间已登记到后台")
                            }, icon = "💾", gradient = false, small = true, modifier = Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (pwd.isBlank()) "⚠️ 还没设置管理口令：后台看不到这个空间"
                            else "空间编号 ${repo.spaceNo} · 用同一个口令在网页 admin.html 也能看到",
                            color = c.sub, fontSize = 10.sp
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                GlassCard(Modifier.fillMaxWidth(), padding = 14.dp) {
                    Column {
                        SectionTitle("已登记的空间", "📋", trailing = {
                            Text(if (spaces.isEmpty()) "" else "${spaces.size} 个", color = c.sub, fontSize = 11.sp)
                        })
                        Spacer(Modifier.height(8.dp))
                        when {
                            !connected -> Text("正在连接节点…", color = c.sub, fontSize = 12.sp)
                            spaces.isEmpty() -> Text(
                                if (regFail > 0) "没找到能解开的登记表（有 $regFail 条解不开：口令不对？）" else "还没有空间用这个口令登记过",
                                color = c.sub, fontSize = 12.sp
                            )
                            else -> spaces.values.sortedByDescending { it.regAt }.forEach { s ->
                                val st = states[s.spaceId]
                                val photosCount = st?.photos?.count { !it.deleted } ?: s.stats.photos
                                val msgs = st?.messages?.size ?: s.stats.msgs
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                        .background(if (selected == s.spaceId) c.primary.copy(alpha = 0.16f) else Color.Transparent)
                                        .clickable { client.select(s.spaceId) }
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(s.spaceNo.ifEmpty { "—" }, color = c.primary, fontSize = 15.sp, fontWeight = FontWeight.Black)
                                            Spacer(Modifier.width(8.dp))
                                            Text(s.name.ifBlank { "我们的星河小屋" }, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        }
                                        Text(
                                            "成员：" + s.members.joinToString("、") { it.nick.ifBlank { "TA" } } +
                                                " · 照片 $photosCount · 留言 $msgs · 登记 " + Dates.yearMonthDay(s.regAt),
                                            color = c.sub, fontSize = 10.sp, modifier = Modifier.padding(top = 2.dp)
                                        )
                                    }
                                    Text("查看", color = c.primary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                val sid = selected
                val info = sid?.let { spaces[it] }
                if (sid != null && info != null) {
                    val st = states[sid]
                    Spacer(Modifier.height(12.dp))
                    GlassCard(Modifier.fillMaxWidth(), padding = 14.dp) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("📦 " + info.name.ifBlank { "我们的星河小屋" }, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                                PillTag(info.spaceNo, c.primary)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text("空间 ID：${info.spaceId}", color = c.sub, fontSize = 10.sp)
                            Text(
                                "成员：" + info.members.joinToString(" · ") { it.nick.ifBlank { "TA" } },
                                color = c.sub, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp)
                            )
                            if (st == null) {
                                Spacer(Modifier.height(8.dp))
                                Text("正在读取这个空间的数据…（如果一直读不到，说明两端都没有打开过）", color = c.sub, fontSize = 11.sp)
                            } else {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "照片 ${st.photos.count { !it.deleted }} · 留言 ${st.messages.size} · 纪念日 ${st.anniversaries.count { !it.deleted }}" +
                                        " · 足迹 ${st.places.count { !it.deleted }} · 时间轴 ${st.events.count { !it.deleted }}",
                                    color = c.sub, fontSize = 11.sp
                                )
                                val nick = HashMap<String, String>()
                                info.members.forEach { nick[it.id] = it.nick.ifBlank { "TA" } }
                                st.profiles.forEach { (uid, p) -> if (p.nickname.isNotBlank()) nick[uid] = p.nickname }

                                // 照片
                                val shownPhotos = st.photos.filter { !it.deleted }.sortedByDescending { it.ts }
                                if (shownPhotos.isNotEmpty()) {
                                    Spacer(Modifier.height(10.dp))
                                    Text("📸 照片（${shownPhotos.size}）", color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(6.dp))
                                    AdminPhotoGrid(sid, shownPhotos.map { it.id }, photos)
                                    Text("照片本体不在服务器上：需要空间里有一台设备在线，后台向它要一份才能看到。", color = c.sub, fontSize = 10.sp, modifier = Modifier.padding(top = 6.dp))
                                }

                                // 留言
                                Spacer(Modifier.height(10.dp))
                                Text("💬 留言（${st.messages.size}）", color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                if (st.messages.isEmpty()) Text("还没有留言", color = c.sub, fontSize = 11.sp)
                                else st.messages.sortedBy { it.ts }.takeLast(40).forEach { m ->
                                    Text(
                                        (nick[m.from] ?: "TA") + "：" + when (m.type) {
                                            "photo" -> "[照片]"
                                            "poke" -> "💗 想你一下"
                                            "checkin" -> "✅ 签到"
                                            else -> m.text
                                        } + "  " + Dates.dateTimeShort(m.ts),
                                        color = c.sub, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp)
                                    )
                                }

                                // 位置
                                val locs = st.locations.filter { it.value.mode != "off" && it.value.point != null }
                                if (locs.isNotEmpty()) {
                                    Spacer(Modifier.height(10.dp))
                                    Text("📍 位置", color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    locs.forEach { (uid, l) ->
                                        val p = l.point ?: return@forEach
                                        Text(
                                            (nick[uid] ?: uid.take(6)) + "：" + p.city.ifBlank { "未知城市" } + " · %.5f, %.5f".format(p.lat, p.lon),
                                            color = c.sub, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp)
                                        )
                                    }
                                }

                                // 纪念日 / 时间轴
                                val annivs = st.anniversaries.filter { !it.deleted }
                                val events = st.events.filter { !it.deleted }
                                if (annivs.isNotEmpty() || events.isNotEmpty()) {
                                    Spacer(Modifier.height(10.dp))
                                    Text("🎂 纪念日 / 🕰️ 时间轴", color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    annivs.forEach { a ->
                                        Text("🎂 ${a.title} · ${a.date}" + if (a.yearly) " · 每年" else "", color = c.sub, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp))
                                    }
                                    events.sortedBy { it.ts }.forEach { e ->
                                        Text("🕰️ ${e.title} · ${Dates.dateTimeShort(e.ts)}", color = c.sub, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminPhotoGrid(sid: String, photoIds: List<String>, photos: Map<String, File>) {
    val c = LocalCute.current
    val rows = photoIds.chunked(3)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { id ->
                    val f = photos["$sid|$id"]
                    Box(
                        Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp))
                            .background(c.primary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (f != null) {
                            AsyncImage(model = f, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        } else {
                            Text("待拉取", color = c.sub, fontSize = 9.sp)
                        }
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
