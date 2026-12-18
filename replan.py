"""紧急插单与设备故障动态重排。

核心原则：
1. 已完成、进行中或在重排基准时间前已经开工的任务保持不动；
2. 紧急插单时，未开工任务重新安排，紧急订单优先；
3. 设备故障时，只移动受影响任务及其后续工序，其他未开工任务保持原位；
4. 固定任务和未受影响任务继续占用设备、人员；
5. 新计划必须经过 validator 校验，无法安排的工序写明原因。

刘的 scheduler 尚未交付时，使用本文件内的临时贪心安置器完成独立测试。
正式接入时可通过 params["place_task"] 注入刘的设备/人员/空档查询函数，
不需要修改紧急插单和故障处理的主流程。
"""

from __future__ import annotations

from collections import defaultdict
from copy import deepcopy
from datetime import datetime
from typing import Any, Callable, Mapping

try:  # 支持包导入和直接脚本导入
    from .validator import (
        DataIndex,
        as_datetime,
        as_number,
        as_records,
        as_text,
        extract_downtime,
        get_field,
        is_cancelled_status,
        is_fixed_status,
        is_unscheduled_status,
        iso_time,
        late_order_ids,
        validate_schedule,
    )
except ImportError:
    from validator import (
        DataIndex,
        as_datetime,
        as_number,
        as_records,
        as_text,
        extract_downtime,
        get_field,
        is_cancelled_status,
        is_fixed_status,
        is_unscheduled_status,
        iso_time,
        late_order_ids,
        validate_schedule,
    )


class ReplanError(ValueError):
    """事件字段不完整或无法执行重排；页面应显示中文原因并保留原计划。"""


class ReplanResult(list):
    """新排产行列表，同时携带校验、变化和无法安排信息。"""

    def __init__(
        self,
        rows: list[dict[str, Any]],
        *,
        issues: Any,
        unassigned: list[dict[str, Any]],
        changes: list[dict[str, Any]],
        original: list[dict[str, Any]],
        message: str,
        original_issues: Any = None,
    ):
        super().__init__(rows)
        self.issues = issues
        self.validation = issues
        self.unassigned = unassigned
        self.changes = changes
        self.original = original
        self.message = message
        before_late = late_order_ids(original_issues) if original_issues is not None else set()
        self.new_late_orders = sorted(late_order_ids(issues) - before_late)

    @property
    def schedule(self) -> "ReplanResult":
        return self

    @property
    def success(self) -> bool:
        return not self.unassigned and self.issues.ok

    @property
    def ok(self) -> bool:
        return self.success

    def to_dict(self) -> dict[str, Any]:
        return {
            "success": self.success,
            "message": self.message,
            "schedule": list(self),
            "unassigned": self.unassigned,
            "changes": self.changes,
            "new_late_orders": self.new_late_orders,
            "validation": self.issues.to_dict(),
        }


# ---------------------------------------------------------------------------
# 事件解析
# ---------------------------------------------------------------------------

def _event_type(event: Mapping[str, Any]) -> str:
    raw = as_text(event.get("type") or event.get("event_type") or event.get("event")).lower()
    if any(word in raw for word in ("urgent", "insert", "rush", "紧急", "插单", "加单")):
        return "urgent"
    if any(word in raw for word in ("failure", "fault", "down", "break", "故障", "维修", "停机")):
        return "failure"
    if as_text(get_field(event, "machine_id")) and (
        get_field(event, "start_time") or get_field(event, "fault_start")
    ):
        return "failure"
    if get_field(event, "product_id") or get_field(event, "order_id"):
        return "urgent"
    raise ReplanError("无法识别重排事件类型，请使用 urgent_order 或 machine_failure。")


def _baseline(event: Mapping[str, Any], params: Mapping[str, Any]) -> datetime:
    raw = (
        params.get("replan_time")
        or params.get("baseline_time")
        or event.get("replan_time")
        or event.get("baseline_time")
        or event.get("重排基准时间")
    )
    value = as_datetime(raw)
    if raw is not None and not value:
        raise ReplanError("重排基准时间格式不正确。")
    return value or datetime.now()


def _urgent_orders(event: Mapping[str, Any]) -> list[dict[str, Any]]:
    raw_orders = event.get("orders")
    if isinstance(raw_orders, list):
        orders = [dict(row) for row in raw_orders if isinstance(row, Mapping)]
    else:
        nested = event.get("order") or event.get("urgent_order") or event.get("new_order")
        orders = [dict(nested)] if isinstance(nested, Mapping) else [dict(event)]

    required = ("order_id", "product_id", "quantity", "due_date")
    for order in orders:
        missing = [name for name in required if not as_text(get_field(order, name)) and name != "quantity"]
        if missing:
            raise ReplanError("紧急订单缺少必要字段：" + "、".join(missing) + "。")
        if as_number(get_field(order, "quantity")) is None:
            raise ReplanError("紧急订单数量必须是数字。")
        if not as_datetime(get_field(order, "due_date")):
            raise ReplanError("紧急订单交期格式不正确。")
    if not orders:
        raise ReplanError("紧急插单事件中没有订单。")
    return orders


def _fault_interval(event: Mapping[str, Any]) -> tuple[str, datetime, datetime]:
    nested = event.get("fault") or event.get("downtime")
    source = dict(nested) if isinstance(nested, Mapping) else event
    machine_id = as_text(get_field(source, "machine_id"))
    start = as_datetime(
        get_field(
            source,
            "start_time",
            get_field(source, "fault_start", get_field(source, "downtime_start")),
        )
    )
    end = as_datetime(
        get_field(
            source,
            "end_time",
            get_field(source, "fault_end", get_field(source, "downtime_end")),
        )
    )
    if not machine_id:
        raise ReplanError("设备故障事件缺少 machine_id。")
    if not start or not end:
        raise ReplanError("设备故障事件缺少合法的开始或结束时间。")
    if end <= start:
        raise ReplanError("故障结束时间必须晚于开始时间。")
    return machine_id, start, end


# ---------------------------------------------------------------------------
# 任务状态与占用
# ---------------------------------------------------------------------------

def _make_task(row: Mapping[str, Any], index: DataIndex, urgent: bool = False) -> dict[str, Any]:
    order_id = as_text(get_field(row, "order_id"))
    operation_id = as_text(get_field(row, "operation_id"))
    product_id = as_text(get_field(row, "product_id")) or index.product_id(order_id, row)
    operation = index.operation(order_id, operation_id, product_id)
    if not operation and operation_id:
        operation = {"operation_id": operation_id}
    start = as_datetime(get_field(row, "start_time"))
    end = as_datetime(get_field(row, "end_time"))
    duration = index.duration_hours(row, operation, order_id)
    due = index.due_date(order_id, row)
    order_row = index.order(order_id)
    production_id = as_text(get_field(row, "production_id")) or as_text(
        get_field(order_row, "production_id")
    )
    customer_order_id = as_text(get_field(row, "customer_order_id")) or as_text(
        get_field(order_row, "customer_order_id")
    )
    return {
        "row": dict(row),
        "order_id": order_id,
        "production_id": production_id,
        "customer_order_id": customer_order_id,
        "operation_id": operation_id,
        "product_id": product_id,
        "operation": operation,
        "sequence": index.sequence(row, operation),
        "start": start,
        "end": end,
        "original_start": start,
        "original_end": end,
        "machine_id": as_text(get_field(row, "machine_id")),
        "worker_id": as_text(get_field(row, "worker_id")),
        "duration": duration,
        "due": due,
        "status": get_field(row, "status"),
        "note": as_text(get_field(row, "note")),
        "urgent": urgent,
        "cancelled": is_cancelled_status(get_field(row, "status")),
    }


def _is_fixed(task: Mapping[str, Any], baseline: datetime) -> bool:
    if task["cancelled"]:
        return True
    if is_fixed_status(task["status"]):
        return True
    if is_unscheduled_status(task["status"]):
        return False
    return bool(task["start"] and task["start"] < baseline)


def _add_busy(
    busy: dict[str, list[tuple[datetime, datetime, str]]],
    resource_id: str,
    start: datetime | None,
    end: datetime | None,
    key: str,
) -> None:
    if resource_id and start and end and end > start:
        busy[resource_id].append((start, end, key))


def _has_overlap(
    start: datetime,
    end: datetime,
    intervals: list[tuple[datetime, datetime, Any]],
) -> bool:
    return any(start < other_end and end > other_start for other_start, other_end, *_ in intervals)


def _predecessor_map(tasks: list[dict[str, Any]], index: DataIndex) -> dict[tuple[str, str], tuple[str, str] | None]:
    by_order: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for task in tasks:
        by_order[task["order_id"]].append(task)

    result: dict[tuple[str, str], tuple[str, str] | None] = {}
    for order_id, order_tasks in by_order.items():
        route = index.route(order_id, order_tasks[0]["product_id"])
        if route:
            previous: tuple[str, str] | None = None
            route_ids = [as_text(get_field(op, "operation_id")) for op in route]
            for operation_id in route_ids:
                result[(order_id, operation_id)] = previous
                previous = (order_id, operation_id)
        else:
            ordered = sorted(order_tasks, key=lambda t: (t["sequence"], t["original_start"] or datetime.min))
            previous = None
            for task in ordered:
                result[(order_id, task["operation_id"])] = previous
                previous = (order_id, task["operation_id"])
    return result


# ---------------------------------------------------------------------------
# 临时贪心安置器（可被刘的算法适配器替换）
# ---------------------------------------------------------------------------

def _candidate_machines(
    task: Mapping[str, Any],
    index: DataIndex,
    failed_machine: str = "",
    prefer_alternative: bool = False,
) -> list[str]:
    operation = task["operation"]
    allowed = {
        item.strip().lower()
        for item in re_split(get_field(operation, "allowed_machines"))
        if item.strip()
    }
    if index.machines:
        candidates = list(index.machines)
    else:
        candidates = []
    if allowed:
        candidates.extend(sorted(allowed))
    if task["machine_id"]:
        candidates.append(task["machine_id"])
    # 去重并保持顺序。
    candidates = list(dict.fromkeys(mid for mid in candidates if mid))
    candidates = [mid for mid in candidates if index.machine_can(mid, operation) is not False]
    if allowed:
        candidates = [mid for mid in candidates if mid.lower() in allowed]

    current = task["machine_id"]
    if prefer_alternative and failed_machine:
        candidates.sort(key=lambda mid: (mid == failed_machine, mid == current, mid))
    else:
        candidates.sort(key=lambda mid: (mid != current, mid))
    return candidates


def re_split(value: Any) -> list[str]:
    import re

    if value is None:
        return []
    return re.split(r"[,，、;；/|]+", str(value))


def _candidate_workers(task: Mapping[str, Any], index: DataIndex) -> list[str]:
    operation = task["operation"]
    if index.workers:
        candidates = [
            worker_id
            for worker_id in index.workers
            if index.worker_can(worker_id, operation) is not False
        ]
    elif task["worker_id"]:
        candidates = [task["worker_id"]]
    else:
        candidates = []
    current = task["worker_id"]
    candidates.sort(key=lambda wid: (wid != current, wid))
    return candidates


def _greedy_place(
    task: Mapping[str, Any],
    context: Mapping[str, Any],
) -> dict[str, Any]:
    index: DataIndex = context["index"]
    baseline: datetime = context["baseline"]
    earliest: datetime = context["earliest_start"]
    machine_busy = context["machine_busy"]
    worker_busy = context["worker_busy"]
    downtime = context["downtime"]
    worker_downtime = context.get("worker_downtime", {})
    failed_machine = context.get("failed_machine", "")
    prefer_alternative = bool(context.get("prefer_alternative_machines"))

    if task["duration"] is None or task["duration"] <= 0:
        raise ReplanError("无法确定加工工时，请检查开始/结束时间或工艺工时。")

    machines = _candidate_machines(task, index, failed_machine, prefer_alternative)
    if not machines:
        raise ReplanError("没有符合该工序设备能力的可用设备。")
    workers = _candidate_workers(task, index)
    if not workers:
        raise ReplanError("没有具备该工序技能且等级符合要求的人员。")

    duration = float(task["duration"])
    from datetime import timedelta

    worker_intervals_by_id = {
        worker_id: list(worker_busy[worker_id]) + list(worker_downtime.get(worker_id, []))
        for worker_id in workers
    }

    feasible: list[tuple[int, datetime, datetime, int, str, str]] = []
    for machine_id in machines:
        machine_intervals = list(machine_busy[machine_id]) + list(downtime.get(machine_id, []))
        candidate_times = {earliest}
        for start, end, *_ in machine_intervals:
            if end >= earliest:
                candidate_times.add(end)
        for worker_id in workers:
            for start, end, *_ in worker_intervals_by_id[worker_id]:
                if end >= earliest:
                    candidate_times.add(end)

        for start in sorted(candidate_times):
            if start < earliest:
                continue
            end = start + timedelta(hours=duration)
            if _has_overlap(start, end, machine_intervals):
                continue
            available_worker = next(
                (
                    worker_id
                    for worker_id in workers
                    if not _has_overlap(start, end, worker_intervals_by_id[worker_id])
                ),
                None,
            )
            if available_worker:
                # 故障时优先任何替代设备；普通重排优先最早完成，同时间优先原设备。
                group = 1 if prefer_alternative and machine_id == failed_machine else 0
                current_rank = 0 if machine_id == task["machine_id"] else 1
                feasible.append((group, start, end, current_rank, machine_id, available_worker))
                break

    if feasible:
        _, start, end, _, machine_id, worker_id = min(
            feasible, key=lambda item: (item[0], item[1], item[2], item[3], item[4])
        )
        return {
            "machine_id": machine_id,
            "worker_id": worker_id,
            "start_time": start,
            "end_time": end,
        }

    raise ReplanError("在现有设备和人员占用下找不到可行空档。")


# ---------------------------------------------------------------------------
# 输出与重排主函数
# ---------------------------------------------------------------------------

def _delay_hours(due: datetime | None, end: datetime | None) -> float:
    if due and end and end > due:
        return round((end - due).total_seconds() / 3600, 2)
    return 0.0


def _render_task(
    task: Mapping[str, Any],
    *,
    start: datetime | None,
    end: datetime | None,
    machine_id: str,
    worker_id: str,
    status: str,
    note: str,
    version: str,
) -> dict[str, Any]:
    row = deepcopy(task["row"])
    due = task["due"]
    row.update(
        {
            "order_id": task["order_id"],
            "production_id": task.get("production_id", ""),
            "customer_order_id": task.get("customer_order_id", ""),
            "operation_id": task["operation_id"],
            "product_id": task["product_id"],
            "sequence": task["sequence"],
            "machine_id": machine_id,
            "worker_id": worker_id,
            "start_time": iso_time(start),
            "end_time": iso_time(end),
            "due_date": iso_time(due) if due else get_field(row, "due_date"),
            "delay_hours": _delay_hours(due, end),
            "status": status,
            "version": version,
            "note": note,
        }
    )
    return row


def _change_record(before: Mapping[str, Any], after: Mapping[str, Any]) -> dict[str, Any] | None:
    fields = ("start_time", "end_time", "machine_id", "worker_id")

    def snapshot(row: Mapping[str, Any]) -> dict[str, Any]:
        return {
            "start_time": iso_time(as_datetime(get_field(row, "start_time"))),
            "end_time": iso_time(as_datetime(get_field(row, "end_time"))),
            "machine_id": as_text(get_field(row, "machine_id")) or None,
            "worker_id": as_text(get_field(row, "worker_id")) or None,
        }

    old_values = snapshot(before)
    new_values = snapshot(after)
    changed = [field for field in fields if old_values[field] != new_values[field]]
    if not changed:
        return None
    return {
        "order_id": as_text(get_field(before, "order_id")),
        "operation_id": as_text(get_field(before, "operation_id")),
        "changed_fields": changed,
        "before": old_values,
        "after": new_values,
    }


def replan_schedule(
    current_schedule: Any,
    event: Mapping[str, Any],
    data: Any = None,
    params: Mapping[str, Any] | None = None,
) -> ReplanResult:
    """执行紧急插单或设备故障重排。

    params 常用键：
    - replan_time / baseline_time：重排基准时间；
    - version：新计划版本；
    - place_task：自定义安置函数，签名为 place_task(task, context)；
    - allow_earlier_than_original：普通未开工任务是否允许比原计划更早，默认 False。
    """
    params = dict(params or {})
    event = dict(event or {})
    index = DataIndex(data)
    baseline = _baseline(event, params)
    kind = _event_type(event)
    original_rows = as_records(current_schedule)
    if not original_rows and kind == "failure":
        raise ReplanError("当前计划为空，无法执行设备故障重排。")

    tasks = [_make_task(row, index) for row in original_rows]
    existing_keys = {(task["order_id"], task["operation_id"]) for task in tasks}
    predecessor = _predecessor_map(tasks, index)

    extra_calendars: list[dict[str, Any]] = []
    failed_machine = ""
    prefer_alternative = False
    urgent_orders: list[dict[str, Any]] = []

    if kind == "urgent":
        urgent_orders = _urgent_orders(event)
        for order in urgent_orders:
            order_id = as_text(get_field(order, "order_id"))
            if any(task["order_id"] == order_id for task in tasks):
                raise ReplanError(f"紧急订单 {order_id} 已存在于当前计划，不能重复插入。")
            product_id = as_text(get_field(order, "product_id"))
            route = index.route(order_id, product_id)
            if not route:
                raise ReplanError(f"紧急订单 {order_id} 的产品 {product_id} 没有工艺路线。")
            for operation in route:
                operation_id = as_text(get_field(operation, "operation_id"))
                row = dict(order)
                row.update(
                    {
                        "operation_id": operation_id,
                        "sequence": get_field(operation, "sequence"),
                        "status": "未开始",
                        "due_date": get_field(order, "due_date"),
                    }
                )
                task = _make_task(row, index, urgent=True)
                task["operation"] = operation
                task["sequence"] = index.sequence(row, operation)
                tasks.append(task)
                predecessor[(order_id, operation_id)] = None  # 下方按路线重新建立
            route_ids = [as_text(get_field(op, "operation_id")) for op in route]
            previous = None
            for operation_id in route_ids:
                predecessor[(order_id, operation_id)] = previous
                previous = (order_id, operation_id)
    else:
        failed_machine, fault_start, fault_end = _fault_interval(event)
        extra_calendars.append(
            {
                "machine_id": failed_machine,
                "start_time": iso_time(fault_start),
                "end_time": iso_time(fault_end),
                "reason": as_text(event.get("reason")) or "设备故障",
            }
        )
        prefer_alternative = True

    fixed_tasks: list[dict[str, Any]] = []
    pending: list[dict[str, Any]] = []

    if kind == "urgent":
        for task in tasks:
            if task["urgent"]:
                pending.append(task)
            elif _is_fixed(task, baseline):
                fixed_tasks.append(task)
            elif task["cancelled"]:
                fixed_tasks.append(task)
            else:
                pending.append(task)
    else:
        direct_affected = [
            task
            for task in tasks
            if not _is_fixed(task, baseline)
            and task["machine_id"] == failed_machine
            and task["start"]
            and task["end"]
            and task["start"] < fault_end
            and task["end"] > fault_start
        ]
        affected_orders: dict[str, float] = {}
        for task in direct_affected:
            affected_orders[task["order_id"]] = min(
                affected_orders.get(task["order_id"], task["sequence"]), task["sequence"]
            )
        for task in tasks:
            if task["cancelled"] or _is_fixed(task, baseline):
                fixed_tasks.append(task)
            elif task["order_id"] in affected_orders and task["sequence"] >= affected_orders[task["order_id"]]:
                # 同时移动后续工序，避免前道延后造成工序顺序冲突。
                pending.append(task)
            else:
                fixed_tasks.append(task)

    version = as_text(params.get("version") or event.get("version")) or (
        "urgent_v2" if kind == "urgent" else "failure_v2"
    )
    allow_earlier = bool(params.get("allow_earlier_than_original", False))
    place_task = params.get("place_task") or params.get("schedule_operation")
    if not callable(place_task):
        place_task = _greedy_place

    result_by_key: dict[tuple[str, str], dict[str, Any]] = {}
    output_rows: list[dict[str, Any]] = []
    unassigned: list[dict[str, Any]] = []
    machine_busy: dict[str, list[tuple[datetime, datetime, str]]] = defaultdict(list)
    worker_busy: dict[str, list[tuple[datetime, datetime, str]]] = defaultdict(list)

    # 先固定已开工及故障场景中不受影响的任务。
    for task in fixed_tasks:
        if task["cancelled"]:
            rendered = _render_task(
                task,
                start=task["start"],
                end=task["end"],
                machine_id=task["machine_id"],
                worker_id=task["worker_id"],
                status=as_text(task["status"]) or "已取消",
                note=task["note"],
                version=version,
            )
            output_rows.append(rendered)
            continue
        if not task["start"] or not task["end"]:
            # 已标记固定但时间损坏的行不能被当成有效占用；保留并交给校验器报错。
            rendered = _render_task(
                task,
                start=None,
                end=None,
                machine_id=task["machine_id"],
                worker_id=task["worker_id"],
                status=as_text(task["status"]) or "未开始",
                note=task["note"] or "固定任务缺少合法时间",
                version=version,
            )
            output_rows.append(rendered)
            continue
        rendered = _render_task(
            task,
            start=task["start"],
            end=task["end"],
            machine_id=task["machine_id"],
            worker_id=task["worker_id"],
            status=as_text(task["status"]) or ("进行中" if task["start"] < baseline else "未开始"),
            note=task["note"],
            version=version,
        )
        output_rows.append(rendered)
        result_by_key[(task["order_id"], task["operation_id"])] = {
            "start": task["start"],
            "end": task["end"],
            "machine_id": task["machine_id"],
            "worker_id": task["worker_id"],
        }
        key = f"{task['order_id']}/{task['operation_id']}"
        _add_busy(machine_busy, task["machine_id"], task["start"], task["end"], key)
        _add_busy(worker_busy, task["worker_id"], task["start"], task["end"], key)

    # 紧急订单先排；普通订单按交期和原开始时间排序，同订单按工序顺序排列。
    def order_sort_key(order_id: str, order_tasks: list[dict[str, Any]]) -> tuple[Any, ...]:
        urgent = any(task["urgent"] for task in order_tasks)
        due = min((task["due"] for task in order_tasks if task["due"]), default=datetime.max)
        original_start = min(
            (task["original_start"] for task in order_tasks if task["original_start"]),
            default=datetime.max,
        )
        return (0 if urgent else 1, due, original_start, order_id)

    pending_by_order: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for task in pending:
        pending_by_order[task["order_id"]].append(task)

    ordered_pending: list[dict[str, Any]] = []
    for order_id in sorted(
        pending_by_order,
        key=lambda oid: order_sort_key(oid, pending_by_order[oid]),
    ):
        ordered_pending.extend(
            sorted(pending_by_order[order_id], key=lambda t: (t["sequence"], t["original_start"] or datetime.min))
        )

    downtime: dict[str, list[tuple[datetime, datetime, str]]] = defaultdict(list)
    worker_downtime: dict[str, list[tuple[datetime, datetime, str]]] = defaultdict(list)
    for interval in extract_downtime(extra_calendars, data):
        target = downtime if interval["resource_type"] == "machine" else worker_downtime
        target[interval["resource_id"]].append((interval["start"], interval["end"], interval["reason"]))

    for task in ordered_pending:
        key_tuple = (task["order_id"], task["operation_id"])
        key = f"{task['order_id']}/{task['operation_id']}"
        lower_bound = baseline
        if not task["urgent"] and not allow_earlier and task["original_start"]:
            lower_bound = max(lower_bound, task["original_start"])

        predecessor_key = predecessor.get(key_tuple)
        predecessor_end = None
        if predecessor_key:
            predecessor_task = result_by_key.get(predecessor_key)
            if predecessor_task and predecessor_task.get("end"):
                predecessor_end = predecessor_task["end"]
                lower_bound = max(lower_bound, predecessor_end)
            elif predecessor_task is None:
                # 前道工序完全不在当前计划中：不猜测其完成时间，交给完整性校验。
                pass
            else:
                reason = f"前道工序 {predecessor_key[1]} 尚未安排，无法安排本工序。"
                rendered = _render_task(
                    task,
                    start=None,
                    end=None,
                    machine_id="",
                    worker_id="",
                    status="无法安排",
                    note=reason,
                    version=version,
                )
                output_rows.append(rendered)
                unassigned.append({"order_id": task["order_id"], "operation_id": task["operation_id"], "reason": reason})
                continue

        context = {
            "data": index.data,
            "index": index,
            "baseline": baseline,
            "earliest_start": lower_bound,
            "predecessor_end": predecessor_end,
            "event": event,
            "machine_busy": machine_busy,
            "worker_busy": worker_busy,
            "downtime": downtime,
            "worker_downtime": worker_downtime,
            "failed_machine": failed_machine,
            "prefer_alternative_machines": prefer_alternative,
            "fixed_tasks": fixed_tasks,
            "version": version,
        }
        try:
            assignment = place_task(deepcopy(task), context)
            start = as_datetime(assignment.get("start_time"))
            end = as_datetime(assignment.get("end_time"))
            machine_id = as_text(assignment.get("machine_id"))
            worker_id = as_text(assignment.get("worker_id"))
            if not start or not end or end <= start:
                raise ReplanError("安置函数返回的开始/结束时间不合法。")
            if start < lower_bound:
                raise ReplanError("安置函数把任务安排到了基准时间或前道工序完成之前。")
            if not machine_id or not worker_id:
                raise ReplanError("安置函数未返回设备或人员。")
        except Exception as exc:
            reason = str(exc) or exc.__class__.__name__
            rendered = _render_task(
                task,
                start=None,
                end=None,
                machine_id="",
                worker_id="",
                status="无法安排",
                note=reason,
                version=version,
            )
            output_rows.append(rendered)
            unassigned.append({"order_id": task["order_id"], "operation_id": task["operation_id"], "reason": reason})
            continue

        rendered = _render_task(
            task,
            start=start,
            end=end,
            machine_id=machine_id,
            worker_id=worker_id,
            status="未开始",
            note="",
            version=version,
        )
        output_rows.append(rendered)
        result_by_key[key_tuple] = {
            "start": start,
            "end": end,
            "machine_id": machine_id,
            "worker_id": worker_id,
        }
        _add_busy(machine_busy, machine_id, start, end, key)
        _add_busy(worker_busy, worker_id, start, end, key)

    # 按订单和工序排序，方便页面与 Excel 查看。
    output_rows.sort(
        key=lambda row: (
            as_text(get_field(row, "order_id")),
            as_number(get_field(row, "sequence")) or 0,
            as_text(get_field(row, "operation_id")),
        )
    )

    final_calendars = list(extra_calendars)
    issues = validate_schedule(output_rows, data, final_calendars)
    # 原计划必须使用同一份订单/交期数据，否则“新增延期”会把原有延期误判为新增。
    original_issues = validate_schedule(original_rows, data)
    original_by_key = {
        (task["order_id"], task["operation_id"]): task["row"] for task in tasks if not task["urgent"]
    }
    changes = []
    for row in output_rows:
        key = (as_text(get_field(row, "order_id")), as_text(get_field(row, "operation_id")))
        before = original_by_key.get(key)
        if before:
            change = _change_record(before, row)
            if change:
                changes.append(change)

    if unassigned:
        message = f"重排完成，但有 {len(unassigned)} 道工序无法安排，请查看异常原因。"
    elif not issues.ok:
        message = f"重排结果存在 {len(issues.errors)} 个硬冲突，请查看校验问题。"
    else:
        message = "重排完成，设备、人员、工序顺序和停机约束校验通过。"

    return ReplanResult(
        output_rows,
        issues=issues,
        unassigned=unassigned,
        changes=changes,
        original=original_rows,
        message=message,
        original_issues=original_issues,
    )
