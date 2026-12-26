package com.ourspace.app.ui.screens

import android.Manifest
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.ourspace.app.core.Crypto
import com.ourspace.app.core.Dates
import com.ourspace.app.data.PhotoMeta
import com.ourspace.app.data.SpaceRepository
import com.ourspace.app.ui.components.CuteBackground
import com.ourspace.app.ui.components.CuteButton
import com.ourspace.app.ui.components.CuteDatePickerDialog
import com.ourspace.app.ui.components.CuteDialog
import com.ourspace.app.ui.components.CuteTextField
import com.ourspace.app.ui.components.GlassCard
import com.ourspace.app.ui.components.PillTag
import com.ourspace.app.ui.components.SectionTitle
import com.ourspace.app.ui.theme.LocalCute
import kotlinx.coroutines.delay
import java.io.File

@Composable
fun BlobImage(repo: SpaceRepository, id: String, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop) {
    val c = LocalCute.current
    val file = remember(id) { repo.blobFile(id) }
    var exists by remember(id) { mutableStateOf(file.exists()) }
    LaunchedEffect(id) {
        if (!exists) {
            delay(600)
            if (!file.exists()) repo.requestBlobIfMissing(id)
        }
        repo.blobEvents.collect { ev ->
            if (ev == id || ev == "ack:$id") exists = file.exists()
        }
    }
    if (exists) {
        AsyncImage(model = file, contentDescription = null, contentScale = contentScale, modifier = modifier)
    } else {
        Box(modifier.background(Brush.linearGradient(listOf(c.primary.copy(alpha = 0.2f), c.secondary.copy(alpha = 0.2f)))), contentAlignment = Alignment.Center) {
            Text("🖼️ 同步中…", color = c.sub, fontSize = 11.sp)
        }
    }
}

@Composable
fun MemoriesScreen(repo: SpaceRepository, initialTab: Int = 0, onOpenChat: () -> Unit = {}) {
    val c = LocalCute.current
    val ctx = LocalContext.current
    val state by repo.state.collectAsState()
    var tab by remember { mutableStateOf(initialTab) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var detailId by remember { mutableStateOf<String?>(null) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }

    val multiPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(9)) { uris ->
        uris.forEach { repo.addPhoto(it) }
        if (uris.isNotEmpty()) Toast.makeText(ctx, "已添加 ${uris.size} 张照片，正在压缩上传 💗", Toast.LENGTH_SHORT).show()
    }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = pendingCameraUri
        if (ok && uri != null) repo.addPhoto(uri)
    }
    val cameraPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val uri = createCameraUri(ctx)
            pendingCameraUri = uri
            takePicture.launch(uri)
        } else Toast.makeText(ctx, "需要相机权限才能拍照哦", Toast.LENGTH_SHORT).show()
    }
    fun launchCamera() {
        val uri = createCameraUri(ctx)
        pendingCameraUri = uri
        takePicture.launch(uri)
    }

    CuteBackground {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 110.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("回忆", color = c.text, fontSize = 21.sp, fontWeight = FontWeight.Black)
                    Text("把我们的故事，贴成一本手账 📖", color = c.sub, fontSize = 12.sp)
                }
                Text("📷", fontSize = 26.sp, modifier = Modifier.clip(CircleShape).clickable {
                    cameraPerm.launch(Manifest.permission.CAMERA)
                }.padding(6.dp))
            }

            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(c.card.copy(alpha = 0.8f)).padding(4.dp)) {
                listOf("📸 照片墙", "🕰️ 时间轴", "🎀 纪念日").forEachIndexed { i, label ->
                    val sel = tab == i
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(50))
                            .background(if (sel) Brush.horizontalGradient(listOf(c.primary, c.secondary)) else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent)))
                            .clickable { tab = i }.padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) { Text(label, color = if (sel) Color.White else c.text, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                }
            }

            Spacer(Modifier.height(12.dp))
            when (tab) {
                0 -> PhotoWallContent(
                    repo = repo,
                    onAdd = { multiPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    onCamera = { launchCamera() },
                    onEdit = { editingId = it },
                    onDetail = { detailId = it }
                )
                1 -> TimelineContent(repo)
                else -> AnniversariesContent(repo)
            }
        }
    }

    editingId?.let { id ->
        val meta = state.photos.firstOrNull { it.id == id }
        if (meta != null) {
            PhotoEditorDialog(meta = meta, repo = repo, onDismiss = { editingId = null })
        } else editingId = null
    }
    detailId?.let { id ->
        val meta = state.photos.firstOrNull { it.id == id }
        if (meta != null) {
            PhotoDetailDialog(repo, meta, onDismiss = { detailId = null }, onEdit = { editingId = id; detailId = null })
        } else detailId = null
    }
}

private fun createCameraUri(ctx: Context): Uri {
    val dir = File(ctx.cacheDir, "camera").apply { mkdirs() }
    val f = File(dir, "cap_${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
}

// ============================== 照片墙 ==============================

@Composable
private fun PhotoWallContent(
    repo: SpaceRepository,
    onAdd: () -> Unit,
    onCamera: () -> Unit,
    onEdit: (String) -> Unit,
    onDetail: (String) -> Unit
) {
    val c = LocalCute.current
    val state by repo.state.collectAsState()
    val photos = state.photos.sortedBy { it.ts }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CuteButton("添加照片", onAdd, icon = "🖼️", small = true, modifier = Modifier.weight(1f))
        CuteButton("拍一张", onCamera, icon = "📷", gradient = false, small = true, modifier = Modifier.weight(1f))
    }
    Spacer(Modifier.height(10.dp))
    if (photos.isEmpty()) {
        GlassCard(Modifier.fillMaxWidth(), padding = 18.dp) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text("🧸", fontSize = 36.sp)
                Text("照片墙还是空的", color = c.text, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp))
                Text("上传第一张属于你们的拍立得吧～\n长按照片还能拖动、缩放、旋转，自由排版成手账风 ✨", color = c.sub, fontSize = 12.sp, textAlign = TextAlign.Center, lineHeight = 18.sp)
            }
        }
    } else {
        Text("长按照片：自由拖动 / 双指缩放旋转 · 点一下：查看详情", color = c.sub, fontSize = 11.sp, modifier = Modifier.padding(bottom = 8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            photos.chunked(2).forEachIndexed { rowIdx, row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEachIndexed { idx, p ->
                        val staggered = (rowIdx + idx) % 2 == 1
                        PolaroidCard(
                            repo = repo, meta = p,
                            isCover = state.meta.coverPhotoId == p.id,
                            modifier = Modifier.weight(1f).padding(top = if (staggered) 14.dp else 0.dp),
                            onClick = { onDetail(p.id) },
                            onLongClick = { onEdit(p.id) }
                        )
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PolaroidCard(
    repo: SpaceRepository, meta: PhotoMeta, isCover: Boolean,
    modifier: Modifier = Modifier, onClick: () -> Unit, onLongClick: () -> Unit
) {
    val c = LocalCute.current
    val density = LocalDensity.current
    Box(modifier.graphicsLayer {
        rotationZ = meta.rot
        scaleX = meta.scale
        scaleY = meta.scale
        translationX = with(density) { meta.x.dp.toPx() }
        translationY = with(density) { meta.y.dp.toPx() }
        shadowElevation = 14f
        shape = RoundedCornerShape(6.dp)
        clip = false
    }) {
        // 拍立得相框
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                .background(Color(0xFFFFFDF8))
                .pointerInput(meta.id) {
                    detectTapGestures(onTap = { onClick() }, onLongPress = { onLongClick() })
                }
                .padding(8.dp)
        ) {
            Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(3.dp)).background(Color(0xFFEFE9F5))) {
                BlobImage(repo, meta.id, Modifier.fillMaxSize())
            }
            Spacer(Modifier.height(6.dp))
            Text(
                meta.title.ifEmpty { meta.desc.ifEmpty { "我们的回忆" } },
                color = Color(0xFF5B4A66), fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    meta.takenDate.ifEmpty { Dates.dateOnly(meta.ts) },
                    color = Color(0xFFA796B3), fontSize = 10.sp, fontStyle = FontStyle.Italic, fontFamily = FontFamily.Cursive,
                    modifier = Modifier.weight(1f)
                )
                if (isCover) Text("💗封面", fontSize = 9.sp, color = Color(0xFFFF6E9C))
            }
        }
        // 胶带装饰
        Box(
            Modifier.align(Alignment.TopCenter).padding(top = 0.dp)
                .width(54.dp).height(16.dp).graphicsLayer { rotationZ = -3f }
                .background(
                    Brush.horizontalGradient(
                        listOf(c.primary.copy(alpha = 0.55f), c.accent.copy(alpha = 0.5f), c.primary.copy(alpha = 0.55f))
                    )
                )
        )
        if (meta.from != repo.myId) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(4.dp).clip(CircleShape).background(Color(0xFFFF8FB1)),
                contentAlignment = Alignment.Center
            ) { Text("TA", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)) }
        }
    }
}

@Composable
private fun PhotoEditorDialog(meta: PhotoMeta, repo: SpaceRepository, onDismiss: () -> Unit) {
    val c = LocalCute.current
    val density = LocalDensity.current
    var dx by remember { mutableStateOf(meta.x) }
    var dy by remember { mutableStateOf(meta.y) }
    var sc by remember { mutableStateOf(meta.scale) }
    var rot by remember { mutableStateOf(meta.rot) }
    Dialog(onDismissRequest = {}) {
        GlassCard(Modifier.fillMaxWidth(), padding = 16.dp) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("自由排版 ✨", color = c.text, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                Text("拖动移动 · 双指缩放 · 双指旋转", color = c.sub, fontSize = 11.sp)
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(18.dp)).background(c.bgMid.copy(alpha = 0.5f))
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, rotation ->
                                dx += pan.x / density.density
                                dy += pan.y / density.density
                                sc = (sc * zoom).coerceIn(0.6f, 2.4f)
                                rot += rotation
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        Modifier.width(180.dp).graphicsLayer {
                            translationX = with(density) { dx.dp.toPx() }
                            translationY = with(density) { dy.dp.toPx() }
                            scaleX = sc; scaleY = sc; rotationZ = rot
                        }.clip(RoundedCornerShape(6.dp)).background(Color(0xFFFFFDF8)).padding(6.dp)
                    ) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(3.dp))) {
                            BlobImage(repo, meta.id, Modifier.fillMaxSize())
                        }
                        Text(meta.title.ifEmpty { "我们的回忆" }, color = Color(0xFF5B4A66), fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CuteButton("复位", { dx = 0f; dy = 0f; sc = 1f; rot = 0f }, gradient = false, small = true)
                    CuteButton("取消", { onDismiss() }, gradient = false, small = true)
                    CuteButton("完成", {
                        repo.updatePhoto(meta.id) { it.copy(x = dx, y = dy, scale = sc, rot = rot) }
                        onDismiss()
                    }, small = true)
                }
            }
        }
    }
}

@Composable
private fun PhotoDetailDialog(repo: SpaceRepository, meta: PhotoMeta, onDismiss: () -> Unit, onEdit: () -> Unit) {
    val c = LocalCute.current
    var editing by remember { mutableStateOf(false) }
    var title by remember(meta.id) { mutableStateOf(meta.title) }
    var desc by remember(meta.id) { mutableStateOf(meta.desc) }
    var takenDate by remember(meta.id) { mutableStateOf(meta.takenDate) }
    var place by remember(meta.id) { mutableStateOf(meta.place) }
    var category by remember(meta.id) { mutableStateOf(meta.category) }
    var confirmDelete by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }
    val mine = meta.from == repo.myId
    Dialog(onDismissRequest = { onDismiss() }) {
        GlassCard(Modifier.fillMaxWidth(), padding = 16.dp) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(18.dp))) {
                    BlobImage(repo, meta.id, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
                Spacer(Modifier.height(10.dp))
                if (!editing) {
                    Text(meta.title.ifEmpty { "未命名照片" }, color = c.text, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                    if (meta.desc.isNotEmpty()) Text(meta.desc, color = c.sub, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PillTag(meta.category, c.primary)
                        if (meta.takenDate.isNotEmpty()) PillTag("📅 ${meta.takenDate}", c.secondary)
                        if (meta.place.isNotEmpty()) PillTag("📍 ${meta.place}", c.accent)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CuteButton("自由排版", onEdit, icon = "✋", gradient = false, small = true, modifier = Modifier.weight(1f))
                        if (mine) CuteButton("编辑信息", { editing = true }, icon = "✏️", gradient = false, small = true, modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CuteButton("设为首页封面", { repo.setCoverPhoto(meta.id); Toast.makeText(repo.app, "已设为首页封面 💗", Toast.LENGTH_SHORT).show() }, icon = "💗", small = true, modifier = Modifier.weight(1f))
                        if (mine) CuteButton("删除", { confirmDelete = true }, icon = "🗑️", gradient = false, small = true, modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                    CuteButton("关闭", onDismiss, gradient = false, small = true, modifier = Modifier.fillMaxWidth())
                } else {
                    CuteTextField(value = title, onValueChange = { title = it.take(20) }, label = "标题")
                    Spacer(Modifier.height(8.dp))
                    CuteTextField(value = desc, onValueChange = { desc = it.take(60) }, label = "描述 / 手写留言")
                    Spacer(Modifier.height(8.dp))
                    CuteTextField(value = place, onValueChange = { place = it.take(20) }, label = "地点")
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CuteButton("📅 ${takenDate.ifEmpty { "选择日期" }}", { pickDate = true }, gradient = false, small = true)
                        Spacer(Modifier.width(8.dp))
                        listOf("日常", "约会", "旅行", "纪念日").forEach { cat ->
                            Box(Modifier.clip(RoundedCornerShape(50)).clickable { category = cat }.padding(2.dp)) {
                                PillTag(cat, c.primary, filled = category == cat)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CuteButton("取消", { editing = false }, gradient = false, small = true)
                        CuteButton("保存", {
                            repo.updatePhoto(meta.id) { it.copy(title = title.trim(), desc = desc.trim(), place = place.trim(), takenDate = takenDate, category = category) }
                            editing = false
                        }, small = true)
                    }
                }
            }
        }
    }
    if (pickDate) {
        CuteDatePickerDialog(initial = takenDate, title = "拍摄日期", onPick = { takenDate = it }, onDismiss = { pickDate = false })
    }
    if (confirmDelete) {
        CuteDialog(
            title = "确定删除这张照片吗？", emoji = "🗑️",
            text = "删除后双方手机上的照片墙都会移除它，而且无法恢复。",
            confirmText = "删除", dismissText = "再想想",
            onConfirm = {
                repo.deletePhoto(meta.id)
                confirmDelete = false
                onDismiss()
            },
            onDismiss = { confirmDelete = false }
        )
    }
}

// ============================== 时间轴 ==============================

data class TimelineItem(val ts: Long, val emoji: String, val title: String, val note: String, val eventId: String? = null)

@Composable
private fun TimelineContent(repo: SpaceRepository) {
    val c = LocalCute.current
    val state by repo.state.collectAsState()
    val ctx = LocalContext.current
    var showAdd by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(Dates.todayStr()) }
    var pickDate by remember { mutableStateOf(false) }
    var deleteItem by remember { mutableStateOf<TimelineItem?>(null) }

    val items = buildList {
        if (state.meta.togetherSince.isNotEmpty()) {
            Dates.parse(state.meta.togetherSince)?.let { d ->
                add(TimelineItem(d.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(), "💞", "我们在一起啦", "从 ${state.meta.togetherSince} 开始的故事"))
            }
        }
        state.photos.forEach { p ->
            add(TimelineItem(p.ts, "📸", "上传了照片「${p.title.ifEmpty { "无题" }}」", listOfNotNull(p.desc.takeIf { it.isNotEmpty() }, p.place.takeIf { it.isNotEmpty() }).joinToString(" · ")))
        }
        state.filmHistory.forEach { f ->
            add(TimelineItem(f.ts, "🎬", "一起看了《${f.title}》", "我们共同的第 ${state.filmHistory.size} 次观影"))
        }
        state.events.forEach { e ->
            add(TimelineItem(e.ts, "✨", e.title, e.note, e.id))
        }
    }.sortedByDescending { it.ts }

    var addMonth by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("我们的时间轴 · 共 ${items.size} 个瞬间", color = c.sub, fontSize = 12.sp, modifier = Modifier.weight(1f))
        CuteButton("＋ 添加回忆", {
            title = ""; note = ""; date = Dates.todayStr()
            showAdd = true
        }, icon = "✍️", small = true)
    }
    Spacer(Modifier.height(10.dp))
    if (items.isEmpty()) {
        GlassCard(Modifier.fillMaxWidth(), padding = 18.dp) {
            Text("还没有回忆，上传照片、一起看部电影，或者手动写一条吧 ✨", color = c.sub, fontSize = 12.sp)
        }
    } else {
        Column {
            items.forEachIndexed { idx, item ->
                val ym = Dates.yearMonthDay(item.ts)
                if (ym != addMonth) {
                    addMonth = ym
                    Text(" $ym", color = c.primaryDeep, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 6.dp))
                }
                Row(Modifier.fillMaxWidth()) {
                    Column(Modifier.width(34.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.size(30.dp).clip(CircleShape).background(c.card),
                            contentAlignment = Alignment.Center
                        ) { Text(item.emoji, fontSize = 14.sp) }
                        if (idx < items.size - 1) {
                            Box(Modifier.width(2.dp).height(58.dp).background(c.primary.copy(alpha = 0.3f)))
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    GlassCard(Modifier.weight(1f).padding(bottom = 10.dp), padding = 12.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(item.title, color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                if (item.note.isNotEmpty()) Text(item.note, color = c.sub, fontSize = 12.sp)
                                Text(Dates.yearMonthDay(item.ts), color = c.sub.copy(alpha = 0.7f), fontSize = 10.sp)
                            }
                            if (item.eventId != null) {
                                Text("🗑️", fontSize = 14.sp, modifier = Modifier.clip(CircleShape).clickable { deleteItem = item }.padding(6.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAdd) {
        CuteDialog(
            title = "写一条新的回忆", emoji = "✍️", confirmText = "保存", dismissText = "取消",
            onConfirm = {
                if (title.trim().isEmpty()) Toast.makeText(ctx, "先写个标题吧～", Toast.LENGTH_SHORT).show()
                else {
                    val ts = Dates.parse(date)?.atTime(12, 0)?.atZone(java.time.ZoneId.systemDefault())?.toInstant()?.toEpochMilli() ?: System.currentTimeMillis()
                    repo.addEvent(title.trim(), note.trim(), ts)
                    showAdd = false
                }
            },
            onDismiss = { showAdd = false }
        ) {
            Column {
                CuteTextField(value = title, onValueChange = { title = it.take(20) }, label = "标题", placeholder = "比如：第一次一起看海")
                Spacer(Modifier.height(8.dp))
                CuteTextField(value = note, onValueChange = { note = it.take(60) }, label = "想说的话（选填）")
                Spacer(Modifier.height(8.dp))
                CuteButton("📅 $date", { pickDate = true }, gradient = false, small = true)
            }
        }
    }
    if (pickDate) {
        CuteDatePickerDialog(initial = date, title = "回忆的日期", onPick = { date = it }, onDismiss = { pickDate = false })
    }
    deleteItem?.let { it0 ->
        CuteDialog(
            title = "删除这条回忆吗？", emoji = "🗑️", text = "「${it0.title}」删除后双方都会看不到哦。",
            confirmText = "删除", dismissText = "再想想",
            onConfirm = {
                it0.eventId?.let { repo.deleteEvent(it) }
                deleteItem = null
            },
            onDismiss = { deleteItem = null }
        )
    }
}

// ============================== 纪念日 ==============================

@Composable
private fun AnniversariesContent(repo: SpaceRepository) {
    val c = LocalCute.current
    val state by repo.state.collectAsState()
    val ctx = LocalContext.current
    var showAdd by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(Dates.todayStr()) }
    var yearly by remember { mutableStateOf(true) }
    var pickDate by remember { mutableStateOf(false) }
    var editField by remember { mutableStateOf<String?>(null) }
    var editInitial by remember { mutableStateOf("") }
    var deleteAnniv by remember { mutableStateOf<String?>(null) }

    val since = state.meta.togetherSince
    val days = Dates.daysSince(since)

    GlassCard(Modifier.fillMaxWidth(), padding = 18.dp) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Text("💞 我们在一起", color = c.sub, fontSize = 12.sp)
            Text(
                if (days != null) "${days.coerceAtLeast(0)} 天" else "未设置",
                color = c.primaryDeep, fontSize = 34.sp, fontWeight = FontWeight.Black,
                modifier = Modifier.clickable { editField = "since"; editInitial = since }
            )
            Text("点这里可以修改在一起的日子 ✏️", color = c.sub, fontSize = 10.sp)
        }
    }

    Spacer(Modifier.height(10.dp))
    listOf(
        Triple("💌", "相识的日子", state.meta.metSince) to "met",
        Triple("✈️", "下次见面", state.meta.nextMeet) to "meet"
    ).forEach { (info, key) ->
        val (emoji, label, value) = info
        GlassCard(Modifier.fillMaxWidth().padding(bottom = 8.dp), padding = 14.dp, onClick = {
            editField = key; editInitial = value
        }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(emoji, fontSize = 22.sp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(label, color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(value.ifEmpty { "还没有设置，点我添加" }, color = c.sub, fontSize = 12.sp)
                }
                val sub = when (key) {
                    "meet" -> Dates.daysUntil(value)?.let { if (it >= 0) "还有 $it 天" else "已经见面 ${-it} 天" }
                    else -> Dates.daysSince(value)?.let { "已经 $it 天" }
                }
                if (sub != null) PillTag(sub, c.accent) else Text("›", color = c.sub, fontSize = 20.sp)
            }
        }
    }

    Spacer(Modifier.height(6.dp))
    SectionTitle("我们的纪念日", "🎀", trailing = {
        Text("＋ 添加", color = c.primaryDeep, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(50)).clickable { title = ""; date = Dates.todayStr(); yearly = true; showAdd = true }.padding(horizontal = 8.dp, vertical = 4.dp))
    })
    Spacer(Modifier.height(8.dp))
    if (state.anniversaries.isEmpty()) {
        GlassCard(Modifier.fillMaxWidth(), padding = 16.dp) {
            Text("还没有自定义纪念日～ 比如：第一次约会、第一次看电影、TA 的生日，都可以记下来 🎂", color = c.sub, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
    state.anniversaries.sortedBy { it.date }.forEach { a ->
        GlassCard(Modifier.fillMaxWidth().padding(bottom = 8.dp), padding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(c.primary.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) { Text("🎀", fontSize = 18.sp) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.title, color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(a.date + if (a.yearly) " · 每年" else " · 仅一次", color = c.sub, fontSize = 11.sp)
                }
                if (a.yearly) {
                    Dates.nextAnniversary(a.date)?.let { (d, n) ->
                        PillTag(if (d == 0L) "就是今天 🎉" else "还有 $d 天", if (d <= 7) c.primary else c.secondary)
                    }
                } else {
                    val d = Dates.daysUntil(a.date)
                    if (d != null) PillTag(if (d >= 0) "还有 $d 天" else "已过 ${-d} 天", c.secondary)
                }
                Spacer(Modifier.width(6.dp))
                Text("🗑️", fontSize = 14.sp, modifier = Modifier.clip(CircleShape).clickable { deleteAnniv = a.id }.padding(6.dp))
            }
        }
    }
    Spacer(Modifier.height(8.dp))

    if (showAdd) {
        CuteDialog(
            title = "添加纪念日", emoji = "🎀", confirmText = "保存", dismissText = "取消",
            onConfirm = {
                if (title.trim().isEmpty()) Toast.makeText(ctx, "给纪念日起个名字吧～", Toast.LENGTH_SHORT).show()
                else {
                    repo.addAnniversary(title.trim(), date, yearly)
                    showAdd = false
                }
            },
            onDismiss = { showAdd = false }
        ) {
            Column {
                CuteTextField(value = title, onValueChange = { title = it.take(16) }, label = "纪念日名称", placeholder = "比如：第一次约会")
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CuteButton("📅 $date", { pickDate = true }, gradient = false, small = true)
                    Spacer(Modifier.width(8.dp))
                    CuteButton(if (yearly) "每年重复 ✓" else "仅一次", { yearly = !yearly }, gradient = false, small = true)
                }
            }
        }
    }
    if (pickDate) {
        CuteDatePickerDialog(initial = date, title = "选择日期", onPick = { date = it }, onDismiss = { pickDate = false })
    }
    deleteAnniv?.let { id ->
        CuteDialog(
            title = "删除这个纪念日吗？", emoji = "🎀", text = "删除后双方都会移除这个纪念日。",
            confirmText = "删除", dismissText = "再想想",
            onConfirm = { repo.deleteAnniversary(id); deleteAnniv = null },
            onDismiss = { deleteAnniv = null }
        )
    }
    editField?.let { field ->
        CuteDatePickerDialog(
            initial = editInitial, title = when (field) {
                "since" -> "我们在一起的日子"
                "met" -> "相识的日子"
                else -> "下次见面的日子"
            },
            onPick = { picked ->
                repo.saveMeta { m ->
                    when (field) {
                        "since" -> m.copy(togetherSince = picked)
                        "met" -> m.copy(metSince = picked)
                        else -> m.copy(nextMeet = picked)
                    }
                }
                editField = null
            },
            onDismiss = { editField = null }
        )
    }
}
