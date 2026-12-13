package com.kaixu.core.session

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

enum class SpaceMode { LOCAL, ACCOUNT }

/** generation 属于本次挂载，即使同账号重新登录也不能复用旧请求。 */
@ConsistentCopyVisibility
data class SpaceContext private constructor(
    val spaceId: String,
    val mode: SpaceMode,
    val accountId: String?,
    val generation: Long,
) {
    companion object {
        fun local(generation: Long) = SpaceContext("local", SpaceMode.LOCAL, null, generation)

        /** 只接收认证模块确认过的 user.id 或 GET /me 的 id。 */
        @OptIn(ExperimentalUuidApi::class)
        fun account(userId: String, generation: Long): SpaceContext {
            val id = Uuid.parseHexDash(userId).toString()
            return SpaceContext("accounts/$id", SpaceMode.ACCOUNT, id, generation)
        }
    }
}
