"""新增资料（resource）与任务资料引用（resource_task_link）表及同工作区触发器

Revision ID: 0006_resources_tables
Revises: 0005_task_state_and_scheduling
Create Date: 2026-12-13 11:30:00
"""

from __future__ import annotations

from collections.abc import Sequence

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

revision: str = "0006_resources_tables"
down_revision: str | Sequence[str] | None = "0005_task_state_and_scheduling"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.create_table(
        "resource",
        sa.Column("id", postgresql.UUID(as_uuid=True), primary_key=True, nullable=False),
        sa.Column("workspace_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("name", sa.String(length=200), nullable=False),
        sa.Column("description", sa.Text(), nullable=True),
        sa.Column("kind", sa.String(length=16), nullable=False),
        sa.Column("url", sa.Text(), nullable=True),
        sa.Column("text_content", sa.Text(), nullable=True),
        sa.Column(
            "version",
            sa.BigInteger(),
            nullable=False,
            server_default=sa.text("1"),
        ),
        sa.Column("created_by", postgresql.UUID(as_uuid=True), nullable=False),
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
            name="fk_resource_workspace_id_workspace",
            ondelete="CASCADE",
        ),
        sa.ForeignKeyConstraint(
            ["created_by"],
            ["app_user.id"],
            name="fk_resource_created_by_app_user",
        ),
        sa.ForeignKeyConstraint(
            ["last_modified_by"],
            ["app_user.id"],
            name="fk_resource_last_modified_by_app_user",
            ondelete="SET NULL",
        ),
        sa.CheckConstraint("length(trim(name)) > 0", name="name_not_blank"),
        sa.CheckConstraint("kind IN ('LINK', 'TEXT')", name="kind_valid"),
        sa.CheckConstraint(
            "kind != 'LINK' OR (url IS NOT NULL AND text_content IS NULL)",
            name="link_requires_url",
        ),
        sa.CheckConstraint(
            "kind != 'TEXT' OR (text_content IS NOT NULL AND url IS NULL)",
            name="text_requires_content",
        ),
        sa.CheckConstraint("version >= 1", name="version_positive"),
    )
    op.create_index(
        "ix_resource_workspace_updated",
        "resource",
        ["workspace_id", "updated_at"],
        postgresql_where=sa.text("deleted_at IS NULL"),
    )
    op.execute("CREATE INDEX ix_resource_name_trgm ON resource USING gin (name gin_trgm_ops)")

    op.create_table(
        "resource_task_link",
        sa.Column("task_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column("resource_id", postgresql.UUID(as_uuid=True), nullable=False),
        sa.Column(
            "created_at",
            sa.DateTime(timezone=True),
            nullable=False,
            server_default=sa.text("now()"),
        ),
        sa.PrimaryKeyConstraint("task_id", "resource_id", name="pk_resource_task_link"),
        sa.ForeignKeyConstraint(
            ["task_id"],
            ["task.id"],
            name="fk_resource_task_link_task_id_task",
            ondelete="CASCADE",
        ),
        sa.ForeignKeyConstraint(
            ["resource_id"],
            ["resource.id"],
            name="fk_resource_task_link_resource_id_resource",
            ondelete="CASCADE",
        ),
    )
    op.create_index("ix_resource_task_link_resource", "resource_task_link", ["resource_id"])

    # 数据库级同工作区触发器（对应 06-lean-schema.md §3.11 与 05-security-design.md）
    op.execute(
        """
        CREATE OR REPLACE FUNCTION check_resource_task_same_workspace()
        RETURNS TRIGGER AS $$
        DECLARE
            v_task_ws uuid;
            v_res_ws uuid;
        BEGIN
            SELECT workspace_id INTO v_task_ws FROM task WHERE id = NEW.task_id;
            SELECT workspace_id INTO v_res_ws FROM resource WHERE id = NEW.resource_id;
            IF v_task_ws IS NULL OR v_res_ws IS NULL OR v_task_ws <> v_res_ws THEN
                RAISE EXCEPTION 'resource_task_link requires task and resource in same workspace'
                    USING ERRCODE = 'check_violation';
            END IF;
            RETURN NEW;
        END;
        $$ LANGUAGE plpgsql;
        """
    )
    op.execute(
        """
        CREATE TRIGGER trg_resource_task_link_same_workspace
        BEFORE INSERT OR UPDATE ON resource_task_link
        FOR EACH ROW EXECUTE FUNCTION check_resource_task_same_workspace();
        """
    )


def downgrade() -> None:
    raise NotImplementedError("Forward-only migration: downgrade is not supported.")
