package com.kaixu.desktop.presentation.ui.records

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopPanelSurface
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopRecordGlyph
import com.kaixu.desktop.presentation.components.DesktopRecordGlyphKind
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.components.desktopInteractive
import com.kaixu.desktop.presentation.theme.DesktopChromeColors
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette

internal data class RecordStatus(
    val label: String,
    val background: Color,
    val foreground: Color,
    val dot: Color,
)

internal data class RecordOverflowAction(
    val label: String,
    val tag: String? = null,
    val icon: RecordMenuIconKind,
    val danger: Boolean = false,
    val onClick: () -> Unit,
)

private val SplitLayoutThreshold = 840.dp

/**
 * 事项详情三块浮动白板骨架：
 * - 顶部通栏概览卡（含柔和顶部色调漫射光晕与平滑高度弹性过渡）
 * - 下方宽屏左右双栏独立滚动，窄屏自动折叠为单列滚动
 * - 面板切换记录时执行分步级联微上浮入场动画。
 */
@Composable
internal fun RecordThreePanelScaffold(
    banner: @Composable () -> Unit,
    leftPanel: @Composable ColumnScope.() -> Unit,
    rightPanel: @Composable BoxScope.() -> Unit,
    editing: Boolean = false,
    rightPanelAlsoEditing: Boolean = false,
    leftWeight: Float = .58f,
    entranceKey: Any? = Unit,
    accentAuraColor: Color? = null,
    modifier: Modifier = Modifier,
) {
    val palette = currentKaiXuPalette
    val aura = accentAuraColor ?: palette.primary
    val activeBorder = if (editing) palette.primaryBorder.copy(alpha = .85f) else DesktopChromeColors.ContentBorder
    val rightBorder = if (rightPanelAlsoEditing) activeBorder else DesktopChromeColors.ContentBorder

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(DesktopChromeColors.Color0)
            .testTag("record-detail-scaffold"),
    ) {
        val isSplit = maxWidth >= SplitLayoutThreshold

        @Composable
        fun BannerPanel() {
            DesktopPanelSurface(
                modifier = Modifier.fillMaxWidth()
                    .recordStaggeredEntrance(entranceKey, delayMillis = 0, slideDp = 6.dp)
                    .testTag("record-banner-panel"),
                borderColor = activeBorder,
                fillMaxSize = false,
            ) {
                val gradient = if (isSplit) {
                    Brush.verticalGradient(
                        0f to aura.copy(alpha = .045f),
                        .55f to aura.copy(alpha = .012f),
                        1f to Color.Transparent,
                    )
                } else {
                    Brush.verticalGradient(0f to aura.copy(alpha = .045f), .6f to Color.Transparent)
                }
                val background = Modifier.fillMaxWidth().drawBehind { drawRect(brush = gradient) }
                val frame = if (isSplit) {
                    background.animateContentSize(spring(dampingRatio = .86f, stiffness = 540f))
                        .padding(horizontal = 24.dp, vertical = 18.dp)
                } else {
                    background.padding(horizontal = 20.dp, vertical = 16.dp)
                }
                Box(frame) { banner() }
            }
        }

        @Composable
        fun DetailPanels(left: Modifier, right: Modifier) {
            DesktopPanelSurface(
                modifier = left
                    .recordStaggeredEntrance(entranceKey, delayMillis = 28, slideDp = 8.dp)
                    .testTag("record-left-panel"),
                borderColor = activeBorder,
                fillMaxSize = isSplit,
            ) {
                if (isSplit) {
                    val leftScroll = rememberScrollState()
                    Box(Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(leftScroll)
                                .padding(horizontal = 24.dp, vertical = 22.dp),
                            verticalArrangement = Arrangement.spacedBy(20.dp),
                            content = leftPanel,
                        )
                        RecordVerticalScrollbar(leftScroll, Modifier.align(Alignment.CenterEnd))
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                        content = leftPanel,
                    )
                }
            }
            DesktopPanelSurface(
                modifier = right
                    .recordStaggeredEntrance(entranceKey, delayMillis = 56, slideDp = 10.dp)
                    .testTag("record-right-panel"),
                borderColor = rightBorder,
                fillMaxSize = isSplit,
            ) {
                val frame = if (isSplit) Modifier.fillMaxSize().padding(22.dp) else Modifier.fillMaxWidth().padding(20.dp)
                Box(frame, content = rightPanel)
            }
        }

        val gap = Arrangement.spacedBy(DesktopSurfaceTokens.PanelGap)
        if (isSplit) {
            Column(Modifier.fillMaxSize(), verticalArrangement = gap) {
                BannerPanel()
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = gap) {
                    DetailPanels(
                        left = Modifier.weight(leftWeight).fillMaxHeight(),
                        right = Modifier.weight(1f - leftWeight).fillMaxHeight(),
                    )
                }
            }
        } else {
            val singleScroll = rememberScrollState()
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().verticalScroll(singleScroll), verticalArrangement = gap) {
                    BannerPanel()
                    DetailPanels(
                        left = Modifier.fillMaxWidth(),
                        right = Modifier.fillMaxWidth().heightIn(min = 320.dp),
                    )
                }
                RecordVerticalScrollbar(singleScroll, Modifier.align(Alignment.CenterEnd))
            }
        }
    }
}

@Composable
internal fun RecordVerticalScrollbar(
    scrollState: androidx.compose.foundation.ScrollState,
    modifier: Modifier = Modifier,
) {
    val palette = currentKaiXuPalette
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(scrollState),
        modifier = modifier.fillMaxHeight().padding(vertical = 8.dp, horizontal = 3.dp),
        style = ScrollbarStyle(
            minimalHeight = 32.dp,
            thickness = 4.dp,
            shape = RoundedCornerShape(999.dp),
            hoverDurationMillis = 250,
            unhoverColor = palette.subtle.copy(alpha = .24f),
            hoverColor = palette.muted.copy(alpha = .48f),
        ),
    )
}

/**
 * 三类事项共用的顶部通栏概览头：
 * - 第一行：返回胶囊 + 可点击工作区胶囊 + 类型图腾徽标；右侧为核心主动作 + 统一编辑入口 + 精致定制悬浮弹出菜单；
 * - 条件只读横幅（仅受限或共享时显现）；
 * - 标题（浏览态 ↔ 编辑态平滑过渡，保留 `testTag("record-title")`）+ 紧凑信号带 + 可选告警条。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecordHeroBanner(
    kindGlyph: DesktopRecordGlyphKind,
    kindLabel: String,
    kindAccent: Color,
    title: String,
    onBack: () -> Unit,
    workspaceName: String? = null,
    workspaceArchived: Boolean = false,
    onOpenWorkspace: (() -> Unit)? = null,
    readOnlyNotice: String? = null,
    readOnlyTint: Color = DesktopSurfaceTokens.SubCardBg,
    readOnlyTextColor: Color? = null,
    titleStruckThrough: Boolean = false,
    isEditing: Boolean = false,
    editingTitle: Boolean = false,
    titleDraft: String = title,
    titleInputTag: String = "record-edit-title",
    titleError: String? = null,
    onTitleDraftChange: (String) -> Unit = {},
    actions: @Composable () -> Unit = {},
    overflowActions: List<RecordOverflowAction> = emptyList(),
    signals: (@Composable () -> Unit)? = null,
    alertStrip: (@Composable () -> Unit)? = null,
) {
    val palette = currentKaiXuPalette
    var menuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        // 顶行：面包屑路径 + 核心操作与精致更多菜单
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val backInteraction = remember { MutableInteractionSource() }
                val backHovered by backInteraction.collectIsHoveredAsState()
                val backBg by animateColorAsState(
                    if (backHovered) Color.White else DesktopSurfaceTokens.PillTrackBg.copy(alpha = .65f),
                    DesktopSurfaceTokens.colorTween(150),
                    label = "back-bg",
                )
                val backBorder by animateColorAsState(
                    if (backHovered) DesktopSurfaceTokens.StrongNeutralBorder else Color.Transparent,
                    DesktopSurfaceTokens.colorTween(150),
                    label = "back-bd",
                )
                val backFg by animateColorAsState(
                    if (backHovered) palette.ink else palette.muted,
                    DesktopSurfaceTokens.colorTween(150),
                    label = "back-fg",
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(backBg)
                        .border(1.dp, backBorder, RoundedCornerShape(999.dp))
                        .desktopInteractive(backInteraction, pressScale = .94f, onClick = onBack)
                        .padding(horizontal = 10.dp, vertical = 4.5.dp)
                        .testTag("record-back"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "← 返回",
                        style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                        color = backFg,
                        maxLines = 1,
                    )
                }

                if (!workspaceName.isNullOrBlank()) {
                    Text("/", style = TextStyle(fontSize = 12.sp), color = DesktopSurfaceTokens.StrongNeutralBorder)
                    val wsInteraction = remember { MutableInteractionSource() }
                    val wsHovered by wsInteraction.collectIsHoveredAsState()
                    val wsBg by animateColorAsState(
                        if (wsHovered && onOpenWorkspace != null) palette.primarySoft else Color(0xFFF6F8FC),
                        DesktopSurfaceTokens.colorTween(150),
                        label = "ws-chip-bg",
                    )
                    val wsBorder by animateColorAsState(
                        if (wsHovered && onOpenWorkspace != null) palette.primaryBorder else DesktopSurfaceTokens.HairlineDivider,
                        DesktopSurfaceTokens.colorTween(150),
                        label = "ws-chip-bd",
                    )
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(wsBg)
                            .border(1.dp, wsBorder, RoundedCornerShape(999.dp))
                            .then(
                                if (onOpenWorkspace != null) {
                                    Modifier.desktopInteractive(wsInteraction, pressScale = .95f, onClick = onOpenWorkspace)
                                } else {
                                    Modifier
                                },
                            )
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                            .testTag("record-workspace-chip"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            Modifier
                                .size(5.dp)
                                .background(if (wsHovered) palette.primary else kindAccent.copy(alpha = .75f), CircleShape),
                        )
                        Text(
                            text = workspaceName,
                            style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                            color = if (wsHovered && onOpenWorkspace != null) palette.primary else palette.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (workspaceArchived) {
                            Text(
                                text = "· 已归档",
                                style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                                color = palette.subtle,
                                maxLines = 1,
                            )
                        } else if (onOpenWorkspace != null) {
                            Text(
                                text = "↗",
                                style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                color = if (wsHovered) palette.primary else palette.subtle,
                                maxLines = 1,
                            )
                        }
                    }
                }

                Text("·", style = TextStyle(fontSize = 12.sp), color = DesktopSurfaceTokens.StrongNeutralBorder)

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(kindAccent.copy(alpha = .08f))
                        .padding(horizontal = 9.dp, vertical = 3.5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DesktopRecordGlyph(
                        kind = kindGlyph,
                        color = kindAccent,
                        modifier = Modifier.size(
                            width = if (kindGlyph == DesktopRecordGlyphKind.SESSION_PILL) 13.dp else 9.5.dp,
                            height = 9.5.dp,
                        ),
                    )
                    Text(
                        text = kindLabel,
                        style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                        color = kindAccent,
                        maxLines = 1,
                    )
                }

                AnimatedVisibility(
                    visible = isEditing,
                    enter = fadeIn(tween(150)) + expandVertically(tween(150)),
                    exit = fadeOut(tween(120)) + shrinkVertically(tween(120)),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(palette.primarySoft)
                            .border(1.dp, palette.primaryBorder, RoundedCornerShape(999.dp))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                            .testTag("record-editing-badge"),
                    ) {
                        Text(
                            text = "编辑中",
                            style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                            color = palette.primary,
                            maxLines = 1,
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                actions()
                if (overflowActions.isNotEmpty()) {
                    RecordOverflowMenuAnchor(
                        expanded = menuExpanded,
                        onExpandedChange = { menuExpanded = it },
                        actions = overflowActions,
                    )
                }
            }
        }

        // 条件只读提示条（仅受限时显现）
        if (!readOnlyNotice.isNullOrBlank()) {
            val fg = readOnlyTextColor ?: palette.muted
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(readOnlyTint)
                    .border(1.dp, DesktopSurfaceTokens.NeutralBorder, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("record-readonly-banner"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(6.dp).background(fg.copy(alpha = .75f), CircleShape))
                Text(
                    text = readOnlyNotice,
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                    color = fg,
                )
            }
        }

        // 标题与信号带（浏览态 ↔ 编辑态柔和淡入过渡）
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AnimatedContent(
                targetState = editingTitle,
                transitionSpec = {
                    fadeIn(tween(150)).togetherWith(fadeOut(tween(110)))
                },
                label = "hero-title-mode",
            ) { isEditingTitle ->
                if (isEditingTitle) {
                    var titleFocused by remember { mutableStateOf(false) }
                    val fieldBg by animateColorAsState(
                        if (titleFocused) Color.White else DesktopSurfaceTokens.SubCardBg,
                        DesktopSurfaceTokens.colorTween(150),
                        label = "title-bg",
                    )
                    val fieldBorder by animateColorAsState(
                        when {
                            titleError != null -> palette.liveAccent
                            titleFocused -> palette.primary
                            else -> palette.primaryBorder
                        },
                        DesktopSurfaceTokens.colorTween(150),
                        label = "title-bd",
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        BasicTextField(
                            value = titleDraft,
                            onValueChange = onTitleDraftChange,
                            singleLine = true,
                            cursorBrush = SolidColor(palette.primary),
                            textStyle = TextStyle(
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.ink,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { titleFocused = it.isFocused }
                                .clip(RoundedCornerShape(10.dp))
                                .background(fieldBg)
                                .border(1.2.dp, fieldBorder, RoundedCornerShape(10.dp))
                                .padding(horizontal = 12.dp, vertical = 9.dp)
                                .testTag(titleInputTag),
                        )
                        if (titleError != null) {
                            Text(
                                text = titleError,
                                style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                                color = palette.liveAccent,
                            )
                        }
                    }
                } else {
                    Text(
                        text = title,
                        style = TextStyle(
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-.2).sp,
                            textDecoration = if (titleStruckThrough) TextDecoration.LineThrough else TextDecoration.None,
                        ),
                        color = if (titleStruckThrough) palette.ink.copy(alpha = .48f) else palette.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("record-title"),
                    )
                }
            }

            if (signals != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    signals()
                }
            }
        }

        if (alertStrip != null) {
            alertStrip()
        }
    }
}

/**
 * 精致定制的悬浮操作菜单（彻底取代原生粗糙的 Material3 DropdownMenu）：
 * - 触发按钮采用带微弹性散点动画的定制圆润胶囊钮；
 * - 弹出面板以右上角为锚点做弹簧缩放 + 淡入展开，内置线性矢量图标、分组细分割线与危险操作专属朱砂柔光底。
 */
@Composable
private fun RecordOverflowMenuAnchor(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    actions: List<RecordOverflowAction>,
) {
    val palette = currentKaiXuPalette
    val density = LocalDensity.current
    val triggerFx = rememberRecordPointerFx()
    val hovered = triggerFx.isHovered

    val triggerBg by animateColorAsState(
        when {
            expanded -> palette.primarySoft
            hovered -> DesktopSurfaceTokens.SubCardBg
            else -> Color.White
        },
        DesktopSurfaceTokens.colorTween(150),
        label = "overflow-trigger-bg",
    )
    val triggerBorder by animateColorAsState(
        when {
            expanded -> palette.primaryBorder
            hovered -> DesktopSurfaceTokens.StrongNeutralBorder
            else -> DesktopSurfaceTokens.NeutralBorder
        },
        DesktopSurfaceTokens.colorTween(150),
        label = "overflow-trigger-bd",
    )
    val dotColor by animateColorAsState(
        when {
            expanded -> palette.primary
            hovered -> palette.ink
            else -> palette.muted
        },
        DesktopSurfaceTokens.colorTween(150),
        label = "overflow-trigger-dots",
    )
    val spread by animateFloatAsState(
        targetValue = if (expanded || hovered) 1f else 0f,
        animationSpec = spring(dampingRatio = .72f, stiffness = 520f),
        label = "overflow-dot-spread",
    )

    val triggerShape = RoundedCornerShape(10.dp)
    Box {
        Box(
            modifier = Modifier
                .recordHoverLift(
                    fx = triggerFx,
                    shape = triggerShape,
                    shadowTint = palette.primary,
                    lift = 1.dp,
                    hoverElevation = 5.dp,
                    pressScale = .92f,
                    hoverShadowAlpha = .16f,
                )
                .size(width = 34.dp, height = 30.dp)
                .clip(triggerShape)
                .background(triggerBg)
                .border(1.dp, triggerBorder, triggerShape)
                .desktopInteractive(
                    interactionSource = triggerFx.interaction,
                    pressScale = .93f,
                    onClick = { onExpandedChange(!expanded) },
                )
                .testTag("record-overflow-menu"),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(16.dp)) {
                val cy = size.height / 2f
                val cx = size.width / 2f
                val gap = (3.8.dp + 0.9.dp * spread).toPx()
                val r = 1.35.dp.toPx()
                drawCircle(dotColor, r, Offset(cx - gap, cy))
                drawCircle(dotColor, r, Offset(cx, cy))
                drawCircle(dotColor, r, Offset(cx + gap, cy))
            }
        }

        if (expanded) {
            val yOffset = with(density) { 36.dp.roundToPx() }
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(0, yOffset),
                onDismissRequest = { onExpandedChange(false) },
                properties = PopupProperties(focusable = true),
            ) {
                RecordFloatingPopoverCard(
                    actions = actions,
                    onDismiss = { onExpandedChange(false) },
                )
            }
        }
    }
}

@Composable
private fun RecordFloatingPopoverCard(
    actions: List<RecordOverflowAction>,
    onDismiss: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val openProgress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        openProgress.animateTo(1f, RecordMotion.PopoverSpring)
    }

    val (normalActions, dangerActions) = remember(actions) { actions.partition { !it.danger } }
    val cardShape = RoundedCornerShape(14.dp)

    Surface(
        modifier = Modifier
            .width(184.dp)
            .graphicsLayer {
                val p = openProgress.value
                alpha = p.coerceIn(0f, 1f)
                val scale = .91f + .09f * p
                scaleX = scale
                scaleY = scale
                translationY = -(1f - p) * 6.dp.toPx()
                transformOrigin = TransformOrigin(.94f, 0f)
            }
            .shadow(
                elevation = 16.dp,
                shape = cardShape,
                clip = false,
                ambientColor = palette.ink.copy(alpha = .08f),
                spotColor = palette.ink.copy(alpha = .16f),
            )
            .testTag("record-overflow-popover"),
        shape = cardShape,
        color = Color.White,
        border = BorderStroke(1.dp, DesktopSurfaceTokens.NeutralBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to DesktopSurfaceTokens.SubCardBg.copy(alpha = .55f),
                            .25f to Color.White,
                            1f to Color.White,
                        ),
                    )
                }
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            normalActions.forEach { RecordPopoverMenuRow(it, onDismiss) }

            if (normalActions.isNotEmpty() && dangerActions.isNotEmpty()) {
                DesktopHairlineDivider(Modifier.padding(horizontal = 6.dp, vertical = 4.dp))
            }

            dangerActions.forEach { RecordPopoverMenuRow(it, onDismiss) }
        }
    }
}

@Composable
private fun RecordPopoverMenuRow(
    item: RecordOverflowAction,
    onDismiss: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val rowBg by animateColorAsState(
        when {
            hovered && item.danger -> palette.liveTint
            hovered -> palette.primarySoft.copy(alpha = .72f)
            else -> Color.Transparent
        },
        DesktopSurfaceTokens.colorTween(130),
        label = "popover-row-bg-${item.label}",
    )
    val fgColor by animateColorAsState(
        when {
            item.danger -> palette.liveAccent
            hovered -> palette.primary
            else -> palette.ink
        },
        DesktopSurfaceTokens.colorTween(130),
        label = "popover-row-fg-${item.label}",
    )
    val iconBadgeBg by animateColorAsState(
        when {
            item.danger -> if (hovered) palette.liveAccent.copy(alpha = .16f) else palette.liveTint
            hovered -> palette.primary.copy(alpha = .13f)
            else -> DesktopSurfaceTokens.SubCardBg
        },
        DesktopSurfaceTokens.colorTween(130),
        label = "popover-icon-bg-${item.label}",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(rowBg)
            .desktopInteractive(
                interactionSource = interaction,
                role = Role.Button,
                pressScale = .97f,
                onClick = {
                    onDismiss()
                    item.onClick()
                },
            )
            .padding(horizontal = 9.dp, vertical = 7.dp)
            .then(if (item.tag != null) Modifier.testTag(item.tag) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(iconBadgeBg),
            contentAlignment = Alignment.Center,
        ) {
            RecordVectorIcon(
                kind = item.icon,
                color = fgColor,
                modifier = Modifier.size(13.dp),
            )
        }
        Text(
            text = item.label,
            style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
            color = fgColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 轻量状态/信号胶囊：仅在提供 [onClick] 时呈现手型光标与悬停微亮反馈。 */
@Composable
internal fun RecordSignalPill(
    text: String,
    backgroundColor: Color,
    contentColor: Color,
    dotColor: Color? = null,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val effectiveBg by animateColorAsState(
        targetValue = if (onClick != null && hovered) {
            if (backgroundColor == Color.Transparent) DesktopSurfaceTokens.PillTrackBg
            else lerp(backgroundColor, contentColor, .10f)
        } else {
            backgroundColor
        },
        animationSpec = DesktopSurfaceTokens.colorTween(150),
        label = "signal-pill-bg",
    )
    val effectiveBorder by animateColorAsState(
        targetValue = if (onClick != null) {
            if (hovered) contentColor.copy(alpha = .35f) else contentColor.copy(alpha = .16f)
        } else {
            Color.Transparent
        },
        animationSpec = DesktopSurfaceTokens.colorTween(150),
        label = "signal-pill-bd",
    )

    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(effectiveBg)
            .then(if (effectiveBorder != Color.Transparent) Modifier.border(1.dp, effectiveBorder, shape) else Modifier)
            .then(
                if (onClick != null) {
                    Modifier.desktopInteractive(interaction, pressScale = .95f, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = if (backgroundColor == Color.Transparent && onClick == null) 2.dp else 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (dotColor != null) {
            Box(contentAlignment = Alignment.Center) {
                Box(Modifier.size(10.dp).background(dotColor.copy(alpha = .18f), CircleShape))
                Box(Modifier.size(5.5.dp).background(dotColor, CircleShape))
            }
        }
        Text(
            text = text,
            style = TextStyle(
                fontSize = 12.sp,
                fontWeight = if (backgroundColor == Color.Transparent && onClick == null) FontWeight.Medium else FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
            ),
            color = contentColor,
            maxLines = 1,
        )
    }
}

@Composable
internal fun RecordSectionTitle(
    title: String,
    badge: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = currentKaiXuPalette
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Text(
                text = title,
                style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Bold, letterSpacing = .3.sp),
                color = palette.ink.copy(alpha = .82f),
            )
            if (!badge.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(DesktopSurfaceTokens.PillTrackBg)
                        .padding(horizontal = 7.dp, vertical = 1.5.dp),
                ) {
                    Text(
                        text = badge,
                        style = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                        color = palette.muted,
                    )
                }
            }
        }
        if (trailing != null) trailing()
    }
}

@Composable
internal fun RecordProgressBar(
    progress: Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val clamped = progress.coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = clamped,
        animationSpec = spring(dampingRatio = .84f, stiffness = 280f),
        label = "record-progress-bar",
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(5.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(DesktopSurfaceTokens.NeutralBorder.copy(alpha = .75f)),
    ) {
        if (animatedProgress > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(animatedProgress)
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(lerp(color, Color.White, .18f), color),
                        ),
                    ),
            )
        }
    }
}

/**
 * 右栏通用的二级钻取宿主：
 * 当 [isRoot] 为 false 时从右侧平滑滑入子视图，返回时向左平滑收敛，左栏正文与属性始终保持对照可见。
 */
@Composable
internal fun <S> RecordRightSubviewHost(
    currentState: S,
    isRoot: (S) -> Boolean,
    modifier: Modifier = Modifier,
    content: @Composable (S) -> Unit,
) {
    AnimatedContent(
        targetState = currentState,
        transitionSpec = {
            val forward = !isRoot(targetState) && isRoot(initialState)
            (fadeIn(tween(170)) + slideInHorizontally(tween(210, easing = RecordMotion.EntranceEasing)) { if (forward) it / 5 else -it / 5 })
                .togetherWith(
                    fadeOut(tween(120)) + slideOutHorizontally(tween(160)) { if (forward) -it / 5 else it / 5 },
                )
        },
        modifier = modifier.fillMaxSize(),
        label = "record-right-subview",
    ) { target ->
        content(target)
    }
}

@Composable
internal fun RecordSubviewHeader(
    backLabel: String,
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = currentKaiXuPalette
    val backInteraction = remember { MutableInteractionSource() }
    val hovered by backInteraction.collectIsHoveredAsState()
    val backBg by animateColorAsState(
        if (hovered) DesktopSurfaceTokens.PillTrackBg else Color.Transparent,
        DesktopSurfaceTokens.colorTween(150),
        label = "subview-back-bg",
    )
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "← $backLabel",
            style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
            color = if (hovered) palette.ink else palette.muted,
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(backBg)
                .desktopInteractive(backInteraction, onClick = onBack)
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .testTag("record-subview-back"),
        )
        Text(
            text = title,
            style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold),
            color = palette.ink,
        )
    }
}

/** 加载、错误重试与失效空态的统一克制面板。 */
@Composable
internal fun RecordStateScreen(
    onBack: () -> Unit,
    loading: Boolean = false,
    message: String? = null,
    retryLabel: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    val palette = currentKaiXuPalette
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DesktopChromeColors.Color0),
    ) {
        if (loading) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(DesktopSurfaceTokens.PanelGap),
            ) {
                DesktopPanelSurface(Modifier.fillMaxWidth().height(126.dp)) {
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.width(140.dp).height(14.dp).clip(RoundedCornerShape(7.dp)).background(DesktopSurfaceTokens.PillTrackBg))
                        Box(Modifier.width(320.dp).height(24.dp).clip(RoundedCornerShape(8.dp)).background(DesktopSurfaceTokens.PillTrackBg))
                        Box(Modifier.width(220.dp).height(14.dp).clip(RoundedCornerShape(7.dp)).background(DesktopSurfaceTokens.PillTrackBg))
                    }
                }
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(DesktopSurfaceTokens.PanelGap),
                ) {
                    DesktopPanelSurface(Modifier.weight(.58f).fillMaxHeight()) {
                        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.fillMaxWidth(.4f).height(14.dp).clip(RoundedCornerShape(7.dp)).background(DesktopSurfaceTokens.PillTrackBg))
                            Box(Modifier.fillMaxWidth(.85f).height(14.dp).clip(RoundedCornerShape(7.dp)).background(DesktopSurfaceTokens.PillTrackBg))
                            Box(Modifier.fillMaxWidth(.7f).height(14.dp).clip(RoundedCornerShape(7.dp)).background(DesktopSurfaceTokens.PillTrackBg))
                        }
                    }
                    DesktopPanelSurface(Modifier.weight(.42f).fillMaxHeight()) {
                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.fillMaxWidth(.5f).height(14.dp).clip(RoundedCornerShape(7.dp)).background(DesktopSurfaceTokens.PillTrackBg))
                            Box(Modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(12.dp)).background(DesktopSurfaceTokens.SubCardBg))
                        }
                    }
                }
            }
        } else {
            DesktopPanelSurface(Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(28.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    DesktopPillButton(
                        text = "← 返回",
                        tone = DesktopPillTone.GHOST,
                        onClick = onBack,
                        modifier = Modifier.testTag("record-back"),
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = message.orEmpty(),
                            style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                            color = palette.muted,
                        )
                        if (retryLabel != null && onRetry != null) {
                            Spacer(Modifier.height(14.dp))
                            DesktopPillButton(
                                text = retryLabel,
                                tone = DesktopPillTone.PRIMARY,
                                onClick = onRetry,
                                modifier = Modifier.testTag("record-retry"),
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}
