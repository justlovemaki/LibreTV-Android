package com.libretv.android.ui.theme

import android.graphics.BlurMaskFilter
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage

/**
 * V2 液态影院玻璃设计系统（VisionOS / Apple TV+ 风格）：
 * - 克制的深曜石底色 + 电影级柔和环境光晕，杜绝廉价高饱和蓝紫大色块；
 * - 玻璃质感用于「悬浮导航、操作胶囊、播放器 HUD、弹窗与抽屉」，海报与列表保持无冗余套盒的高级留白；
 * - 极细 0.75dp 顶部镜面高光描边 + 清晰的 TV D-Pad 焦点白金外发光环。
 */
@Immutable
data class GlassPalette(
    val isDark: Boolean,
    val canvas: Color,
    val canvasElevated: Color,
    val ambientGlowA: Color,
    val ambientGlowB: Color,
    val glassSurface: Color,
    val glassSurfaceStrong: Color,
    val glassSurfaceSubtle: Color,
    val glassRimTop: Color,
    val glassRimBottom: Color,
    val hairline: Color,
    val accent: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val focusRing: Color,
    val selectedFocusSurface: Color,
    val selectedFocusGlass: Color,
    val selectedFocusRing: Color,
    val selectedFocusOnSurface: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
)

val DarkGlassPalette = GlassPalette(
    isDark = true,
    canvas = Color(0xFF07090F),
    canvasElevated = Color(0xFF101420),
    ambientGlowA = Color(0x1E3B82F6),
    ambientGlowB = Color(0x188B5CF6),
    glassSurface = Color(0x1AFFFFFF),
    glassSurfaceStrong = Color(0xCC121726),
    glassSurfaceSubtle = Color(0x0DFFFFFF),
    glassRimTop = Color(0x38FFFFFF),
    glassRimBottom = Color(0x0CFFFFFF),
    hairline = Color(0x17FFFFFF),
    accent = Color(0xFF60A5FA),
    accentSoft = Color(0x2860A5FA),
    onAccent = Color(0xFF050812),
    focusRing = Color(0xE6FFFFFF),
    selectedFocusSurface = Color(0xFFD6E9FF),
    selectedFocusGlass = Color(0x3D60A5FA),
    selectedFocusRing = Color(0xFF7CC0FF),
    selectedFocusOnSurface = Color(0xFF071B36),
    textPrimary = Color(0xFFF8FAFC),
    textSecondary = Color(0xFFCBD5E1),
    textMuted = Color(0xFF7C8AA5),
    success = Color(0xFF34D399),
    warning = Color(0xFFFBBF24),
    danger = Color(0xFFF87171),
)

val LightGlassPalette = GlassPalette(
    isDark = false,
    canvas = Color(0xFFF2F5FA),
    canvasElevated = Color(0xFFFFFFFF),
    ambientGlowA = Color(0x1C3B82F6),
    ambientGlowB = Color(0x168B5CF6),
    glassSurface = Color(0xB8FFFFFF),
    glassSurfaceStrong = Color(0xE8FFFFFF),
    glassSurfaceSubtle = Color(0x75FFFFFF),
    glassRimTop = Color(0xF0FFFFFF),
    glassRimBottom = Color(0x2464748B),
    hairline = Color(0x1A0F172A),
    accent = Color(0xFF2563EB),
    accentSoft = Color(0x1C2563EB),
    onAccent = Color.White,
    focusRing = Color(0xFF2563EB),
    selectedFocusSurface = Color(0xFF1D4ED8),
    selectedFocusGlass = Color(0x2E2563EB),
    selectedFocusRing = Color(0xFF93C5FD),
    selectedFocusOnSurface = Color.White,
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
            background = palette.canvas,
            surface = palette.canvasElevated,
            onPrimary = palette.onAccent,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            error = palette.danger,
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            background = palette.canvas,
            surface = palette.canvasElevated,
            onPrimary = palette.onAccent,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            error = palette.danger,
        )
    }

    CompositionLocalProvider(
        LocalGlassPalette provides palette,
        LocalContentColor provides palette.textPrimary,
    ) {
        MaterialTheme(colorScheme = colorScheme, content = content)
    }
}

/** 极简深空环境光底布（克制低饱和，突出电影海报色彩与液态玻璃高光） */
@Composable
fun CinematicGlassCanvas(
    modifier: Modifier = Modifier,
    ambientImageUrl: String? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val p = LocalGlassPalette.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(p.canvas)
    ) {
        // 可选：将当前推荐大片海报柔焦化作顶部氛围环境光（Apple TV+ 风格）
        if (!ambientImageUrl.isNullOrBlank() && p.isDark) {
            val blurMod = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Modifier.blur(56.dp)
            } else {
                Modifier
            }
            AsyncImage(
                model = ambientImageUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.24f,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(420.dp)
                    .then(blurMod),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(440.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0x3307090F), p.canvas.copy(alpha = 0.82f), p.canvas)
                        )
                    )
            )
        } else {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(p.ambientGlowA, Color.Transparent),
                        center = Offset(size.width * 0.15f, size.height * 0.08f),
                        radius = size.maxDimension * 0.55f,
                    ),
                    center = Offset(size.width * 0.15f, size.height * 0.08f),
                    radius = size.maxDimension * 0.55f,
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(p.ambientGlowB, Color.Transparent),
                        center = Offset(size.width * 0.90f, size.height * 0.82f),
                        radius = size.maxDimension * 0.50f,
                    ),
                    center = Offset(size.width * 0.90f, size.height * 0.82f),
                    radius = size.maxDimension * 0.50f,
                )
            }
        }
        content()
    }
}

/**
 * 半透明玻璃专用外投影修饰符：
 * Android 原生 `Modifier.shadow()` 会在整个组件底层铺一整块阴影轮廓，透过半透明玻璃会产生内部脏色块；
 * 本修饰符通过 `ClipOp.Difference` 严格裁除组件内部区域，只在形状外缘绘制柔和外阴影/微光。
 */
fun Modifier.glassOuterShadow(
    shape: Shape,
    blurRadius: Dp = 10.dp,
    offsetY: Dp = 2.dp,
    color: Color = Color(0x66000000),
): Modifier = this.drawBehind {
    if (blurRadius <= 0.dp || color.alpha <= 0.001f) return@drawBehind
    val outline = shape.createOutline(size, layoutDirection, this)
    val path = Path().apply { addOutline(outline) }
    val androidPath = path.asAndroidPath()
    val blurPx = blurRadius.toPx().coerceAtLeast(1f)
    val dyPx = offsetY.toPx()

    clipPath(path, clipOp = ClipOp.Difference) {
        drawIntoCanvas { canvas ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color.toArgb()
                    maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                }
                canvas.nativeCanvas.save()
                canvas.nativeCanvas.translate(0f, dyPx)
                canvas.nativeCanvas.drawPath(androidPath, paint)
                canvas.nativeCanvas.restore()
            } else {
                // Android 5.0-8.1 (API 21-27) 硬件加速画布不支持 BlurMaskFilter：用柔和双层半透明外轮廓替代
                val outerPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    style = android.graphics.Paint.Style.STROKE
                    strokeWidth = (blurPx * 0.6f).coerceIn(2f, 8f)
                    this.color = color.copy(alpha = (color.alpha * 0.30f).coerceIn(0f, 1f)).toArgb()
                }
                val innerPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    style = android.graphics.Paint.Style.STROKE
                    strokeWidth = (blurPx * 0.25f).coerceIn(1.5f, 4f)
                    this.color = color.copy(alpha = (color.alpha * 0.50f).coerceIn(0f, 1f)).toArgb()
                }
                canvas.nativeCanvas.save()
                canvas.nativeCanvas.translate(0f, dyPx * 0.5f)
                canvas.nativeCanvas.drawPath(androidPath, outerPaint)
                canvas.nativeCanvas.drawPath(androidPath, innerPaint)
                canvas.nativeCanvas.restore()
            }
        }
    }
}

/**
 * 液态磨砂玻璃容器：通透半透明表面 + 纯外缘悬浮投影（无硬边框、无内部阴影脏色块）
 */
@Composable
fun LiquidGlassBox(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(20.dp),
    strong: Boolean = false,
    subtle: Boolean = false,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    focusScale: Float = 1.03f,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable BoxScope.() -> Unit,
) {
    val p = LocalGlassPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isFocused && onClick != null) focusScale else 1f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 460f),
        label = "liquidGlassScale",
    )

    val selectedAndFocused = selected && isFocused && onClick != null
    val fillColor = when {
        selectedAndFocused -> p.selectedFocusGlass
        selected -> if (p.isDark) Color(0x30FFFFFF) else p.accentSoft
        strong -> p.glassSurfaceStrong
        subtle -> p.glassSurfaceSubtle
        else -> p.glassSurface
    }

    val blurRadius = when {
        isFocused && onClick != null -> 8.dp
        selected -> 6.dp
        strong -> 9.dp
        subtle -> 4.dp
        else -> 6.dp
    }
    val shadowColor = when {
        selectedAndFocused -> p.selectedFocusRing.copy(alpha = 0.45f)
        isFocused && onClick != null -> p.focusRing.copy(alpha = 0.45f)
        selected -> p.accent.copy(alpha = 0.28f)
        else -> if (p.isDark) Color(0x66000000) else Color(0x220F172A)
    }
    val focusBorderColor = if (selectedAndFocused) p.selectedFocusRing else p.focusRing

    val baseMod = modifier
        .scale(scale)
        .glassOuterShadow(
            shape = shape,
            blurRadius = blurRadius,
            offsetY = if (isFocused || selected) 0.dp else 3.dp,
            color = shadowColor,
        )
        .clip(shape)
        .background(fillColor)
        .then(
            if (isFocused && onClick != null) Modifier.border(BorderStroke(if (selectedAndFocused) 2.dp else 1.8.dp, focusBorderColor), shape)
            else Modifier
        )

    val finalMod = if (onClick != null) {
        baseMod
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
    } else {
        baseMod
    }

    Box(modifier = finalMod.padding(contentPadding), content = content)
}

/**
 * 选集专用高对比度玻璃按钮（手机/平板/TV 通用）：
 * - 未选中：通透磨砂玻璃；
 * - 已选中：主题高亮底色 + 播放小图标 + 加粗高对比度文字 + 溢出跑马灯，一眼辨识当前集；
 * - TV 遥控器聚焦：外发光高亮焦点框 + 轻微放大。
 */
@Composable
fun EpisodeTileButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    darkSurface: Boolean = false,
) {
    val p = LocalGlassPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.05f else 1f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 460f),
        label = "epTileScale",
    )
    val selectedAndFocused = selected && isFocused
    val shape = RoundedCornerShape(if (compact) 8.dp else 10.dp)
    val bg by animateColorAsState(
        targetValue = when {
            selectedAndFocused -> p.selectedFocusSurface
            selected -> p.accent
            darkSurface -> Color(0x1EFFFFFF)
            else -> p.glassSurface
        },
        label = "epTileBg",
    )
    val fg by animateColorAsState(
        targetValue = when {
            selectedAndFocused -> p.selectedFocusOnSurface
            selected -> p.onAccent
            darkSurface -> Color.White
            else -> p.textPrimary
        },
        label = "epTileFg",
    )
    val shadowColor = when {
        selectedAndFocused -> p.selectedFocusRing.copy(alpha = 0.50f)
        isFocused -> p.focusRing.copy(alpha = 0.45f)
        selected -> p.accent.copy(alpha = 0.45f)
        else -> if (p.isDark || darkSurface) Color(0x55000000) else Color(0x1A0F172A)
    }
    val focusBorderColor = if (selectedAndFocused) p.selectedFocusRing else p.focusRing

    Row(
        modifier = modifier
            .scale(scale)
            .glassOuterShadow(
                shape = shape,
                blurRadius = if (selected || isFocused) 7.dp else 4.dp,
                offsetY = if (selected || isFocused) 0.dp else 2.dp,
                color = shadowColor,
            )
            .clip(shape)
            .background(bg)
            .then(
                if (isFocused) Modifier.border(BorderStroke(if (selectedAndFocused) 2.dp else 1.8.dp, focusBorderColor), shape)
                else Modifier
            )
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(
                horizontal = if (compact) 5.dp else 6.dp,
                vertical = if (compact) 6.dp else 9.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
    ) {
        if (selected) {
            Icon(
                Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(if (compact) 12.dp else 13.dp),
            )
        }
        Text(
            text = label,
            color = fg,
            fontSize = if (compact) 11.5.sp else 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = if (selected) TextOverflow.Clip else TextOverflow.Ellipsis,
            modifier = if (selected) {
                Modifier.basicMarquee(
                    iterations = Int.MAX_VALUE,
                    initialDelayMillis = 600,
                    repeatDelayMillis = 1200,
                    velocity = 36.dp,
                )
            } else {
                Modifier
            },
        )
    }
}

/** 轻量胶囊筛选标签（无边框，纯外缘柔和阴影） */
@Composable
fun GlassPillTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
) {
    val p = LocalGlassPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.03f else 1f,
        label = "pillScale",
    )
    val selectedAndFocused = selected && isFocused
    val bg by animateColorAsState(
        targetValue = when {
            selectedAndFocused -> p.selectedFocusSurface
            selected -> if (p.isDark) Color(0xFFF8FAFC) else p.accent
            else -> if (p.isDark) Color(0x1CFFFFFF) else Color(0xCCFFFFFF)
        },
        label = "pillBg",
    )
    val fg by animateColorAsState(
        targetValue = when {
            selectedAndFocused -> p.selectedFocusOnSurface
            selected -> if (p.isDark) Color(0xFF07090F) else Color.White
            else -> p.textSecondary
        },
        label = "pillFg",
    )
    val shape = RoundedCornerShape(999.dp)
    val blurRadius = when {
        isFocused -> 6.dp
        selected -> 5.dp
        else -> 4.dp
    }
    val shadowColor = when {
        selectedAndFocused -> p.selectedFocusRing.copy(alpha = 0.45f)
        isFocused -> p.focusRing.copy(alpha = 0.45f)
        selected -> if (p.isDark) Color(0x55000000) else p.accent.copy(alpha = 0.28f)
        else -> if (p.isDark) Color(0x55000000) else Color(0x1E0F172A)
    }
    val focusBorderColor = if (selectedAndFocused) p.selectedFocusRing else p.focusRing

    Row(
        modifier = modifier
            .scale(scale)
            .height(if (compact) 26.dp else 34.dp)
            .glassOuterShadow(
                shape = shape,
                blurRadius = blurRadius,
                offsetY = if (isFocused || selected) 1.dp else 2.dp,
                color = shadowColor,
            )
            .clip(shape)
            .background(bg)
            .then(
                if (isFocused) Modifier.border(BorderStroke(if (selectedAndFocused) 2.dp else 1.8.dp, focusBorderColor), shape)
                else Modifier
            )
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(horizontal = if (compact) 10.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 5.dp),
    ) {
        if (leading != null) {
            CompositionLocalProvider(LocalContentColor provides fg) { leading() }
        }
        Text(
            text = label,
            color = fg,
            fontSize = if (compact) 11.5.sp else 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 分段式玻璃选择器（iOS Segmented Control 风格，纯外缘阴影无边框） */
@Composable
fun GlassSegmentedControl(
    options: List<Pair<String, String>>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    fillWidth: Boolean = false,
    height: Dp = 36.dp,
) {
    val p = LocalGlassPalette.current
    val isCompact = height < 34.dp
    LiquidGlassBox(
        modifier = modifier.height(height),
        shape = RoundedCornerShape(999.dp),
        subtle = true,
        contentPadding = PaddingValues(if (isCompact) 2.dp else 3.dp),
    ) {
        Row(
            modifier = if (fillWidth) Modifier.fillMaxSize() else Modifier.fillMaxHeight(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEach { (key, label) ->
                val active = key == selectedKey
                val interactionSource = remember { MutableInteractionSource() }
                val isFocused by interactionSource.collectIsFocusedAsState()
                val activeAndFocused = active && isFocused
                val bg = when {
                    activeAndFocused -> p.selectedFocusSurface
                    active -> if (p.isDark) Color(0xFFF8FAFC) else p.accent
                    else -> Color.Transparent
                }
                val fg = when {
                    activeAndFocused -> p.selectedFocusOnSurface
                    active -> if (p.isDark) Color(0xFF07090F) else Color.White
                    else -> p.textSecondary
                }
                val shape = RoundedCornerShape(999.dp)
                val pillBlur = when {
                    isFocused -> 3.dp
                    active -> 2.5.dp
                    else -> 0.dp
                }
                val pillShadowColor = when {
                    activeAndFocused -> p.selectedFocusRing.copy(alpha = 0.45f)
                    isFocused -> p.focusRing.copy(alpha = 0.40f)
                    active -> Color(0x38000000)
                    else -> Color.Transparent
                }
                val segBorderColor = if (activeAndFocused) p.selectedFocusRing else p.focusRing
                Box(
                    modifier = Modifier
                        .then(if (fillWidth) Modifier.weight(1f) else Modifier)
                        .fillMaxHeight()
                        .glassOuterShadow(
                            shape = shape,
                            blurRadius = pillBlur,
                            offsetY = 1.dp,
                            color = pillShadowColor,
                        )
                        .clip(shape)
                        .background(bg)
                        .then(
                            if (isFocused) Modifier.border(BorderStroke(if (activeAndFocused) 1.8.dp else 1.6.dp, segBorderColor), shape)
                            else Modifier
                        )
                        .clickable(interactionSource = interactionSource, indication = null) { onSelect(key) }
                        .padding(horizontal = if (fillWidth) 6.dp else if (options.size >= 5) 10.dp else 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        color = fg,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** 精致玻璃动作按钮（无外框，纯外缘柔光投影，半透明内部干净通透） */
@Composable
fun LiquidButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true,
    compact: Boolean = false,
    height: Dp = if (compact) 36.dp else 44.dp,
    horizontalPadding: Dp = if (compact) 14.dp else 18.dp,
    content: @Composable RowScope.() -> Unit,
) {
    val p = LocalGlassPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isFocused && enabled) 1.03f else 1f,
        label = "liquidBtnScale",
    )
    val shape = RoundedCornerShape(999.dp)
    val primaryAndFocused = primary && isFocused && enabled
    val bg = when {
        !enabled -> p.glassSurfaceSubtle
        danger -> Color(0x36EF4444)
        primaryAndFocused -> p.selectedFocusSurface
        primary -> if (p.isDark) Color(0xFFF8FAFC) else p.accent
        else -> p.glassSurface
    }
    val fg = when {
        !enabled -> p.textMuted
        danger -> p.danger
        primaryAndFocused -> p.selectedFocusOnSurface
        primary -> if (p.isDark) Color(0xFF07090F) else Color.White
        else -> p.textPrimary
    }
    val blurRadius = when {
        !enabled -> 0.dp
        isFocused -> 8.dp
        primary -> 6.dp
        danger -> 6.dp
        else -> 5.dp
    }
    val shadowColor = when {
        primaryAndFocused -> p.selectedFocusRing.copy(alpha = 0.48f)
        isFocused -> p.focusRing.copy(alpha = 0.48f)
        danger -> p.danger.copy(alpha = 0.30f)
        primary -> if (p.isDark) Color(0x55000000) else p.accent.copy(alpha = 0.30f)
        else -> if (p.isDark) Color(0x66000000) else Color(0x220F172A)
    }
    val btnFocusRing = if (primaryAndFocused) p.selectedFocusRing else p.focusRing

    Row(
        modifier = modifier
            .scale(scale)
            .height(height)
            .glassOuterShadow(
                shape = shape,
                blurRadius = blurRadius,
                offsetY = if (isFocused) 0.dp else 2.dp,
                color = shadowColor,
            )
            .clip(shape)
            .background(bg)
            .then(
                if (isFocused && enabled) Modifier.border(BorderStroke(if (primaryAndFocused) 2.dp else 1.8.dp, btnFocusRing), shape)
                else Modifier
            )
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = horizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            content()
        }
    }
}

/** 统一尺寸的圆形玻璃图标按钮（默认 36.dp，与同排分段控件及紧凑按钮等高对齐） */
@Composable
fun GlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    strong: Boolean = false,
    subtle: Boolean = false,
    selected: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    LiquidGlassBox(
        modifier = modifier.size(size),
        shape = CircleShape,
        strong = strong,
        subtle = subtle,
        selected = selected,
        onClick = onClick,
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center, content = content)
    }
}

/** 自定义纤细液态玻璃输入框（无硬边框、纯外缘投影 + 聚焦微光） */
@Composable
fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = true,
    height: Dp = 44.dp,
) {
    val p = LocalGlassPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(14.dp)
    val shadowColor = if (isFocused) p.accent.copy(alpha = 0.48f) else if (p.isDark) Color(0x77000000) else Color(0x240F172A)

    Row(
        modifier = modifier
            .height(height)
            .glassOuterShadow(
                shape = shape,
                blurRadius = if (isFocused) 10.dp else 6.dp,
                offsetY = if (isFocused) 0.dp else 2.dp,
                color = shadowColor,
            )
            .clip(shape)
            .background(if (p.isDark) Color(0x1CFFFFFF) else Color(0xDDFFFFFF))
            .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (leadingIcon != null) leadingIcon()
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    color = p.textMuted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                textStyle = TextStyle(
                    color = p.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Normal,
                ),
                cursorBrush = SolidColor(p.accent),
                visualTransformation = visualTransformation,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                interactionSource = interactionSource,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (trailingIcon != null) trailingIcon()
    }
}

/**
 * 影院级无外框海报卡片（Apple TV+ / Infuse 风格）：
 * 拒绝“海报外面再套一层厚重方框”，纯净 2:3 全出血圆角海报 + 柔光投影 + 极简毛玻璃评分胶囊 + 下方干净文字
 */
@Composable
fun CinemaPosterCard(
    title: String,
    imageUrl: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    imageCandidates: List<String> = if (imageUrl.isNotBlank()) listOf(imageUrl) else emptyList(),
    subtitle: String? = null,
    rating: String? = null,
    topLeftBadge: String? = null,
    bottomRightBadge: String? = null,
    rankNumber: Int? = null,
    onFocused: (() -> Unit)? = null,
) {
    val p = LocalGlassPalette.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    LaunchedEffect(isFocused) {
        if (isFocused) onFocused?.invoke()
    }
    var candidateIdx by remember(imageCandidates) { mutableIntStateOf(0) }
    val activeImageUrl = imageCandidates.getOrNull(candidateIdx).orEmpty()
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.055f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
        label = "posterScale",
    )
    val posterShape = RoundedCornerShape(14.dp)

    Column(
        modifier = modifier
            .scale(scale)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.68f)
                .shadow(
                    elevation = if (isFocused) 14.dp else 6.dp,
                    shape = posterShape,
                    ambientColor = Color.Black,
                    spotColor = Color.Black,
                )
                .clip(posterShape)
                .background(if (p.isDark) Color(0xFF151B2B) else Color(0xFFE2E8F0))
                .border(
                    BorderStroke(
                        width = if (isFocused) 2.2.dp else 0.6.dp,
                        color = if (isFocused) p.focusRing else p.glassRimTop.copy(alpha = 0.55f),
                    ),
                    posterShape,
                ),
        ) {
            if (activeImageUrl.isNotBlank()) {
                AsyncImage(
                    model = activeImageUrl,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    onError = {
                        if (candidateIdx + 1 < imageCandidates.size) {
                            candidateIdx++
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    Icons.Rounded.Movie,
                    contentDescription = null,
                    tint = p.textMuted,
                    modifier = Modifier.align(Alignment.Center).size(30.dp),
                )
            }

            if (rankNumber != null && rankNumber in 1..10) {
                val badgeBg = when (rankNumber) {
                    1 -> Brush.linearGradient(listOf(Color(0xFFF59E0B), Color(0xFFD97706)))
                    2 -> Brush.linearGradient(listOf(Color(0xFFE2E8F0), Color(0xFF94A3B8)))
                    3 -> Brush.linearGradient(listOf(Color(0xFFFB923C), Color(0xFFB45309)))
                    else -> Brush.linearGradient(listOf(Color(0xCC0F172A), Color(0xCC1E293B)))
                }
                val badgeFg = if (rankNumber == 2) Color(0xFF0F172A) else Color.White
                Text(
                    text = if (rankNumber <= 3) "TOP $rankNumber" else "#$rankNumber",
                    color = badgeFg,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(badgeBg)
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
            } else if (!topLeftBadge.isNullOrBlank()) {
                Text(
                    text = topLeftBadge,
                    color = Color.White,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xB30F172A))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }

            if (!rating.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xB807090F))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Icon(Icons.Rounded.Star, contentDescription = null, tint = Color(0xFFFBBF24), modifier = Modifier.size(10.dp))
                    Text(rating, color = Color.White, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (!bottomRightBadge.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .align(Alignment.BottomCenter)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC050811))))
                )
                Text(
                    text = bottomRightBadge,
                    color = Color(0xFFE2E8F0),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(horizontal = 7.dp, vertical = 5.dp),
                )
            }
        }

        Column(modifier = Modifier.padding(horizontal = 2.dp)) {
            Text(
                text = title,
                color = p.textPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = p.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 优雅毛玻璃弹窗（限制横屏最大宽度 + 高对比磨砂底色，防止底层内容透出干扰阅读） */
@Composable
fun GlassModalDialog(
    title: String,
    onDismiss: () -> Unit,
    scrollable: Boolean = true,
    content: @Composable () -> Unit,
) {
    val p = LocalGlassPalette.current
    val shape = RoundedCornerShape(24.dp)
    val modalBg = if (p.isDark) Color(0xF00D1424) else Color(0xF7FFFFFF)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth(0.92f)
                .padding(vertical = 16.dp)
                .glassOuterShadow(shape = shape, blurRadius = 20.dp, offsetY = 6.dp, color = Color(0xAA000000))
                .clip(shape)
                .background(modalBg)
                .padding(18.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = title,
                        color = p.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    GlassIconButton(size = 34.dp, subtle = true, onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = p.textSecondary, modifier = Modifier.size(16.dp))
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    content()
                }
            }
        }
    }
}

/** 通用液态玻璃二次确认弹窗（用于清空历史等不可逆操作，对称 50/50 按钮且兼容 TV 遥控焦点） */
@Composable
fun GlassConfirmDialog(
    title: String,
    message: String,
    confirmText: String = "确认",
    cancelText: String = "取消",
    danger: Boolean = true,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = LocalGlassPalette.current
    GlassModalDialog(
        title = title,
        onDismiss = onDismiss,
        scrollable = false,
    ) {
        Text(
            text = message,
            color = p.textSecondary,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LiquidButton(
                compact = true,
                height = 40.dp,
                horizontalPadding = 12.dp,
                modifier = Modifier.weight(1f),
                onClick = onDismiss,
            ) {
                Text(cancelText, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
            }
            LiquidButton(
                primary = !danger,
                danger = danger,
                compact = true,
                height = 40.dp,
                horizontalPadding = 12.dp,
                modifier = Modifier.weight(1f),
                onClick = {
                    onConfirm()
                    onDismiss()
                },
            ) {
                Text(confirmText, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
        }
    }
}
