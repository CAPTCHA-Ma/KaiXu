"""新增任务私有状态、固定事件与本人工作时段表

Revision ID: 0005_task_state_and_scheduling
Revises: 0004_collaboration_and_audit
Create Date: 2026-12-11 17:45:00
"""

from __future__ import annotations

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

revision: str = "0005_task_state_and_scheduling"
down_revision: str | Sequence[str] | None = "0004_collaboration_and_audit"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.create_table(
        "task_user_state",
        sa.Column("task_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("user_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("remaining_minutes", sa.Integer(), nullable=True),
        sa.Column(
            "version",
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
        sa.PrimaryKeyConstraint("task_id", "user_id", name="pk_task_user_state"),
        sa.ForeignKeyConstraint(
            ["task_id"],
            ["task.id"],
            name="fk_task_user_state_task_id_task",
            ondelete="CASCADE",
        ),
        sa.ForeignKeyConstraint(
            ["user_id"],
            ["app_user.id"],
            name="fk_task_user_state_user_id_app_user",
            ondelete="CASCADE",
        ),
        sa.CheckConstraint(
            "remaining_minutes IS NULL OR (remaining_minutes BETWEEN 0 AND 100000)",
            name="remaining_minutes_range",
        ),
        sa.CheckConstraint("version >= 1", name="version_positive"),
    )
    op.create_index("ix_task_user_state_user", "task_user_state", ["user_id"])

    op.create_table(
        "fixed_event",
        sa.Column("id", postgresql.UUID(as_uuid=True), primary_key=True, nullable=False),
        sa.Column("workspace_id", postgresql.UUID(as_uuid=True), nullable=True),
        sa.Column("owner_user_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("title", sa.String(length=200), nullable=False),
        sa.Column("description", sa.Text(), nullable=True),
        sa.Column("starts_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("ends_at", sa.DateTime(timezone=True), nullable=False),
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
        sa.Column("deleted_at", sa.DateTime(timezone=True), nullable=True),
        sa.ForeignKeyConstraint(
            ["workspace_id"],
            ["workspace.id"],
            name="fk_fixed_event_workspace_id_workspace",
        ),
        sa.ForeignKeyConstraint(
            ["owner_user_id"],
            ["app_user.id"],
            name="fk_fixed_event_owner_user_id_app_user",
        ),
        sa.ForeignKeyConstraint(
            ["last_modified_by"],
            ["app_user.id"],
            name="fk_fixed_event_last_modified_by_app_user",
            ondelete="SET NULL",
        ),
        sa.CheckConstraint("length(trim(title)) > 0", name="title_not_blank"),
        sa.CheckConstraint("ends_at > starts_at", name="time_order_valid"),
        sa.CheckConstraint("version >= 1", name="version_positive"),
    )
    op.create_index(
        "ix_fixed_event_owner_time",
        "fixed_event",
        ["owner_user_id", "starts_at", "ends_at"],
        postgresql_where=sa.text("deleted_at IS NULL"),
    )
    op.create_index(
        "ix_fixed_event_workspace_time",
        "fixed_event",
        ["workspace_id", "starts_at", "ends_at"],
        postgresql_where=sa.text("deleted_at IS NULL"),
    )

    op.create_table(
        "work_session",
        sa.Column("id", postgresql.UUID(as_uuid=True), primary_key=True, nullable=False),
        sa.Column("task_id", postgresql.UUID(as_uuid=True), nullable=True),
        sa.Column("owner_user_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("starts_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("ends_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("note", sa.Text(), nullable=True),
        sa.Column(
            "overlap_confirmed",
            sa.Boolean(),
            nullable=False,
            server_default=sa.text("false"),
        ),
        sa.Column("cancelled_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("detached_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column(
            "version",
            sa.BigInteger(),
            nullable=False,
            server_default=sa.text("1"),
        ),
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
        sa.ForeignKeyConstraint(
            ["task_id"],
            ["task.id"],
            name="fk_work_session_task_id_task",
            ondelete="RESTRICT",
        ),
        sa.ForeignKeyConstraint(
            ["owner_user_id"],
            ["app_user.id"],
            name="fk_work_session_owner_user_id_app_user",
            ondelete="CASCADE",
        ),
        sa.CheckConstraint("ends_at > starts_at", name="time_order_valid"),
        sa.CheckConstraint(
            "(task_id IS NULL AND detached_at IS NOT NULL) "
            "OR (task_id IS NOT NULL AND detached_at IS NULL)",
            name="detached_sync",
        ),
        sa.CheckConstraint("version >= 1", name="version_positive"),
    )
    op.create_index(
        "ix_work_session_owner_time",
        "work_session",
        ["owner_user_id", "starts_at", "ends_at"],
    )
    op.create_index(
        "ix_work_session_task_time",
        "work_session",
        ["task_id", "starts_at"],
    )


def downgrade() -> None:
    raise NotImplementedError("Forward-only migration: downgrade is not supported.")
