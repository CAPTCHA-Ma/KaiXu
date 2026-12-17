"""确认旧上传与旧恢复记录原样保留，不从相同内容猜测来源。"""

from pathlib import Path

import sqlalchemy as sa
from alembic.migration import MigrationContext
from alembic.operations import Operations
from alembic.script import ScriptDirectory


def test_single_chain_and_nullable_restore_origin():
    scripts = ScriptDirectory(str(Path(__file__).parents[1] / "migrations"))
    assert len(scripts.get_heads()) == 1
    revision = scripts.get_revision("0014_attachment_restored_from")
    assert revision.down_revision == "0013_private_session_state"
    with sa.create_engine("sqlite://").begin() as conn:
        conn.exec_driver_sql(
            "CREATE TABLE resource_attachment (version_no INTEGER PRIMARY KEY, data BLOB)"
        )
        conn.exec_driver_sql(
            "INSERT INTO resource_attachment VALUES (1, x'41'), (2, x'42'), (3, x'41')"
        )
        with Operations.context(MigrationContext.configure(conn)):
            revision.module.upgrade()
            assert conn.exec_driver_sql(
                "SELECT version_no, data, restored_from_version_no FROM resource_attachment "
                "ORDER BY version_no"
            ).all() == [(1, b"A", None), (2, b"B", None), (3, b"A", None)]
            revision.module.downgrade()
            assert conn.exec_driver_sql(
                "SELECT * FROM resource_attachment ORDER BY version_no"
            ).all() == [(1, b"A"), (2, b"B"), (3, b"A")]
