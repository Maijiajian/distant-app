package com.ourspace.app.ui.screens

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ourspace.app.R
import com.ourspace.app.core.Dates
import com.ourspace.app.data.SpaceRepository
import com.ourspace.app.ui.components.AvatarView
import com.ourspace.app.ui.components.CuteBackground
import com.ourspace.app.ui.components.CuteButton
import com.ourspace.app.ui.components.GlassCard
import com.ourspace.app.ui.components.ScreenHeader
import com.ourspace.app.ui.components.Stickers
import com.ourspace.app.ui.theme.LocalCute
import com.ourspace.app.widget.MiuiWidgetInstaller
import com.ourspace.app.widget.OurSpaceWidgetProvider
import com.ourspace.app.widget.TouchKinds
import com.ourspace.app.widget.WidgetData
import com.ourspace.app.widget.WidgetSnapshot

/**
 * Widget Center：桌面小组件的管理页（预览 / 内容开关 / 角色 / 添加到桌面 / 自检）。
 * 预览用的是和桌面组件同一份真实数据（WidgetData.snapshot），不是演示数据。
 */
@Composable
fun WidgetCenterScreen(repo: SpaceRepository, onBack: () -> Unit) {
    val c = LocalCute.current
    val ctx = LocalContext.current
    val uiTick by repo.uiTick.collectAsState()
    val store = repo.store
    var msg by remember { mutableStateOf("") }
    var showGuide by remember { mutableStateOf(false) }
    var needPerm by remember { mutableStateOf(false) }

    CuteBackground {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            ScreenHeader(title = "桌面小组件", subtitle = "Widget Center · 添加到手机桌面", onBack = onBack)

            val snap = remember(uiTick) { WidgetData.snapshot(ctx) }

            GlassCard(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                Column {
                    Text("预览（真实数据）", color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    WidgetPreviewCard(snap, repo)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "桌面上就是这个样子（4×4）。整块点开进入 App；点「我的城市 / 距离见面 / TA 的城市」三栏分别发摸头 / 想你 / 抱抱。",
                        color = c.sub, fontSize = 11.sp, lineHeight = 17.sp
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                Column {
                    Text("显示内容", color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(Modifier.height(6.dp))
                    ToggleRow("天气与温度（最近一次同步）", store.widgetShowWeather) { store.widgetShowWeather = it; repo.touchUi() }
                    ToggleRow("异地距离（双方都授权位置才显示）", store.widgetShowDistance) { store.widgetShowDistance = it; repo.touchUi() }
                }
            }

            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                Column {
                    Text("角色", color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("桌面组件里 TA 的角色（跟你账号里的头像分开设置）", color = c.sub, fontSize = 11.sp)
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
                    Spacer(Modifier.height(8.dp))

                    val miuiSupported = remember(uiTick) { MiuiWidgetInstaller.isSupported(ctx) }
                    val widgetCount = remember(uiTick) { OurSpaceWidgetProvider.count(ctx) }

                    CuteButton("添加到桌面", {
                        if (miuiSupported) {
                            msg = when (MiuiWidgetInstaller.install(ctx)) {
                                MiuiWidgetInstaller.Result.SENT -> {
                                    needPerm = false
                                    "已经发给小米桌面，回桌面看看"
                                }
                                MiuiWidgetInstaller.Result.PERMISSION_REQUIRED -> {
                                    needPerm = true
                                    "还差「桌面快捷方式」权限，点下面的按钮去开"
                                }
                                MiuiWidgetInstaller.Result.UNSUPPORTED -> {
                                    needPerm = false
                                    "这个桌面不支持一键添加，用下面的手动步骤"
                                }
                                else -> "一键添加失败，用下面的手动步骤"
                            }
                        } else {
                            val r = pinWidget(ctx)
                            msg = r.first
                            showGuide = r.second
                        }
                    }, icon = "📌", modifier = Modifier.fillMaxWidth())

                    if (miuiSupported) {
                        Spacer(Modifier.height(6.dp))
                        Text("检测到小米 / HyperOS 桌面：点上面按钮直接落到桌面，不用去小部件里翻。", color = c.sub, fontSize = 11.sp)
                        if (needPerm) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "小米桌面要先允许「桌面快捷方式」：点下面按钮去权限页打开（其他权限 → 桌面快捷方式），回来再点一次。",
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
                            }, gradient = false, small = true)
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (widgetCount > 0) "✅ 桌面上已经有 $widgetCount 个 OurSpace 小组件" else "还没添加到桌面",
                        color = if (widgetCount > 0) Color(0xFF4ED49A) else c.sub, fontSize = 11.sp
                    )
                    if (showGuide) {
                        Spacer(Modifier.height(8.dp))
                        Box(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(Color(0x33FFD27A)).padding(10.dp)
                        ) {
                            Column {
                                Text("这个桌面不支持一键添加，请手动加：", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "1. 回到手机桌面，长按空白处\n2. 点「小工具 / 小部件 / 卡片」（不同品牌名字不一样）\n3. 找到「OurSpace 桌面小组件」，按住拖到桌面",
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

                    Spacer(Modifier.height(10.dp))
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

/** 把桌面卡片按真实数据在 App 里画一遍（和 widget_card.xml 同一套版式） */
@Composable
private fun WidgetPreviewCard(s: WidgetSnapshot, repo: SpaceRepository) {
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(22.dp))
    ) {
        Image(
            painterResource(R.drawable.widget_card),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                PillBox(if (s.meName.isBlank() || s.meName == "我") "我" else "我 · ${s.meName}", Modifier.weight(1f, fill = false))
                Text("Together", color = Color(0xFFF3DA9E), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                PillBox(if (s.taName.isBlank() || s.taName == "TA") "TA" else "TA · ${s.taName}", Modifier.weight(1f, fill = false))
            }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.Bottom) {
                Text(s.daysTogether?.toString() ?: "—", color = Color(0xFFE8F1FF), fontSize = 40.sp, fontWeight = FontWeight.Bold)
                Text("天", color = Color(0xFFD6E2FF), fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
            }
            Text("在一起 ❤", color = Color(0xFFB9CAFF), fontSize = 12.sp, modifier = Modifier.fillMaxWidth(),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    AvatarView(repo, s.meAvatar, size = 52.dp)
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    AvatarView(repo, s.taAvatar, size = 52.dp)
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    BottomCell(s.meCity.ifBlank { "我的城市" }, s.myTemp, s.myDesc)
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    BottomCell("距离见面", s.nextMeetDays?.let { "$it 天" } ?: "—", s.distanceText)
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    BottomCell(s.taCity.ifBlank { s.taName }, s.taTemp, s.taDesc)
                }
            }
        }
    }
}

@Composable
private fun PillBox(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(50)).background(Color(0x66101838))
            .border(1.dp, Color(0x667BD8FF), RoundedCornerShape(50))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) { Text(text, color = Color(0xFFEAF1FF), fontSize = 10.sp, maxLines = 1) }
}

@Composable
private fun BottomCell(label: String, value: String, sub: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Color(0xFFDCE8FF), fontSize = 9.sp, maxLines = 1)
        Text(value, color = Color(0xFFFFFFFF), fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        if (sub.isNotBlank()) Text(sub, color = Color(0xFF9FB2E0), fontSize = 8.sp, maxLines = 1)
    }
}

/** 把系统里跟我们小组件相关的状态拼成一段文字（用于定位「小部件里看不到 / 加不上」） */
private fun widgetDiag(ctx: Context, repo: SpaceRepository): String {
    val sb = StringBuilder()
    return try {
        val mgr = AppWidgetManager.getInstance(ctx)
        val ours = OurSpaceWidgetProvider.component(ctx)
        val providers = try { mgr.installedProviders } catch (e: Exception) { emptyList() }
        val mine = providers.firstOrNull { it.provider == ours }
        val pinSupported = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try { mgr.isRequestPinAppWidgetSupported } catch (e: Exception) { false }
        } else false
        val pm = ctx.packageManager
        val recvOk = try { pm.getReceiverInfo(ours, 0); true } catch (e: Exception) { false }
        val metaOk = try {
            val ri = pm.getReceiverInfo(ours, android.content.pm.PackageManager.GET_META_DATA)
            ri.metaData?.containsKey("android.appwidget.provider") == true
        } catch (e: Exception) { false }
        val miuiMeta = try {
            val ri = pm.getReceiverInfo(ours, android.content.pm.PackageManager.GET_META_DATA)
            ri.metaData?.getBoolean("miuiWidget", false) == true
        } catch (e: Exception) { false }

        sb.append("App 版本：").append(com.ourspace.app.BuildConfig.VERSION_NAME).append("（").append(com.ourspace.app.BuildConfig.VERSION_CODE).append("）\n")
        sb.append("组件声明已装进本机（receiver）：").append(if (recvOk) "✅ 有" else "❌ 没有").append("\n")
        sb.append("组件配置（meta-data android.appwidget.provider）：").append(if (metaOk) "✅ 有" else "❌ 没有").append("\n")
        sb.append("小米澎湃标记（miuiWidget）：").append(if (miuiMeta) "✅ 有" else "❌ 没有").append("\n")
        sb.append("系统能否识别到 OurSpace 小组件：")
        sb.append(if (mine != null) "✅ 能（系统里共 ${providers.size} 个小组件）" else "❌ 不能").append("\n")
        if (mine != null) {
            val dens = ctx.resources.displayMetrics.density.takeIf { it > 0.1f } ?: 1f
            sb.append("  名称：").append(mine.loadLabel(pm) ?: "-").append("\n")
            sb.append("  最小尺寸：").append((mine.minWidth / dens).toInt()).append("×")
                .append((mine.minHeight / dens).toInt()).append("dp\n")
        }
        sb.append("小米桌面一键添加通道：")
        sb.append(if (MiuiWidgetInstaller.isSupported(ctx)) "✅ 支持" else "— 没有").append("\n")
        if (MiuiWidgetInstaller.isSupported(ctx)) {
            sb.append("  「桌面快捷方式」权限：")
                .append(if (MiuiWidgetInstaller.hasShortcutPermission(ctx)) "已授权" else "未授权").append("\n")
        }
        sb.append("系统支持「一键添加到桌面」：").append(if (pinSupported) "是" else "否").append("\n")
        sb.append("桌面上已添加的 OurSpace 小组件数量：").append(OurSpaceWidgetProvider.count(ctx)).append("\n")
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

private fun detectLauncher(ctx: Context): String? = try {
    val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    val r = ctx.packageManager.resolveActivity(i, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
    r?.activityInfo?.packageName
} catch (e: Exception) {
    null
}

/** 返回（提示文字, 是否要显示手动指引） */
private fun pinWidget(ctx: Context): Pair<String, Boolean> {
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = AppWidgetManager.getInstance(ctx)
            if (!mgr.isRequestPinAppWidgetSupported) {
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
