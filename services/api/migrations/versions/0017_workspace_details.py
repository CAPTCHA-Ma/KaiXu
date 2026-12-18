"""Keep course and project profiles in the versioned workspace record."""

import sqlalchemy as sa
from alembic import op

revision = "0017_workspace_details"
down_revision = "0016_canvas_observation"


def upgrade() -> None:
    op.add_column("workspace", sa.Column("details", sa.JSON(none_as_null=True), nullable=True))


def downgrade() -> None:
    op.drop_column("workspace", "details")
