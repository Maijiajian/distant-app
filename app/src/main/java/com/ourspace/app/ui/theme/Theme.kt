package com.ourspace.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

data class CutePalette(
    val id: String,
    val name: String,
    val emoji: String,
    val dark: Boolean,
    val bgTop: Color,
    val bgMid: Color,
    val bgBottom: Color,
    val card: Color,
    val cardBorder: Color,
    val primary: Color,
    val primaryDeep: Color,
    val secondary: Color,
    val accent: Color,
    val text: Color,
    val sub: Color,
    val bubbleMe: Color,
    val bubbleOther: Color,
    val navBg: Color
)

/** 与网页版一致的宇宙星空配色（默认主题） */
val StarSeaPalette = CutePalette(
    id = "starsea", name = "星海漫步", emoji = "🌌", dark = true,
    bgTop = Color(0xFF080C24), bgMid = Color(0xFF0F1540), bgBottom = Color(0xFF1B1250),
    card = Color(0xFF1C2458), cardBorder = Color(0xFF2A3468),
    primary = Color(0xFF7BD8FF), primaryDeep = Color(0xFF4FC3FF),
    secondary = Color(0xFFA78BFA), accent = Color(0xFFFFD27A),
    text = Color(0xFFEAEFFF), sub = Color(0xFF9AA6DC),
    bubbleMe = Color(0xFF4FA8FF), bubbleOther = Color(0xFF262E5F), navBg = Color(0xFF121842)
)

val SakuraPalette = CutePalette(
    id = "sakura", name = "樱粉奶糖", emoji = "🌸", dark = false,
    bgTop = Color(0xFFFFF2F8), bgMid = Color(0xFFFFE5F0), bgBottom = Color(0xFFEDE5FF),
    card = Color(0xFFFFFCFE), cardBorder = Color(0xFFFFFFFF),
    primary = Color(0xFFFF8FB1), primaryDeep = Color(0xFFFF6E9C),
    secondary = Color(0xFFA78BFA), accent = Color(0xFFFFC46B),
    text = Color(0xFF4E3B5C), sub = Color(0xFF9A88A8),
    bubbleMe = Color(0xFFFFA8C6), bubbleOther = Color(0xFFFFFFFF), navBg = Color(0xFFFFF8FC)
)

val StarryPalette = CutePalette(
    id = "starry", name = "星夜梦境", emoji = "🌙", dark = true,
    bgTop = Color(0xFF1B1830), bgMid = Color(0xFF241F3F), bgBottom = Color(0xFF2E2554),
    card = Color(0xFF332B57), cardBorder = Color(0xFF4A4078),
    primary = Color(0xFFB9A2FF), primaryDeep = Color(0xFF8E72F5),
    secondary = Color(0xFFF2A8CB), accent = Color(0xFFFFD98A),
    text = Color(0xFFF5F3FA), sub = Color(0xFFAFA8C9),
    bubbleMe = Color(0xFF7D64D9), bubbleOther = Color(0xFF443B6E), navBg = Color(0xFF221D3D)
)

val MintPalette = CutePalette(
    id = "mint", name = "薄荷汽水", emoji = "🍃", dark = false,
    bgTop = Color(0xFFF0FFF8), bgMid = Color(0xFFDFF8EF), bgBottom = Color(0xFFE0F0FF),
    card = Color(0xFFFFFFFE), cardBorder = Color(0xFFFFFFFF),
    primary = Color(0xFF5CCFB0), primaryDeep = Color(0xFF3DB594),
    secondary = Color(0xFF7FB5FF), accent = Color(0xFFFFC2A8),
    text = Color(0xFF33495A), sub = Color(0xFF7F97A6),
    bubbleMe = Color(0xFF9FEBD8), bubbleOther = Color(0xFFFFFFFF), navBg = Color(0xFFF6FFFB)
)

val WarmPalette = CutePalette(
    id = "warm", name = "焦糖日记", emoji = "🍮", dark = false,
    bgTop = Color(0xFFFFF9F0), bgMid = Color(0xFFFFEFDD), bgBottom = Color(0xFFFFE6E0),
    card = Color(0xFFFFFDF9), cardBorder = Color(0xFFFFFFFF),
    primary = Color(0xFFF6A96B), primaryDeep = Color(0xFFEB8E4B),
    secondary = Color(0xFFE78E8E), accent = Color(0xFFFFD166),
    text = Color(0xFF5A4636), sub = Color(0xFFA08D7B),
    bubbleMe = Color(0xFFFFC89E), bubbleOther = Color(0xFFFFFFFF), navBg = Color(0xFFFFFAF3)
)

val NightPalette = CutePalette(
    id = "night", name = "深夜奶咖", emoji = "☕", dark = true,
    bgTop = Color(0xFF201B26), bgMid = Color(0xFF2A2333), bgBottom = Color(0xFF352B40),
    card = Color(0xFF3A3146), cardBorder = Color(0xFF54466A),
    primary = Color(0xFFF4A6C2), primaryDeep = Color(0xFFE27BA4),
    secondary = Color(0xFFC0A6F5), accent = Color(0xFFFFD48F),
    text = Color(0xFFF7F2FA), sub = Color(0xFFB5A8BE),
    bubbleMe = Color(0xFF9B6DB8), bubbleOther = Color(0xFF4A3F5A), navBg = Color(0xFF2A2334)
)

val AllPalettes = listOf(StarSeaPalette, SakuraPalette, StarryPalette, MintPalette, WarmPalette, NightPalette)

val AccentPresets = listOf(
    "#7BD8FF" to "星海青", "#FF8FB1" to "樱粉", "#FF9F7E" to "蜜桃", "#FFC46B" to "奶油黄", "#7ED6A5" to "抹茶",
    "#6EC5F0" to "晴空蓝", "#A78BFA" to "葡萄紫", "#F27FA5" to "玫瑰", "#5CCFB0" to "薄荷"
)

val LocalCute = staticCompositionLocalOf { StarSeaPalette }
val LocalReduceMotion = staticCompositionLocalOf { false }

fun paletteById(id: String): CutePalette = AllPalettes.firstOrNull { it.id == id } ?: StarSeaPalette

fun parseHexColor(hex: String): Color? = try {
    if (hex.isBlank()) null else Color(android.graphics.Color.parseColor(hex))
} catch (e: Exception) {
    null
}

@Composable
fun CuteTheme(themeId: String, accentHex: String = "", reduceMotion: Boolean = false, content: @Composable () -> Unit) {
    var palette = paletteById(themeId)
    parseHexColor(accentHex)?.let { c ->
        palette = palette.copy(
            primary = c,
            primaryDeep = lerpColor(c, Color(0xFF3A2340), 0.22f),
            bubbleMe = lerpColor(c, Color.White, 0.35f)
        )
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        val activity = view.context as? Activity
        if (activity != null) {
            val window = activity.window
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !palette.dark
        }
    }
    val scheme = if (palette.dark) {
        darkColorScheme(
            primary = palette.primary, onPrimary = Color.White, secondary = palette.secondary,
            background = palette.bgMid, surface = palette.card, onSurface = palette.text,
            surfaceVariant = palette.card, onSurfaceVariant = palette.sub, outline = palette.sub
        )
    } else {
        lightColorScheme(
            primary = palette.primary, onPrimary = Color.White, secondary = palette.secondary,
            background = palette.bgMid, surface = palette.card, onSurface = palette.text,
            surfaceVariant = palette.card, onSurfaceVariant = palette.sub, outline = palette.sub
        )
    }
    CompositionLocalProvider(LocalCute provides palette, LocalReduceMotion provides reduceMotion) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

fun lerpColor(a: Color, b: Color, t: Float): Color = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = a.alpha + (b.alpha - a.alpha) * t
)
