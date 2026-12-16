package com.kaixu.desktop.presentation.ui.resources

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceAlertBanner
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceFormField
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceIconKind
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceSegmentOption
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceSegmentedTrack
import com.kaixu.desktop.presentation.ui.workspaces.workspacePorcelainCard
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.resources.isResourceHttpUrl
import com.kaixu.domain.model.workspaces.Workspace
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun resourceKindLabel(kind: ResourceKind) = when (kind) {
    ResourceKind.FILE -> "文件"
    ResourceKind.LINK -> "链接"
    ResourceKind.TEXT -> "文本"
}

internal fun isDesktopResourceUrl(value: String): Boolean = isResourceHttpUrl(value) && try {
    val uri = URI(value)
    !uri.host.isNullOrBlank() && uri.userInfo == null && uri.port in -1..65535
} catch (_: Exception) {
    false
}

/**
 * 工作区资料页内编辑器（彻底取代旧版模态弹窗）：
 * 同时服务于右栏「全部资料」页内新建展开卡与资料详情页原地编辑态。
 */
@Composable
internal fun ResourceInlineEditor(
    workspace: Workspace,
    sources: LocalDataSources,
    original: Resource?,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    framed: Boolean = true,
    confirmed: com.kaixu.data.datasource.local.sync.ConfirmedResource? = null,
    onSaved: (Resource) -> Unit,
) {
    val client = LocalResourceClient.current
    val palette = currentKaiXuPalette
    var name by remember(original?.id) { mutableStateOf(original?.name.orEmpty()) }
    var description by remember(original?.id) { mutableStateOf(original?.description.orEmpty()) }
    var kind by remember(original?.id) { mutableStateOf(original?.kind ?: ResourceKind.LINK) }
    var url by remember(original?.id) { mutableStateOf(original?.url.orEmpty()) }
    var content by remember(original?.id) { mutableStateOf(original?.textContent.orEmpty()) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val containerModifier = if (framed) {
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .workspacePorcelainCard(
                fx = null,
                restBorder = palette.primaryBorder,
                hoverBorder = palette.primaryBorder,
                cornerRadius = 12.dp,
            )
            .padding(14.dp)
    } else {
        modifier.fillMaxWidth()
    }

    Column(
        modifier = containerModifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (kind == ResourceKind.FILE) {
            original?.file?.originalName?.let { fileName ->
                Text(
                    text = "原文件 · $fileName",
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                    color = palette.muted,
                )
            }
        } else {
            WorkspaceSegmentedTrack(
                options = listOf(
                    WorkspaceSegmentOption(
                        value = ResourceKind.LINK,
                        label = "链接",
                        icon = WorkspaceIconKind.LINK,
                        tag = "resource-kind-LINK",
                    ),
                    WorkspaceSegmentOption(
                        value = ResourceKind.TEXT,
                        label = "文本",
                        icon = WorkspaceIconKind.DOC_TEXT,
                        tag = "resource-kind-TEXT",
                    ),
                ),
                selected = kind,
                onSelect = {
                    kind = it
                    error = null
                },
                enabled = !saving && (sources.sync == null || original == null),
                compact = true,
            )
        }

        WorkspaceFormField(
            label = "资料名称",
            value = name,
            onValueChange = {
                name = it
                error = null
            },
            placeholder = "输入资料名称…",
            singleLine = true,
            enabled = !saving,
            testTag = "resource-name",
        )

        WorkspaceFormField(
            label = "说明",
            value = description,
            onValueChange = {
                description = it
                error = null
            },
            placeholder = "选填",
            singleLine = false,
            minHeight = 58.dp,
            enabled = !saving,
            testTag = "resource-description",
        )

        if (kind == ResourceKind.LINK) {
            WorkspaceFormField(
                label = "HTTP(S) 链接",
                value = url,
                onValueChange = {
                    url = it
                    error = null
                },
                placeholder = "https://example.org/notes",
                singleLine = true,
                enabled = !saving,
                testTag = "resource-url",
            )
        } else if (kind == ResourceKind.TEXT) {
            WorkspaceFormField(
                label = "文本内容",
                value = content,
                onValueChange = {
                    content = it
                    error = null
                },
                placeholder = "输入或粘贴文本…",
                singleLine = false,
                minHeight = 128.dp,
                enabled = !saving,
                testTag = "resource-text",
            )
        }

        if (error != null) {
            WorkspaceAlertBanner(
                message = error.orEmpty(),
                isError = true,
                modifier = Modifier.testTag("resource-save-error"),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DesktopPillButton(
                text = "取消",
                tone = DesktopPillTone.GHOST,
                enabled = !saving,
                padding = PaddingValues(horizontal = 11.dp, vertical = 6.dp),
                onClick = onCancel,
            )
            DesktopPillButton(
                text = if (saving) "正在保存…" else "保存资料",
                tone = DesktopPillTone.PRIMARY,
                enabled = !saving,
                padding = PaddingValues(horizontal = 13.dp, vertical = 6.dp),
                modifier = Modifier.testTag("resource-save"),
                onClick = {
                    if (!saving) {
                        error = when {
                            name.isBlank() -> "资料名称不能为空。"
                            kind == ResourceKind.LINK && !isDesktopResourceUrl(url.trim()) -> "请输入有效的 http:// 或 https:// 链接。"
                            kind == ResourceKind.TEXT && content.isBlank() -> "文本内容不能为空。"
                            else -> null
                        }
                        if (error == null) {
                            saving = true
                            scope.launch {
                                try {
                                    val link = url.trim().takeIf { kind == ResourceKind.LINK }
                                    val text = content.takeIf { kind == ResourceKind.TEXT }
                                    val note = description.takeIf { it.isNotBlank() }
                                    val saved = if (client != null && workspace.serverVersion != null) {
                                        client.save(workspace.id, confirmed, name, note, kind, link, text)
                                    } else if (original == null) {
                                        sources.resources.createResource(workspace.id, name, note, kind, link, text)
                                    } else {
                                        sources.resources.updateResource(
                                            original.id,
                                            name,
                                            note,
                                            kind,
                                            link,
                                            text,
                                            original.localRevision,
                                        )
                                    }
                                    onSaved(saved)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: com.kaixu.data.datasource.local.sync.SyncProblem) {
                                    error = resourceError(failure)
                                } catch (failure: IllegalArgumentException) {
                                    error = failure.message ?: "资料字段无效，请检查。"
                                } catch (failure: IllegalStateException) {
                                    error = failure.message ?: "资料暂不可编辑，请刷新后重试。"
                                } catch (_: Exception) {
                                    error = "保存失败，输入已保留，请重试。"
                                } finally {
                                    saving = false
                                }
                            }
                        }
                    }
                },
            )
        }
    }
}
