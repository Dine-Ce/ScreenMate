package com.screenmate.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
data class GlassPalette(
    val isDark: Boolean,
    val scrimTop: Color,
    val scrimBottom: Color,
    val cardFill: Color,
    val cardFillStrong: Color,
    val cardBorder: Color,
    val pillFill: Color,
    val pillActiveFill: Color,
    val pillActiveText: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    val statusOk: Color,
    val statusWarn: Color,
    val inputFill: Color
)

val LightGlassPalette = GlassPalette(
    isDark = false,
    scrimTop = Color(0x42F5F4F8),
    scrimBottom = Color(0x661C1E26),
    cardFill = Color(0xB8F6F7FA),
    cardFillStrong = Color(0xD9FFFFFF),
    cardBorder = Color(0xCCFFFFFF),
    pillFill = Color(0xCCF3F5F9),
    pillActiveFill = Color(0xE6343844),
    pillActiveText = Color(0xFFFDFCFE),
    textPrimary = Color(0xFF282C36),
    textSecondary = Color(0xFF5A6070),
    textMuted = Color(0xFF838A9B),
    accent = Color(0xFF6B748B),
    statusOk = Color(0xFF4B8E72),
    statusWarn = Color(0xFFB3796B),
    inputFill = Color(0xD9FFFFFF)
)

val DarkGlassPalette = GlassPalette(
    isDark = true,
    scrimTop = Color(0x78141720),
    scrimBottom = Color(0xBA0C0E14),
    cardFill = Color(0xAD1A1E28),
    cardFillStrong = Color(0xCF222734),
    cardBorder = Color(0x4DECD0DF),
    pillFill = Color(0xBA232836),
    pillActiveFill = Color(0xE6E7CEDB),
    pillActiveText = Color(0xFF1A1D26),
    textPrimary = Color(0xFFF3EFF3),
    textSecondary = Color(0xFFC2BEC8),
    textMuted = Color(0xFF8E8C98),
    accent = Color(0xFFDABAC9),
    statusOk = Color(0xFF7BC4A4),
    statusWarn = Color(0xFFE09F90),
    inputFill = Color(0xC4252A38)
)

val LocalGlassPalette = staticCompositionLocalOf { LightGlassPalette }

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 26.dp,
    strong: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val p = LocalGlassPalette.current
    val shape = RoundedCornerShape(cornerRadius)
    val bg = if (strong) p.cardFillStrong else p.cardFill
    val borderBrush = Brush.verticalGradient(
        colors = listOf(
            p.cardBorder,
            p.cardBorder.copy(alpha = p.cardBorder.alpha * 0.35f)
        )
    )
    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(width = 1.dp, brush = borderBrush, shape = shape),
        content = content
    )
}
