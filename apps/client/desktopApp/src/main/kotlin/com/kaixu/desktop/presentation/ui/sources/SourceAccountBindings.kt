package com.kaixu.desktop.presentation.ui.sources

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.viewmodel.sources.SourceNotice
import com.kaixu.desktop.presentation.viewmodel.sources.SourceState
import com.kaixu.desktop.presentation.viewmodel.sources.SourceViewModel
import com.kaixu.desktop.presentation.viewmodel.sources.sourceMessage
import com.kaixu.desktop.sync.*

/**
 * 设置页内嵌的单账号来源绑定面板：
 * - Canvas 与微信各仅绑定一个账号，不展示候选预览或同步历史；
 * - Canvas 通过站点网址与个人访问令牌绑定，支持随时更新令牌、暂停或解除绑定；
 * - 微信自动提取本机当前登录账号，支持一键绑定、检测切换、暂停或解除绑定。
 */
@Composable
internal fun EmbeddedSourceManagement(
    repository: SourceRepository?,
    active: Boolean = true,
) {
    val palette = currentKaiXuPalette
    if (repository == null) {
        DesktopSubSurface(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
                Text("登录账号后可绑定 Canvas 与微信。", color = palette.muted, fontSize = 13.sp)
            }
        }
        return
    }

    val model = viewModel<SourceViewModel>(key = "settings-source-bindings") {
        SourceViewModel(repository, loadCandidates = false)
    }
    val ui by model.state.collectAsStateWithLifecycle()
    if (active) {
        DisposableEffect(model) {
            onDispose {
                model.chat.close()
                model.files.close()
            }
        }
    }

    val canvasSource = remember(ui.sources.items) {
        ui.sources.items.firstOrNull { it.config.type == SourceType.CANVAS && !it.isTest }
    }
    val wechatSource = remember(ui.sources.items) {
        ui.sources.items.firstOrNull { it.config.type == SourceType.WECHAT && !it.isTest }
    }
    val retiredSources = remember(ui.sources.items) {
        ui.sources.items.filter { it.config.type.retired }
    }
    val boundCount = listOfNotNull(canvasSource, wechatSource).size

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("source-management"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 顶部精简状态与刷新行
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = when {
                    ui.listing -> "正在读取账号绑定状态…"
                    boundCount == 0 -> "尚未绑定外部账号，绑定后可在工作区订阅动态"
                    else -> "已绑定 $boundCount / 2 个外部账号 · 仅同步工作区所选范围"
                },
                color = palette.muted,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f),
            )
            DesktopPillButton(
                text = if (ui.listing) "刷新中…" else "刷新状态",
                onClick = { model.list() },
                tone = DesktopPillTone.GHOST,
                enabled = !ui.busy && !ui.listing,
                padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                modifier = Modifier.testTag("sources-refresh-btn"),
            )
        }

        ui.listError?.let { error ->
            SourceInlineFeedback(text = error, isError = true)
        }

        // 卡片 1：Canvas 单账号绑定
        CanvasBindingCard(
            source = canvasSource,
            ui = ui,
            model = model,
        )

        // 卡片 2：微信单账号绑定（提取本机当前登录账号）
        WeChatBindingCard(
            source = wechatSource,
            ui = ui,
            model = model,
            active = active,
        )

        // 若服务端仍残留已下线的旧来源（如 QQ），仅提供精简清理入口
        if (retiredSources.isNotEmpty()) {
            RetiredSourcesCleanupCard(
                sources = retiredSources,
                busy = ui.busy || ui.listing,
                onDelete = model::unbind,
            )
        }
    }
}

@Composable
private fun CanvasBindingCard(
    source: Source?,
    ui: SourceState,
    model: SourceViewModel,
) {
    val palette = currentKaiXuPalette
    val cardBusy = ui.busy || ui.listing
    val typeNotice = ui.typeNotices[SourceType.CANVAS]

    var url by remember(source?.id) { mutableStateOf(source?.config?.canvasUrl.orEmpty()) }
    var editingToken by remember(source?.id) { mutableStateOf(false) }
    var confirmUnbind by remember(source?.id) { mutableStateOf(false) }
    // Never store the token in ViewModel, saveable state, or SourceConfig.
    var tokenState by remember(source?.id, editingToken) { mutableStateOf(TextFieldState()) }

    val origin = url.trim().removeSuffix("/").lowercase()
    val urlValid = origin.isNotEmpty() && validCanvasOrigin(origin)
    val tokenText = tokenState.text.toString()
    val tokenValid = tokenText.isNotBlank() && tokenText.none(Char::isWhitespace)

    val statusSpec = when {
        source == null -> BindingStatusSpec("未绑定", DesktopSurfaceTokens.PillTrackBg, palette.muted, DesktopSurfaceTokens.SubCardBorder)
        source.revoked -> BindingStatusSpec("授权已撤销", palette.liveTint, palette.liveAccent, palette.liveAccent.copy(alpha = .24f))
        source.paused -> BindingStatusSpec("已暂停", palette.sharedTint, palette.sharedAccent, palette.sharedAccent.copy(alpha = .28f))
        source.lastErrorCode != null || source.hasCredential == false ->
            BindingStatusSpec("需更新令牌", palette.liveTint, palette.liveAccent, palette.liveAccent.copy(alpha = .24f))
        source.status == "CONNECTED" ->
            BindingStatusSpec("已连接", palette.sessionTint, palette.sessionAccent, palette.sessionAccent.copy(alpha = .26f))
        else -> BindingStatusSpec("待刷新", DesktopSurfaceTokens.PillTrackBg, palette.muted, DesktopSurfaceTokens.SubCardBorder)
    }

    DesktopSubSurface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = .86f, stiffness = 400f))
            .testTag("source-card-canvas"),
        backgroundColor = Color.White,
        borderColor = if (source != null && source.status == "CONNECTED" && !source.paused && source.lastErrorCode == null) {
            palette.primaryBorder.copy(alpha = .65f)
        } else {
            DesktopSurfaceTokens.SubCardBorder
        },
        cornerRadius = 12.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 卡片头部：图标 + 标题/当前绑定信息 + 状态徽标
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BindingPlatformBadge(
                    kind = PlatformBadgeKind.CANVAS,
                    background = palette.primarySoft,
                    tint = palette.primary,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Canvas", fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = palette.ink)
                        DesktopStatusBadge(
                            text = statusSpec.label,
                            backgroundColor = statusSpec.bg,
                            contentColor = statusSpec.fg,
                            borderColor = statusSpec.border,
                        )
                    }
                    Text(
                        text = when {
                            source == null -> "配置 Canvas 站点地址与个人访问令牌（Token）"
                            else -> source.config.canvasUrl ?: source.config.account
                        },
                        fontSize = 12.sp,
                        color = if (source != null) palette.ink.copy(alpha = .82f) else palette.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (source == null) {
                // 未绑定态：直接展示简洁的单账号绑定表单
                DesktopSubSurface(
                    modifier = Modifier.fillMaxWidth(),
                    backgroundColor = DesktopSurfaceTokens.SubCardBg,
                    cornerRadius = 10.dp,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(13.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        DesktopSoftInput(
                            label = "Canvas 网址",
                            value = url,
                            onValueChange = {
                                url = it.take(256)
                                model.clearTypeNotice(SourceType.CANVAS)
                            },
                            placeholder = "https://canvas.tongji.edu.cn",
                            enabled = !cardBusy && model.secureSources,
                            isError = url.isNotBlank() && !urlValid,
                            inputTag = "source-url",
                        )
                        if (url.isNotBlank() && !urlValid) {
                            Text(
                                text = "请输入完整的 HTTPS 站点地址，不含课程路径或查询参数。",
                                color = palette.liveAccent,
                                fontSize = 11.5.sp,
                            )
                        }
                        SecureTokenInput(
                            label = "个人访问令牌（Token）",
                            state = tokenState,
                            placeholder = "粘贴在 Canvas 个人设置中生成的访问令牌",
                            enabled = !cardBusy && model.secureSources,
                            inputTag = "canvas-pat",
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = if (!model.secureSources) "需连接 HTTPS 服务后才可保存令牌" else "绑定后即可在各工作区勾选需要同步的课程",
                                fontSize = 11.5.sp,
                                color = if (!model.secureSources) palette.liveAccent else palette.muted,
                                modifier = Modifier.weight(1f).padding(end = 10.dp),
                            )
                            DesktopPillButton(
                                text = if (ui.busy && ui.busyType == SourceType.CANVAS) "绑定中…" else "绑定 Canvas",
                                onClick = {
                                    val secret = tokenState.text.toString()
                                    tokenState = TextFieldState()
                                    model.bindCanvas(url, secret)
                                },
                                tone = DesktopPillTone.PRIMARY,
                                enabled = !cardBusy && model.secureSources && urlValid && tokenValid,
                                padding = PaddingValues(horizontal = 15.dp, vertical = 7.dp),
                                modifier = Modifier.testTag("canvas-bind-btn"),
                            )
                        }
                    }
                }
            } else {
                // 已绑定态：精简凭证信息 + 更新令牌/暂停/解绑操作
                val detailHint = when {
                    source.revoked -> "来源授权已撤销，请解除绑定后重新配置。"
                    source.paused -> "同步已暂停，恢复后将继续在工作区同步课程动态。"
                    source.lastErrorCode != null -> sourceMessage(source.lastErrorCode)
                    source.hasCredential == false -> "尚未配置有效令牌，请更新个人访问令牌。"
                    ui.courses != null -> "令牌有效 · 已读取 ${ui.courses.size} 门课程，可在工作区选择同步范围"
                    else -> "个人访问令牌已保存 · 可在工作区勾选需要同步的课程"
                }
                val isWarning = source.revoked || source.lastErrorCode != null || source.hasCredential == false
                Text(
                    text = detailHint,
                    fontSize = 12.sp,
                    color = if (isWarning) palette.liveAccent else palette.muted,
                    lineHeight = 18.sp,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!source.revoked && !source.hasOtherScope) {
                        DesktopPillButton(
                            text = if (editingToken) "收起" else "更新令牌",
                            onClick = {
                                editingToken = !editingToken
                                model.clearTypeNotice(SourceType.CANVAS)
                            },
                            tone = if (editingToken) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY,
                            enabled = !cardBusy && !source.running && !source.paused,
                            padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("canvas-edit-token-btn"),
                        )
                    }
                    if (!source.revoked) {
                        DesktopPillButton(
                            text = if (source.paused) "恢复同步" else "暂停",
                            onClick = { model.togglePause(source) },
                            tone = DesktopPillTone.SECONDARY,
                            enabled = !cardBusy && !source.running,
                            padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("canvas-pause-btn"),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    DesktopPillButton(
                        text = "解除绑定",
                        onClick = { confirmUnbind = true },
                        tone = DesktopPillTone.GHOST,
                        enabled = !cardBusy,
                        padding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("canvas-unbind-btn"),
                    )
                }

                // 原地展开的更新令牌区域
                AnimatedVisibility(
                    visible = editingToken && !source.revoked && !source.paused,
                    enter = fadeIn() + expandVertically(spring(dampingRatio = .86f, stiffness = 400f)),
                    exit = fadeOut() + shrinkVertically(spring(dampingRatio = .88f, stiffness = 420f)),
                ) {
                    DesktopSubSurface(
                        modifier = Modifier.fillMaxWidth(),
                        backgroundColor = DesktopSurfaceTokens.SubCardBg,
                        cornerRadius = 10.dp,
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(13.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            SecureTokenInput(
                                label = "新的个人访问令牌（Token）",
                                state = tokenState,
                                placeholder = "输入新令牌以替换当前凭据",
                                enabled = !cardBusy && model.secureSources,
                                inputTag = "canvas-pat",
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            ) {
                                Text(
                                    text = if (!model.secureSources) "需连接 HTTPS 服务" else "如需更换 Canvas 站点，请先解除当前绑定",
                                    fontSize = 11.5.sp,
                                    color = if (!model.secureSources) palette.liveAccent else palette.muted,
                                    modifier = Modifier.weight(1f),
                                )
                                DesktopPillButton(
                                    text = "取消",
                                    onClick = {
                                        editingToken = false
                                        tokenState = TextFieldState()
                                    },
                                    tone = DesktopPillTone.GHOST,
                                    enabled = !cardBusy,
                                    padding = PaddingValues(horizontal = 11.dp, vertical = 6.dp),
                                )
                                DesktopPillButton(
                                    text = if (ui.busy && ui.busyType == SourceType.CANVAS) "保存中…" else "保存令牌",
                                    onClick = {
                                        val secret = tokenState.text.toString()
                                        tokenState = TextFieldState()
                                        editingToken = false
                                        model.updateCanvasToken(source, secret)
                                    },
                                    tone = DesktopPillTone.PRIMARY,
                                    enabled = !cardBusy && model.secureSources && tokenValid,
                                    padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("canvas-save-token-btn"),
                                )
                            }
                        }
                    }
                }
            }

            typeNotice?.let { notice ->
                SourceInlineFeedback(text = notice.text, isError = notice.isError)
            }
        }
    }

    if (confirmUnbind && source != null) {
        UnbindConfirmDialog(
            title = "解除 Canvas 绑定？",
            subtitle = source.config.canvasUrl ?: source.config.account,
            description = "将删除已保存的访问令牌并停止同步 Canvas 课程动态。已创建的任务、事件和工作区资料会完整保留。",
            busy = cardBusy,
            onDismiss = { confirmUnbind = false },
            onConfirm = {
                confirmUnbind = false
                editingToken = false
                model.unbind(source)
            },
        )
    }
}

@Composable
private fun WeChatBindingCard(
    source: Source?,
    ui: SourceState,
    model: SourceViewModel,
    active: Boolean,
) {
    val palette = currentKaiXuPalette
    val chatView by model.chat.state.collectAsStateWithLifecycle()
    val cardBusy = ui.busy || ui.listing
    val typeNotice = ui.typeNotices[SourceType.WECHAT]
    var confirmUnbind by remember(source?.id) { mutableStateOf(false) }
    var checkedLocal by remember(source?.id) { mutableStateOf(false) }

    // 未绑定时自动提取当前本机登录的微信账号
    LaunchedEffect(active, source?.id, ui.listing) {
        if (active && !ui.listing && source == null) {
            model.chat.open(null)
        }
    }

    val statusSpec = when {
        source == null -> BindingStatusSpec("未绑定", DesktopSurfaceTokens.PillTrackBg, palette.muted, DesktopSurfaceTokens.SubCardBorder)
        source.revoked -> BindingStatusSpec("授权已撤销", palette.liveTint, palette.liveAccent, palette.liveAccent.copy(alpha = .24f))
        source.paused -> BindingStatusSpec("已暂停", palette.sharedTint, palette.sharedAccent, palette.sharedAccent.copy(alpha = .28f))
        source.lastErrorCode != null ->
            BindingStatusSpec("连接异常", palette.liveTint, palette.liveAccent, palette.liveAccent.copy(alpha = .24f))
        source.status == "CONNECTED" ->
            BindingStatusSpec("已连接", palette.sessionTint, palette.sessionAccent, palette.sessionAccent.copy(alpha = .26f))
        else -> BindingStatusSpec("待刷新", DesktopSurfaceTokens.PillTrackBg, palette.muted, DesktopSurfaceTokens.SubCardBorder)
    }

    DesktopSubSurface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = .86f, stiffness = 400f))
            .testTag("source-card-wechat"),
        backgroundColor = Color.White,
        borderColor = if (source != null && source.status == "CONNECTED" && !source.paused && source.lastErrorCode == null) {
            palette.sessionAccent.copy(alpha = .35f)
        } else {
            DesktopSurfaceTokens.SubCardBorder
        },
        cornerRadius = 12.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BindingPlatformBadge(
                    kind = PlatformBadgeKind.WECHAT,
                    background = palette.sessionTint,
                    tint = palette.sessionAccent,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("微信", fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = palette.ink)
                        DesktopStatusBadge(
                            text = statusSpec.label,
                            backgroundColor = statusSpec.bg,
                            contentColor = statusSpec.fg,
                            borderColor = statusSpec.border,
                        )
                    }
                    Text(
                        text = when {
                            source != null -> "当前账号  ${source.config.account}"
                            else -> "自动提取本机已授权的当前登录微信账号"
                        },
                        fontSize = 12.sp,
                        color = if (source != null) palette.ink.copy(alpha = .82f) else palette.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (source == null) {
                // 未绑定态：展示本机账号提取结果并支持一键绑定
                DesktopSubSurface(
                    modifier = Modifier.fillMaxWidth(),
                    backgroundColor = DesktopSurfaceTokens.SubCardBg,
                    cornerRadius = 10.dp,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(13.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val detected = chatView.account
                        when {
                            chatView.busy -> {
                                Text(
                                    text = "正在提取本机当前登录的微信账号…",
                                    fontSize = 12.5.sp,
                                    color = palette.muted,
                                )
                            }
                            detected != null && chatView.ready -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(Modifier.size(7.dp).background(palette.sessionAccent, CircleShape))
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(
                                            text = "检测到当前微信账号：$detected",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = palette.ink,
                                        )
                                        Text(
                                            text = "仅读取本机授权快照，绑定后可在工作区选择需要关注的群聊",
                                            fontSize = 11.5.sp,
                                            color = palette.muted,
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                ) {
                                    if (!model.secureSources) {
                                        Text(
                                            text = "需连接 HTTPS 服务后才可绑定",
                                            fontSize = 11.5.sp,
                                            color = palette.liveAccent,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    DesktopPillButton(
                                        text = "重新提取",
                                        onClick = { model.chat.open(null) },
                                        tone = DesktopPillTone.GHOST,
                                        enabled = !cardBusy && !chatView.busy,
                                        padding = PaddingValues(horizontal = 11.dp, vertical = 6.dp),
                                    )
                                    DesktopPillButton(
                                        text = if (ui.busy && ui.busyType == SourceType.WECHAT) "绑定中…" else "绑定微信",
                                        onClick = { model.bindWeChat(detected) },
                                        tone = DesktopPillTone.PRIMARY,
                                        enabled = !cardBusy && model.secureSources && !chatView.busy && chatView.groups != null,
                                        padding = PaddingValues(horizontal = 15.dp, vertical = 7.dp),
                                        modifier = Modifier.testTag("wechat-bind-btn"),
                                    )
                                }
                            }
                            else -> {
                                Text(
                                    text = chatView.notice ?: "未能读取本机微信账号，请确认本机桥接已就绪并完成授权导出。",
                                    fontSize = 12.sp,
                                    color = if (chatView.notice != null) palette.liveAccent else palette.muted,
                                    lineHeight = 18.sp,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    DesktopPillButton(
                                        text = "重新提取账号",
                                        onClick = { model.chat.open(null) },
                                        tone = DesktopPillTone.SECONDARY,
                                        enabled = !cardBusy && !chatView.busy,
                                        padding = PaddingValues(horizontal = 13.dp, vertical = 6.dp),
                                        modifier = Modifier.testTag("wechat-retry-btn"),
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                // 已绑定态：展示账号状态、检测切换、暂停/恢复、解除绑定
                val detected = chatView.account?.takeIf { checkedLocal && chatView.ready }
                val switchedAccount = detected?.takeIf { it != source.config.account }

                Text(
                    text = when {
                        source.revoked -> "来源授权已撤销，请解除绑定后重新连接。"
                        source.paused -> "同步已暂停，恢复后将继续在工作区同步微信群动态。"
                        source.lastErrorCode != null -> sourceMessage(source.lastErrorCode)
                        else -> "已绑定本机微信账号 · 可在各工作区选择需要关注的课程群与成员"
                    },
                    fontSize = 12.sp,
                    color = if (source.revoked || source.lastErrorCode != null) palette.liveAccent else palette.muted,
                    lineHeight = 18.sp,
                )

                // 检测当前本机登录账号的反馈提示（一致 / 已切换 / 检测失败）
                if (checkedLocal) {
                    when {
                        chatView.busy -> SourceInlineFeedback("正在核对本机当前登录的微信账号…", isError = false)
                        switchedAccount != null -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(palette.sharedTint)
                                    .border(1.dp, palette.sharedAccent.copy(alpha = .32f), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = "检测到本机当前登录账号为「$switchedAccount」，与已绑定账号不一致。",
                                    fontSize = 12.sp,
                                    color = palette.ink,
                                    modifier = Modifier.weight(1f),
                                )
                                DesktopPillButton(
                                    text = "切换绑定",
                                    onClick = {
                                        checkedLocal = false
                                        model.switchWeChat(source, switchedAccount)
                                    },
                                    tone = DesktopPillTone.PRIMARY,
                                    enabled = !cardBusy && model.secureSources && chatView.groups != null,
                                    padding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                                    modifier = Modifier.testTag("wechat-switch-btn"),
                                )
                            }
                        }
                        detected != null -> SourceInlineFeedback("本机当前登录账号（$detected）与绑定一致，连接正常。", isError = false)
                        chatView.notice != null -> SourceInlineFeedback(chatView.notice!!, isError = true)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!source.revoked && !source.paused) {
                        DesktopPillButton(
                            text = if (chatView.busy) "检测中…" else "检测当前账号",
                            onClick = {
                                checkedLocal = true
                                model.clearTypeNotice(SourceType.WECHAT)
                                model.chat.open(null)
                            },
                            tone = DesktopPillTone.SECONDARY,
                            enabled = !cardBusy && !chatView.busy && !source.running,
                            padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("wechat-check-btn"),
                        )
                    }
                    if (!source.revoked) {
                        DesktopPillButton(
                            text = if (source.paused) "恢复同步" else "暂停",
                            onClick = { model.togglePause(source) },
                            tone = DesktopPillTone.SECONDARY,
                            enabled = !cardBusy && !source.running,
                            padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("wechat-pause-btn"),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    DesktopPillButton(
                        text = "解除绑定",
                        onClick = { confirmUnbind = true },
                        tone = DesktopPillTone.GHOST,
                        enabled = !cardBusy,
                        padding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("wechat-unbind-btn"),
                    )
                }
            }

            typeNotice?.let { notice ->
                SourceInlineFeedback(text = notice.text, isError = notice.isError)
            }
        }
    }

    if (confirmUnbind && source != null) {
        UnbindConfirmDialog(
            title = "解除微信绑定？",
            subtitle = "微信 · ${source.config.account}",
            description = "将解除当前微信账号绑定并停止同步群聊动态。已导入的任务、事件和本地工作区资料会完整保留。",
            busy = cardBusy,
            onDismiss = { confirmUnbind = false },
            onConfirm = {
                confirmUnbind = false
                checkedLocal = false
                model.unbind(source)
            },
        )
    }
}

@Composable
private fun RetiredSourcesCleanupCard(
    sources: List<Source>,
    busy: Boolean,
    onDelete: (Source) -> Unit,
) {
    val palette = currentKaiXuPalette
    var confirming by remember { mutableStateOf<Source?>(null) }

    DesktopSubSurface(
        modifier = Modifier.fillMaxWidth().testTag("retired-sources-card"),
        backgroundColor = DesktopSurfaceTokens.SubCardBg,
        cornerRadius = 11.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("已下线来源", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = palette.muted)
            sources.forEach { retired ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = "${retired.config.name} · ${retired.config.type.label}",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.ink,
                        )
                        Text("该来源类型已下线，可安全删除旧连接。", fontSize = 11.5.sp, color = palette.muted)
                    }
                    DesktopPillButton(
                        text = "删除来源",
                        onClick = { confirming = retired },
                        tone = DesktopPillTone.GHOST,
                        enabled = !busy,
                        padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }

    confirming?.let { target ->
        UnbindConfirmDialog(
            title = "确认删除旧来源？",
            subtitle = "${target.config.name} · ${target.config.type.label}",
            description = "将删除此已下线来源的连接记录。已有任务和历史资料会保留。",
            busy = busy,
            confirmLabel = "确认删除",
            onDismiss = { confirming = null },
            onConfirm = {
                confirming = null
                onDelete(target)
            },
        )
    }
}

@Composable
private fun UnbindConfirmDialog(
    title: String,
    subtitle: String,
    description: String,
    busy: Boolean,
    confirmLabel: String = "确认解除",
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val palette = currentKaiXuPalette
    DesktopModalDialog(
        title = title,
        subtitle = subtitle,
        onDismissRequest = onDismiss,
        actions = {
            DesktopPillButton("取消", onDismiss, tone = DesktopPillTone.SECONDARY, enabled = !busy)
            DesktopPillButton(
                text = confirmLabel,
                onClick = onConfirm,
                tone = DesktopPillTone.DANGER,
                enabled = !busy,
                modifier = Modifier.testTag("source-unbind-confirm"),
            )
        },
    ) {
        Text(
            text = description,
            color = palette.ink,
            fontSize = 13.sp,
            lineHeight = 20.sp,
        )
    }
}

@Composable
private fun SecureTokenInput(
    label: String,
    state: TextFieldState,
    placeholder: String,
    enabled: Boolean,
    inputTag: String,
) {
    val palette = currentKaiXuPalette
    var focused by remember { mutableStateOf(false) }
    val borderColor by animateColorAsState(
        targetValue = if (focused && enabled) palette.primary else DesktopSurfaceTokens.SubCardBorder,
        animationSpec = DesktopSurfaceTokens.colorTween(150),
        label = "token-input-border",
    )
    val bgColor by animateColorAsState(
        targetValue = if (focused && enabled) Color.White else Color.White.copy(alpha = .92f),
        animationSpec = DesktopSurfaceTokens.colorTween(150),
        label = "token-input-bg",
    )
    val shape = RoundedCornerShape(10.dp)
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = label,
            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
            color = palette.muted,
            maxLines = 1,
        )
        key(state) {
            BasicSecureTextField(
                state = state,
                enabled = enabled,
                textObfuscationMode = TextObfuscationMode.Hidden,
                cursorBrush = SolidColor(palette.primary),
                textStyle = TextStyle(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (enabled) palette.ink else palette.muted,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 36.dp)
                    .clip(shape)
                    .background(bgColor)
                    .border(if (focused) 1.2.dp else 1.dp, borderColor, shape)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .onFocusChanged { focused = it.isFocused }
                    .testTag(inputTag),
                decorator = { field ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (state.text.isEmpty()) {
                            Text(
                                text = placeholder,
                                color = palette.subtle,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        field()
                    }
                },
            )
        }
    }
}

@Composable
private fun SourceInlineFeedback(text: String, isError: Boolean) {
    val palette = currentKaiXuPalette
    val bg = if (isError) palette.liveTint else palette.primarySoft.copy(alpha = .7f)
    val border = if (isError) palette.liveAccent.copy(alpha = .24f) else palette.primaryBorder.copy(alpha = .75f)
    val dot = if (isError) palette.liveAccent else palette.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(9.dp))
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(5.5.dp).background(dot, CircleShape))
        Text(
            text = text,
            fontSize = 12.sp,
            color = palette.ink,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f),
        )
    }
}

private data class BindingStatusSpec(
    val label: String,
    val bg: Color,
    val fg: Color,
    val border: Color,
)

private enum class PlatformBadgeKind { CANVAS, WECHAT }

@Composable
private fun BindingPlatformBadge(
    kind: PlatformBadgeKind,
    background: Color,
    tint: Color,
) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(18.dp)) {
            val w = size.width
            val h = size.height
            val stroke = Stroke(width = 1.65.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            when (kind) {
                PlatformBadgeKind.CANVAS -> {
                    // 简洁课程画布徽标：圆角书本/画框 + 中心点阵
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(w * .14f, h * .14f),
                        size = Size(w * .72f, h * .72f),
                        cornerRadius = CornerRadius(3.5.dp.toPx()),
                        style = stroke,
                    )
                    drawCircle(tint, radius = 1.4.dp.toPx(), center = Offset(w * .50f, h * .38f))
                    drawCircle(tint, radius = 1.4.dp.toPx(), center = Offset(w * .37f, h * .60f))
                    drawCircle(tint, radius = 1.4.dp.toPx(), center = Offset(w * .63f, h * .60f))
                }
                PlatformBadgeKind.WECHAT -> {
                    // 简洁双对话气泡徽标
                    drawOval(
                        color = tint,
                        topLeft = Offset(w * .10f, h * .16f),
                        size = Size(w * .56f, h * .46f),
                        style = stroke,
                    )
                    drawOval(
                        color = background,
                        topLeft = Offset(w * .38f, h * .42f),
                        size = Size(w * .52f, h * .42f),
                    )
                    drawOval(
                        color = tint,
                        topLeft = Offset(w * .38f, h * .42f),
                        size = Size(w * .52f, h * .42f),
                        style = stroke,
                    )
                }
            }
        }
    }
}
