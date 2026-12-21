package com.kaixu.desktop.presentation.ui.sources

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.DesktopCheckbox
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.viewmodel.sources.SourceState
import com.kaixu.desktop.presentation.viewmodel.sources.SourceViewModel
import com.kaixu.desktop.sync.Course
import com.kaixu.desktop.sync.SourceConfig

@Composable
internal fun CanvasDiscovery(ui: SourceState, model: SourceViewModel, draft: SourceConfig) {
    val previous = ui.selected?.takeUnless { ui.creating }
    val active = !ui.busy && model.secureSources
    val palette = currentKaiXuPalette
    DesktopSubSurface(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Note(when {
                !model.secureSources -> "请连接 KaiXu HTTPS 服务后再配置令牌和发现课程。"
                previous == null -> "连接后自动读取课程，推送范围在工作区选择。"
                previous.hasCredential == true -> "令牌已保存。"
                previous.hasCredential == false -> "未配置个人访问令牌。"
                else -> "当前服务未返回令牌状态。"
            })
            // Never put this field in saveable state, the ViewModel, or a SourceConfig.
            var secret by remember { mutableStateOf(TextFieldState()) }
            val inputShape = RoundedCornerShape(10.dp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                key(secret) {
                    BasicSecureTextField(
                        state = secret,
                        enabled = active,
                        textObfuscationMode = TextObfuscationMode.Hidden,
                        textStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.ink),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 36.dp)
                            .clip(inputShape)
                            .background(androidx.compose.ui.graphics.Color.White)
                            .border(1.dp, DesktopSurfaceTokens.SubCardBorder, inputShape)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .testTag("canvas-pat"),
                        decorator = { field ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (secret.text.isEmpty()) Text("Token（个人访问令牌）", color = palette.subtle, fontSize = 13.sp)
                                field()
                            }
                        },
                    )
                }
                DesktopPillButton(if (previous == null) "连接 Canvas" else "更新令牌", {
                    val value = secret.text.toString()
                    secret = TextFieldState()
                    model.updateCredential(draft, value)
                }, tone = DesktopPillTone.PRIMARY, enabled = active && secret.text.isNotBlank() &&
                    secret.text.none(Char::isWhitespace) && (previous != null || draft.valid(false, discovering = true)))
            }
        }
    }
}
