package com.kaixu.android.presentation.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

/** 切换查看对象时重置内容。同一对象刷新只重启查询，保留已显示的结果与列表滚动位置。 */
@Composable
internal fun <T> rememberRefreshResult(
    identity: Any,
    vararg revisions: Any?,
    load: suspend () -> T,
): State<Result<T>?> = key(identity) {
    produceState<Result<T>?>(null, *revisions) {
        val next = try {
            Result.success(load())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        ensureActive()
        value = next
    }
}
