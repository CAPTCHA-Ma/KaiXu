"""Explicitly seed local synthetic data, restart this stack, and verify all stores."""

import hashlib
import secrets
import subprocess
import time
from pathlib import Path
from uuid import uuid4

import httpx

HERE = Path(__file__).resolve().parent
STACK = [
    "docker",
    "compose",
    "--env-file",
    str(HERE / ".env.persistent"),
    "-f",
    str(HERE / "compose.persistent.yml"),
]
BASE = "/api/v1"


def redis(*args):
    return subprocess.check_output(
        [*STACK, "exec", "-T", "redis", "redis-cli", "--raw", *args], text=True
    ).strip()


def main():
    nonce = uuid4().hex
    account = {
        "deviceId": str(uuid4()),
        "email": f"persistence-{nonce}@example.test",
        "password": "Test9!" + secrets.token_hex(20),
    }
    title = "持久化验证-" + nonce[:10]
    workspace, task, resource = (str(uuid4()) for _ in range(3))
    key = "kaixu:persistence:" + nonce
    payload = ("KaiXu persistence " + nonce).encode()
    sha = hashlib.sha256(payload).hexdigest()
    with httpx.Client(
        base_url="http://127.0.0.1:8000", timeout=30, trust_env=False
    ) as api:

        def post(path, body):
            response = api.post(
                BASE + path, json=body, headers={"Idempotency-Key": str(uuid4())}
            )
            if not response.is_success:
                raise RuntimeError(
                    (path, response.status_code, response.json().get("code"))
                )
            return response.json()

        registered = post("/auth/register", dict(account, displayName="存储验证"))
        api.headers["Authorization"] = "Bearer " + registered["accessToken"]
        post("/workspaces", {"id": workspace, "kind": "PROJECT", "name": title})
        post("/tasks", {"id": task, "workspaceId": workspace, "title": title})
        post(
            f"/workspaces/{workspace}/resources",
            {"id": resource, "name": title, "kind": "ATTACHMENT"},
        )
        path = f"/resources/{resource}/attachments"
        slot = post(
            path + ":presign",
            {
                "fileName": "probe.txt",
                "contentType": "text/plain",
                "sizeBytes": len(payload),
                "sha256": sha,
            },
        )
        assert api.put(slot["uploadUrl"], content=payload).status_code == 204
        attachment = slot["attachmentId"]
        post(path + "/1:complete", {"attachmentId": attachment, "sha256": sha})
        assert redis("SET", key, nonce) == "OK"

        def verify():
            assert (
                api.get(BASE + f"/tasks/{task}").raise_for_status().json()["title"]
                == title
            )
            assert redis("GET", key) == nonce
            url = (
                api.get(BASE + f"/attachments/{attachment}/download-url")
                .raise_for_status()
                .json()["downloadUrl"]
            )
            data = api.get(url).raise_for_status().content
            assert data == payload
            print(
                "PASS",
                task,
                key,
                attachment,
                hashlib.sha256(data).hexdigest(),
                flush=True,
            )

        verify()
        time.sleep(2)
        subprocess.run([*STACK, "restart"], check=True)
        for _ in range(100):
            try:
                if api.get(BASE + "/readyz", timeout=3).status_code == 200:
                    break
            except httpx.HTTPError:
                pass
            time.sleep(2)
        else:
            raise TimeoutError("API restart")
        verify()
        api.headers.pop("Authorization")
        login = post("/auth/login", account)
        assert login["user"]["id"] == registered["user"]["id"]
        print("PASS login after restart", title)


if __name__ == "__main__":
    main()
