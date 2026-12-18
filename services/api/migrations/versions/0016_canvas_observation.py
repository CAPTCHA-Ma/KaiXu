"""本人 Canvas 的最近成功观察及上游限流截止时间。旧来源均为 NULL。"""

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects.postgresql import JSONB

revision = "0016_canvas_observation"
down_revision = "0015_scrub_source_content"
branch_labels = None
depends_on = None


def upgrade():
    data = sa.JSON().with_variant(JSONB(), "postgresql")
    op.add_column("source_connection", sa.Column("canvas_observation", data, nullable=True))
    op.add_column(
        "source_connection", sa.Column("retry_after_at", sa.DateTime(timezone=True), nullable=True)
    )


def downgrade():
    op.drop_column("source_connection", "retry_after_at")
    op.drop_column("source_connection", "canvas_observation")
