"""上海日历上的每周规则与例外。原定日只由原始开始时刻确定。"""

from datetime import date, datetime, timedelta

from kaixu_api.core.errors import AppError
from kaixu_api.core.pagination import SHANGHAI_TZ, as_utc
from kaixu_api.modules.scheduling.models import FixedEvent


def invalid(field: str, message: str) -> AppError:
    return AppError(
        status_code=400,
        code="VALIDATION_FAILED",
        title="Validation failed",
        detail=message,
        extra={"errors": [{"field": field, "message": message}]},
    )


def local_day(value: datetime) -> date:
    return as_utc(value).astimezone(SHANGHAI_TZ).date()


def validate_rule(start: datetime, weekdays: list[int] | None, until: date | None) -> None:
    if weekdays is None and until is None:
        return
    if not weekdays or not until:
        raise invalid("repeatUntil", "请同时提供或清空重复星期与结束日期。")
    first = local_day(start)
    if (until - first).days < min((day - first.isoweekday()) % 7 for day in weekdays):
        raise invalid("repeatUntil", "重复范围内至少需要一个有效课次。")


def ensure_occurrence(series: FixedEvent, day: date) -> None:
    if (
        not series.repeat_weekdays
        or not series.repeat_until
        or not local_day(series.starts_at) <= day <= series.repeat_until
        or day.isoweekday() not in series.repeat_weekdays
    ):
        raise invalid("originalDate", "原定日不是该系列的有效课次。")


def period(series: FixedEvent, day: date) -> tuple[datetime, datetime]:
    first = as_utc(series.starts_at)
    local_time = first.astimezone(SHANGHAI_TZ).time()
    start = as_utc(datetime.combine(day, local_time, SHANGHAI_TZ))
    return start, start + (as_utc(series.ends_at) - first)


def first_overlap(
    series: FixedEvent, excluded: set[date], start: datetime, end: datetime
) -> tuple[datetime, datetime] | None:
    """每条事件只报首个冲突；跳至窗口附近，跨夜课次也按原定开始日查例外。"""
    first = as_utc(series.starts_at)
    last = as_utc(series.ends_at)
    if not series.repeat_weekdays or not series.repeat_until:
        return (first, last) if not series.is_cancelled and first < end and last > start else None
    duration = last - first
    day = local_day(first if start <= last else start - duration)
    upper = min(series.repeat_until, local_day(end))
    while day <= upper:
        if day.isoweekday() in series.repeat_weekdays and day not in excluded:
            left, right = period(series, day)
            if left < end and right > start:
                return left, right
        if day == upper:
            break
        day += timedelta(days=1)
    return None
