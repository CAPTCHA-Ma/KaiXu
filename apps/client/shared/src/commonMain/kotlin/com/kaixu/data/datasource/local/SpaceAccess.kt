package com.kaixu.data.datasource.local

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** 每次挂载独有。停止接收与取得使用权必须原子互斥，关闭前等待已取得使用权的调用退出。 */
class SpaceAccess {
    private data class Usage(val accepting: Boolean = true, val count: Int = 0)
    private val usage = MutableStateFlow(Usage())

    // 已接收的事务可能在退出后继续调用多个 DAO。只有该事务内的同库调用能复用使用权。
    private class Write(val access: SpaceAccess) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Write>
    }

    fun invalidate() = usage.update { it.copy(accepting = false) }

    suspend fun awaitIdle() {
        usage.first { !it.accepting && it.count == 0 }
    }

    suspend fun <T> read(block: suspend () -> T): T {
        if (coroutineContext[Write]?.access === this) return block()
        coroutineContext.ensureActive()
        usage.update {
            if (!it.accepting) throw CancellationException("空间已切换")
            it.copy(count = it.count + 1)
        }
        try {
            val result = block()
            coroutineContext.ensureActive()
            if (!usage.value.accepting) throw CancellationException("空间已切换")
            return result
        } finally {
            usage.update { it.copy(count = it.count - 1) }
        }
    }

    suspend fun <T> write(block: suspend () -> T): T {
        if (coroutineContext[Write]?.access === this) return block()
        return read { withContext(NonCancellable + Write(this)) { block() } }
    }
}
