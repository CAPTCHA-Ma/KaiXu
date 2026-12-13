"""初始化身份与会话表（app_user、refresh_session）

Revision ID: 0001_identity_tables
Revises:
Create Date: 2026-12-09 10:55:00
"""

from __future__ import annotations

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

revision: str = "0001_identity_tables"
down_revision: str | Sequence[str] | None = None
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.execute("CREATE EXTENSION IF NOT EXISTS pgcrypto")
    op.execute("CREATE EXTENSION IF NOT EXISTS citext")

    op.create_table(
        "app_user",
        sa.Column("id", postgresql.UUID(as_uuid=True), primary_key=True, nullable=False),
        sa.Column("email", postgresql.CITEXT(), nullable=False),
        sa.Column("password_hash", sa.Text(), nullable=False),
        sa.Column("display_name", sa.String(length=80), nullable=False),
        sa.Column(
            "status",
            sa.String(length=16),
            nullable=False,
            server_default=sa.text("'ACTIVE'"),
        ),
        sa.Column(
            "timezone",
            sa.Text(),
            nullable=False,
            server_default=sa.text("'Asia/Shanghai'"),
        ),
        sa.Column(
            "week_starts_on",
            sa.SmallInteger(),
            nullable=False,
            server_default=sa.text("1"),
        ),
        sa.Column(
            "default_focus_minutes",
            sa.Integer(),
            nullable=False,
            server_default=sa.text("25"),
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
        sa.Column("last_login_at", sa.DateTime(timezone=True), nullable=True),
        sa.UniqueConstraint("email", name="uq_app_user_email"),
        sa.CheckConstraint(
            "status IN ('ACTIVE', 'DISABLED', 'DELETED')",
            name="user_status_valid",
        ),
        sa.CheckConstraint(
            "week_starts_on BETWEEN 1 AND 7",
            name="week_starts_on_range",
        ),
        sa.CheckConstraint(
            "default_focus_minutes BETWEEN 1 AND 240",
            name="default_focus_minutes_range",
        ),
        sa.CheckConstraint(
            "length(trim(display_name)) > 0",
            name="display_name_not_blank",
        ),
    )

    op.create_table(
        "refresh_session",
        sa.Column("id", postgresql.UUID(as_uuid=True), primary_key=True, nullable=False),
        sa.Column("family_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("user_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("device_id", sa.Text(), nullable=True),
        sa.Column("token_hash", postgresql.BYTEA(), nullable=False),
        sa.Column(
            "issued_at",
            sa.DateTime(timezone=True),
            nullable=False,
            server_default=sa.text("now()"),
        ),
        sa.Column("expires_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("revoked_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("rotated_from", postgresql.UUID(as_uuid=True), nullable=True),
        sa.Column("last_used_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("ip", postgresql.INET(), nullable=True),
        sa.Column(
            "user_agent",
            sa.Text(),
            nullable=False,
            server_default=sa.text("''"),
        ),
        sa.ForeignKeyConstraint(
            ["user_id"],
            ["app_user.id"],
            name="fk_refresh_session_user_id_app_user",
            ondelete="CASCADE",
        ),
        sa.ForeignKeyConstraint(
            ["rotated_from"],
            ["refresh_session.id"],
            name="fk_refresh_session_rotated_from_refresh_session",
            ondelete="SET NULL",
        ),
        sa.UniqueConstraint("token_hash", name="uq_refresh_session_token_hash"),
        sa.CheckConstraint(
            "octet_length(token_hash) = 32",
            name="token_hash_len",
        ),
        sa.CheckConstraint(
            "expires_at > issued_at",
            name="expires_after_issued",
        ),
    )
    op.create_index(
        "ix_refresh_session_user_expires",
        "refresh_session",
        ["user_id", "expires_at"],
    )
    op.create_index("ix_refresh_session_device_id", "refresh_session", ["device_id"])
    op.create_index("ix_refresh_session_family_id", "refresh_session", ["family_id"])


def downgrade() -> None:
    raise NotImplementedError("Forward-only migration: downgrade is not supported.")
