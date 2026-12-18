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
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.components.*

@Composable
internal fun AccountPanel(host: DesktopAppContainer, accountSpace: Boolean) {
    val state by host.accountStatus.collectAsState()
    var show by remember { mutableStateOf(false) }
    val p = currentKaiXuPalette
    val space = host.state.collectAsState().value as? com.kaixu.desktop.app.DesktopSpace
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        val sync = space?.sources?.sync
        if (accountSpace && sync != null) {
            val revision by sync.changes.collectAsState()
            val refreshed by produceState<Long?>(null, sync, revision) { value = sync.lastRefresh() }
            Text("账号 " + space.context.accountId, fontSize = 13.sp, color = p.ink)
            Text("最近刷新 " + (refreshed?.let { java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it)) }
                ?: "尚未刷新"), fontSize = 13.sp, color = p.muted)
        } else Text("独立本地 · 当前数据仅保存在此设备", color = p.muted, fontSize = 13.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            DesktopPillButton(if (accountSpace) "重新登录或换号" else "登录账号", { show = true },
                tone = DesktopPillTone.PRIMARY, enabled = !state.signingIn)
            if (accountSpace) {
                SyncControls(host)
                if (sync != null) RecordPanel(sync, host)
                DesktopPillButton("退出账号", host::logout, tone = DesktopPillTone.GHOST)
            }
        }
        state.error?.let { Text(it, color = p.liveAccent) }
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
                    DesktopPillButton(if (register) "已有账号，去登录" else "注册新账号",
                        { register = !register }, enabled = !state.signingIn)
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
                DesktopPillButton(if (state.signingIn) "正在核对账号…" else if (register) "注册并登录" else "登录",
                    tone = DesktopPillTone.PRIMARY, onClick = {
                    host.login(email, password, name.takeIf { register })
                    password = ""
                }, enabled = !state.signingIn && email.isNotBlank() && password.isNotEmpty() &&
                    (!register || (password.codePointCount(0, password.length) in 8..128 &&
                        name.trim().let { it.codePointCount(0, it.length) } in 1..80 && validEmail)))
            },
            dismissButton = { DesktopPillButton("取消", { show = false }, enabled = !state.signingIn) },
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
        SyncResult.COMPLETION_CONFLICT -> "任务或时段已变化，完成操作未生效。请重新核对安排。"
        SyncResult.EVENT_CONFLICT -> "另一端已调整课次，本次修改未保存。请按最新课表重新编辑。"
        SyncResult.REVIEW -> "请在逐条保存状态中核对更改"
        SyncResult.REVOKED -> "已移除失去访问权限的工作区"
        else -> null
    }
    if (message != null) Text(message, style = MaterialTheme.typography.bodySmall)
    DesktopPillButton(if (message == null || state.syncing) "立即同步" else "重试同步", host::synchronize, enabled = !state.syncing)
}

@Composable
private fun RecordPanel(sync: com.kaixu.data.datasource.local.sync.AccountSync, host: DesktopAppContainer) {
    var show by remember { mutableStateOf(false) }
    DesktopPillButton("逐条查看保存状态", { show = true })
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
                        if (record.state.name == "FAILED") DesktopPillButton("重试", host::synchronize)
                    }
                }
            }
        },
        confirmButton = { DesktopPillButton("关闭", { show = false }) },
    )
}
