package com.kaixu.desktop.presentation.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.data.datasource.local.sync.SyncResult
import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.scheduling.CalendarSlidingSegmentedPill
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AccountPanel(host: DesktopAppContainer, accountSpace: Boolean) {
    val state by host.accountStatus.collectAsState()
    var show by remember { mutableStateOf(false) }
    val p = currentKaiXuPalette
    val space = host.state.collectAsState().value as? com.kaixu.desktop.app.DesktopSpace
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val sync = space?.sources?.sync
        DesktopSubSurface(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (accountSpace && sync != null) {
                    val revision by sync.changes.collectAsState()
                    val refreshed by produceState<Long?>(null, sync, revision) { value = sync.lastRefresh() }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("账号 ${space.context.accountId}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = p.ink, modifier = Modifier.weight(1f))
                        DesktopStatusBadge("账号空间", p.primarySoft, p.primary, borderColor = p.primaryBorder)
                    }
                    Text(
                        "最近刷新 " + (refreshed?.let { java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it)) } ?: "尚未刷新"),
                        fontSize = 12.sp,
                        color = p.muted,
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("独立本地 · 当前数据仅保存在此设备", color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        DesktopStatusBadge("仅本地", DesktopSurfaceTokens.PillTrackBg, p.muted)
                    }
                    Text("登录后可开启多端同步、共享项目协作与课程来源动态。", color = p.muted, fontSize = 12.sp)
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            DesktopPillButton(if (accountSpace) "重新登录或换号" else "登录账号", { show = true },
                tone = DesktopPillTone.PRIMARY, enabled = !state.signingIn)
            if (accountSpace) {
                SyncControls(host)
                if (sync != null) RecordPanel(sync, host)
                DesktopPillButton("退出账号", host::logout, tone = DesktopPillTone.GHOST)
            }
        }
        state.error?.let { Text(it, color = p.liveAccent, fontSize = 12.5.sp) }
    }
    if (show) {
        var email by remember { mutableStateOf("") }
        var register by remember { mutableStateOf(false) }
        var name by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        val validEmail = email.trim().length <= 254 && email.trim().matches(Regex("""[^@\s]+@[^@\s]+\.[^@\s]+"""))
        val canSubmit = !state.signingIn && email.isNotBlank() && password.isNotEmpty() &&
            (!register || (password.codePointCount(0, password.length) in 8..128 &&
                name.trim().let { it.codePointCount(0, it.length) } in 1..80 && validEmail))
        DesktopModalDialog(
            title = if (register) "注册开序账号" else "登录开序账号",
            subtitle = "保持登录前后一致的轻量化体验；本机独立数据不会被自动覆盖。",
            onDismissRequest = { if (!state.signingIn) show = false },
            maxWidth = 420.dp,
            actions = {
                DesktopPillButton("取消", { show = false }, tone = DesktopPillTone.SECONDARY, enabled = !state.signingIn)
                DesktopPillButton(
                    text = if (state.signingIn) "正在核对账号…" else if (register) "注册并登录" else "登录",
                    tone = DesktopPillTone.PRIMARY,
                    onClick = {
                        host.login(email, password, name.takeIf { register })
                        password = ""
                    },
                    enabled = canSubmit,
                    padding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                )
            },
        ) {
            CalendarSlidingSegmentedPill(
                options = listOf(
                    Triple(false, "登录账号", "account-mode-login"),
                    Triple(true, "注册新账号", "account-mode-register"),
                ),
                selected = register,
                onSelect = { if (!state.signingIn) register = it },
                modifier = Modifier.fillMaxWidth(),
                height = 34.dp,
            )
            if (register) {
                DesktopSoftInput(
                    label = "显示名（1–80 字）",
                    value = name,
                    onValueChange = { name = it },
                    placeholder = "例如：陈楠",
                    enabled = !state.signingIn,
                    inputTag = "account-name",
                )
            }
            DesktopSoftInput(
                label = "邮箱",
                value = email,
                onValueChange = { email = it },
                placeholder = "name@example.org",
                enabled = !state.signingIn,
                isError = register && email.isNotBlank() && !validEmail,
                inputTag = "account-email",
            )
            if (register && email.isNotBlank() && !validEmail) {
                Text("请输入完整邮箱，例如 name@example.org", color = p.liveAccent, fontSize = 12.sp)
            }
            DesktopSoftInput(
                label = if (register) "密码（8–128 位）" else "密码",
                value = password,
                onValueChange = { password = it },
                placeholder = if (register) "请设置至少 8 位密码" else "输入账号密码",
                enabled = !state.signingIn,
                inputTag = "account-password",
                visualTransformation = PasswordVisualTransformation(),
            )
            state.error?.let {
                Text(it, color = p.liveAccent, fontSize = 12.sp, lineHeight = 17.sp)
            }
        }
    }
}

@Composable
internal fun SyncControls(host: DesktopAppContainer) {
    val state by host.accountStatus.collectAsState()
    val p = currentKaiXuPalette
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
    if (message != null) {
        Text(
            message,
            fontSize = 12.sp,
            color = if (state.syncing) p.primary else p.sharedAccent,
            modifier = Modifier.padding(vertical = 6.dp),
        )
    }
    DesktopPillButton(if (message == null || state.syncing) "立即同步" else "重试同步", host::synchronize, enabled = !state.syncing)
}

@Composable
private fun RecordPanel(sync: com.kaixu.data.datasource.local.sync.AccountSync, host: DesktopAppContainer) {
    var show by remember { mutableStateOf(false) }
    DesktopPillButton("逐条查看保存状态", { show = true })
    if (!show) return
    val p = currentKaiXuPalette
    val revision by sync.changes.collectAsState()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    val reviews by produceState(emptyList<com.kaixu.data.datasource.local.sync.Comparison>(), sync, revision) {
        value = sync.comparisons()
    }
    val records by produceState(emptyList<com.kaixu.data.datasource.local.sync.AccountSync.Record>(), sync, revision) {
        value = sync.records()
    }
    DesktopModalDialog(
        title = "本机与账号同步",
        subtitle = "核对未同步更改与版本冲突，处理前均保留你的本地草稿。",
        onDismissRequest = { show = false },
        maxWidth = 540.dp,
        actions = { DesktopPillButton("关闭", { show = false }, tone = DesktopPillTone.PRIMARY) },
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            error?.let {
                item { Text(it, color = p.liveAccent, fontSize = 12.5.sp) }
            }
            items(reviews.size) { index ->
                val review = reviews[index]
                DesktopSubSurface(
                    modifier = Modifier.fillMaxWidth(),
                    backgroundColor = p.liveTint.copy(alpha = .55f),
                    borderColor = p.liveAccent.copy(alpha = .28f),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("本机输入 · ${review.localText}", color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "服务器 ${review.version?.let { "v$it" } ?: ""} · ${review.serverText}",
                            color = p.muted,
                            fontSize = 12.5.sp,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (retry in listOf(false, true)) {
                                if (retry && !review.canRetry) continue
                                DesktopPillButton(
                                    text = if (retry) "基于此版本重提" else "放弃本机修改",
                                    tone = if (retry) DesktopPillTone.SOFT else DesktopPillTone.GHOST,
                                    padding = PaddingValues(horizontal = 11.dp, vertical = 5.dp),
                                    onClick = {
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
                                    },
                                )
                            }
                        }
                    }
                }
            }
            items(records.size) { index ->
                val record = records[index]
                DesktopSubSurface(Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("${record.kind} · ${record.title}", Modifier.weight(1f), color = p.ink, fontSize = 13.sp, maxLines = 2)
                        com.kaixu.desktop.presentation.ui.workspaces.WorkspaceSyncBadge(record.id, record.state)
                        if (record.state.name == "FAILED") {
                            DesktopPillButton("重试", host::synchronize, tone = DesktopPillTone.SOFT, padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp))
                        }
                    }
                }
            }
        }
    }
}
