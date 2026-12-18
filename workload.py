"""工序类别 × 周的负荷统计与接单试算结果摘要。

周负荷按任务开始/结束时间的自然时长分摊到周一至周日。产能只使用调用方
明确传入的“每台设备每周可用工时”，不会把演示参数当成企业正式日历。
"""

from __future__ import annotations

from collections import defaultdict
from datetime import datetime, time, timedelta
from typing import Any, Mapping

try:
    from .validator import DataIndex, as_datetime, as_number, as_text, get_field, iso_time
except ImportError:
    from validator import DataIndex, as_datetime, as_number, as_text, get_field, iso_time


DEFAULT_WEEKLY_HOURS_PER_MACHINE = 120.0  # 20 小时/天 × 6 天，仅作可修改的演示口径
HIGH_LOAD_THRESHOLD = 0.9


def _week_start(value: datetime) -> datetime:
    monday = value.date() - timedelta(days=value.weekday())
    return datetime.combine(monday, time.min, tzinfo=value.tzinfo)


def _machine_group(
    row: Mapping[str, Any],
    index: DataIndex,
) -> str:
    machine_id = as_text(get_field(row, "machine_id"))
    machine = index.machines.get(machine_id, {})
    group = as_text(get_field(machine, "machine_group"))
    if group:
        return group

    order_id = as_text(get_field(row, "order_id"))
    operation_id = as_text(get_field(row, "operation_id"))
    product_id = as_text(get_field(row, "product_id"))
    operation = index.operation(order_id, operation_id, product_id)
    return as_text(get_field(operation, "machine_group")) or "未分类"


def _capacity_by_group(index: DataIndex) -> dict[str, int]:
    counts: dict[str, int] = defaultdict(int)
    for machine in index.machines.values():
        group = as_text(get_field(machine, "machine_group")) or "未分类"
        counts[group] += 1
    return dict(counts)


def _valid_interval(row: Mapping[str, Any]) -> tuple[datetime, datetime] | None:
    start = as_datetime(get_field(row, "start_time"))
    end = as_datetime(get_field(row, "end_time"))
    if not start or not end or end <= start:
        return None
    return start, end


def count_excluded_operations(schedule: list[dict[str, Any]] | None) -> int:
    """统计未计入周负荷的未安排、缺时间或无效时间行。"""
    return sum(_valid_interval(row) is None for row in schedule or [])


def build_weekly_load(
    schedule: list[dict[str, Any]],
    data: Mapping[str, Any] | Any,
    weekly_hours_per_machine: float | int | None = DEFAULT_WEEKLY_HOURS_PER_MACHINE,
) -> list[dict[str, Any]]:
    """返回按周、设备类别聚合的负荷和产能对比。

    ``weekly_hours_per_machine=0`` 表示只统计负荷、不计算负荷率。
    无法解析时间或没有具体设备区间的未安排行会被跳过；这些问题应由
    排产校验器单独报告。
    """
    hours_per_machine = as_number(weekly_hours_per_machine)
    if hours_per_machine is None or hours_per_machine < 0:
        raise ValueError("每台设备每周可用工时必须是大于等于 0 的数字。")

    index = DataIndex(data)
    machine_counts = _capacity_by_group(index)
    totals: dict[tuple[datetime, str], dict[str, Any]] = {}

    for row in schedule or []:
        interval = _valid_interval(row)
        if interval is None:
            continue
        start, end = interval

        group = _machine_group(row, index)
        order_id = as_text(get_field(row, "order_id"))
        operation_id = as_text(get_field(row, "operation_id"))
        cursor = start
        while cursor < end:
            week_start = _week_start(cursor)
            next_week = week_start + timedelta(days=7)
            segment_end = min(end, next_week)
            hours = (segment_end - cursor).total_seconds() / 3600
            key = (week_start, group)
            if key not in totals:
                totals[key] = {
                    "load_hours": 0.0,
                    "orders": set(),
                    "operations": set(),
                }
            item = totals[key]
            item["load_hours"] += hours
            if order_id:
                item["orders"].add(order_id)
            if order_id or operation_id:
                item["operations"].add((order_id, operation_id))
            cursor = segment_end

    result: list[dict[str, Any]] = []
    for (week_start, group), item in totals.items():
        machine_count = machine_counts.get(group, 0)
        capacity_hours = machine_count * hours_per_machine
        load_hours = item["load_hours"]

        if machine_count == 0:
            status = "missing_machines"
        elif hours_per_machine == 0:
            status = "unconfigured"
        elif load_hours > capacity_hours:
            status = "overload"
        elif load_hours >= capacity_hours * HIGH_LOAD_THRESHOLD:
            status = "high"
        else:
            status = "normal"

        utilization = load_hours / capacity_hours if capacity_hours > 0 else None
        overload_hours = max(0.0, load_hours - capacity_hours) if capacity_hours > 0 else None
        week_end = week_start.date() + timedelta(days=6)
        iso = week_start.isocalendar()
        result.append(
            {
                "week_start": week_start.date().isoformat(),
                "week_end": week_end.isoformat(),
                "week": f"{iso.year}-W{iso.week:02d}",
                "period": f"{week_start.date():%m/%d}–{week_end:%m/%d}",
                "machine_group": group,
                "load_hours": round(load_hours, 2),
                "machine_count": machine_count,
                "capacity_hours": round(capacity_hours, 2),
                "utilization": utilization,
                "overload_hours": round(overload_hours, 2) if overload_hours is not None else None,
                "status": status,
                "order_count": len(item["orders"]),
                "operation_count": len(item["operations"]),
            }
        )

    result.sort(key=lambda row: (row["week_start"], row["machine_group"]))
    return result


def summarize_trial(result: Any, order_id: str) -> dict[str, Any]:
    """提取试算订单的排产完成情况；不改变原计划。"""
    order_id = as_text(order_id)
    rows = [row for row in result if as_text(get_field(row, "order_id")) == order_id]
    scheduled = [
        row
        for row in rows
        if as_datetime(get_field(row, "start_time")) and as_datetime(get_field(row, "end_time"))
    ]
    ends = [as_datetime(get_field(row, "end_time")) for row in scheduled]
    latest_end = max(ends) if ends else None
    delays = [as_number(get_field(row, "delay_hours")) or 0 for row in rows]
    delay_hours = max(delays) if delays else 0.0
    new_late_orders = set(
        as_text(value) for value in (getattr(result, "new_late_orders", []) or [])
    )
    return {
        "found": bool(rows),
        "total_operations": len(rows),
        "scheduled_operations": len(scheduled),
        "latest_end": iso_time(latest_end) if latest_end else None,
        "delay_hours": round(max(delay_hours, 0.0), 2),
        "late": delay_hours > 0 or order_id in new_late_orders,
    }
