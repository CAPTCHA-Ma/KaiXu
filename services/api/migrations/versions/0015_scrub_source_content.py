"""清除来源候选及审核快照中的历史签名。不可逆，不更改审核版本或归属。"""

import sqlalchemy as sa
from alembic import op
from sqlalchemy.dialects.postgresql import JSONB

from kaixu_api.modules.intake.privacy import scrub

revision = "0015_scrub_source_content"
down_revision = "0014_attachment_restored_from"
branch_labels = None
depends_on = None


def upgrade():
    conn = op.get_bind()
    data = sa.JSON().with_variant(JSONB(), "postgresql")
    candidates = sa.table(
        "intake_candidate",
        sa.column("id", sa.Uuid()),
        sa.column("source_type", sa.String()),
        sa.column("original_text", sa.String()),
        sa.column("fields", data),
        sa.column("field_changes", data),
    )
    receipts = sa.table(
        "online_receipt",
        sa.column("user_id", sa.Uuid()),
        sa.column("key", sa.Uuid()),
        sa.column("result", sa.JSON()),
    )
    sources = ("CANVAS", "WECHAT", "QQ")
    query = sa.select(candidates).where(candidates.c.source_type.in_(sources))
    for row in conn.execute(query.execution_options(yield_per=100)).mappings():
        original = {k: row[k] for k in ("original_text", "fields", "field_changes")}
        clean = scrub(original)
        if clean != original:
            conn.execute(candidates.update().where(candidates.c.id == row.id).values(**clean))
    query = sa.select(receipts).where(receipts.c.result["sourceType"].as_string().in_(sources))
    for row in conn.execute(query.execution_options(yield_per=100)).mappings():
        if not isinstance(row.result, dict) or "candidateId" not in row.result:
            continue
        clean = scrub(row.result)
        if clean != row.result:
            conn.execute(
                receipts.update()
                .where(receipts.c.user_id == row.user_id, receipts.c.key == row.key)
                .values(result=clean)
            )


def downgrade():
    raise NotImplementedError("已移除的签名不可恢复。")
