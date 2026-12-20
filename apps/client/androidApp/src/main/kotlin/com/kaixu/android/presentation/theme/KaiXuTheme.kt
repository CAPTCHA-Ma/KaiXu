package com.kaixu.android.presentation.theme

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext

/** 与 Windows 端完全同源的五套高对比精选配色方案。 */
enum class AndroidPaletteId(val displayName: String) {
    KLEIN_COBALT("电光克莱因"),
    OBSIDIAN_VERMILION("曜石绯朱"),
    ULTRAVIOLET_STUDIO("极光紫罗兰"),
    CRIMSON_EDITORIAL("绯红丹霞"),
    SAPPHIRE_AMBER("深海蓝珀"),
}

@Immutable
data class AndroidPalette(
    val id: AndroidPaletteId,
    val primary: Color,
    val primaryDeep: Color,
    val primarySoft: Color,
    val primaryBorder: Color,
    val fixedAccent: Color,
    val fixedTint: Color,
    val sharedAccent: Color,
    val sharedTint: Color,
    val sessionAccent: Color,
    val sessionTint: Color,
    val liveAccent: Color,
    val liveTint: Color,
    val ink: Color,
    val muted: Color,
    val subtle: Color,
)

private fun wash(accent: Color, amount: Float = .10f): Color = lerp(Color.White, accent, amount)

object AndroidPalettes {
    private val Amber = Color(0xFFD97706)
    private val Emerald = Color(0xFF059669)
    private val RoyalBlue = Color(0xFF2563EB)
    private val Vermilion = Color(0xFFEA580C)
    private val Cyan = Color(0xFF0891B2)
    private val Teal = Color(0xFF0D9488)
    private val Indigo = Color(0xFF4338CA)
    private val Fuchsia = Color(0xFFC026D3)
    private val Rose = Color(0xFFE11D48)

    val KleinCobalt = AndroidPalette(
        id = AndroidPaletteId.KLEIN_COBALT,
        primary = Color(0xFF234AE8),
        primaryDeep = Color(0xFF1836BD),
        primarySoft = Color(0xFFEEF2FF),
        primaryBorder = Color(0xFFC7D4FE),
        fixedAccent = Color(0xFF234AE8),
        fixedTint = wash(Color(0xFF234AE8), .085f),
        sharedAccent = Amber,
        sharedTint = wash(Amber, .11f),
        sessionAccent = Emerald,
        sessionTint = wash(Emerald, .095f),
        liveAccent = Rose,
        liveTint = wash(Rose, .08f),
        ink = Color(0xFF0F172A),
        muted = Color(0xFF5B6475),
        subtle = Color(0xFF94A3B8),
    )

    val ObsidianVermilion = AndroidPalette(
        id = AndroidPaletteId.OBSIDIAN_VERMILION,
        primary = Color(0xFF14161D),
        primaryDeep = Color(0xFF090A0F),
        primarySoft = Color(0xFFF1F3F7),
        primaryBorder = Color(0xFFD3D8E2),
        fixedAccent = Color(0xFF262A36),
        fixedTint = wash(Color(0xFF262A36), .065f),
        sharedAccent = RoyalBlue,
        sharedTint = wash(RoyalBlue, .085f),
        sessionAccent = Vermilion,
        sessionTint = wash(Vermilion, .095f),
        liveAccent = Color(0xFFDB2777),
        liveTint = wash(Color(0xFFDB2777), .08f),
        ink = Color(0xFF09090B),
        muted = Color(0xFF52525B),
        subtle = Color(0xFF9CA3AF),
    )

    val UltravioletStudio = AndroidPalette(
        id = AndroidPaletteId.ULTRAVIOLET_STUDIO,
        primary = Color(0xFF6D28D9),
        primaryDeep = Color(0xFF541CB0),
        primarySoft = Color(0xFFF4F0FF),
        primaryBorder = Color(0xFFDDD0FE),
        fixedAccent = Color(0xFF6D28D9),
        fixedTint = wash(Color(0xFF6D28D9), .085f),
        sharedAccent = Cyan,
        sharedTint = wash(Cyan, .095f),
        sessionAccent = Amber,
        sessionTint = wash(Amber, .11f),
        liveAccent = Rose,
        liveTint = wash(Rose, .08f),
        ink = Color(0xFF151026),
        muted = Color(0xFF5E5974),
        subtle = Color(0xFF9993B0),
    )

    val CrimsonEditorial = AndroidPalette(
        id = AndroidPaletteId.CRIMSON_EDITORIAL,
        primary = Color(0xFFBE123C),
        primaryDeep = Color(0xFF9B0E31),
        primarySoft = Color(0xFFFFF1F3),
        primaryBorder = Color(0xFFFECDD6),
        fixedAccent = Indigo,
        fixedTint = wash(Indigo, .085f),
        sharedAccent = Teal,
        sharedTint = wash(Teal, .095f),
        sessionAccent = Amber,
        sessionTint = wash(Amber, .11f),
        liveAccent = Rose,
        liveTint = wash(Rose, .08f),
        ink = Color(0xFF1C1014),
        muted = Color(0xFF66575D),
        subtle = Color(0xFFA19298),
    )

    val SapphireAmber = AndroidPalette(
        id = AndroidPaletteId.SAPPHIRE_AMBER,
        primary = Color(0xFF0F3D91),
        primaryDeep = Color(0xFF0A2B6B),
        primarySoft = Color(0xFFEEF4FF),
        primaryBorder = Color(0xFFC9DCFD),
        fixedAccent = Color(0xFF0F3D91),
        fixedTint = wash(Color(0xFF0F3D91), .08f),
        sharedAccent = Fuchsia,
        sharedTint = wash(Fuchsia, .085f),
        sessionAccent = Amber,
        sessionTint = wash(Amber, .11f),
        liveAccent = Color(0xFFDC2626),
        liveTint = wash(Color(0xFFDC2626), .08f),
        ink = Color(0xFF0F172A),
        muted = Color(0xFF566376),
        subtle = Color(0xFF94A3B8),
    )

    val all: List<AndroidPalette> = listOf(
        KleinCobalt,
        ObsidianVermilion,
        UltravioletStudio,
        CrimsonEditorial,
        SapphireAmber,
    )

    fun of(id: AndroidPaletteId): AndroidPalette = when (id) {
        AndroidPaletteId.KLEIN_COBALT -> KleinCobalt
        AndroidPaletteId.OBSIDIAN_VERMILION -> ObsidianVermilion
        AndroidPaletteId.ULTRAVIOLET_STUDIO -> UltravioletStudio
        AndroidPaletteId.CRIMSON_EDITORIAL -> CrimsonEditorial
        AndroidPaletteId.SAPPHIRE_AMBER -> SapphireAmber
    }
}

object AndroidThemeStore {
    private const val PREFS_NAME = "ui_preferences"
    private const val KEY_PALETTE = "android_palette_id"
    private var initialized = false

    var selectedId: AndroidPaletteId by mutableStateOf(AndroidPaletteId.KLEIN_COBALT)
        private set

    internal var activePaletteState: AndroidPalette by mutableStateOf(AndroidPalettes.KleinCobalt)

    val currentPalette: AndroidPalette
        get() = AndroidPalettes.of(selectedId)

    fun ensureLoaded(context: Context) {
        if (initialized) return
        initialized = true
        val saved = runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_PALETTE, null)
        }.getOrNull()
        val resolved = AndroidPaletteId.entries.firstOrNull { it.name == saved } ?: AndroidPaletteId.KLEIN_COBALT
        selectedId = resolved
        activePaletteState = AndroidPalettes.of(resolved)
    }

    fun select(id: AndroidPaletteId, context: Context? = null) {
        selectedId = id
        activePaletteState = AndroidPalettes.of(id)
        if (context != null) {
            runCatching {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_PALETTE, id.name)
                    .apply()
            }
        }
    }
}

/** 与 Windows 端日程页基准保持一致的响应式视觉色板 Token（浅灰底 + 纯白圆角面板 + 动态主色调）。 */
object AndroidKaiXuColors {
    val CanvasBg = Color(0xFFF3F3F3)
    val PanelBg = Color.White
    val PanelBorder = Color(0xFFE8E8E8)
    val SubCardBg = Color(0xFFF8F9FC)
    val SubCardBorder = Color(0xFFE9ECF3)
    val Hairline = Color(0xFFEAEFF5)
    val PillTrack = Color(0xFFF1F3F8)

    val Primary: Color get() = AndroidThemeStore.activePaletteState.primary
    val PrimaryDeep: Color get() = AndroidThemeStore.activePaletteState.primaryDeep
    val PrimarySoft: Color get() = AndroidThemeStore.activePaletteState.primarySoft
    val PrimaryBorder: Color get() = AndroidThemeStore.activePaletteState.primaryBorder
    val FixedAccent: Color get() = AndroidThemeStore.activePaletteState.fixedAccent
    val FixedTint: Color get() = AndroidThemeStore.activePaletteState.fixedTint
    val SharedAccent: Color get() = AndroidThemeStore.activePaletteState.sharedAccent
    val SharedTint: Color get() = AndroidThemeStore.activePaletteState.sharedTint
    val SessionAccent: Color get() = AndroidThemeStore.activePaletteState.sessionAccent
    val SessionTint: Color get() = AndroidThemeStore.activePaletteState.sessionTint
    val LiveAccent: Color get() = AndroidThemeStore.activePaletteState.liveAccent
    val LiveTint: Color get() = AndroidThemeStore.activePaletteState.liveTint
    val Ink: Color get() = AndroidThemeStore.activePaletteState.ink
    val Muted: Color get() = AndroidThemeStore.activePaletteState.muted
    val Subtle: Color get() = AndroidThemeStore.activePaletteState.subtle
}

@Composable
private fun rememberAnimatedAndroidPalette(target: AndroidPalette): AndroidPalette {
    val spec = tween<Color>(durationMillis = 240, easing = FastOutSlowInEasing)
    val primary by animateColorAsState(target.primary, spec, label = "and-primary")
    val primaryDeep by animateColorAsState(target.primaryDeep, spec, label = "and-primary-deep")
    val primarySoft by animateColorAsState(target.primarySoft, spec, label = "and-primary-soft")
    val primaryBorder by animateColorAsState(target.primaryBorder, spec, label = "and-primary-border")
    val fixedAccent by animateColorAsState(target.fixedAccent, spec, label = "and-fixed-accent")
    val fixedTint by animateColorAsState(target.fixedTint, spec, label = "and-fixed-tint")
    val sharedAccent by animateColorAsState(target.sharedAccent, spec, label = "and-shared-accent")
    val sharedTint by animateColorAsState(target.sharedTint, spec, label = "and-shared-tint")
    val sessionAccent by animateColorAsState(target.sessionAccent, spec, label = "and-session-accent")
    val sessionTint by animateColorAsState(target.sessionTint, spec, label = "and-session-tint")
    val liveAccent by animateColorAsState(target.liveAccent, spec, label = "and-live-accent")
    val liveTint by animateColorAsState(target.liveTint, spec, label = "and-live-tint")
    val ink by animateColorAsState(target.ink, spec, label = "and-ink")
    val muted by animateColorAsState(target.muted, spec, label = "and-muted")
    val subtle by animateColorAsState(target.subtle, spec, label = "and-subtle")

    return AndroidPalette(
        id = target.id,
        primary = primary,
        primaryDeep = primaryDeep,
        primarySoft = primarySoft,
        primaryBorder = primaryBorder,
        fixedAccent = fixedAccent,
        fixedTint = fixedTint,
        sharedAccent = sharedAccent,
        sharedTint = sharedTint,
        sessionAccent = sessionAccent,
        sessionTint = sessionTint,
        liveAccent = liveAccent,
        liveTint = liveTint,
        ink = ink,
        muted = muted,
        subtle = subtle,
    )
}

/** 本端主题入口：复用与 Windows 端完全一致的五套语义配色方案。 */
@Composable
fun KaiXuTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(context) { AndroidThemeStore.ensureLoaded(context) }
    val animated = rememberAnimatedAndroidPalette(AndroidThemeStore.currentPalette)
    SideEffect { AndroidThemeStore.activePaletteState = animated }

    val colorScheme = lightColorScheme(
        primary = animated.primary,
        onPrimary = Color.White,
        primaryContainer = animated.primarySoft,
        onPrimaryContainer = animated.primaryDeep,
        secondary = animated.sessionAccent,
        onSecondary = Color.White,
        secondaryContainer = animated.primarySoft,
        onSecondaryContainer = animated.primary,
        background = AndroidKaiXuColors.CanvasBg,
        onBackground = animated.ink,
        surface = AndroidKaiXuColors.PanelBg,
        onSurface = animated.ink,
        surfaceVariant = AndroidKaiXuColors.SubCardBg,
        onSurfaceVariant = animated.muted,
        outline = AndroidKaiXuColors.PanelBorder,
        outlineVariant = AndroidKaiXuColors.Hairline,
        error = animated.liveAccent,
        errorContainer = animated.liveTint,
    )

    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}
