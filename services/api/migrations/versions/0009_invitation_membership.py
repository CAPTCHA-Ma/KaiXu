"""兼容已执行旧版功能分支 0004 至 0008 的数据库。"""

from alembic import op

revision = "0009_invitation_membership"
down_revision = "0008_online"
branch_labels = None
depends_on = None


def upgrade() -> None:
    # master 和新建库已包含此列。旧库只绑定接受时实际存在的资格，绝不匹配再次加入的资格。
    op.execute("""
    DO $migration$
    BEGIN
      IF NOT EXISTS (
        SELECT 1 FROM pg_attribute WHERE attrelid = 'project_invitation'::regclass
          AND attname = 'membership_id' AND NOT attisdropped
      ) THEN
        ALTER TABLE project_invitation ADD COLUMN membership_id uuid
          REFERENCES workspace_member(id);
        UPDATE project_invitation i SET membership_id = (
          SELECT m.id FROM workspace_member m
          WHERE m.workspace_id=i.workspace_id AND m.user_id=i.accepted_by
            AND m.joined_at <= i.accepted_at AND (m.left_at IS NULL OR m.left_at > i.accepted_at)
          ORDER BY m.joined_at DESC LIMIT 1
        ) WHERE i.accepted_at IS NOT NULL;
        -- 无法还原历史资格时保留原始记录，接受逻辑会拒绝该令牌。新写入必须绑定资格。
        ALTER TABLE project_invitation ADD CONSTRAINT ck_project_invitation_acceptance
          CHECK ((accepted_at IS NULL AND accepted_by IS NULL AND membership_id IS NULL) OR
            (accepted_at IS NOT NULL AND accepted_by IS NOT NULL AND membership_id IS NOT NULL
             AND revoked_at IS NULL)) NOT VALID;
        IF NOT EXISTS (SELECT 1 FROM project_invitation
                       WHERE accepted_at IS NOT NULL AND membership_id IS NULL) THEN
          ALTER TABLE project_invitation VALIDATE CONSTRAINT ck_project_invitation_acceptance;
        END IF;
        CREATE INDEX IF NOT EXISTS ix_project_invitation_workspace_id_id
          ON project_invitation (workspace_id, id);
      END IF;
    END $migration$;
    """)


def downgrade() -> None:
    raise NotImplementedError("Forward-only migration: downgrade is not supported.")
