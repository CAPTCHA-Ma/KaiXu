"""Pin a Canvas origin to new connections. Existing sources use deployment defaults."""

import sqlalchemy as sa
from alembic import op

revision = "0019_source_canvas_url"
down_revision = "0018_attachment_object"


def upgrade() -> None:
    op.add_column("source_connection", sa.Column("canvas_url", sa.String(), nullable=True))


def downgrade() -> None:
    raise RuntimeError("Restore the pre-upgrade backup to preserve Canvas token origins")
