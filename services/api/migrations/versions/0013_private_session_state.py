"""保留既有取消语义，独立保存锁定、完成与删除状态。"""

import sqlalchemy as sa
from alembic import op

revision = "0013_private_session_state"
down_revision = "0012_source_warnings"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column(
        "work_session",
        sa.Column("is_locked", sa.Boolean(), nullable=False, server_default=sa.false()),
    )
    op.add_column("work_session", sa.Column("completed_at", sa.DateTime(timezone=True)))
    op.add_column("work_session", sa.Column("deleted_at", sa.DateTime(timezone=True)))


def downgrade() -> None:
    raise NotImplementedError("仅支持向前迁移。")
