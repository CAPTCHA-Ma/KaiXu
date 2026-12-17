package com.kaixu.desktop.presentation.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.kaixu.data.datasource.local.sync.SyncResult
import com.kaixu.desktop.app.DesktopAppContainer

@Composable
internal fun AccountPanel(host: DesktopAppContainer, accountSpace: Boolean) {
    val state by host.accountStatus.collectAsState()
    var show by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (accountSpace) "账号空间" else "独立本地", style = MaterialTheme.typography.titleMedium)
            if (accountSpace) {
                SyncControls(host)
                TextButton(onClick = host::logout) { Text("退出账号") }
            }
            Button(onClick = { show = true }, enabled = !state.signingIn) {
                Text(if (accountSpace) "重新登录或换号" else "登录账号")
            }
        }
        if (accountSpace) {
            val space = host.state.collectAsState().value as? com.kaixu.desktop.app.DesktopSpace
            space?.sources?.sync?.let { sync ->
                val revision by sync.changes.collectAsState()
                val refreshed by produceState<Long?>(null, sync, revision) { value = sync.lastRefresh() }
                Text("账号 " + space.context.accountId + " · 最近刷新 " +
                    (refreshed?.let { java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it)) } ?: "尚未刷新"))
                RecordPanel(sync, host)
            }
            Text("任务预估、工作区事件与资料会同步给有权成员。个人时段仅本人可见。")
            Text("固定事件的重复规则、单次改期和取消、提醒提前量会同步。提醒在应用运行时显示。本机文件、专注历史与时段锁定状态不上传。")
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text("登录后打开独立的账号数据库。退出后，本机将保留该账号尚未同步的更改。")
    }
    if (show) {
        var email by remember { mutableStateOf("") }
        var register by remember { mutableStateOf(false) }
        var name by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        val validEmail = email.trim().length <= 254 && email.trim().matches(Regex("""[^@\s]+@[^@\s]+\.[^@\s]+"""))
        AlertDialog(
            onDismissRequest = { if (!state.signingIn) show = false },
            title = { Text(if (register) "注册开序" else "登录开序") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = { register = !register }, enabled = !state.signingIn) {
                        Text(if (register) "已有账号，去登录" else "注册新账号")
                    }
                    if (register) OutlinedTextField(name, { name = it }, label = { Text("显示名（1–80 字）") },
                        singleLine = true, enabled = !state.signingIn, modifier = Modifier.testTag("account-name"))
                    OutlinedTextField(email, { email = it }, label = { Text("邮箱") }, singleLine = true,
                        enabled = !state.signingIn, modifier = Modifier.testTag("account-email"))
                    if (register && email.isNotBlank() && !validEmail) {
                        Text("请输入完整邮箱，例如 name@example.org", color = MaterialTheme.colorScheme.error)
                    }
                    OutlinedTextField(password, { password = it }, label = { Text(if (register) "密码（8–128 位）" else "密码") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), enabled = !state.signingIn,
                        modifier = Modifier.testTag("account-password"))
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    host.login(email, password, name.takeIf { register })
                    password = ""
                }, enabled = !state.signingIn && email.isNotBlank() && password.isNotEmpty() &&
                    (!register || (password.codePointCount(0, password.length) in 8..128 &&
                        name.trim().let { it.codePointCount(0, it.length) } in 1..80 && validEmail))) {
                    Text(if (state.signingIn) "正在核对账号…" else if (register) "注册并登录" else "登录")
                }
            },
            dismissButton = { TextButton(onClick = { show = false }, enabled = !state.signingIn) { Text("取消") } },
        )
    }
}

@Composable
internal fun SyncControls(host: DesktopAppContainer) {
    val state by host.accountStatus.collectAsState()
    val message = if (state.syncing) "同步中…" else when (state.result) {
        SyncResult.NEED_LOGIN -> "请在设置中重新登录，已保留本地更改"
        SyncResult.UNAVAILABLE -> "连接中断，已保留本地更改"
        SyncResult.FORBIDDEN -> "权限不足，已保留本地更改"
        SyncResult.EVENT_CONFLICT -> "另一端已调整课次，本次修改未保存。请按最新课表重新编辑。"
        SyncResult.REVIEW -> "请在逐条保存状态中核对更改"
        SyncResult.REVOKED -> "已移除失去访问权限的工作区"
        else -> null
    }
    if (message != null) Text(message, style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = host::synchronize, enabled = !state.syncing) {
        Text(if (message == null || state.syncing) "立即同步" else "重试同步")
    }
}

@Composable
private fun RecordPanel(sync: com.kaixu.data.datasource.local.sync.AccountSync, host: DesktopAppContainer) {
    var show by remember { mutableStateOf(false) }
    TextButton(onClick = { show = true }) { Text("逐条查看保存状态") }
    if (!show) return
    val revision by sync.changes.collectAsState()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    val reviews by produceState(emptyList<com.kaixu.data.datasource.local.sync.Comparison>(), sync, revision) {
        value = sync.comparisons()
    }
    val records by produceState(emptyList<com.kaixu.data.datasource.local.sync.AccountSync.Record>(), sync, revision) {
        value = sync.records()
    }
    AlertDialog(
        onDismissRequest = { show = false },
        title = { Text("本机与账号同步") },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 420.dp)) {
                error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                items(reviews.size) { index ->
                    val review = reviews[index]
                    Text("本机输入 · " + review.localText)
                    Text("服务器 " + (review.version?.let { "v$it" } ?: "") + " · " + review.serverText)
                    Row {
                        for (retry in listOf(false, true)) {
                            if (retry && !review.canRetry) continue
                            TextButton(onClick = {
                                scope.launch {
                                    try {
                                        sync.resolve(review, retry)
                                        error = null
                                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        error = "无法处理，请刷新并重新核对版本与权限。"
                                        host.synchronize()
                                    }
                                }
                            }) { Text(if (retry) "基于此版本重提" else "放弃本机修改") }
                        }
                    }
                    HorizontalDivider()
                }
                items(records.size) { index ->
                    val record = records[index]
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(record.kind + " · " + record.title, Modifier.weight(1f), maxLines = 2)
                        com.kaixu.desktop.presentation.ui.workspaces.WorkspaceSyncBadge(record.id, record.state)
                        if (record.state.name == "FAILED") TextButton(onClick = host::synchronize) { Text("重试") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { show = false }) { Text("关闭") } },
    )
}
