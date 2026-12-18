"""手动复现四课二十请求。临时自签证书只对本测试专用的 HTTPS 客户端受信。"""

import asyncio
import ipaddress
import socket
import ssl
import tempfile
from datetime import UTC, datetime, timedelta
from pathlib import Path
from time import perf_counter
from unittest.mock import patch

import httpx
import uvicorn
from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from fastapi import FastAPI, Request

from kaixu_api.jobs import canvas

HOST = "127.0.0.1"


def tls(directory):
    key = ec.generate_private_key(ec.SECP256R1())
    name = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, HOST)])
    now = datetime.now(UTC)
    cert = (
        x509.CertificateBuilder()
        .subject_name(name)
        .issuer_name(name)
        .public_key(key.public_key())
        .serial_number(x509.random_serial_number())
        .not_valid_before(now - timedelta(minutes=1))
        .not_valid_after(now + timedelta(hours=1))
        .add_extension(
            x509.SubjectAlternativeName([x509.IPAddress(ipaddress.ip_address(HOST))]),
            critical=False,
        )
        .sign(key, hashes.SHA256())
    )
    pem = serialization.Encoding.PEM
    private, public = directory / "key.pem", directory / "cert.pem"
    private.write_bytes(
        key.private_bytes(pem, serialization.PrivateFormat.PKCS8, serialization.NoEncryption())
    )
    public.write_bytes(cert.public_bytes(pem))
    return str(private), str(public)


async def benchmark():
    app = FastAPI()
    ports = []
    running = peak = 0

    @app.get("/api/v1/{path:path}")
    async def serve(path: str, request: Request):
        nonlocal running, peak
        ports.append(request.client.port)
        running += 1
        peak = max(peak, running)
        await asyncio.sleep(0.1)
        running -= 1
        course = path.split("/")[-1]
        return {"id": course, "name": "demo"} if course.isdigit() else []

    async def active():
        return True

    with tempfile.TemporaryDirectory() as tmp, socket.socket() as sock:
        private, public = tls(Path(tmp))
        config = uvicorn.Config(
            app,
            ssl_keyfile=private,
            ssl_certfile=public,
            lifespan="off",
            access_log=False,
            log_level="error",
        )
        server = uvicorn.Server(config)
        sock.bind((HOST, 0))
        origin = f"https://{HOST}:{sock.getsockname()[1]}"
        task = asyncio.create_task(server.serve(sockets=[sock]))
        try:
            async with asyncio.timeout(5):
                while not server.started:
                    await asyncio.sleep(0.01)
            baseline = None
            for workers in (1, 4):
                ports.clear()
                peak = 0
                context = ssl.create_default_context(cafile=public)
                limits = httpx.Limits(
                    max_connections=4, max_keepalive_connections=4, keepalive_expiry=30
                )
                async with httpx.AsyncClient(verify=context, trust_env=False, limits=limits) as c:
                    start = perf_counter()
                    with patch.object(canvas, "CANVAS_CONCURRENCY", workers):
                        records = await canvas.fetch_canvas(
                            c, origin, {"courseIds": ["4", "3", "2", "1"]}, {}, active, []
                        )
                    elapsed = perf_counter() - start
                assert len(ports) == 20 and len(set(ports)) == peak == workers
                assert len(records) == 4 and (baseline is None or records == baseline)
                baseline = records
                print(
                    f"requests={len(ports)} peak={peak} connections={len(set(ports))} "
                    f"elapsed={elapsed:.3f}s"
                )
        finally:
            server.should_exit = True
            await task


if __name__ == "__main__":
    asyncio.run(benchmark())
