package com.kaixu.desktop.presentation.ui.sources

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.DesktopChromeColors
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.viewmodel.sources.CandidateFileModel
import com.kaixu.desktop.presentation.viewmodel.sources.RetrievalPhase
import com.kaixu.desktop.presentation.viewmodel.sources.RetrievalProgress
import com.kaixu.desktop.presentation.viewmodel.sources.SourceState
import com.kaixu.desktop.presentation.viewmodel.sources.SourceViewModel
import com.kaixu.desktop.presentation.viewmodel.sources.sourceMessage
import com.kaixu.desktop.sync.*
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EmbeddedSourceManagement(
    repository: SourceRepository?,
    active: Boolean = true,
) {
    if (repository == null) {
        DesktopSubSurface(Modifier.fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Note("登录账号后可连接 Canvas 课程或微信群，查看获取状态和候选记录。")
            }
        }
        return
    }
    val model = viewModel<SourceViewModel> { SourceViewModel(repository) }
    val ui by model.state.collectAsStateWithLifecycle()
    if (active) DisposableEffect(model) { onDispose { model.chat.close(); model.files.close() } }
    val colors = currentKaiXuPalette
    val enabled = !ui.busy && !ui.editing && !ui.listing
    val switchable = !ui.busy && !ui.listing && (!ui.editing || ui.selected?.config?.local == true && !ui.creating)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("source-management"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 顶部来源操作条 + 已连接来源横向胶囊列表
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DesktopPillButton(
                text = "＋  连接来源",
                onClick = { model.edit(true) },
                tone = DesktopPillTone.PRIMARY,
                enabled = enabled,
                padding = PaddingValues(horizontal = 13.dp, vertical = 7.dp),
            )
            DesktopPillButton(
                text = "刷新",
                onClick = { model.list() },
                tone = DesktopPillTone.SECONDARY,
                enabled = enabled,
                padding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
            )
            Spacer(Modifier.weight(1f))
            if (ui.sources.items.isNotEmpty()) {
                DesktopStatusBadge(
                    text = "${ui.sources.items.size} 个来源",
                    backgroundColor = colors.primarySoft,
                    contentColor = colors.primary,
                    borderColor = colors.primaryBorder,
                )
            }
        }

        ui.listError?.let { Note(it, warning = true) }

        if (ui.sources.items.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ui.sources.items.forEach { source ->
                    val selected = source.id == ui.selected?.id && !ui.creating
                    val shape = RoundedCornerShape(11.dp)
                    Row(
                        modifier = Modifier
                            .clip(shape)
                            .background(if (selected) colors.primarySoft else DesktopSurfaceTokens.SubCardBg)
                            .border(
                                width = if (selected) 1.2.dp else 1.dp,
                                color = if (selected) colors.primaryBorder else DesktopSurfaceTokens.SubCardBorder,
                                shape = shape,
                            )
                            .clickable(enabled = switchable) { model.closeEditor(); model.select(source) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = source.config.name,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) colors.primaryDeep else colors.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${source.config.type.label}  ·  ${source.label}",
                                fontSize = 11.sp,
                                color = if (selected) colors.primary else colors.muted,
                                maxLines = 1,
                            )
                        }
                        if (source.isTest) DemoLabel()
                    }
                }
                if (ui.sources.next != null) {
                    DesktopPillButton("加载更多来源", { model.list(true) }, enabled = enabled)
                }
            }
        }

        DesktopHairlineDivider()

        val selected = ui.selected
        when {
            ui.editing -> key(if (ui.creating) null else selected?.id) {
                SourceEditor(ui, model, repository.allowTest, embedded = true)
            }
            selected != null -> key(selected.id) {
                EmbeddedSourcePanel(ui, model, selected, repository.enabled(selected))
            }
            else -> DesktopSubSurface(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = when {
                            ui.listing -> "正在读取来源…"
                            ui.sources.items.isNotEmpty() -> "选择一个来源"
                            else -> "连接新的来源"
                        },
                        color = colors.ink,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Note(ui.notice ?: "连接 Canvas 或微信后，可在工作区中绑定来源。")
                }
            }
        }
    }
}

@Composable
internal fun SourceRoute(repository: SourceRepository?, active: Boolean = true, onBack: () -> Unit = {}, onLogin: () -> Unit) {
    if (repository == null) {
        Box(Modifier.fillMaxSize().background(DesktopChromeColors.Color0), contentAlignment = Alignment.Center) {
            DesktopPanelSurface(Modifier.widthIn(max = 460.dp).fillMaxWidth(.9f), fillMaxSize = false) {
                Column(
                    Modifier.fillMaxWidth().padding(32.dp),
                    Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
                    Alignment.CenterHorizontally,
                ) {
                    Heading("来源管理")
                    Note("登录后可连接课程或群组，查看获取状态和候选记录。")
                    DesktopPillButton("前往设置登录", onLogin, tone = DesktopPillTone.PRIMARY)
                }
            }
        }
        return
    }
    val model = viewModel<SourceViewModel> { SourceViewModel(repository) }
    val ui by model.state.collectAsStateWithLifecycle()
    // 切走时立即停止本机请求，不等导航退出动画结束。
    if (active) DisposableEffect(model) { onDispose { model.chat.close(); model.files.close() } }
    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(DesktopChromeColors.Color0)
            .testTag("source-management"),
        horizontalArrangement = Arrangement.spacedBy(DesktopSurfaceTokens.PanelGap),
    ) {
        DesktopPanelSurface(Modifier.width(264.dp).fillMaxHeight()) {
            Directory(ui, model, onBack)
        }
        DesktopPanelSurface(Modifier.weight(1f).fillMaxHeight()) {
            Box(Modifier.fillMaxSize().padding(22.dp)) {
                val selected = ui.selected
                when {
                    ui.editing -> key(if (ui.creating) null else selected?.id) { SourceEditor(ui, model, repository.allowTest) }
                    selected != null -> key(selected.id) {
                        SourcePanel(ui, model, selected, repository.enabled(selected))
                    }
                    else -> Column(Modifier.align(Alignment.Center), Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Heading(when {
                            ui.listing -> "正在读取来源…"
                            ui.sources.items.isNotEmpty() -> "选择一个来源"
                            else -> "连接新的来源"
                        })
                        Note(ui.notice ?: "连接 Canvas 或微信后，可在工作区中绑定来源。")
                    }
                }
            }
        }
    }
}

@Composable
internal fun Heading(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = currentKaiXuPalette.ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
}

@Composable
internal fun Note(text: String, warning: Boolean = false) {
    Text(text, color = if (warning) currentKaiXuPalette.liveAccent else currentKaiXuPalette.muted,
        fontSize = 13.sp, lineHeight = 20.sp)
}

@Composable
private fun DemoLabel() {
    val palette = currentKaiXuPalette
    Text("模拟数据", Modifier.background(palette.sharedTint, RoundedCornerShape(6.dp)).padding(7.dp, 3.dp),
        color = palette.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
}

private val Source.label: String get() = when {
    config.type.retired -> "已下线"
    revoked -> "已撤销"
    paused -> "已暂停"
    running -> "排队或获取中"
    status == "ERROR" || jobStatus == "FAILED" -> "获取失败"
    status == "CONNECTED" -> "已连接"
    else -> "状态待刷新"
}

@Composable
private fun Directory(ui: SourceState, model: SourceViewModel, onBack: () -> Unit) {
    val colors = currentKaiXuPalette
    val enabled = !ui.busy && !ui.editing && !ui.listing
    val switchable = !ui.busy && !ui.listing && (!ui.editing || ui.selected?.config?.local == true && !ui.creating)
    Column(Modifier.fillMaxSize().padding(16.dp, 18.dp), Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DesktopPillButton("← 返回", onBack, tone = DesktopPillTone.GHOST)
            Spacer(Modifier.weight(1f))
            DesktopPillButton("刷新", { model.list() }, tone = DesktopPillTone.GHOST, enabled = enabled)
        }
        Heading("来源管理")
        DesktopPillButton("＋  连接来源", { model.edit(true) }, Modifier.fillMaxWidth(), DesktopPillTone.PRIMARY,
            enabled = enabled, padding = PaddingValues(vertical = 8.dp))
        DesktopHairlineDivider()
        ui.listError?.let { Note(it, warning = true) }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(ui.sources.items, key = { it.id }) { source ->
                val selected = source.id == ui.selected?.id && !ui.creating
                val shape = RoundedCornerShape(12.dp)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(if (selected) colors.primarySoft else DesktopSurfaceTokens.SubCardBg)
                        .border(1.dp, if (selected) colors.primaryBorder else DesktopSurfaceTokens.SubCardBorder, shape)
                        .clickable(enabled = switchable) { model.closeEditor(); model.select(source) }
                        .padding(12.dp),
                    Arrangement.spacedBy(5.dp),
                ) {
                    Text(source.config.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        color = if (selected) colors.primaryDeep else colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Note("${source.config.type.label}  ·  ${source.label}")
                    if (source.isTest) DemoLabel()
                }
            }
            if (ui.sources.next != null) item {
                DesktopPillButton("加载更多来源", { model.list(true) }, enabled = enabled)
            }
        }
    }
}

private fun OffsetDateTime.display() = format(DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss xxx"))

@Composable
internal fun DeleteSourceButton(source: Source, model: SourceViewModel, enabled: Boolean) {
    var confirming by remember(source.id) { mutableStateOf(false) }
    DesktopPillButton("删除来源", { confirming = true }, tone = DesktopPillTone.DANGER, enabled = enabled)
    if (confirming) DesktopModalDialog(
        title = "确认删除来源？",
        subtitle = "${source.config.name}  ·  ${source.config.type.label}  ·  ${source.config.account}",
        onDismissRequest = { confirming = false },
        actions = {
            DesktopPillButton("取消", { confirming = false }, tone = DesktopPillTone.SECONDARY)
            DesktopPillButton("确认删除", {
                confirming = false
                model.delete(source)
            }, tone = DesktopPillTone.DANGER, enabled = enabled)
        },
    ) {
        Text(
            "将停止获取，删除连接和已保存的凭据。此操作无法撤销。已导入的候选和已有任务会保留。",
            color = currentKaiXuPalette.ink,
            fontSize = 13.sp,
            lineHeight = 20.sp,
        )
    }
}

@Composable
private fun RetrievalFeedback(progress: RetrievalProgress) {
    var seconds by remember(progress) { mutableStateOf(progress.seconds) }
    LaunchedEffect(progress) {
        while (progress.active) {
            delay(500)
            seconds = progress.seconds
        }
    }
    val label = if (progress.observed) "本次查看已用时" else "已用时"
    val elapsed = if (seconds == 0L) "不足 1 秒" else "$seconds 秒"
    Note("${progress.phase.label}  ·  $label $elapsed", warning = progress.phase == RetrievalPhase.FAILED)
    if (progress.active) {
        LinearProgressIndicator(Modifier.fillMaxWidth(), color = currentKaiXuPalette.primaryDeep,
            trackColor = currentKaiXuPalette.primarySoft)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmbeddedSourcePanel(ui: SourceState, model: SourceViewModel, source: Source, enabled: Boolean) {
    val canAct = !ui.busy && !ui.listing
    val submitting = ui.progress?.phase == RetrievalPhase.SUBMITTING
    val config = source.config
    val rangeLabel = when {
        config.demo -> "测试场景"
        config.type == SourceType.CANVAS -> "课程"
        config.type == SourceType.TIMETABLE -> "课表"
        else -> "群组"
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(config.name, Modifier.weight(1f), color = currentKaiXuPalette.ink, fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
            if (source.isTest) DemoLabel()
            if (!config.type.retired) DesktopPillButton(
                text = if (config.local) "群成员与文件" else "修改配置",
                onClick = { model.edit(false) },
                tone = DesktopPillTone.SECONDARY,
                enabled = canAct && enabled && !source.hasOtherScope && config.type != SourceType.TIMETABLE &&
                    !(config.local && (source.running || source.paused)),
            )
        }
        DesktopSubSurface(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), Arrangement.spacedBy(7.dp)) {
                Text("${config.type.label}   /   ${source.label}", color = currentKaiXuPalette.primaryDeep,
                    fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Note(config.canvasUrl?.let { "网址  $it" } ?: "账号  ${config.account}")
                Note("$rangeLabel  ${config.range.joinToString("、").ifEmpty { "未指定" }}")
                Note("上次成功  ${source.lastSuccessAt?.display() ?: "暂无记录"}")
                if (config.type.retired) {
                    Note("QQ 来源已下线，仅可查看历史记录。")
                    ui.notice?.let { Note(it, true) }
                    DeleteSourceButton(source, model, canAct)
                    return@Column
                }
                ui.progress?.let { RetrievalFeedback(it) }
                source.warnings.forEach { Note(it) }
                if (config.local) Note("已选 ${config.memberIds.size} 位成员 · 近 ${config.days} 天 · 本机预览，确认后导入")
                if (!source.isTest && config.type == SourceType.CANVAS) {
                    if (source.hasCredential == false) Note("请在修改配置中保存个人访问令牌。")
                    if (config.range.isEmpty()) Note("请在修改配置中获取课程列表并选择关注的课程。")
                }
                when {
                    source.revoked -> Note("来源授权已撤销，历史候选仍可查看。")
                    !enabled -> Note("测试来源未启用，仅可查看历史记录。")
                    source.paused -> Note("暂停期间无法获取。恢复后请手动获取。")
                    !submitting && source.lastErrorCode != null -> Note(sourceMessage(source.lastErrorCode), true)
                }
                if (source.hasOtherScope) Note("包含额外范围，请联系管理员修改配置。")
                ui.notice?.takeUnless { it == sourceMessage(source.lastErrorCode) && source.lastErrorCode != null }
                    ?.let { Note(it, true) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!config.local) {
                        val label = when {
                            submitting -> "等待接受…"
                            source.running -> if (ui.progress?.active == false) "待确认" else "获取中…"
                            source.lastErrorCode != null || ui.progress?.phase == RetrievalPhase.FAILED -> "重试"
                            else -> "获取"
                        }
                        DesktopPillButton(label, { model.act(source, SourceAction.RETRIEVE) },
                            tone = DesktopPillTone.PRIMARY, enabled = canAct && enabled && source.canRetrieve)
                    }
                    if (source.running) {
                        DesktopPillButton("取消获取", { model.act(source, SourceAction.CANCEL) },
                            tone = DesktopPillTone.DANGER, enabled = canAct && enabled && source.jobId != null)
                    }
                    DesktopPillButton(if (source.paused) "恢复" else "暂停", {
                        model.act(source, if (source.paused) SourceAction.RESUME else SourceAction.PAUSE)
                    }, tone = DesktopPillTone.SECONDARY, enabled = canAct && enabled)
                    DesktopPillButton("刷新状态", model::refresh, tone = DesktopPillTone.GHOST, enabled = canAct)
                    DeleteSourceButton(source, model, canAct)
                }
            }
        }
        val previewEnabled = !ui.previewLoading && !ui.busy
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("候选预览", Modifier.weight(1f), color = currentKaiXuPalette.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                DesktopPillButton("刷新候选", { model.preview() }, tone = DesktopPillTone.GHOST, enabled = previewEnabled)
            }
            if (ui.selected?.config?.type?.retired != true && ui.candidates.items.none { it.retired }) {
                Note("仅供核对，确认与入库请在收件箱中完成。")
            }
            when {
                ui.previewLoading -> Note("正在读取…")
                ui.previewError != null -> Note(ui.previewError, true)
                ui.candidates.items.isEmpty() -> Note("此来源暂无候选。")
                else -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ui.candidates.items.forEach { candidate ->
                        key(candidate.id) {
                            CandidateRow(candidate, ui, model.files) { model.detail(candidate) }
                        }
                    }
                    if (ui.candidates.next != null) {
                        DesktopPillButton("加载更多候选", { model.preview(true) }, tone = DesktopPillTone.SECONDARY, enabled = previewEnabled)
                    }
                }
            }
        }
    }
}

@Composable
private fun SourcePanel(ui: SourceState, model: SourceViewModel, source: Source, enabled: Boolean) {
    val canAct = !ui.busy && !ui.listing
    val submitting = ui.progress?.phase == RetrievalPhase.SUBMITTING
    val config = source.config
    val rangeLabel = when {
        config.demo -> "测试场景"
        config.type == SourceType.CANVAS -> "课程"
        config.type == SourceType.TIMETABLE -> "课表"
        else -> "群组"
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Heading(config.name, Modifier.weight(1f))
                if (source.isTest) DemoLabel()
                if (!config.type.retired) DesktopPillButton(if (config.local) "群成员与文件" else "修改配置", { model.edit(false) },
                    enabled = canAct && enabled && !source.hasOtherScope && config.type != SourceType.TIMETABLE &&
                        !(config.local && (source.running || source.paused)))
            }
        }
        item {
            DesktopSubSurface(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), Arrangement.spacedBy(7.dp)) {
                    Text("${config.type.label}   /   ${source.label}", color = currentKaiXuPalette.primaryDeep,
                        fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Note(config.canvasUrl?.let { "网址  $it" } ?: "账号  ${config.account}")
                    Note("$rangeLabel  ${config.range.joinToString("、").ifEmpty { "未指定" }}")
                    Note("上次成功  ${source.lastSuccessAt?.display() ?: "暂无记录"}")
                    if (config.type.retired) {
                        Note("QQ 来源已下线，仅可查看历史记录。")
                        ui.notice?.let { Note(it, true) }
                        DeleteSourceButton(source, model, canAct)
                        return@Column
                    }
                    ui.progress?.let { RetrievalFeedback(it) }
                    source.warnings.forEach { Note(it) }
                    if (config.local) Note("已选 ${config.memberIds.size} 位成员 · 近 ${config.days} 天 · 本机预览，确认后导入")
                    if (!source.isTest && config.type == SourceType.CANVAS) {
                        if (source.hasCredential == false) Note("请在修改配置中保存个人访问令牌。")
                        if (config.range.isEmpty()) Note("请在修改配置中获取课程列表并选择关注的课程。")
                    }
                    when {
                        source.revoked -> Note("来源授权已撤销，历史候选仍可查看。")
                        !enabled -> Note("测试来源未启用，仅可查看历史记录。")
                        source.paused -> Note("暂停期间无法获取。恢复后请手动获取。")
                        !submitting && source.lastErrorCode != null -> Note(sourceMessage(source.lastErrorCode), true)
                    }
                    if (source.hasOtherScope) Note("包含额外范围，请联系管理员修改配置。")
                    ui.notice?.takeUnless { it == sourceMessage(source.lastErrorCode) && source.lastErrorCode != null }
                        ?.let { Note(it, true) }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!config.local) {
                            val label = when {
                                submitting -> "等待接受…"
                                source.running -> if (ui.progress?.active == false) "待确认" else "获取中…"
                                source.lastErrorCode != null || ui.progress?.phase == RetrievalPhase.FAILED -> "重试"
                                else -> "获取"
                            }
                            DesktopPillButton(label, { model.act(source, SourceAction.RETRIEVE) },
                                tone = DesktopPillTone.PRIMARY, enabled = canAct && enabled && source.canRetrieve)
                        }
                        if (source.running) {
                            DesktopPillButton("取消获取", { model.act(source, SourceAction.CANCEL) },
                                tone = DesktopPillTone.DANGER, enabled = canAct && enabled && source.jobId != null)
                        }
                        DesktopPillButton(if (source.paused) "恢复" else "暂停", {
                            model.act(source, if (source.paused) SourceAction.RESUME else SourceAction.PAUSE)
                        }, enabled = canAct && enabled)
                        DesktopPillButton("刷新状态", model::refresh, tone = DesktopPillTone.GHOST, enabled = canAct)
                        DeleteSourceButton(source, model, canAct)
                    }
                }
            }
        }
        candidatePreview(ui, model)
    }
}

private fun LazyListScope.candidatePreview(ui: SourceState, model: SourceViewModel) {
    val enabled = !ui.previewLoading && !ui.busy
    item {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Heading("候选预览", Modifier.weight(1f))
            DesktopPillButton("刷新候选", { model.preview() }, tone = DesktopPillTone.GHOST, enabled = enabled)
        }
        if (ui.selected?.config?.type?.retired != true && ui.candidates.items.none { it.retired }) {
            Note("仅供核对，确认与入库请在收件箱中完成。")
        }
        if (ui.previewLoading) Note("正在读取…")
        else if (ui.previewError != null) Note(ui.previewError, true)
        else if (ui.candidates.items.isEmpty()) Note("此来源暂无候选。")
    }
    items(ui.candidates.items, key = { it.id }) { candidate ->
        CandidateRow(candidate, ui, model.files) { model.detail(candidate) }
    }
    if (ui.candidates.next != null) item {
        DesktopPillButton("加载更多候选", { model.preview(true) }, enabled = enabled)
    }
}

private val candidateLabels = mapOf(
    "NEW" to "新增", "SUSPECTED_DUPLICATE" to "疑似重复", "FIELD_CHANGE" to "字段变更",
    "PENDING" to "待确认", "NEEDS_REVIEW" to "待复核", "ACCEPTED" to "已接受",
    "IGNORED" to "已忽略", "SUPERSEDED" to "已被新版替代",
)

@Composable
private fun CandidateRow(item: Candidate, ui: SourceState, files: CandidateFileModel, onRead: () -> Unit) {
    val detail = ui.detail?.takeIf { it.id == item.id }
    val row = detail ?: item
    val colors = currentKaiXuPalette
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(7.dp)) {
        DesktopHairlineDivider()
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(row.title, Modifier.weight(1f), color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            if (row.sourceId == null) Note("来源已删除")
            if (row.isTest) DemoLabel()
            DesktopPillButton(if (row.senderId == null) "查看原文" else "查看详情", onRead, tone = DesktopPillTone.SOFT)
        }
        if (row.retired) Note("QQ 来源已下线，历史候选仅供查看。")
        Note("${candidateLabels[row.type] ?: "候选"}  ·  ${candidateLabels[row.status] ?: "待核对"}  ·  来源版本 ${row.sourceVersion ?: "未知"}  ·  候选版本 ${row.version}")
        row.senderId?.let { Note("发送者  ${row.senderName.orEmpty()} · $it · 群 ${row.groupId.orEmpty()}") }
        Note(when {
            row.occurredAt != null -> "发生时刻  ${row.occurredAt.display()}"
            row.occurredDate != null -> "发生日期  ${row.occurredDate}（仅日期）"
            else -> "发生时间待核实"
        })
        if (detail != null) {
            DesktopSubSurface(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), Arrangement.spacedBy(6.dp)) {
                    val original = remember(detail.sourceType, detail.text, detail.title) {
                        if (detail.retired || detail.sourceType == "WECHAT") {
                            chatOriginal(detail.text, detail.title)
                        } else candidateText(detail.text)
                    }
                    Text(original, Modifier.testTag("candidate-original"), color = colors.ink,
                        fontSize = 14.sp, lineHeight = 20.sp)
                    CandidateAttachments(detail, files, ui)
                    detail.recordId?.let { Note("原始记录  $it") }
                    detail.recordKey?.let { Note("来源键  $it") }
                }
            }
        }
    }
}
