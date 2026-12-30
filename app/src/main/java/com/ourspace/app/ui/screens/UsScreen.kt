package com.ourspace.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import coil.compose.AsyncImage
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.ourspace.app.BuildConfig
import com.ourspace.app.core.Crypto
import com.ourspace.app.core.Dates
import com.ourspace.app.data.ConnState
import com.ourspace.app.data.LocalStore
import com.ourspace.app.data.SpaceRepository
import com.ourspace.app.ui.components.AvatarView
import com.ourspace.app.ui.components.CuteBackground
import com.ourspace.app.ui.components.CuteButton
import com.ourspace.app.ui.components.CuteDatePickerDialog
import com.ourspace.app.ui.components.CuteDialog
import com.ourspace.app.ui.components.CuteTextField
import com.ourspace.app.ui.components.GlassCard
import com.ourspace.app.ui.components.PillTag
import com.ourspace.app.ui.components.SectionTitle
import com.ourspace.app.ui.components.Stickers
import com.ourspace.app.ui.components.Statuses
import com.ourspace.app.ui.components.relativeTime
import com.ourspace.app.ui.theme.AccentPresets
import com.ourspace.app.ui.theme.AllPalettes
import com.ourspace.app.ui.theme.LocalCute
import com.ourspace.app.ui.theme.parseHexColor
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun UsScreen(repo: SpaceRepository, onOpenChat: () -> Unit, onOpenInvite: () -> Unit, onOpenJoin: () -> Unit = {}) {
    val c = LocalCute.current
    val ctx = LocalContext.current
    val state by repo.state.collectAsState()
    val conn by repo.connState.collectAsState()
    val connError by repo.connError.collectAsState()
    val partnerOnline by repo.partnerOnline.collectAsState()
    val myId = repo.myId
    val partnerId = repo.partnerIdFlow.collectAsState().value
    val me = state.profiles[myId] ?: repo.myProfile()
    val partner = state.profiles[partnerId] ?: repo.partnerProfile()

    var themeId by remember { mutableStateOf(repo.store.themeId) }
    var accent by remember { mutableStateOf(repo.store.accentHex) }
    var reduceMotion by remember { mutableStateOf(repo.store.reduceMotion) }
    var broker by remember { mutableStateOf(repo.store.brokerUrl) }
    var customBroker by remember { mutableStateOf("") }

    var editMe by remember { mutableStateOf(false) }
    var editSpaceName by remember { mutableStateOf(false) }
    var spaceNameTmp by remember { mutableStateOf("") }
    var dateField by remember { mutableStateOf<String?>(null) }
    var showUnbind1 by remember { mutableStateOf(false) }
    var showUnbind2 by remember { mutableStateOf(false) }
    var showCoverPicker by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showBrokerDialog by remember { mutableStateOf(false) }
    var brokerTmp by remember { mutableStateOf("") }
    var previewPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var showCloud by remember { mutableStateOf(false) }
    var showWidgetCenter by remember { mutableStateOf(false) }
    var showAdmin by remember { mutableStateOf(false) }
    val uiTick by repo.uiTick.collectAsState()

    val bgPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            repo.scope.launch {
                try {
                    val f = File(repo.app.filesDir, "home_bg.jpg")
                    repo.app.contentResolver.openInputStream(uri)?.use { ins -> f.outputStream().use { ins.copyTo(it) } }
                    repo.store.homeBgUri = f.absolutePath
                    repo.touchUi()
                    repo.toasts.tryEmit("首页背景已更换 ✨")
                } catch (e: Exception) {
                    repo.toasts.tryEmit("背景设置失败")
                }
            }
        }
    }
    val bgmPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) {}
            repo.store.bgmUri = uri.toString()
            repo.store.bgmName = uri.lastPathSegment?.take(24) ?: "本地音乐"
        }
    }

    CuteBackground {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 110.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("我们", color = c.text, fontSize = 21.sp, fontWeight = FontWeight.Black)
                    Text("两个人的小空间 🏠", color = c.sub, fontSize = 12.sp)
                }
                Text("💌", fontSize = 24.sp, modifier = Modifier.clip(CircleShape).clickable { onOpenChat() }.padding(6.dp))
                Text("ℹ️", fontSize = 20.sp, modifier = Modifier.clip(CircleShape).clickable { showAbout = true }.padding(6.dp))
            }

            // ---- 空间信息 ----
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth(), padding = 18.dp) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text(state.meta.spaceName.ifBlank { "我们的星河小屋" }, color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Black)
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            AvatarView(repo, me.avatar, 56.dp)
                            Text(me.nickname.ifEmpty { "我" }, color = c.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                        }
                        Text("  💞  ", fontSize = 18.sp)
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (partner != null) AvatarView(repo, partner.avatar, 56.dp, ring = c.secondary)
                            else Box(Modifier.size(56.dp).clip(CircleShape).background(c.bgMid), contentAlignment = Alignment.Center) { Text("?", color = c.sub, fontSize = 20.sp) }
                            Text(partner?.nickname ?: "等待加入", color = c.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillTag("绑定人数 ${if (partner != null) "2 / 2" else "1 / 2"}", c.primary)
                        PillTag("权限：仅限双方", c.secondary)
                        PillTag(if (partner != null) "邀请已关闭" else "等待 TA 加入", c.accent)
                    }
                    if (repo.spaceNo.isNotEmpty()) {
                        Text("空间编号 ${repo.spaceNo}", color = c.primary, fontSize = 13.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(top = 8.dp))
                    }
                    if (partner != null && repo.store.boundAt > 0) {
                        Text("绑定于 ${Dates.yearMonthDay(repo.store.boundAt)}", color = c.sub, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                    if (partner == null) {
                        Spacer(Modifier.height(10.dp))
                        CuteButton("查看邀请码 / 分享给 TA", onOpenInvite, icon = "🔑", small = true)
                    }
                }
            }

            // ---- 我的资料 ----
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("我的资料", "🌷", modifier = Modifier.weight(1f))
                        CuteButton("编辑", { editMe = true }, icon = "✏️", gradient = false, small = true)
                    }
                    Spacer(Modifier.height(10.dp))
                    ProfileRow(repo, me.avatar, me.nickname, Statuses.of(me.status).first + " " + (me.statusText.ifEmpty { Statuses.of(me.status).second }), me.signature)
                    Spacer(Modifier.height(6.dp))
                    Text("生日：${me.birthday.ifEmpty { "未设置" }} · 城市：${me.city.ifEmpty { repo.store.cachedCity.ifEmpty { "未设置" } }} · 时区：${Dates.offsetLabel(java.util.TimeZone.getDefault().id)}", color = c.sub, fontSize = 11.sp)
                }
            }

            // ---- TA 的资料 ----
            if (partner != null) {
                Spacer(Modifier.height(12.dp))
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SectionTitle("TA 的资料", "🐾", modifier = Modifier.weight(1f))
                            PillTag(if (partnerOnline) "在线" else "离线 · ${relativeTime(repo.partnerPresence.value?.ts ?: 0L)}", if (partnerOnline) Color(0xFF4ED49A) else c.sub)
                        }
                        Spacer(Modifier.height(10.dp))
                        ProfileRow(repo, partner.avatar, partner.nickname, Statuses.of(repo.partnerPresence.value?.takeIf { partnerOnline }?.status ?: partner.status).let { it.first + " " + it.second }, partner.signature)
                        Spacer(Modifier.height(6.dp))
                        Text("城市：${partner.city.ifEmpty { "未设置" }} · 时区：${partner.tz.let { if (it.isEmpty()) "未知" else "${it} (${Dates.offsetLabel(it)})" }}", color = c.sub, fontSize = 11.sp)
                    }
                }
            }

            // ---- 空间设置 ----
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    SectionTitle("空间设置", "🛠️")
                    Spacer(Modifier.height(8.dp))
                    SettingRow("🏷️", "空间名称", state.meta.spaceName, onClick = {
                        spaceNameTmp = state.meta.spaceName
                        editSpaceName = true
                    })
                    SettingRow("💞", "在一起的日子", state.meta.togetherSince.ifEmpty { "未设置" }, onClick = { dateField = "since" })
                    SettingRow("💌", "相识的日子", state.meta.metSince.ifEmpty { "未设置" }, onClick = { dateField = "met" })
                    SettingRow("✈️", "下次见面", state.meta.nextMeet.ifEmpty { "未设置" }, onClick = { dateField = "meet" })
                    SettingRow("🖼️", "首页封面照片", state.photos.firstOrNull { it.id == state.meta.coverPhotoId }?.title?.ifEmpty { "已设置" } ?: "未设置", onClick = { showCoverPicker = true })
                    SettingRow("🎵", "首页背景音乐", repo.store.bgmName.ifEmpty { "未设置" }, onClick = { bgmPicker.launch(arrayOf("audio/*")) })
                    if (repo.store.bgmUri.isNotEmpty()) {
                        Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CuteButton("试听", {
                                try {
                                    previewPlayer?.release()
                                    val mp = MediaPlayer().apply {
                                        setDataSource(ctx, Uri.parse(repo.store.bgmUri))
                                        isLooping = true
                                        prepare()
                                        start()
                                    }
                                    previewPlayer = mp
                                } catch (e: Exception) {
                                    Toast.makeText(ctx, "无法播放这个音频", Toast.LENGTH_SHORT).show()
                                }
                            }, icon = "▶️", gradient = false, small = true)
                            CuteButton("停止", { previewPlayer?.stop(); previewPlayer?.release(); previewPlayer = null }, icon = "⏹️", gradient = false, small = true)
                            CuteButton("清除", { previewPlayer?.release(); previewPlayer = null; repo.store.bgmUri = ""; repo.store.bgmName = ""; repo.toasts.tryEmit("背景音乐已清除") }, gradient = false, small = true)
                        }
                    }
                }
            }

            // ---- 外观 ----
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    SectionTitle("外观与主题", "🎨")
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AllPalettes.take(3).forEach { p ->
                            val sel = themeId == p.id
                            Box(
                                Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                                    .background(if (sel) c.primary.copy(alpha = 0.2f) else c.bgMid.copy(alpha = 0.65f))
                                    .then(if (sel) Modifier.border(2.dp, c.primary, RoundedCornerShape(18.dp)) else Modifier)
                                    .clickable { themeId = p.id; repo.store.themeId = p.id; repo.touchUi() }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(p.emoji, fontSize = 18.sp)
                                    Text(p.name, color = if (sel) c.primaryDeep else c.text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AllPalettes.drop(3).forEach { p ->
                            val sel = themeId == p.id
                            Box(
                                Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                                    .background(if (sel) c.primary.copy(alpha = 0.2f) else c.bgMid.copy(alpha = 0.65f))
                                    .then(if (sel) Modifier.border(2.dp, c.primary, RoundedCornerShape(18.dp)) else Modifier)
                                    .clickable { themeId = p.id; repo.store.themeId = p.id; repo.touchUi() }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(p.emoji, fontSize = 18.sp)
                                    Text(p.name, color = if (sel) c.primaryDeep else c.text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        Spacer(Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("自定义主题色", color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        (listOf("" to "默认") + AccentPresets.map { it.first to "" }).forEach { (hex, _) ->
                            val color = parseHexColor(hex) ?: c.bgMid
                            val sel = accent == hex
                            Box(
                                Modifier.size(30.dp).clip(CircleShape)
                                    .background(color)
                                    .then(if (sel) Modifier.border(2.5.dp, c.text, CircleShape) else Modifier)
                                    .clickable { accent = hex; repo.store.accentHex = hex; repo.touchUi() },
                                contentAlignment = Alignment.Center
                            ) { if (hex.isEmpty()) Text("✦", color = c.sub, fontSize = 12.sp) }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("减少动态效果", color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("关闭星星闪烁等动画，更省电", color = c.sub, fontSize = 11.sp)
                        }
                        Switch(
                            checked = reduceMotion, onCheckedChange = { reduceMotion = it; repo.store.reduceMotion = it; repo.touchUi() },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.primary)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("首页背景图", color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text(if (repo.store.homeBgUri.isNotEmpty()) "已设置自定义背景" else "默认渐变星空背景", color = c.sub, fontSize = 11.sp)
                        }
                        CuteButton("选择", { bgPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, gradient = false, small = true)
                        Spacer(Modifier.width(6.dp))
                        CuteButton("恢复默认", {
                            repo.store.homeBgUri = ""
                            File(repo.app.filesDir, "home_bg.jpg").delete()
                            repo.touchUi()
                            repo.toasts.tryEmit("已恢复默认背景")
                        }, gradient = false, small = true)
                    }
                }
            }

            // ---- 同步与网络 ----
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("同步与网络", "📡", modifier = Modifier.weight(1f))
                        val (txt, col) = when (conn) {
                            ConnState.ONLINE -> "已连接" to Color(0xFF4ED49A)
                            ConnState.CONNECTING -> "连接中…" to c.accent
                            ConnState.DISCONNECTED -> "未连接" to c.sub
                        }
                        PillTag(txt, col)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "两台手机通过免费的公共 MQTT 节点中转消息，所有内容（状态、留言、照片、位置、观影进度）都会用你们空间的密钥做 AES-256-GCM 端到端加密，" +
                            "节点只能看到密文。换用备用节点需要两台手机设置成同一个地址。\n注意：App 被系统杀掉后同步会暂停，重新打开会自动恢复并补齐离线期间的数据。",
                        color = c.sub, fontSize = 11.sp, lineHeight = 17.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("当前节点：${broker}", color = c.text, fontSize = 12.sp)
                    if (connError.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text("最近一次连接异常：$connError（正在自动重连；一直失败可以换备用节点）", color = Color(0xFFE0A03C), fontSize = 11.sp, lineHeight = 16.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CuteButton("连通性测试", { repo.testBrokerConnection() }, icon = "📶", gradient = false, small = true)
                        CuteButton("更换节点", { brokerTmp = broker; showBrokerDialog = true }, icon = "🌐", gradient = false, small = true)
                        CuteButton("重新连接", { repo.scope.launch { repo.sync.configure() } }, icon = "🔁", gradient = false, small = true)
                    }
                }
            }

            // ---- 数据 ----
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    SectionTitle("数据与隐私", "🔐")
                    Spacer(Modifier.height(6.dp))
                    Text("所有数据只保存在你们两个人的手机和加密的同步通道里。可以随时把共同的回忆导出成压缩包（包含照片原图和数据）。", color = c.sub, fontSize = 11.sp, lineHeight = 17.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CuteButton("导出数据", {
                            repo.scope.launch {
                                val f = repo.exportZip()
                                if (f == null) {
                                    repo.toasts.tryEmit("导出失败")
                                } else {
                                    try {
                                        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
                                        val i = Intent(Intent.ACTION_SEND).apply {
                                            type = "application/zip"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        ctx.startActivity(Intent.createChooser(i, "保存或发送导出数据"))
                                    } catch (e: Exception) {
                                        repo.toasts.tryEmit("无法打开分享面板：${e.message}")
                                    }
                                }
                            }
                        }, icon = "📦", gradient = false, small = true)
                        CuteButton("我们的悄悄话", onOpenChat, icon = "💌", gradient = false, small = true)
                    }
                }
            }

            // ---- 云备份与更新 ----
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("云备份与更新", "☁️", modifier = Modifier.weight(1f))
                        val configured = repo.store.ghRepo.isNotBlank() && repo.store.ghToken.isNotBlank()
                        PillTag(
                            when {
                                !configured -> "未配置"
                                repo.store.ghAutoBackup -> "自动备份中"
                                else -> "手动备份"
                            },
                            if (configured) Color(0xFF4ED49A) else c.sub
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "把加密后的空间数据备份到你的 GitHub 仓库（重装/换机可找回），并支持 App 内检查更新、下载安装新版本（覆盖安装不影响数据）。",
                        color = c.sub, fontSize = 11.sp, lineHeight = 17.sp
                    )
                    val last = repo.store.ghLastBackupAt
                    if (last > 0) {
                        Spacer(Modifier.height(4.dp))
                        Text("上次备份：${Dates.dateTimeShort(last)}", color = c.sub, fontSize = 11.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CuteButton(if (repo.store.ghRepo.isBlank()) "配置云备份 / 更新" else "打开云备份与更新", { showCloud = true }, icon = "☁️", gradient = false, small = true, modifier = Modifier.weight(1f))
                        CuteButton("🆕 检查新版本", {
                            repo.toasts.tryEmit("正在检查更新…")
                            repo.autoCheckUpdate(force = true)
                        }, icon = "🆕", small = true, modifier = Modifier.weight(1f))
                    }
                    Text("当前版本 v${BuildConfig.VERSION_NAME}", color = c.sub, fontSize = 10.sp, modifier = Modifier.padding(top = 6.dp))
                    val crashText = remember(uiTick) { repo.crashLog() }
                    if (crashText.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("🐞 上次崩溃日志", color = c.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(
                            crashText, color = c.sub, fontSize = 9.sp, lineHeight = 13.sp,
                            maxLines = 5, overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CuteButton("复制日志", {
                                runCatching {
                                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("OurSpaceCrash", crashText))
                                }
                                repo.toasts.tryEmit("已复制崩溃日志")
                            }, gradient = false, small = true)
                            CuteButton("清除", { repo.clearCrashLog(); repo.touchUi() }, gradient = false, small = true)
                        }
                    }
                }
            }

            // ---- 桌面小组件（Widget Center）----
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    SectionTitle("桌面小组件", "🧩")
                    Text(
                        "把 OurSpace 放到手机桌面：纪念日天数、下次见面倒计时、双方电量、异地距离、天气、以及摸头 / 爱心 / 抱抱 / 想你了这些轻互动。",
                        color = c.sub, fontSize = 11.sp, lineHeight = 17.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    CuteButton("打开小组件中心（预览 / 添加到桌面）", { showWidgetCenter = true }, icon = "🧩", gradient = false, small = true)
                }
            }

            // ---- 账号（OS-XXXXXX）：换手机 / 清缓存 / 电脑网页登录都靠它 ----
            Spacer(Modifier.height(12.dp))
            AccountCard(repo, onUpgrade = {
                repo.store.acctUpgradeSkipped = false
                repo.touchUi()
            })

            // ---- 管理后台 ----
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    SectionTitle("管理后台", "🛠", trailing = {
                        if (repo.store.adminPwd.isNotBlank()) PillTag("已登记", Color(0xFF4ED49A))
                    })
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "这个空间的编号是 ${repo.spaceNo.ifEmpty { "—" }}。设置一个「管理口令」后，空间会带着编号登记到后台（空间密钥用管理口令加密），" +
                            "用同一个口令就能看到这个空间里的留言、照片、位置等数据。清空口令即退回只有你们俩能看。",
                        color = c.sub, fontSize = 11.sp, lineHeight = 17.sp
                    )
                    var pwdTmp by remember { mutableStateOf(repo.store.adminPwd) }
                    Spacer(Modifier.height(8.dp))
                    CuteTextField(pwdTmp, { pwdTmp = it }, placeholder = "管理口令（后台和本机都填这个）", label = "管理口令")
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CuteButton("保存口令", {
                            repo.setAdminPwd(pwdTmp)
                            repo.toasts.tryEmit(if (pwdTmp.isBlank()) "已清空管理口令：后台看不到这个空间" else "管理口令已保存，空间已登记到后台")
                        }, icon = "💾", small = true, modifier = Modifier.weight(1f))
                        CuteButton("打开管理后台", { showAdmin = true }, icon = "🛠", gradient = false, small = true, modifier = Modifier.weight(1f))
                    }
                }
            }

            // ---- 情侣绑定 / 退出空间 ----
            if (partner != null) {
                Spacer(Modifier.height(12.dp))
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        SectionTitle("解除绑定", "⚠️")
                        Spacer(Modifier.height(6.dp))
                        Text("解除后双方立即停止位置共享、关闭双人影院房间、撤销彼此的空间访问权限，并清除本机空间数据。想换到 TA 的空间：先解除绑定，再用 TA 的邀请码加入。", color = c.sub, fontSize = 11.sp, lineHeight = 17.sp)
                        Spacer(Modifier.height(8.dp))
                        CuteButton("解除绑定", { showUnbind1 = true }, icon = "💔", gradient = false, small = true)
                    }
                }
            } else {
                Spacer(Modifier.height(12.dp))
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        SectionTitle("情侣绑定 · 还没和 TA 连上", "💌")
                        Spacer(Modifier.height(6.dp))
                        Text("现在这个空间只有你自己。\n① 把邀请码发给 TA，让 TA 加入你；\n② 或者你退出当前空间，用 TA 的邀请码加入 TA 的空间。", color = c.sub, fontSize = 11.sp, lineHeight = 17.sp)
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CuteButton("邀请 TA 加入", { onOpenInvite() }, icon = "🎟️", small = true, modifier = Modifier.weight(1f))
                            CuteButton("用 TA 的邀请码加入", { onOpenJoin() }, icon = "🔑", gradient = false, small = true, modifier = Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(10.dp))
                        CuteButton("退出当前空间（换绑 / 重新开始）", { showUnbind1 = true }, icon = "🚪", gradient = false, small = true, modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Text("OurSpace v${BuildConfig.VERSION_NAME} · 仅用于两个人的小空间", color = c.sub, fontSize = 10.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            Spacer(Modifier.height(10.dp))
        }
    }

    if (editMe) {
        ProfileEditDialog(repo, me, onDismiss = { editMe = false })
    }
    if (editSpaceName) {
        CuteDialog(
            title = "修改空间名称", emoji = "🏷️", confirmText = "保存", dismissText = "取消",
            onConfirm = {
                if (spaceNameTmp.isNotBlank()) repo.saveMeta { it.copy(spaceName = spaceNameTmp.trim()) }
                editSpaceName = false
            },
            onDismiss = { editSpaceName = false }
        ) { CuteTextField(value = spaceNameTmp, onValueChange = { spaceNameTmp = it.take(16) }, label = "空间名称") }
    }
    dateField?.let { f ->
        CuteDatePickerDialog(
            initial = when (f) { "since" -> state.meta.togetherSince; "met" -> state.meta.metSince; else -> state.meta.nextMeet },
            title = when (f) { "since" -> "在一起的日子"; "met" -> "相识的日子"; else -> "下次见面" },
            onPick = { picked ->
                repo.saveMeta { m ->
                    when (f) {
                        "since" -> m.copy(togetherSince = picked)
                        "met" -> m.copy(metSince = picked)
                        else -> m.copy(nextMeet = picked)
                    }
                }
                dateField = null
            },
            onDismiss = { dateField = null }
        )
    }
    if (showCoverPicker) {
        DialogPickerShell(onDismiss = { showCoverPicker = false }) {
            Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
                Text("选择首页封面照片", color = c.text, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                Spacer(Modifier.height(10.dp))
                if (state.photos.isEmpty()) Text("照片墙还是空的，先上传照片吧～", color = c.sub, fontSize = 12.sp)
                state.photos.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                        row.forEach { p ->
                            Box(Modifier.size(88.dp).clip(RoundedCornerShape(12.dp)).clickable {
                                repo.setCoverPhoto(p.id); showCoverPicker = false
                            }) { BlobImage(repo, p.id, Modifier.fillMaxSize()) }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                CuteButton("移除封面（用默认渐变）", {
                    repo.saveMeta { it.copy(coverPhotoId = "") }; showCoverPicker = false
                }, gradient = false, small = true)
            }
        }
    }
    if (showBrokerDialog) {
        CuteDialog(
            title = "更换同步节点", emoji = "🌐",
            text = "两台手机必须使用同一个节点才能互通。可以从下面选，或填自定义 wss:// 地址。",
            confirmText = "保存并重连", dismissText = "取消",
            onConfirm = {
                val target = brokerTmp.trim()
                if (target.startsWith("wss://")) {
                    repo.store.brokerUrl = target
                    broker = target
                    repo.scope.launch { repo.sync.configure(); repo.toasts.tryEmit("已切换节点并重新连接") }
                } else Toast.makeText(ctx, "地址需要以 wss:// 开头", Toast.LENGTH_SHORT).show()
                showBrokerDialog = false
            },
            onDismiss = { showBrokerDialog = false }
        ) {
            Column {
                LocalStore.BROKER_OPTIONS.forEach { (url, label) ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp))
                            .background(if (brokerTmp == url) c.primary.copy(alpha = 0.18f) else c.bgMid.copy(alpha = 0.6f))
                            .clickable { brokerTmp = url }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) { Text("$label\n$url", color = c.text, fontSize = 12.sp) }
                }
                Spacer(Modifier.height(6.dp))
                CuteTextField(value = brokerTmp, onValueChange = { brokerTmp = it.trim() }, label = "节点地址 wss://…")
            }
        }
    }
    if (showAbout) {
        CuteDialog(
            title = "关于 OurSpace", emoji = "💞",
            text = "版本 v${BuildConfig.VERSION_NAME}\n\n" +
                "· 绑定：邀请码一次性、24 小时有效，必须在对方手机上点「同意」；一个空间最多两个人。\n" +
                "· 同步：公共 MQTT 节点中转 + 端到端加密；App 退到后台或被系统杀掉时同步会暂停（没有常驻推送服务器，这是零成本方案的取舍）。\n" +
                "· 影院：支持 MP4 / WebM / m3u8 直链与本地视频同步；B 站受平台限制不支持内嵌同步，仅提供辅助说明。\n" +
                "· 地图：OpenStreetMap 瓦片；天气：Open-Meteo；地理编码：BigDataCloud。离线时显示缓存并标注时间。\n" +
                "· 位置：只有你主动选择「精确位置 / 仅城市」并授权后才会共享，可随时暂停，过期自动失效。\n" +
                "· 数据：仅保存在两台手机本地 + 加密通道，不经过任何我们的服务器。",
            confirmText = "知道啦", dismissText = null, onConfirm = { showAbout = false }, onDismiss = { showAbout = false }
        )
    }
    if (showCloud) {
        CloudPanelDialog(repo) { showCloud = false; repo.touchUi() }
    }
    if (showWidgetCenter) {
        WidgetCenterScreen(repo) { showWidgetCenter = false; repo.touchUi() }
    }
    if (showAdmin) {
        AdminConsoleDialog(repo) { showAdmin = false; repo.touchUi() }
    }
    if (showUnbind1) {
        CuteDialog(
            title = if (partner != null) "解除绑定？" else "退出当前空间？", emoji = if (partner != null) "💔" else "🚪",
            text = if (partner != null) {
                "解除绑定后：\n· 双方立即停止位置共享\n· 双人影院房间会被关闭\n· 彼此无法再访问共同空间数据\n· 本机的照片、留言等空间数据会被清除\n· 重新绑定需要重新生成邀请码"
            } else {
                "退出后：\n· 这个只有你自己的空间会被解散\n· 本机的照片、留言、纪念日等会清除（可先「导出数据」备份）\n· 之后就能用 TA 的邀请码加入 TA 的空间，或重新建一个"
            },
            confirmText = "我了解，继续", dismissText = "再想想",
            onConfirm = { showUnbind1 = false; showUnbind2 = true },
            onDismiss = { showUnbind1 = false }
        )
    }
    if (showUnbind2) {
        CuteDialog(
            title = "最后确认一次", emoji = "🥺",
            text = if (partner != null) "确定要解除和 TA 的绑定吗？建议先点「导出数据」保存共同回忆。" else "确定退出当前空间吗？退出后可以立即去加入 TA 的空间。",
            confirmText = if (partner != null) "确认解除" else "确认退出", dismissText = "不要",
            onConfirm = {
                showUnbind2 = false
                repo.leaveSpace()
            },
            onDismiss = { showUnbind2 = false }
        )
    }
}

@Composable
private fun ProfileRow(repo: SpaceRepository, avatar: String, nickname: String, status: String, signature: String) {
    val c = LocalCute.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        AvatarView(repo, avatar, 46.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(nickname.ifEmpty { "未命名" }, color = c.text, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
            Text(status, color = c.sub, fontSize = 12.sp)
            if (signature.isNotEmpty()) Text(signature, color = c.sub, fontSize = 11.sp)
        }
    }
}

@Composable
private fun SettingRow(emoji: String, label: String, value: String, onClick: () -> Unit) {
    val c = LocalCute.current
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(emoji, fontSize = 17.sp)
        Spacer(Modifier.width(8.dp))
        Text(label, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(value.ifEmpty { "未设置" }, color = c.sub, fontSize = 12.sp)
        Text(" ›", color = c.sub, fontSize = 16.sp)
    }
}

@Composable
private fun DialogPickerShell(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        GlassCard(Modifier.fillMaxWidth(), padding = 4.dp) { content() }
    }
}

@Composable
private fun ProfileEditDialog(repo: SpaceRepository, me: com.ourspace.app.data.Profile, onDismiss: () -> Unit) {
    val c = LocalCute.current
    var nickname by remember { mutableStateOf(me.nickname) }
    var signature by remember { mutableStateOf(me.signature) }
    var birthday by remember { mutableStateOf(me.birthday) }
    var city by remember { mutableStateOf(me.city) }
    var avatar by remember { mutableStateOf(me.avatar) }
    var status by remember { mutableStateOf(me.status) }
    var statusText by remember { mutableStateOf(me.statusText) }
    var pickBirthday by remember { mutableStateOf(false) }
    var pickColor by remember { mutableStateOf(me.favColor) }
    val colors = listOf("#FF9EBB", "#FFC46B", "#7ED6A5", "#6EC5F0", "#A78BFA", "#F27FA5")
    var pendingPhoto by remember { mutableStateOf<android.net.Uri?>(null) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) pendingPhoto = uri
    }

    CuteDialog(
        title = "编辑我的资料", emoji = "🌷", confirmText = "保存", dismissText = "取消",
        onConfirm = {
            if (nickname.isBlank()) return@CuteDialog
            val save = { av: String ->
                repo.updateMyProfile {
                    it.copy(nickname = nickname.trim(), signature = signature.trim(), birthday = birthday, city = city.trim(),
                        avatar = av, status = status, statusText = statusText.trim(), favColor = pickColor)
                }
            }
            val uri = pendingPhoto
            if (uri != null) {
                // 选了一张相册照片：先压缩保存 + 立刻发给 TA，再保存其它资料
                repo.setAvatarPhoto(uri) { newAvatar -> save(newAvatar) }
            } else {
                save(avatar)
            }
            onDismiss()
        },
        onDismiss = onDismiss
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (pendingPhoto != null) {
                    Box(Modifier.size(48.dp).clip(CircleShape).border(2.5.dp, c.primary, CircleShape)) {
                        AsyncImage(
                            model = pendingPhoto, contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(48.dp).clip(CircleShape)
                        )
                    }
                } else {
                    AvatarView(repo, avatar, size = 48.dp, ring = c.primary)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("我的头像", color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (pendingPhoto != null) "已选好相册照片，保存后会立刻同步给 TA ✨" else "可以选下面小动物，也可以用自己相册里的照片",
                        color = if (pendingPhoto != null) c.primaryDeep else c.sub, fontSize = 11.sp
                    )
                }
                CuteButton("📷 相册照片", {
                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }, gradient = false, small = true)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Stickers.keys.forEach { key ->
                    Box(Modifier.size(if (avatar == key) 38.dp else 32.dp).clip(CircleShape)
                        .then(if (avatar == key) Modifier.border(2.dp, c.primary, CircleShape) else Modifier)
                        .clickable { avatar = key }) {
                        AvatarView(repo, key, size = if (avatar == key) 38.dp else 32.dp, ring = if (avatar == key) c.primary else Color.Transparent)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            CuteTextField(value = nickname, onValueChange = { nickname = it.take(12) }, label = "昵称")
            Spacer(Modifier.height(6.dp))
            CuteTextField(value = signature, onValueChange = { signature = it.take(30) }, label = "个性签名")
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CuteButton("🎂 ${birthday.ifEmpty { "设置生日" }}", { pickBirthday = true }, gradient = false, small = true)
                Spacer(Modifier.width(8.dp))
                CuteTextField(value = city, onValueChange = { city = it.take(12) }, label = "所在城市", modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            Text("当前状态", color = c.sub, fontSize = 11.sp)
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Statuses.list.take(5).forEach { (key, pair) ->
                    Box(Modifier.clip(RoundedCornerShape(50)).clickable { status = key }.padding(2.dp)) {
                        PillTag("${pair.first}${pair.second}", c.primary, filled = status == key)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Statuses.list.drop(5).forEach { (key, pair) ->
                    Box(Modifier.clip(RoundedCornerShape(50)).clickable { status = key }.padding(2.dp)) {
                        PillTag("${pair.first}${pair.second}", c.primary, filled = status == key)
                    }
                }
            }
            CuteTextField(value = statusText, onValueChange = { statusText = it.take(16) }, label = "自定义状态文字（选填）")
            Spacer(Modifier.height(6.dp))
            Text("喜欢的颜色", color = c.sub, fontSize = 11.sp)
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                colors.forEach { hex ->
                    Box(Modifier.size(24.dp).clip(CircleShape).background(parseHexColor(hex) ?: c.primary)
                        .then(if (pickColor == hex) Modifier.border(2.dp, c.text, CircleShape) else Modifier)
                        .clickable { pickColor = hex })
                }
            }
        }
    }
    if (pickBirthday) {
        CuteDatePickerDialog(initial = birthday, title = "我的生日", onPick = { birthday = it }, onDismiss = { pickBirthday = false })
    }
}
