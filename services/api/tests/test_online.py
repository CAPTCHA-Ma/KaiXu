"""在线操作端到端测试。"""

import base64
from hashlib import sha256
from uuid import uuid4

import httpx

BASE = "/api/v1"
START = "2031-05-01T09:00:00+08:00"
END = "2031-05-01T10:00:00+08:00"


def keyed(h):
    return {**h, "Idempotency-Key": str(uuid4())}


async def test_devices_and_draft(api_client, register_user):
    c = api_client
    h = (await register_user("draft@example.com"))["headers"]
    assert (await c.get(BASE + "/version")).json()["buildVersion"]
    assert "scopes" in (await c.get(BASE + "/sync/status", headers=h)).json()
    t = str(uuid4())
    op = {
        "type": "TASK_CREATE",
        "entityId": t,
        "operationId": str(uuid4()),
        "payload": {"title": "draft"},
    }
    r = await c.post(BASE + "/sync/resolve", headers=h, json={"operations": [op]})
    assert r.json()["results"][0]["status"] == "APPLIED", r.text
    item = {"taskId": t, "startsAt": START, "endsAt": END, "id": str(uuid4())}
    path = BASE + "/work-sessions:accept-draft"
    r = await c.post(
        path, headers=keyed(h), json={"sessions": [item, {**item, "id": str(uuid4())}]}
    )
    assert r.status_code == 409, r.text
    k = keyed(h)
    r = await c.post(path, headers=k, json={"sessions": [item]})
    assert r.status_code == 200, r.text
    assert (await c.post(path, headers=k, json={"sessions": [item]})).json() == r.json()
    change = {
        "id": item["id"],
        "taskId": t,
        "update": {"baseVersion": 1, "startsAt": END, "endsAt": "2031-05-01T11:00:00+08:00"},
    }
    added = {**item, "id": str(uuid4())}
    body = {"changes": [change], "taskVersions": {t: 1}, "sessions": [added]}
    stale = await c.post(path, headers=keyed(h), json={**body, "taskVersions": {t: 2}})
    assert stale.status_code == 409
    overlap = {**added, "startsAt": END, "endsAt": "2031-05-01T10:30:00+08:00"}
    rejected = await c.post(path, headers=keyed(h), json={**body, "sessions": [overlap]})
    assert rejected.status_code == 409
    retry_key = keyed(h)
    ok = await c.post(path, headers=retry_key, json=body)
    assert ok.status_code == 200, ok.text
    assert (await c.post(path, headers=retry_key, json=body)).json() == ok.json()
    assert [row["version"] for row in ok.json()["items"]] == [2, 1]
    remove = {**change, "update": {"baseVersion": 2, "action": "REMOVE"}}
    removed = await c.post(
        path, headers=keyed(h), json={"changes": [remove], "taskVersions": {t: 1}}
    )
    assert removed.status_code == 200, removed.text
    device = (await c.get(BASE + "/devices", headers=h)).json()["items"][0]
    assert device["current"]
    assert (await c.delete(BASE + "/devices/" + device["deviceId"], headers=h)).status_code == 204
    assert (await c.get(BASE + "/devices", headers=h)).status_code == 401


async def test_manual_and_timetable(api_client, register_user):
    c = api_client
    h = (await register_user("manual@example.com"))["headers"]
    other = (await register_user("other-manual@example.com"))["headers"]
    k = keyed(h)
    url = BASE + "/sources:manual-paste"
    r = await c.post(url, json={"text": "reading"}, headers=k)
    assert r.status_code == 201, r.text
    assert (await c.post(url, json={"text": "reading"}, headers=k)).json() == r.json()
    assert (await c.post(url, json={"text": "other"}, headers=k)).status_code == 409
    path = BASE + "/candidates/" + r.json()["id"]
    assert (await c.get(path, headers=other)).status_code == 404
    assert (await c.get(path, headers=h)).json()["originalText"] == "reading"
    ignored = await c.post(path + ":ignore", headers=keyed(h), json={"candidateVersion": 1})
    assert ignored.status_code == 200, ignored.text
    url = BASE + "/timetable:import"
    data = {"csvText": f"recordId,title,startsAt,endsAt\n1,Math,{START},{END}"}
    preview = await c.post(url, headers=h, json=data)
    assert preview.status_code == 200, preview.text
    assert not (await c.get(BASE + "/candidates?status=PENDING", headers=h)).json()["items"]
    data["confirm"] = True
    candidate = (await c.post(url, headers=h, json=data)).json()["items"][0]
    assert (await c.post(url, headers=h, json=data)).json()["items"][0] == candidate
    result = await c.post(
        BASE + "/candidates/" + candidate["id"] + ":accept",
        headers=keyed(h),
        json={"candidateVersion": 1, "targetType": "EVENT", "fields": candidate["fields"]},
    )
    assert result.status_code == 200, result.text
    data["csvText"] = data["csvText"].replace("Math", "English")
    update = (await c.post(url, headers=h, json=data)).json()["items"][0]
    assert update["type"] == "FIELD_CHANGE"
    decision = await c.post(
        BASE + "/candidates/" + update["id"] + "/field-decisions",
        headers=keyed(h),
        json={"candidateVersion": 1, "targetVersion": 1, "decisions": {"title": "ACCEPT"}},
    )
    assert decision.status_code == 200, decision.text
    event = await c.get(BASE + "/events/" + result.json()["event"]["id"], headers=h)
    assert event.json()["title"] == "English", event.text


async def test_source(api_app, api_client, register_user, monkeypatch):
    c = api_client
    h = (await register_user("source@example.com"))["headers"]
    settings = api_app.state.settings
    settings.source_endpoints = {"CANVAS": "https://example.com"}
    settings.credential_master_key = base64.b64encode(b"a" * 32).decode()

    def adapter(request):
        assert request.headers["Authorization"] == "Bearer secret"
        return httpx.Response(
            200, json=[{"recordId": "one", "version": "1", "fields": {"title": "assignment"}}]
        )

    client = httpx.AsyncClient
    monkeypatch.setattr(
        "kaixu_api.jobs.retrieve.httpx.AsyncClient",
        lambda **kwargs: client(transport=httpx.MockTransport(adapter), **kwargs),
    )
    data = {
        "sourceType": "CANVAS",
        "externalAccountId": "student",
        "displayName": "work",
        "credential": "secret",
    }
    r = await c.post(BASE + "/sources", headers=h, json=data)
    assert r.status_code == 201 and "secret" not in r.text, r.text
    url = BASE + "/sources/" + r.json()["id"]
    assert len((await c.get(BASE + "/sources", headers=h)).json()["items"]) == 1
    assert (await c.patch(url, json={"displayName": "new"}, headers=h)).json()[
        "displayName"
    ] == "new"
    assert (await c.post(url + ":pause", headers=h)).json()["status"] == "PAUSED"
    assert (await c.post(url + ":retrieve", headers=h)).status_code == 409
    assert (await c.post(url + ":resume", headers=h)).json()["status"] == "CONNECTED"
    assert (await c.post(url + ":retrieve", headers=h)).status_code == 202
    assert (await c.get(url + "/status", headers=h)).json()["lastSuccessAt"]
    items = (await c.get(BASE + "/candidates?sourceId=" + r.json()["id"], headers=h)).json()[
        "items"
    ]
    assert items[0]["title"] == "assignment"
    assert (await c.post(url + ":revoke", headers=h)).json()["status"] == "REVOKED"
    assert (await c.post(url + ":retrieve", headers=h)).status_code == 409


async def test_attachments(api_client, register_user):
    c = api_client
    h = (await register_user("file@example.com"))["headers"]
    other = (await register_user("other-file@example.com"))["headers"]
    wid, rid = str(uuid4()), str(uuid4())
    await c.post(
        BASE + "/workspaces", headers=keyed(h), json={"id": wid, "kind": "COURSE", "name": "test"}
    )
    r = await c.post(
        BASE + "/workspaces/" + wid + "/resources",
        headers=keyed(h),
        json={"id": rid, "name": "file", "kind": "ATTACHMENT"},
    )
    assert r.status_code == 201, r.text
    path = BASE + "/resources/" + rid + "/attachments"
    data = {
        "fileName": "计划.txt",
        "contentType": "text/plain",
        "sizeBytes": 3,
        "sha256": sha256(b"abc").hexdigest(),
    }
    assert (
        await c.post(path + ":presign", headers=h, json={**data, "sizeBytes": 20971521})
    ).status_code == 413
    r = await c.post(path + ":presign", headers=h, json=data)
    assert r.status_code == 200, r.text
    upload = r.json()["uploadUrl"]
    done = {"attachmentId": r.json()["attachmentId"], "sha256": data["sha256"]}
    assert (await c.put(upload, headers=h, content=b"bad")).status_code == 409
    assert (await c.post(path + "/1:complete", headers=h, json=done)).status_code == 409
    assert (await c.put(upload, headers=h, content=b"abc")).status_code == 204
    assert (await c.post(path + "/1:complete", headers=h, json=done)).status_code == 200
    k = keyed(h)
    restored = await c.post(path + "/1:restore", headers=k)
    assert restored.json()["versionNo"] == 2, restored.text
    assert (await c.post(path + "/1:restore", headers=k)).json() == restored.json()
    assert (await c.post(path + "/1:complete", headers=h, json=done)).status_code == 200
    history = (await c.get(path, headers=h)).json()
    assert history["currentAttachmentId"] == restored.json()["attachmentId"]
    assert len(history["items"]) == 2
    link = BASE + "/attachments/" + history["currentAttachmentId"] + "/download-url"
    assert (await c.get(link, headers=other)).status_code == 404
    download = (await c.get(link, headers=h)).json()["downloadUrl"]
    assert (await c.get(download, headers=other)).status_code == 404
    assert (await c.get(download, headers=h)).content == b"abc"
