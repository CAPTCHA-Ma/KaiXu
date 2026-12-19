"""Back up the local persistent stack outside Docker; keep all completed sets."""

import argparse
import asyncio
import json
import os
import subprocess
from datetime import datetime
from pathlib import Path

from dotenv import dotenv_values
from kaixu_api.core.config import Settings
from kaixu_api.recovery import backup, digest, restore

HERE = Path(__file__).resolve().parent
ROOT = Path(os.environ["LOCALAPPDATA"]) / "KaiXu" / "Backups"
POSTGRES = "kaixu-persistent-postgres-1"
REDIS = "kaixu-persistent-redis-1"


def docker(*args):
    return subprocess.check_output(
        ["docker", *args],
        creationflags=subprocess.CREATE_NO_WINDOW,
        stderr=subprocess.STDOUT,
    )


def settings():
    env = dotenv_values(HERE / ".env.persistent")
    os.environ.update(
        AWS_ACCESS_KEY_ID="kaixu",
        AWS_SECRET_ACCESS_KEY=env["OBJECT_SECRET"],
        AWS_REQUEST_CHECKSUM_CALCULATION="when_required",
    )
    return Settings(
        _env_file=None,
        database_url=f"postgresql+asyncpg://kaixu:{env['PG_SECRET']}@127.0.0.1:15432/kaixu",
        s3_bucket="kaixu-private",
        s3_endpoint="http://127.0.0.1:18333",
        s3_region="us-east-1",
    )


async def run(daily=False):
    ROOT.mkdir(parents=True, exist_ok=True)
    now = datetime.now()
    if daily and any(ROOT.glob(now.strftime("%Y%m%d-*") + "/complete.json")):
        return
    folder = ROOT / now.strftime("%Y%m%d-%H%M%S-%f")
    await backup(folder, settings(), POSTGRES)
    rdb = folder / "redis.rdb"
    tmp = f"/tmp/{folder.name}.rdb"
    try:
        docker("exec", REDIS, "redis-cli", "--rdb", tmp)
        docker("exec", REDIS, "redis-check-rdb", tmp)
        docker("cp", f"{REDIS}:{tmp}", str(rdb))
    finally:
        docker("exec", REDIS, "rm", "-f", tmp)
    record = {
        "redis_sha256": digest(rdb),
        "manifest_sha256": digest(folder / "manifest.json"),
    }
    marker = folder / "complete.tmp"
    marker.write_text(json.dumps(record), encoding="utf8")
    marker.rename(folder / "complete.json")
    print(folder)


async def recover(folder):
    meta = json.loads((folder / "complete.json").read_text(encoding="utf8"))
    if (
        digest(folder / "redis.rdb") != meta["redis_sha256"]
        or digest(folder / "manifest.json") != meta["manifest_sha256"]
    ):
        raise ValueError("Backup integrity check failed")
    return await restore(folder, settings(), POSTGRES)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--daily", action="store_true")
    mode.add_argument("--restore", type=Path)
    args = parser.parse_args()
    try:
        asyncio.run(recover(args.restore) if args.restore else run(args.daily))
    except Exception as exc:
        ROOT.mkdir(parents=True, exist_ok=True)
        with (ROOT / "errors.log").open("a", encoding="utf8") as log:
            print(datetime.now().isoformat(), type(exc).__name__, file=log)
        raise
