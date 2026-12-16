"""最近一次成功拉取的 Canvas 降级计数，旧连接保持 NULL。"""

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects.postgresql import JSONB

revision = "0012_source_warnings"
down_revision = "0010_fixed_event_recurrence"
branch_labels = None
depends_on = None


def upgrade() -> None:
    data = sa.JSON().with_variant(JSONB(), "postgresql")
    op.add_column("source_connection", sa.Column("warnings", data, nullable=True))


def downgrade() -> None:
    op.drop_column("source_connection", "warnings")
