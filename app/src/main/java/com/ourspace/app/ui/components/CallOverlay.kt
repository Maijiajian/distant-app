package com.ourspace.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.ourspace.app.data.SpaceRepository
import com.ourspace.app.ui.theme.LocalCute
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import kotlin.math.roundToInt

/**
 * 观影时的实时视频通话悬浮窗（可拖动 / 最小化）：
 * - 对方开摄像头 → 显示实时画面；关摄像头 → 显示对方账号头像（不是假画面）
 * - 自己可以单独隐藏预览；摄像头 / 麦克风可以独立开关，默认都关
 */
@Composable
fun CallOverlay(repo: SpaceRepository) {
    val c = LocalCute.current
    val st by repo.call.state.collectAsState()
    val cfg = LocalConfiguration.current
    val density = LocalDensity.current
    var offX by remember { mutableStateOf(0) }
    var offY by remember { mutableStateOf(0) }
    var minimized by remember { mutableStateOf(false) }
    var showSelf by remember { mutableStateOf(true) }

    if (!st.active) return
    val partner = repo.partnerProfile()
    val maxX = with(density) { (cfg.screenWidthDp.dp - 130.dp).toPx() }.toInt()
    val maxY = with(density) { (cfg.screenHeightDp.dp - 240.dp).toPx() }.toInt()
    val widthDp = if (minimized) 54.dp else 124.dp
    val heightDp = if (minimized) 54.dp else 168.dp

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .offset { IntOffset(offX.coerceIn(0, maxX.coerceAtLeast(0)), offY.coerceIn(0, maxY.coerceAtLeast(0))) }
                .width(widthDp - 8.dp)
                .clip(RoundedCornerShape(if (minimized) 50.dp else 18.dp))
                .background(Color(0xCC101638))
                .border(1.5.dp, c.primary.copy(alpha = 0.55f), RoundedCornerShape(if (minimized) 50.dp else 18.dp))
                .pointerInput(Unit) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        offX += drag.x.roundToInt()
                        offY += drag.y.roundToInt()
                    }
                }
                .clickable { if (minimized) minimized = false }
                .padding(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (minimized) {
                val icon = if (st.partnerCam) "🎥" else if (st.partnerMic) "🎙" else "💗"
                Text(icon, fontSize = 20.sp, modifier = Modifier.padding(8.dp))
            } else {
                Box(
                    Modifier.fillMaxWidth().height(104.dp).clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF141A40)),
                    contentAlignment = Alignment.Center
                ) {
                    // 一直挂着渲染器（收到第一帧就会回调），没画面时上面盖一层 TA 的头像
                    RemoteRenderer(repo, Modifier.fillMaxSize())
                    if (!st.partnerCam) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            AvatarView(repo, partner?.avatar ?: "cat", size = 52.dp, ring = c.secondary)
                            Spacer(Modifier.height(4.dp))
                            Text(partner?.nickname ?: "TA", color = c.text, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Text(
                                if (st.partnerMic) "🔊 已在通话" else "🎙 静音中",
                                color = c.sub, fontSize = 9.sp
                            )
                        }
                    }
                    if (st.camOn && showSelf) {
                        Box(
                            Modifier.align(Alignment.BottomEnd).size(44.dp).padding(2.dp)
                                .clip(RoundedCornerShape(10.dp)).background(Color(0xAA000000))
                                .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(10.dp))
                        ) {
                            LocalRenderer(repo, Modifier.fillMaxSize())
                        }
                    }
                }
                Text(
                    when (st.conn) {
                        "connected" -> "已连接"
                        "connecting" -> "连接中…"
                        "reconnecting" -> "重连中…"
                        "failed" -> "连接失败"
                        else -> "等待对方…"
                    },
                    color = if (st.conn == "connected") Color(0xFF4ED49A) else c.sub,
                    fontSize = 9.sp, modifier = Modifier.padding(top = 3.dp)
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 3.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CallBtn(if (st.camOn) "🎥" else "📷", active = st.camOn) { repo.call.setCam(!st.camOn) }
                    CallBtn(if (st.micOn) "🎙" else "🔇", active = st.micOn) { repo.call.setMic(!st.micOn) }
                    if (st.camOn) CallBtn("🔄", active = false) { repo.call.switchCamera() }
                    CallBtn("➖", active = false) { minimized = true }
                    CallBtn("⛔", active = false) { repo.call.hangUp() }
                }
                if (st.camOn) {
                    Text(
                        if (showSelf) "点这里隐藏自己画面" else "点这里显示自己画面",
                        color = c.sub, fontSize = 8.sp,
                        modifier = Modifier.padding(top = 2.dp).clickable { showSelf = !showSelf }
                    )
                }
                if (st.err.isNotEmpty()) {
                    Text(st.err, color = c.accent, fontSize = 8.sp, maxLines = 2, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
    }
}

@Composable
private fun CallBtn(text: String, active: Boolean, onClick: () -> Unit) {
    val c = LocalCute.current
    Box(
        Modifier.size(26.dp).clip(CircleShape)
            .background(if (active) c.primary.copy(alpha = 0.35f) else Color(0x33FFFFFF))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) { Text(text, fontSize = 12.sp) }
}

@Composable
private fun RemoteRenderer(repo: SpaceRepository, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx ->
            SurfaceViewRenderer(ctx).apply {
                init(repo.call.eglContext(), repo.call.remoteRendererEvents())
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL, RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                setEnableHardwareScaler(true)
                repo.call.attachRemote(this)
            }
        },
        modifier = modifier
    )
}

@Composable
private fun LocalRenderer(repo: SpaceRepository, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx ->
            SurfaceViewRenderer(ctx).apply {
                init(repo.call.eglContext(), null)
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL, RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                setMirror(true)
                repo.call.attachLocal(this)
            }
        },
        modifier = modifier
    )
}
