"""最小可用初始排产器。

规则：
- 按交期升序安排订单（params["priority_first"]=True 时先看优先级）；
- 每单按工艺路线的 sequence 顺序安排；
- 工序必须在前道完成后开始；
- 设备、人员同一时间只能执行一个任务；
- 校验设备加工类别、人员技能/等级和明确的停机区间；
- 普通任务从 schedule_start 开始寻找最早可行空档，按设备连续可用估算。

这是队友 scheduler.py 尚未提交时的备用实现。后续可保留 generate_schedule 接口，
将内部算法替换为刘的版本，页面和校验/重排模块不需要重写。
"""

from __future__ import annotations

from collections import defaultdict
from datetime import datetime, timedelta
from typing import Any, Mapping

try:
    from .replan import _add_busy, _greedy_place, _render_task
    from .validator import (
        DataIndex,
        as_datetime,
        as_number,
        as_text,
        extract_downtime,
        get_field,
        iso_time,
    )
except ImportError:
    from replan import _add_busy, _greedy_place, _render_task
    from validator import (
        DataIndex,
        as_datetime,
        as_number,
        as_text,
        extract_downtime,
        get_field,
        iso_time,
    )


class SchedulerError(ValueError):
    pass


def default_schedule_start() -> datetime:
    now = datetime.now().replace(minute=0, second=0, microsecond=0)
    return now + timedelta(hours=1)


def _schedule_start(params: Mapping[str, Any]) -> datetime:
    raw = params.get("schedule_start") or params.get("replan_time") or params.get("baseline_time")
    value = as_datetime(raw)
    if raw and not value:
        raise SchedulerError("排产开始时间格式不正确。")
    return value or default_schedule_start()


def _order_sort_key(row: Mapping[str, Any], priority_first: bool) -> tuple[Any, ...]:
    due = as_datetime(get_field(row, "due_date")) or datetime.max
    order_id = as_text(get_field(row, "order_id"))
    priority = as_number(get_field(row, "priority")) or 0
    if priority_first:
        return (-priority, due, order_id)
    return (due, -priority, order_id)


def generate_schedule(data: Any, params: Mapping[str, Any] | None = None) -> list[dict[str, Any]]:
    params = dict(params or {})
    index = DataIndex(data)
    start_time = _schedule_start(params)
    version = as_text(params.get("version")) or "v1"
    selected_ids = {as_text(value) for value in params.get("order_ids", []) if as_text(value)}
    priority_first = bool(params.get("priority_first", False))

    machine_busy: dict[str, list[tuple[datetime, datetime, str]]] = defaultdict(list)
    worker_busy: dict[str, list[tuple[datetime, datetime, str]]] = defaultdict(list)
    machine_downtime: dict[str, list[tuple[datetime, datetime, str]]] = defaultdict(list)
    worker_downtime: dict[str, list[tuple[datetime, datetime, str]]] = defaultdict(list)
    for interval in extract_downtime(None, data):
        target = machine_downtime if interval["resource_type"] == "machine" else worker_downtime
        target[interval["resource_id"]].append(
            (interval["start"], interval["end"], interval["reason"])
        )

    order_rows = list(index.order_rows)
    if selected_ids:
        order_rows = [row for row in order_rows if as_text(get_field(row, "order_id")) in selected_ids]
    order_rows.sort(key=lambda row: _order_sort_key(row, priority_first))

    output: list[dict[str, Any]] = []
    for order_row in order_rows:
        order_id = as_text(get_field(order_row, "order_id"))
        if not order_id:
            raise SchedulerError("订单表存在空的订单/生产编号，请先填充或取消合并单元格。")
        product_id = index.product_id(order_id, order_row)
        due = index.due_date(order_id, order_row)
        route = index.route(order_id, product_id)
        customer_order_id = as_text(get_field(order_row, "customer_order_id"))
        production_id = as_text(get_field(order_row, "production_id")) or order_id

        if not route:
            output.append(
                {
                    "order_id": order_id,
                    "production_id": production_id,
                    "customer_order_id": customer_order_id,
                    "product_id": product_id,
                    "operation_id": "NO_ROUTE",
                    "sequence": 0,
                    "machine_id": "",
                    "worker_id": "",
                    "start_time": None,
                    "end_time": None,
                    "due_date": iso_time(due) if due else None,
                    "delay_hours": 0,
                    "status": "无法安排",
                    "version": version,
                    "note": f"产品 {product_id or '(空)'} 没有工艺路线。",
                }
            )
            continue

        predecessor_end: datetime | None = None
        blocked_reason = ""
        for operation in route:
            operation_id = as_text(get_field(operation, "operation_id"))
            if not operation_id:
                continue
            sequence = index.sequence(order_row, operation)
            row = dict(order_row)
            row.update(
                {
                    "operation_id": operation_id,
                    "sequence": sequence,
                    "status": "未开始",
                    "due_date": get_field(order_row, "due_date"),
                }
            )
            duration = index.duration_hours(row, operation, order_id)
            task = {
                "row": row,
                "order_id": order_id,
                "production_id": production_id,
                "customer_order_id": customer_order_id,
                "operation_id": operation_id,
                "product_id": product_id,
                "operation": operation,
                "sequence": sequence,
                "start": None,
                "end": None,
                "original_start": None,
                "machine_id": "",
                "worker_id": "",
                "duration": duration,
                "due": due,
                "status": "未开始",
                "note": "",
                "urgent": False,
                "cancelled": False,
            }

            if blocked_reason:
                reason = f"前道工序未完成安排：{blocked_reason}"
                output.append(
                    _render_task(
                        task,
                        start=None,
                        end=None,
                        machine_id="",
                        worker_id="",
                        status="无法安排",
                        note=reason,
                        version=version,
                    )
                )
                continue

            earliest = max(start_time, predecessor_end or start_time)
            context = {
                "data": data,
                "index": index,
                "baseline": start_time,
                "earliest_start": earliest,
                "predecessor_end": predecessor_end,
                "event": {},
                "machine_busy": machine_busy,
                "worker_busy": worker_busy,
                "downtime": machine_downtime,
                "worker_downtime": worker_downtime,
                "failed_machine": "",
                "prefer_alternative_machines": False,
                "fixed_tasks": [],
                "version": version,
            }
            try:
                assignment = _greedy_place(task, context)
                start = as_datetime(assignment.get("start_time"))
                end = as_datetime(assignment.get("end_time"))
                machine_id = as_text(assignment.get("machine_id"))
                worker_id = as_text(assignment.get("worker_id"))
                if not start or not end or end <= start:
                    raise SchedulerError("排产器返回了非法时间。")
                if start < earliest:
                    raise SchedulerError("排产器把工序安排到了前道完成或计划开始时间之前。")
                if not machine_id or not worker_id:
                    raise SchedulerError("排产器未返回设备或人员。")
            except Exception as exc:
                blocked_reason = str(exc) or exc.__class__.__name__
                output.append(
                    _render_task(
                        task,
                        start=None,
                        end=None,
                        machine_id="",
                        worker_id="",
                        status="无法安排",
                        note=blocked_reason,
                        version=version,
                    )
                )
                continue

            output.append(
                _render_task(
                    task,
                    start=start,
                    end=end,
                    machine_id=machine_id,
                    worker_id=worker_id,
                    status="未开始",
                    note="",
                    version=version,
                )
            )
            key = f"{order_id}/{operation_id}"
            _add_busy(machine_busy, machine_id, start, end, key)
            _add_busy(worker_busy, worker_id, start, end, key)
            predecessor_end = end

    output.sort(
        key=lambda row: (
            as_text(get_field(row, "order_id")),
            as_number(get_field(row, "sequence")) or 0,
            as_text(get_field(row, "operation_id")),
        )
    )
    return output
