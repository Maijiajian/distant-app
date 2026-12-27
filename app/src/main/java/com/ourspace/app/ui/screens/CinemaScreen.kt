package com.ourspace.app.ui.screens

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
                            CuteButton("生成观影纪念卡 💌", {
                                val rec = r
                                val hasFrame = repo.filmFrame(rec.id) != null
                                if (hasFrame || rec.url.isBlank()) {
                                    shareBitmap(ctx, renderFilmCard(repo, rec), "film_card_${rec.id}.png")
                                } else {
                                    // 老记录还没有画面：按链接补抓一帧再出卡（抓不到就退回 🎬 占位）
                                    repo.scope.launch {
                                        val bmp = withContext(Dispatchers.IO) {
                                            grabVideoFrame(ctx, runCatching { Uri.parse(rec.url) }.getOrNull(), 5000)
                                        }
                                        if (bmp != null) repo.saveFilmFrame(rec.id, bmp)
                                        withContext(Dispatchers.Main) {
                                            try {
                                                shareBitmap(ctx, renderFilmCard(repo, rec), "film_card_${rec.id}.png")
                                            } catch (e: Exception) {
                                                com.ourspace.app.ui.components.mainToast(ctx, "生成失败：${e.message}")
                                            }
                                        }
                                    }
                                }
                            }, gradient = false, small = true)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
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
            else -> r.setDataSource(uri.toString(), emptyMap())
        }
        val us = posMs.coerceAtLeast(1500L) * 1000
        r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            ?: r.getFrameAtTime(3_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            ?: r.frameAtTime
    } catch (e: Exception) {
        null
    } finally {
        try { r.release() } catch (_: Exception) { }
    }
}

fun renderFilmCard(repo: SpaceRepository, r: FilmRecord): Bitmap {
    val w = 900
    val h = 1200
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), intArrayOf(0xFFFFDDEB.toInt(), 0xFFE3D8FF.toInt(), 0xFFCDE9FF.toInt()), null, Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
    p.shader = null
    p.color = 0xFFFFFFFF.toInt()
    canvas.drawRoundRect(RectF(60f, 120f, w - 60f, h - 120f), 64f, 64f, p)
    // 视频画面（有截图就铺满这块圆角区域，没有就退回 🎬 占位）
    val frameRect = RectF(120f, 190f, w - 120f, 560f)
    p.color = 0xFFFF8FB1.toInt()
    canvas.drawRoundRect(frameRect, 40f, 40f, p)
    val frame = repo.filmFrame(r.id)
    if (frame != null) {
        val save = canvas.save()
        val clip = Path().apply { addRoundRect(frameRect, 40f, 40f, Path.Direction.CW) }
        canvas.clipPath(clip)
        val iw = frame.width.toFloat().coerceAtLeast(1f)
        val ih = frame.height.toFloat().coerceAtLeast(1f)
        val sc = maxOf(frameRect.width() / iw, frameRect.height() / ih)
        val dw = iw * sc
        val dh = ih * sc
        val left = frameRect.centerX() - dw / 2f
        val top = frameRect.centerY() - dh / 2f
        canvas.drawBitmap(frame, Rect(0, 0, frame.width, frame.height), RectF(left, top, left + dw, top + dh), Paint(Paint.FILTER_BITMAP_FLAG))
        canvas.restoreToCount(save)
        // 白色小边框，像贴在纪念卡上的剧照
        p.style = Paint.Style.STROKE
        p.strokeWidth = 8f
        p.color = 0xFFFFFFFF.toInt()
        canvas.drawRoundRect(frameRect, 40f, 40f, p)
        p.style = Paint.Style.FILL
    } else {
        p.color = 0xFFFFFFFF.toInt()
        p.textSize = 110f
        p.textAlign = Paint.Align.CENTER
        canvas.drawText("🎬", w / 2f, 410f, p)
    }
    p.color = 0xFF4E3B5C.toInt()
    p.typeface = Typeface.DEFAULT_BOLD
    p.textSize = 64f
    p.textAlign = Paint.Align.CENTER
    val title = if (r.title.length > 14) r.title.take(14) + "…" else r.title
    canvas.drawText(title, w / 2f, 650f, p)
    p.typeface = Typeface.DEFAULT
    p.textSize = 40f
    p.color = 0xFF9A88A8.toInt()
    canvas.drawText("看完于 ${r.date}", w / 2f, 730f, p)
    val myId = repo.myId
    val pId = repo.partnerIdFlow.value
    val myName = repo.state.value.profiles[myId]?.nickname ?: "我"
    val pName = pId?.let { repo.state.value.profiles[it]?.nickname } ?: "TA"
    val myS = r.scores[myId] ?: 0
    val pS = r.scores[pId] ?: 0
    p.textSize = 44f
    p.color = 0xFF4E3B5C.toInt()
    p.textAlign = Paint.Align.LEFT
    canvas.drawText("$myName：${"⭐".repeat(myS)}", 140f, 850f, p)
    canvas.drawText("$pName：${"⭐".repeat(pS)}", 140f, 930f, p)
    val notes = listOfNotNull(r.notes[myId]?.takeIf { it.isNotEmpty() }, r.notes[pId]?.takeIf { it.isNotEmpty() }).joinToString(" / ")
    if (notes.isNotEmpty()) {
        p.textSize = 34f
        p.color = 0xFF9A88A8.toInt()
        canvas.drawText(notes.take(26), 140f, 1020f, p)
    }
    p.textAlign = Paint.Align.CENTER
    p.textSize = 38f
    p.color = 0xFFFF6E9C.toInt()
    canvas.drawText("💞 OurSpace · 一起看过的电影", w / 2f, 1100f, p)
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
    var rateScore by remember { mutableStateOf(0) }
    var rateNote by remember { mutableStateOf("") }
    var showDanmaku by remember { mutableStateOf(true) }
    var chatText by remember { mutableStateOf("") }
    var pokeTrigger by remember { mutableStateOf(0) }
    var showPoke by remember { mutableStateOf(false) }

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
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(1500, 8000, 800, 1500)
            .build()
        ExoPlayer.Builder(ctx)
            .setMediaSourceFactory(DefaultMediaSourceFactory(routedFactory))
            .setLoadControl(loadControl)
            .build()
    }
    var playing by remember { mutableStateOf(false) }
    var posMs by remember { mutableStateOf(0L) }
    var durMs by remember { mutableStateOf(0L) }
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

    // 播放器事件
    DisposableEffect(exo) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                playing = playbackState == Player.STATE_READY && exo.playWhenReady
                buffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) playerReady = true
                if (playbackState == Player.STATE_ENDED) {
                    repo.filmOp { it.copy(playing = false, posMs = exo.duration.coerceAtLeast(0), anchorTs = System.currentTimeMillis(), ended = true) }
                    showRateDialog = true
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

    // 播放过程中每隔几秒抓一帧画面，等结束观影时拿去当纪念卡封面
    LaunchedEffect(room.active, captureUri, loadedKey) {
        if (!room.active || captureUri == null) return@LaunchedEffect
        while (true) {
            delay(5000)
            val at = posMs
            if (at > 1200) {
                val bmp = withContext(Dispatchers.IO) { grabVideoFrame(ctx, captureUri, at) }
                if (bmp != null) capturedFrame = bmp
            }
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
        if (diff > 400) {
            try {
                exo.seekTo(target)
            } catch (e: Exception) {
            }
        }
        try {
            exo.setPlaybackSpeed(room.speed.coerceIn(0.25f, 3f))
            if (room.playing) exo.play() else exo.pause()
        } catch (e: Exception) {
        }
    }

    // 我进入房间时告诉对方“我来啦”（创建者不需要）
    LaunchedEffect(room.active, room.url, room.videoId) {
        if (room.active && room.videoOwner != myId) {
            repo.sync.sendRoom("joined")
        }
    }

    // 进度轮询 + 漂移校准
    LaunchedEffect(room.active, room.playing, room.actor) {
        if (!room.active) return@LaunchedEffect
        while (room.active) {
            posMs = exo.currentPosition.coerceAtLeast(0)
            durMs = exo.duration.takeIf { it > 0 } ?: 0
            // 主线程快照：实时同看的发送端在后台线程只读这个快照（ExoPlayer 不允许跨线程访问）
            repo.livePlayback = LivePlayback(posMs, durMs, exo.isPlaying)
            if (room.playing && room.actor != myId && exo.playbackState == Player.STATE_READY) {
                val target = repo.currentFilmPosMs()
                if (kotlin.math.abs(posMs - target) > 1500) {
                    try {
                        exo.seekTo(target)
                    } catch (e: Exception) {
                    }
                }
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

    fun exitRoom(saveRecord: Boolean) {
        if (saveRecord) {
            val recId = repo.addFilmRecord(room.title.ifBlank { "我们的电影" }, room.url, (durMs / 1000).coerceAtLeast(0))
            // 纪念卡要带上刚看的画面：优先用播放过程中抓的那一帧，没有就现场再抓一帧
            val src = captureUri
            val at = posMs
            val fallback = capturedFrame
            repo.scope.launch {
                try {
                    val bmp = fallback ?: withContext(Dispatchers.IO) { grabVideoFrame(ctx, src, at) }
                    if (bmp != null) repo.saveFilmFrame(recId, bmp)
                } catch (e: Exception) {
                }
            }
            showRateDialog = true
        }
        repo.filmOp { it.copy(active = false, playing = false, ended = true) }
        try {
            exo.pause()
        } catch (e: Exception) {
        }
        if (fullscreen) applyFullscreen(false)
        if (saveRecord) {
            onExit()
        }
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
            val cutoff = System.currentTimeMillis() - 6000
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
                        anim.animateTo(1f, tween(durationMillis = 7000 + (idx % 3) * 400, easing = LinearEasing))
                    }
                    val lane = idx % 5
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
                        Text("${fmtTime(posMs)} / ${fmtTime(durMs)}", color = Color.White.copy(alpha = 0.82f), fontSize = 11.sp)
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
                    }
                }
            }
        }
        return
    }

    CuteBackground {
        HeartsOverlay(trigger = pokeTrigger, modifier = Modifier.fillMaxSize())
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
                    modifier = Modifier.fillMaxWidth().height(30.dp)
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
                    Text(fmtTime(posMs) + " / " + fmtTime(durMs), color = c.sub, fontSize = 11.sp)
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
                    Spacer(Modifier.weight(1f))
                    if (room.kind == "bili") {
                        Box(Modifier.clip(RoundedCornerShape(50)).clickable { loadedKey = ""; biliRetry++ }) {
                            PillTag("重新解析", c.sub)
                        }
                    }
                }
            }

            // 互动区
            val listState = rememberLazyListState()
            LaunchedEffect(chatMsgs.size) {
                if (chatMsgs.isNotEmpty()) listState.animateScrollToItem(chatMsgs.size - 1)
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                state = listState, verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (chatMsgs.isEmpty()) {
                    item {
                        Text("观影聊天室：边看边聊，还能发弹幕 💬\n点左下角 💗 给 TA 一个惊喜吧～", color = c.sub, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                }
                items(chatMsgs) { m ->
                    val mine = m.from == myId
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start, verticalAlignment = Alignment.Top) {
                        if (!mine) {
                            AvatarView(repo, partner?.avatar ?: "cat", 26.dp, ring = c.secondary)
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(m.text, color = if (mine) Color.White else c.text, fontSize = 13.sp,
                            modifier = Modifier.clip(RoundedCornerShape(16.dp))
                                .background(if (mine) c.bubbleMe else c.bubbleOther)
                                .padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                }
            }

            // 输入栏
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
                BasicTextField(
                    value = chatText, onValueChange = { chatText = it.take(60) },
                    textStyle = TextStyle(color = c.text, fontSize = 14.sp),
                    singleLine = true,
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp)
                )
                Text("弹幕", color = c.primaryDeep, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable {
                        if (chatText.isNotBlank()) { repo.sync.sendRoom("danmaku", chatText.trim()); showDanmaku = true }
                    }.padding(horizontal = 6.dp, vertical = 6.dp))
                Text("发送", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(c.primaryDeep)
                        .clickable {
                            val t = chatText.trim()
                            if (t.isNotEmpty()) {
                                repo.sendFilmChat(t)
                                repo.sync.sendRoom("danmaku", t)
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
                exitRoom(true)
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
                            val rec = repo.state.value.filmHistory.lastOrNull()
                            if (rec != null) repo.rateFilm(rec.id, rateScore.takeIf { it > 0 }, rateNote.trim())
                            showRateDialog = false
                        }, small = true)
                        CuteButton("跳过", { showRateDialog = false }, gradient = false, small = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoSurface(exo: ExoPlayer, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                player = exo
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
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
