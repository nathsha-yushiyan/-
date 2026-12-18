"""读取统一格式的 Excel 数据并导出排产结果。

标准工作簿第一张行是表头，至少包含：
orders / operations / machines / workers / skills 五张表。
表名和常见中文表头均兼容。真实企业原始多表头表格请先按 DATA_CONTRACT.md 整理。
"""

from __future__ import annotations

from io import BytesIO
from pathlib import Path
from typing import Any, Mapping
import re

import openpyxl
import pandas as pd
import xlrd

try:
    from .validator import get_field
except ImportError:
    from validator import get_field


ROOT = Path(__file__).resolve().parent
DEMO_DATA_PATH = ROOT / "data" / "demo_data.xlsx"

SHEET_ALIASES = {
    "orders": ("orders", "order", "订单", "订单表", "生产订单", "在制品"),
    "operations": ("operations", "operation", "工艺", "工序", "工艺路线", "工序表", "工艺路线表"),
    "machines": ("machines", "machine", "设备", "设备表", "设备清单"),
    "workers": ("workers", "worker", "人员", "员工", "人员表", "人员清单"),
    "skills": ("skills", "skill", "技能", "人员技能", "技能表", "人员技能表"),
    "calendars": ("calendars", "calendar", "downtime", "停机", "故障", "保养", "设备日历"),
}

SCHEDULE_COLUMNS = [
    "order_id",
    "production_id",
    "customer_order_id",
    "product_id",
    "operation_id",
    "sequence",
    "machine_id",
    "worker_id",
    "start_time",
    "end_time",
    "due_date",
    "delay_hours",
    "status",
    "version",
    "note",
]

ISSUE_COLUMNS = [
    "issue_type",
    "severity",
    "order_id",
    "operation_id",
    "machine_id",
    "worker_id",
    "conflict_time",
    "delay_hours",
    "message",
]


class DataLoaderError(ValueError):
    """Excel 无法读取或缺少必要工作表/列。"""


def _norm(value: Any) -> str:
    return re.sub(r"[\s_\-]+", "", str(value)).lower()


def _read_workbook(source: Any) -> dict[str, list[dict[str, Any]]]:
    if isinstance(source, (str, Path)):
        path = Path(source)
        if not path.exists():
            raise DataLoaderError(f"数据文件不存在：{path}")
        raw = path.read_bytes()
        source_name = path.name
    elif hasattr(source, "read"):
        raw = source.read()
        source_name = getattr(source, "name", "上传文件")
    elif isinstance(source, (bytes, bytearray)):
        raw = bytes(source)
        source_name = "上传文件"
    else:
        raise DataLoaderError("不支持的数据来源，请选择 Excel 文件。")

    if not raw:
        raise DataLoaderError("文件为空，请重新选择。")

    is_ole = raw[:8] == bytes.fromhex("d0cf11e0a1b11ae1")
    try:
        if is_ole:
            book = xlrd.open_workbook(file_contents=raw)
            result = {}
            for sheet in book.sheets():
                if sheet.nrows == 0:
                    result[sheet.name] = []
                    continue
                headers = [str(sheet.cell_value(0, c)).strip() for c in range(sheet.ncols)]
                rows = []
                for r in range(1, sheet.nrows):
                    row: dict[str, Any] = {}
                    for c, header in enumerate(headers):
                        if not header:
                            continue
                        cell = sheet.cell(r, c)
                        value = cell.value
                        if cell.ctype == xlrd.XL_CELL_DATE and value not in ("", None):
                            try:
                                value = xlrd.xldate_as_datetime(value, book.datemode)
                            except Exception:
                                pass
                        row[header] = value
                    if any(value not in (None, "") for value in row.values()):
                        rows.append(row)
                result[sheet.name] = rows
            return result

        workbook = openpyxl.load_workbook(BytesIO(raw), read_only=True, data_only=True)
        result = {}
        for sheet in workbook.worksheets:
            iterator = sheet.iter_rows(values_only=True)
            try:
                header_row = next(iterator)
            except StopIteration:
                result[sheet.title] = []
                continue
            headers = [str(value).strip() if value is not None else "" for value in header_row]
            rows = []
            for values in iterator:
                row = {
                    header: value
                    for header, value in zip(headers, values)
                    if header
                }
                if any(value not in (None, "") for value in row.values()):
                    rows.append(row)
            result[sheet.title] = rows
        workbook.close()
        return result
    except Exception as exc:
        raise DataLoaderError(
            f"无法读取 {source_name}。请确认文件未加密、未损坏，并另存为标准 xlsx/xls。原始错误：{exc}"
        ) from exc


def _find_sheet(sheets: Mapping[str, list[dict]], canonical: str) -> list[dict] | None:
    wanted = {_norm(name) for name in SHEET_ALIASES[canonical]}
    for name, rows in sheets.items():
        if _norm(name) in wanted:
            return rows
    return None


def _validate_required(canonical: str, rows: list[dict], fields: tuple[str, ...]) -> list[str]:
    if not rows:
        return [f"{canonical} 工作表没有数据行"]
    missing = []
    for field in fields:
        if not any(get_field(row, field) not in (None, "") for row in rows):
            missing.append(field)
    return missing


def load_data(source: Any) -> dict[str, Any]:
    """读取标准 Excel；也接受已经整理好的 dict 并做基本检查。"""
    if isinstance(source, Mapping):
        data = dict(source)
        warnings = list(data.get("warnings", []))
    else:
        sheets = _read_workbook(source)
        data = {}
        warnings = []
        for canonical in SHEET_ALIASES:
            rows = _find_sheet(sheets, canonical)
            if rows is not None:
                data[canonical] = rows

    required_sheets = ("orders", "operations", "machines", "workers")
    chinese_names = {
        "orders": "orders/订单",
        "operations": "operations/工艺路线",
        "machines": "machines/设备",
        "workers": "workers/人员",
        "skills": "skills/人员技能",
    }
    missing_sheets = [name for name in required_sheets if name not in data]
    if missing_sheets:
        raise DataLoaderError(
            "缺少必要工作表：" + "、".join(chinese_names[name] for name in missing_sheets)
        )

    checks = {
        "orders": ("order_id", "product_id"),
        "operations": ("product_id", "operation_id"),
        "machines": ("machine_id",),
        "workers": ("worker_id",),
    }
    errors = []
    for name, fields in checks.items():
        missing_fields = _validate_required(name, data[name], fields)
        if missing_fields:
            errors.append(f"{chinese_names[name]} 缺少必要列：{', '.join(missing_fields)}")
    if errors:
        raise DataLoaderError("；".join(errors))

    if "skills" not in data or not data.get("skills"):
        data["skills"] = []
        warnings.append("未提供 skills/人员技能表，系统只能跳过技能核验。")
    if "calendars" not in data:
        data["calendars"] = []

    # 编号重复只提示，不在这里直接丢弃数据；校验器会检查排产结果中的重复工序。
    for name, id_field in (("orders", "order_id"), ("machines", "machine_id"), ("workers", "worker_id")):
        seen = set()
        duplicates = set()
        for row in data[name]:
            value = str(get_field(row, id_field) or "").strip()
            if not value:
                continue
            if value in seen:
                duplicates.add(value)
            seen.add(value)
        if duplicates:
            shown = "、".join(sorted(duplicates)[:8])
            warnings.append(f"{chinese_names[name]} 存在重复编号：{shown}")

    data["warnings"] = warnings
    return data


def load_demo_data() -> dict[str, Any]:
    if DEMO_DATA_PATH.exists():
        return load_data(DEMO_DATA_PATH)
    raise DataLoaderError(f"默认示例数据不存在：{DEMO_DATA_PATH}")


def build_excel_bytes(schedule: list[dict[str, Any]], issues: Any = None) -> bytes:
    """生成包含排产明细、校验问题和汇总的 Excel 字节流。"""
    buffer = BytesIO()
    schedule_df = pd.DataFrame(schedule)
    for column in SCHEDULE_COLUMNS:
        if column not in schedule_df.columns:
            schedule_df[column] = ""
    schedule_df = schedule_df[SCHEDULE_COLUMNS]

    issue_rows = list(issues) if issues is not None else []
    issue_df = pd.DataFrame(issue_rows)
    for column in ISSUE_COLUMNS:
        if column not in issue_df.columns:
            issue_df[column] = ""
    issue_df = issue_df[ISSUE_COLUMNS] if issue_rows else pd.DataFrame(columns=ISSUE_COLUMNS)

    error_count = len(issues.errors) if issues is not None and hasattr(issues, "errors") else 0
    warning_count = len(issues.warnings) if issues is not None and hasattr(issues, "warnings") else 0
    summary = pd.DataFrame(
        [
            ("排产工序行数", len(schedule)),
            ("硬冲突数量", error_count),
            ("警告数量", warning_count),
            ("导出时间", pd.Timestamp.now().strftime("%Y-%m-%d %H:%M:%S")),
        ],
        columns=["指标", "数值"],
    )

    with pd.ExcelWriter(buffer, engine="openpyxl") as writer:
        schedule_df.to_excel(writer, sheet_name="排产明细", index=False)
        issue_df.to_excel(writer, sheet_name="校验问题", index=False)
        summary.to_excel(writer, sheet_name="汇总", index=False)
        for worksheet in writer.book.worksheets:
            worksheet.freeze_panes = "A2"
            for column_cells in worksheet.iter_cols(min_row=1, max_row=min(worksheet.max_row, 200)):
                length = max((len(str(cell.value or "")) for cell in column_cells), default=8)
                width = min(max(length + 2, 10), 48)
                worksheet.column_dimensions[column_cells[0].column_letter].width = width
    return buffer.getvalue()


def save_excel(schedule: list[dict[str, Any]], issues: Any, path: str | Path | None = None) -> Path:
    output = Path(path) if path else ROOT / "output" / "schedule_result.xlsx"
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_bytes(build_excel_bytes(schedule, issues))
    return output
