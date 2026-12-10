package com.autojs6.studio.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.darkColorScheme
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
    /** True for the dark palette: drives darkColorScheme and contrast-sensitive call sites. */
    val isDark: Boolean = false,
    /** Semantic soft fills (chips, selected rows, status banners) — replaces ad-hoc alpha copies. */
    val accentSoft: Color = accent.copy(alpha = if (isDark) 0.18f else 0.10f),
    val okSoft: Color = ok.copy(alpha = if (isDark) 0.18f else 0.10f),
    val warnSoft: Color = warn.copy(alpha = if (isDark) 0.18f else 0.10f),
    val errSoft: Color = err.copy(alpha = if (isDark) 0.18f else 0.10f),
    /** Pointer-hover background for desktop buttons / list items. */
    val hoverBg: Color = text.copy(alpha = if (isDark) 0.07f else 0.045f),
    /**
     * 语义色（[ok] / [warn] / [err]）**实底**上的文字色。
     *
     * 深色盘的 ok/warn/err 是高明度色（#3FB950 / #E3A341 / #F26D6D），配白字对比度只有
     * 2.0~2.4:1，10.5sp 的角标根本看不清；浅色盘才是白字。这不是"审美偏好"，是深色模式
     * 独有的可读性缺陷，所以做成令牌，而不是在每个角标里各写一次 Color.White。
     */
    val onSemantic: Color = if (isDark) Color(0xFF0B1220) else Color.White,
)

/** 主题模式：默认跟随系统，可在「更多」里一键切浅色 / 暗色并持久化。 */
enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"), LIGHT("浅色"), DARK("暗色");

    fun next(): ThemeMode = entries[(ordinal + 1) % entries.size]

    companion object {
        fun parse(raw: String?): ThemeMode = entries.firstOrNull { it.name == raw?.trim() } ?: SYSTEM
    }
}

/** 把模式解析为是否暗色；SYSTEM 读取系统设置。 */
@Composable
fun ThemeMode.resolveDark(): Boolean = when (this) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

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
    ok         = Color(0xFF15803D),
    warn       = Color(0xFFB45309),
    err        = Color(0xFFDC2626),
    info       = Color(0xFF0369A1),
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
    ok         = Color(0xFF15803D),
    warn       = Color(0xFFB45309),
    err        = Color(0xFFDC2626),
    info       = Color(0xFF0369A1),
    codeBg     = Color(0xFFF8FAFC),
    codeHl     = Color(0xFFDBEAFE),
    scrim      = Color(0x660F172A),
    card       = Color(0xFFFFFFFF),
)

/** 暗夜「Obsidian Studio」：靠明度阶梯分层（bg < panel < card），1dp 微亮描边。 */
val DesktopDarkColors = StudioColors(
    bg         = Color(0xFF0D1117),
    panel      = Color(0xFF141923),
    panelAlt   = Color(0xFF1A2130),
    border     = Color(0xFF283244),
    borderSoft = Color(0xFF1F2836),
    text       = Color(0xFFE6EDF3),
    textDim    = Color(0xFF8B949E),
    accent     = Color(0xFF5896FF),
    onAccent   = Color(0xFF0B1220),
    ok         = Color(0xFF3FB950),
    warn       = Color(0xFFE3A341),
    err        = Color(0xFFF26D6D),
    info       = Color(0xFF4FB3E8),
    codeBg     = Color(0xFF10151D),
    codeHl     = Color(0xFF1C2F4F),
    scrim      = Color(0x99000000),
    card       = Color(0xFF1B2230),
    isDark     = true,
)

val AndroidDarkColors = DesktopDarkColors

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

val DesktopDarkStyle = DesktopStyle.copy(colors = DesktopDarkColors, canvasDotsColor = Color(0xFF222B39))
val AndroidDarkStyle = AndroidStyle.copy(colors = AndroidDarkColors)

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
    val isDark     get() = _colors.isDark
    val accentSoft get() = _colors.accentSoft
    val okSoft     get() = _colors.okSoft
    val warnSoft   get() = _colors.warnSoft
    val errSoft    get() = _colors.errSoft
    val hoverBg    get() = _colors.hoverBg
    val onSemantic get() = _colors.onSemantic
}

// ─────────────────────────────────────────────────────────────────
// StudioStyle ambient — lets CanvasPanel read shapeSm/shapeLg and
// canvasDots without threading the value through every composable.
// ─────────────────────────────────────────────────────────────────

private var _currentStyle: StudioStyle by mutableStateOf(DesktopStyle)
val currentStudioStyle: StudioStyle get() = _currentStyle

/**
 * 画在**手机截图**上的叠加层配色（布局范围框、识别框、取点标记、底部小胶囊）。
 *
 * 它们不随浅色/深色主题变化：底色是用户那一刻的截图，不是应用背景，所以必须始终是
 * AutoJs6 那套高饱和荧光色才醒目。之前 Overlays 和 LayoutBoundsView 各写一份同样的
 * 荧光绿，改一处漏一处——统一在这里定义。
 */
object OverlayColors {
    /** AutoJs6「布局范围分析」的经典荧光绿（可点/有文案的节点）。 */
    val autoJsGreen = Color(0xFF00E676)
    /** 同一绿色降到 70% 透明度：只占位、不可点的容器。 */
    val autoJsGreenSoft = Color(0xB300E676)
    val yoloOrange = Color(0xFFFF9800)
    val ocrCyan = Color(0xFF06B6D4)
    val searchGold = Color(0xFFFACC15)
    val selectedStroke = Color(0xFF2563EB)
    val selectedFill = Color(0x332563EB)
    /** 截图上的小胶囊底：深色半透明，保证任何截图上都看得清白字。 */
    val chipBg = Color(0xCC0F172A)
    val chipBgAlt = Color(0xCC1E293B)
    val chipBgTeal = Color(0xCC0F766E)
    /** 预览区深色底（未截到图时的占位）。 */
    val surfaceDark = Color(0xFF0F172A)
}

// ─────────────────────────────────────────────────────────────────
// 间距 / 圆角 / 描边令牌。
//
// 现状是字面量散落：圆角有 12 种取值（2/4/5/6/7/8/9/10/11/12/14/999），描边 0.5/1/1.5
// 三种，间距 2~24 十几种。同屏相邻元素差 1dp（比如菜单图标 9dp、底部导航 10dp、品牌块
// 8dp）在 2x/3x 屏上是肉眼可辨的错位感。
//
// 迁移方式：新代码一律用令牌；旧字面量按下表机械替换（值不变，纯改名）：
//   2/4/5 → xs   6/7 → sm   8/9/10 → md   11/12 → lg   14/16 → xl   999 → pill
//   0.5dp → hair   1dp → thin   1.5dp（仅输入框聚焦）→ focus
// ─────────────────────────────────────────────────────────────────

object StudioRadius {
    val xs = 4.dp
    val sm = 6.dp
    val md = 8.dp
    val lg = 12.dp
    val xl = 14.dp
    val pill = 999.dp
}

object StudioSpace {
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 6.dp
    val md = 8.dp
    val lg = 12.dp
    val xl = 16.dp
    val xxl = 24.dp
}

object StudioStroke {
    /** 分隔线 / 卡片描边。 */
    val hair = 0.5.dp
    val thin = 1.dp
    /** 输入框聚焦环。 */
    val focus = 1.5.dp
}

// ─────────────────────────────────────────────────────────────────
// 6 档语义字阶：全应用字号下限 10.5sp，行高约 1.4x。新代码请用 StudioType.xxx，
// 不再手写 fontSize。
// ─────────────────────────────────────────────────────────────────

object StudioType {
    val pageTitle    = TextStyle(fontSize = 16.sp,   lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val sectionTitle = TextStyle(fontSize = 13.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
    val cardTitle    = TextStyle(fontSize = 13.sp,   lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    val body         = TextStyle(fontSize = 12.5.sp, lineHeight = 18.sp)
    val caption      = TextStyle(fontSize = 11.5.sp, lineHeight = 16.sp)
    val micro        = TextStyle(fontSize = 10.5.sp, lineHeight = 14.sp)
    /** 全应用最小字号。 */
    val MIN_SP = 10.5f
}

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
    val scheme = if (c.isDark) darkColorScheme(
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
        surfaceContainer    = c.card,
        surfaceContainerHigh = c.card,
        outline             = c.border,
        outlineVariant      = c.borderSoft,
        error               = c.err,
        onError             = c.onAccent,
    ) else lightColorScheme(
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
