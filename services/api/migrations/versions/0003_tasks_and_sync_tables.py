"""新增项目成员、任务、操作幂等日志与同步范围版本表

Revision ID: 0003_tasks_and_sync_tables
Revises: 0002_workspace_table
Create Date: 2026-12-10 18:10:00
"""

from __future__ import annotations

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

revision: str = "0003_tasks_and_sync_tables"
down_revision: str | Sequence[str] | None = "0002_workspace_table"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.create_table(
        "workspace_member",
        sa.Column("id", postgresql.UUID(as_uuid=True), primary_key=True, nullable=False),
        sa.Column("workspace_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("user_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column(
            "role",
            sa.String(length=16),
            nullable=False,
            server_default=sa.text("'MEMBER'"),
        ),
        sa.Column(
            "status",
            sa.String(length=16),
            nullable=False,
            server_default=sa.text("'ACTIVE'"),
        ),
        sa.Column(
            "joined_at",
            sa.DateTime(timezone=True),
            nullable=False,
            server_default=sa.text("now()"),
        ),
        sa.Column("left_at", sa.DateTime(timezone=True), nullable=True),
        sa.ForeignKeyConstraint(
            ["workspace_id"],
            ["workspace.id"],
            name="fk_workspace_member_workspace_id_workspace",
            ondelete="CASCADE",
        ),
        sa.ForeignKeyConstraint(
            ["user_id"],
            ["app_user.id"],
            name="fk_workspace_member_user_id_app_user",
            ondelete="CASCADE",
        ),
        sa.CheckConstraint("role IN ('OWNER', 'MEMBER')", name="role_valid"),
        sa.CheckConstraint("status IN ('ACTIVE', 'LEFT', 'REMOVED')", name="status_valid"),
        sa.CheckConstraint(
            "(status = 'ACTIVE' AND left_at IS NULL) "
            "OR (status != 'ACTIVE' AND left_at IS NOT NULL)",
            name="left_at_sync",
        ),
    )
    op.create_index("ix_workspace_member_user_status", "workspace_member", ["user_id", "status"])
    op.create_index(
        "ix_workspace_member_workspace_status",
        "workspace_member",
        ["workspace_id", "status"],
    )
    op.create_index(
        "uq_workspace_member_active",
        "workspace_member",
        ["workspace_id", "user_id"],
        unique=True,
        postgresql_where=sa.text("status = 'ACTIVE'"),
    )
    op.create_index(
        "uq_workspace_member_active_owner",
        "workspace_member",
        ["workspace_id"],
        unique=True,
        postgresql_where=sa.text("role = 'OWNER' AND status = 'ACTIVE'"),
    )

    op.create_table(
        "task",
        sa.Column("id", postgresql.UUID(as_uuid=True), primary_key=True, nullable=False),
        sa.Column("workspace_id", postgresql.UUID(as_uuid=True), nullable=True),
        sa.Column("created_by", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("assignee_user_id", postgresql.UUID(as_uuid=True), nullable=True),
        sa.Column("title", sa.String(length=200), nullable=False),
        sa.Column("description", sa.Text(), nullable=True),
        sa.Column(
            "status",
            sa.String(length=16),
            nullable=False,
            server_default=sa.text("'TODO'"),
        ),
        sa.Column(
            "priority",
            sa.String(length=16),
            nullable=False,
            server_default=sa.text("'MEDIUM'"),
        ),
        sa.Column("deadline_date", sa.Date(), nullable=True),
        sa.Column("deadline_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("estimated_minutes", sa.Integer(), nullable=True),
        sa.Column("blocked_note", sa.Text(), nullable=True),
        sa.Column(
            "stages",
            postgresql.JSONB(astext_type=sa.Text()),
            nullable=False,
            server_default=sa.text("'[]'::jsonb"),
        ),
        sa.Column(
            "version",
            sa.BigInteger(),
            nullable=False,
            server_default=sa.text("1"),
        ),
        sa.Column("last_modified_by", postgresql.UUID(as_uuid=True), nullable=True),
        sa.Column(
            "created_at",
            sa.DateTime(timezone=True),
            nullable=False,
            server_default=sa.text("now()"),
        ),
        sa.Column(
            "updated_at",
            sa.DateTime(timezone=True),
            nullable=False,
            server_default=sa.text("now()"),
        ),
        sa.Column("completed_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("deleted_at", sa.DateTime(timezone=True), nullable=True),
        sa.ForeignKeyConstraint(
            ["workspace_id"],
            ["workspace.id"],
            name="fk_task_workspace_id_workspace",
        ),
        sa.ForeignKeyConstraint(
            ["created_by"],
            ["app_user.id"],
            name="fk_task_created_by_app_user",
        ),
        sa.ForeignKeyConstraint(
            ["assignee_user_id"],
            ["app_user.id"],
            name="fk_task_assignee_user_id_app_user",
            ondelete="SET NULL",
        ),
        sa.ForeignKeyConstraint(
            ["last_modified_by"],
            ["app_user.id"],
            name="fk_task_last_modified_by_app_user",
            ondelete="SET NULL",
        ),
        sa.CheckConstraint("status IN ('TODO', 'IN_PROGRESS', 'COMPLETED')", name="status_valid"),
        sa.CheckConstraint(
            "priority IN ('LOW', 'MEDIUM', 'HIGH', 'URGENT')",
            name="priority_valid",
        ),
        sa.CheckConstraint("length(trim(title)) > 0", name="title_not_blank"),
        sa.CheckConstraint(
            "NOT (deadline_date IS NOT NULL AND deadline_at IS NOT NULL)",
            name="deadline_exclusive",
        ),
        sa.CheckConstraint(
            "estimated_minutes IS NULL OR (estimated_minutes BETWEEN 1 AND 100000)",
            name="estimated_minutes_range",
        ),
        sa.CheckConstraint("version >= 1", name="version_positive"),
        sa.CheckConstraint(
            "(status = 'COMPLETED' AND completed_at IS NOT NULL) "
            "OR (status != 'COMPLETED' AND completed_at IS NULL)",
            name="completed_at_sync",
        ),
    )
    op.create_index(
        "ix_task_workspace_status_updated",
        "task",
        ["workspace_id", "status", "updated_at"],
    )
    op.create_index(
        "ix_task_created_by_status_updated",
        "task",
        ["created_by", "status", "updated_at"],
    )
    op.create_index(
        "ix_task_assignee_status_updated",
        "task",
        ["assignee_user_id", "status", "updated_at"],
    )
    op.create_index("ix_task_deadline", "task", ["deadline_date", "deadline_at"])

    op.create_table(
        "operation_log",
        sa.Column("user_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("device_id", sa.Text(), nullable=True),
        sa.Column("entity_type", sa.String(length=40), nullable=False),
        sa.Column("entity_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("operation_type", sa.String(length=40), nullable=False),
        sa.Column("base_version", sa.BigInteger(), nullable=True),
        sa.Column("payload_hash", sa.LargeBinary(length=32), nullable=False),
        sa.Column("status", sa.String(length=16), nullable=False),
        sa.Column("result", postgresql.JSONB(astext_type=sa.Text()), nullable=True),
        sa.Column("error_code", sa.String(length=64), nullable=True),
        sa.Column(
            "created_at",
            sa.DateTime(timezone=True),
            nullable=False,
            server_default=sa.text("now()"),
        ),
        sa.Column("applied_at", sa.DateTime(timezone=True), nullable=True),
        sa.PrimaryKeyConstraint("user_id", "id", name="pk_operation_log"),
        sa.ForeignKeyConstraint(
            ["user_id"],
            ["app_user.id"],
            name="fk_operation_log_user_id_app_user",
            ondelete="CASCADE",
        ),
        sa.CheckConstraint("status IN ('APPLIED', 'REJECTED', 'CONFLICT')", name="status_valid"),
        sa.CheckConstraint("octet_length(payload_hash) = 32", name="payload_hash_len"),
    )
    op.create_index("ix_operation_log_user_created", "operation_log", ["user_id", "created_at"])

    op.create_table(
        "sync_scope",
        sa.Column("scope_key", sa.String(length=80), primary_key=True, nullable=False),
        sa.Column(
            "revision",
            sa.BigInteger(),
            nullable=False,
            server_default=sa.text("1"),
        ),
        sa.Column(
            "updated_at",
            sa.DateTime(timezone=True),
            nullable=False,
            server_default=sa.text("now()"),
        ),
        sa.CheckConstraint("revision >= 1", name="revision_positive"),
    )


def downgrade() -> None:
    raise NotImplementedError("Forward-only migration: downgrade is not supported.")
