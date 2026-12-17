"""验证旧时段原地升级，尤其是旧取消记录不能被误投影成删除或完成。"""

from pathlib import Path
from runpy import run_path

import sqlalchemy as sa
from alembic.migration import MigrationContext
from alembic.operations import Operations


def test_private_session_state_upgrade_preserves_old_rows():
    versions = Path(__file__).parents[1] / "migrations" / "versions"
    migration = run_path(str(versions / "0013_private_session_state.py"))
    assert (
        migration["down_revision"]
        == run_path(str(versions / "0012_source_warnings.py"))["revision"]
    )
    with sa.create_engine("sqlite://").begin() as conn:
        conn.exec_driver_sql(
            "CREATE TABLE work_session (id INTEGER PRIMARY KEY, note TEXT, cancelled_at DATETIME)"
        )
        conn.exec_driver_sql(
            "INSERT INTO work_session VALUES (1, '草稿', NULL), (2, '旧备注', '2026-12-01')"
        )
        with Operations.context(MigrationContext.configure(conn)):
            migration["upgrade"]()
            assert conn.exec_driver_sql(
                "SELECT note, cancelled_at, is_locked, completed_at, deleted_at "
                "FROM work_session ORDER BY id"
            ).all() == [("草稿", None, 0, None, None), ("旧备注", "2026-12-01", 0, None, None)]
            conn.exec_driver_sql("INSERT INTO work_session (id) VALUES (3)")
            assert (
                conn.exec_driver_sql("SELECT is_locked FROM work_session WHERE id = 3").scalar_one()
                == 0
            )
