"""完整 UI 场景验收：普通排产、插单、故障、撤销、导出、周负荷和接单试算。

运行：python -I -X utf8 tests/check_scenarios.py
也可把 app.py 路径作为唯一参数传入。

该脚本不会被 tests/run_tests.py 的 test_*.py 自动发现；会校验并删除本次
新生成的 urgent_v2/failure_v2 导出文件，不删除 output/ 中的已有文件。
"""

from __future__ import annotations

import sys
from datetime import datetime
from pathlib import Path

import openpyxl
from streamlit.testing.v1 import AppTest

ROOT = Path(__file__).resolve().parents[1]
START = datetime(2026, 12, 17, 7, 0)


def widget(at: AppTest, kind: str, label: str):
    matches = [element for element in getattr(at, kind) if element.label == label]
    if len(matches) != 1:
        raise AssertionError(
            f"{kind} label {label!r}: expected 1, found {len(matches)}; "
            f"labels={[element.label for element in getattr(at, kind)]}"
        )
    return matches[0]


def stage_value(at: AppTest, kind: str, label: str, value) -> None:
    """填写表单字段但不立即 rerun；表单在提交时一次性读取全部字段。"""
    widget(at, kind, label).set_value(value)


def click(at: AppTest, label: str) -> None:
    widget(at, "button", label).click().run()


def assert_no_exception(at: AppTest) -> None:
    if at.exception:
        details = "\n".join(str(exc.value) for exc in at.exception)
        raise AssertionError(f"Streamlit exception:\n{details}")


def start_schedule(app_path: Path) -> AppTest:
    at = AppTest.from_file(str(app_path), default_timeout=45).run()
    assert_no_exception(at)
    stage_value(at, "datetime_input", "计划开始时间", START)
    click(at, "开始排产")
    assert_no_exception(at)

    rows = at.session_state["schedule"]
    report = at.session_state["issues"]
    # 与当前 data/demo_data.xlsx 的 12 张订单、56 条工序绑定；扩充示例时同步调整。
    if len(rows) != 56:
        raise AssertionError(f"Expected 56 demo operations, got {len(rows)}")
    if len(report.errors):
        messages = [issue.get("message") for issue in report.errors]
        raise AssertionError(f"Initial schedule has hard errors: {messages}")
    print(f"initial: rows={len(rows)}, errors=0, warnings={len(report.warnings)}")
    return at


def export_and_verify(at: AppTest, app_path: Path, version: str) -> Path:
    output_dir = app_path.parent / "output"
    output_dir.mkdir(exist_ok=True)
    before = {path.resolve() for path in output_dir.glob("*.xlsx")}
    click(at, "导出 Excel 到 output/")
    assert_no_exception(at)
    after = {path.resolve() for path in output_dir.glob("*.xlsx")}
    created = sorted(after - before, key=lambda path: path.stat().st_mtime_ns)
    if len(created) != 1:
        raise AssertionError(f"Expected one new export, found {created}")

    path = created[0]
    if version not in path.name:
        raise AssertionError(f"Export filename does not contain {version}: {path.name}")
    rows = at.session_state["schedule"]
    workbook = openpyxl.load_workbook(path, read_only=True, data_only=True)
    try:
        if workbook.sheetnames != ["排产明细", "校验问题", "汇总"]:
            raise AssertionError(f"Unexpected sheets: {workbook.sheetnames}")
        detail = workbook["排产明细"]
        if detail.max_row != len(rows) + 1:
            raise AssertionError(
                f"Export rows={detail.max_row - 1}, current schedule rows={len(rows)}"
            )
    finally:
        workbook.close()

    print(f"export: {path.name}, rows={len(rows)}")
    return path


def parse_time(value):
    return datetime.fromisoformat(str(value)) if value else None


def check_urgent(app_path: Path) -> None:
    print("\n[urgent insertion]")
    at = start_schedule(app_path)
    old_rows = [dict(row) for row in at.session_state["schedule"]]
    baseline = datetime(2026, 12, 17, 8, 0)

    stage_value(at, "text_input", "生产编号/订单号", "U-UI-001")
    stage_value(at, "datetime_input", "客户交期", datetime(2026, 12, 23, 18, 0))
    stage_value(
        at,
        "datetime_input",
        "重排基准时间（此前开工保持不动）",
        baseline,
    )
    click(at, "紧急插单并重排")
    assert_no_exception(at)

    if at.session_state["version"] != "urgent_v2":
        raise AssertionError(f"Version did not change: {at.session_state['version']}")
    rows = at.session_state["schedule"]
    if not any(str(row.get("order_id")) == "U-UI-001" for row in rows):
        raise AssertionError("Urgent order U-UI-001 missing from new schedule")
    report = at.session_state["issues"]
    if len(report.errors):
        messages = [issue.get("message") for issue in report.errors]
        raise AssertionError(f"Urgent schedule has hard errors: {messages}")

    new_by_key = {
        (str(row.get("order_id")), str(row.get("operation_id"))): row for row in rows
    }
    fixed_count = 0
    for old in old_rows:
        old_start = parse_time(old.get("start_time"))
        if not old_start or old_start >= baseline:
            continue
        fixed_count += 1
        new = new_by_key[(str(old.get("order_id")), str(old.get("operation_id")))]
        for field in ("machine_id", "worker_id", "start_time", "end_time"):
            if old.get(field) != new.get(field):
                raise AssertionError(
                    f"Fixed task changed: {old.get('order_id')}/"
                    f"{old.get('operation_id')} {field}: {old.get(field)} -> {new.get(field)}"
                )
    if fixed_count == 0:
        raise AssertionError("Test did not cover any already-started task")

    changes = at.session_state["last_changes"]
    print(
        f"urgent: rows={len(rows)}, fixed_started={fixed_count}, "
        f"changes={len(changes['changes'])}, errors=0"
    )
    exported = export_and_verify(at, app_path, "urgent_v2")

    click(at, "撤销上次重排")
    assert_no_exception(at)
    if at.session_state["version"] != "v1":
        raise AssertionError("Undo did not restore v1")
    if any(str(row.get("order_id")) == "U-UI-001" for row in at.session_state["schedule"]):
        raise AssertionError("Undo did not remove urgent order")
    print("undo: restored v1 and removed urgent order")
    exported.unlink()


def check_failure(app_path: Path) -> None:
    print("\n[machine failure]")
    at = start_schedule(app_path)
    old_rows = at.session_state["schedule"]
    fault_start = datetime(2026, 12, 17, 8, 30)
    fault_end = datetime(2026, 12, 17, 12, 0)

    candidates = set()
    for row in old_rows:
        start = parse_time(row.get("start_time"))
        end = parse_time(row.get("end_time"))
        machine = row.get("machine_id")
        if machine and start and end and start < fault_end and end > fault_start:
            candidates.add(str(machine))
    if not candidates:
        raise AssertionError("No machine has an operation in the selected fault interval")
    machine = sorted(candidates)[0]

    stage_value(at, "selectbox", "故障设备", machine)
    stage_value(at, "datetime_input", "故障开始", fault_start)
    stage_value(at, "datetime_input", "故障结束", fault_end)
    stage_value(at, "datetime_input", "重排基准时间", START)
    click(at, "加入故障时段并重排")
    assert_no_exception(at)

    if at.session_state["version"] != "failure_v2":
        raise AssertionError(f"Version did not change: {at.session_state['version']}")
    rows = at.session_state["schedule"]
    report = at.session_state["issues"]
    if len(report.errors):
        messages = [issue.get("message") for issue in report.errors]
        raise AssertionError(f"Failure schedule has hard errors: {messages}")

    overlaps = []
    for row in rows:
        start = parse_time(row.get("start_time"))
        end = parse_time(row.get("end_time"))
        if (
            str(row.get("machine_id")) == machine
            and start
            and end
            and start < fault_end
            and end > fault_start
        ):
            overlaps.append((row.get("order_id"), row.get("operation_id"), start, end))
    if overlaps:
        raise AssertionError(f"Tasks still overlap failure interval: {overlaps}")

    changes = at.session_state["last_changes"]
    print(
        f"failure: machine={machine}, changes={len(changes['changes'])}, "
        f"new_late={changes['new_late_orders']}, errors=0, fault_interval_clear=True"
    )
    exported = export_and_verify(at, app_path, "failure_v2")
    exported.unlink()


def check_invalid_failure(app_path: Path) -> None:
    print("\n[invalid failure preserves plan]")
    at = start_schedule(app_path)
    before = [dict(row) for row in at.session_state["schedule"]]

    stage_value(at, "datetime_input", "故障开始", datetime(2026, 12, 17, 12, 0))
    stage_value(at, "datetime_input", "故障结束", datetime(2026, 12, 17, 8, 0))
    stage_value(at, "datetime_input", "重排基准时间", START)
    click(at, "加入故障时段并重排")
    assert_no_exception(at)

    if not at.error:
        raise AssertionError("Invalid failure interval did not show an error")
    if at.session_state["version"] != "v1":
        raise AssertionError("Invalid failure changed plan version")
    if before != at.session_state["schedule"]:
        raise AssertionError("Invalid failure changed original schedule")
    print("invalid failure: Chinese error shown, original schedule unchanged")


def check_capacity_and_trial(app_path: Path) -> None:
    print("\n[weekly load and what-if order]")
    at = start_schedule(app_path)
    before = [dict(row) for row in at.session_state["schedule"]]

    stage_value(at, "text_input", "试算订单编号", "T-UI-001")
    stage_value(at, "datetime_input", "试算客户交期", datetime(2026, 12, 23, 18, 0))
    stage_value(at, "datetime_input", "试算重排基准时间", START)
    click(at, "仅试算，不替换计划")
    assert_no_exception(at)

    report = at.session_state["what_if_report"]
    if not report or not report.get("success"):
        message = report.get("message") if report else "missing report"
        raise AssertionError(f"What-if trial failed: {message}")
    if at.session_state["version"] != "v1":
        raise AssertionError("What-if changed current plan version")
    if before != at.session_state["schedule"]:
        raise AssertionError("What-if changed current schedule")
    if any(str(row.get("order_id")) == "T-UI-001" for row in at.session_state["schedule"]):
        raise AssertionError("What-if order was written into current schedule")
    if len(at.get("plotly_chart")) < 2:
        raise AssertionError("Weekly load chart was not rendered")

    summary = report["summary"]
    print(
        f"what-if: operations={summary['scheduled_operations']}/"
        f"{summary['total_operations']}, late={summary['late']}, "
        f"changes={report['changes']}, current_plan_unchanged=True"
    )

    # 人为把一行改成未安排，负荷页必须明确提示有多少工序未计入。
    at.session_state["schedule"][0]["start_time"] = None
    at.session_state["schedule"][0]["end_time"] = None
    at.run()
    assert_no_exception(at)
    warnings = [warning.value for warning in at.warning]
    if not any("另有 1 条" in message and "未计入负荷" in message for message in warnings):
        raise AssertionError(f"Missing excluded-operation warning: {warnings}")
    print("excluded rows: warning shown for 1 uncounted operation")


def main() -> int:
    app_path = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else ROOT / "app.py"
    check_urgent(app_path)
    check_failure(app_path)
    check_capacity_and_trial(app_path)
    check_invalid_failure(app_path)
    print("\nALL UI SCENARIO CHECKS PASSED")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
