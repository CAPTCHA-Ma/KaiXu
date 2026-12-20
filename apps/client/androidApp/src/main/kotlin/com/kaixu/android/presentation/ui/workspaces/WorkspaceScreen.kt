package com.kaixu.android.presentation.ui.workspaces

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.android.data.Action
import com.kaixu.android.presentation.components.*
import com.kaixu.android.presentation.theme.AndroidKaiXuColors
import com.kaixu.android.presentation.viewmodel.Content
import com.kaixu.android.presentation.viewmodel.WorkspaceState
import com.kaixu.data.datasource.remote.*
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.workspaces.*
import java.time.format.DateTimeFormatter

@Composable
internal fun WorkspaceScreen(
    state: WorkspaceState,
    back: () -> Unit,
    login: (String, String) -> Unit,
    logout: () -> Unit,
    search: (String) -> Unit,
    filter: (DirectoryFilter) -> Unit,
    open: (String) -> Unit,
    course: () -> Unit,
    task: (String) -> Unit,
    next: () -> Unit,
    refresh: () -> Unit,
    register: (String, String, String) -> Unit,
    send: (Action) -> Unit,
) {
    val content = state.content
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AndroidKaiXuColors.CanvasBg)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 顶部工作区白板标题栏（与 Windows 端工作区目录及账号顶栏保持一致）
        AndroidPanelCard(contentPadding = PaddingValues(horizontal = 15.dp, vertical = 13.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.nested) {
                    AndroidPillButton(
                        text = "返回",
                        onClick = back,
                        tone = AndroidPillTone.SECONDARY,
                        minHeight = 34.dp,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        leading = {
                            AndroidVectorGlyph(
                                kind = AndroidGlyphKind.CHEVRON_LEFT,
                                color = AndroidKaiXuColors.Ink,
                                modifier = Modifier.size(13.dp),
                            )
                        },
                    )
                } else {
                    AndroidSectionIconBadge(
                        kind = AndroidGlyphKind.WORKSPACES,
                        background = AndroidKaiXuColors.PrimarySoft,
                        tint = AndroidKaiXuColors.Primary,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "在线工作区",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = AndroidKaiXuColors.Ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (state.signedIn) {
                            state.displayName?.let { "当前账号 · $it" } ?: "已登录云端协作空间"
                        } else {
                            "登录账号以访问课程与共享项目"
                        },
                        fontSize = 11.5.sp,
                        color = AndroidKaiXuColors.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (state.signedIn) {
                    if (content != Content.Offline) {
                        AndroidPillButton(
                            text = "同步",
                            onClick = refresh,
                            tone = AndroidPillTone.SOFT,
                            minHeight = 34.dp,
                            contentPadding = PaddingValues(horizontal = 13.dp, vertical = 6.dp),
                        )
                    }
                    AndroidPillButton(
                        text = "退出登录",
                        onClick = logout,
                        tone = AndroidPillTone.SECONDARY,
                        minHeight = 34.dp,
                        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 6.dp),
                    )
                }
            }
            state.message?.let { message ->
                AndroidSubSurface(
                    backgroundColor = AndroidKaiXuColors.PrimarySoft,
                    borderColor = AndroidKaiXuColors.PrimaryBorder,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(message, fontSize = 12.5.sp, color = AndroidKaiXuColors.Primary)
                }
            }
        }

        if (content != Content.Loading) {
            state.focus?.let { FocusControls(it, send) }
        }

        when (content) {
            is Content.Login -> SignInForm(content.message, login, register)
            Content.Loading -> {
                AndroidPanelCard {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)),
                        color = AndroidKaiXuColors.Primary,
                        trackColor = AndroidKaiXuColors.PrimarySoft,
                    )
                    Text("正在同步云端工作区…", fontSize = 13.5.sp, color = AndroidKaiXuColors.Muted)
                }
            }
            Content.Offline -> {
                AndroidPanelCard {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AndroidStatusBadge(
                            text = "离线状态",
                            backgroundColor = AndroidKaiXuColors.SharedTint,
                            contentColor = AndroidKaiXuColors.SharedAccent,
                        )
                        Text("网络连接恢复后将自动刷新", fontSize = 13.5.sp, color = AndroidKaiXuColors.Muted)
                    }
                }
            }
            Content.Failed -> {
                AndroidPanelCard {
                    Text("暂时无法连接工作区服务，请检查网络或稍后重试。", fontSize = 13.5.sp, color = AndroidKaiXuColors.Muted)
                    AndroidPillButton(text = "重试", onClick = refresh, tone = AndroidPillTone.PRIMARY)
                }
            }
            else -> LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (content) {
                    is Content.Devices -> {
                        item {
                            AndroidPanelCard(contentPadding = PaddingValues(14.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    AndroidSectionIconBadge(
                                        kind = AndroidGlyphKind.DEVICES,
                                        background = AndroidKaiXuColors.PrimarySoft,
                                        tint = AndroidKaiXuColors.Primary,
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text("登录设备", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = AndroidKaiXuColors.Ink)
                                        Text("管理当前账号在各终端的在线会话", fontSize = 12.sp, color = AndroidKaiXuColors.Muted)
                                    }
                                }
                            }
                        }
                        items(content.items, key = { it.id }) { device ->
                            AndroidPanelCard(contentPadding = PaddingValues(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = if (device.current) "当前设备" else "设备 …" + device.id.takeLast(6),
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = AndroidKaiXuColors.Ink,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (device.current) {
                                        AndroidStatusBadge(
                                            text = "本机在线",
                                            backgroundColor = AndroidKaiXuColors.SessionTint,
                                            contentColor = AndroidKaiXuColors.SessionAccent,
                                        )
                                    }
                                }
                                Text("最近活跃：" + device.lastUsed, fontSize = 12.sp, color = AndroidKaiXuColors.Muted)
                                ConfirmAction("撤销设备", "该设备的所有会话将立即退出。") { send(Action.Revoke(device)) }
                            }
                        }
                    }

                    is Content.Schedule -> {
                        item {
                            AndroidPanelCard(contentPadding = PaddingValues(14.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    AndroidSectionIconBadge(
                                        kind = AndroidGlyphKind.CLOCK,
                                        background = AndroidKaiXuColors.SessionTint,
                                        tint = AndroidKaiXuColors.SessionAccent,
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text("我的在线工作时段", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = AndroidKaiXuColors.Ink)
                                        Text("支持快捷微调云端个人时段", fontSize = 12.sp, color = AndroidKaiXuColors.Muted)
                                    }
                                }
                            }
                        }
                        if (content.items.isEmpty()) {
                            item {
                                AndroidPanelCard {
                                    Text("暂无已排期的在线工作时段", fontSize = 13.5.sp, color = AndroidKaiXuColors.Muted)
                                }
                            }
                        }
                        items(content.items, key = { it.id }) { SlotControls(it, send) }
                    }

                    is Content.Directory -> {
                        item {
                            FiltersAndActionsCard(
                                filter = state.filter,
                                search = state.search,
                                editSearch = search,
                                changeFilter = filter,
                                send = send,
                            )
                        }
                        items(content.page.items, key = { it.space.id }) { row ->
                            WorkspaceDirectoryCard(space = row.space, onClick = { open(row.space.id) })
                        }
                        item { PageActions(content.page, state.laterPage, "工作区", next, refresh) }
                    }

                    is Content.Details -> {
                        item {
                            WorkspaceHeader(
                                row = content.workspace,
                                currentUserId = state.user,
                                onOpenCourse = course,
                                send = send,
                            )
                        }
                        items(content.page.items, key = { it.id }) { row ->
                            WorkspaceTaskCard(task = row, onClick = { task(row.id) })
                        }
                        item { PageActions(content.page, state.laterPage, "任务", next, refresh) }
                    }

                    is Content.Task -> item {
                        val row = content.task
                        val ws = content.workspace.space
                        AndroidPanelCard {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                AndroidStatusBadge(
                                    text = ws.kind.label(),
                                    backgroundColor = if (ws.kind == WorkspaceKind.COURSE) AndroidKaiXuColors.FixedTint else AndroidKaiXuColors.PrimarySoft,
                                    contentColor = if (ws.kind == WorkspaceKind.COURSE) AndroidKaiXuColors.FixedAccent else AndroidKaiXuColors.Primary,
                                )
                                Text(
                                    text = ws.name,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = AndroidKaiXuColors.Muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = row.title,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold,
                                color = AndroidKaiXuColors.Ink,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                TaskStatusPill(row.status)
                                TaskPriorityPill(row.priority)
                            }
                            Text(row.deadline(), fontSize = 12.5.sp, color = AndroidKaiXuColors.Muted)
                            row.description?.takeIf { it.isNotBlank() }?.let { desc ->
                                AndroidSubSurface {
                                    Text(desc, fontSize = 13.5.sp, color = AndroidKaiXuColors.Ink, lineHeight = 20.sp)
                                }
                            }
                            if (ws.status != WorkspaceStatus.ARCHIVED) {
                                AndroidHairlineDivider()
                                TaskControls(row, state.focus, state.draft, send)
                            }
                        }
                    }

                    else -> Unit
                }
            }
        }
    }
}

/** 与 Windows 端 AccountLoginModal 视觉风格一致的登录/注册面板。 */
@Composable
private fun SignInForm(
    message: String?,
    login: (String, String) -> Unit,
    register: (String, String, String) -> Unit,
) {
    var registering by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val canSubmit = email.isNotBlank() && password.isNotEmpty() && (!registering || name.isNotBlank())

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AndroidPanelCard(contentPadding = PaddingValues(18.dp), verticalSpacing = 12.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = if (registering) "注册开序账号" else "登录开序账号",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = AndroidKaiXuColors.Ink,
                )
                Text(
                    text = "保持登录前后一致的轻量化体验；本机独立任务不会被自动覆盖。",
                    fontSize = 12.5.sp,
                    color = AndroidKaiXuColors.Muted,
                    lineHeight = 18.sp,
                )
            }

            AndroidSlidingSegmentedPill(
                options = listOf(
                    false to "登录账号",
                    true to "注册新账号",
                ),
                selected = registering,
                onSelect = { registering = it },
                modifier = Modifier.fillMaxWidth(),
                height = 36.dp,
            )

            if (registering) {
                AndroidSoftInput(
                    label = "昵称（1–80 字）",
                    value = name,
                    onValueChange = { name = it },
                    placeholder = "例如：陈楠",
                    singleLine = true,
                )
            }
            AndroidSoftInput(
                label = "邮箱",
                value = email,
                onValueChange = { email = it },
                placeholder = "name@example.org",
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            )
            AndroidSoftInput(
                label = if (registering) "密码（8–128 位）" else "密码",
                value = password,
                onValueChange = { password = it },
                placeholder = if (registering) "请设置至少 8 位密码" else "输入账号密码",
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (canSubmit) {
                            if (registering) register(email, password, name) else login(email, password)
                        }
                    },
                ),
                visualTransformation = PasswordVisualTransformation(),
            )
            if (message != null) {
                AndroidSubSurface(
                    backgroundColor = AndroidKaiXuColors.LiveTint,
                    borderColor = AndroidKaiXuColors.LiveAccent.copy(alpha = .28f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                ) {
                    Text(message, fontSize = 12.5.sp, color = AndroidKaiXuColors.LiveAccent)
                }
            }
            AndroidPillButton(
                text = if (registering) "注册并登录" else "登录",
                onClick = { if (registering) register(email, password, name) else login(email, password) },
                modifier = Modifier.fillMaxWidth(),
                tone = AndroidPillTone.PRIMARY,
                enabled = canSubmit,
                minHeight = 44.dp,
            )
        }
    }
}

@Composable
private fun FiltersAndActionsCard(
    filter: DirectoryFilter,
    search: String,
    editSearch: (String) -> Unit,
    changeFilter: (DirectoryFilter) -> Unit,
    send: (Action) -> Unit,
) {
    val searchTextStyle = TextStyle(
        fontSize = 13.5.sp,
        fontWeight = FontWeight.Medium,
        color = AndroidKaiXuColors.Ink,
    )
    AndroidPanelCard(contentPadding = PaddingValues(14.dp), verticalSpacing = 10.dp) {
        // 胶囊搜索框（对齐 Windows 端日程/工作区圆角胶囊搜索栏）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(AndroidKaiXuColors.SubCardBg)
                    .border(1.dp, AndroidKaiXuColors.SubCardBorder, RoundedCornerShape(999.dp))
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AndroidVectorGlyph(
                    kind = AndroidGlyphKind.SEARCH,
                    color = AndroidKaiXuColors.Subtle,
                    modifier = Modifier.size(14.dp),
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (search.isEmpty()) {
                        Text("搜索课程或项目…", style = searchTextStyle, color = AndroidKaiXuColors.Subtle)
                    }
                    BasicTextField(
                        value = search,
                        onValueChange = editSearch,
                        singleLine = true,
                        textStyle = searchTextStyle,
                        cursorBrush = SolidColor(AndroidKaiXuColors.Primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { changeFilter(filter.copy(query = search)) }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (search.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .clickable {
                                editSearch("")
                                changeFilter(filter.copy(query = ""))
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        AndroidVectorGlyph(
                            kind = AndroidGlyphKind.CLOSE,
                            color = AndroidKaiXuColors.Muted,
                            modifier = Modifier.size(10.dp),
                        )
                    }
                }
            }
            AndroidPillButton(
                text = "搜索",
                onClick = { changeFilter(filter.copy(query = search)) },
                tone = AndroidPillTone.SOFT,
                minHeight = 38.dp,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
            )
        }

        // 类型与归档筛选胶囊行
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (kind in listOf(null, WorkspaceKind.PROJECT, WorkspaceKind.COURSE)) {
                AndroidChoicePill(
                    label = kind?.label() ?: "全部",
                    selected = filter.kind == kind,
                    onClick = { changeFilter(filter.copy(kind = kind)) },
                )
            }
            AndroidChoicePill(
                label = "已归档",
                selected = filter.archived,
                onClick = { changeFilter(filter.copy(archived = !filter.archived)) },
            )
        }

        AndroidHairlineDivider()

        // 快捷操作行
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QuickInput("项目名称", "＋ 新建项目", tone = AndroidPillTone.PRIMARY) { send(Action.NewProject(it)) }
            QuickInput("邀请令牌", "加入项目") { send(Action.Join(it)) }
            QuickInput("粘贴文字，保存为待确认候选", "快速录入") { send(Action.Paste(it)) }
            AndroidPillButton(
                text = "在线时段",
                onClick = { send(Action.Schedule) },
                tone = AndroidPillTone.SECONDARY,
                minHeight = 34.dp,
                contentPadding = PaddingValues(horizontal = 13.dp, vertical = 6.dp),
            )
            AndroidPillButton(
                text = "登录设备",
                onClick = { send(Action.Devices) },
                tone = AndroidPillTone.SECONDARY,
                minHeight = 34.dp,
                contentPadding = PaddingValues(horizontal = 13.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun WorkspaceDirectoryCard(space: Workspace, onClick: () -> Unit) {
    val isCourse = space.kind == WorkspaceKind.COURSE
    val isShared = space.visibility == "SHARED"
    val badgeBg = when {
        isShared -> AndroidKaiXuColors.SharedTint
        isCourse -> AndroidKaiXuColors.FixedTint
        else -> AndroidKaiXuColors.PrimarySoft
    }
    val badgeFg = when {
        isShared -> AndroidKaiXuColors.SharedAccent
        isCourse -> AndroidKaiXuColors.FixedAccent
        else -> AndroidKaiXuColors.Primary
    }

    AndroidPanelCard(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 15.dp, vertical = 13.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AndroidSectionIconBadge(
                kind = if (isCourse) AndroidGlyphKind.CALENDAR else AndroidGlyphKind.WORKSPACES,
                background = badgeBg,
                tint = badgeFg,
                size = 38.dp,
                glyphSize = 17.dp,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = space.name,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = AndroidKaiXuColors.Ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AndroidStatusBadge(
                        text = space.kind.label(),
                        backgroundColor = badgeBg,
                        contentColor = badgeFg,
                    )
                    AndroidStatusBadge(
                        text = if (isShared) "共享协作" else "个人空间",
                        backgroundColor = AndroidKaiXuColors.PillTrack,
                        contentColor = AndroidKaiXuColors.Muted,
                    )
                    if (space.status == WorkspaceStatus.ARCHIVED) {
                        AndroidStatusBadge(
                            text = "已归档",
                            backgroundColor = AndroidKaiXuColors.PillTrack,
                            contentColor = AndroidKaiXuColors.Subtle,
                        )
                    }
                }
            }
            AndroidVectorGlyph(
                kind = AndroidGlyphKind.CHEVRON_RIGHT,
                color = AndroidKaiXuColors.Subtle,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun WorkspaceTaskCard(task: ReadTask, onClick: () -> Unit) {
    val completed = task.status == TaskStatus.COMPLETED
    val highPriority = (task.priority == TaskPriority.HIGH || task.priority == TaskPriority.URGENT) && !completed

    AndroidPanelCard(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 15.dp, vertical = 12.dp),
        verticalSpacing = 6.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (completed) AndroidKaiXuColors.Primary else Color.White)
                    .border(
                        width = 1.2.dp,
                        color = if (completed) AndroidKaiXuColors.Primary else AndroidKaiXuColors.PanelBorder,
                        shape = RoundedCornerShape(6.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (completed) {
                    AndroidVectorGlyph(
                        kind = AndroidGlyphKind.CHECK,
                        color = Color.White,
                        modifier = Modifier.size(11.dp),
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (highPriority) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(AndroidKaiXuColors.LiveAccent),
                        )
                    }
                    Text(
                        text = task.title,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (completed) AndroidKaiXuColors.Subtle else AndroidKaiXuColors.Ink,
                        textDecoration = if (completed) TextDecoration.LineThrough else TextDecoration.None,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TaskStatusPill(task.status)
                    TaskPriorityPill(task.priority)
                    Text(
                        text = task.deadline(),
                        fontSize = 11.5.sp,
                        color = AndroidKaiXuColors.Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            AndroidVectorGlyph(
                kind = AndroidGlyphKind.CHEVRON_RIGHT,
                color = AndroidKaiXuColors.Subtle,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
private fun TaskStatusPill(status: TaskStatus) {
    val (label, bg, fg) = when (status) {
        TaskStatus.TODO -> Triple("待办", AndroidKaiXuColors.PillTrack, AndroidKaiXuColors.Muted)
        TaskStatus.IN_PROGRESS -> Triple("进行中", AndroidKaiXuColors.PrimarySoft, AndroidKaiXuColors.Primary)
        TaskStatus.COMPLETED -> Triple("已完成", AndroidKaiXuColors.SessionTint, AndroidKaiXuColors.SessionAccent)
    }
    AndroidStatusBadge(text = label, backgroundColor = bg, contentColor = fg)
}

@Composable
private fun TaskPriorityPill(priority: TaskPriority) {
    val (label, bg, fg) = when (priority) {
        TaskPriority.LOW -> Triple("低", AndroidKaiXuColors.PillTrack, AndroidKaiXuColors.Muted)
        TaskPriority.NORMAL -> Triple("普通", AndroidKaiXuColors.PillTrack, AndroidKaiXuColors.Muted)
        TaskPriority.HIGH -> Triple("高优", AndroidKaiXuColors.SharedTint, AndroidKaiXuColors.SharedAccent)
        TaskPriority.URGENT -> Triple("紧急", AndroidKaiXuColors.LiveTint, AndroidKaiXuColors.LiveAccent)
    }
    AndroidStatusBadge(text = label, backgroundColor = bg, contentColor = fg)
}

@Composable
private fun PageActions(page: ReadPage<*>, later: Boolean, name: String, next: () -> Unit, refresh: () -> Unit) {
    if (page.items.isEmpty() && page.next == null && !later) {
        AndroidPanelCard {
            Text("当前筛选条件下暂无可见的$name", fontSize = 13.5.sp, color = AndroidKaiXuColors.Muted)
        }
        return
    }
    if (!later && page.next == null) return
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (later) {
            AndroidPillButton(text = "返回第一页", onClick = refresh, tone = AndroidPillTone.SECONDARY)
        }
        if (page.next != null) {
            AndroidPillButton(text = "下一页", onClick = next, tone = AndroidPillTone.SOFT)
        }
    }
}

@Composable
private fun WorkspaceHeader(
    row: ReadWorkspace,
    currentUserId: String?,
    onOpenCourse: () -> Unit,
    send: (Action) -> Unit,
) {
    val space = row.space
    AndroidPanelCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AndroidStatusBadge(
                text = space.label(),
                backgroundColor = AndroidKaiXuColors.PrimarySoft,
                contentColor = AndroidKaiXuColors.Primary,
            )
            AndroidStatusBadge(
                text = "v${space.serverVersion}",
                backgroundColor = AndroidKaiXuColors.PillTrack,
                contentColor = AndroidKaiXuColors.Muted,
            )
        }
        Text(
            text = space.name,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            color = AndroidKaiXuColors.Ink,
        )
        space.description?.takeIf { it.isNotBlank() }?.let {
            Text(it, fontSize = 13.sp, color = AndroidKaiXuColors.Muted, lineHeight = 19.sp)
        }
        when (space.courseRelationState) {
            CourseRelationState.NONE -> Unit
            CourseRelationState.PRIVATE -> Text("关联私人课程", fontSize = 12.5.sp, color = AndroidKaiXuColors.Muted)
            CourseRelationState.ACCESSIBLE -> AndroidPillButton(
                text = "查看关联课程 · " + row.courseName,
                onClick = onOpenCourse,
                tone = AndroidPillTone.SOFT,
                minHeight = 34.dp,
            )
        }
        if (space.status != WorkspaceStatus.ARCHIVED) {
            AndroidHairlineDivider()
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                QuickInput("任务名称", "＋ 新增任务", tone = AndroidPillTone.PRIMARY) { send(Action.Create(space.id, it)) }
                if (space.visibility == "SHARED" && space.ownerUserId != currentUserId) {
                    ConfirmAction("退出项目", "退出后将无法继续访问此共享项目。") { send(Action.Leave(space.id)) }
                }
            }
        }
    }
}

private fun WorkspaceKind.label() = if (this == WorkspaceKind.PROJECT) "项目" else "课程"

private fun Workspace.label() = listOf(
    kind.label(),
    if (visibility == "SHARED") "共享" else "个人",
    if (status == WorkspaceStatus.ARCHIVED) "已归档" else "进行中",
).joinToString(" · ")

private fun ReadTask.deadline() = when {
    deadlineDate != null -> "截止 $deadlineDate"
    deadlineAt != null -> "截止 " + deadlineAt?.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
    else -> "无截止"
}
