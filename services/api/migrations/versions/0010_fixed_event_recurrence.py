"""为固定事件增加提醒、周规则与占位例外，旧记录保持一次性事件。"""

import sqlalchemy as sa
from alembic import op

revision = "0010_fixed_event_recurrence"
down_revision = "0009_invitation_membership"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("fixed_event", sa.Column("reminder_offset_minutes", sa.Integer()))
    op.add_column("fixed_event", sa.Column("repeat_weekdays", sa.JSON(none_as_null=True)))
    op.add_column("fixed_event", sa.Column("repeat_until", sa.Date()))
    op.add_column("fixed_event", sa.Column("series_id", sa.Uuid(), sa.ForeignKey("fixed_event.id")))
    op.add_column("fixed_event", sa.Column("original_date", sa.Date()))
    op.add_column(
        "fixed_event",
        sa.Column("is_override", sa.Boolean(), nullable=False, server_default=sa.false()),
    )
    op.add_column(
        "fixed_event",
        sa.Column("is_cancelled", sa.Boolean(), nullable=False, server_default=sa.false()),
    )
    op.create_check_constraint(
        "reminder_range", "fixed_event", "reminder_offset_minutes BETWEEN 0 AND 10080"
    )
    op.create_check_constraint(
        "rule_pair", "fixed_event", "(repeat_weekdays IS NULL) = (repeat_until IS NULL)"
    )
    op.create_check_constraint(
        "exception_identity",
        "fixed_event",
        "(NOT is_override AND series_id IS NULL AND original_date IS NULL AND NOT is_cancelled) OR "
        "(is_override AND series_id IS NOT NULL AND series_id <> id AND original_date IS NOT NULL "
        "AND repeat_until IS NULL)",
    )
    op.create_unique_constraint(
        "uq_fixed_event_occurrence", "fixed_event", ["series_id", "original_date"]
    )


def downgrade() -> None:
    raise NotImplementedError("仅支持向前迁移。")
