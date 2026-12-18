"""任务阶段纯领域规则：顺序、依赖合法性与有向无环图（DAG）检测。"""

from __future__ import annotations

from collections import deque
from typing import Any

from kaixu_api.core.errors import AppError


def remove_deleted_dependencies(stages: list[dict[str, Any]], deleted_ids: set[str]) -> None:
    """仅清理本次删除的阶段引用，其他无效依赖仍交给 DAG 校验。"""
    if not deleted_ids:
        return
    for stage in stages:
        stage["dependsOn"] = [
            str(dep) for dep in (stage.get("dependsOn") or []) if str(dep) not in deleted_ids
        ]


def validate_stages_dag(stages: list[dict[str, Any]]) -> None:
    """校验任务阶段列表：ID 唯一、依赖均指向同任务内其他阶段、无自依赖且无环。"""
    ids: list[str] = []
    seen: set[str] = set()
    for idx, stage in enumerate(stages):
        sid = str(stage["id"])
        if sid in seen:
            raise AppError(
                status_code=400,
                code="VALIDATION_FAILED",
                title="Validation failed",
                detail="同一任务下存在重复的阶段 ID。",
                extra={"errors": [{"field": f"stages.{idx}.id", "message": "阶段 ID 不能重复。"}]},
            )
        seen.add(sid)
        ids.append(sid)

    indegree: dict[str, int] = {sid: 0 for sid in ids}
    outgoing: dict[str, list[str]] = {sid: [] for sid in ids}

    for idx, stage in enumerate(stages):
        sid = str(stage["id"])
        deps = stage.get("dependsOn") or []
        dep_seen: set[str] = set()
        for d_idx, dep_raw in enumerate(deps):
            dep = str(dep_raw)
            if dep == sid:
                raise AppError(
                    status_code=400,
                    code="VALIDATION_FAILED",
                    title="Validation failed",
                    detail="阶段不能依赖自身。",
                    extra={
                        "errors": [
                            {
                                "field": f"stages.{idx}.dependsOn.{d_idx}",
                                "message": "阶段不能依赖自身。",
                            }
                        ]
                    },
                )
            if dep not in seen:
                raise AppError(
                    status_code=400,
                    code="VALIDATION_FAILED",
                    title="Validation failed",
                    detail="阶段依赖目标不存在于当前任务中。",
                    extra={
                        "errors": [
                            {
                                "field": f"stages.{idx}.dependsOn.{d_idx}",
                                "message": "依赖的阶段 ID 不存在。",
                            }
                        ]
                    },
                )
            if dep in dep_seen:
                continue
            dep_seen.add(dep)
            outgoing[dep].append(sid)
            indegree[sid] += 1

    queue = deque([sid for sid, deg in indegree.items() if deg == 0])
    visited = 0
    while queue:
        node = queue.popleft()
        visited += 1
        for nxt in outgoing[node]:
            indegree[nxt] -= 1
            if indegree[nxt] == 0:
                queue.append(nxt)

    if visited != len(ids):
        raise AppError(
            status_code=400,
            code="VALIDATION_FAILED",
            title="Validation failed",
            detail="阶段依赖存在循环，请调整依赖关系后重试。",
            extra={
                "errors": [
                    {
                        "field": "dependencies",
                        "message": "阶段依赖构成循环（STAGE_DEPENDENCY_CYCLE）。",
                    }
                ]
            },
        )
