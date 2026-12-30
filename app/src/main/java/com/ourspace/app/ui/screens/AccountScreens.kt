package com.ourspace.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ourspace.app.core.Account
import com.ourspace.app.data.SpaceRepository
import com.ourspace.app.ui.components.CuteBackground
import com.ourspace.app.ui.components.CuteButton
import com.ourspace.app.ui.components.CuteTextField
import com.ourspace.app.ui.components.GlassCard
import com.ourspace.app.ui.components.ScreenHeader
import com.ourspace.app.ui.theme.LocalCute
import kotlinx.coroutines.launch

private fun copyText(ctx: android.content.Context, text: String) {
    runCatching {
        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("OurSpace", text))
    }
}

/**
 * 老用户升级：账号已经帮你生成好了，你只要设一次密码。
 * 升级完显示一次恢复码（抄下来，忘记密码时用）。
 */
@Composable
fun AccountUpgradeScreen(repo: SpaceRepository, onDone: () -> Unit, onSkip: (() -> Unit)? = null) {
    val c = LocalCute.current
    val ctx = LocalContext.current
    var account by remember { mutableStateOf(repo.store.acctAccount.ifEmpty { Account.genAccount() }) }
    var pw1 by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var recovery by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }

    CuteBackground {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            ScreenHeader(title = "Account Upgrade", subtitle = "你的专属账号已生成", onBack = onSkip)

            if (recovery.isEmpty()) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("✨ 你的账号", color = c.sub, fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(account, color = c.primaryDeep, fontSize = 28.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
                        Spacer(Modifier.height(10.dp))
                        CuteButton(if (copied) "已复制 ✓" else "复制账号", {
                            copyText(ctx, account); copied = true
                        }, gradient = false, small = true)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "以后换手机 / 清缓存 / 在电脑网页上登录，都靠「这个账号 + 密码」找回整个世界。\n原来的照片、留言、观影记录一条都不会动。",
                            color = c.sub, fontSize = 11.sp, textAlign = TextAlign.Center, lineHeight = 17.sp
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                GlassCard(Modifier.fillMaxWidth()) {
                    Column {
                        Text("🔐 设置密码", color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Spacer(Modifier.height(8.dp))
                        CuteTextField(pw1, { pw1 = it.take(64); err = "" }, label = "密码（至少 8 位）", password = true)
                        Spacer(Modifier.height(8.dp))
                        CuteTextField(pw2, { pw2 = it.take(64); err = "" }, label = "再输一次密码", password = true)
                        Spacer(Modifier.height(6.dp))
                        Text(Account.passwordHint(pw1), color = c.sub, fontSize = 11.sp)
                        if (err.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(err, color = c.accent, fontSize = 12.sp)
                        }
                        Spacer(Modifier.height(10.dp))
                        CuteButton(if (busy) "正在生成…" else "完成升级，返回我的世界", {
                            if (busy) return@CuteButton
                            val bad = Account.passwordProblem(pw1)
                            if (bad != null) { err = bad; return@CuteButton }
                            if (pw1 != pw2) { err = "两次输入的密码不一样"; return@CuteButton }
                            busy = true
                            repo.upgradeToAccount(pw1) { ok, acc, rc, e ->
                                busy = false
                                if (ok) { account = acc; recovery = rc; pw1 = ""; pw2 = "" } else err = e
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    }
                }
                if (onSkip != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "先不升级，继续用", color = c.sub, fontSize = 12.sp,
                        modifier = Modifier.fillMaxWidth().clickable { onSkip() }.padding(8.dp),
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("🗝 恢复码（只显示这一次）", color = c.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Spacer(Modifier.height(8.dp))
                        Text(recovery, color = c.accent, fontSize = 22.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
                        Spacer(Modifier.height(10.dp))
                        CuteButton("复制恢复码", { copyText(ctx, recovery) }, gradient = false, small = true)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "忘记密码时，用「$account + 恢复码」就能重设密码。恢复码用过一次就会换新的，请现在抄下来保存好。",
                            color = c.sub, fontSize = 11.sp, textAlign = TextAlign.Center, lineHeight = 17.sp
                        )
                        Spacer(Modifier.height(12.dp))
                        CuteButton("我已抄好，返回我的世界", { onDone() }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 账号 + 密码 / 恢复码 登录（换手机、清缓存、电脑网页用同一个账号） */
@Composable
fun AccountLoginScreen(repo: SpaceRepository, onBack: () -> Unit, onSuccess: () -> Unit) {
    val c = LocalCute.current
    var mode by remember { mutableStateOf("pwd") }
    var account by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var rcCode by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }

    CuteBackground {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            ScreenHeader(title = "登录账号", subtitle = "用 OS- 账号找回你的世界", onBack = onBack)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CuteButton("密码登录", { mode = "pwd"; err = "" }, gradient = mode == "pwd", small = true)
                CuteButton("用恢复码", { mode = "rc"; err = "" }, gradient = mode == "rc", small = true)
            }
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    CuteTextField(account, { account = it.take(12); err = "" }, label = "账号（OS-123456）")
                    Spacer(Modifier.height(8.dp))
                    if (mode == "pwd") {
                        CuteTextField(password, { password = it.take(64); err = "" }, label = "密码", password = true)
                        Spacer(Modifier.height(10.dp))
                        CuteButton(if (busy) "正在登录…" else "登录", {
                            if (busy) return@CuteButton
                            busy = true
                            repo.loginWithAccount(account, password) { ok, e ->
                                busy = false
                                if (ok) { password = ""; onSuccess() } else err = e
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "忘记密码？点上面「用恢复码」，用账号 + 恢复码重设密码。",
                            color = c.sub, fontSize = 11.sp
                        )
                    } else {
                        CuteTextField(rcCode, { rcCode = it.take(20); err = "" }, label = "恢复码（XXXX-XXXX-XXXX）")
                        Spacer(Modifier.height(8.dp))
                        CuteTextField(password, { password = it.take(64); err = "" }, label = "设置新密码（至少 8 位）", password = true)
                        Spacer(Modifier.height(10.dp))
                        CuteButton(if (busy) "正在重设…" else "重设密码并登录", {
                            if (busy) return@CuteButton
                            busy = true
                            repo.resetPasswordByRecovery(account, rcCode, password) { ok, newRc, e ->
                                busy = false
                                if (ok) {
                                    rcCode = ""; password = ""
                                    notice = "新恢复码：$newRc（旧的已作废，请重新抄下来）"
                                } else err = e
                            }
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    }
                    if (notice.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(notice, color = c.accent, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                    if (err.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(err, color = c.accent, fontSize = 12.sp)
                    }
                }
            }
            if (notice.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                CuteButton("进入我的世界", { onSuccess() }, modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 「我们」页里的账号卡片：显示账号 / 复制 / 改密码 / 需要时去升级 */
@Composable
fun AccountCard(repo: SpaceRepository, onUpgrade: () -> Unit) {
    val c = LocalCute.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val uiTick by repo.uiTick.collectAsState()
    val account = remember(uiTick) { repo.store.acctAccount }
    var showChange by remember { mutableStateOf(false) }
    var oldPw by remember { mutableStateOf("") }
    var newPw by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    GlassCard(Modifier.fillMaxWidth()) {
        Column {
            Text("🪪 我的账号", color = c.text, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
            Spacer(Modifier.height(6.dp))
            if (account.isEmpty()) {
                Text(
                    "还没有专属账号。升级后换手机 / 清缓存 / 在电脑网页登录都能找回整个世界（照片、留言、观影记录都在）。",
                    color = c.sub, fontSize = 12.sp, lineHeight = 18.sp
                )
                Spacer(Modifier.height(8.dp))
                CuteButton("升级我的账号（只设一次密码）", onUpgrade, small = true)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(account, color = c.primaryDeep, fontSize = 20.sp, fontWeight = FontWeight.Black, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.width(10.dp))
                    CuteButton("复制", {
                        copyText(ctx, account)
                        scope.launch { msg = "账号已复制" }
                    }, gradient = false, small = true)
                }
                Spacer(Modifier.height(6.dp))
                Text("换手机 / 清缓存 / 电脑网页登录：用这个账号 + 密码就能回到现在的世界。", color = c.sub, fontSize = 11.sp, lineHeight = 17.sp)
                Spacer(Modifier.height(8.dp))
                CuteButton(if (showChange) "收起改密码" else "修改密码", { showChange = !showChange; msg = "" }, gradient = false, small = true)
                if (showChange) {
                    Spacer(Modifier.height(8.dp))
                    CuteTextField(oldPw, { oldPw = it.take(64); msg = "" }, label = "旧密码", password = true)
                    Spacer(Modifier.height(6.dp))
                    CuteTextField(newPw, { newPw = it.take(64); msg = "" }, label = "新密码（至少 8 位）", password = true)
                    Spacer(Modifier.height(4.dp))
                    Text(Account.passwordHint(newPw), color = c.sub, fontSize = 11.sp)
                    Spacer(Modifier.height(8.dp))
                    CuteButton(if (busy) "正在修改…" else "保存新密码", {
                        if (busy) return@CuteButton
                        busy = true
                        repo.changeAccountPassword(oldPw, newPw) { ok, e ->
                            busy = false
                            if (ok) { oldPw = ""; newPw = ""; showChange = false; msg = "✅ 密码已修改" } else msg = e
                        }
                    }, enabled = !busy, small = true)
                }
                if (msg.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(msg, color = c.accent, fontSize = 12.sp)
                }
            }
        }
    }
}
