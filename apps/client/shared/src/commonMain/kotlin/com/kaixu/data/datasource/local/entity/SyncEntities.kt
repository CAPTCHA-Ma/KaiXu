package com.kaixu.data.datasource.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** 账号库内的命令快照。operationId、依赖与正文随本地版本保存，重试时不得重新生成。 */
@Entity(
    tableName = "sync_outbox",
    indices = [
        Index(value = ["status", "created_at"]),
        Index(value = ["entity_type", "entity_id"]),
        Index(value = ["scope_key"]),
    ],
)
data class SyncOutboxEntity(
    @PrimaryKey @ColumnInfo(name = "operation_id") val operationId: String,
    @ColumnInfo(name = "scope_key") val scopeKey: String,
    @ColumnInfo(name = "entity_type") val entityType: String,
    @ColumnInfo(name = "entity_id") val entityId: String,
    @ColumnInfo(name = "operation_type") val operationType: String,
    @ColumnInfo(name = "base_version") val baseVersion: Long?,
    @ColumnInfo(name = "local_revision") val localRevision: Long,
    @ColumnInfo(name = "payload_json") val payloadJson: String,
    @ColumnInfo(name = "depends_on_json", defaultValue = "'[]'") val dependsOnJson: String = "[]",
    @ColumnInfo(defaultValue = "'PENDING'") val status: String = "PENDING",
    @ColumnInfo(defaultValue = "0") val attempts: Int = 0,
    @ColumnInfo(name = "last_error_code") val lastErrorCode: String? = null,
    @ColumnInfo(name = "base_payload_json") val basePayloadJson: String? = null,
    @ColumnInfo(name = "server_payload_json") val serverPayloadJson: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = currentTimeMillis(),
    @ColumnInfo(name = "updated_at") val updatedAt: Long = createdAt,
)

/** 只保存本账号完整合并后的范围版本。冻结契约的 revision 是十进制字符串。 */
@Entity(tableName = "sync_scope_state")
data class SyncScopeStateEntity(
    @PrimaryKey @ColumnInfo(name = "scope_key") val scopeKey: String,
    val revision: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = currentTimeMillis(),
)
