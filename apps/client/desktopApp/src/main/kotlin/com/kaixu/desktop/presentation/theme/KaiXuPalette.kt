package com.kaixu.desktop.presentation.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import java.util.prefs.Preferences

/**
 * 桌面端全局可选的高饱和、高对比精选配色方案。
 * 遵循「纯净冷白画廊基底 + 高饱和主强调色 + 同调谐波语义色」架构，醒目鲜明而克制不杂乱。
 */
enum class KaiXuPaletteId(
    val displayName: String,
    val englishTag: String,
    val description: String,
) {
    KLEIN_COBALT(
        displayName = "电光克莱因",
        englishTag = "Klein Cobalt",
        description = "高饱和克莱因钴蓝配晴空青与鸢尾紫，通透锐利的现代旗舰工作台",
    ),
    OBSIDIAN_VERMILION(
        displayName = "曜石绯朱",
        englishTag = "Obsidian & Vermilion",
        description = "纯粹曜石黑主控胶囊碰撞高饱和朱橙，干练克制的现代编辑部杂志感",
    ),
    ULTRAVIOLET_STUDIO(
        displayName = "极光紫罗兰",
        englishTag = "Ultraviolet Studio",
        description = "浓郁极光紫搭配皇家亮蓝与品红，鲜明灵动的数字创作空间",
    ),
    CRIMSON_EDITORIAL(
        displayName = "绯红丹霞",
        englishTag = "Crimson Editorial",
        description = "高对比宝石绯红配深邃靛蓝与璀璨琥珀，张力十足的先锋暖调美学",
    ),
    SAPPHIRE_AMBER(
        displayName = "深海蓝珀",
        englishTag = "Sapphire & Amber",
        description = "深海蓝宝石主色碰撞明快琥珀金，冷暖分明的经典仪器级质感",
    ),
}

@Immutable
data class KaiXuPalette(
    val id: KaiXuPaletteId,
    /** 全局主品牌色：主操作按钮、激活胶囊、勾选框、今日圆章 */
    val primary: Color,
    /** 主色深一阶：用于主按钮微光泽渐变底端与按压态 */
    val primaryDeep: Color,
    /** 主色极浅晕染底：激活侧边栏底、浅胶囊底、悬停槽位底 */
    val primarySoft: Color,
    /** 主色浅描边 */
    val primaryBorder: Color,
    val onPrimary: Color = Color.White,
    /** 日历三色谐波之一：本人固定事件 */
    val fixedAccent: Color,
    val fixedTint: Color,
    /** 日历三色谐波之二：共享协作事件 */
    val sharedAccent: Color,
    val sharedTint: Color,
    /** 日历三色谐波之三：个人工作时段（仅我） */
    val sessionAccent: Color,
    val sessionTint: Color,
    /** 实时信号色：此刻线、进行中进度、逾期截止警示 */
    val liveAccent: Color,
    val liveTint: Color,
    /** 文本与中性层级色 */
    val ink: Color,
    val muted: Color,
    val subtle: Color,
)

object KaiXuPalettes {
    val KleinCobalt = KaiXuPalette(
        id = KaiXuPaletteId.KLEIN_COBALT,
        primary = Color(0xFF234AE8),
        primaryDeep = Color(0xFF1836BD),
        primarySoft = Color(0xFFEEF2FF),
        primaryBorder = Color(0xFFC7D4FE),
        fixedAccent = Color(0xFF234AE8),
        fixedTint = Color(0xFFF1F4FF),
        sharedAccent = Color(0xFF7C3AED),
        sharedTint = Color(0xFFF5F1FF),
        sessionAccent = Color(0xFF0284C7),
        sessionTint = Color(0xFFEFF8FF),
        liveAccent = Color(0xFFE11D48),
        liveTint = Color(0xFFFFF1F3),
        ink = Color(0xFF0F172A),
        muted = Color(0xFF5B6475),
        subtle = Color(0xFF94A3B8),
    )

    val ObsidianVermilion = KaiXuPalette(
        id = KaiXuPaletteId.OBSIDIAN_VERMILION,
        primary = Color(0xFF14161D),
        primaryDeep = Color(0xFF090A0F),
        primarySoft = Color(0xFFF1F3F7),
        primaryBorder = Color(0xFFD3D8E2),
        fixedAccent = Color(0xFF181B24),
        fixedTint = Color(0xFFF3F4F7),
        sharedAccent = Color(0xFF2563EB),
        sharedTint = Color(0xFFEFF5FF),
        sessionAccent = Color(0xFFEA580C),
        sessionTint = Color(0xFFFFF4ED),
        liveAccent = Color(0xFFE11D48),
        liveTint = Color(0xFFFFF1F3),
        ink = Color(0xFF09090B),
        muted = Color(0xFF52525B),
        subtle = Color(0xFF9CA3AF),
    )

    val UltravioletStudio = KaiXuPalette(
        id = KaiXuPaletteId.ULTRAVIOLET_STUDIO,
        primary = Color(0xFF6D28D9),
        primaryDeep = Color(0xFF541CB0),
        primarySoft = Color(0xFFF4F0FF),
        primaryBorder = Color(0xFFDDD0FE),
        fixedAccent = Color(0xFF6D28D9),
        fixedTint = Color(0xFFF5F1FF),
        sharedAccent = Color(0xFF2563EB),
        sharedTint = Color(0xFFEFF5FF),
        sessionAccent = Color(0xFFDB2777),
        sessionTint = Color(0xFFFDF2F8),
        liveAccent = Color(0xFFE11D48),
        liveTint = Color(0xFFFFF1F2),
        ink = Color(0xFF151026),
        muted = Color(0xFF5E5974),
        subtle = Color(0xFF9993B0),
    )

    val CrimsonEditorial = KaiXuPalette(
        id = KaiXuPaletteId.CRIMSON_EDITORIAL,
        primary = Color(0xFFBE123C),
        primaryDeep = Color(0xFF9B0E31),
        primarySoft = Color(0xFFFFF1F3),
        primaryBorder = Color(0xFFFECDD6),
        fixedAccent = Color(0xFFBE123C),
        fixedTint = Color(0xFFFFF2F4),
        sharedAccent = Color(0xFF4338CA),
        sharedTint = Color(0xFFEEF2FF),
        sessionAccent = Color(0xFFD97706),
        sessionTint = Color(0xFFFFF8EB),
        liveAccent = Color(0xFFE11D48),
        liveTint = Color(0xFFFFF1F2),
        ink = Color(0xFF1C1014),
        muted = Color(0xFF66575D),
        subtle = Color(0xFFA19298),
    )

    val SapphireAmber = KaiXuPalette(
        id = KaiXuPaletteId.SAPPHIRE_AMBER,
        primary = Color(0xFF0F3D91),
        primaryDeep = Color(0xFF0A2B6B),
        primarySoft = Color(0xFFEEF4FF),
        primaryBorder = Color(0xFFC9DCFD),
        fixedAccent = Color(0xFF0F3D91),
        fixedTint = Color(0xFFF0F5FF),
        sharedAccent = Color(0xFF0284C7),
        sharedTint = Color(0xFFEFF8FF),
        sessionAccent = Color(0xFFD97706),
        sessionTint = Color(0xFFFFF8EB),
        liveAccent = Color(0xFFDC2626),
        liveTint = Color(0xFFFEF2F2),
        ink = Color(0xFF0F172A),
        muted = Color(0xFF566376),
        subtle = Color(0xFF94A3B8),
    )

    val all: List<KaiXuPalette> = listOf(
        KleinCobalt,
        ObsidianVermilion,
        UltravioletStudio,
        CrimsonEditorial,
        SapphireAmber,
    )

    fun of(id: KaiXuPaletteId): KaiXuPalette = when (id) {
        KaiXuPaletteId.KLEIN_COBALT -> KleinCobalt
        KaiXuPaletteId.OBSIDIAN_VERMILION -> ObsidianVermilion
        KaiXuPaletteId.ULTRAVIOLET_STUDIO -> UltravioletStudio
        KaiXuPaletteId.CRIMSON_EDITORIAL -> CrimsonEditorial
        KaiXuPaletteId.SAPPHIRE_AMBER -> SapphireAmber
    }
}

/** 全局配色状态仓库：支持本机持久化保存，切换后立即响应全应用重组。 */
object KaiXuThemeStore {
    private const val PREF_KEY = "desktop_palette_id"
    private val prefs: Preferences? = runCatching {
        Preferences.userNodeForPackage(KaiXuThemeStore::class.java)
    }.getOrNull()

    var selectedId: KaiXuPaletteId by mutableStateOf(loadInitial())
        private set

    private var suppressPersistenceForTests: Boolean = false

    val currentPalette: KaiXuPalette
        get() = KaiXuPalettes.of(selectedId)

    fun select(id: KaiXuPaletteId, persist: Boolean = true) {
        selectedId = id
        if (persist && !suppressPersistenceForTests) {
            runCatching {
                prefs?.put(PREF_KEY, id.name)
                prefs?.flush()
            }
        }
    }

    fun resetForTesting(suppressPersistence: Boolean = true) {
        suppressPersistenceForTests = suppressPersistence
        selectedId = KaiXuPaletteId.KLEIN_COBALT
    }

    private fun loadInitial(): KaiXuPaletteId {
        val saved = runCatching { prefs?.get(PREF_KEY, null) }.getOrNull() ?: return KaiXuPaletteId.KLEIN_COBALT
        return KaiXuPaletteId.entries.firstOrNull { it.name == saved } ?: KaiXuPaletteId.KLEIN_COBALT
    }
}

val LocalKaiXuPalette = compositionLocalOf { KaiXuPalettes.KleinCobalt }

val currentKaiXuPalette: KaiXuPalette
    @Composable
    @ReadOnlyComposable
    get() = LocalKaiXuPalette.current

@Composable
internal fun rememberAnimatedKaiXuPalette(target: KaiXuPalette): KaiXuPalette {
    val spec = tween<Color>(durationMillis = 260, easing = FastOutSlowInEasing)
    val primary by animateColorAsState(target.primary, spec, label = "palette-primary")
    val primaryDeep by animateColorAsState(target.primaryDeep, spec, label = "palette-primary-deep")
    val primarySoft by animateColorAsState(target.primarySoft, spec, label = "palette-primary-soft")
    val primaryBorder by animateColorAsState(target.primaryBorder, spec, label = "palette-primary-border")
    val fixedAccent by animateColorAsState(target.fixedAccent, spec, label = "palette-fixed-accent")
    val fixedTint by animateColorAsState(target.fixedTint, spec, label = "palette-fixed-tint")
    val sharedAccent by animateColorAsState(target.sharedAccent, spec, label = "palette-shared-accent")
    val sharedTint by animateColorAsState(target.sharedTint, spec, label = "palette-shared-tint")
    val sessionAccent by animateColorAsState(target.sessionAccent, spec, label = "palette-session-accent")
    val sessionTint by animateColorAsState(target.sessionTint, spec, label = "palette-session-tint")
    val liveAccent by animateColorAsState(target.liveAccent, spec, label = "palette-live-accent")
    val liveTint by animateColorAsState(target.liveTint, spec, label = "palette-live-tint")
    val ink by animateColorAsState(target.ink, spec, label = "palette-ink")
    val muted by animateColorAsState(target.muted, spec, label = "palette-muted")
    val subtle by animateColorAsState(target.subtle, spec, label = "palette-subtle")

    return KaiXuPalette(
        id = target.id,
        primary = primary,
        primaryDeep = primaryDeep,
        primarySoft = primarySoft,
        primaryBorder = primaryBorder,
        onPrimary = target.onPrimary,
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
