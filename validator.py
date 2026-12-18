"""排产结果校验器。

用法：
    report = validate_schedule(schedule, data, calendars)
    if not report.ok:
        for issue in report.errors:
            print(issue["message"])

schedule 可以是 pandas.DataFrame，也可以是 list[dict]。
data 是 data_loader 约定的字典，可包含 orders/operations/machines/workers/skills。
calendars 可传入设备停机区间列表；data 中的 downtime/maintenance 等表也会读取。

本模块只依赖 Python 标准库，便于在刘的算法尚未完成时独立测试。
"""

from __future__ import annotations

import math
import re
from collections import defaultdict
from datetime import date, datetime, timedelta
from numbers import Real
from typing import Any, Iterable, Mapping

# ---------------------------------------------------------------------------
# 字段与数据归一化
# ---------------------------------------------------------------------------

_FIELD_ALIASES: dict[str, tuple[str, ...]] = {
    "order_id": ("order_id", "生产编号", "生产令号", "订单编号", "订单号", "生产订单号"),
    "production_id": ("production_id", "生产编号", "生产令号", "流水号"),
    "customer_order_id": ("customer_order_id", "客户订单编号", "订单编号", "订单号"),
    "operation_id": (
        "operation_id",
        "工序编号",
        "工序号",
        "工序代码",
        "工序名称",
        "加工工序内容",
    ),
    "sequence": ("sequence", "op_sequence", "工序顺序", "顺序", "序号"),
    "product_id": ("product_id", "产品编号", "产品号", "零件编号", "零件图号", "图号"),
    "quantity": ("quantity", "qty", "数量", "生产数量"),
    "machine_id": ("machine_id", "equipment_id", "device_id", "设备编号", "设备号", "设备名称"),
    "worker_id": ("worker_id", "operator_id", "人员编号", "员工编号", "操作工编号", "姓名"),
    "start_time": ("start_time", "start", "开始时间", "开工时间"),
    "end_time": ("end_time", "end", "finish_time", "结束时间", "完工时间"),
    "due_date": ("due_date", "due", "delivery_date", "交期", "要求交期", "客户要求交期", "交付日期"),
    "status": ("status", "state", "状态", "任务状态", "进度状态"),
    "version": ("version", "plan_version", "版本", "计划版本"),
    "note": ("note", "remark", "reason", "备注", "异常原因", "无法安排原因"),
    "priority": ("priority", "优先级"),
    "duration_hours": ("duration_hours", "processing_hours", "工时", "加工工时"),
    "setup_hours": (
        "setup_hours",
        "prepare_hours",
        "准备时间",
        "换型时间",
        "首件调试（准备工时）",
        "首件调试 / （准备工时）",
        "首件调试",
    ),
    "hours_per_unit": ("hours_per_unit", "unit_hours", "单件工时", "单件加工时间"),
    "required_skill": ("required_skill", "skill", "技能要求", "所需技能", "工种"),
    "required_level": ("required_level", "min_level", "技能等级要求", "要求等级", "技能等级要求"),
    "machine_group": (
        "machine_group",
        "required_machine_group",
        "equipment_group",
        "设备组",
        "设备类别",
        "工序设备类型",
        "加工机台",
    ),
    "allowed_machines": ("allowed_machines", "machine_ids", "可使用设备", "可选设备"),
    "skill": ("skill", "skill_name", "技能名称", "技能", "工种"),
    "skill_level": ("skill_level", "level", "等级", "技能等级", "技能水平定级"),
    "available_start": ("available_start", "可用开始时间"),
}

_TABLE_ALIASES = {
    "orders": ("orders", "order", "订单", "订单表"),
    "operations": ("operations", "operation", "工艺", "工序", "工艺路线", "工序表"),
    "machines": ("machines", "machine", "设备", "设备表"),
    "workers": ("workers", "worker", "人员", "员工", "人员表"),
    "skills": ("skills", "skill", "人员技能", "技能表"),
}

_UNSCHEDULED_STATUSES = {
    "无法安排",
    "未安排",
    "待安排",
    "失败",
    "unscheduled",
    "unassigned",
    "failed",
}
_FIXED_STATUSES = {"已完成", "完成", "进行中", "已开工", "completed", "done", "finished", "in_progress", "running"}
_CANCELLED_STATUSES = {"已取消", "取消", "cancelled", "canceled"}


def _norm_key(value: Any) -> str:
    return re.sub(r"[\s_\-]+", "", str(value)).lower()


def _is_blank(value: Any) -> bool:
    if value is None:
        return True
    try:
        if value != value:  # NaN / NaT
            return True
    except Exception:
        pass
    if isinstance(value, str) and value.strip().lower() in {"", "nan", "nat", "none", "null"}:
        return True
    return False


def get_field(row: Mapping[str, Any] | None, field: str, default: Any = None) -> Any:
    """按统一字段名或常见中英文别名取值。"""
    if not isinstance(row, Mapping):
        return default
    aliases = _FIELD_ALIASES.get(field, (field,))
    for alias in aliases:
        if alias in row and not _is_blank(row[alias]):
            return row[alias]
    normalized = {_norm_key(k): v for k, v in row.items()}
    for alias in aliases:
        value = normalized.get(_norm_key(alias))
        if not _is_blank(value):
            return value
    return default


def as_text(value: Any) -> str:
    if _is_blank(value):
        return ""
    if isinstance(value, Real) and not isinstance(value, bool):
        if float(value).is_integer():
            return str(int(value))
    text = str(value).strip()
    if re.fullmatch(r"\d+\.0", text):
        text = text[:-2]
    return text


def as_number(value: Any) -> float | None:
    if _is_blank(value):
        return None
    if isinstance(value, bool):
        return None
    if isinstance(value, Real):
        return float(value)
    text = str(value).strip().replace(",", "")
    try:
        return float(text)
    except ValueError:
        return None


def as_skill_level(value: Any) -> float | None:
    """把数字等级或企业使用的初/中/高级转成 1/2/3。"""
    number = as_number(value)
    if number is not None:
        return number
    text = as_text(value)
    if "高级" in text or text.lower() in {"high", "senior"}:
        return 3.0
    if "中级" in text or text.lower() in {"medium", "mid"}:
        return 2.0
    if "初级" in text or text.lower() in {"low", "junior"}:
        return 1.0
    return None


def as_datetime(value: Any) -> datetime | None:
    if _is_blank(value):
        return None
    if isinstance(value, datetime):
        result = value
    elif isinstance(value, date):
        result = datetime.combine(value, datetime.min.time())
    elif isinstance(value, Real) and not isinstance(value, bool) and 20000 <= float(value) <= 80000:
        # xlrd 等旧版 Excel 读取器可能仍返回日期序列数。
        result = datetime(1899, 12, 30) + timedelta(days=float(value))
    else:
        text = str(value).strip()
        try:
            result = datetime.fromisoformat(text.replace("Z", "+00:00"))
        except ValueError:
            result = None
            formats = (
                "%Y-%m-%d %H:%M:%S",
                "%Y-%m-%d %H:%M",
                "%Y/%m/%d %H:%M:%S",
                "%Y/%m/%d %H:%M",
                "%Y年%m月%d日 %H:%M:%S",
                "%Y年%m月%d日 %H:%M",
                "%Y-%m-%d",
                "%Y/%m/%d",
            )
            for fmt in formats:
                try:
                    result = datetime.strptime(text, fmt)
                    break
                except ValueError:
                    continue
    if result is None:
        return None
    if result.tzinfo is not None:
        result = result.astimezone().replace(tzinfo=None)
    return result


def iso_time(value: datetime | None) -> str | None:
    return value.replace(microsecond=0).isoformat(sep="T") if value else None


def as_records(value: Any) -> list[dict[str, Any]]:
    """把 DataFrame、记录列表或单行字典统一成记录列表。"""
    if value is None:
        return []
    if isinstance(value, list | tuple):
        return [dict(row) for row in value if isinstance(row, Mapping)]
    if isinstance(value, Mapping):
        return [dict(value)]
    to_dict = getattr(value, "to_dict", None)
    if callable(to_dict):
        try:
            records = to_dict("records")
            return [dict(row) for row in records]
        except Exception:
            pass
    return []


def _tokens(value: Any) -> set[str]:
    if _is_blank(value):
        return set()
    parts = re.split(r"[,，、;；/|]+", str(value))
    return {re.sub(r"\s+", "", part).lower() for part in parts if part.strip()}


def _status(value: Any) -> str:
    return as_text(value).strip().lower()


def is_unscheduled_status(value: Any) -> bool:
    return _status(value) in _UNSCHEDULED_STATUSES


def is_fixed_status(value: Any) -> bool:
    return _status(value) in _FIXED_STATUSES


def is_cancelled_status(value: Any) -> bool:
    return _status(value) in _CANCELLED_STATUSES


# ---------------------------------------------------------------------------
# 企业数据索引
# ---------------------------------------------------------------------------

class DataIndex:
    """对 data_loader 输出的轻量索引；缺表时只做能可靠判断的检查。"""

    def __init__(self, data: Any = None):
        self.data = data if isinstance(data, Mapping) else {}
        self.order_rows = self._table("orders")
        # 同时接受生产编号和客户订单号查询；原始 WIP 中应优先用生产编号作为排产主键。
        self.orders: dict[str, dict[str, Any]] = {}
        for order_row in self.order_rows:
            for id_field in ("order_id", "production_id"):
                key = as_text(get_field(order_row, id_field))
                if key:
                    self.orders[key] = order_row
        self.machines = self._index_by("machines", "machine_id")
        self.workers = self._index_by("workers", "worker_id")
        self.operations = self._table("operations")
        self.skills = self._table("skills")

        self.routes: dict[str, list[dict[str, Any]]] = defaultdict(list)
        self.operation_map: dict[tuple[str, str], dict[str, Any]] = {}
        self.global_operations: dict[str, dict[str, Any]] = {}
        for operation in self.operations:
            product_id = as_text(get_field(operation, "product_id"))
            operation_id = as_text(get_field(operation, "operation_id"))
            if not operation_id:
                continue
            self.routes[product_id].append(operation)
            self.operation_map[(product_id, operation_id)] = operation
            self.global_operations.setdefault(operation_id, operation)
        for route in self.routes.values():
            route.sort(key=lambda op: (get_field(op, "sequence") is None, as_number(get_field(op, "sequence")) or 0))

        self.machine_groups = {
            machine_id: _tokens(get_field(row, "machine_group"))
            for machine_id, row in self.machines.items()
        }
        self.worker_skills: dict[str, set[str]] = defaultdict(set)
        self.worker_levels: dict[tuple[str, str], float] = {}
        self._build_skill_index()

    def _table(self, name: str) -> list[dict[str, Any]]:
        if not isinstance(self.data, Mapping):
            return []
        wanted = {_norm_key(x) for x in _TABLE_ALIASES.get(name, (name,))}
        for key, value in self.data.items():
            if _norm_key(key) in wanted:
                return as_records(value)
        return []

    def _index_by(self, table: str, id_field: str) -> dict[str, dict[str, Any]]:
        result = {}
        for row in self._table(table):
            key = as_text(get_field(row, id_field))
            if key:
                result[key] = row
        return result

    def _build_skill_index(self) -> None:
        for row in self.skills:
            worker_id = as_text(get_field(row, "worker_id"))
            if not worker_id:
                continue
            operation_id = as_text(get_field(row, "operation_id"))
            skill_name = as_text(get_field(row, "skill"))
            level = as_skill_level(get_field(row, "skill_level"))
            if operation_id:
                self.worker_skills[worker_id].add(f"op:{operation_id}")
                if level is not None:
                    self.worker_levels[(worker_id, f"op:{operation_id}")] = level
            if skill_name:
                self.worker_skills[worker_id].add(f"skill:{skill_name}")
                if level is not None:
                    self.worker_levels[(worker_id, f"skill:{skill_name}")] = level

        # 兼容人员表中直接写“技能/可做工序”的情况。
        for worker_id, row in self.workers.items():
            raw = get_field(row, "skill") or get_field(row, "skills") or get_field(row, "可做工序")
            for token in _tokens(raw):
                self.worker_skills[worker_id].add(f"skill:{token}")
                self.worker_skills[worker_id].add(f"op:{token}")

    def order(self, order_id: str) -> dict[str, Any]:
        return self.orders.get(order_id, {})

    def product_id(self, order_id: str, row: Mapping[str, Any] | None = None) -> str:
        product_id = as_text(get_field(row, "product_id"))
        return product_id or as_text(get_field(self.order(order_id), "product_id"))

    def due_date(self, order_id: str, row: Mapping[str, Any] | None = None) -> datetime | None:
        raw_due = get_field(row, "due_date")
        if _is_blank(raw_due):
            raw_due = get_field(self.order(order_id), "due_date")
        return as_datetime(raw_due)

    def quantity(self, order_id: str, row: Mapping[str, Any] | None = None) -> float | None:
        quantity = as_number(get_field(row, "quantity"))
        if quantity is None:
            quantity = as_number(get_field(self.order(order_id), "quantity"))
        return quantity

    def operation(self, order_id: str, operation_id: str, product_id: str = "") -> dict[str, Any]:
        product_id = product_id or self.product_id(order_id)
        return self.operation_map.get((product_id, operation_id)) or self.global_operations.get(operation_id, {})

    def route(self, order_id: str, product_id: str = "") -> list[dict[str, Any]]:
        product_id = product_id or self.product_id(order_id)
        return list(self.routes.get(product_id, []))

    def sequence(self, row: Mapping[str, Any], operation: Mapping[str, Any] | None = None) -> float:
        value = as_number(get_field(row, "sequence"))
        if value is None and operation:
            value = as_number(get_field(operation, "sequence"))
        return value if value is not None else 0.0

    def machine_can(self, machine_id: str, operation: Mapping[str, Any]) -> bool | None:
        allowed = _tokens(get_field(operation, "allowed_machines"))
        if allowed:
            return machine_id.lower() in allowed
        required_groups = _tokens(get_field(operation, "machine_group"))
        actual_groups = self.machine_groups.get(machine_id, set())
        if not required_groups or not actual_groups:
            return None
        return bool(required_groups & actual_groups)

    def worker_can(self, worker_id: str, operation: Mapping[str, Any]) -> bool | None:
        if not self.skills and not any(self.worker_skills.values()):
            return None
        operation_id = as_text(get_field(operation, "operation_id"))
        required_skill = as_text(get_field(operation, "required_skill"))
        skills = self.worker_skills.get(worker_id, set())

        operation_key = f"op:{operation_id}"
        skill_key = f"skill:{required_skill}"
        allowed = operation_key in skills or (required_skill and skill_key in skills)

        required_level = as_skill_level(get_field(operation, "required_level"))
        if allowed and required_level is not None:
            actual_level = self.worker_levels.get(
                (worker_id, operation_key),
                self.worker_levels.get((worker_id, skill_key)),
            )
            if actual_level is not None and actual_level < required_level:
                return False
        return allowed

    def duration_hours(
        self,
        task: Mapping[str, Any],
        operation: Mapping[str, Any] | None = None,
        order_id: str = "",
    ) -> float | None:
        explicit = as_number(get_field(task, "duration_hours"))
        if explicit is not None and explicit > 0:
            return explicit

        start = as_datetime(get_field(task, "start_time"))
        end = as_datetime(get_field(task, "end_time"))
        if start and end and end > start:
            return (end - start).total_seconds() / 3600

        operation = operation or {}
        setup = as_number(get_field(operation, "setup_hours")) or 0
        per_unit = as_number(get_field(operation, "hours_per_unit"))
        quantity = self.quantity(order_id, task)
        if per_unit is not None and quantity is not None:
            total = setup + per_unit * quantity
            return total if total > 0 else None

        fixed = as_number(get_field(operation, "duration_hours"))
        if fixed is not None and fixed > 0:
            return fixed
        return None


# ---------------------------------------------------------------------------
# 停机/故障日历
# ---------------------------------------------------------------------------

def _calendar_sources(calendars: Any, data: Any) -> list[tuple[str, Any]]:
    sources: list[tuple[str, Any]] = []
    if calendars is not None:
        sources.append(("calendars", calendars))
    if isinstance(data, Mapping):
        for key in (
            "downtime",
            "machine_calendars",
            "equipment_calendars",
            "maintenance",
            "faults",
            "equipment_faults",
            "故障",
            "维修",
            "停机",
        ):
            for actual_key, value in data.items():
                if _norm_key(actual_key) == _norm_key(key):
                    sources.append((str(actual_key), value))
    return sources


def extract_downtime(calendars: Any = None, data: Any = None) -> list[dict[str, Any]]:
    """提取设备/人员不可用区间。

    通用行字段：machine_id 或 worker_id、start_time、end_time、reason。
    如果行中明确 is_available=true，或类型为 work/shift/available，则视为工作时段并跳过。
    """
    result: list[dict[str, Any]] = []
    seen: set[tuple[str, str, datetime, datetime]] = set()

    for source_name, source in _calendar_sources(calendars, data):
        rows = as_records(source)
        if not rows and isinstance(source, Mapping):
            # 支持 {M01: [(start, end), ...]} 的简写。
            for resource_id, intervals in source.items():
                if not isinstance(intervals, Iterable) or isinstance(intervals, str):
                    continue
                for interval in intervals:
                    if isinstance(interval, (list, tuple)) and len(interval) >= 2:
                        rows.append(
                            {
                                "machine_id": resource_id,
                                "start_time": interval[0],
                                "end_time": interval[1],
                                "reason": "停机",
                            }
                        )
        for row in rows:
            available = get_field(row, "is_available", get_field(row, "available"))
            if isinstance(available, bool) and available:
                continue
            row_type = as_text(get_field(row, "type") or get_field(row, "calendar_type")).lower()
            if row_type in {"work", "working", "shift", "available", "工作时间", "班次"}:
                continue

            machine_id = as_text(get_field(row, "machine_id"))
            worker_id = as_text(get_field(row, "worker_id"))
            resource_type = as_text(get_field(row, "resource_type")).lower()
            if not machine_id and not worker_id:
                resource_id = as_text(get_field(row, "resource_id"))
                if resource_id:
                    if "worker" in resource_type or "人员" in resource_type:
                        worker_id = resource_id
                    else:
                        machine_id = resource_id
            start = as_datetime(
                get_field(
                    row,
                    "start_time",
                    get_field(
                        row,
                        "unavailable_start",
                        get_field(row, "fault_start", get_field(row, "downtime_start")),
                    ),
                )
            )
            end = as_datetime(
                get_field(
                    row,
                    "end_time",
                    get_field(
                        row,
                        "unavailable_end",
                        get_field(row, "fault_end", get_field(row, "downtime_end")),
                    ),
                )
            )
            if not (machine_id or worker_id) or not start or not end or end <= start:
                continue
            kind = "worker" if worker_id and not machine_id else "machine"
            resource_id = worker_id if kind == "worker" else machine_id
            dedupe_key = (kind, resource_id, start, end)
            if dedupe_key in seen:
                continue
            seen.add(dedupe_key)
            result.append(
                {
                    "resource_type": kind,
                    "resource_id": resource_id,
                    "machine_id": machine_id,
                    "worker_id": worker_id,
                    "start": start,
                    "end": end,
                    "reason": as_text(get_field(row, "reason") or get_field(row, "note") or source_name),
                }
            )
    return result


# ---------------------------------------------------------------------------
# 校验报告
# ---------------------------------------------------------------------------

class ValidationReport(list):
    """list[dict] 形式的问题列表，同时提供 ok/errors/warnings 等汇总。"""

    @property
    def errors(self) -> list[dict[str, Any]]:
        return [issue for issue in self if issue["severity"] == "error"]

    @property
    def warnings(self) -> list[dict[str, Any]]:
        return [issue for issue in self if issue["severity"] == "warning"]

    @property
    def ok(self) -> bool:
        return not self.errors

    @property
    def has_late_orders(self) -> bool:
        return any(issue["issue_type"] == "LATE_ORDER" for issue in self)

    def counts(self) -> dict[str, int]:
        return {"error": len(self.errors), "warning": len(self.warnings), "total": len(self)}

    def to_dict(self) -> dict[str, Any]:
        return {"ok": self.ok, **self.counts(), "issues": list(self)}


def _issue(
    issue_type: str,
    message: str,
    severity: str = "error",
    *,
    order_id: str = "",
    operation_id: str = "",
    machine_id: str = "",
    worker_id: str = "",
    conflict_time: Any = None,
    row_index: int | None = None,
    **extra: Any,
) -> dict[str, Any]:
    if isinstance(conflict_time, datetime):
        conflict_time = iso_time(conflict_time)
    result = {
        "issue_type": issue_type,
        "severity": severity,
        "order_id": order_id,
        "operation_id": operation_id,
        "machine_id": machine_id,
        "worker_id": worker_id,
        "conflict_time": conflict_time,
        "row_index": row_index,
        "message": message,
    }
    result.update(extra)
    return result


def _overlaps(start: datetime, end: datetime, other_start: datetime, other_end: datetime) -> bool:
    return start < other_end and end > other_start


# ---------------------------------------------------------------------------
# 主校验函数
# ---------------------------------------------------------------------------

def validate_schedule(
    schedule: Any,
    data: Any = None,
    calendars: Any = None,
) -> ValidationReport:
    """校验排产结果。

    - error：工序缺失、时间非法、顺序冲突、资源重叠、技能不符、停机冲突等；
    - warning：订单延期、缺少交期、缺少技能数据等，不代表计划存在硬冲突。
    """
    report = ValidationReport()
    rows = as_records(schedule)
    index = DataIndex(data)

    if not rows:
        report.append(_issue("EMPTY_SCHEDULE", "排产结果为空，无法校验。"))
        return report

    tasks: list[dict[str, Any]] = []
    seen_operations: set[tuple[str, str]] = set()
    orders_in_schedule: set[str] = set()
    skill_warning_emitted = False

    for row_index, row in enumerate(rows, start=2):  # Excel 第 1 行通常是表头
        order_id = as_text(get_field(row, "order_id"))
        operation_id = as_text(get_field(row, "operation_id"))
        if not order_id or not operation_id:
            report.append(
                _issue(
                    "MISSING_ID",
                    "存在缺少订单编号或工序编号的排产行。",
                    order_id=order_id,
                    operation_id=operation_id,
                    row_index=row_index,
                )
            )
            continue

        orders_in_schedule.add(order_id)
        key = (order_id, operation_id)
        if key in seen_operations:
            report.append(
                _issue(
                    "DUPLICATE_OPERATION",
                    f"订单 {order_id} 的工序 {operation_id} 重复出现。",
                    order_id=order_id,
                    operation_id=operation_id,
                    row_index=row_index,
                )
            )
            continue
        seen_operations.add(key)

        status = get_field(row, "status")
        if is_cancelled_status(status):
            continue
        if is_unscheduled_status(status):
            note = as_text(get_field(row, "note"))
            report.append(
                _issue(
                    "OPERATION_UNSCHEDULED",
                    f"订单 {order_id} 的工序 {operation_id} 未能安排：{note or '未填写原因'}",
                    order_id=order_id,
                    operation_id=operation_id,
                    row_index=row_index,
                    reason=note,
                )
            )
            if not note:
                report.append(
                    _issue(
                        "MISSING_UNSCHEDULED_REASON",
                        f"未安排工序 {order_id}/{operation_id} 必须填写原因。",
                        order_id=order_id,
                        operation_id=operation_id,
                        row_index=row_index,
                    )
                )
            continue

        product_id = index.product_id(order_id, row)
        operation = index.operation(order_id, operation_id, product_id)
        if not operation:
            operation = {"operation_id": operation_id}
        start = as_datetime(get_field(row, "start_time"))
        end = as_datetime(get_field(row, "end_time"))
        machine_id = as_text(get_field(row, "machine_id"))
        worker_id = as_text(get_field(row, "worker_id"))

        if not start or not end:
            report.append(
                _issue(
                    "MISSING_OR_INVALID_TIME",
                    f"工序 {order_id}/{operation_id} 缺少合法的开始或结束时间。",
                    order_id=order_id,
                    operation_id=operation_id,
                    machine_id=machine_id,
                    worker_id=worker_id,
                    row_index=row_index,
                )
            )
            continue
        if end <= start:
            report.append(
                _issue(
                    "INVALID_TIME_RANGE",
                    f"工序 {order_id}/{operation_id} 的结束时间必须晚于开始时间。",
                    order_id=order_id,
                    operation_id=operation_id,
                    machine_id=machine_id,
                    worker_id=worker_id,
                    conflict_time=start,
                    row_index=row_index,
                )
            )
            continue
        if not machine_id:
            report.append(
                _issue(
                    "MISSING_MACHINE",
                    f"工序 {order_id}/{operation_id} 未分配设备。",
                    order_id=order_id,
                    operation_id=operation_id,
                    worker_id=worker_id,
                    row_index=row_index,
                )
            )
        if not worker_id:
            report.append(
                _issue(
                    "MISSING_WORKER",
                    f"工序 {order_id}/{operation_id} 未分配人员。",
                    order_id=order_id,
                    operation_id=operation_id,
                    machine_id=machine_id,
                    row_index=row_index,
                )
            )

        sequence = index.sequence(row, operation)
        task = {
            "row": row,
            "order_id": order_id,
            "operation_id": operation_id,
            "product_id": product_id,
            "operation": operation,
            "sequence": sequence,
            "start": start,
            "end": end,
            "machine_id": machine_id,
            "worker_id": worker_id,
            "due": index.due_date(order_id, row),
            "row_index": row_index,
        }
        tasks.append(task)

        if machine_id and operation:
            capable = index.machine_can(machine_id, operation)
            if capable is False:
                report.append(
                    _issue(
                        "MACHINE_CAPABILITY_MISMATCH",
                        f"设备 {machine_id} 不具备工序 {operation_id} 要求的加工类别。",
                        order_id=order_id,
                        operation_id=operation_id,
                        machine_id=machine_id,
                        conflict_time=start,
                        row_index=row_index,
                    )
                )

        if worker_id and operation:
            capable = index.worker_can(worker_id, operation)
            if capable is False:
                report.append(
                    _issue(
                        "WORKER_SKILL_MISMATCH",
                        f"人员 {worker_id} 不具备工序 {operation_id} 所需技能或等级不足。",
                        order_id=order_id,
                        operation_id=operation_id,
                        worker_id=worker_id,
                        conflict_time=start,
                        row_index=row_index,
                    )
                )
            elif capable is None and not skill_warning_emitted:
                skill_warning_emitted = True
                report.append(
                    _issue(
                        "SKILL_CHECK_SKIPPED",
                        "未提供人员技能表或人员技能字段，本次无法核验人员技能。",
                        severity="warning",
                    )
                )

    # 工艺路线完整性：只检查本次计划中出现的订单，避免把未投产订单误报为漏排。
    for order_id in sorted(orders_in_schedule):
        route = index.route(order_id)
        if not route:
            continue
        for operation in route:
            operation_id = as_text(get_field(operation, "operation_id"))
            if operation_id and (order_id, operation_id) not in seen_operations:
                report.append(
                    _issue(
                        "MISSING_OPERATION",
                        f"订单 {order_id} 的工艺路线缺少工序 {operation_id} 的排产记录。",
                        order_id=order_id,
                        operation_id=operation_id,
                    )
                )

    # 工序先后约束。
    by_order: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for task in tasks:
        by_order[task["order_id"]].append(task)
    for order_id, order_tasks in by_order.items():
        order_tasks.sort(key=lambda t: (t["sequence"], t["start"], t["operation_id"]))
        latest_end: datetime | None = None
        latest_task: dict[str, Any] | None = None
        for task in order_tasks:
            if latest_end and latest_task and task["start"] < latest_end:
                report.append(
                    _issue(
                        "ORDER_SEQUENCE_CONFLICT",
                        f"订单 {order_id} 的工序 {task['operation_id']} 在前列工序 "
                        f"{latest_task['operation_id']} 完成前就开始。",
                        order_id=order_id,
                        operation_id=task["operation_id"],
                        machine_id=task["machine_id"],
                        worker_id=task["worker_id"],
                        conflict_time=task["start"],
                        related_operation_id=latest_task["operation_id"],
                        predecessor_end=iso_time(latest_end),
                        row_index=task["row_index"],
                    )
                )
            if latest_end is None or task["end"] > latest_end:
                latest_end = task["end"]
                latest_task = task

    # 设备和人员资源重叠。
    for resource, id_field, issue_type in (
        ("machine", "machine_id", "MACHINE_OVERLAP"),
        ("worker", "worker_id", "WORKER_OVERLAP"),
    ):
        groups: dict[str, list[dict[str, Any]]] = defaultdict(list)
        for task in tasks:
            if task[id_field]:
                groups[task[id_field]].append(task)
        for resource_id, resource_tasks in groups.items():
            resource_tasks.sort(key=lambda t: (t["start"], t["end"]))
            active: list[dict[str, Any]] = []
            for task in resource_tasks:
                active = [other for other in active if other["end"] > task["start"]]
                for other in active:
                    conflict_start = max(task["start"], other["start"])
                    conflict_end = min(task["end"], other["end"])
                    label = "设备" if resource == "machine" else "人员"
                    report.append(
                        _issue(
                            issue_type,
                            f"{label} {resource_id} 在 {iso_time(conflict_start)} 至 "
                            f"{iso_time(conflict_end)} 同时安排了 "
                            f"{other['order_id']}/{other['operation_id']} 与 "
                            f"{task['order_id']}/{task['operation_id']}。",
                            order_id=task["order_id"],
                            operation_id=task["operation_id"],
                            machine_id=task["machine_id"],
                            worker_id=task["worker_id"],
                            conflict_time=conflict_start,
                            conflict_end=iso_time(conflict_end),
                            related_order_id=other["order_id"],
                            related_operation_id=other["operation_id"],
                            row_index=task["row_index"],
                        )
                    )
                active.append(task)

    # 停机、故障和维修区间。
    downtime_by_resource: dict[tuple[str, str], list[dict[str, Any]]] = defaultdict(list)
    for interval in extract_downtime(calendars, data):
        downtime_by_resource[(interval["resource_type"], interval["resource_id"])].append(interval)
    for task in tasks:
        for resource, id_field in (("machine", "machine_id"), ("worker", "worker_id")):
            resource_id = task[id_field]
            for interval in downtime_by_resource.get((resource, resource_id), []):
                if _overlaps(task["start"], task["end"], interval["start"], interval["end"]):
                    conflict_start = max(task["start"], interval["start"])
                    conflict_end = min(task["end"], interval["end"])
                    label = "设备" if resource == "machine" else "人员"
                    report.append(
                        _issue(
                            "DOWNTIME_CONFLICT",
                            f"{label} {resource_id} 的任务 {task['order_id']}/{task['operation_id']} "
                            f"与不可用区间重叠：{interval['reason']}。",
                            order_id=task["order_id"],
                            operation_id=task["operation_id"],
                            machine_id=task["machine_id"],
                            worker_id=task["worker_id"],
                            conflict_time=conflict_start,
                            conflict_end=iso_time(conflict_end),
                            reason=interval["reason"],
                            row_index=task["row_index"],
                        )
                    )

    # 订单延期。延期是警告，不是硬冲突。
    order_tasks: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for task in tasks:
        order_tasks[task["order_id"]].append(task)
    for order_id, order_tasks in order_tasks.items():
        due = index.due_date(order_id, order_tasks[0]["row"])
        completion = max(task["end"] for task in order_tasks)
        if not due:
            report.append(
                _issue(
                    "DUE_DATE_MISSING",
                    f"订单 {order_id} 缺少交期，无法判断是否延期。",
                    severity="warning",
                    order_id=order_id,
                )
            )
            continue
        if completion > due:
            delay_hours = round((completion - due).total_seconds() / 3600, 2)
            last_task = max(order_tasks, key=lambda t: (t["end"], t["sequence"]))
            report.append(
                _issue(
                    "LATE_ORDER",
                    f"订单 {order_id} 预计 {iso_time(completion)} 完成，晚于交期 "
                    f"{iso_time(due)}，预计延期 {delay_hours:g} 小时。",
                    severity="warning",
                    order_id=order_id,
                    operation_id=last_task["operation_id"],
                    machine_id=last_task["machine_id"],
                    worker_id=last_task["worker_id"],
                    conflict_time=due,
                    completion_time=iso_time(completion),
                    due_date=iso_time(due),
                    delay_hours=delay_hours,
                )
            )

    return report


def late_order_ids(report: Iterable[dict[str, Any]]) -> set[str]:
    return {
        issue["order_id"]
        for issue in report
        if issue.get("issue_type") == "LATE_ORDER" and issue.get("order_id")
    }
