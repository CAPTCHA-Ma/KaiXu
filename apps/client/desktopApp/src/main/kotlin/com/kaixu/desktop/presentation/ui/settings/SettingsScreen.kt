package com.kaixu.desktop.presentation.ui.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.theme.KaiXuPalette
import com.kaixu.desktop.presentation.theme.KaiXuPaletteId
import com.kaixu.desktop.presentation.theme.KaiXuPalettes
import com.kaixu.desktop.presentation.theme.KaiXuThemeStore
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette

/**
 * 桌面设置与全局配色对比台：
 * - 提供 5 套高饱和、高对比精选全局配色方案，点击即刻在全应用（首页、日历、工作区、侧栏）平滑生效并持久化；
 * - 内置实时多元素预览卡，直观对比主控按钮、激活胶囊与三类日程卡片在同一画面下的色彩谐波；
 * - 保留既有返回按钮与本地说明文案以兼容窗口历史导航。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, backLabel: String = "返回任务") {
    val activePalette = currentKaiXuPalette
    val selectedId = KaiXuThemeStore.selectedId

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 32.dp, vertical = 26.dp)
            .testTag("settings-screen"),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        // 顶栏：标题 + 返回胶囊按钮
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "设置与说明",
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = activePalette.ink,
                    ),
                )
                Text(
                    text = "管理全局视觉配色方案与本地数据存储说明",
                    style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = activePalette.muted),
                )
            }

            SettingsBackPill(label = backLabel, palette = activePalette, onClick = onBack)
        }

        // 实时视觉预览横幅
        LivePalettePreviewBanner(palette = activePalette)

        // 配色选择卡片网格
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "全局配色方案",
                    style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, color = activePalette.ink),
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(activePalette.primarySoft)
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = "实时作用于首页 · 日程 · 工作区 · 侧边栏",
                        style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = activePalette.primary),
                    )
                }
            }

            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = if (maxWidth >= 820.dp) 3 else if (maxWidth >= 540.dp) 2 else 1
                val gap = 12.dp
                val cardWidth = ((maxWidth - gap * (columns - 1)) / columns).coerceAtLeast(220.dp)

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    for (candidate in KaiXuPalettes.all) {
                        PaletteOptionCard(
                            candidate = candidate,
                            selected = selectedId == candidate.id,
                            onClick = { KaiXuThemeStore.select(candidate.id) },
                            modifier = Modifier.width(cardWidth),
                        )
                    }
                }
            }
        }

        // 本地存储与运行说明
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = Color(0xFFF8F9FC),
            border = BorderStroke(1.dp, Color(0xFFE6E9F0)),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "当前为学习示例",
                    style = TextStyle(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = activePalette.ink),
                )
                Text(
                    text = "已保存任务存放在本机数据库中，关闭应用后仍会保留；未保存草稿不会持久化。",
                    style = TextStyle(fontSize = 13.sp, color = activePalette.muted),
                )
                Text(
                    text = "返回上一页后，可以继续之前的操作。",
                    style = TextStyle(fontSize = 13.sp, color = activePalette.muted),
                )
                Text(
                    text = "账号与云端同步尚未接入。",
                    style = TextStyle(fontSize = 13.sp, color = activePalette.muted),
                )
            }
        }
    }
}

@Composable
private fun SettingsBackPill(
    label: String,
    palette: KaiXuPalette,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> .97f
            hovered -> 1.02f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = .76f, stiffness = 400f),
        label = "settings-back-scale",
    )
    val bg by animateColorAsState(
        targetValue = if (hovered) palette.primarySoft else Color(0xFFF3F5F9),
        animationSpec = tween(140),
        label = "settings-back-bg",
    )
    val border by animateColorAsState(
        targetValue = if (hovered) palette.primaryBorder else Color(0xFFE3E7EF),
        animationSpec = tween(140),
        label = "settings-back-border",
    )
    Row(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .height(34.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(999.dp))
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp)
            .testTag("settings-back-btn"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "←",
            style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.primary),
        )
        Text(
            text = label,
            style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = palette.ink),
        )
    }
}

@Composable
private fun LivePalettePreviewBanner(palette: KaiXuPalette) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("settings-live-preview"),
        shape = RoundedCornerShape(20.dp),
        color = Color(0xFFF8F9FC),
        border = BorderStroke(1.dp, Color(0xFFE4E8F0)),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(palette.primary),
                    )
                    Text(
                        text = "当前激活：${palette.id.displayName}（${palette.id.englishTag}）",
                        style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold, color = palette.ink),
                    )
                }

                // 实时胶囊按钮组预览
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .height(28.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White)
                            .border(1.dp, palette.primaryBorder, RoundedCornerShape(999.dp))
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "回到今天",
                            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = palette.primary),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .height(28.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Brush.verticalGradient(listOf(palette.primary, palette.primaryDeep)))
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "+ 新建事项",
                            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = palette.onPrimary),
                        )
                    }
                }
            }

            // 三类谐波日程卡片并排实时预览
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PreviewMiniScheduleCard(
                    title = "软件工程导论 · A201",
                    meta = "08:30–10:05 · 固定事件",
                    accent = palette.fixedAccent,
                    tint = palette.fixedTint,
                    ink = palette.ink,
                    muted = palette.muted,
                    modifier = Modifier.weight(1f),
                )
                PreviewMiniScheduleCard(
                    title = "KaiXu 项目周例会",
                    meta = "10:30–12:00 · 共享事件",
                    accent = palette.sharedAccent,
                    tint = palette.sharedTint,
                    ink = palette.ink,
                    muted = palette.muted,
                    modifier = Modifier.weight(1f),
                )
                PreviewMiniScheduleCard(
                    title = "复习动态规划专题",
                    meta = "19:00–20:30 · 个人时段 · 仅我",
                    accent = palette.sessionAccent,
                    tint = palette.sessionTint,
                    ink = palette.ink,
                    muted = palette.muted,
                    modifier = Modifier.weight(1f),
                )
                PreviewMiniScheduleCard(
                    title = "此刻进行中 / 逾期信号",
                    meta = "15:10 实时焦点与截止警示",
                    accent = palette.liveAccent,
                    tint = palette.liveTint,
                    ink = palette.ink,
                    muted = palette.muted,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PreviewMiniScheduleCard(
    title: String,
    meta: String,
    accent: Color,
    tint: Color,
    ink: Color,
    muted: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.height(58.dp),
        shape = RoundedCornerShape(14.dp),
        color = tint,
        border = BorderStroke(1.dp, accent.copy(alpha = .24f)),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(999.dp))
                    .background(accent),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = title,
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ink),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = meta,
                    style = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = muted, fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PaletteOptionCard(
    candidate: KaiXuPalette,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> .985f
            hovered -> 1.014f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = .78f, stiffness = 360f),
        label = "palette-card-scale-${candidate.id.name}",
    )
    val shadowDp by animateDpAsState(
        targetValue = when {
            selected -> 7.dp
            hovered -> 5.dp
            else -> 1.5.dp
        },
        animationSpec = spring(dampingRatio = .82f, stiffness = 300f),
        label = "palette-card-shadow-${candidate.id.name}",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            selected -> candidate.primary
            hovered -> candidate.primary.copy(alpha = .42f)
            else -> Color(0xFFE4E7EF)
        },
        animationSpec = tween(160),
        label = "palette-card-border-${candidate.id.name}",
    )
    val shape = RoundedCornerShape(18.dp)

    Surface(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = shadowDp,
                shape = shape,
                clip = false,
                ambientColor = candidate.primary.copy(alpha = if (selected) .12f else .05f),
                spotColor = candidate.primary.copy(alpha = if (selected) .18f else .08f),
            )
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .testTag("settings-palette-${candidate.id.name}"),
        shape = shape,
        color = if (selected) candidate.primarySoft.copy(alpha = .45f) else Color.White,
        border = BorderStroke(if (selected) 1.6.dp else 1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 第一行：四枚高对比色阶圆章 + 选中徽章
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy((-5).dp)) {
                    for (swatch in listOf(
                        candidate.primary,
                        candidate.sharedAccent,
                        candidate.sessionAccent,
                        candidate.liveAccent,
                    )) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(swatch)
                                .border(2.dp, Color.White, CircleShape),
                        )
                    }
                }

                if (selected) {
                    Row(
                        modifier = Modifier
                            .height(22.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(candidate.primary)
                            .padding(horizontal = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SettingsCheckGlyph(color = Color.White, modifier = Modifier.size(10.dp))
                        Text(
                            text = "使用中",
                            style = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White),
                        )
                    }
                } else {
                    Text(
                        text = if (candidate.id == KaiXuPaletteId.KLEIN_COBALT) "默认" else "点击切换",
                        style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, color = candidate.subtle),
                    )
                }
            }

            // 第二行：中英文标题与说明
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = candidate.id.displayName,
                        style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = candidate.ink),
                    )
                    Text(
                        text = candidate.id.englishTag,
                        style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, color = candidate.muted),
                        modifier = Modifier.padding(bottom = 1.dp),
                    )
                }
                Text(
                    text = candidate.id.description,
                    style = TextStyle(fontSize = 11.5.sp, lineHeight = 16.sp, color = candidate.muted),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // 第三行：微缩按钮与色卡预演条
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .height(22.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(candidate.primary)
                        .padding(horizontal = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "+ 新建",
                        style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color.White),
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(22.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(candidate.fixedTint)
                        .border(.8.dp, candidate.fixedAccent.copy(alpha = .25f), RoundedCornerShape(7.dp))
                        .padding(horizontal = 7.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(Modifier.size(5.dp).clip(CircleShape).background(candidate.fixedAccent))
                        Text(
                            text = "固定课程",
                            style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Medium, color = candidate.ink),
                            maxLines = 1,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(22.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(candidate.sessionTint)
                        .border(.8.dp, candidate.sessionAccent.copy(alpha = .25f), RoundedCornerShape(7.dp))
                        .padding(horizontal = 7.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(Modifier.size(7.dp, 4.dp).clip(RoundedCornerShape(999.dp)).background(candidate.sessionAccent))
                        Text(
                            text = "个人时段",
                            style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Medium, color = candidate.ink),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCheckGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 1.8.dp.toPx()
        val u = size.minDimension / 12f
        val path = Path().apply {
            moveTo(2.2f * u, 6.2f * u)
            lineTo(5.0f * u, 9.0f * u)
            lineTo(9.8f * u, 3.4f * u)
        }
        drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
