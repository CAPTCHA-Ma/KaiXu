"""Add private stage_ids binding list to work_session."""

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects import postgresql

revision = "0020_work_session_stage_ids"
down_revision = "0019_source_canvas_url"
branch_labels = None
depends_on = None


def upgrade() -> None:
    dialect = op.get_bind().dialect.name
    default_expr = sa.text("'[]'::jsonb") if dialect == "postgresql" else sa.text("'[]'")
    op.add_column(
        "work_session",
        sa.Column(
            "stage_ids",
            sa.JSON().with_variant(postgresql.JSONB(astext_type=sa.Text()), "postgresql"),
            nullable=False,
            server_default=default_expr,
        ),
    )


def downgrade() -> None:
    op.drop_column("work_session", "stage_ids")
