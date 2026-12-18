from pathlib import Path
from runpy import run_path

import sqlalchemy as sa
from alembic.migration import MigrationContext
from alembic.operations import Operations


def test_archived_workspace_can_upgrade_and_keep_its_link():
    versions = Path(__file__).parents[1] / "migrations" / "versions"
    migration = run_path(str(versions / "0017_workspace_details.py"))
    assert (
        migration["down_revision"]
        == run_path(str(versions / "0016_canvas_observation.py"))["revision"]
    )
    with sa.create_engine("sqlite://").begin() as conn:
        conn.exec_driver_sql(
            "CREATE TABLE workspace (id INTEGER PRIMARY KEY, linked_course_id TEXT, status TEXT)"
        )
        conn.exec_driver_sql("INSERT INTO workspace VALUES (1, 'course', 'ARCHIVED')")
        with Operations.context(MigrationContext.configure(conn)):
            migration["upgrade"]()
            assert conn.exec_driver_sql("SELECT * FROM workspace").one() == (
                1,
                "course",
                "ARCHIVED",
                None,
            )
            conn.exec_driver_sql("UPDATE workspace SET details = '{}', status = 'ACTIVE'")
            migration["downgrade"]()
            assert conn.exec_driver_sql("SELECT * FROM workspace").one() == (1, "course", "ACTIVE")
