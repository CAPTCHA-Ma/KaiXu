"""One-use invitations, including the exact membership established by redemption."""

import sqlalchemy as sa
from alembic import op

revision = "0004_project_invitation"
down_revision = "0003_tasks_and_sync_tables"


def upgrade() -> None:
    op.create_table(
        "project_invitation",
        sa.Column("id", sa.Uuid(), primary_key=True),
        sa.Column(
            "workspace_id",
            sa.Uuid(),
            sa.ForeignKey("workspace.id", ondelete="CASCADE"),
            nullable=False,
        ),
        sa.Column("inviter_user_id", sa.Uuid(), sa.ForeignKey("app_user.id"), nullable=False),
        sa.Column("token_hash", sa.LargeBinary(32), nullable=False, unique=True),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("expires_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("accepted_by", sa.Uuid(), sa.ForeignKey("app_user.id")),
        sa.Column("membership_id", sa.Uuid(), sa.ForeignKey("workspace_member.id")),
        sa.Column("accepted_at", sa.DateTime(timezone=True)),
        sa.Column("revoked_by", sa.Uuid(), sa.ForeignKey("app_user.id")),
        sa.Column("revoked_at", sa.DateTime(timezone=True)),
        sa.CheckConstraint("length(token_hash) = 32", name="token_hash_len"),
        sa.CheckConstraint("expires_at > created_at", name="expiry"),
        sa.CheckConstraint(
            "(accepted_at IS NULL AND accepted_by IS NULL AND membership_id IS NULL) OR "
            "(accepted_at IS NOT NULL AND accepted_by IS NOT NULL AND membership_id IS NOT NULL "
            "AND revoked_at IS NULL)",
            name="acceptance",
        ),
        sa.CheckConstraint("(revoked_at IS NULL) = (revoked_by IS NULL)", name="revocation"),
    )
    op.create_index(
        "ix_project_invitation_workspace_id_id", "project_invitation", ["workspace_id", "id"]
    )


def downgrade() -> None:
    raise NotImplementedError("Forward-only migration: downgrade is not supported.")
