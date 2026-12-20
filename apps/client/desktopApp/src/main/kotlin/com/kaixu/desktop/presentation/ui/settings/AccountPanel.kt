package com.kaixu.desktop.presentation.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.data.datasource.local.sync.SyncResult
import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.app.DesktopSpace
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.scheduling.CalendarSlidingSegmentedPill

@Composable
internal fun AccountPanel(host: DesktopAppContainer?, accountSpace: Boolean) {
    val p = currentKaiXuPalette
    if (host == null) {
        Row(
            modifier = Modifier.fillMaxWidth().testTag("settings-account-panel"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AccountAvatarBadge(nickname = null, loggedIn = false)
            Text(
                text = "未登录",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = p.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).testTag("settings-account-nickname"),
            )
            DesktopPillButton(
                text = "登录",
                onClick = {},
                modifier = Modifier.testTag("settings-account-login"),
                tone = DesktopPillTone.PRIMARY,
                enabled = false,
            )
        }
        return
    }

    val state by host.accountStatus.collectAsState()
    val space = host.state.collectAsState().value as? DesktopSpace
    var showLoginDialog by remember { mutableStateOf(false) }

    val nickname = if (accountSpace) {
        state.displayName?.takeIf { it.isNotBlank() }
            ?: space?.accountDisplayName?.takeIf { it.isNotBlank() }
            ?: "当前账号"
    } else {
        "未登录"
    }

    val needsLoginHighlight = !accountSpace || !host.hasOnlineSession || state.result == SyncResult.NEED_LOGIN

    Column(
        modifier = Modifier.fillMaxWidth().testTag("settings-account-panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AccountAvatarBadge(
                nickname = nickname.takeIf { accountSpace },
                loggedIn = accountSpace,
            )
            Text(
                text = nickname,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (accountSpace) p.ink else p.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).testTag("settings-account-nickname"),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DesktopPillButton(
                    text = "登录",
                    onClick = { showLoginDialog = true },
                    modifier = Modifier.testTag("settings-account-login"),
                    tone = if (needsLoginHighlight) DesktopPillTone.PRIMARY else DesktopPillTone.SECONDARY,
                    enabled = !state.signingIn,
                )
                if (accountSpace) {
                    DesktopPillButton(
                        text = if (state.syncing) "同步中…" else "同步",
                        onClick = host::synchronize,
                        modifier = Modifier.testTag("settings-account-sync"),
                        tone = DesktopPillTone.SOFT,
                        enabled = !state.syncing && !state.signingIn,
                    )
                    DesktopPillButton(
                        text = "退出登录",
                        onClick = host::logout,
                        modifier = Modifier.testTag("settings-account-logout"),
                        tone = DesktopPillTone.SECONDARY,
                        enabled = !state.signingIn,
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = state.error != null && !showLoginDialog,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            state.error?.let { msg ->
                Text(
                    text = msg,
                    color = p.liveAccent,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(start = 52.dp).testTag("settings-account-feedback"),
                )
            }
        }
    }

    if (showLoginDialog) {
        AccountLoginModal(
            host = host,
            signingIn = state.signingIn,
            error = state.error,
            onDismiss = { if (!state.signingIn) showLoginDialog = false },
        )
    }
}

@Composable
private fun AccountAvatarBadge(
    nickname: String?,
    loggedIn: Boolean,
) {
    val p = currentKaiXuPalette
    val bg = if (loggedIn) p.primarySoft else DesktopSurfaceTokens.PillTrackBg
    val border = if (loggedIn) p.primaryBorder else DesktopSurfaceTokens.SubCardBorder
    val initial = nickname?.trim()?.takeIf { it.isNotEmpty() }?.let {
        val cp = it.codePointAt(0)
        String(Character.toChars(cp)).uppercase()
    }

    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, border, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (loggedIn && initial != null) {
            Text(
                text = initial,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = p.primary,
            )
        } else {
            UserOutlineGlyph(color = if (loggedIn) p.primary else p.muted, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun UserOutlineGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        val headRadius = size.minDimension * 0.19f
        drawCircle(
            color = color,
            radius = headRadius,
            center = Offset(size.width * 0.5f, size.height * 0.34f),
            style = stroke,
        )
        drawArc(
            color = color,
            startAngle = 200f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = Offset(size.width * 0.18f, size.height * 0.56f),
            size = androidx.compose.ui.geometry.Size(size.width * 0.64f, size.height * 0.46f),
            style = stroke,
        )
    }
}

@Composable
private fun AccountLoginModal(
    host: DesktopAppContainer,
    signingIn: Boolean,
    error: String?,
    onDismiss: () -> Unit,
) {
    val p = currentKaiXuPalette
    var email by remember { mutableStateOf("") }
    var register by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val validEmail = email.trim().length <= 254 && email.trim().matches(Regex("""[^@\s]+@[^@\s]+\.[^@\s]+"""))
    val canSubmit = !signingIn && email.isNotBlank() && password.isNotEmpty() &&
        (!register || (password.codePointCount(0, password.length) in 8..128 &&
            name.trim().let { it.codePointCount(0, it.length) } in 1..80 && validEmail))

    DesktopModalDialog(
        title = if (register) "注册开序账号" else "登录开序账号",
        subtitle = "保持登录前后一致的轻量化体验；本机独立数据不会被自动覆盖。",
        onDismissRequest = onDismiss,
        maxWidth = 420.dp,
        actions = {
            DesktopPillButton("取消", onDismiss, tone = DesktopPillTone.SECONDARY, enabled = !signingIn)
            DesktopPillButton(
                text = if (signingIn) "正在核对…" else if (register) "注册并登录" else "登录",
                tone = DesktopPillTone.PRIMARY,
                onClick = {
                    host.login(email, password, name.takeIf { register })
                    password = ""
                },
                enabled = canSubmit,
                modifier = Modifier.testTag("account-submit"),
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
            onSelect = { if (!signingIn) register = it },
            modifier = Modifier.fillMaxWidth(),
            height = 34.dp,
        )
        if (register) {
            DesktopSoftInput(
                label = "昵称（1–80 字）",
                value = name,
                onValueChange = { name = it },
                placeholder = "例如：陈楠",
                enabled = !signingIn,
                inputTag = "account-name",
            )
        }
        DesktopSoftInput(
            label = "邮箱",
            value = email,
            onValueChange = { email = it },
            placeholder = "name@example.org",
            enabled = !signingIn,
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
            enabled = !signingIn,
            inputTag = "account-password",
            visualTransformation = PasswordVisualTransformation(),
        )
        error?.let {
            Text(it, color = p.liveAccent, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}
