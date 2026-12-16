package com.kaixu.desktop.presentation.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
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
            Text("任务预估、工作区事件与资料会同步给有权成员。个人时段仅本人可见。")
            Text("固定事件的重复规则、单次改期和取消、提醒提前量会同步。提醒在应用运行时显示。本机文件、专注历史与时段锁定状态不上传。")
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text("登录后打开独立的账号数据库。退出后，本机将保留该账号尚未同步的更改。")
    }
    if (show) {
        var email by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { if (!state.signingIn) show = false },
            title = { Text("登录开序") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(email, { email = it }, label = { Text("邮箱") }, singleLine = true,
                        enabled = !state.signingIn, modifier = Modifier.testTag("account-email"))
                    OutlinedTextField(password, { password = it }, label = { Text("密码") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), enabled = !state.signingIn,
                        modifier = Modifier.testTag("account-password"))
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    host.login(email, password)
                    password = ""
                }, enabled = !state.signingIn && email.isNotBlank() && password.isNotEmpty()) {
                    Text(if (state.signingIn) "正在核对账号…" else "登录")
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
        SyncResult.REVIEW -> "有待处理的更改"
        SyncResult.REVOKED -> "已移除失去访问权限的工作区"
        else -> null
    }
    if (message != null) Text(message, style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = host::synchronize, enabled = !state.syncing) {
        Text(if (message == null || state.syncing) "立即同步" else "重试同步")
    }
}
