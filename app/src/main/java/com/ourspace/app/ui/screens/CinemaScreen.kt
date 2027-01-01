package com.ourspace.app.ui.screens

import androidx.compose.foundation.layout.heightIn
import com.ourspace.app.R
import android.view.LayoutInflater
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import android.graphics.DashPathEffect
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.graphics.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.key
import android.Manifest
import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.ourspace.app.data.FilmRecord
import com.ourspace.app.data.SpaceRepository
import com.ourspace.app.media.Bili
import com.ourspace.app.sync.LiveConst
import com.ourspace.app.sync.LivePlayback
import com.ourspace.app.sync.LiveStreamDataSource
import com.ourspace.app.ui.components.AvatarView
import com.ourspace.app.ui.components.CallOverlay
import com.ourspace.app.ui.components.CuteBackground
import com.ourspace.app.ui.components.CuteButton
import com.ourspace.app.ui.components.CuteDialog
import com.ourspace.app.ui.components.CuteTextField
import com.ourspace.app.ui.components.GlassCard
import com.ourspace.app.ui.components.HeartsOverlay
import com.ourspace.app.ui.components.PillTag
import com.ourspace.app.ui.components.SectionTitle
import com.ourspace.app.ui.theme.LocalCute
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream

fun isBilibiliUrl(u: String): Boolean = Bili.isBiliUrl(u)

fun isDirectMediaUrl(u: String): Boolean {
    val s = u.lowercase().substringBefore("?").substringBefore("#")
    return (s.startsWith("http://") || s.startsWith("https://")) &&
        (s.endsWith(".mp4") || s.endsWith(".webm") || s.endsWith(".m3u8") || s.endsWith(".mkv") || s.endsWith(".mov"))
}

fun quickHashSig(ctx: Context, uri: Uri): String {
    return try {
        val cr = ctx.contentResolver
        var size = 0L
        var name = ""
        cr.query(uri, null, null, null, null)?.use { cur ->
            if (cur.moveToFirst()) {
                val si = cur.getColumnIndex(OpenableColumns.SIZE)
                val ni = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (si >= 0) size = cur.getLong(si)
                if (ni >= 0) name = cur.getString(ni) ?: ""
            }
        }
        val md = java.security.MessageDigest.getInstance("SHA-256")
        cr.openInputStream(uri)?.use { ins ->
            val buf = ByteArray(1024 * 1024)
            val n = ins.read(buf)
            if (n > 0) md.update(buf, 0, n)
        }
        val h = md.digest().take(6).joinToString("") { "%02x".format(it) }
        "${size}_$h|$name"
    } catch (e: Exception) {
        "unknown"
    }
}

@OptIn(UnstableApi::class)
private fun biliHttpFactory(): DefaultHttpDataSource.Factory =
    DefaultHttpDataSource.Factory()
        .setDefaultRequestProperties(mapOf("Referer" to Bili.REFERER, "User-Agent" to Bili.UA))
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(15000)
        .setReadTimeoutMs(20000)

@Composable
fun CinemaScreen(repo: SpaceRepository, onEnterRoom: () -> Unit) {
    val c = LocalCute.current
    val ctx = LocalContext.current
    val state by repo.state.collectAsState()
    var url by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var resolving by remember { mutableStateOf(false) }
    var ratingRecord by remember { mutableStateOf<FilmRecord?>(null) }
    var cardPreview by remember { mutableStateOf<FilmRecord?>(null) }
    var score by remember { mutableStateOf(0) }
    var note by remember { mutableStateOf("") }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            error = ""
            repo.startLiveLocalVideoRoom(uri) { ok -> if (ok) onEnterRoom() }
        }
    }
    // Android 13+ 需要通知权限，才能用系统通知提醒对方“电影开始了”
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            try {
                notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (_: Exception) {
            }
        }
    }

    CuteBackground {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 110.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("双人影院", color = c.text, fontSize = 21.sp, fontWeight = FontWeight.Black)
                    Text("同一部电影，同一秒心动 🎬", color = c.sub, fontSize = 12.sp)
                }
                Text("🎬", fontSize = 30.sp)
            }

            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth(), padding = 18.dp) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("🍿", fontSize = 36.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("一起看一部电影吧", color = c.text, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "支持 B 站视频链接（BV 号 / av 号 / b23.tv 短链 / 分享口令）、MP4 / WebM / m3u8 直链、以及你手机里的本地视频。\n" +
                            "本地视频是「实时同看」：你一点开始播放，画面就边播边加密传过去，对方实时同步播放，没有下载等待；播放 / 暂停 / 拖动 / 倍速全程同步。",
                        color = c.sub, fontSize = 12.sp, lineHeight = 19.sp, textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(14.dp))
                    CuteTextField(
                        value = url, onValueChange = { url = it.trim(); error = "" },
                        label = "视频链接（B 站 / 直链）", placeholder = "粘贴 B 站链接，或 https://....mp4",
                        trailing = {
                            Text("粘贴", color = c.primaryDeep, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable {
                                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    url = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim() ?: ""
                                }.padding(10.dp))
                        }
                    )
                    Spacer(Modifier.height(10.dp))
                    CuteTextField(value = title, onValueChange = { title = it.take(30) }, label = "电影名称（选填，B 站会自动读取标题）", placeholder = "比如：今晚一起看的那部")
                    if (error.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(error, color = Color(0xFFE05575), fontSize = 12.sp, modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CuteButton(
                            if (resolving) "解析中…" else "创建观影房间",
                            enabled = !resolving,
                            onClick = {
                                when {
                                    url.isEmpty() -> error = "先贴一个视频链接，或者选本地视频～"
                                    Bili.isBiliUrl(url) -> {
                                        resolving = true
                                        error = ""
                                        repo.scope.launch {
                                            when (val r = Bili.resolve(url)) {
                                                is Bili.Result.Ok -> {
                                                    val info = r.info
                                                    repo.filmOp {
                                                        it.copy(active = true, title = title.ifBlank { info.title }, url = info.canonicalUrl,
                                                            kind = "bili", playing = false, posMs = 0, anchorTs = System.currentTimeMillis(),
                                                            speed = 1f, ended = false, fileSig = "", videoId = "", videoHash = "", videoSize = 0, videoOwner = repo.myId)
                                                    }
                                                    resolving = false
                                                    onEnterRoom()
                                                }
                                                is Bili.Result.Fail -> {
                                                    resolving = false
                                                    error = r.reason
                                                }
                                            }
                                        }
                                    }
                                    !isDirectMediaUrl(url) -> error = "支持 B 站链接（BV/av/b23.tv）或 mp4 / webm / m3u8 直链；其他网页链接无法播放"
                                    else -> {
                                        val name = title.ifBlank { url.substringBefore("?").substringAfterLast("/").ifEmpty { "我们的电影" } }
                                        repo.filmOp {
                                            it.copy(active = true, title = name, url = url, kind = "url",
                                                playing = false, posMs = 0, anchorTs = System.currentTimeMillis(), speed = 1f,
                                                ended = false, fileSig = "", videoId = "", videoHash = "", videoSize = 0, videoOwner = repo.myId)
                                        }
                                        onEnterRoom()
                                    }
                                }
                            },
                            icon = "💞", modifier = Modifier.weight(1.3f)
                        )
                        CuteButton("选本地视频", {
                            try {
                                filePicker.launch(arrayOf("video/*"))
                            } catch (e: Exception) {
                                error = "没有找到文件选择器"
                            }
                        }, icon = "📂", gradient = false, modifier = Modifier.weight(1f))
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            GlassCard(Modifier.fillMaxWidth(), padding = 14.dp) {
                Row(verticalAlignment = Alignment.Top) {
                    Text("📺", fontSize = 16.sp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "关于 B 站：通过 B 站公开网页接口解析普通视频播放地址（无需登录），两台手机各自解析后联网同步播放；" +
                            "需要大会员 / 付费 / 登录 / 地区限制的视频会提示失败原因，不会绕过限制。\n" +
                        "关于本地视频：实时同看模式——你选好视频点「开始播放」，分片会边播边加密传过去，对方马上同步看到画面（需要双方 App 都在线；对方晚点打开 App 时，只要你还在播放，也能立刻接着看）。",
                        color = c.sub, fontSize = 11.sp, lineHeight = 17.sp
                    )
                }
            }

            // ---- 观影记录 ----
            val history = state.filmHistory.sortedByDescending { it.ts }
            Spacer(Modifier.height(14.dp))
            SectionTitle("一起看过的电影", "🎞️")
            Spacer(Modifier.height(8.dp))
            if (history.isEmpty()) {
                GlassCard(Modifier.fillMaxWidth(), padding = 16.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("🎥", fontSize = 24.sp)
                        Spacer(Modifier.width(10.dp))
                        Text("还没有观影记录，看过的电影会自动记录在这里，还能打分和留言哦～", color = c.sub, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                }
            } else {
                history.forEach { r ->
                    val myId = repo.myId
                    GlassCard(Modifier.fillMaxWidth().padding(bottom = 8.dp), padding = 14.dp) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("🎬", fontSize = 20.sp)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(r.title, color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${r.date} · 时长 ${r.durationSec / 60} 分钟", color = c.sub, fontSize = 11.sp)
                                }
                                CuteButton("打分", {
                                    ratingRecord = r
                                    score = r.scores[myId] ?: 0
                                    note = r.notes[myId] ?: ""
                                }, icon = "⭐", gradient = false, small = true)
                            }
                            val myScore = r.scores[myId] ?: 0
                            val pScore = r.scores[repo.partnerIdFlow.value] ?: 0
                            if (myScore > 0 || pScore > 0) {
                                Spacer(Modifier.height(6.dp))
                                Text("我：${"⭐".repeat(myScore)}${if (myScore == 0) "未评" else ""}   TA：${"⭐".repeat(pScore)}${if (pScore == 0) "未评" else ""}", color = c.accent, fontSize = 12.sp)
                            }
                            r.notes[myId]?.takeIf { it.isNotEmpty() }?.let { Text("我的留言：$it", color = c.sub, fontSize = 11.sp) }
                            r.notes[repo.partnerIdFlow.value]?.takeIf { it.isNotEmpty() }?.let { Text("TA 的留言：$it", color = c.sub, fontSize = 11.sp) }
                            Spacer(Modifier.height(6.dp))
                            CuteButton("🎴 预览 / 分享纪念卡", { cardPreview = r }, gradient = false, small = true)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }

    cardPreview?.let { rec ->
        FilmCardPreviewDialog(repo, rec, onDismiss = { cardPreview = null })
    }

    ratingRecord?.let { r ->
        CuteDialog(
            title = "给《${r.title}》打分", emoji = "⭐", confirmText = "保存", dismissText = "取消",
            onConfirm = {
                repo.rateFilm(r.id, score.takeIf { it > 0 }, note.trim())
                ratingRecord = null
            },
            onDismiss = { ratingRecord = null }
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    (1..5).forEach { i ->
                        Text(if (i <= score) "⭐" else "☆", fontSize = 26.sp,
                            modifier = Modifier.clickable { score = i }.padding(2.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                CuteTextField(value = note, onValueChange = { note = it.take(60) }, label = "观影留言（选填）")
            }
        }
    }
}

/** 从正在看的视频里抓一帧，给观影纪念卡当封面（本地文件 / mp4 直链可行；抓不到返回 null） */
fun grabVideoFrame(ctx: Context, uri: Uri?, posMs: Long): Bitmap? {
    if (uri == null) return null
    val r = MediaMetadataRetriever()
    return try {
        when (uri.scheme) {
            "content", "file", "android.resource" -> r.setDataSource(ctx, uri)
            else -> r.setDataSource(uri.toString(), mapOf("User-Agent" to "Mozilla/5.0 (Linux; Android 13) OurSpace"))
        }
        // 多试几个时间点：当前进度 → 4 秒 → 1 秒 → 开头
        val tries = longArrayOf(posMs.coerceAtLeast(1500L) * 1000, 4_000_000L, 1_000_000L, 0L)
        var bmp: Bitmap? = null
        for (t in tries) {
            bmp = r.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            if (bmp != null) break
        }
        bmp ?: r.frameAtTime
    } catch (e: Exception) {
        null
    } finally {
        try { r.release() } catch (_: Exception) { }
    }
}

/** 观影纪念卡：深空票根风，上面是这部电影的剧照（抓到的画面），下面是片名 / 日期 / 两个人的评分 / 留言 */
/** 观影纪念卡：按参考图做的「奶油白 × 雾蓝」星空票根风（中间是这部电影的剧照） */
fun renderFilmCard(repo: SpaceRepository, r: FilmRecord): Bitmap {
    val w = 1024
    val h = 1536
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val serif = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
    val serifBold = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    val serifItalic = Typeface.create(Typeface.SERIF, Typeface.ITALIC)

    fun sparkle(cx: Float, cy: Float, rad: Float, color: Int) {
        val ga = ((color ushr 24) * 0.32f).toInt().coerceIn(0, 255)
        val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        glow.color = (ga shl 24) or (color and 0x00FFFFFF)
        canvas.drawCircle(cx, cy, rad * 1.5f, glow)
        val sp = Paint(Paint.ANTI_ALIAS_FLAG)
        sp.color = color
        val inner = rad * 0.17f
        val path = Path()
        path.moveTo(cx, cy - rad)
        path.quadTo(cx + inner, cy - inner, cx + rad, cy)
        path.quadTo(cx + inner, cy + inner, cx, cy + rad)
        path.quadTo(cx - inner, cy + inner, cx - rad, cy)
        path.quadTo(cx - inner, cy - inner, cx, cy - rad)
        path.close()
        canvas.drawPath(path, sp)
    }

    fun arc(cx: Float, cy: Float, rx: Float, ry: Float, start: Float, sweep: Float, color: Int, width: Float) {
        val ap = Paint(Paint.ANTI_ALIAS_FLAG)
        ap.style = Paint.Style.STROKE
        ap.strokeWidth = width
        ap.color = color
        canvas.drawArc(RectF(cx - rx, cy - ry, cx + rx, cy + ry), start, sweep, false, ap)
    }

    fun text(txt: String, x: Float, y: Float, size: Float, color: Int, tf: Typeface, align: Paint.Align, spacing: Float = 0f) {
        val tp = Paint(Paint.ANTI_ALIAS_FLAG)
        tp.color = color
        tp.textSize = size
        tp.typeface = tf
        tp.textAlign = align
        tp.letterSpacing = spacing
        tp.setShadowLayer(size * 0.14f, 0f, 2f, 0x2E000000)
        canvas.drawText(txt, x, y, tp)
    }

    // ---------- 背景：奶油白 → 雾蓝 → 深蓝 → 浅云层 ----------
    p.shader = LinearGradient(
        0f, 0f, w.toFloat(), h.toFloat(),
        intArrayOf(0xFFF4EFE6.toInt(), 0xFFC4D0E8.toInt(), 0xFF7285BC.toInt(), 0xFF5B6DAA.toInt(), 0xFFCFD8EC.toInt()),
        floatArrayOf(0f, 0.24f, 0.52f, 0.78f, 1f), Shader.TileMode.CLAMP
    )
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
    p.shader = null
    // 柔光圆斑
    p.color = 0x55FFFFFF
    canvas.drawCircle(80f, 50f, 230f, p)
    p.color = 0x44FFFFFF
    canvas.drawCircle(930f, 130f, 280f, p)
    p.color = 0x30FFFFFF
    canvas.drawCircle(880f, 1400f, 230f, p)
    p.color = 0x26FFFFFF
    canvas.drawCircle(130f, 1270f, 190f, p)
    // 轨道弧线
    arc(900f, 110f, 340f, 260f, 100f, 190f, 0x55FFFFFF, 3f)
    arc(150f, 1360f, 350f, 300f, 250f, 160f, 0x44FFFFFF, 3f)
    arc(70f, 640f, 150f, 150f, 70f, 250f, 0x40FFFFFF, 3f)

    // ---------- 主卡（玻璃感深蓝卡面 + 白色细描边）+ 左侧票根缺口 ----------
    val cardRect = RectF(56f, 96f, 968f, 1456f)
    p.style = Paint.Style.FILL
    p.shader = LinearGradient(
        0f, 96f, 0f, 1456f,
        intArrayOf(0xF24E61A0.toInt(), 0xE6445794.toInt(), 0xD95A6CA6.toInt()),
        floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP
    )
    canvas.drawRoundRect(cardRect, 64f, 64f, p)
    p.shader = null
    p.style = Paint.Style.STROKE
    p.strokeWidth = 3.5f
    p.color = 0x88FFFFFF.toInt()
    canvas.drawRoundRect(cardRect, 64f, 64f, p)
    canvas.drawArc(RectF(16f, 1150f, 96f, 1230f), -90f, 180f, false, p)
    p.style = Paint.Style.FILL

    // ---------- 顶部：SHARED MOMENT + 手写文案 ----------
    sparkle(146f, 180f, 30f, 0xF2FFFFFF.toInt())
    text("SHARED", 214f, 170f, 40f, 0xF2FFFFFF.toInt(), serif, Paint.Align.LEFT, 0.22f)
    text("MOMENT", 214f, 222f, 40f, 0xF2FFFFFF.toInt(), serif, Paint.Align.LEFT, 0.22f)
    p.style = Paint.Style.STROKE
    p.strokeWidth = 2.5f
    p.color = 0x88FFFFFF.toInt()
    canvas.drawLine(486f, 196f, 660f, 196f, p)
    p.style = Paint.Style.FILL
    sparkle(692f, 196f, 13f, 0xCCFFFFFF.toInt())
    text("Any video,", 766f, 176f, 40f, 0xF2FFFFFF.toInt(), serifItalic, Paint.Align.LEFT)
    text("with you.", 792f, 232f, 40f, 0xF2FFFFFF.toInt(), serifItalic, Paint.Align.LEFT)
    sparkle(912f, 276f, 17f, 0xE6FFFFFF.toInt())

    // ---------- 剧照（播放框） ----------
    val still = RectF(96f, 372f, 928f, 892f)
    p.color = 0x40102048
    canvas.drawRoundRect(still, 56f, 56f, p)
    val frame = repo.filmFrame(r.id)
    val sc0 = canvas.save()
    canvas.clipPath(Path().apply { addRoundRect(still, 56f, 56f, Path.Direction.CW) })
    if (frame != null) {
        val iw = frame.width.toFloat().coerceAtLeast(1f)
        val ih = frame.height.toFloat().coerceAtLeast(1f)
        val sc = maxOf(still.width() / iw, still.height() / ih)
        val dw = iw * sc
        val dh = ih * sc
        val left = still.centerX() - dw / 2f
        val top = still.centerY() - dh / 2f
        canvas.drawBitmap(frame, Rect(0, 0, frame.width, frame.height), RectF(left, top, left + dw, top + dh), Paint(Paint.FILTER_BITMAP_FLAG))
    } else {
        val tp = Paint(Paint.ANTI_ALIAS_FLAG)
        tp.color = 0x99FFFFFF.toInt()
        tp.textSize = 110f
        tp.textAlign = Paint.Align.CENTER
        canvas.drawText("🎬", still.centerX(), still.centerY() + 24f, tp)
    }
    canvas.restoreToCount(sc0)
    p.color = 0x1AFFFFFF
    canvas.drawRoundRect(still, 56f, 56f, p)
    p.style = Paint.Style.STROKE
    p.strokeWidth = 4f
    p.color = 0xCCFFFFFF.toInt()
    canvas.drawRoundRect(still, 56f, 56f, p)
    // 取景角标（左上 / 左下）
    p.strokeWidth = 4.5f
    canvas.drawLine(128f, 404f, 182f, 404f, p)
    canvas.drawLine(128f, 404f, 128f, 458f, p)
    canvas.drawLine(128f, 860f, 182f, 860f, p)
    canvas.drawLine(128f, 860f, 128f, 806f, p)
    // 中间半透明播放键
    p.color = 0x3DFFFFFF
    p.style = Paint.Style.FILL
    canvas.drawCircle(still.centerX(), still.centerY(), 58f, p)
    p.style = Paint.Style.STROKE
    p.strokeWidth = 3f
    p.color = 0xCCFFFFFF.toInt()
    canvas.drawCircle(still.centerX(), still.centerY(), 58f, p)
    p.style = Paint.Style.FILL
    val tri = Path().apply {
        moveTo(still.centerX() - 14f, still.centerY() - 22f)
        lineTo(still.centerX() + 26f, still.centerY())
        lineTo(still.centerX() - 14f, still.centerY() + 22f)
        close()
    }
    p.color = 0xE6FFFFFF.toInt()
    canvas.drawPath(tri, p)
    sparkle(904f, 348f, 42f, 0xF2FFFFFF.toInt())

    // ---------- 波形 + 片名 ----------
    val bars = floatArrayOf(16f, 30f, 46f, 24f, 56f, 34f, 18f, 42f, 26f, 14f)
    p.color = 0xF2FFFFFF.toInt()
    bars.forEachIndexed { i, bh ->
        val bx = 122f + i * 15f
        canvas.drawRoundRect(RectF(bx, 1000f - bh / 2f, bx + 7f, 1000f + bh / 2f), 4f, 4f, p)
    }
    p.style = Paint.Style.STROKE
    p.strokeWidth = 3f
    p.color = 0x99FFFFFF.toInt()
    canvas.drawLine(304f, 960f, 304f, 1040f, p)
    val rawTitle = r.title.ifBlank { "我们的电影" }
    val title = if (rawTitle.length > 16) rawTitle.take(16) + "…" else rawTitle
    text(title, 344f, 1012f, if (title.length > 9) 34f else 46f, 0xF6FFFFFF.toInt(), serifBold, Paint.Align.LEFT)
    canvas.drawLine(344f, 1040f, 846f, 1040f, p)
    p.style = Paint.Style.FILL
    sparkle(878f, 1040f, 16f, 0xE6FFFFFF.toInt())

    // 留言
    val myId = repo.myId
    val pId = repo.partnerIdFlow.value
    val myName = repo.state.value.profiles[myId]?.nickname ?: "我"
    val pName = pId?.let { repo.state.value.profiles[it]?.nickname } ?: "TA"
    val myS = r.scores[myId] ?: 0
    val pS = r.scores[pId] ?: 0
    val notes = listOfNotNull(r.notes[myId]?.takeIf { it.isNotEmpty() }, r.notes[pId]?.takeIf { it.isNotEmpty() }).joinToString("  ·  ")
    if (notes.isNotEmpty()) {
        text("“${notes.take(16)}”", 344f, 1102f, 32f, 0xDDFFFFFF.toInt(), serifItalic, Paint.Align.LEFT)
    }

    // ---------- WATCHED WITH / BY 两个胶囊 ----------
    p.style = Paint.Style.STROKE
    p.strokeWidth = 3.5f
    p.color = 0xCCFFFFFF.toInt()
    canvas.drawCircle(146f, 1180f, 12f, p)
    canvas.drawArc(RectF(122f, 1198f, 170f, 1240f), 200f, 140f, false, p)
    text("WATCHED WITH", 188f, 1190f, 26f, 0xCCFFFFFF.toInt(), serif, Paint.Align.LEFT, 0.14f)
    val lPill = RectF(110f, 1224f, 566f, 1302f)
    p.style = Paint.Style.FILL
    p.color = 0x2EFFFFFF
    canvas.drawRoundRect(lPill, 39f, 39f, p)
    p.style = Paint.Style.STROKE
    p.strokeWidth = 3f
    p.color = 0x88FFFFFF.toInt()
    canvas.drawRoundRect(lPill, 39f, 39f, p)
    val names = listOf(myName, pName).filter { it.isNotBlank() }.joinToString(" & ").ifBlank { "我们" }
    text(names.take(12), lPill.centerX(), lPill.centerY() + 11f, 32f, 0xF2FFFFFF.toInt(), serif, Paint.Align.CENTER)
    canvas.drawLine(606f, 1224f, 606f, 1302f, p)
    // 心形 + BY
    val hp = Path().apply {
        moveTo(676f, 1194f)
        cubicTo(662f, 1178f, 640f, 1182f, 640f, 1200f)
        cubicTo(640f, 1214f, 660f, 1222f, 676f, 1236f)
        cubicTo(692f, 1222f, 712f, 1214f, 712f, 1200f)
        cubicTo(712f, 1182f, 690f, 1178f, 676f, 1194f)
        close()
    }
    canvas.drawPath(hp, p)
    text("BY", 730f, 1190f, 26f, 0xCCFFFFFF.toInt(), serif, Paint.Align.LEFT, 0.24f)
    val rPill = RectF(640f, 1224f, 914f, 1302f)
    p.style = Paint.Style.FILL
    p.color = 0x2EFFFFFF
    canvas.drawRoundRect(rPill, 39f, 39f, p)
    p.style = Paint.Style.STROKE
    p.color = 0x88FFFFFF.toInt()
    canvas.drawRoundRect(rPill, 39f, 39f, p)
    val scoreTxt = if (myS <= 0 && pS <= 0) "还没打分" else "⭐${if (myS > 0) myS else "-"}  ⭐${if (pS > 0) pS else "-"}"
    text(scoreTxt, rPill.centerX(), rPill.centerY() + 11f, 30f, 0xF2FFFFFF.toInt(), serif, Paint.Align.CENTER)

    // ---------- 分隔线 + DATE ----------
    p.style = Paint.Style.STROKE
    p.strokeWidth = 2.5f
    p.color = 0x66FFFFFF.toInt()
    canvas.drawLine(110f, 1342f, 914f, 1342f, p)
    p.strokeWidth = 3.5f
    p.color = 0xCCFFFFFF.toInt()
    canvas.drawRoundRect(RectF(122f, 1378f, 174f, 1430f), 10f, 10f, p)
    canvas.drawLine(122f, 1392f, 174f, 1392f, p)
    canvas.drawLine(136f, 1370f, 136f, 1384f, p)
    canvas.drawLine(160f, 1370f, 160f, 1384f, p)
    p.style = Paint.Style.FILL
    text("DATE", 198f, 1394f, 26f, 0xCCFFFFFF.toInt(), serif, Paint.Align.LEFT, 0.2f)
    text(r.date.replace("-", " - "), 198f, 1440f, 40f, 0xF6FFFFFF.toInt(), serif, Paint.Align.LEFT, 0.06f)
    text("Good Times,", 676f, 1392f, 42f, 0xF2FFFFFF.toInt(), serifItalic, Paint.Align.LEFT)
    text("Always.", 726f, 1446f, 42f, 0xF2FFFFFF.toInt(), serifItalic, Paint.Align.LEFT)

    // ---------- 角落装饰 + 页脚 ----------
    sparkle(150f, 1352f, 14f, 0xE6FFFFFF.toInt())
    sparkle(100f, 1500f, 22f, 0xD9FFFFFF.toInt())
    sparkle(922f, 520f, 15f, 0xD9FFFFFF.toInt())
    val fp = Paint(Paint.ANTI_ALIAS_FLAG)
    fp.color = 0xB32A3A66.toInt()
    fp.textSize = 26f
    fp.textAlign = Paint.Align.CENTER
    fp.typeface = serif
    fp.letterSpacing = 0.12f
    canvas.drawText("OurSpace · 一起看过的电影", w / 2f, 1512f, fp)
    return bmp
}

fun shareBitmap(ctx: Context, bmp: Bitmap, fileName: String) {
    try {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        val f = File(dir, fileName)
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(i, "分享纪念卡"))
    } catch (e: Exception) {
        com.ourspace.app.ui.components.mainToast(ctx, "分享失败：${e.message}")
    }
}

/** 观影纪念卡预览：先生成卡片看效果，满意再分享 / 保存（没有剧照的旧记录会先按链接补抓一帧） */
@Composable
fun FilmCardPreviewDialog(repo: SpaceRepository, r: FilmRecord, onDismiss: () -> Unit) {
    val c = LocalCute.current
    val ctx = LocalContext.current
    var bitmap by remember(r.id) { mutableStateOf<Bitmap?>(null) }
    var loading by remember(r.id) { mutableStateOf(true) }
    var note by remember(r.id) { mutableStateOf("") }

    LaunchedEffect(r.id) {
        loading = true
        note = ""
        // 先把缺的画面补上（有就跳过）
        var frame = repo.filmFrame(r.id)
        if (frame == null) {
            // 这一帧可能是对方手机上抓的：等它通过 blob 通道传过来（最多 6 秒）
            repo.requestBlobIfMissing(repo.frameBlobId(r.id))
            for (i in 0 until 12) {
                delay(500)
                frame = repo.filmFrame(r.id)
                if (frame != null) break
            }
        }
        if (frame == null && r.url.isNotBlank()) {
            val midMs = (r.durationSec * 1000 / 2).coerceAtLeast(2000)
            val grabbed = withContext(Dispatchers.IO) {
                grabVideoFrame(ctx, runCatching { Uri.parse(r.url) }.getOrNull(), midMs)
            }
            if (grabbed != null) {
                repo.saveFilmFrame(r.id, grabbed)
                frame = grabbed
            } else {
                note = "这次没抓到视频画面，先用 🎬 占位（下次观影会自动留一帧）"
            }
        }
        bitmap = withContext(Dispatchers.Default) { renderFilmCard(repo, r) }
        loading = false
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().padding(14.dp).imePadding(), contentAlignment = Alignment.Center) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .clip(RoundedCornerShape(24.dp)).background(c.card)
                    .padding(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("🎴 观影纪念卡 · 预览", color = c.text, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text("✕", color = c.sub, fontSize = 16.sp, modifier = Modifier.clip(CircleShape).clickable { onDismiss() }.padding(6.dp))
                }
                Spacer(Modifier.height(8.dp))
                val bmp = bitmap
                if (loading || bmp == null) {
                    Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(18.dp)).background(c.primary.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                        Text("正在生成…", color = c.sub, fontSize = 13.sp)
                    }
                } else {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "观影纪念卡",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                    )
                }
                if (note.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(note, color = c.sub, fontSize = 11.sp, lineHeight = 16.sp)
                }
                Spacer(Modifier.height(12.dp))
                val bmp2 = bitmap
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CuteButton("分享 / 保存这张卡", {
                        if (bmp2 != null) {
                            try { shareBitmap(ctx, bmp2, "film_card_${r.id}.png") } catch (e: Exception) { note = "分享失败：${e.message}" }
                        }
                    }, icon = "📤", small = true, enabled = bmp2 != null)
                    CuteButton("关闭", onDismiss, gradient = false, small = true)
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
fun CinemaRoomScreen(repo: SpaceRepository, onExit: () -> Unit) {
    val c = LocalCute.current
    val ctx = LocalContext.current
    val view = LocalView.current
    val state by repo.state.collectAsState()
    val room = state.filmRoom
    val myId = repo.myId
    val partner = repo.partnerProfile()
    val partnerOnline by repo.partnerOnline.collectAsState()
    val partnerBuffering by repo.partnerBuffering.collectAsState()
    val tick by repo.inviteTick.collectAsState()
    val partnerBufferingNow = tick - partnerBuffering < 8000
    var fullscreen by remember { mutableStateOf(false) }
    var showExitDialog by remember { mutableStateOf(false) }
    var showRateDialog by remember { mutableStateOf(false) }
    var cardRec by remember { mutableStateOf<FilmRecord?>(null) }
    var rateScore by remember { mutableStateOf(0) }
    var rateNote by remember { mutableStateOf("") }
    var showDanmaku by remember { mutableStateOf(true) }
    var chatText by remember { mutableStateOf("") }
    var dmText by remember { mutableStateOf("") }
    var pokeTrigger by remember { mutableStateOf(0) }
    var showPoke by remember { mutableStateOf(false) }

    // 视频通话（WebRTC）：默认不采集，用户点了才申请权限；WebRTC 出问题也不能把影院带崩
    val callFlow = remember {
        runCatching { repo.call.state }.getOrElse {
            kotlinx.coroutines.flow.MutableStateFlow(com.ourspace.app.sync.CallManager.Ui())
        }
    }
    val callState by callFlow.collectAsState()
    val camPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) runCatching { repo.call.setCam(true) } else repo.toasts.tryEmit("没有摄像头权限，打不开视频")
    }
    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) runCatching { repo.call.setMic(true) } else repo.toasts.tryEmit("没有麦克风权限，打不开语音")
    }
    DisposableEffect(Unit) {
        onDispose { runCatching { repo.call.hangUp() } }
    }

    val isLive = room.kind == "local" && room.videoId.startsWith(LiveConst.PREFIX)
    val isLiveOwner = isLive && room.videoOwner == myId

    val exo = remember {
        val httpFactory = biliHttpFactory()
        val baseDataSource = DefaultDataSource.Factory(ctx, httpFactory)
        val routedFactory = DataSource.Factory {
            val r = repo.state.value.filmRoom
            if (r.kind == "local" && r.videoId.startsWith(LiveConst.PREFIX) && r.videoOwner != repo.myId) {
                LiveStreamDataSource(repo)
            } else {
                baseDataSource.createDataSource()
            }
        }
        // 缓冲分档：直链 / 本地文件网络可控，给大一点；实时同看是弱网边播边传，给小一点更跟手
        // ⚠️ Media3 要求 minBufferMs >= bufferForPlaybackMs 且 >= bufferForPlaybackAfterRebufferMs，
        //    否则 setBufferDurationsMs 会直接抛 IllegalArgumentException（v1.3.15~1.3.22 一进影院就闪退的原因）
        val live = room.kind == "local" && room.videoId.startsWith(LiveConst.PREFIX)
        val loadControl = try {
            if (live) {
                DefaultLoadControl.Builder().setBufferDurationsMs(3000, 15000, 1500, 3000).build()
            } else {
                DefaultLoadControl.Builder().setBufferDurationsMs(5000, 30000, 2500, 5000).build()
            }
        } catch (e: Throwable) {
            DefaultLoadControl.Builder().build()
        }
        ExoPlayer.Builder(ctx)
            .setMediaSourceFactory(DefaultMediaSourceFactory(routedFactory))
            .setLoadControl(loadControl)
            .build()
    }
    var playing by remember { mutableStateOf(false) }
    var posMs by remember { mutableStateOf(0L) }
    var durMs by remember { mutableStateOf(0L) }
    /** 真正在播放的累计时长（只统计 isPlaying 的时间），用来显示「已看」和写进观影记录 */
    var watchMs by remember { mutableStateOf(0L) }
    /** 循环回卷标记：到片尾就把房间进度归零，两边一起从头再来 */
    var looped by remember { mutableStateOf(false) }
    /** 已抓到的最接近「影片正中」的一帧（纪念卡封面要用） */
    var bestFrameGap by remember { mutableStateOf(Long.MAX_VALUE) }
    /** 只有用户自己点了「结束并记录」才置 true —— 「观看完成」卡片只看这个，不看房间里的历史结束标记 */
    var endedLocally by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var playerReady by remember { mutableStateOf(false) }
    var loadedKey by remember { mutableStateOf("") }
    var lastAppliedVersion by remember { mutableStateOf(-1L) }
    var prevRoom by remember { mutableStateOf(room) }
    var localPickedUri by remember { mutableStateOf("") }
    var localSigMismatch by remember { mutableStateOf(false) }
    var biliLoading by remember { mutableStateOf(false) }
    var biliError by remember { mutableStateOf("") }
    var biliQuality by remember { mutableStateOf("") }
    var biliPlayUrl by remember { mutableStateOf("") }
    var biliRetry by remember { mutableStateOf(0) }
    var streamRetry by remember { mutableStateOf(0) }
    // 观影纪念卡的封面画面：播放过程中顺手抓一帧留着
    var capturedFrame by remember { mutableStateOf<Bitmap?>(null) }
    val captureUri: Uri? = when {
        room.kind == "bili" -> if (biliPlayUrl.isNotEmpty()) Uri.parse(biliPlayUrl) else null
        room.kind == "local" -> when {
            room.videoId.startsWith(LiveConst.PREFIX) -> if (room.videoOwner == myId && room.url.isNotEmpty()) Uri.parse(room.url) else null
            localPickedUri.isNotEmpty() -> Uri.parse(localPickedUri)
            else -> null
        }
        else -> if (room.url.isNotEmpty()) Uri.parse(room.url) else null
    }

    val localPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val sig = quickHashSig(ctx, uri)
            localPickedUri = uri.toString()
            localSigMismatch = room.fileSig.isNotEmpty() && sig.substringBefore("|") != room.fileSig.substringBefore("|")
        }
    }

    // 「我这边看完了」：幂等，只写自己这一票，**不动播放状态**（对方还在看就让他继续看 / 继续循环）
    fun markIEnded() {
        val cur = repo.state.value.filmRoom
        if (!cur.active || cur.endedBy.contains(myId)) return
        repo.filmOp { it.copy(endedBy = (it.endedBy + myId).distinct()) }
    }

    // 播放器事件
    DisposableEffect(exo) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                playing = playbackState == Player.STATE_READY && exo.playWhenReady
                buffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) playerReady = true
                if (playbackState == Player.STATE_ENDED) {
                    // 播完不弹「观看完成」，直接从头循环（repeatMode=REPEAT_MODE_ONE 正常不会走到这里，
                    // 这里兜底：万一循环没生效就自己 seek 回开头继续播）
                    runCatching {
                        exo.seekTo(0)
                        exo.play()
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (room.kind == "bili") {
                    biliError = "B 站视频播放失败：${error.errorCodeName}（链接可能已过期，点重试重新解析）"
                }
                if (room.kind == "local" && room.videoId.startsWith(LiveConst.PREFIX)) {
                    // 实时流等待超时等：清空已加载标记并重新加载（对方重新点播放/上线后会继续传）
                    loadedKey = ""
                    streamRetry++
                }
            }
        }
        exo.addListener(listener)
        onDispose {
            exo.removeListener(listener)
            repo.livePlayback = null
            repo.cinemaFullscreen.value = false
            try {
                exo.release()
            } catch (e: Exception) {
            }
        }
    }

    // 缓冲时通知对方（对方会显示“TA 缓冲中…”）
    LaunchedEffect(buffering) {
        if (buffering && room.active) repo.sync.sendRoom("buffering")
    }

    // 播完直接循环（实时同看是边收边播，不能循环，否则会反复重启流）
    LaunchedEffect(exo, room.kind, room.videoId) {
        runCatching {
            exo.repeatMode = if (room.kind == "local" && room.videoId.startsWith(LiveConst.PREFIX)) {
                Player.REPEAT_MODE_OFF
            } else {
                Player.REPEAT_MODE_ONE
            }
        }
    }

    // 按房间类型准备播放源
    LaunchedEffect(room.active, room.kind, room.url, room.videoId, localPickedUri, biliRetry, streamRetry) {
        if (!room.active) return@LaunchedEffect
        when (room.kind) {
            "bili" -> {
                val key = "bili:${room.url}"
                if (loadedKey == key) return@LaunchedEffect
                biliLoading = true
                biliError = ""
                when (val r = Bili.resolve(room.url)) {
                    is Bili.Result.Ok -> {
                        biliLoading = false
                        biliQuality = r.info.quality
                        biliPlayUrl = r.info.playUrl
                        loadedKey = key
                        try {
                            if (r.info.mpdXml.isNotEmpty()) {
                                val mpdFile = File(ctx.cacheDir, "bili_${r.info.bvid}_${r.info.cid}.mpd")
                                mpdFile.writeText(r.info.mpdXml)
                                val src = DashMediaSource.Factory(DefaultDataSource.Factory(ctx, biliHttpFactory()))
                                    .createMediaSource(MediaItem.fromUri(Uri.fromFile(mpdFile)))
                                exo.setMediaSource(src)
                            } else {
                                exo.setMediaItem(MediaItem.fromUri(r.info.playUrl))
                            }
                            exo.prepare()
                        } catch (e: Exception) {
                            biliError = "播放器加载失败：${e.message}"
                        }
                    }
                    is Bili.Result.Fail -> {
                        biliLoading = false
                        biliError = r.reason
                    }
                }
            }
            "local" -> {
                if (room.videoId.startsWith(LiveConst.PREFIX)) {
                    // 实时同看：发送端播本地原文件；接收端通过 LiveStreamDataSource 边收边播
                    val key = if (room.videoOwner == myId) "self:${room.url}" else "live:${room.videoId}"
                    if (loadedKey != key) {
                        loadedKey = key
                        try {
                            if (room.videoOwner == myId) {
                                exo.setMediaItem(MediaItem.fromUri(room.url))
                            } else {
                                exo.setMediaItem(MediaItem.fromUri("ourspace://live/${room.videoId}"))
                            }
                            exo.prepare()
                        } catch (e: Exception) {
                        }
                    }
                } else {
                    // 旧版房间：url 是对方的本地地址，只能自己选同一个文件
                    val src = localPickedUri
                    if (src.isNotEmpty() && loadedKey != src) {
                        loadedKey = src
                        try {
                            exo.setMediaItem(MediaItem.fromUri(src))
                            exo.prepare()
                        } catch (e: Exception) {
                        }
                    }
                }
            }
            else -> {
                if (room.url.isNotEmpty() && loadedKey != "url:${room.url}") {
                    loadedKey = "url:${room.url}"
                    try {
                        exo.setMediaItem(MediaItem.fromUri(room.url))
                        exo.prepare()
                    } catch (e: Exception) {
                    }
                }
            }
        }
    }

    // 播放过程中抓帧：留「最接近影片一半」的那一帧当纪念卡封面（以前是留最后一帧，导致封面总在结尾/片头）
    LaunchedEffect(room.active, captureUri, loadedKey) {
        if (!room.active || captureUri == null) return@LaunchedEffect
        while (repo.state.value.filmRoom.active && !repo.state.value.filmRoom.endedBy.contains(myId)) {
            delay(2500)
            val at = posMs
            val dur = durMs
            if (at > 1200) {
                val mid = if (dur > 0) dur / 2 else at
                val gap = kotlin.math.abs(at - mid)
                if (gap < bestFrameGap) {
                    val bmp = withContext(Dispatchers.IO) { grabVideoFrame(ctx, captureUri, at) }
                    if (bmp != null) {
                        capturedFrame = bmp
                        bestFrameGap = gap
                    }
                }
            }
        }
    }

    val iEnded = endedLocally && room.active
    val partnerEnded = room.endedBy.any { it != myId }
    val bothEnded = room.active && room.endedBy.contains(myId) && partnerEnded
    // 时间显示：有总时长就显示 进度/总长，拿不到总时长（实时同看等）就显示真实「已看」计时
    val timeLabel: String = if (durMs > 0) "${fmtTime(posMs)} / ${fmtTime(durMs)} · 已看 ${fmtTime(watchMs)}"
    else "已看 ${fmtTime(watchMs)}"

    // 双方都看完了：一次性写入观影记录（幂等），并补一张纪念卡要用的画面
    LaunchedEffect(bothEnded, room.active, room.title, room.url) {
        if (!bothEnded || !room.active) return@LaunchedEffect
        repo.filmOp { if (it.ended) it else it.copy(ended = true) }
        val title = room.title.ifBlank { "我们的电影" }
        val sec = (watchMs / 1000).takeIf { it > 0 } ?: (durMs / 1000).coerceAtLeast(0)
        val id = repo.ensureFilmRecord(title, room.url, sec, watchedBoth = true)
        if (!repo.filmFrameFile(id).exists()) {
            // 纪念卡封面取影片正中间那一帧（不是结尾）
            val at = if (durMs > 0) durMs / 2 else (durMs - 30_000).coerceAtLeast(1000)
            val bmp = capturedFrame ?: withContext(Dispatchers.IO) { grabVideoFrame(ctx, captureUri, at) }
            if (bmp != null) withContext(Dispatchers.IO) { repo.saveFilmFrame(id, bmp) }
        }
    }

    // 「重新播放」：清掉结束标记，两边一起从头看
    fun replayFilm() {
        endedLocally = false
        repo.filmOp {
            it.copy(
                ended = false, endedBy = emptyList(), posMs = 0,
                anchorTs = System.currentTimeMillis(), playing = true
            )
        }
        runCatching {
            exo.seekTo(0)
            exo.play()
        }
    }

    // 应用服务端权威状态（包括自己的操作）
    LaunchedEffect(room.version) {
        if (!room.active) {
            prevRoom = room
            return@LaunchedEffect
        }
        if (room.version == lastAppliedVersion) return@LaunchedEffect
        lastAppliedVersion = room.version
        val prev = prevRoom
        prevRoom = room
        // 对方操作了播放器：提醒我
        if (room.actor != myId && prev.version != room.version) {
            val hint = when {
                room.endedBy.any { it != myId } && !prev.endedBy.any { it != myId } ->
                    if (room.endedBy.contains(myId)) "你们一起看完啦 🎉" else "TA 已看完，等你 👍"
                room.ended && !prev.ended -> "TA 结束了这场观影 🍿"
                room.playing != prev.playing -> if (room.playing) "TA 继续播放了 ▶️" else "TA 暂停了播放 ⏸️"
                room.speed != prev.speed -> "TA 把倍速调成了 ${room.speed}x"
                kotlin.math.abs(room.posMs - prev.posMs) > 800 -> "TA 把进度拖到了 ${fmtTime(room.posMs)}"
                else -> null
            }
            if (hint != null) repo.toasts.tryEmit(hint)
        }
        val target = repo.currentFilmPosMs().coerceAtLeast(0)
        val diff = kotlin.math.abs(exo.currentPosition - target)
        // 只有「我自己操作的」或「明显是拖动（差 6 秒以上）」才立刻硬拽；
        // 自动对齐交给上面 500ms 的三层纠偏（否则对方每几秒重发一次状态就会抖一下）
        if (diff > 400 && (room.actor == myId || diff > 6000)) {
            runCatching { exo.seekTo(target) }
        }
        try {
            exo.setPlaybackSpeed(room.speed.coerceIn(0.25f, 3f))
            if (room.playing) exo.play() else exo.pause()
        } catch (e: Exception) {
        }
    }

    // 进影院先把上一轮残留的结束标记清掉，不然一开播就弹「观看完成」
    LaunchedEffect(Unit) {
        val r = repo.state.value.filmRoom
        if (r.active && (r.ended || r.endedBy.isNotEmpty())) {
            repo.filmOp { it.copy(ended = false, endedBy = emptyList(), playing = true) }
        }
    }

    // 我进入房间时告诉对方“我来啦”（创建者不需要）
    LaunchedEffect(room.active, room.url, room.videoId) {
        if (room.active && room.videoOwner != myId) {
            repo.sync.sendRoom("joined")
        }
    }

    // 进度轮询 + 漂移校准（三层：对齐不动 / 轻微偏差本地调速 / 落后太多才 seek，且要连续两次 + 5 秒冷却）
    // 以前是「每 500ms 只要差 >1.5s 就 seek」→ 弱网下越 seek 越缓冲、永远在卡
    var driftBadCount by remember { mutableStateOf(0) }
    var lastDriftSeekAt by remember { mutableStateOf(0L) }
    LaunchedEffect(room.active, room.playing, room.actor) {
        if (!room.active) return@LaunchedEffect
        while (repo.state.value.filmRoom.active) {
            val cur = repo.state.value.filmRoom
            posMs = exo.currentPosition.coerceAtLeast(0)
            durMs = exo.duration.takeIf { it in 1..(24L * 3600_000L) } ?: durMs
            // 真正在播放的时间才计入「已看」时长
            val isPlayingNow = runCatching { exo.isPlaying }.getOrDefault(false)
            if (isPlayingNow) watchMs += 500
            // 播到片尾 → 把房间进度归零，两边一起从头再循环（省得只有自己本地循环、对方被拉回来）
            if (durMs > 0 && cur.playing && posMs >= durMs - 700 && !looped) {
                looped = true
                repo.filmOp {
                    it.copy(posMs = 0, anchorTs = System.currentTimeMillis(), playing = true, ended = false)
                }
            }
            if (durMs > 0 && posMs < durMs / 2) looped = false
            // 主线程快照：实时同看的发送端在后台线程只读这个快照（ExoPlayer 不允许跨线程访问）
            repo.livePlayback = LivePlayback(posMs, durMs, exo.isPlaying)
            val baseSpeed = cur.speed.coerceIn(0.25f, 3f)
            val ready = exo.playbackState == Player.STATE_READY
            if (cur.playing && cur.actor != myId && ready && !buffering && !partnerBufferingNow) {
                val target = repo.currentFilmPosMs()
                val d = target - posMs
                val ad = kotlin.math.abs(d)
                when {
                    ad < 400 -> {
                        driftBadCount = 0
                        if (exo.playbackParameters.speed != baseSpeed) runCatching { exo.setPlaybackSpeed(baseSpeed) }
                    }
                    ad < 2500 -> {
                        // 轻微落后/超前：本地临时调一点点速度追（不写 room.speed，不影响对方，也不打断缓冲）
                        val k = (d / 2000f).coerceIn(-0.08f, 0.08f)
                        runCatching { exo.setPlaybackSpeed((baseSpeed * (1f + k)).coerceIn(0.25f, 3f)) }
                    }
                    else -> {
                        driftBadCount++
                        val now = System.currentTimeMillis()
                        if (driftBadCount >= 2 && now - lastDriftSeekAt > 5000) {
                            driftBadCount = 0
                            lastDriftSeekAt = now
                            runCatching { exo.seekTo(target) }
                        }
                    }
                }
            } else if (ready && exo.playbackParameters.speed != baseSpeed) {
                runCatching { exo.setPlaybackSpeed(baseSpeed) }
            }
            delay(500)
        }
    }

    LaunchedEffect(Unit) {
        repo.pokes.collect {
            pokeTrigger++
            showPoke = true
        }
    }
    LaunchedEffect(showPoke) {
        if (showPoke) {
            delay(2400)
            showPoke = false
        }
    }

    fun applyFullscreen(on: Boolean) {
        fullscreen = on
        repo.cinemaFullscreen.value = on
        val act = ctx as? Activity
        if (act != null) {
            act.requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            val controller = WindowCompat.getInsetsController(act.window, view)
            if (on) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    /**
     * 用户主动点「结束并记录」：标记我看完了 + 生成观影记录（一起看了多久用真实计时）
     * + 取影片正中间那一帧当纪念卡封面；不退出页面，接着显示「观看完成」卡片。
     */
    fun finishWatch() {
        endedLocally = true
        markIEnded()
        val both = room.endedBy.any { it != myId }
        val sec = (watchMs / 1000).takeIf { it > 0 } ?: (durMs / 1000).coerceAtLeast(0)
        val recId = repo.ensureFilmRecord(room.title.ifBlank { "我们的电影" }, room.url, sec, watchedBoth = both)
        val src = captureUri
        val at = if (durMs > 0) durMs / 2 else posMs
        val fallback = capturedFrame
        repo.scope.launch {
            try {
                val bmp = fallback ?: withContext(Dispatchers.IO) { grabVideoFrame(ctx, src, at) }
                if (bmp != null) repo.saveFilmFrame(recId, bmp)
            } catch (e: Exception) {
            }
        }
        try {
            exo.pause()
        } catch (e: Exception) {
        }
        showRateDialog = true
    }

    /** 真正离开这场观影（「返回双人世界」/ 对方结束了房间） */
    fun leaveRoom() {
        repo.filmOp { it.copy(active = false, playing = false, ended = true) }
        try {
            exo.pause()
        } catch (e: Exception) {
        }
        if (fullscreen) applyFullscreen(false)
        onExit()
    }

    DisposableEffect(Unit) {
        onDispose {
            val act = ctx as? Activity
            if (act != null) act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            val controller = act?.let { WindowCompat.getInsetsController(it.window, view) }
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    BackHandler(enabled = true) {
        if (fullscreen) applyFullscreen(false) else showExitDialog = true
    }

    LaunchedEffect(room.active) {
        if (!room.active) {
            if (fullscreen) applyFullscreen(false)
            onExit()
        }
    }

    // 切换房间时清理上一部实时视频的分片缓存
    LaunchedEffect(room.videoId) {
        if (room.active) repo.clearStreams(room.videoId)
    }

    val chatMsgs = state.messages.filter { it.type == "film" }.takeLast(60)
    val danmakuList = remember { mutableStateListOf<Pair<String, Long>>() }
    LaunchedEffect(Unit) {
        repo.danmaku.collect { m ->
            if (m.type == "danmaku" && m.text.isNotEmpty()) {
                danmakuList.add(m.text to System.currentTimeMillis())
                if (danmakuList.size > 8) danmakuList.removeAt(0)
            }
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            val cutoff = System.currentTimeMillis() - 8500
            danmakuList.removeAll { it.second < cutoff }
        }
    }

    @Composable
    fun OverlayContent() {
        when {
            room.kind == "bili" && biliLoading -> {
                Column(
                    Modifier.fillMaxSize().background(Color(0xE61A1428)),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                ) {
                    Text("📺", fontSize = 30.sp)
                    Text("正在解析 B 站视频…", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
                }
            }
            room.kind == "bili" && biliError.isNotEmpty() -> {
                Column(
                    Modifier.fillMaxSize().background(Color(0xE61A1428)).padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                ) {
                    Text("😢", fontSize = 28.sp)
                    Text(biliError, color = Color(0xFFFFD9E2), fontSize = 12.sp, textAlign = TextAlign.Center, lineHeight = 18.sp)
                    Spacer(Modifier.height(10.dp))
                    CuteButton("重新解析", { loadedKey = ""; biliRetry++ }, icon = "🔁", small = true)
                }
            }
            // 实时同看：发送端还没开始播放
            isLiveOwner && !room.playing && !playerReady -> {
                Column(
                    Modifier.fillMaxSize().background(Color(0xCC1A1428)).clickable {
                        try {
                            exo.play()
                        } catch (e: Exception) {
                        }
                    },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                ) {
                    Text("🎬", fontSize = 34.sp)
                    Text("准备就绪", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text("点这里开始播放，TA 那边会实时同步同看 💗", color = Color(0xFFFFD9E2), fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                    Spacer(Modifier.height(8.dp))
                    Text("▶ 开始一起看", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0x99FF6E9C)).padding(horizontal = 16.dp, vertical = 8.dp))
                }
            }
            // 实时同看：接收端等待首帧
            isLive && !isLiveOwner && !playerReady -> {
                Column(
                    Modifier.fillMaxSize().background(Color(0xE61A1428)).padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                ) {
                    Text("📡", fontSize = 30.sp)
                    Text("实时同看 · 来自 TA 的本地视频", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (partnerOnline) "正在实时接收画面，马上就好…"
                        else "TA 不在线或还没开始播放，TA 一播放这里就会自动同步出现画面",
                        color = Color.White.copy(alpha = 0.82f), fontSize = 11.sp, textAlign = TextAlign.Center, lineHeight = 17.sp
                    )
                }
            }
            // 旧版房间（非实时模式）：请选择同一个视频文件
            room.kind == "local" && !room.videoId.startsWith(LiveConst.PREFIX) && localPickedUri.isEmpty() -> {
                Column(
                    Modifier.fillMaxSize().background(Color(0xCC1A1428)).clickable {
                        localPicker.launch(arrayOf("video/*"))
                    },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                ) {
                    Text("📂", fontSize = 34.sp)
                    Text("TA 选了本地视频：请选择你手机上的同一个视频文件", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 12.dp))
                    Text("点这里选择文件", color = Color(0xFFFFB7CE), fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }

    // 飞行弹幕：从右往左飘过画面（每条随机一条泳道），和网页版一致
    @Composable
    fun DanmakuFly() {
        BoxWithConstraints(Modifier.fillMaxSize().padding(top = 10.dp)) {
            val w = constraints.maxWidth.toFloat()
            danmakuList.forEachIndexed { idx, item ->
                val text = item.first
                val ts = item.second
                key(ts, text) {
                    val anim = remember { Animatable(0f) }
                    LaunchedEffect(ts) {
                        anim.snapTo(0f)
                        anim.animateTo(1f, tween(durationMillis = 6200 + (idx % 3) * 300, easing = LinearEasing))
                    }
                    val lane = ((ts / 100).toInt()) % 5
                    Text(
                        text, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                        modifier = Modifier
                            .offset(y = (lane * 22).dp)
                            .graphicsLayer { translationX = w - anim.value * (w + 700f) }
                            .clip(RoundedCornerShape(50)).background(Color(0x55000000))
                            .padding(horizontal = 10.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }

    if (fullscreen) {
        var controlsVisible by remember { mutableStateOf(true) }
        var controlsTick by remember { mutableStateOf(0) }
        fun keepControls() {
            controlsVisible = true
            controlsTick++
        }
        // 全屏沉浸：控制条出现 3.5 秒后自动淡出，点一下画面才出现
        LaunchedEffect(controlsVisible, controlsTick, room.playing) {
            if (controlsVisible) {
                delay(3500)
                controlsVisible = false
            }
        }
        val bgInteraction = remember { MutableInteractionSource() }
        val barInteraction = remember { MutableInteractionSource() }
        Box(
            Modifier.fillMaxSize().background(Color.Black)
                .clickable(interactionSource = bgInteraction, indication = null) {
                    controlsVisible = !controlsVisible
                    controlsTick++
                }
        ) {
            VideoSurface(exo, Modifier.fillMaxSize())
            OverlayContent()
            HeartsOverlay(trigger = pokeTrigger, modifier = Modifier.fillMaxSize())
            if (showDanmaku) {
                DanmakuFly()
            }
            if (showPoke) {
                Text("💗 TA 想你了", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(50)).background(Color(0x99FF6E9C)).padding(horizontal = 14.dp, vertical = 8.dp))
            }
            AnimatedVisibility(
                visible = controlsVisible, enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    Modifier.fillMaxSize()
                        .clickable(interactionSource = barInteraction, indication = null) { keepControls() }
                ) {
                    // 顶部半透明信息条
                    Row(
                        Modifier.align(Alignment.TopStart).padding(horizontal = 18.dp, vertical = 12.dp)
                            .clip(RoundedCornerShape(50)).background(Color(0x59000000)).padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(room.title.ifBlank { "我们的影院" }, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 260.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(timeLabel, color = Color.White.copy(alpha = 0.82f), fontSize = 11.sp)
                    }
                    // 右上角：退出全屏
                    Text(
                        "✕ 退出全屏", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.TopEnd).padding(horizontal = 18.dp, vertical = 12.dp)
                            .clip(RoundedCornerShape(50)).background(Color(0x59000000))
                            .clickable { keepControls(); applyFullscreen(false) }.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                    // 底部半透明控制条（小透明）
                    Column(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp)
                            .clip(RoundedCornerShape(24.dp)).background(Color(0x66000000)).padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Slider(
                            value = if (durMs > 0) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else 0f,
                            onValueChange = { frac ->
                                if (durMs > 0) {
                                    val t = (durMs * frac).toLong()
                                    posMs = t
                                    try { exo.seekTo(t) } catch (e: Exception) {}
                                }
                                keepControls()
                            },
                            onValueChangeFinished = {
                                repo.filmOp { it.copy(posMs = posMs, anchorTs = System.currentTimeMillis()) }
                                keepControls()
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White, activeTrackColor = c.primary,
                                inactiveTrackColor = Color.White.copy(alpha = 0.3f)
                            ),
                            modifier = Modifier.fillMaxWidth().height(26.dp)
                        )
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("⏪", fontSize = 19.sp, modifier = Modifier.clip(CircleShape)
                                .clickable { keepControls(); seekBy(repo, exo, -10_000) }.padding(8.dp))
                            Box(
                                Modifier.size(42.dp).clip(CircleShape).background(c.primary),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(if (room.playing) "⏸" else "▶️", fontSize = 18.sp,
                                    modifier = Modifier.clickable { keepControls(); togglePlay(repo, exo) })
                            }
                            Text("⏩", fontSize = 19.sp, modifier = Modifier.clip(CircleShape)
                                .clickable { keepControls(); seekBy(repo, exo, 10_000) }.padding(8.dp))
                            Spacer(Modifier.weight(1f))
                            Text(
                                "倍速 ${room.speed}x", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0x55FFFFFF))
                                    .clickable { keepControls(); cycleSpeed(repo, exo, room.speed) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (showDanmaku) "弹幕 开" else "弹幕 关", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0x55FFFFFF))
                                    .clickable { keepControls(); showDanmaku = !showDanmaku }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                        // 全屏也能直接写弹幕（在控制条里，点一下画面呼出）
                        Row(
                            Modifier.fillMaxWidth().padding(top = 8.dp)
                                .clip(RoundedCornerShape(50)).background(Color(0x44FFFFFF))
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.weight(1f)) {
                                if (dmText.isEmpty()) Text("写句话，飘成弹幕上屏…", color = Color(0x99FFFFFF), fontSize = 13.sp)
                                BasicTextField(
                                    value = dmText, onValueChange = { dmText = it.take(40) },
                                    textStyle = TextStyle(color = Color.White, fontSize = 14.sp), singleLine = true,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(onSend = {
                                        val t = dmText.trim()
                                        if (t.isNotEmpty()) { repo.sendDanmaku(t); danmakuList.add(t to System.currentTimeMillis()); showDanmaku = true; dmText = "" }
                                    }),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Text(
                                "发弹幕", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(RoundedCornerShape(50)).background(c.primary)
                                    .clickable {
                                        val t = dmText.trim()
                                        if (t.isNotEmpty()) { repo.sendDanmaku(t); danmakuList.add(t to System.currentTimeMillis()); showDanmaku = true; dmText = "" }
                                    }.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }
        return
    }

    CuteBackground {
        HeartsOverlay(trigger = pokeTrigger, modifier = Modifier.fillMaxSize())
        CallOverlay(repo)
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            // 顶部
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("‹ 返回", color = c.primaryDeep, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable { showExitDialog = true }.padding(horizontal = 8.dp, vertical = 6.dp))
                Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                    Text(room.title.ifBlank { "我们的影院" }, color = c.text, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(if (partnerOnline) Color(0xFF4ED49A) else c.sub.copy(alpha = 0.5f)))
                        Spacer(Modifier.width(4.dp))
                        Text(if (partnerOnline) "TA 在线 · 房间已连接" else "TA 不在线，重连后自动恢复", color = c.sub, fontSize = 10.sp)
                    }
                }
                if (partnerBufferingNow) PillTag("TA 缓冲中…", c.accent)
                else if (room.playing) PillTag("同步播放中", Color(0xFF4ED49A))
                else PillTag("已暂停", c.sub)
            }

            // 视频
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
                VideoSurface(exo, Modifier.fillMaxSize())
                OverlayContent()
                if (localSigMismatch) {
                    Text("⚠️ 你选的视频和 TA 的文件校验不一致，可能无法对齐", color = Color(0xFFFFD166), fontSize = 11.sp,
                        modifier = Modifier.align(Alignment.TopCenter).padding(6.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x99000000)).padding(horizontal = 8.dp, vertical = 3.dp))
                }
                if (buffering && room.playing && playerReady) {
                    Text("缓冲中…", color = Color.White, fontSize = 12.sp,
                        modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(50)).background(Color(0x99000000)).padding(horizontal = 12.dp, vertical = 6.dp))
                }
                if (showDanmaku) {
                    DanmakuFly()
                }
                if (showPoke) {
                    Text("💗 TA 想你了", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(50)).background(Color(0x99FF6E9C)).padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }

            // 弹幕输入条：就在视频正下方，竖屏一眼就能看到，回车/点按钮直接飘上屏
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(top = 8.dp)
                    .clip(RoundedCornerShape(50)).background(c.card.copy(alpha = 0.95f))
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1f)) {
                    if (dmText.isEmpty()) Text("写句话，飘成弹幕上屏…", color = c.sub, fontSize = 14.sp)
                    BasicTextField(
                        value = dmText, onValueChange = { dmText = it.take(40) },
                        textStyle = TextStyle(color = c.text, fontSize = 14.sp), singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = {
                            val t = dmText.trim()
                            if (t.isNotEmpty()) { repo.sendDanmaku(t); danmakuList.add(t to System.currentTimeMillis()); showDanmaku = true; dmText = "" }
                        }),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    "发弹幕", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(50))
                        .background(Brush.horizontalGradient(listOf(c.primary, c.secondary)))
                        .clickable {
                            val t = dmText.trim()
                            if (t.isNotEmpty()) { repo.sendDanmaku(t); danmakuList.add(t to System.currentTimeMillis()); showDanmaku = true; dmText = "" }
                        }.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
            // 快捷弹幕（横向可滑动，只占一行高度）
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp).padding(top = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("哈哈哈哈", "太好看了", "注意这里", "泪目了", "好甜💗", "磕到了").forEach { q ->
                    Text(
                        q, color = c.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(c.primary.copy(alpha = 0.14f))
                            .clickable { repo.sendDanmaku(q); danmakuList.add(q to System.currentTimeMillis()); showDanmaku = true }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            // 状态小条
            if (room.kind == "bili" && biliQuality.isNotEmpty()) {
                Text("📺 B 站 · $biliQuality · 双方各自联网解析后同步播放", color = c.sub, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            }
            if (isLive) {
                Text(
                    if (isLiveOwner) "📡 实时同看：你本地的视频正在边播边加密传过去，TA 实时同步观看"
                    else "📡 实时同看：画面来自 TA 的手机，边接收边播放（不占用你的存储）",
                    color = c.sub, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                )
            }

            // 控制区
            Column(Modifier.padding(horizontal = 14.dp)) {
                Slider(
                    value = if (durMs > 0) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else 0f,
                    onValueChange = { frac ->
                        if (durMs > 0) {
                            val target = (durMs * frac).toLong()
                            posMs = target
                            try { exo.seekTo(target) } catch (e: Exception) {}
                        }
                    },
                    onValueChangeFinished = {
                        repo.filmOp { it.copy(posMs = posMs, anchorTs = System.currentTimeMillis()) }
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = c.primary, activeTrackColor = c.primary, inactiveTrackColor = c.primary.copy(alpha = 0.2f)
                    ),
                    modifier = Modifier.fillMaxWidth().height(24.dp)
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("⏪ 10s", fontSize = 13.sp, color = c.text, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(50)).clickable { seekBy(repo, exo, -10_000) }.padding(8.dp))
                    Box(
                        Modifier.size(52.dp).clip(CircleShape)
                            .background(Brush.linearGradient(listOf(c.primary, c.secondary))),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(if (room.playing) "⏸" else "▶️", fontSize = 22.sp, modifier = Modifier.clickable { togglePlay(repo, exo) })
                    }
                    Text("⏩ 10s", fontSize = 13.sp, color = c.text, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(50)).clickable { seekBy(repo, exo, 10_000) }.padding(8.dp))
                    Text(timeLabel, color = c.sub, fontSize = 11.sp)
                }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.clip(RoundedCornerShape(50)).clickable { cycleSpeed(repo, exo, room.speed) }) {
                        PillTag("倍速 ${room.speed}x", c.secondary, filled = room.speed != 1f)
                    }
                    Box(Modifier.clip(RoundedCornerShape(50)).clickable { showDanmaku = !showDanmaku }) {
                        PillTag(if (showDanmaku) "弹幕 开" else "弹幕 关", c.primary, filled = showDanmaku)
                    }
                    Box(Modifier.clip(RoundedCornerShape(50)).clickable { repo.refreshSync() }) { PillTag("🔄 刷新", c.sub) }
                    Box(Modifier.clip(RoundedCornerShape(50)).clickable { applyFullscreen(true) }) { PillTag("全屏横屏", c.accent) }
                    // 视频通话：摄像头 / 麦克风默认关，点了才申请权限
                    Box(Modifier.clip(RoundedCornerShape(50)).clickable {
                        when {
                            !callState.camOn -> camPermLauncher.launch(android.Manifest.permission.CAMERA)
                            else -> repo.call.setCam(false)
                        }
                    }) { PillTag(if (callState.camOn) "📷 摄像头 开" else "📷 摄像头", c.primary, filled = callState.camOn) }
                    Box(Modifier.clip(RoundedCornerShape(50)).clickable {
                        when {
                            !callState.micOn -> micPermLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                            else -> repo.call.setMic(false)
                        }
                    }) { PillTag(if (callState.micOn) "🎙 麦克风 开" else "🎙 麦克风", c.secondary, filled = callState.micOn) }
                    if (callState.active) {
                        Box(Modifier.clip(RoundedCornerShape(50)).clickable { repo.call.hangUp() }) { PillTag("⛔ 挂断", c.accent) }
                    }
                    Spacer(Modifier.weight(1f))
                    if (room.kind == "bili") {
                        Box(Modifier.clip(RoundedCornerShape(50)).clickable { loadedKey = ""; biliRetry++ }) {
                            PillTag("重新解析", c.sub)
                        }
                    }
                }
            }

            // 互动区：竖屏也能边看边聊（聊天记录自己一块面板，输入栏在最下面）
            val listState = rememberLazyListState()
            LaunchedEffect(chatMsgs.size) {
                if (chatMsgs.isNotEmpty()) listState.animateScrollToItem(chatMsgs.size - 1)
            }
            Column(
                Modifier.weight(1f).heightIn(min = 72.dp).fillMaxWidth().padding(horizontal = 14.dp).padding(top = 8.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(c.card.copy(alpha = 0.78f))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("💬 边看边聊", color = c.text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (chatMsgs.isEmpty()) "还没人说话，聊两句吧～" else "${chatMsgs.size} 条消息",
                        color = c.sub, fontSize = 10.sp
                    )
                    Spacer(Modifier.weight(1f))
                    Text("发弹幕的内容也会留在这里", color = c.sub, fontSize = 9.sp)
                }
                Spacer(Modifier.height(4.dp))
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    state = listState, verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (chatMsgs.isEmpty()) {
                        item {
                            Text(
                                "看电影的时候也能随时聊两句，TA 会马上看到 💬\n点下面输入框打字，点左下角 💗 给 TA 一个惊喜吧～",
                                color = c.sub, fontSize = 11.sp, lineHeight = 17.sp
                            )
                        }
                    }
                    items(chatMsgs) { m ->
                        val mine = m.from == myId
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start, verticalAlignment = Alignment.Top) {
                            if (!mine) {
                                AvatarView(repo, partner?.avatar ?: "cat", 24.dp, ring = c.secondary)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(m.text, color = if (mine) Color.White else c.text, fontSize = 13.sp,
                                modifier = Modifier.clip(RoundedCornerShape(16.dp))
                                    .background(if (mine) c.bubbleMe else c.bubbleOther)
                                    .padding(horizontal = 10.dp, vertical = 6.dp))
                        }
                    }
                }
            }

            // 聊天输入栏（竖屏常驻在最下面，键盘弹出时跟着上移）
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(50)).background(c.card.copy(alpha = 0.95f)).padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.clip(RoundedCornerShape(50)).clickable {
                        repo.sync.sendRoom("poke")
                        repo.pokePartner()
                        pokeTrigger++
                    }.padding(6.dp)
                ) { Text("💗", fontSize = 20.sp) }
                Box(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                    if (chatText.isEmpty()) Text("边看边聊，说点什么…", color = c.sub, fontSize = 14.sp)
                    BasicTextField(
                        value = chatText, onValueChange = { chatText = it.take(60) },
                        textStyle = TextStyle(color = c.text, fontSize = 14.sp),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = {
                            val t = chatText.trim()
                            if (t.isNotEmpty()) {
                                repo.sendDanmaku(t)
                                danmakuList.add(t to System.currentTimeMillis())
                                showDanmaku = true
                                chatText = ""
                            }
                        }),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Text("发弹幕", color = c.primaryDeep, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable {
                        val t = chatText.trim()
                        if (t.isNotEmpty()) {
                            repo.sendDanmaku(t)
                            danmakuList.add(t to System.currentTimeMillis())
                            showDanmaku = true
                            chatText = ""
                        }
                    }.padding(horizontal = 6.dp, vertical = 6.dp))
                Text("发送", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(c.primaryDeep)
                        .clickable {
                            val t = chatText.trim()
                            if (t.isNotEmpty()) {
                                repo.sendDanmaku(t)
                                danmakuList.add(t to System.currentTimeMillis())
                                showDanmaku = true
                                chatText = ""
                            }
                        }.padding(horizontal = 12.dp, vertical = 6.dp))
            }
        }
    }

    if (showExitDialog) {
        CuteDialog(
            title = "结束这场观影吗？", emoji = "🍿",
            text = "结束后会帮你们记录这次观影，还可以一起打分和留言哦～",
            confirmText = "结束并记录", dismissText = "继续看",
            onConfirm = {
                showExitDialog = false
                finishWatch()
            },
            onDismiss = { showExitDialog = false }
        )
    }
    if (showRateDialog) {
        Dialog(onDismissRequest = { showRateDialog = false }) {
            GlassCard(Modifier.fillMaxWidth(), padding = 20.dp) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("⭐ 给今晚的电影打个分吧", color = c.text, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                    Spacer(Modifier.height(10.dp))
                    Row {
                        (1..5).forEach { i ->
                            Text(if (i <= rateScore) "⭐" else "☆", fontSize = 28.sp,
                                modifier = Modifier.clickable { rateScore = i }.padding(2.dp))
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    CuteTextField(value = rateNote, onValueChange = { rateNote = it.take(60) }, label = "写一句观影留言")
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CuteButton("保存", {
                            val id = repo.filmRecordId(room.title.ifBlank { "我们的电影" })
                            val rec = repo.state.value.filmHistory.firstOrNull { it.id == id }
                                ?: repo.state.value.filmHistory.lastOrNull()
                            if (rec != null) repo.rateFilm(rec.id, rateScore.takeIf { it > 0 }, rateNote.trim())
                            showRateDialog = false
                        }, small = true)
                        CuteButton("跳过", { showRateDialog = false }, gradient = false, small = true)
                    }
                }
            }
        }
    }

    // 观看完成覆盖层：不退出页面、不清空世界，可以重播 / 看纪念卡 / 返回
    if (iEnded && !showRateDialog && cardRec == null) {
        val todayLabel = remember { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date()) }
        val titleForRec = room.title.ifBlank { "我们的电影" }
        Dialog(onDismissRequest = { }) {
            GlassCard(Modifier.fillMaxWidth(), padding = 20.dp) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("🎬", fontSize = 34.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("观看完成", color = c.text, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp)
                    Text("Viewing Completed", color = c.sub, fontSize = 11.sp, letterSpacing = 1.5.sp)
                    Spacer(Modifier.height(10.dp))
                    Text(titleForRec, color = c.primaryDeep, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 2)
                    Spacer(Modifier.height(6.dp))
                    Text("一起看了 ${fmtTime(if (watchMs > 0) watchMs else durMs.coerceAtLeast(room.posMs))} · $todayLabel", color = c.sub, fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (bothEnded) "你们一起看完啦，已经把这次观影收进纪念册 ❤️"
                        else "TA 还在看，看完就一起生成纪念卡 🍿",
                        color = c.sub, fontSize = 12.sp
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CuteButton("▶️ 重新播放", { replayFilm() }, small = true)
                        CuteButton("🎴 纪念卡", {
                            cardRec = repo.state.value.filmHistory.firstOrNull { it.id == repo.filmRecordId(titleForRec) }
                        }, gradient = false, small = true)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CuteButton("⭐ 打分留言", { showRateDialog = true }, gradient = false, small = true)
                        CuteButton("返回双人世界", { leaveRoom() }, gradient = false, small = true)
                    }
                }
            }
        }
    }
    cardRec?.let { rec -> FilmCardPreviewDialog(repo, rec, onDismiss = { cardRec = null }) }
}

@Composable
private fun VideoSurface(exo: ExoPlayer, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx ->
            // 用 view_film_player.xml：surface_type=texture_view，画面才不会被独立图层「挖洞」，
            // Compose 画的弹幕 / 缓冲提示 / 想你了 才能盖在视频上面
            (LayoutInflater.from(ctx).inflate(R.layout.view_film_player, null) as PlayerView).apply {
                player = exo
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
        },
        update = { pv ->
            if (pv.player !== exo) pv.player = exo
        },
        modifier = modifier
    )
}

private fun togglePlay(repo: SpaceRepository, exo: ExoPlayer) {
    val cur = exo.currentPosition.coerceAtLeast(0)
    repo.filmOp {
        it.copy(
            playing = !it.playing,
            posMs = cur,
            anchorTs = System.currentTimeMillis()
        )
    }
}

/** 切换倍速：必须在主线程先读取 ExoPlayer 状态，再交给后台同步（否则 ExoPlayer 会报跨线程访问崩溃） */
private fun cycleSpeed(repo: SpaceRepository, exo: ExoPlayer, currentSpeed: Float) {
    val cur = try {
        exo.currentPosition.coerceAtLeast(0)
    } catch (e: Exception) {
        0L
    }
    val speeds = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
    val next = speeds[(speeds.indexOf(currentSpeed).let { if (it < 0) 1 else it + 1 } % speeds.size)]
    repo.filmOp {
        it.copy(posMs = cur, anchorTs = System.currentTimeMillis(), speed = next)
    }
}

private fun seekBy(repo: SpaceRepository, exo: ExoPlayer, deltaMs: Long) {
    val dur = exo.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
    val target = (exo.currentPosition + deltaMs).coerceIn(0, dur)
    repo.filmOp {
        it.copy(posMs = target, anchorTs = System.currentTimeMillis())
    }
}

private fun fmtTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}
