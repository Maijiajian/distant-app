package com.ourspace.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.ourspace.app.R
import com.ourspace.app.core.Crypto
import com.ourspace.app.core.Dates
import com.ourspace.app.data.JoinUi
import com.ourspace.app.data.SpaceRepository
import com.ourspace.app.ui.components.AvatarView
import com.ourspace.app.ui.components.CuteBackground
import com.ourspace.app.ui.components.CuteButton
import com.ourspace.app.ui.components.CuteDatePickerDialog
import com.ourspace.app.ui.components.CuteTextField
import com.ourspace.app.ui.components.GlassCard
import com.ourspace.app.ui.components.HeartsOverlay
import com.ourspace.app.ui.components.PillTag
import com.ourspace.app.ui.components.ScreenHeader
import com.ourspace.app.ui.components.Stickers
import com.ourspace.app.ui.components.generateQrBitmap
import com.ourspace.app.ui.theme.LocalCute
import kotlinx.coroutines.delay

@Composable
fun WelcomeScreen(
    repo: SpaceRepository,
    infoMessage: String = "",
    onCreate: () -> Unit,
    onJoin: () -> Unit,
    onLogin: (() -> Unit)? = null
) {
    val c = LocalCute.current
    CuteBackground {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("💞", fontSize = 26.sp)
                Spacer(Modifier.width(8.dp))
                Text("OurSpace", color = c.text, fontSize = 32.sp, fontWeight = FontWeight.Black)
            }
            Text("只属于我们两个人的小星球", color = c.sub, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(10.dp))
            Image(
                painter = painterResource(R.drawable.img_welcome),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(32.dp))
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillTag("🔒 端到端加密", c.primary)
                PillTag("🔑 邀请码绑定", c.secondary)
                PillTag("☁️ 零服务器", c.accent)
            }
            if (infoMessage.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                GlassCard(padding = 12.dp) {
                    Text(infoMessage, color = c.text, fontSize = 13.sp, textAlign = TextAlign.Center)
                }
            }
            Spacer(Modifier.height(20.dp))
            CuteButton("创建我们的空间", onClick = onCreate, icon = "💗", modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            CuteButton("我有邀请码，加入 TA 的空间", onClick = onJoin, icon = "💌", gradient = false, modifier = Modifier.fillMaxWidth())
            if (onLogin != null) {
                Spacer(Modifier.height(12.dp))
                CuteButton("我有 OS- 账号，登录找回我的世界", onClick = onLogin, icon = "🪪", gradient = false, modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(16.dp))
            Text("不用手机号 / 账号是 OS- 加 6 位数字（可随时升级）", color = c.sub, fontSize = 12.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
fun CreateSpaceScreen(repo: SpaceRepository, onBack: () -> Unit, onCreated: () -> Unit) {
    val c = LocalCute.current
    var nickname by remember { mutableStateOf(repo.store.nickname) }
    var avatar by remember { mutableStateOf(repo.store.avatar) }
    var signature by remember { mutableStateOf(repo.store.signature) }
    var spaceName by remember { mutableStateOf("我们的星河小屋") }
    var togetherSince by remember { mutableStateOf(Dates.todayStr()) }
    var pickDate by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf("") }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            repo.setAvatarPhoto(uri) { newAvatar -> avatar = newAvatar }
        }
    }

    CuteBackground {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
            ScreenHeader(title = "创建我们的空间", subtitle = "先介绍一下自己吧 ✨", onBack = onBack)
            Column(Modifier.padding(horizontal = 20.dp)) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        Text("选择我的头像", color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Stickers.keys.forEach { key ->
                                val selected = avatar == key
                                Box(
                                    Modifier.size(if (selected) 44.dp else 38.dp)
                                        .clip(CircleShape)
                                        .then(if (selected) Modifier.border(2.5.dp, c.primary, CircleShape) else Modifier)
                                        .clickable { avatar = key; repo.store.avatar = key }
                                ) {
                                    AvatarView(repo, key, size = if (selected) 44.dp else 38.dp, ring = if (selected) c.primary else Color.Transparent)
                                }
                            }
                            Box(
                                Modifier.size(40.dp).clip(CircleShape).background(c.primary.copy(alpha = 0.12f))
                                    .clickable {
                                        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                    },
                                contentAlignment = Alignment.Center
                            ) { Text("📷", fontSize = 16.sp) }
                        }
                        if (avatar.startsWith("p:")) {
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                AvatarView(repo, avatar, size = 44.dp, ring = c.primary)
                                Spacer(Modifier.width(8.dp))
                                Text("已选择相册照片作为头像，TA 也能看到 ✨", color = c.primaryDeep, fontSize = 12.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                CuteTextField(value = nickname, onValueChange = { nickname = it.take(12) }, label = "我的昵称", placeholder = "TA 会看到这个名字哦")
                Spacer(Modifier.height(10.dp))
                CuteTextField(value = signature, onValueChange = { signature = it.take(30) }, label = "个性签名（选填）", placeholder = "比如：今天也很想你 🌙")
                Spacer(Modifier.height(12.dp))
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        CuteTextField(value = spaceName, onValueChange = { spaceName = it.take(16) }, label = "情侣空间名称", placeholder = "我们的星河小屋")
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                                .clickable { pickDate = "together" }
                                .padding(vertical = 12.dp, horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("💞", fontSize = 18.sp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("我们在一起的日子", color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text(togetherSince.ifEmpty { "点这里选择" }, color = c.sub, fontSize = 12.sp)
                            }
                            Text("改 ›", color = c.primaryDeep, fontSize = 13.sp)
                        }
                    }
                }
                if (error.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(error, color = Color(0xFFE05575), fontSize = 13.sp)
                }
                Spacer(Modifier.height(20.dp))
                CuteButton(
                    "创建并生成邀请码",
                    onClick = {
                        if (nickname.trim().isEmpty()) {
                            error = "先给自己起个可爱的昵称吧～"
                        } else {
                            repo.createSpace(
                                nickname = nickname.trim(), avatar = avatar, signature = signature.trim(),
                                spaceName = spaceName.ifBlank { "我们的星河小屋" }, togetherSince = togetherSince
                            )
                            onCreated()
                        }
                    },
                    icon = "🎀", modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "创建后会生成一个 24 小时有效的邀请码，发给 TA 输入就能加入你们的专属空间；绑定期间任何人都不能加入第三个人。",
                    color = c.sub, fontSize = 12.sp, lineHeight = 18.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
    if (pickDate == "together") {
        CuteDatePickerDialog(initial = togetherSince, title = "我们在一起的日子", onPick = { togetherSince = it }, onDismiss = { pickDate = null })
    }
}

@Composable
fun InviteScreen(repo: SpaceRepository, onEnterAnyway: () -> Unit, onJoinOther: () -> Unit = {}) {
    val c = LocalCute.current
    val tick by repo.inviteTick.collectAsState()
    val code = repo.store.inviteCode
    val expiresAt = repo.store.inviteExpiresAt
    var showQr by remember { mutableStateOf(false) }
    var regenerating by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val remainMs = (expiresAt - tick).coerceAtLeast(0)
    val remaining = remember(tick) {
        val h = remainMs / 3600_000
        val m = (remainMs % 3600_000) / 60_000
        val s = (remainMs % 60_000) / 1000
        "%02d:%02d:%02d".format(h, m, s)
    }
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        0.5f, 1f, infiniteRepeatable(tween(1200), RepeatMode.Reverse), label = "p"
    )

    CuteBackground {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(8.dp))
            Text("把邀请码发给 TA 吧", color = c.text, fontSize = 24.sp, fontWeight = FontWeight.Black,
                modifier = Modifier.padding(top = 10.dp))
            Text("TA 在 OurSpace 里输入邀请码并申请，你点「同意」后就绑定成功啦", color = c.sub, fontSize = 13.sp,
                modifier = Modifier.padding(top = 4.dp))

            Spacer(Modifier.height(16.dp))
            // 邀请码票券
            Box(
                Modifier.fillMaxWidth().shadow(10.dp, RoundedCornerShape(28.dp), ambientColor = c.primary.copy(alpha = 0.4f))
                    .clip(RoundedCornerShape(28.dp))
                    .background(Brush.linearGradient(listOf(c.primary.copy(alpha = 0.92f), c.secondary.copy(alpha = 0.92f))))
                    .padding(vertical = 26.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("专属邀请码 · 仅可使用一次", color = Color.White.copy(alpha = 0.9f), fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        code ?: "--------",
                        color = Color.White,
                        fontSize = 38.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 6.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.25f))
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text("⏳ 有效期剩余 $remaining", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CuteButton("复制", {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("invite", code ?: ""))
                    android.widget.Toast.makeText(ctx, "邀请码已复制 💗", android.widget.Toast.LENGTH_SHORT).show()
                }, icon = "📋", gradient = false, small = true, modifier = Modifier.weight(1f))
                CuteButton("二维码", { showQr = true }, icon = "🔳", gradient = false, small = true, modifier = Modifier.weight(1f))
                CuteButton("分享给 TA", {
                    val text = "我在用 OurSpace 建了个只属于我们俩的小星球 💞 打开 App 选「我有邀请码」输入：$code （24 小时内有效，只能用一次哦）"
                    val i = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
                    ctx.startActivity(Intent.createChooser(i, "分享邀请码"))
                }, icon = "💌", small = true, modifier = Modifier.weight(1.2f))
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CuteButton(if (regenerating) "生成中…" else "换一个邀请码", {
                    repo.regenerateInvite()
                    regenerating = true
                }, icon = "🎲", gradient = false, small = true, modifier = Modifier.weight(1f))
                CuteButton("撤销邀请码", {
                    repo.revokeInvite()
                }, icon = "🚫", gradient = false, small = true, modifier = Modifier.weight(1f))
            }

            Spacer(Modifier.height(16.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("🐰", fontSize = 22.sp, modifier = Modifier.scale(pulse))
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("正在等待 TA 加入…", color = c.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("对方提交申请后，这里会弹出确认窗口，由你点「同意」", color = c.sub, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("① 把邀请码发给 TA\n② TA 打开 OurSpace →「我有邀请码」→ 输入邀请码\n③ 你在这里点「同意绑定」→ 进入两人的专属空间", color = c.sub, fontSize = 12.sp, lineHeight = 20.sp)
                }
            }
            Spacer(Modifier.height(14.dp))
            CuteButton("先进入空间逛逛 →", { onEnterAnyway() }, icon = "🚪", gradient = false, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            CuteButton("我有 TA 的邀请码，去加入 TA 的空间", { onJoinOther() }, icon = "🔑", gradient = false, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(20.dp))
        }
    }

    if (showQr && code != null) {
        Dialog(onDismissRequest = { showQr = false }) {
            GlassCard(Modifier.fillMaxWidth(), padding = 20.dp) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("扫一扫加入我们 💞", color = c.text, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                    Spacer(Modifier.height(14.dp))
                    val qr = remember(code) { generateQrBitmap("ourspace://invite?code=${code.replace("-", "")}") }
                    if (qr != null) {
                        Image(bitmap = qr, contentDescription = "QR", modifier = Modifier.size(240.dp).clip(RoundedCornerShape(16.dp)))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("邀请码 $code", color = c.primaryDeep, fontWeight = FontWeight.Bold, fontSize = 16.sp, letterSpacing = 2.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("让对方用 App 里的「扫一扫」扫这个码 ✨", color = c.sub, fontSize = 12.sp)
                    Spacer(Modifier.height(14.dp))
                    CuteButton("关闭", { showQr = false }, small = true, gradient = false)
                }
            }
        }
    }
    LaunchedEffect(code) { regenerating = false }
}

@Composable
fun JoinScreen(repo: SpaceRepository, initialCode: String = "", onBack: () -> Unit) {
    val c = LocalCute.current
    val joinUi by repo.joinUi.collectAsState()
    var raw by remember { mutableStateOf(Crypto.normalizeInviteCode(initialCode)) }
    var error by remember { mutableStateOf("") }
    val ctx = LocalContext.current

    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (!contents.isNullOrEmpty()) {
            raw = Crypto.extractInviteCode(contents).take(8)
        }
    }

    CuteBackground {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
            ScreenHeader(title = "加入 TA 的空间", subtitle = "输入 TA 发给你的邀请码 💌", onBack = {
                if (joinUi is JoinUi.Waiting) repo.cancelJoin()
                onBack()
            })
            Column(Modifier.padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val waiting = joinUi as? JoinUi.Waiting
                if (waiting != null) {
                    Spacer(Modifier.height(20.dp))
                    Image(
                        painter = painterResource(R.drawable.avatar_cat),
                        contentDescription = null,
                        modifier = Modifier.size(120.dp).clip(CircleShape)
                    )
                    Spacer(Modifier.height(16.dp))
                    Text("申请已发出，等待 TA 确认…", color = c.text, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
                    Spacer(Modifier.height(8.dp))
                    Text("邀请码 ${waiting.code}", color = c.primaryDeep, fontSize = 22.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
                    Spacer(Modifier.height(12.dp))
                    GlassCard(Modifier.fillMaxWidth()) {
                        Column {
                            Text("小提示 🌙", color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "请让 TA 打开 OurSpace 并停留在「邀请码」页面，\nTA 会看到你的申请并点「同意绑定」。\n我们每 5 秒会自动重发申请，不用重复点击～\n\n等了一分钟还没反应？可能 TA 没打开 App，\n或者邀请码已过期 / 已经绑定了别人 ——\n让 TA 点「换一个邀请码」再把新的发给你。",
                                color = c.sub, fontSize = 13.sp, lineHeight = 20.sp
                            )
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                    CuteButton("取消申请", { repo.cancelJoin() }, icon = "↩️", gradient = false)
                    Spacer(Modifier.height(20.dp))
                } else {
                    Spacer(Modifier.height(8.dp))
                    GlassCard(Modifier.fillMaxWidth(), padding = 22.dp) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("输入 8 位邀请码", color = c.sub, fontSize = 13.sp)
                            Spacer(Modifier.height(12.dp))
                            CuteTextField(
                                value = Crypto.formatInviteCode(raw),
                                onValueChange = { raw = Crypto.extractInviteCode(it).take(8); error = "" },
                                placeholder = "XXXX-XXXX",
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(14.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CuteButton("扫一扫二维码", {
                                    val opts = ScanOptions().apply {
                                        setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                        setPrompt("对准 TA 的邀请二维码")
                                        setBeepEnabled(false)
                                        setOrientationLocked(true)
                                    }
                                    scanner.launch(opts)
                                }, icon = "📷", gradient = false, small = true, modifier = Modifier.weight(1f))
                                CuteButton("粘贴", {
                                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    val text = cm.primaryClip?.getItemAt(0)?.text?.toString() ?: ""
                                    raw = Crypto.extractInviteCode(text).take(8)
                                }, icon = "📋", gradient = false, small = true, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                    val failed = joinUi as? JoinUi.Failed
                    val msg = when {
                        failed != null -> failed.reason
                        error.isNotEmpty() -> error
                        else -> ""
                    }
                    AnimatedVisibility(visible = msg.isNotEmpty()) {
                        Text(msg, color = Color(0xFFE05575), fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
                    }
                    Spacer(Modifier.height(16.dp))
                    CuteButton("提交申请，加入 TA 的空间", {
                        if (raw.length != 8) {
                            error = "邀请码是 8 位字母数字哦，再检查一下～"
                        } else {
                            error = ""
                            repo.joinWithCode(raw)
                        }
                    }, icon = "💗", modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(14.dp))
                    Text("加入后，你们两个人会进入同一个只属于彼此的专属空间，绑定期间第三个人无法加入。", color = c.sub, fontSize = 12.sp, textAlign = TextAlign.Center, lineHeight = 18.sp)
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
fun BindSuccessScreen(repo: SpaceRepository, onEnter: () -> Unit) {
    val c = LocalCute.current
    val partner = repo.partnerProfile()
    val transition = rememberInfiniteTransition(label = "beats")
    val beat by transition.animateFloat(0.88f, 1.08f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "beat")
    CuteBackground {
        HeartsOverlay(trigger = 1, modifier = Modifier.fillMaxSize())
        Column(
            Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Image(
                painter = painterResource(R.drawable.img_success),
                contentDescription = null,
                modifier = Modifier.fillMaxWidth().aspectRatio(9f / 7f).scale(beat)
            )
            Spacer(Modifier.height(6.dp))
            Text("绑定成功 🎉", color = c.text, fontSize = 26.sp, fontWeight = FontWeight.Black)
            Spacer(Modifier.height(10.dp))
            Text(
                "「从今天开始，这里只属于我们两个人。」",
                color = c.primaryDeep, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
            partner?.let {
                Text("你 💗 ${it.nickname}", color = c.sub, fontSize = 14.sp)
            }
            Spacer(Modifier.height(28.dp))
            CuteButton("进入我们的空间", onEnter, icon = "🏠", modifier = Modifier.fillMaxWidth())
        }
    }
}
