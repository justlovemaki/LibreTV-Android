package com.libretv.android.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class GlassPalette(
    val isDark: Boolean,
    val bgTop: Color,
    val bgMid: Color,
    val bgBottom: Color,
    val orbPrimary: Color,
    val orbSecondary: Color,
    val orbTertiary: Color,
    val glassFillTop: Color,
    val glassFillBottom: Color,
    val glassFillElevated: Color,
    val glassBorderTop: Color,
    val glassBorderBottom: Color,
    val accent: Color,
    val accentSecondary: Color,
    val focusRing: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
)

val DarkGlassPalette = GlassPalette(
    isDark = true,
    bgTop = Color(0xFF050814),
    bgMid = Color(0xFF0B132B),
    bgBottom = Color(0xFF070C1A),
    orbPrimary = Color(0x382563EB),
    orbSecondary = Color(0x308B5CF6),
    orbTertiary = Color(0x2806B6D4),
    glassFillTop = Color(0x24FFFFFF),
    glassFillBottom = Color(0x0DFFFFFF),
    glassFillElevated = Color(0x30FFFFFF),
    glassBorderTop = Color(0x47FFFFFF),
    glassBorderBottom = Color(0x14FFFFFF),
    accent = Color(0xFF38BDF8),
    accentSecondary = Color(0xFF818CF8),
    focusRing = Color(0xFF38BDF8),
    textPrimary = Color(0xFFF8FAFC),
    textSecondary = Color(0xFFCBD5E1),
    textMuted = Color(0xFF94A3B8),
    success = Color(0xFF34D399),
    warning = Color(0xFFFBBF24),
    danger = Color(0xFFF87171),
)

val LightGlassPalette = GlassPalette(
    isDark = false,
    bgTop = Color(0xFFE0ECFF),
    bgMid = Color(0xFFF1F5FD),
    bgBottom = Color(0xFFE8E4FF),
    orbPrimary = Color(0x333B82F6),
    orbSecondary = Color(0x2A8B5CF6),
    orbTertiary = Color(0x2806B6D4),
    glassFillTop = Color(0xCCFFFFFF),
    glassFillBottom = Color(0x88FFFFFF),
    glassFillElevated = Color(0xE6FFFFFF),
    glassBorderTop = Color(0xE6FFFFFF),
    glassBorderBottom = Color(0x4D94A3B8),
    accent = Color(0xFF2563EB),
    accentSecondary = Color(0xFF7C3AED),
    focusRing = Color(0xFF2563EB),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF334155),
    textMuted = Color(0xFF64748B),
    success = Color(0xFF059669),
    warning = Color(0xFFD97706),
    danger = Color(0xFFDC2626),
)

val LocalGlassPalette = compositionLocalOf { DarkGlassPalette }

@Composable
fun LibreTvGlassTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkGlassPalette else LightGlassPalette
    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.accent,
            secondary = palette.accentSecondary,
            background = palette.bgTop,
            surface = Color(0xFF0F172A),
            onPrimary = Color(0xFF020617),
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            error = palette.danger,
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            secondary = palette.accentSecondary,
            background = palette.bgTop,
            surface = Color(0xFFFFFFFF),
            onPrimary = Color.White,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            error = palette.danger,
        )
    }

    CompositionLocalProvider(
        LocalGlassPalette provides palette,
        LocalContentColor provides palette.textPrimary,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content,
        )
    }
}

/**
 * 极光磨砂玻璃背景画布（低开销 GPU 径向渐变 + 深空质感，衬托液态玻璃高光边框）
 */
@Composable
fun AuroraGlassBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val p = LocalGlassPalette.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(p.bgTop, p.bgMid, p.bgBottom),
                )
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(p.orbPrimary, Color.Transparent),
                    center = Offset(size.width * 0.16f, size.height * 0.12f),
                    radius = size.maxDimension * 0.52f,
                ),
                center = Offset(size.width * 0.16f, size.height * 0.12f),
                radius = size.maxDimension * 0.52f,
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(p.orbSecondary, Color.Transparent),
                    center = Offset(size.width * 0.88f, size.height * 0.25f),
                    radius = size.maxDimension * 0.48f,
                ),
                center = Offset(size.width * 0.88f, size.height * 0.25f),
                radius = size.maxDimension * 0.48f,
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(p.orbTertiary, Color.Transparent),
                    center = Offset(size.width * 0.55f, size.height * 0.92f),
                    radius = size.maxDimension * 0.45f,
                ),
                center = Offset(size.width * 0.55f, size.height * 0.92f),
                radius = size.maxDimension * 0.45f,
            )
        }
        content()
    }
}

/**
 * 液态玻璃容器：顶部高光描边 + 半透明渐变填充 + 可选点击/TV D-Pad 焦点发光缩放
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(18.dp),
    elevated: Boolean = false,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    focusScale: Float = 1.035f,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable BoxScope.() -> Unit,
) {
    val p = LocalGlassPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isFocused && onClick != null) focusScale else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
        label = "glassFocusScale",
    )

    val borderBrush = when {
        isFocused && onClick != null -> Brush.linearGradient(listOf(p.focusRing, p.accentSecondary))
        selected -> Brush.linearGradient(listOf(p.accent.copy(alpha = 0.85f), p.accentSecondary.copy(alpha = 0.55f)))
        else -> Brush.linearGradient(listOf(p.glassBorderTop, p.glassBorderBottom))
    }
    val borderWidth: Dp = if ((isFocused && onClick != null) || selected) 1.75.dp else 1.dp

    val fillBrush = when {
        selected -> Brush.linearGradient(
            listOf(p.accent.copy(alpha = if (p.isDark) 0.28f else 0.18f), p.accentSecondary.copy(alpha = if (p.isDark) 0.16f else 0.10f))
        )
        elevated -> Brush.linearGradient(listOf(p.glassFillElevated, p.glassFillBottom))
        else -> Brush.linearGradient(listOf(p.glassFillTop, p.glassFillBottom))
    }

    val clickableMod = if (onClick != null) {
        Modifier
            .scale(scale)
            .clip(shape)
            .background(fillBrush)
            .border(BorderStroke(borderWidth, borderBrush), shape)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .focusable(interactionSource = interactionSource)
    } else {
        Modifier
            .clip(shape)
            .background(fillBrush)
            .border(BorderStroke(borderWidth, borderBrush), shape)
    }

    Box(
        modifier = modifier
            .then(clickableMod)
            .padding(contentPadding),
        content = content,
    )
}

@Composable
fun GlassChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingContent: (@Composable () -> Unit)? = null,
) {
    val p = LocalGlassPalette.current
    val textColor by animateColorAsState(
        targetValue = if (selected) p.textPrimary else p.textSecondary,
        label = "chipTextColor",
    )
    GlassSurface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        selected = selected,
        onClick = onClick,
        focusScale = 1.05f,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (leadingContent != null) leadingContent()
            Text(
                text = label,
                color = textColor,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun GlassActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val p = LocalGlassPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isFocused && enabled) 1.04f else 1f,
        label = "btnFocusScale",
    )
    val shape = RoundedCornerShape(14.dp)

    val bg = when {
        !enabled -> Brush.linearGradient(listOf(p.glassFillBottom, p.glassFillBottom))
        primary -> Brush.linearGradient(listOf(p.accent, p.accentSecondary))
        else -> Brush.linearGradient(listOf(p.glassFillElevated, p.glassFillBottom))
    }
    val border = if (isFocused && enabled) {
        BorderStroke(2.dp, Color.White.copy(alpha = 0.9f))
    } else {
        BorderStroke(1.dp, if (primary) Color.White.copy(alpha = 0.35f) else p.glassBorderTop)
    }

    Surface(
        modifier = modifier
            .scale(scale)
            .clip(shape)
            .background(bg)
            .border(border, shape)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .focusable(enabled = enabled, interactionSource = interactionSource),
        color = Color.Transparent,
        shape = shape,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides if (primary && enabled) Color.White else if (enabled) p.textPrimary else p.textMuted
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                content = content,
            )
        }
    }
}
