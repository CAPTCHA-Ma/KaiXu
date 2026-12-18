"""PostgreSQL and private attachment backup; restore only into fresh targets."""

import argparse
import asyncio
import hashlib
import json
import os
import subprocess
from pathlib import Path
from uuid import uuid4

import asyncpg
from sqlalchemy.engine import make_url

from kaixu_api.core.config import get_settings
from kaixu_api.modules.resources.objects import client, transfer

OBJECTS = """SELECT DISTINCT object_key, size_bytes, sha256
 FROM resource_attachment WHERE object_key IS NOT NULL ORDER BY object_key"""


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def check(data, size, expected):
    if len(data) != size or hashlib.sha256(data).hexdigest() != expected:
        raise ValueError("Attachment integrity check failed")


def pg(tool, url, container, stream, *flags):
    # Container mode uses the local PostgreSQL socket; no password in argv.
    cmd = ["docker", "exec", "-i", container] if container else []
    env = os.environ.copy()
    if not container:
        env.update(PGHOST=url.host or "localhost", PGPORT=str(url.port or 5432))
        if url.password:
            env["PGPASSWORD"] = url.password
    cmd += [tool, "--no-password", "-U", url.username, "-d", url.database, *flags]
    subprocess.run(
        cmd, check=True, env=env, **({"stdout": stream} if tool == "pg_dump" else {"stdin": stream})
    )


async def connect(url):
    return await asyncpg.connect(
        url.set(drivername="postgresql").render_as_string(hide_password=False)
    )


async def backup(folder, settings, container=None):
    url = make_url(settings.database_url)
    folder.mkdir(mode=0o700)
    dump = folder / "database.dump"
    db = await connect(url)
    try:
        async with db.transaction(isolation="repeatable_read", readonly=True):
            snapshot = await db.fetchval("SELECT pg_export_snapshot()")
            with dump.open("xb") as stream:
                await asyncio.to_thread(
                    pg, "pg_dump", url, container, stream, "-Fc", f"--snapshot={snapshot}"
                )
            objects = [list(row) for row in await db.fetch(OBJECTS)]
    finally:
        await db.close()
    for index, (key, size, expected) in enumerate(objects):
        data = transfer(settings, key, size)
        check(data, size, expected)
        (folder / f"{index}.blob").write_bytes(data)
    # Write the manifest only after every payload has been verified.
    (folder / "manifest.json").write_text(
        json.dumps({"version": 1, "dump": digest(dump), "objects": objects}), encoding="utf8"
    )
    print(f"Backup verified: {len(objects)} objects")


async def restore(folder, settings, container=None):
    manifest = json.loads((folder / "manifest.json").read_text(encoding="utf8"))
    dump = folder / "database.dump"
    if manifest["version"] != 1 or digest(dump) != manifest["dump"]:
        raise ValueError("Database archive integrity check failed")
    objects = manifest["objects"]
    for i, (_, size, expected) in enumerate(objects):
        check((folder / f"{i}.blob").read_bytes(), size, expected)

    suffix = uuid4().hex
    name = "restore_" + suffix
    bucket = "kaixu-restore-" + suffix
    source = make_url(settings.database_url)
    target = source.set(database=name)
    admin = await connect(source.set(database="postgres"))
    try:
        await admin.execute(f'CREATE DATABASE "{name}" TEMPLATE template0')
    finally:
        await admin.close()
    print(f"Isolated database: {name}")
    with dump.open("rb") as stream:
        pg(
            "pg_restore",
            target,
            container,
            stream,
            "--no-owner",
            "--no-acl",
            "--single-transaction",
        )
    db = await connect(target)
    try:
        if [list(row) for row in await db.fetch(OBJECTS)] != objects:
            raise ValueError("Restored object references differ from manifest")
        revision = await db.fetchval("SELECT version_num FROM alembic_version")
        users = await db.fetchval("SELECT count(*) FROM app_user")
    finally:
        await db.close()
    if objects:
        dest = settings.model_copy(update={"s3_bucket": bucket})
        with client(dest) as storage:
            options = (
                {}
                if dest.s3_region == "us-east-1"
                else {"CreateBucketConfiguration": {"LocationConstraint": dest.s3_region}}
            )
            storage.create_bucket(Bucket=bucket, **options)
        print(f"Isolated bucket: {bucket}")
        for i, (key, size, expected) in enumerate(objects):
            transfer(dest, key, size, (folder / f"{i}.blob").read_bytes())
            check(transfer(dest, key, size), size, expected)
    print(f"Restore verified: schema={revision}, users={users}, objects={len(objects)}")
    return name, bucket


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["backup", "restore"])
    parser.add_argument("folder", type=Path)
    parser.add_argument("--container", help="Postgres container serving KAIXU_DATABASE_URL")
    args = parser.parse_args()
    asyncio.run(
        (backup if args.action == "backup" else restore)(
            args.folder, get_settings(), args.container
        )
    )
