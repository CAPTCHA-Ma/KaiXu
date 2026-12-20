package com.kaixu.android.presentation.navigation

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.android.data.AccountOverview
import com.kaixu.android.presentation.components.*
import com.kaixu.android.presentation.theme.AndroidKaiXuColors
import com.kaixu.android.presentation.viewmodel.AccountData
import com.kaixu.android.presentation.viewmodel.Content
import com.kaixu.android.presentation.viewmodel.WorkspaceViewModel

import com.kaixu.data.datasource.local.sync.Comparison
import com.kaixu.data.datasource.local.sync.SyncResult

@Composable
private fun SyncButton(model: WorkspaceViewModel) {
    val running by model.isSyncingAccount.collectAsState()
    // 快速同步不闪动图标，耗时较长时再显示进度。
    var isSyncing by remember(running) { mutableStateOf(false) }
    LaunchedEffect(running) {
        if (running) {
            kotlinx.coroutines.delay(350)
            isSyncing = true
        }
    }
    val spinAngle = if (isSyncing) {
        val infinite = rememberInfiniteTransition(label = "sync-spin")
        val angle by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
            label = "sync-angle",
        )
        angle
    } else {
        0f
    }
    AndroidIconCircleButton(
        onClick = model::syncAccount,
        size = 30.dp,
    ) {
        AndroidVectorGlyph(
            kind = AndroidGlyphKind.REFRESH,
            color = if (isSyncing) AndroidKaiXuColors.Primary else AndroidKaiXuColors.Muted,
            modifier = Modifier
                .size(13.5.dp)
                .graphicsLayer { rotationZ = spinAngle },
        )
    }
}

/** 在线与离线使用同一账号库，保持正在编辑的表单和滚动位置。 */
@Composable
internal fun AccountTab(
    model: WorkspaceViewModel,
    account: @Composable (AccountOverview, @Composable RowScope.() -> Unit) -> Unit,
) {
    val state by model.state.collectAsState()
    val data by model.data.collectAsState()
    val ready = data as? AccountData.Ready
    if (!state.signedIn) return
    if (ready == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (data == AccountData.Failed) {
                AndroidPillButton("账号数据库打开失败，点击重试", model::syncAccount)
            } else LinearProgressIndicator()
        }
        return
    }

    val offline = state.content is Content.Offline
    val headerControls: @Composable RowScope.() -> Unit = {
        if (offline) {
            Text("离线保存", fontSize = 12.sp, color = AndroidKaiXuColors.Muted)
        } else {
            SyncButton(model)
        }
    }
    key(ready.overview.sources) {
        Column(Modifier.fillMaxSize()) {
            if (!offline) {
                val review = ready.reviews.firstOrNull()
                var comparing by remember(review) { mutableStateOf(false) }
                when {
                    review != null -> {
                        AndroidPillButton("查看同步冲突（${ready.reviews.size}）", { comparing = true })
                        if (comparing) CompareChanges(review, onClose = { comparing = false }) { retry ->
                            comparing = false
                            model.resolve(review, retry)
                        }
                    }
                    ready.result == SyncResult.UNAVAILABLE -> Text(
                        "改动已保存在本机，稍后自动重试同步", Modifier.padding(12.dp),
                        color = AndroidKaiXuColors.Muted, fontSize = 12.sp,
                    )
                    ready.result == SyncResult.FORBIDDEN -> Text("同步权限不足，请重新登录核对账号")
                    ready.result in setOf(SyncResult.REVIEW, SyncResult.EVENT_CONFLICT, SyncResult.COMPLETION_CONFLICT) ->
                        Text("部分改动尚未同步，请核对任务和日程后重试", Modifier.padding(12.dp))
                }
            }
            Box(Modifier.weight(1f)) { account(ready.overview, headerControls) }
        }
    }
}

@Composable
private fun CompareChanges(review: Comparison, onClose: () -> Unit, resolve: (Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("选择要保留的版本") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("本机")
                Text(review.localText)
                Text("服务器")
                Text(review.serverText)
                Text("选择后会放弃另一版本的改动。")
            }
        },
        confirmButton = {
            if (review.canRetry) TextButton(onClick = { resolve(true) }) { Text("上传本机版本") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onClose) { Text("稍后处理") }
                TextButton(onClick = { resolve(false) }) { Text("采用服务器版本") }
            }
        },
    )
}
