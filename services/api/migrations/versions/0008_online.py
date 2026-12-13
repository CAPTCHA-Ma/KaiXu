"""来源、候选、在线幂等回执与附件版本。"""

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

revision = "0008_online"
down_revision = "0007_focus_sessions"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("resource", sa.Column("current_attachment_id", sa.Uuid(), nullable=True))
    op.drop_constraint(op.f("ck_resource_kind_valid"), "resource", type_="check")
    op.create_check_constraint("kind_valid", "resource", "kind IN ('LINK', 'TEXT', 'ATTACHMENT')")
    op.create_table(
        "online_receipt",
        sa.Column("user_id", sa.Uuid(), nullable=False),
        sa.Column("key", sa.Uuid(), nullable=False),
        sa.Column("digest", sa.String(), nullable=False),
        sa.Column("result", sa.JSON(), nullable=True),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.ForeignKeyConstraint(
            ["user_id"],
            ["app_user.id"],
            name=op.f("fk_online_receipt_user_id_app_user"),
            ondelete="CASCADE",
        ),
        sa.PrimaryKeyConstraint("user_id", "key", name=op.f("pk_online_receipt")),
    )
    op.create_table(
        "source_connection",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("user_id", sa.Uuid(), nullable=False),
        sa.Column("source_type", sa.String(), nullable=False),
        sa.Column("display_name", sa.String(), nullable=False),
        sa.Column("external_account_id", sa.String(), nullable=False),
        sa.Column(
            "scope",
            sa.JSON().with_variant(postgresql.JSONB(astext_type=sa.Text()), "postgresql"),
            nullable=False,
        ),
        sa.Column("status", sa.String(), nullable=False),
        sa.Column("last_success_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("last_error_code", sa.String(), nullable=True),
        sa.Column("revoked_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("job_id", sa.Uuid(), nullable=True),
        sa.Column("queued_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("version", sa.Integer(), nullable=False),
        sa.CheckConstraint(
            "status IN ('CONNECTED','PAUSED','REVOKED','ERROR')",
            name=op.f("ck_source_connection_status_valid"),
        ),
        sa.ForeignKeyConstraint(
            ["user_id"],
            ["app_user.id"],
            name=op.f("fk_source_connection_user_id_app_user"),
            ondelete="CASCADE",
        ),
        sa.PrimaryKeyConstraint("id", name=op.f("pk_source_connection")),
        sa.UniqueConstraint(
            "user_id",
            "source_type",
            "external_account_id",
            name=op.f("uq_source_connection_user_id"),
        ),
    )
    op.create_table(
        "source_credential",
        sa.Column("source_connection_id", sa.Uuid(), nullable=False),
        sa.Column("ciphertext", sa.LargeBinary(), nullable=False),
        sa.Column("nonce", sa.LargeBinary(), nullable=False),
        sa.Column("key_version", sa.Integer(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.ForeignKeyConstraint(
            ["source_connection_id"],
            ["source_connection.id"],
            name=op.f("fk_source_credential_source_connection_id_source_connection"),
            ondelete="CASCADE",
        ),
        sa.PrimaryKeyConstraint("source_connection_id", name=op.f("pk_source_credential")),
    )
    op.create_table(
        "intake_candidate",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("user_id", sa.Uuid(), nullable=False),
        sa.Column("source_connection_id", sa.Uuid(), nullable=True),
        sa.Column("source_type", sa.String(), nullable=False),
        sa.Column("external_account_id", sa.String(), nullable=False),
        sa.Column("external_record_id", sa.String(), nullable=True),
        sa.Column("source_version", sa.String(), nullable=False),
        sa.Column("candidate_type", sa.String(), nullable=False),
        sa.Column("status", sa.String(), nullable=False),
        sa.Column("original_text", sa.String(), nullable=False),
        sa.Column(
            "fields",
            sa.JSON().with_variant(postgresql.JSONB(astext_type=sa.Text()), "postgresql"),
            nullable=False,
        ),
        sa.Column(
            "field_changes",
            sa.JSON().with_variant(postgresql.JSONB(astext_type=sa.Text()), "postgresql"),
            nullable=False,
        ),
        sa.Column("target_task_id", sa.Uuid(), nullable=True),
        sa.Column("target_event_id", sa.Uuid(), nullable=True),
        sa.Column("version", sa.Integer(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.CheckConstraint(
            "target_task_id IS NULL OR target_event_id IS NULL",
            name=op.f("ck_intake_candidate_single_target"),
        ),
        sa.ForeignKeyConstraint(
            ["source_connection_id"],
            ["source_connection.id"],
            name=op.f("fk_intake_candidate_source_connection_id_source_connection"),
        ),
        sa.ForeignKeyConstraint(
            ["target_event_id"],
            ["fixed_event.id"],
            name=op.f("fk_intake_candidate_target_event_id_fixed_event"),
        ),
        sa.ForeignKeyConstraint(
            ["target_task_id"], ["task.id"], name=op.f("fk_intake_candidate_target_task_id_task")
        ),
        sa.ForeignKeyConstraint(
            ["user_id"],
            ["app_user.id"],
            name=op.f("fk_intake_candidate_user_id_app_user"),
            ondelete="CASCADE",
        ),
        sa.PrimaryKeyConstraint("id", name=op.f("pk_intake_candidate")),
        sa.UniqueConstraint(
            "user_id",
            "source_type",
            "external_account_id",
            "external_record_id",
            "source_version",
            name="uq_candidate_record_version",
        ),
    )
    op.create_index(
        "uq_candidate_accepted",
        "intake_candidate",
        ["user_id", "source_type", "external_account_id", "external_record_id"],
        unique=True,
        postgresql_where=sa.text("status='ACCEPTED'"),
        sqlite_where=sa.text("status='ACCEPTED'"),
    )
    op.create_index(
        "ix_candidate_owner_status",
        "intake_candidate",
        ["user_id", "status", "created_at"],
        unique=False,
    )
    op.create_table(
        "resource_attachment",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("resource_id", sa.Uuid(), nullable=False),
        sa.Column("version_no", sa.Integer(), nullable=False),
        sa.Column("created_by", sa.Uuid(), nullable=False),
        sa.Column("file_name", sa.String(), nullable=False),
        sa.Column("content_type", sa.String(), nullable=False),
        sa.Column("size_bytes", sa.Integer(), nullable=False),
        sa.Column("sha256", sa.String(), nullable=False),
        sa.Column("data", sa.LargeBinary(), nullable=True),
        sa.Column("expires_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("completed_at", sa.DateTime(timezone=True), nullable=True),
        sa.ForeignKeyConstraint(
            ["created_by"], ["app_user.id"], name=op.f("fk_resource_attachment_created_by_app_user")
        ),
        sa.ForeignKeyConstraint(
            ["resource_id"],
            ["resource.id"],
            name=op.f("fk_resource_attachment_resource_id_resource"),
            ondelete="CASCADE",
        ),
        sa.PrimaryKeyConstraint("id", name=op.f("pk_resource_attachment")),
        sa.UniqueConstraint(
            "resource_id", "version_no", name=op.f("uq_resource_attachment_resource_id")
        ),
    )


def downgrade() -> None:
    raise NotImplementedError("Forward-only migration: downgrade is not supported.")
