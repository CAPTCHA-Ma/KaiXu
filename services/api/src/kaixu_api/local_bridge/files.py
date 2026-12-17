"""按平台和可信元数据匹配文件。临时文件、原子创建和取消都在本机完成。"""

import asyncio
import contextlib
import hashlib
import hmac
import os
import re
import stat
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
    # 历史、get_msg 与文件定位结果的摘要都是约束，后一个不能覆盖前一个。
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


def expected(item, platform, *, trusted_qq=False):
    size = item.get("sizeBytes")
    if not valid_name(item.get("fileName")) or type(size) is not int or size < 0:
        raise Failure("FILE_INVALID", 409)
    checks = {}
    add_digests(checks, item)
    if platform == "QQ" and trusted_qq:
        return checks
    if not checks or (platform == "QQ" and "sha256" not in checks):
        raise Failure("FILE_INVALID", 409)
    return checks


def public_file(item, platform, *, trusted_qq=False):
    data = {k: item.get(k) for k in ("sourceAttachmentId", "fileName", "sizeBytes", "contentType")}
    if not isinstance(data["sourceAttachmentId"], str) or not data["sourceAttachmentId"]:
        raise Failure()
    try:
        expected(item, platform, trusted_qq=trusted_qq)
        status = "AVAILABLE"
    except Failure:
        status = "UNVERIFIED"
    if item.get("missing"):
        status = "MISSING"
    if item.get("expired"):
        status = "EXPIRED"
    return {**data, "status": status}


def checked_qq_path(value, *, root=None):
    """先按字面限制访问范围，再逐层检查，禁止经父目录或重解析点跨界。"""
    if not isinstance(value, str) or value.replace("\\", "/").startswith("//"):
        raise Failure("FILE_INVALID", 409)
    path = Path(value)
    if (
        not path.is_absolute()
        or any(not valid_name(part) for part in path.parts[1:])
        or (root is not None and root not in path.parents)
    ):
        raise Failure("FILE_INVALID", 409)
    if os.name == "nt":
        import ctypes

        if ctypes.windll.kernel32.GetDriveTypeW(path.anchor) != 3:
            raise Failure("FILE_INVALID", 409)
    try:
        for part in (*reversed(path.parents), path):
            info = part.lstat()
            if (
                stat.S_ISLNK(info.st_mode)
                or getattr(info, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT
                or part.is_junction()
            ):
                raise Failure("FILE_INVALID", 409)
        if root is None:
            if not stat.S_ISDIR(info.st_mode):
                raise Failure("FILE_INVALID", 409)
        elif (
            not stat.S_ISREG(info.st_mode)
            or info.st_nlink != 1
            or root.resolve(strict=True) not in path.resolve(strict=True).parents
        ):
            raise Failure("FILE_INVALID", 409)
        return path
    except (OSError, ValueError, RuntimeError):
        raise Failure("FILE_INVALID", 409) from None


async def qq_cached(root, value, size):
    path = checked_qq_path(value, root=root)
    try:
        before = path.stat()
        if before.st_size != size:
            raise Failure("FILE_INVALID", 409)
        flags = getattr(os, "O_NOFOLLOW", 0) | getattr(os, "O_NONBLOCK", 0)
        with open(path, "rb", opener=lambda p, mode: os.open(p, mode | flags)) as stream:
            opened = os.fstat(stream.fileno())
            current = checked_qq_path(value, root=root).stat()
            if (
                not os.path.samestat(before, opened)
                or not os.path.samestat(current, opened)
                or opened.st_size != size
            ):
                raise Failure("FILE_INVALID", 409)
            while data := stream.read(65536):
                yield data
                await asyncio.sleep(0)
    except OSError:
        raise Failure("FILE_INVALID", 409) from None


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


async def visible_download(env, item, root):
    # 只对用户已指定的前台微信进程、唯一且可见的下载按钮调用 Invoke。
    # UI 缺少可核实的文件元数据时不进行任何操作。
    if os.name != "nt" or not env.get("KAIXU_WECHAT_VISIBLE_PID", "").isdigit():
        raise Failure()
    system = Path(os.environ["SystemRoot"])
    program = system / "System32/WindowsPowerShell/v1.0/powershell.exe"
    script = Path(__file__).with_name("receive.ps1")
    if not script.is_file():
        raise Failure()
    child_env = {
        "SystemRoot": str(system),
        "WINDIR": str(system),
        "TEMP": tempfile.gettempdir(),
        "TMP": tempfile.gettempdir(),
        "KX_PID": env["KAIXU_WECHAT_VISIBLE_PID"],
        "KX_NAME": item["fileName"],
        "KX_SIZE": str(item["sizeBytes"]),
    }
    process = await asyncio.create_subprocess_exec(
        str(program),
        "-NoProfile",
        "-NonInteractive",
        "-File",
        str(script),
        env=child_env,
        stdout=asyncio.subprocess.DEVNULL,
        stderr=asyncio.subprocess.DEVNULL,
        creationflags=0x08000000,
    )
    try:
        code = await asyncio.wait_for(process.wait(), timeout=10)
    finally:
        if process.returncode is None:
            process.kill()
            await process.wait()
    if code == 2:
        raise Failure("FILE_AMBIGUOUS", 409)
    if code:
        raise Failure()
    for _ in range(30):
        await asyncio.sleep(1)
        paths = await asyncio.to_thread(matching_names, root, item["fileName"])
        if any(p.stat().st_size == item["sizeBytes"] for p in paths):
            return paths
    raise Failure("FILE_MISSING", 409)


async def receive(env, platform, provider, cmd, item, check_account):
    if item.get("expired"):
        raise Failure("FILE_EXPIRED", 409)
    qq = platform == "QQ"
    checks = expected(item, platform, trusted_qq=qq and provider.trusted_files)
    name = item["fileName"]
    output = local_path(env.get("KAIXU_RECEIVE_DIR"))
    if qq:
        output = checked_qq_path(str(output))
    elif not output.is_dir() or output.is_symlink() or output.is_junction():
        raise Failure()
    target = output / name
    if os.path.lexists(target):
        raise Failure("FILE_EXISTS", 409)
    location = env.get(f"KAIXU_{platform}_CACHE")
    paths = []
    cache = None
    if qq and provider.cache_dir:
        cache = checked_qq_path(provider.cache_dir)
        if output.is_relative_to(cache) or cache.is_relative_to(output):
            raise Failure("FILE_INVALID", 409)
        await check_account()
        current = await provider.confirm_file(cmd, item)
        add_digests(checks, current)
    elif location and (not qq or "sha256" in checks):
        # 旧 QQ 缓存依赖按名称查找，仍须独立 SHA-256，不能用长度替代。
        root = local_path(location)
        paths = await asyncio.to_thread(matching_names, root, name)
        if not paths and platform == "WECHAT" and cmd.allow_ui_download:
            await check_account()
            paths = await visible_download(env, item, root)
    if not paths and platform == "WECHAT":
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
        if paths and not matches:
            raise Failure("FILE_AMBIGUOUS" if len(paths) > 1 else "FILE_INVALID", 409)
        await check_account()
        if matches:
            chunks = cached(matches[0])
        else:
            data = await provider.locate_file(cmd, item)
            add_digests(checks, data)
            await check_account()
            chunks = (
                qq_cached(cache, data.get("file"), item["sizeBytes"])
                if cache is not None
                else provider.download(data)
            )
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
