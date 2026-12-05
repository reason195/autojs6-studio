package com.autojs6.studio.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ─────────────────────────────────────────────────────────────────
// Colour set — platform-agnostic data class so both desktop (C) and
// Android (D) can supply their own values, and the Palette object
// (which all call sites reference as Palette.xxx or P.xxx) simply
// delegates to whichever instance is current.
// ─────────────────────────────────────────────────────────────────

data class StudioColors(
    val bg: Color,
    val panel: Color,
    val panelAlt: Color,
    val border: Color,
    val borderSoft: Color,
    val text: Color,
    val textDim: Color,
    val accent: Color,
    /** Text / icon on top of accent-coloured backgrounds (BrandMark, RunButton, tabs). */
    val onAccent: Color,
    val ok: Color,
    val warn: Color,
    val err: Color,
    val info: Color,
    val codeBg: Color,
    val codeHl: Color,
    /** Dim layer behind modal overlays. */
    val scrim: Color = Color(0x59101418),
    /** Card / overlay surface that floats above [panel] (dialogs, sheets, selected tab). */
    val card: Color = Color(0xFFFFFFFF),
)

/** Desktop – 清爽现代工作室浅色主题（柔和画布底 + 纯白浮起卡片 + 克制细描边）. */
val DesktopColors = StudioColors(
    bg         = Color(0xFFF3F5F8),
    panel      = Color(0xFFFFFFFF),
    panelAlt   = Color(0xFFF1F4F9),
    border     = Color(0xFFDCE2EC),
    borderSoft = Color(0xFFEAEFF5),
    text       = Color(0xFF0F172A),
    textDim    = Color(0xFF64748B),
    accent     = Color(0xFF2563EB),
    onAccent   = Color.White,
    ok         = Color(0xFF16A34A),
    warn       = Color(0xFFD97706),
    err        = Color(0xFFDC2626),
    info       = Color(0xFF0284C7),
    codeBg     = Color(0xFFF8FAFC),
    codeHl     = Color(0xFFDBEAFE),
    scrim      = Color(0x660F172A),
    card       = Color(0xFFFFFFFF),
)

/** Android – 清爽高对比浅色主题（Android < 12 兜底；12+ 动态取色在 MainActivity 映射）. */
val AndroidColors = StudioColors(
    bg         = Color(0xFFF5F7FB),
    panel      = Color(0xFFFFFFFF),
    panelAlt   = Color(0xFFF0F3F8),
    border     = Color(0xFFDCE2EC),
    borderSoft = Color(0xFFEBEEF4),
    text       = Color(0xFF111827),
    textDim    = Color(0xFF6B7280),
    accent     = Color(0xFF2563EB),
    onAccent   = Color.White,
    ok         = Color(0xFF16A34A),
    warn       = Color(0xFFD97706),
    err        = Color(0xFFDC2626),
    info       = Color(0xFF0284C7),
    codeBg     = Color(0xFFF8FAFC),
    codeHl     = Color(0xFFDBEAFE),
    scrim      = Color(0x660F172A),
    card       = Color(0xFFFFFFFF),
)

// ─────────────────────────────────────────────────────────────────
// StudioStyle — colours + shape + feature flags passed into StudioTheme.
// ─────────────────────────────────────────────────────────────────

data class StudioStyle(
    val colors: StudioColors,
    /** Larger corner radius for cards, overlays. */
    val shapeLg: Dp = 10.dp,
    /** Smaller corner radius for buttons, chips, fields. */
    val shapeSm: Dp = 6.dp,
    /** Whether to draw a subtle dot-grid on the canvas background. */
    val canvasDots: Boolean = false,
    /** Dot colour for the canvas grid (meaningful only if canvasDots=true). */
    val canvasDotsColor: Color = Color(0xFFBCC3CD),
    /**
     * Uniform font scale multiplier applied via [LocalDensity] in [StudioTheme].
     * 1.08 on desktop gives slightly larger text on HiDPI screens without touching sp values.
     * 1.0 on Android to leave the system font scale unchanged.
     */
    val fontScale: Float = 1.0f,
)

val DesktopStyle = StudioStyle(
    colors      = DesktopColors,
    shapeLg     = 12.dp,
    shapeSm     = 8.dp,
    canvasDots  = true,
    canvasDotsColor = Color(0xFFD5DCE6),
    fontScale   = 1.06f,
)

val AndroidStyle = StudioStyle(
    colors      = AndroidColors,
    shapeLg     = 16.dp,
    shapeSm     = 10.dp,
    canvasDots  = false,
    fontScale   = 1.0f,
)

// ─────────────────────────────────────────────────────────────────
// Palette – thin singleton that every call-site addresses as
// Palette.xxx or (aliased) P.xxx.  All properties just delegate to
// the internal mutable state so a single Compose re-composition
// propagates the new colours everywhere without changing any
// import or reference in the codebase.
// ─────────────────────────────────────────────────────────────────

object Palette {
    private var _colors: StudioColors by mutableStateOf(DesktopColors)

    /** Called once per platform before the first composition. */
    fun applyStyle(style: StudioStyle) {
        _colors = style.colors
    }

    val bg         get() = _colors.bg
    val panel      get() = _colors.panel
    val panelAlt   get() = _colors.panelAlt
    val border     get() = _colors.border
    val borderSoft get() = _colors.borderSoft
    val text       get() = _colors.text
    val textDim    get() = _colors.textDim
    val accent     get() = _colors.accent
    val onAccent   get() = _colors.onAccent
    val ok         get() = _colors.ok
    val warn       get() = _colors.warn
    val err        get() = _colors.err
    val info       get() = _colors.info
    val codeBg     get() = _colors.codeBg
    val codeHl     get() = _colors.codeHl
    val scrim      get() = _colors.scrim
    val card       get() = _colors.card
}

// ─────────────────────────────────────────────────────────────────
// StudioStyle ambient — lets CanvasPanel read shapeSm/shapeLg and
// canvasDots without threading the value through every composable.
// ─────────────────────────────────────────────────────────────────

private var _currentStyle: StudioStyle by mutableStateOf(DesktopStyle)
val currentStudioStyle: StudioStyle get() = _currentStyle

// ─────────────────────────────────────────────────────────────────
// MonoStyle – @Composable getter so it always reads current Palette.
// ─────────────────────────────────────────────────────────────────

val MonoStyle: TextStyle
    @Composable get() = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        color = Palette.text
    )

// ─────────────────────────────────────────────────────────────────
// Theme entry-point.
// ─────────────────────────────────────────────────────────────────

@Composable
fun StudioTheme(style: StudioStyle = DesktopStyle, content: @Composable () -> Unit) {
    // Push colours into the Palette singleton so every Palette.xxx reference updates.
    Palette.applyStyle(style)
    _currentStyle = style

    val c = style.colors
    val scheme = lightColorScheme(
        primary             = c.accent,
        onPrimary           = c.onAccent,
        primaryContainer    = c.codeHl,
        onPrimaryContainer  = c.text,
        secondary           = c.ok,
        onSecondary         = c.onAccent,
        background          = c.bg,
        onBackground        = c.text,
        surface             = c.panel,
        onSurface           = c.text,
        surfaceVariant      = c.panelAlt,
        onSurfaceVariant    = c.textDim,
        outline             = c.border,
        outlineVariant      = c.borderSoft,
        error               = c.err,
        onError             = c.onAccent,
    )

    // Typography without hard-coded colours — colours come from MaterialTheme/LocalContentColor.
    val typography = Typography(
        bodyLarge   = TextStyle(fontSize = 13.sp),
        bodyMedium  = TextStyle(fontSize = 12.5.sp),
        bodySmall   = TextStyle(fontSize = 11.5.sp),
        labelLarge  = TextStyle(fontSize = 12.sp,  fontWeight = FontWeight.Medium),
        labelSmall  = TextStyle(fontSize = 10.5.sp),
        titleMedium = TextStyle(fontSize = 14.sp,  fontWeight = FontWeight.SemiBold),
        titleSmall  = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
    )

    val sm = style.shapeSm
    val lg = style.shapeLg
    val shapes = Shapes(
        extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(sm),
        small      = androidx.compose.foundation.shape.RoundedCornerShape(sm),
        medium     = androidx.compose.foundation.shape.RoundedCornerShape(lg),
        large      = androidx.compose.foundation.shape.RoundedCornerShape(lg),
        extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(lg),
    )

    // Apply fontScale by overriding LocalDensity. This scales sp values uniformly without
    // touching dp layout, so HiDPI screens get slightly larger text while layout proportions
    // stay identical.  fontScale=1.0 is a no-op (Android, default).
    val baseDensity = androidx.compose.ui.platform.LocalDensity.current
    val scaledDensity = androidx.compose.ui.unit.Density(
        density   = baseDensity.density,
        fontScale = baseDensity.fontScale * style.fontScale
    )

    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides scaledDensity
    ) {
        MaterialTheme(colorScheme = scheme, typography = typography, shapes = shapes, content = content)
    }
}
