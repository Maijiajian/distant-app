package com.ourspace.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ourspace.app.R
import com.ourspace.app.data.PhotoMeta
import com.ourspace.app.data.SpaceRepository
import com.ourspace.app.data.TreeLayout
import com.ourspace.app.ui.screens.BlobImage

/** 最多挂多少张照片在树上，更早的留在时间轴里 */
private const val MAX_ON_TREE = 40

@Composable
fun PhotoTree(
    repo: SpaceRepository,
    photos: List<PhotoMeta>,
    onDetail: (String) -> Unit,
    onEdit: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val shown = remember(photos) { photos.takeLast(MAX_ON_TREE) }
    val result = remember(shown.map { it.id }) { TreeLayout.layout(shown.size) }
    BoxWithConstraints(modifier.fillMaxWidth().aspectRatio(640f / 800f)) {
        val w = maxWidth
        val h = maxHeight
        Image(
            painter = painterResource(R.drawable.hand_tree),
            contentDescription = "照片树",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )
        shown.forEachIndexed { i, meta ->
            val spot = result.spots.getOrNull(i) ?: return@forEachIndexed
            val cardW = w * 0.135f * result.scale
            OrnamentCard(
                repo = repo,
                meta = meta,
                cardW = cardW,
                index = i,
                modifier = Modifier.offset(
                    x = w * (spot.xPercent / 100f) - cardW / 2f,
                    y = h * (spot.yPercent / 100f)
                ),
                onClick = { onDetail(meta.id) },
                onLongClick = { onEdit(meta.id) }
            )
        }
    }
}

@Composable
private fun OrnamentCard(
    repo: SpaceRepository,
    meta: PhotoMeta,
    cardW: Dp,
    index: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val transition = rememberInfiniteTransition(label = "ornSwing")
    val angle by transition.animateFloat(
        initialValue = -2.4f,
        targetValue = 2.4f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3400, delayMillis = (index * 370) % 3400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ornAngle"
    )
    Column(
        modifier = modifier
            .width(cardW)
            .graphicsLayer {
                rotationZ = angle
                transformOrigin = TransformOrigin(0.5f, 0f)
            },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier
                .width(2.dp)
                .height((cardW.value * 0.14f).coerceIn(3f, 9f).dp)
                .background(Brush.verticalGradient(listOf(Color(0x33D6E8FF), Color(0xE6D6E8FF))))
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(7.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFE9EFFF))))
                .pointerInput(meta.id) { detectTapGestures(onTap = { onClick() }, onLongPress = { onLongClick() }) }
                .padding(cardW * 0.06f),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFFDDE6FF))
            ) {
                BlobImage(repo, meta.id, Modifier.fillMaxSize())
            }
            Text(
                text = meta.title.ifEmpty { "我们的瞬间" },
                color = Color(0xFF33406E),
                fontSize = (cardW.value * 0.16f).coerceIn(6.5f, 12f).sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = cardW * 0.04f)
            )
        }
    }
}
