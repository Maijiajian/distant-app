package com.ourspace.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ourspace.app.R
import com.ourspace.app.core.Crypto
import com.ourspace.app.data.SpaceRepository
import com.ourspace.app.ui.theme.LocalCute
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.sin
import kotlin.random.Random

object Stickers {
    val keys = listOf("bunny", "cat", "bear", "chick", "frog", "fox")
    fun resOf(key: String): Int = when (key) {
        "bunny" -> R.drawable.avatar_bunny
        "cat" -> R.drawable.avatar_cat
        "bear" -> R.drawable.avatar_bear
        "chick" -> R.drawable.avatar_chick
        "frog" -> R.drawable.avatar_frog
        "fox" -> R.drawable.avatar_fox
        else -> R.drawable.avatar_bunny
    }
    val names = mapOf(
        "bunny" to "小兔", "cat" to "小猫", "bear" to "小熊",
        "chick" to "小鸡", "frog" to "小蛙", "fox" to "小狐"
    )
}

object Statuses {
    val list = listOf(
        "online" to ("✨" to "在线"),
        "study" to ("📖" to "学习中"),
        "class" to ("📚" to "上课中"),
        "work" to ("💻" to "工作中"),
        "eat" to ("🍚" to "吃饭中"),
        "rest" to ("🛋️" to "休息中"),
        "sleep" to ("💤" to "睡觉中"),
        "out" to ("🚶" to "出门中"),
        "miss" to ("💗" to "想你了")
    )
    fun of(key: String): Pair<String, String> = list.firstOrNull { it.first == key }?.second ?: ("💭" to key.ifEmpty { "在线" })
}

@Composable
fun CuteBackground(
    modifier: Modifier = Modifier,
    animate: Boolean = true,
    bgImagePath: String? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val c = LocalCute.current
    val animateNow = animate && !com.ourspace.app.ui.theme.LocalReduceMotion.current
    Box(modifier = modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(c.bgTop, c.bgMid, c.bgBottom)))
        )
        if (bgImagePath != null && File(bgImagePath).exists()) {
            AsyncImage(
                model = File(bgImagePath),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(0.dp))
            )
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
                c.bgTop.copy(alpha = 0.78f), c.bgMid.copy(alpha = 0.70f), c.bgBottom.copy(alpha = 0.86f)
            ))))
        }
        val transition = rememberInfiniteTransition(label = "sky")
        val twinkle by transition.animateFloat(
            initialValue = 0.35f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Reverse), label = "twinkle"
        )
        val drift by transition.animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Reverse), label = "drift"
        )
        // 偶尔划过的流星（与网页版一致）
        val shoot by transition.animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(12000, easing = LinearEasing), RepeatMode.Restart), label = "shoot"
        )
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val rnd = Random(42)
            repeat(26) { i ->
                val x = rnd.nextFloat() * size.width
                val y = rnd.nextFloat() * size.height * 0.92f
                val r = 1.6f + rnd.nextFloat() * 3.2f
                val a = if (animateNow) (0.25f + 0.65f * twinkle * (0.4f + 0.6f * rnd.nextFloat())) else 0.45f
                drawCircle(
                    color = if (c.dark) Color(0xFFFFF4C9) else Color.White,
                    radius = r, center = Offset(x, y), alpha = a
                )
                if (i % 5 == 0) {
                    drawSparkle(Offset(x, y), r * 3.4f, (if (c.dark) Color(0xFFFFE9A8) else Color.White).copy(alpha = a * 0.85f))
                }
            }
            // soft pastel blobs
            drawCircle(
                brush = Brush.radialGradient(listOf(c.primary.copy(alpha = if (c.dark) 0.16f else 0.20f), Color.Transparent)),
                radius = size.width * 0.62f,
                center = Offset(size.width * (0.12f + 0.08f * drift), size.height * 0.10f)
            )
            drawCircle(
                brush = Brush.radialGradient(listOf(c.secondary.copy(alpha = if (c.dark) 0.18f else 0.22f), Color.Transparent)),
                radius = size.width * 0.70f,
                center = Offset(size.width * (0.92f - 0.06f * drift), size.height * 0.80f)
            )
            drawCircle(
                brush = Brush.radialGradient(listOf(c.accent.copy(alpha = if (c.dark) 0.10f else 0.16f), Color.Transparent)),
                radius = size.width * 0.45f,
                center = Offset(size.width * 0.78f, size.height * 0.18f)
            )
            // 流星：每 12 秒划过一次
            if (animateNow && c.dark && shoot > 0.82f) {
                val t = (shoot - 0.82f) / 0.18f
                val sx = size.width * (-0.15f + t * 1.3f)
                val sy = size.height * (0.08f + t * 0.28f)
                val tail = size.width * 0.16f
                val fade = (1f - t).coerceIn(0f, 1f)
                drawLine(
                    brush = Brush.linearGradient(
                        listOf(Color.Transparent, Color.White.copy(alpha = 0.95f * fade), Color(0xFFBEE4FF).copy(alpha = fade)),
                        start = Offset(sx - tail, sy - tail * 0.28f), end = Offset(sx, sy)
                    ),
                    start = Offset(sx - tail, sy - tail * 0.28f), end = Offset(sx, sy), strokeWidth = 2.4f
                )
                drawCircle(Color.White.copy(alpha = fade), radius = 2.6f, center = Offset(sx, sy))
            }
        }
        content()
    }
}

fun DrawScope.drawSparkle(center: Offset, r: Float, color: Color) {
    val path = Path()
    val inner = r * 0.26f
    for (i in 0 until 8) {
        val ang = Math.toRadians((i * 45 - 90).toDouble())
        val rr = if (i % 2 == 0) r else inner
        val px = center.x + (Math.cos(ang) * rr).toFloat()
        val py = center.y + (Math.sin(ang) * rr).toFloat()
        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
    }
    path.close()
    drawPath(path, color)
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    padding: Dp = 18.dp,
    shape: RoundedCornerShape = RoundedCornerShape(28.dp),
    content: @Composable () -> Unit
) {
    val c = LocalCute.current
    var mod = modifier
        .shadow(8.dp, shape, ambientColor = c.primary.copy(alpha = 0.35f), spotColor = c.primary.copy(alpha = 0.35f))
        .clip(shape)
        .background(if (c.dark) c.card.copy(alpha = 0.92f) else c.card.copy(alpha = 0.86f))
        .border(1.5.dp, c.cardBorder.copy(alpha = if (c.dark) 0.25f else 0.9f), shape)
    if (onClick != null) {
        mod = mod.clickable(onClick = onClick)
    }
    Box(mod.padding(padding)) { content() }
}

@Composable
fun CuteButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: String = "",
    enabled: Boolean = true,
    gradient: Boolean = true,
    small: Boolean = false
) {
    val c = LocalCute.current
    val shape = RoundedCornerShape(50)
    val bg = if (gradient) {
        Brush.horizontalGradient(
            listOf(
                if (enabled) c.primary else c.sub.copy(alpha = 0.4f),
                if (enabled) c.secondary else c.sub.copy(alpha = 0.4f)
            )
        )
    } else {
        Brush.horizontalGradient(listOf(c.card, c.card))
    }
    Box(
        modifier
            .shadow(if (enabled) 8.dp else 0.dp, shape, ambientColor = c.primary.copy(alpha = 0.5f), spotColor = c.primary.copy(alpha = 0.5f))
            .clip(shape)
            .background(bg)
            .then(if (!gradient) Modifier.border(2.dp, c.primary.copy(alpha = 0.6f), shape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = if (small) 16.dp else 24.dp, vertical = if (small) 9.dp else 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (icon.isNotEmpty()) {
                Text(icon, fontSize = if (small) 14.sp else 18.sp)
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text,
                color = if (gradient) Color.White else c.primaryDeep,
                fontWeight = FontWeight.Bold,
                fontSize = if (small) 13.sp else 16.sp
            )
        }
    }
}

@Composable
fun CuteTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    label: String = "",
    singleLine: Boolean = true,
    numeric: Boolean = false,
    maxLines: Int = 1,
    password: Boolean = false,
    trailing: (@Composable () -> Unit)? = null
) {
    val c = LocalCute.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        placeholder = { if (placeholder.isNotEmpty()) Text(placeholder, color = c.sub.copy(alpha = 0.7f)) },
        label = if (label.isNotEmpty()) ({ Text(label, color = c.sub) }) else null,
        singleLine = singleLine,
        maxLines = maxLines,
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text),
        shape = RoundedCornerShape(20.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = c.primary,
            unfocusedBorderColor = c.primary.copy(alpha = 0.25f),
            focusedContainerColor = if (c.dark) c.card.copy(alpha = 0.75f) else Color.White.copy(alpha = 0.85f),
            unfocusedContainerColor = if (c.dark) c.card.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.75f),
            focusedTextColor = c.text,
            unfocusedTextColor = c.text,
            cursorColor = c.primary,
            focusedLabelColor = c.primary
        ),
        trailingIcon = trailing
    )
}

@Composable
fun AvatarView(
    repo: SpaceRepository,
    avatar: String,
    size: Dp = 48.dp,
    ring: Color = LocalCute.current.primary,
    modifier: Modifier = Modifier
) {
    val c = LocalCute.current
    Box(
        modifier
            .size(size)
            .shadow(4.dp, CircleShape)
            .clip(CircleShape)
            .background(c.card)
            .border(2.5.dp, ring, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (avatar.startsWith("p:")) {
            val blobId = avatar.removePrefix("p:")
            val file = remember(blobId) { repo.blobFile(blobId) }
            var exists by remember(blobId) { mutableStateOf(file.exists()) }
            LaunchedEffect(blobId) {
                repo.blobEvents.collect {
                    if (it == blobId || it == "ack:$blobId") exists = file.exists()
                }
            }
            if (exists) {
                AsyncImage(
                    model = file,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(CircleShape)
                )
            } else {
                LaunchedEffect(blobId) { repo.requestBlobIfMissing(blobId) }
                Image(
                    painter = painterResource(Stickers.resOf("bunny")),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize().clip(CircleShape)
                )
            }
        } else {
            Image(
                painter = painterResource(Stickers.resOf(avatar)),
                contentDescription = null,
                modifier = Modifier.fillMaxSize().clip(CircleShape)
            )
        }
    }
}

@Composable
fun PillTag(text: String, color: Color = LocalCute.current.primary, filled: Boolean = false) {
    val c = LocalCute.current
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (filled) color else color.copy(alpha = if (c.dark) 0.22f else 0.16f))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(text, color = if (filled) Color.White else color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun SectionTitle(text: String, emoji: String = "", modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    val c = LocalCute.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (emoji.isNotEmpty()) {
            Text(emoji, fontSize = 18.sp)
            Spacer(Modifier.width(6.dp))
        }
        Text(text, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
fun CuteDialog(
    title: String,
    emoji: String = "💗",
    text: String = "",
    confirmText: String = "确定",
    dismissText: String? = "取消",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    content: (@Composable () -> Unit)? = null
) {
    val c = LocalCute.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        shape = RoundedCornerShape(28.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(emoji, fontSize = 24.sp)
                Spacer(Modifier.width(8.dp))
                Text(title, color = c.text, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
            }
        },
        text = {
            Column {
                if (text.isNotEmpty()) Text(text, color = c.sub, fontSize = 14.sp, lineHeight = 21.sp)
                content?.invoke()
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(confirmText, color = c.primaryDeep, fontWeight = FontWeight.Bold) }
        },
        dismissButton = if (dismissText != null) {
            { TextButton(onClick = onDismiss) { Text(dismissText, color = c.sub) } }
        } else null
    )
}

/** 收到“想你”/点击“想你”时的爱心飘散动画 */
@Composable
fun HeartsOverlay(trigger: Int, modifier: Modifier = Modifier, emoji: String = "💗") {
    if (trigger <= 0) return
    val c = LocalCute.current
    val anim = remember(trigger) { Animatable(0f) }
    LaunchedEffect(trigger) { anim.animateTo(1f, tween(2200, easing = LinearEasing)) }
    val p = anim.value
    if (p >= 1f) return
    val hearts = remember(trigger) {
        List(12) { i ->
            Triple(
                Random.nextFloat(), // x fraction
                0.55f + Random.nextFloat() * 0.35f, // y fraction start
                Random.nextFloat() * 0.6f + 0.8f // size scale
            )
        }
    }
    androidx.compose.foundation.Canvas(modifier.fillMaxSize()) {
        hearts.forEachIndexed { i, (fx, fy, sc) ->
            val delay = i * 0.045f
            val local = ((p - delay) / (1 - delay).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
            if (local <= 0f) return@forEachIndexed
            val y = size.height * fy - local * size.height * 0.55f + sin(local * 12f + i) * 26f
            val x = size.width * fx + sin(local * 6f + i * 1.7f) * 40f
            val alpha = (1f - local * local).coerceIn(0f, 1f)
            val r = (16f + 10f * sc) * (0.6f + 0.4f * (1 - local))
            drawCircle(
                color = listOf(c.primary, c.secondary, c.accent)[i % 3].copy(alpha = alpha * 0.28f),
                radius = r * 1.5f, center = Offset(x, y)
            )
            drawHeart(Offset(x, y), r, listOf(c.primaryDeep, c.primary, c.secondary)[i % 3].copy(alpha = alpha))
        }
    }
}

fun DrawScope.drawHeart(center: Offset, r: Float, color: Color) {
    val path = Path()
    val x = center.x
    val y = center.y
    path.moveTo(x, y + r * 0.9f)
    path.cubicTo(x - r * 1.4f, y - r * 0.1f, x - r * 0.75f, y - r * 1.15f, x, y - r * 0.35f)
    path.cubicTo(x + r * 0.75f, y - r * 1.15f, x + r * 1.4f, y - r * 0.1f, x, y + r * 0.9f)
    path.close()
    drawPath(path, color)
}

@Composable
fun ScreenHeader(title: String, subtitle: String = "", onBack: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    val c = LocalCute.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(c.card.copy(alpha = 0.8f))
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) { Text("‹", color = c.text, fontSize = 24.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            if (subtitle.isNotEmpty()) Text(subtitle, color = c.sub, fontSize = 12.sp)
        }
        trailing?.invoke()
    }
}

@Composable
fun EmojiRound(text: String, size: Dp = 42.dp, bg: Color = LocalCute.current.card, onClick: (() -> Unit)? = null) {
    val c = LocalCute.current
    var m = Modifier.size(size).shadow(3.dp, CircleShape).clip(CircleShape).background(bg)
    if (onClick != null) m = m.clickable(onClick = onClick)
    Box(m, contentAlignment = Alignment.Center) { Text(text, fontSize = (size.value * 0.46f).sp) }
}

/** 任意线程都能安全调用的 Toast（内部切到主线程，避免后台线程弹 Toast 闪退） */
fun mainToast(ctx: android.content.Context, msg: String) {
    android.os.Handler(android.os.Looper.getMainLooper()).post {
        try {
            android.widget.Toast.makeText(ctx.applicationContext, msg, android.widget.Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
        }
    }
}

fun shortId(id: String): String = if (id.length > 8) id.take(8) else id

fun relativeTime(ts: Long, now: Long = System.currentTimeMillis()): String {
    if (ts <= 0) return "从未"
    val d = now - ts
    return when {
        d < 0 -> "刚刚"
        d < 60_000 -> "刚刚"
        d < 3600_000 -> "${d / 60_000} 分钟前"
        d < 86400_000 -> "${d / 3600_000} 小时前"
        d < 7 * 86400_000 -> "${d / 86400_000} 天前"
        else -> java.text.SimpleDateFormat("MM月dd日 HH:mm", java.util.Locale.CHINA).format(java.util.Date(ts))
    }
}
