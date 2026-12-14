"""新增工作区表（workspace）及查询/唯一约束索引

Revision ID: 0002_workspace_table
Revises: 0001_identity_tables
Create Date: 2026-12-10 16:10:00
"""

from __future__ import annotations

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

revision: str = "0002_workspace_table"
down_revision: str | Sequence[str] | None = "0001_identity_tables"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm")

    op.create_table(
        "workspace",
        sa.Column("id", postgresql.UUID(as_uuid=True), primary_key=True, nullable=False),
        sa.Column("owner_user_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("kind", sa.String(length=16), nullable=False),
        sa.Column(
            "visibility",
            sa.String(length=16),
            nullable=False,
            server_default=sa.text("'PERSONAL'"),
        ),
        sa.Column("name", sa.String(length=120), nullable=False),
        sa.Column("description", sa.Text(), nullable=True),
        sa.Column("linked_course_id", postgresql.UUID(as_uuid=True), nullable=True),
        sa.Column(
            "status",
            sa.String(length=16),
            nullable=False,
            server_default=sa.text("'ACTIVE'"),
        ),
        sa.Column("sharing_confirmed_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("pending_owner_id", postgresql.UUID(as_uuid=True), nullable=True),
        sa.Column("pending_owner_requested_at", sa.DateTime(timezone=True), nullable=True),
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
        sa.Column("archived_at", sa.DateTime(timezone=True), nullable=True),
        sa.ForeignKeyConstraint(
            ["owner_user_id"],
            ["app_user.id"],
            name="fk_workspace_owner_user_id_app_user",
        ),
        sa.ForeignKeyConstraint(
            ["linked_course_id"],
            ["workspace.id"],
            name="fk_workspace_linked_course_id_workspace",
            ondelete="SET NULL",
        ),
        sa.ForeignKeyConstraint(
            ["pending_owner_id"],
            ["app_user.id"],
            name="fk_workspace_pending_owner_id_app_user",
            ondelete="SET NULL",
        ),
        sa.UniqueConstraint(
            "owner_user_id",
            "kind",
            "name",
            name="uq_workspace_owner_kind_name",
        ),
        sa.CheckConstraint("kind IN ('COURSE', 'PROJECT')", name="kind_valid"),
        sa.CheckConstraint("visibility IN ('PERSONAL', 'SHARED')", name="visibility_valid"),
        sa.CheckConstraint("status IN ('ACTIVE', 'ARCHIVED')", name="status_valid"),
        sa.CheckConstraint("length(trim(name)) > 0", name="name_not_blank"),
        sa.CheckConstraint("version >= 1", name="version_positive"),
        sa.CheckConstraint(
            "kind != 'COURSE' OR (visibility = 'PERSONAL' AND linked_course_id IS NULL)",
            name="course_constraints",
        ),
        sa.CheckConstraint(
            "linked_course_id IS NULL OR linked_course_id != id",
            name="no_self_link",
        ),
        sa.CheckConstraint(
            "visibility != 'SHARED' OR sharing_confirmed_at IS NOT NULL",
            name="shared_requires_confirmation",
        ),
        sa.CheckConstraint(
            "(status = 'ARCHIVED' AND archived_at IS NOT NULL) "
            "OR (status = 'ACTIVE' AND archived_at IS NULL)",
            name="archived_at_sync",
        ),
        sa.CheckConstraint(
            "(pending_owner_id IS NULL AND pending_owner_requested_at IS NULL) "
            "OR (pending_owner_id IS NOT NULL AND pending_owner_requested_at IS NOT NULL)",
            name="pending_owner_pair",
        ),
        sa.CheckConstraint(
            "pending_owner_id IS NULL OR pending_owner_id != owner_user_id",
            name="pending_owner_not_self",
        ),
    )

    op.create_index(
        "ix_workspace_owner_status_kind",
        "workspace",
        ["owner_user_id", "status", "kind"],
    )
    op.create_index(
        "ix_workspace_owner_updated_id",
        "workspace",
        ["owner_user_id", "updated_at", "id"],
    )
    op.create_index("ix_workspace_linked_course", "workspace", ["linked_course_id"])
    op.execute(
        "CREATE INDEX ix_workspace_name_trgm ON workspace USING gin (name gin_trgm_ops)"
    )


def downgrade() -> None:
    raise NotImplementedError("Forward-only migration: downgrade is not supported.")
