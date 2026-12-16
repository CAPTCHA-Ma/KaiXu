"""仅显式启用的联调账号使用，所有数据均为合成样例。"""

import asyncio

from kaixu_api.modules.intake.schemas import SourceRecord


def is_simulated(account: str) -> bool:
    return account.startswith("kaixu-test:")


async def simulate(scope: dict[str, list[str]]) -> list[SourceRecord]:
    scenario = scope.get("scenario", ["ok"])
    if scenario == ["slow"]:
        await asyncio.sleep(5)
    elif scenario == ["unavailable"]:
        raise TimeoutError
    elif scenario == ["unauthorized"]:
        raise PermissionError
    elif scenario not in (["ok"], ["updated"]):
        raise ValueError("invalid TEST scenario")
    updated = scenario == ["updated"]
    title = "【测试】提交实验报告" + ("（延期）" if updated else "")
    return [
        SourceRecord(
            recordId="a1",
            version="2" if updated else "1",
            originalText=title + "，请阅读附件。",
            occurredAt="2031-05-01T09:00:00+08:00",
            attachments=[
                {
                    "sourceAttachmentId": "demo-file",
                    "fileName": "实验.pdf",
                    "contentType": "application/pdf",
                    "sizeBytes": 123,
                }
            ],
            fields={
                "title": title,
                "deadlineAt": "2031-05-05T18:00:00+08:00"
                if updated
                else "2031-05-03T18:00:00+08:00",
            },
        )
    ]
