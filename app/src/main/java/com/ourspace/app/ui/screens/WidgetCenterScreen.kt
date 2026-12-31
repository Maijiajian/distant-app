package com.ourspace.app.ui.screens

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ourspace.app.core.Dates
import com.ourspace.app.data.SpaceRepository
import com.ourspace.app.ui.components.AvatarView
import com.ourspace.app.ui.components.CuteBackground
import com.ourspace.app.ui.components.CuteButton
import com.ourspace.app.ui.components.GlassCard
import com.ourspace.app.ui.components.PillTag
import com.ourspace.app.ui.components.ScreenHeader
import com.ourspace.app.ui.components.Stickers
import com.ourspace.app.ui.theme.LocalCute
import com.ourspace.app.widget.MiuiWidgetInstaller
import com.ourspace.app.widget.OurSpaceWidgetProvider
import com.ourspace.app.widget.TouchKinds
import com.ourspace.app.widget.WidgetData

/**
 * Widget Center：桌面小组件的管理页（预览 / 内容开关 / 角色 / 添加到桌面 / 刷新状态）。
 * 这里显示的数据和桌面上真实的组件用的是同一份（WidgetData.snapshot），不是演示数据。
 */
@Composable
fun WidgetCenterScreen(repo: SpaceRepository, onBack: () -> Unit) {
    val c = LocalCute.current
    val ctx = LocalContext.current
    val uiTick by repo.uiTick.collectAsState()
    val store = repo.store
    var msg by remember { mutableStateOf("") }
    var showGuide by remember { mutableStateOf(false) }

    CuteBackground {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            ScreenHeader(title = "桌面小组件", subtitle = "Widget Center · 添加到手机桌面", onBack = onBack)

            val snap = remember(uiTick) { WidgetData.snapshot(ctx) }
            val hour = WidgetData.hourNow()

            GlassCard(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                Column {
                    Text("预览（真实数据）", color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    PreviewSmall(snap, hour, c)
                    Spacer(Modifier.height(8.dp))
                    PreviewMedium(snap, hour, c)
                    Spacer(Modifier.height(8.dp))
                    PreviewLarge(snap, hour, c)
                    Spacer(Modifier.height(8.dp))
                    Text("桌面上的组件会按你摆放的尺寸自动选「小 / 中 / 大」布局。", color = c.sub, fontSize = 11.sp)
                }
            }

            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                Column {
                    Text("显示内容", color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(Modifier.height(6.dp))
                    ToggleRow("天气与温度（最近一次同步）", store.widgetShowWeather) { store.widgetShowWeather = it; repo.touchUi() }
                    ToggleRow("双方电量", store.widgetShowBattery) { store.widgetShowBattery = it; repo.touchUi() }
                    ToggleRow("异地距离（双方都授权位置才显示）", store.widgetShowDistance) { store.widgetShowDistance = it; repo.touchUi() }
                    ToggleRow("最近一次互动", store.widgetShowTouch) { store.widgetShowTouch = it; repo.touchUi() }
                }
            }

            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                Column {
                    Text("角色", color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("桌面组件里显示的角色（跟你账号里的头像分开设置）", color = c.sub, fontSize = 11.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Stickers.keys.forEach { key ->
                            val sel = (store.widgetPartnerAvatar.ifBlank { snap.taAvatar }) == key
                            Box(
                                Modifier.size(44.dp).clip(RoundedCornerShape(14.dp))
                                    .background(if (sel) c.primary.copy(alpha = 0.3f) else c.card)
                                    .border(if (sel) 2.dp else 1.dp, if (sel) c.primary else c.cardBorder, RoundedCornerShape(14.dp))
                                    .clickable { store.widgetPartnerAvatar = key; repo.touchUi() },
                                contentAlignment = Alignment.Center
                            ) { AvatarView(repo, key, size = 34.dp, ring = c.cardBorder) }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                Column {
                    Text("添加到手机桌面", color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("1. 点下面的按钮（部分手机要先在桌面长按空白处 → 小组件）\n2. 在列表里找到 OurSpace 拖到桌面\n3. 拖边角可以改大小，小 / 中 / 大自动换布局", color = c.sub, fontSize = 12.sp, lineHeight = 19.sp)
                    Spacer(Modifier.height(10.dp))
                    CuteButton("添加到桌面", {
                        val r = pinWidget(ctx)
                        msg = r.first
                        showGuide = r.second
                    }, icon = "📌", modifier = Modifier.fillMaxWidth())
                    val widgetCount = remember(uiTick) { OurSpaceWidgetProvider.totalWidgetCount(ctx) }

                    // 小米 / HyperOS 桌面：走小米桌面自己的通道直接装到桌面，不用去小部件中心里翻
                    val miuiSupported = remember(uiTick) { MiuiWidgetInstaller.isSupported(ctx) }
                    var needPerm by remember { mutableStateOf(false) }
                    if (miuiSupported) {
                        Spacer(Modifier.height(10.dp))
                        Box(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(Color(0x3322D3EE)).padding(10.dp)
                        ) {
                            Column {
                                Text(
                                    "检测到小米 / HyperOS 桌面：可以直接一键装到桌面",
                                    color = c.text, fontSize = 12.sp, fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "选一个尺寸，点了就落到桌面（不用去小部件中心里找）",
                                    color = c.sub, fontSize = 11.sp
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(
                                        Triple(MiuiWidgetInstaller.Size.SMALL, "2×2", "small"),
                                        Triple(MiuiWidgetInstaller.Size.MEDIUM, "4×2", "medium"),
                                        Triple(MiuiWidgetInstaller.Size.LARGE, "4×4", "large")
                                    ).forEach { (size, label, _) ->
                                        CuteButton(label, {
                                            msg = when (MiuiWidgetInstaller.install(ctx, size)) {
                                                MiuiWidgetInstaller.Result.SENT -> {
                                                    needPerm = false
                                                    "已经发给小米桌面（$label），回桌面看看"
                                                }
                                                MiuiWidgetInstaller.Result.PERMISSION_REQUIRED -> {
                                                    needPerm = true
                                                    "还差「桌面快捷方式」权限，点下面的按钮去开"
                                                }
                                                MiuiWidgetInstaller.Result.UNSUPPORTED -> {
                                                    needPerm = false
                                                    "这个桌面不支持一键添加，用上面的按钮或手动步骤"
                                                }
                                                else -> "一键添加失败，用上面的按钮或手动步骤"
                                            }
                                        }, gradient = false, small = true)
                                    }
                                }
                                if (needPerm) {
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        "小米桌面要先允许「桌面快捷方式」：点下面按钮去权限页打开（其他权限 → 桌面快捷方式），回来再点一次上面的尺寸按钮。",
                                        color = c.accent, fontSize = 11.sp, lineHeight = 17.sp
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    CuteButton("去开启「桌面快捷方式」", {
                                        try {
                                            ctx.startActivity(
                                                MiuiWidgetInstaller.permissionSettingsIntent(ctx)
                                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            )
                                        } catch (e: Exception) {
                                            msg = "打不开权限页，请手动：设置 → 应用设置 → OurSpace → 权限"
                                        }
                                    }, small = true)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (widgetCount > 0) "✅ 桌面上已经有 $widgetCount 个 OurSpace 小组件" else "还没添加到桌面（点上面按钮或用下面的手动步骤）",
                        color = if (widgetCount > 0) Color(0xFF4ED49A) else c.sub, fontSize = 11.sp
                    )
                    if (showGuide) {
                        Spacer(Modifier.height(8.dp))
                        Box(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(Color(0x33FFD27A)).padding(10.dp)
                        ) {
                            Column {
                                Text("这个桌面（启动器）不支持一键添加，请手动加：", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "1. 回到手机桌面，长按空白处\n2. 点「小工具 / 窗口小工具 / 卡片 / 添加工具」（不同品牌名字不一样）\n3. 找到「OurSpace 桌面小组件」，按住拖到桌面\n4. 拖边角可以改大小：2×2 只显示天数，4×2 显示天数+三栏，4×4 最完整",
                                    color = c.text, fontSize = 11.sp, lineHeight = 18.sp
                                )
                                Spacer(Modifier.height(6.dp))
                                CuteButton("回到桌面试试", {
                                    val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    try { ctx.startActivity(i) } catch (e: Exception) { }
                                }, gradient = false, small = true)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CuteButton("立即刷新组件", {
                            OurSpaceWidgetProvider.updateAll(ctx)
                            repo.touchUi()
                            msg = "已刷新桌面小组件"
                        }, gradient = false, small = true)
                        CuteButton("发个摸头试试", {
                            repo.sendTouch(TouchKinds.HEADPAT)
                            msg = "已发送摸头（对方桌面组件会显示）"
                        }, gradient = false, small = true)
                    }
                    val lastAt = remember(uiTick) { store.widgetLastRefreshAt }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "数据同步：" + (if (repo.connState.value == com.ourspace.app.data.ConnState.ONLINE) "实时同步中 ✅" else "离线，先显示最近一次缓存") +
                            "\n组件最近刷新：" + (if (lastAt > 0) Dates.dateTimeShort(lastAt) else "还没刷新过"),
                        color = c.sub, fontSize = 11.sp, lineHeight = 17.sp
                    )
                    if (msg.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(msg, color = c.accent, fontSize = 12.sp)
                    }
                }
            }

            // ---- 小组件自检：把系统到底有没有识别到我们的小组件显示出来，方便定位「小工具列表里找不到」 ----
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                Column {
                    Text("小组件自检", color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(Modifier.height(6.dp))
                    val diag = remember(uiTick) { widgetDiag(ctx, repo) }
                    Text(diag, color = c.sub, fontSize = 11.sp, lineHeight = 18.sp)
                    Spacer(Modifier.height(8.dp))
                    CuteButton("复制自检结果（发给开发者）", {
                        try {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("OurSpaceWidgetDiag", diag))
                            msg = "自检结果已复制"
                        } catch (e: Exception) {
                        }
                    }, gradient = false, small = true)
                }
            }
        }
    }
}

/** 把系统里跟我们小组件相关的状态拼成一段文字（用于定位「小工具列表里看不到」） */
private fun widgetDiag(ctx: Context, repo: SpaceRepository): String {
    val sb = StringBuilder()
    return try {
        val mgr = AppWidgetManager.getInstance(ctx)
        val ours = ComponentName(ctx, OurSpaceWidgetProvider::class.java)
        val providers = try { mgr.installedProviders } catch (e: Exception) { emptyList() }
        val mine = providers.firstOrNull { it.provider == ours }
        val pinSupported = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try { mgr.isRequestPinAppWidgetSupported } catch (e: Exception) { false }
        } else false
        sb.append("App 版本：").append(com.ourspace.app.BuildConfig.VERSION_NAME).append("（").append(com.ourspace.app.BuildConfig.VERSION_CODE).append("）\n")
        val pm = ctx.packageManager
        val recvOk = try { pm.getReceiverInfo(ours, 0); true } catch (e: Exception) { false }
        val metaOk = try {
            val ri = pm.getReceiverInfo(ours, android.content.pm.PackageManager.GET_META_DATA)
            ri.metaData?.containsKey("android.appwidget.provider") == true
        } catch (e: Exception) { false }
        sb.append("组件声明已装进本机（receiver）：").append(if (recvOk) "✅ 有" else "❌ 没有").append("\n")
        sb.append("组件配置（meta-data android.appwidget.provider）：").append(if (metaOk) "✅ 有" else "❌ 没有").append("\n")
        sb.append("系统能否识别到 OurSpace 小组件：")
        sb.append(if (mine != null) "✅ 能（系统里共 ${providers.size} 个小组件，包括我们的）" else "❌ 不能（系统没读到我们的 AppWidget 声明）").append("\n")
        if (mine == null) {
            sb.append("  排查：").append(if (recvOk && metaOk) "声明齐全，系统大概率是缓存了旧信息，重启手机或换回系统自带桌面再看" else "声明缺失，可能是安装包没装好，重装一次").append("\n")
        }
        if (mine != null) {
            sb.append("  名称：").append(mine.loadLabel(ctx.packageManager) ?: "-").append("\n")
            val dens = ctx.resources.displayMetrics.density.takeIf { it > 0.1f } ?: 1f
            sb.append("  最小尺寸：").append((mine.minWidth / dens).toInt()).append("×")
                .append((mine.minHeight / dens).toInt()).append("dp\n")
        }
        sb.append("小米桌面一键添加通道：")
        sb.append(if (MiuiWidgetInstaller.isSupported(ctx)) "✅ 支持" else "— 这台桌面没有该通道").append("\n")
        if (MiuiWidgetInstaller.isSupported(ctx)) {
            sb.append("  「桌面快捷方式」权限（AppOps 10017）：")
                .append(if (MiuiWidgetInstaller.hasShortcutPermission(ctx)) "已授权" else "未授权（要先去权限页打开）").append("\n")
        }
        val miuiProviders = try {
            providers.count { it.provider.packageName == ctx.packageName }
        } catch (e: Exception) {
            0
        }
        sb.append("我们注册的小组件数量：").append(OurSpaceWidgetProvider.widgetComponents(ctx).size)
            .append("（系统读到 ").append(miuiProviders).append(" 个）\n")
        sb.append("桌面上已添加的 OurSpace 小组件数量：").append(OurSpaceWidgetProvider.totalWidgetCount(ctx)).append("\n")
        sb.append("系统支持「一键添加到桌面」：").append(if (pinSupported) "是" else "否").append("\n")
        sb.append("手机：").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
            .append(" / Android ").append(Build.VERSION.RELEASE).append("\n")
        sb.append("桌面（启动器）：").append(detectLauncher(ctx) ?: "未知").append("\n")
        val lastAt = repo.store.widgetLastRefreshAt
        sb.append("上次刷新组件：").append(if (lastAt > 0) Dates.dateTimeShort(lastAt) else "还没刷过")
        sb.toString()
    } catch (e: Exception) {
        sb.append("自检失败：").append(e.message ?: "")
        sb.toString()
    }
}

private fun detectLauncher(ctx: Context): String? {
    return try {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val r = ctx.packageManager.resolveActivity(i, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
        r?.activityInfo?.packageName
    } catch (e: Exception) {
        null
    }
}

/** 返回（提示文字, 是否要显示手动指引） */
private fun pinWidget(ctx: Context): Pair<String, Boolean> {
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val supported = mgr.isRequestPinAppWidgetSupported
            if (!supported) {
                return "这个手机桌面不支持一键添加，按下面的步骤手动加" to true
            }
            val ok = mgr.requestPinAppWidget(ComponentName(ctx, OurSpaceWidgetProvider::class.java), null, null)
            if (ok) "已弹出「添加到桌面」窗口，点「添加」即可" to false
            else "没能弹出一键添加窗口，按下面的步骤手动加" to true
        } else {
            "Android 8 以下不支持一键添加，请长按桌面 → 小工具 → OurSpace 桌面小组件" to true
        }
    } catch (e: Exception) {
        "请在桌面长按空白处 → 小工具 → OurSpace 桌面小组件" to true
    }
}

@Composable
private fun ToggleRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalCute.current
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, color = c.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Box(
            Modifier.width(46.dp).height(24.dp).clip(RoundedCornerShape(50))
                .background(if (checked) c.primary else c.cardBorder)
                .padding(2.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
        ) {
            Box(Modifier.size(20.dp).clip(RoundedCornerShape(50)).background(Color.White))
        }
    }
}

private val ICON_OF = mapOf(
    "bunny" to "🐰", "cat" to "🐱", "bear" to "🐻", "chick" to "🐤", "frog" to "🐸", "fox" to "🦊"
)

@Composable
private fun WidgetBg(content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF1B2350), Color(0xFF121B44))))
            .border(1.dp, Color(0x552F3A78), RoundedCornerShape(18.dp))
            .padding(10.dp)
    ) { content() }
}

@Composable
private fun PreviewSmall(s: com.ourspace.app.widget.WidgetSnapshot, hour: Int, c: com.ourspace.app.ui.theme.CutePalette) {
    WidgetBg {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(ICON_OF[s.meAvatar].orEmpty() + WidgetData.avatarMood(s.meBattery, s.meCharging, hour), fontSize = 18.sp)
            Text(
                s.daysTogether?.let { "在一起 $it 天" } ?: "OurSpace",
                color = Color(0xFFEAF1FF), fontWeight = FontWeight.Bold, fontSize = 13.sp,
                textAlign = TextAlign.Center, modifier = Modifier.weight(1f)
            )
            Text(ICON_OF[s.taAvatar].orEmpty() + WidgetData.avatarMood(s.taBattery, s.taCharging, hour), fontSize = 18.sp)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            listOf(WidgetData.countdownText(s.nextMeetDays), s.distanceText).filter { it.isNotBlank() }.joinToString(" · "),
            color = Color(0xFF9AA6DC), fontSize = 10.sp
        )
    }
}

@Composable
private fun PreviewMedium(s: com.ourspace.app.widget.WidgetSnapshot, hour: Int, c: com.ourspace.app.ui.theme.CutePalette) {
    WidgetBg {
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(s.spaceName, color = Color(0xFF7BD8FF), fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(WidgetData.clockText(), color = Color(0xFF9AA6DC), fontSize = 10.sp)
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(ICON_OF[s.meAvatar].orEmpty() + WidgetData.avatarMood(s.meBattery, s.meCharging, hour), fontSize = 22.sp)
                    Text(s.meName, color = Color(0xFF9AA6DC), fontSize = 9.sp)
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(s.daysTogether?.let { "在一起 $it 天" } ?: "OurSpace", color = Color(0xFFFFD27A), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(WidgetData.countdownText(s.nextMeetDays), color = Color(0xFFEAF1FF), fontSize = 10.sp)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(ICON_OF[s.taAvatar].orEmpty() + WidgetData.avatarMood(s.taBattery, s.taCharging, hour), fontSize = 22.sp)
                    Text(s.taName, color = Color(0xFF9AA6DC), fontSize = 9.sp)
                }
            }
            val line = listOf(s.meCity, s.taCity).filter { it.isNotBlank() }.joinToString(" ↔ ") + (if (s.distanceText.isNotBlank()) " · " + s.distanceText else "")
            if (line.isNotBlank()) Text(line, color = Color(0xFF9AA6DC), fontSize = 10.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun PreviewLarge(s: com.ourspace.app.widget.WidgetSnapshot, hour: Int, c: com.ourspace.app.ui.theme.CutePalette) {
    WidgetBg {
        Column {
            PreviewMedium(s, hour, c)
            Spacer(Modifier.height(6.dp))
            Text(
                "我 " + WidgetData.batteryText(s.meBattery, s.meCharging) + "    TA " + WidgetData.batteryText(s.taBattery, s.taCharging),
                color = Color(0xFFEAF1FF), fontSize = 11.sp
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (s.weatherTemp.isNotBlank()) s.weatherEmoji + " " + s.weatherTemp else "天气：还没同步",
                color = Color(0xFF9AA6DC), fontSize = 10.sp
            )
            Spacer(Modifier.height(4.dp))
            Text(if (s.lastTouch.isNotBlank()) "💞 " + s.lastTouch else "💞 轻触下面按钮互动一下", color = Color(0xFFFFD27A), fontSize = 10.sp)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("摸头", "爱心", "抱抱", "想你了", "刷新").forEach { label ->
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(Color(0x33FFFFFF))
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) { Text(label, color = Color(0xFFEAF1FF), fontSize = 10.sp) }
                }
            }
        }
    }
}
