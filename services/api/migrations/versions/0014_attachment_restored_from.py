"""记录本次恢复直接选择的版本，既有版本不推测来源。"""

import sqlalchemy as sa
from alembic import op

revision = "0014_attachment_restored_from"
down_revision = "0013_private_session_state"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column(
        "resource_attachment", sa.Column("restored_from_version_no", sa.Integer(), nullable=True)
    )


def downgrade() -> None:
    op.drop_column("resource_attachment", "restored_from_version_no")
