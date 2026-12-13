"""新增番茄钟会话及运行会话的部分唯一索引。

Revision ID: 0007_focus_sessions
Revises: 0006_resources_tables
"""

from __future__ import annotations

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

revision = "0007_focus_sessions"
down_revision = "0006_resources_tables"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "focus_session",
        sa.Column("id", sa.Uuid(), primary_key=True),
        sa.Column("client_session_id", sa.Uuid(), unique=True, nullable=False),
        sa.Column(
            "user_id", sa.Uuid(), sa.ForeignKey("app_user.id", ondelete="CASCADE"), nullable=False
        ),
        sa.Column("task_id", sa.Uuid(), sa.ForeignKey("task.id", ondelete="SET NULL")),
        sa.Column(
            "work_session_id", sa.Uuid(), sa.ForeignKey("work_session.id", ondelete="SET NULL")
        ),
        sa.Column("target_minutes", sa.Integer(), nullable=False),
        sa.Column("status", sa.String(16), nullable=False, server_default="ACTIVE"),
        sa.Column("result", sa.String(16), nullable=False, server_default="PENDING"),
        sa.Column("started_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("active_since", sa.DateTime(timezone=True)),
        sa.Column("ended_at", sa.DateTime(timezone=True)),
        sa.Column("segments", postgresql.JSONB(), nullable=False, server_default=sa.text("'[]'")),
        sa.Column("effective_seconds", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("foreground_seconds", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("background_seconds", sa.Integer(), nullable=False, server_default="0"),
        sa.Column("note", sa.Text(), nullable=False, server_default=""),
        sa.Column("version", sa.BigInteger(), nullable=False, server_default="1"),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.CheckConstraint("target_minutes BETWEEN 1 AND 720", name="target_minutes_valid"),
        sa.CheckConstraint(
            "status IN ('ACTIVE', 'PAUSED', 'COMPLETED', 'CANCELLED', 'INTERRUPTED')",
            name="status_valid",
        ),
        sa.CheckConstraint(
            "result IN ('PENDING', 'MET', 'NOT_MET', 'INTERRUPTED')", name="result_valid"
        ),
        sa.CheckConstraint(
            "(status IN ('ACTIVE', 'PAUSED')) = (ended_at IS NULL)", name="ended_at_sync"
        ),
        sa.CheckConstraint(
            "(status = 'ACTIVE') = (active_since IS NOT NULL)", name="active_since_sync"
        ),
        sa.CheckConstraint("jsonb_typeof(segments) = 'array'", name="segments_array"),
        sa.CheckConstraint(
            "foreground_seconds >= 0 AND background_seconds >= 0 "
            "AND effective_seconds = foreground_seconds + background_seconds",
            name="seconds_valid",
        ),
        sa.CheckConstraint("version >= 1", name="version_positive"),
    )
    op.create_index(
        "uq_focus_session_active",
        "focus_session",
        ["user_id"],
        unique=True,
        postgresql_where=sa.text("status IN ('ACTIVE', 'PAUSED')"),
    )
    op.create_index(
        "ix_focus_session_user_time", "focus_session", ["user_id", sa.text("started_at DESC")]
    )
    op.create_index(
        "ix_focus_session_task_time", "focus_session", ["task_id", sa.text("started_at DESC")]
    )


def downgrade() -> None:
    raise NotImplementedError("Forward-only migration: downgrade is not supported.")
