"""新增所有权交接与安全审计日志表

Revision ID: 0004_collaboration_and_audit
Revises: 0004_project_invitation
Create Date: 2026-12-11 17:30:00
"""

from __future__ import annotations

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

revision: str = "0004_collaboration_and_audit"
down_revision: str | Sequence[str] | None = "0004_project_invitation"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.create_table(
        "ownership_transfer",
        sa.Column("id", postgresql.UUID(as_uuid=True), primary_key=True, nullable=False),
        sa.Column("workspace_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("from_user_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("to_user_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column(
            "status",
            sa.String(length=16),
            nullable=False,
            server_default=sa.text("'PENDING'"),
        ),
        sa.Column(
            "requested_at",
            sa.DateTime(timezone=True),
            nullable=False,
            server_default=sa.text("now()"),
        ),
        sa.Column("resolved_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column(
            "version",
            sa.BigInteger(),
            nullable=False,
            server_default=sa.text("1"),
        ),
        sa.ForeignKeyConstraint(
            ["workspace_id"],
            ["workspace.id"],
            name="fk_ownership_transfer_workspace_id_workspace",
            ondelete="CASCADE",
        ),
        sa.ForeignKeyConstraint(
            ["from_user_id"],
            ["app_user.id"],
            name="fk_ownership_transfer_from_user_id_app_user",
        ),
        sa.ForeignKeyConstraint(
            ["to_user_id"],
            ["app_user.id"],
            name="fk_ownership_transfer_to_user_id_app_user",
        ),
        sa.CheckConstraint(
            "status IN ('PENDING', 'ACCEPTED', 'DECLINED', 'CANCELLED')",
            name="status_valid",
        ),
        sa.CheckConstraint("from_user_id != to_user_id", name="distinct_users"),
        sa.CheckConstraint(
            "(status = 'PENDING' AND resolved_at IS NULL) "
            "OR (status != 'PENDING' AND resolved_at IS NOT NULL)",
            name="resolved_at_sync",
        ),
        sa.CheckConstraint("version >= 1", name="version_positive"),
    )
    op.create_index(
        "ix_ownership_transfer_workspace_requested",
        "ownership_transfer",
        ["workspace_id", "requested_at"],
    )
    op.create_index(
        "uq_ownership_transfer_pending",
        "ownership_transfer",
        ["workspace_id"],
        unique=True,
        postgresql_where=sa.text("status = 'PENDING'"),
    )

    op.create_table(
        "audit_log",
        sa.Column("id", sa.BigInteger(), primary_key=True, autoincrement=True, nullable=False),
        sa.Column("request_id", sa.Text(), nullable=False),
        sa.Column("actor_user_id", postgresql.UUID(as_uuid=True), nullable=True),
        sa.Column("action", sa.String(length=80), nullable=False),
        sa.Column("entity_type", sa.String(length=40), nullable=True),
        sa.Column("entity_id", postgresql.UUID(as_uuid=True), nullable=True),
        sa.Column("workspace_id", postgresql.UUID(as_uuid=True), nullable=True),
        sa.Column(
            "result",
            sa.String(length=24),
            nullable=False,
            server_default=sa.text("'SUCCESS'"),
        ),
        sa.Column("ip", postgresql.INET(), nullable=True),
        sa.Column("user_agent", sa.Text(), nullable=False, server_default=sa.text("''")),
        sa.Column(
            "detail",
            postgresql.JSONB(astext_type=sa.Text()),
            nullable=False,
            server_default=sa.text("'{}'::jsonb"),
        ),
        sa.Column(
            "created_at",
            sa.DateTime(timezone=True),
            nullable=False,
            server_default=sa.text("now()"),
        ),
        sa.ForeignKeyConstraint(
            ["actor_user_id"],
            ["app_user.id"],
            name="fk_audit_log_actor_user_id_app_user",
            ondelete="SET NULL",
        ),
        sa.ForeignKeyConstraint(
            ["workspace_id"],
            ["workspace.id"],
            name="fk_audit_log_workspace_id_workspace",
            ondelete="SET NULL",
        ),
    )
    op.create_index("ix_audit_log_actor_created", "audit_log", ["actor_user_id", "created_at"])
    op.create_index(
        "ix_audit_log_entity_created",
        "audit_log",
        ["entity_type", "entity_id", "created_at"],
    )
    op.create_index(
        "ix_audit_log_workspace_created",
        "audit_log",
        ["workspace_id", "created_at"],
    )


def downgrade() -> None:
    raise NotImplementedError("Forward-only migration: downgrade is not supported.")
