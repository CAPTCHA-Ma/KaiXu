package com.kaixu.android.presentation.ui.workspaces

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaixu.android.data.Action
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
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = back) { Text(if (state.nested) "返回" else "本机") }
            Text("在线工作区", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (state.signedIn) {
                if (content != Content.Offline) TextButton(onClick = refresh) { Text("刷新") }
                TextButton(onClick = logout) { Text("退出") }
            }
        }
        HorizontalDivider()
        state.message?.let { Text(it, Modifier.padding(vertical = 6.dp)) }
        if (content != Content.Loading) state.focus?.let { FocusControls(it, send) }
        when (content) {
            is Content.Login -> SignInForm(content.message, login, register)
            Content.Loading -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("正在核实访问权限…", Modifier.padding(vertical = 24.dp))
            }
            Content.Offline -> Text("网络已断开，恢复连接后将重新读取。", Modifier.padding(vertical = 24.dp))
            Content.Failed -> {
                Text("暂时无法读取，请检查网络或稍后重试。", Modifier.padding(vertical = 24.dp))
                Button(onClick = refresh) { Text("重试") }
            }
            else -> LazyColumn(
                contentPadding = PaddingValues(vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (content) {
                    is Content.Devices -> {
                        item { Text("登录设备", style = MaterialTheme.typography.titleLarge) }
                        items(content.items, key = { it.id }) { device ->
                            Text(if (device.current) "当前设备" else "设备 …" + device.id.takeLast(6))
                            Text("最近登录 " + device.lastUsed)
                            ConfirmAction("撤销设备", "该设备的所有会话将退出。") { send(Action.Revoke(device)) }
                        }
                    }
                    is Content.Schedule -> {
                        item { Text("我的在线工作时段", style = MaterialTheme.typography.titleLarge) }
                        if (content.items.isEmpty()) item { Text("暂无工作时段") }
                        items(content.items, key = { it.id }) { SlotControls(it, send) }
                    }
                    is Content.Directory -> {
                        item {
                            Row {
                                TextButton(onClick = { send(Action.Schedule) }) { Text("在线日程") }
                                TextButton(onClick = { send(Action.Devices) }) { Text("设备") }
                                QuickInput("邀请令牌", "加入项目") { send(Action.Join(it)) }
                            }
                            Row {
                                QuickInput("项目名称", "新建项目") { send(Action.NewProject(it)) }
                                QuickInput("粘贴文字，保存为待确认候选", "快速录入") { send(Action.Paste(it)) }
                            }
                        }
                        item { Filters(state.filter, state.search, search, filter) }
                        items(content.page.items, key = { it.space.id }) { row ->
                            val space = row.space
                            OutlinedCard(onClick = { open(space.id) }, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Caption(space.label())
                                    Text(space.name, style = MaterialTheme.typography.titleLarge,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        item { PageActions(content.page, state.laterPage, "工作区", next, refresh) }
                    }
                    is Content.Details -> {
                        item { WorkspaceHeader(content.workspace, course) }
                        val space = content.workspace.space
                        if (space.status != WorkspaceStatus.ARCHIVED) item {
                            Row {
                                QuickInput("任务名称", "新增任务") { send(Action.Create(space.id, it)) }
                                if (space.visibility == "SHARED" && space.ownerUserId != state.user) {
                                    ConfirmAction("退出项目", "退出后将无法访问此项目。") { send(Action.Leave(space.id)) }
                                }
                            }
                        }
                        item { Text("任务", style = MaterialTheme.typography.titleMedium) }
                        items(content.page.items, key = { it.id }) { row ->
                            OutlinedCard(onClick = { task(row.id) }, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(row.title, style = MaterialTheme.typography.titleMedium)
                                    Caption(row.label())
                                    Text(row.deadline(), style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                        item { PageActions(content.page, state.laterPage, "任务", next, refresh) }
                    }
                    is Content.Task -> item {
                        val row = content.task
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Caption(content.workspace.space.label() + "  /  " + content.workspace.space.name)
                            Text(row.title, style = MaterialTheme.typography.headlineSmall)
                            Text(row.label())
                            Text(row.deadline())
                            row.description?.let { Text(it) }
                            Caption("服务器已确认 · v" + row.version)
                            if (content.workspace.space.status != WorkspaceStatus.ARCHIVED) {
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
    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(if (registering) "注册账号" else "登录账号", style = MaterialTheme.typography.headlineSmall)
        Text("在线修改会同步至账号。本机任务和草稿不会上传。")
        if (registering) OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(),
            label = { Text("显示名称") }, singleLine = true)
        OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), label = { Text("邮箱") },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
        OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("密码") },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            visualTransformation = PasswordVisualTransformation())
        if (message != null) Text(message, color = MaterialTheme.colorScheme.error)
        Button(onClick = { if (registering) register(email, password, name) else login(email, password) }, modifier = Modifier.fillMaxWidth(),
            enabled = email.isNotBlank() && password.isNotEmpty() && (!registering || name.isNotBlank())) {
            Text(if (registering) "注册并登录" else "登录并查看")
        }
        TextButton(onClick = { registering = !registering }) {
            Text(if (registering) "已有账号，返回登录" else "创建新账号")
        }
    }
}

@Composable
private fun Filters(filter: DirectoryFilter, search: String, edit: (String) -> Unit, change: (DirectoryFilter) -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(search, edit, Modifier.weight(1f),
                label = { Text("搜索工作区") }, singleLine = true)
            TextButton(onClick = { change(filter.copy(query = search)) }) { Text("搜索") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (kind in listOf(null, WorkspaceKind.PROJECT, WorkspaceKind.COURSE)) {
                FilterChip(selected = filter.kind == kind, onClick = { change(filter.copy(kind = kind)) },
                    label = { Text(kind?.label() ?: "全部") })
            }
            FilterChip(selected = filter.archived,
                onClick = { change(filter.copy(archived = !filter.archived)) }, label = { Text("归档") })
        }
        Caption(if (filter.archived) "已归档 · 只读" else "进行中 · 在线")
    }
}

@Composable
private fun PageActions(page: ReadPage<*>, later: Boolean, name: String, next: () -> Unit, refresh: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (page.items.isEmpty() && page.next == null && !later) Text("暂无可见的$name")
        if (later) TextButton(onClick = refresh) { Text("返回首页") }
        if (page.next != null) OutlinedButton(onClick = next) { Text("下一页") }
    }
}

@Composable
private fun WorkspaceHeader(row: ReadWorkspace, course: () -> Unit) {
    val space = row.space
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Caption(space.label())
        Text(space.name, style = MaterialTheme.typography.headlineSmall)
        space.description?.let { Text(it) }
        when (space.courseRelationState) {
            CourseRelationState.NONE -> Unit
            CourseRelationState.PRIVATE -> Text("私人课程")
            CourseRelationState.ACCESSIBLE -> OutlinedButton(onClick = course) {
                Text("查看课程 · " + row.courseName)
            }
        }
        Caption("服务器已确认 · v" + space.serverVersion)
        HorizontalDivider()
    }
}

@Composable
private fun Caption(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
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
