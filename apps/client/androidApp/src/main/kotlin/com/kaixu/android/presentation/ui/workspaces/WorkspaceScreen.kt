package com.kaixu.android.presentation.ui.workspaces

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.android.data.Action
import com.kaixu.android.presentation.components.AndroidHairlineDivider
import com.kaixu.android.presentation.components.AndroidPanelCard
import com.kaixu.android.presentation.components.AndroidPillButton
import com.kaixu.android.presentation.components.AndroidPillTone
import com.kaixu.android.presentation.components.AndroidSoftInput
import com.kaixu.android.presentation.components.AndroidStatusBadge
import com.kaixu.android.presentation.components.AndroidSubSurface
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
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AndroidPanelCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AndroidPillButton(
                    text = if (state.nested) "返回" else "本机",
                    onClick = back,
                    tone = AndroidPillTone.SECONDARY,
                    minHeight = 36.dp,
                )
                Text(
                    text = "在线工作区",
                    modifier = Modifier.weight(1f),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = AndroidKaiXuColors.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state.signedIn) {
                    if (content != Content.Offline) {
                        AndroidPillButton(
                            text = "刷新",
                            onClick = refresh,
                            tone = AndroidPillTone.SOFT,
                            minHeight = 36.dp,
                        )
                    }
                    AndroidPillButton(
                        text = "退出",
                        onClick = logout,
                        tone = AndroidPillTone.GHOST,
                        minHeight = 36.dp,
                    )
                }
            }
            state.message?.let { message ->
                AndroidSubSurface(
                    backgroundColor = AndroidKaiXuColors.PrimarySoft,
                    borderColor = AndroidKaiXuColors.PrimaryBorder,
                ) {
                    Text(message, fontSize = 13.sp, color = AndroidKaiXuColors.Primary)
                }
            }
        }

        if (content != Content.Loading) state.focus?.let { FocusControls(it, send) }

        when (content) {
            is Content.Login -> SignInForm(content.message, login, register)
            Content.Loading -> {
                AndroidPanelCard {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)),
                        color = AndroidKaiXuColors.Primary,
                        trackColor = AndroidKaiXuColors.PrimarySoft,
                    )
                    Text("正在核实访问权限…", fontSize = 14.sp, color = AndroidKaiXuColors.Muted)
                }
            }
            Content.Offline -> {
                AndroidPanelCard {
                    AndroidStatusBadge(
                        text = "离线状态",
                        backgroundColor = AndroidKaiXuColors.SharedTint,
                        contentColor = AndroidKaiXuColors.SharedAccent,
                    )
                    Text("网络已断开，恢复连接后将重新读取。", fontSize = 14.sp, color = AndroidKaiXuColors.Muted)
                }
            }
            Content.Failed -> {
                AndroidPanelCard {
                    Text("暂时无法读取，请检查网络或稍后重试。", fontSize = 14.sp, color = AndroidKaiXuColors.Muted)
                    AndroidPillButton(text = "重试", onClick = refresh, tone = AndroidPillTone.PRIMARY)
                }
            }
            else -> LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (content) {
                    is Content.Devices -> {
                        item {
                            Text(
                                text = "登录设备",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = AndroidKaiXuColors.Ink,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        }
                        items(content.items, key = { it.id }) { device ->
                            AndroidPanelCard {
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
                                            text = "当前",
                                            backgroundColor = AndroidKaiXuColors.SessionTint,
                                            contentColor = AndroidKaiXuColors.SessionAccent,
                                        )
                                    }
                                }
                                Text("最近登录 " + device.lastUsed, fontSize = 12.5.sp, color = AndroidKaiXuColors.Muted)
                                ConfirmAction("撤销设备", "该设备的所有会话将退出。") { send(Action.Revoke(device)) }
                            }
                        }
                    }
                    is Content.Schedule -> {
                        item {
                            Text(
                                text = "我的在线工作时段",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = AndroidKaiXuColors.Ink,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        }
                        if (content.items.isEmpty()) {
                            item {
                                AndroidPanelCard {
                                    Text("暂无工作时段", fontSize = 14.sp, color = AndroidKaiXuColors.Muted)
                                }
                            }
                        }
                        items(content.items, key = { it.id }) { SlotControls(it, send) }
                    }
                    is Content.Directory -> {
                        item {
                            AndroidPanelCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    AndroidPillButton(
                                        text = "在线日程",
                                        onClick = { send(Action.Schedule) },
                                        tone = AndroidPillTone.SOFT,
                                        minHeight = 36.dp,
                                    )
                                    AndroidPillButton(
                                        text = "设备",
                                        onClick = { send(Action.Devices) },
                                        tone = AndroidPillTone.SECONDARY,
                                        minHeight = 36.dp,
                                    )
                                    QuickInput("邀请令牌", "加入项目") { send(Action.Join(it)) }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    QuickInput("项目名称", "新建项目") { send(Action.NewProject(it)) }
                                    QuickInput("粘贴文字，保存为待确认候选", "快速录入") { send(Action.Paste(it)) }
                                }
                            }
                        }
                        item { Filters(state.filter, state.search, search, filter) }
                        items(content.page.items, key = { it.space.id }) { row ->
                            val space = row.space
                            AndroidPanelCard(onClick = { open(space.id) }) {
                                Caption(space.label())
                                Text(
                                    text = space.name,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AndroidKaiXuColors.Ink,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        item { PageActions(content.page, state.laterPage, "工作区", next, refresh) }
                    }
                    is Content.Details -> {
                        item { WorkspaceHeader(content.workspace, course) }
                        val space = content.workspace.space
                        if (space.status != WorkspaceStatus.ARCHIVED) {
                            item {
                                AndroidPanelCard {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        QuickInput("任务名称", "新增任务") { send(Action.Create(space.id, it)) }
                                        if (space.visibility == "SHARED" && space.ownerUserId != state.user) {
                                            ConfirmAction("退出项目", "退出后将无法访问此项目。") { send(Action.Leave(space.id)) }
                                        }
                                    }
                                }
                            }
                        }
                        item {
                            Text(
                                text = "任务",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = AndroidKaiXuColors.Ink,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                        }
                        items(content.page.items, key = { it.id }) { row ->
                            AndroidPanelCard(onClick = { task(row.id) }) {
                                Text(
                                    text = row.title,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AndroidKaiXuColors.Ink,
                                )
                                Caption(row.label())
                                Text(row.deadline(), fontSize = 12.5.sp, color = AndroidKaiXuColors.Muted)
                            }
                        }
                        item { PageActions(content.page, state.laterPage, "任务", next, refresh) }
                    }
                    is Content.Task -> item {
                        val row = content.task
                        AndroidPanelCard {
                            Caption(content.workspace.space.label() + "  /  " + content.workspace.space.name)
                            Text(
                                text = row.title,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = AndroidKaiXuColors.Ink,
                            )
                            Text(row.label(), fontSize = 13.5.sp, color = AndroidKaiXuColors.Ink)
                            Text(row.deadline(), fontSize = 13.sp, color = AndroidKaiXuColors.Muted)
                            row.description?.let {
                                AndroidSubSurface {
                                    Text(it, fontSize = 13.5.sp, color = AndroidKaiXuColors.Ink)
                                }
                            }
                            Caption("服务器已确认 · v" + row.version)
                            if (content.workspace.space.status != WorkspaceStatus.ARCHIVED) {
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
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AndroidPanelCard {
            Text(
                text = if (registering) "注册账号" else "登录账号",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = AndroidKaiXuColors.Ink,
            )
            Text(
                text = "在线修改会同步至账号。本机任务和草稿不会上传。",
                fontSize = 13.sp,
                color = AndroidKaiXuColors.Muted,
            )
            if (registering) {
                AndroidSoftInput(
                    label = "显示名称",
                    value = name,
                    onValueChange = { name = it },
                    placeholder = "输入显示名称",
                    singleLine = true,
                )
            }
            AndroidSoftInput(
                label = "邮箱",
                value = email,
                onValueChange = { email = it },
                placeholder = "name@example.com",
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            )
            AndroidSoftInput(
                label = "密码",
                value = password,
                onValueChange = { password = it },
                placeholder = "输入账号密码",
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation(),
            )
            if (message != null) {
                AndroidSubSurface(
                    backgroundColor = AndroidKaiXuColors.LiveTint,
                    borderColor = AndroidKaiXuColors.LiveAccent.copy(alpha = .28f),
                ) {
                    Text(message, fontSize = 13.sp, color = AndroidKaiXuColors.LiveAccent)
                }
            }
            AndroidPillButton(
                text = if (registering) "注册并登录" else "登录并查看",
                onClick = { if (registering) register(email, password, name) else login(email, password) },
                modifier = Modifier.fillMaxWidth(),
                tone = AndroidPillTone.PRIMARY,
                enabled = email.isNotBlank() && password.isNotEmpty() && (!registering || name.isNotBlank()),
                minHeight = 44.dp,
            )
            AndroidPillButton(
                text = if (registering) "已有账号，返回登录" else "创建新账号",
                onClick = { registering = !registering },
                modifier = Modifier.fillMaxWidth(),
                tone = AndroidPillTone.GHOST,
            )
        }
    }
}

@Composable
private fun Filters(filter: DirectoryFilter, search: String, edit: (String) -> Unit, change: (DirectoryFilter) -> Unit) {
    AndroidPanelCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AndroidSoftInput(
                label = "搜索工作区",
                value = search,
                onValueChange = edit,
                modifier = Modifier.weight(1f),
                placeholder = "输入课程或项目名称",
                singleLine = true,
            )
            AndroidPillButton(
                text = "搜索",
                onClick = { change(filter.copy(query = search)) },
                tone = AndroidPillTone.SOFT,
                minHeight = 46.dp,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (kind in listOf(null, WorkspaceKind.PROJECT, WorkspaceKind.COURSE)) {
                FilterPill(
                    label = kind?.label() ?: "全部",
                    selected = filter.kind == kind,
                    onClick = { change(filter.copy(kind = kind)) },
                )
            }
            FilterPill(
                label = "归档",
                selected = filter.archived,
                onClick = { change(filter.copy(archived = !filter.archived)) },
            )
        }
        Caption(if (filter.archived) "已归档 · 只读" else "进行中 · 在线")
    }
}

@Composable
private fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) AndroidKaiXuColors.Primary else AndroidKaiXuColors.SubCardBg)
            .border(1.dp, if (selected) AndroidKaiXuColors.Primary else AndroidKaiXuColors.SubCardBorder, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Color.White else AndroidKaiXuColors.Ink,
        )
    }
}

@Composable
private fun PageActions(page: ReadPage<*>, later: Boolean, name: String, next: () -> Unit, refresh: () -> Unit) {
    if (page.items.isEmpty() && page.next == null && !later) {
        AndroidPanelCard {
            Text("暂无可见的$name", fontSize = 13.5.sp, color = AndroidKaiXuColors.Muted)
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
            AndroidPillButton(text = "返回首页", onClick = refresh, tone = AndroidPillTone.SECONDARY)
        }
        if (page.next != null) {
            AndroidPillButton(text = "下一页", onClick = next, tone = AndroidPillTone.SOFT)
        }
    }
}

@Composable
private fun WorkspaceHeader(row: ReadWorkspace, course: () -> Unit) {
    val space = row.space
    AndroidPanelCard {
        Caption(space.label())
        Text(
            text = space.name,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = AndroidKaiXuColors.Ink,
        )
        space.description?.let {
            Text(it, fontSize = 13.5.sp, color = AndroidKaiXuColors.Muted)
        }
        when (space.courseRelationState) {
            CourseRelationState.NONE -> Unit
            CourseRelationState.PRIVATE -> Text("私人课程", fontSize = 13.sp, color = AndroidKaiXuColors.Muted)
            CourseRelationState.ACCESSIBLE -> AndroidPillButton(
                text = "查看课程 · " + row.courseName,
                onClick = course,
                tone = AndroidPillTone.SOFT,
            )
        }
        Caption("服务器已确认 · v" + space.serverVersion)
    }
}

@Composable
private fun Caption(text: String) {
    AndroidStatusBadge(
        text = text,
        backgroundColor = AndroidKaiXuColors.PrimarySoft,
        contentColor = AndroidKaiXuColors.Primary,
    )
}

private fun WorkspaceKind.label() = if (this == WorkspaceKind.PROJECT) "项目" else "课程"
private fun Workspace.label() = listOf(kind.label(), if (visibility == "SHARED") "共享" else "个人",
    if (status == WorkspaceStatus.ARCHIVED) "已归档" else "进行中").joinToString(" · ")

private fun ReadTask.label() = when (status) {
    TaskStatus.TODO -> "待办"
    TaskStatus.IN_PROGRESS -> "进行中"
    TaskStatus.COMPLETED -> "已完成"
} + " · " + when (priority) {
    TaskPriority.LOW -> "低优先级"
    TaskPriority.NORMAL -> "普通优先级"
    TaskPriority.HIGH -> "高优先级"
    TaskPriority.URGENT -> "紧急"
}

private fun ReadTask.deadline() = when {
    deadlineDate != null -> "截止日期  $deadlineDate"
    deadlineAt != null -> "截止时间  " + deadlineAt?.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)?.replace('T', ' ')
    else -> "无截止时间"
}
