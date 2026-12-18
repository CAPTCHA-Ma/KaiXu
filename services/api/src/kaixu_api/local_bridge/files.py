"""按微信导出中的元数据匹配文件。临时文件、原子创建和取消都在本机完成。"""

import asyncio
import contextlib
import hashlib
import hmac
import os
import re
import tempfile
from pathlib import Path

from .protocol import Failure
from .providers import local_path


def valid_name(name):
    return (
        isinstance(name, str)
        and name not in ("", ".", "..")
        and len(name) <= 255
        and not name.endswith((" ", "."))
        and not re.search(r'[<>:"/\\|?*\x00-\x1f]', name)
        and not re.fullmatch(
            r"CON|PRN|AUX|NUL|CONIN\$|CONOUT\$|(?:COM|LPT)[0-9¹²³]",
            name.split(".")[0].rstrip(),
            re.I,
        )
    )


def add_digests(checks, item):
    # 同一文件的所有已知摘要均须匹配。
    for key, length in (("sha256", 64), ("md5", 32)):
        for name in (key, "file_" + key):
            value = item.get(name)
            if value is None:
                continue
            if (
                not isinstance(value, str)
                or not re.fullmatch(rf"[a-fA-F0-9]{{{length}}}", value)
                or checks.setdefault(key, value.lower()) != value.lower()
            ):
                raise Failure("FILE_INVALID", 409)


def expected(item):
    size = item.get("sizeBytes")
    if not valid_name(item.get("fileName")) or type(size) is not int or size < 0:
        raise Failure("FILE_INVALID", 409)
    checks = {}
    add_digests(checks, item)
    if not checks:
        raise Failure("FILE_INVALID", 409)
    return checks


def public_file(item):
    data = {k: item.get(k) for k in ("sourceAttachmentId", "fileName", "sizeBytes", "contentType")}
    if not isinstance(data["sourceAttachmentId"], str) or not data["sourceAttachmentId"]:
        raise Failure()
    try:
        expected(item)
        status = "AVAILABLE"
    except Failure:
        status = "UNVERIFIED"
    if item.get("missing"):
        status = "MISSING"
    if item.get("expired"):
        status = "EXPIRED"
    return {**data, "status": status}


def matching_names(root, name):
    if not root.is_dir() or root.is_symlink() or root.is_junction():
        raise Failure()
    result = []

    def failed(error):
        raise Failure()

    for parent, dirs, files in root.walk(on_error=failed, follow_symlinks=False):
        dirs[:] = [d for d in dirs if not (parent / d).is_junction()]
        if name in files:
            path = parent / name
            if (
                not path.is_file()
                or path.is_symlink()
                or not path.resolve().is_relative_to(root.resolve())
            ):
                raise Failure("FILE_INVALID", 409)
            result.append(path)
    return result


async def cached(path):
    with path.open("rb") as stream:
        while data := stream.read(65536):
            yield data
            await asyncio.sleep(0)


async def verify(chunks, stream, item, checks):
    hashes = {"sha256": hashlib.sha256()}
    if "md5" in checks:
        hashes["md5"] = hashlib.md5(usedforsecurity=False)
    count = 0
    async for chunk in chunks:
        count += len(chunk)
        if count > item["sizeBytes"]:
            return None
        if stream is not None:
            stream.write(chunk)
        for digest in hashes.values():
            digest.update(chunk)
    if count != item["sizeBytes"] or any(
        not hmac.compare_digest(hashes[key].hexdigest(), value) for key, value in checks.items()
    ):
        return None
    return hashes["sha256"].hexdigest()


async def receive(env, cmd, item, check_account):
    if item.get("expired"):
        raise Failure("FILE_EXPIRED", 409)
    checks = expected(item)
    name = item["fileName"]
    output = local_path(env.get("KAIXU_RECEIVE_DIR"))
    if not output.is_dir() or output.is_symlink() or output.is_junction():
        raise Failure()
    target = output / name
    if os.path.lexists(target):
        raise Failure("FILE_EXISTS", 409)
    location = env.get("KAIXU_WECHAT_CACHE")
    paths = []
    if location:
        root = local_path(location)
        paths = await asyncio.to_thread(matching_names, root, name)
    if not paths:
        if cmd.allow_ui_download:
            raise Failure()
        raise Failure("FILE_MISSING", 409)
    path = None
    try:
        matches = []
        for candidate in paths:
            if candidate.stat().st_size != item["sizeBytes"]:
                continue
            if await verify(cached(candidate), None, item, checks):
                matches.append(candidate)
        if len(matches) > 1:
            raise Failure("FILE_AMBIGUOUS", 409)
        if not matches:
            raise Failure("FILE_AMBIGUOUS" if len(paths) > 1 else "FILE_INVALID", 409)
        await check_account()
        chunks = cached(matches[0])
        with tempfile.NamedTemporaryFile(dir=output, delete=False, suffix=".part") as tmp:
            path = Path(tmp.name)
            async with contextlib.aclosing(chunks):
                digest = await verify(chunks, tmp, item, checks)
            if not digest:
                raise Failure("FILE_INVALID", 409)
            tmp.flush()
            os.fsync(tmp.fileno())
        await check_account()
        try:
            # 同卷硬链接以排他方式创建；不支持时安全失败。
            os.link(path, target)
        except FileExistsError:
            raise Failure("FILE_EXISTS", 409) from None
        return {
            "fileName": name,
            "sizeBytes": item["sizeBytes"],
            "sha256": digest,
            "status": "VERIFIED",
        }
    finally:
        if path is not None:
            path.unlink(missing_ok=True)
