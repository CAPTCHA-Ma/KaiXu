"""Preserve existing BYTEA payloads and allow S3-backed versions."""

import sqlalchemy as sa
from alembic import op

revision = "0018_attachment_object"
down_revision = "0017_workspace_details"


def upgrade() -> None:
    op.create_index(
        "ix_source_pending_job",
        "source_connection",
        ["queued_at", "id"],
        postgresql_where=sa.text("job_id IS NOT NULL"),
        sqlite_where=sa.text("job_id IS NOT NULL"),
    )
    op.add_column("resource_attachment", sa.Column("object_key", sa.String(), nullable=True))


def downgrade() -> None:
    raise RuntimeError("Restore the pre-upgrade backup to avoid losing S3 references")
