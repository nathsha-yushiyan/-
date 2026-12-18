"""一木乐业智能排产与进度管控系统 —— 最小可用 Web 界面。

启动：python -m streamlit run app.py
"""

from __future__ import annotations

import traceback
from copy import deepcopy
from datetime import datetime, timedelta
from pathlib import Path

import pandas as pd
import plotly.express as px
import streamlit as st

from data_loader import (
    DataLoaderError,
    build_excel_bytes,
    load_data,
    load_demo_data,
)
from replan import ReplanError, replan_schedule
from scheduler import generate_schedule, default_schedule_start
from validator import as_text, get_field, validate_schedule
from workload import (
    DEFAULT_WEEKLY_HOURS_PER_MACHINE,
    build_weekly_load,
    count_excluded_operations,
    summarize_trial,
)


ROOT = Path(__file__).resolve().parent
TEMPLATE_PATH = ROOT / "data" / "import_template.xlsx"
OUTPUT_DIR = ROOT / "output"
EXCEL_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

SCREEN_COLUMNS = {
    "order_id": "生产编号/订单",
    "product_id": "图号/产品",
    "operation_id": "工序",
    "sequence": "顺序",
    "machine_id": "设备",
    "worker_id": "人员",
    "start_time": "开始时间",
    "end_time": "结束时间",
    "due_date": "交期",
    "delay_hours": "延期小时",
    "status": "状态",
    "version": "版本",
    "note": "备注",
}

ISSUE_LABELS = {
    "issue_type": "问题类型",
    "severity": "级别",
    "order_id": "订单",
    "operation_id": "工序",
    "machine_id": "设备",
    "worker_id": "人员",
    "conflict_time": "冲突时间/交期",
    "delay_hours": "延期小时",
    "message": "中文说明",
}


def init_state() -> None:
    defaults = {
        "data": None,
        "schedule": None,
        "issues": None,
        "schedule_start": default_schedule_start(),
        "version": "v1",
        "previous_schedule": None,
        "previous_issues": None,
        "flash": "",
        "last_changes": None,
        "what_if_report": None,
    }
    for key, value in defaults.items():
        if key not in st.session_state:
            st.session_state[key] = value
    if st.session_state.data is None:
        st.session_state.data = load_demo_data()


def reset_schedule() -> None:
    st.session_state.schedule = None
    st.session_state.issues = None
    st.session_state.version = "v1"
    st.session_state.previous_schedule = None
    st.session_state.previous_issues = None
    st.session_state.last_changes = None
    st.session_state.what_if_report = None


def replace_schedule(result: list[dict], issues, version: str, message: str, changes=None) -> None:
    st.session_state.previous_schedule = deepcopy(st.session_state.schedule)
    st.session_state.previous_issues = st.session_state.issues
    st.session_state.schedule = list(result)
    st.session_state.issues = issues
    st.session_state.version = version
    st.session_state.flash = message
    st.session_state.last_changes = changes
    st.session_state.what_if_report = None
    st.rerun()


def schedule_dataframe(rows: list[dict]) -> pd.DataFrame:
    if not rows:
        return pd.DataFrame()
    df = pd.DataFrame(rows)
    columns = [column for column in SCREEN_COLUMNS if column in df.columns]
    return df[columns].rename(columns=SCREEN_COLUMNS)


def style_schedule(df: pd.DataFrame):
    """明细表着色：延期行标红，无法安排行标灰，便于一眼看出问题。"""
    if df.empty:
        return df

    def apply_row(row: pd.Series) -> list[str]:
        late = False
        if "延期小时" in row.index:
            try:
                late = float(row["延期小时"]) > 0
            except (TypeError, ValueError):
                late = False
        unplaced = row.get("状态") == "无法安排"
        if late:
            color = "background-color: #ffe0e0"
        elif unplaced:
            color = "background-color: #eeeeee"
        else:
            color = ""
        return [color] * len(row)

    return df.style.apply(apply_row, axis=1)


def export_schedule(rows: list[dict], issues, version: str) -> Path:
    """把当前计划写成 Excel 存到 output/，返回保存路径。"""
    OUTPUT_DIR.mkdir(parents=True, exist_ok=True)
    content = build_excel_bytes(rows, issues)
    stamp = datetime.now().strftime("%Y%m%d_%H%M%S")
    path = OUTPUT_DIR / f"排产结果_{version}_{stamp}.xlsx"
    path.write_bytes(content)
    return path


def issue_dataframe(issues) -> pd.DataFrame:
    if not issues:
        return pd.DataFrame()
    rows = []
    for issue in issues:
        rows.append({key: issue.get(key, "") for key in ISSUE_LABELS})
    return pd.DataFrame(rows).rename(columns=ISSUE_LABELS)


def render_schedule_tab() -> None:
    schedule = st.session_state.schedule
    if not schedule:
        st.info("请先点击左侧“开始排产”。")
        return
    df = pd.DataFrame(schedule)
    order_ids = sorted({as_text(value) for value in df.get("order_id", []) if as_text(value)})
    selected = st.multiselect("筛选生产编号/订单", options=order_ids, default=[])
    filtered = [
        row for row in schedule
        if not selected or as_text(get_field(row, "order_id")) in selected
    ]
    st.dataframe(style_schedule(schedule_dataframe(filtered)), hide_index=True)
    st.caption(f"共 {len(filtered)} 行。延期行标红，无法安排行标灰。")


def render_gantt_tab() -> None:
    schedule = st.session_state.schedule
    if not schedule:
        st.info("生成排产后显示设备时间图。")
        return
    rows = [
        row for row in schedule
        if row.get("start_time") and row.get("end_time") and row.get("machine_id")
    ]
    if not rows:
        st.warning("没有可绘制的已安排工序。")
        return
    df = pd.DataFrame(rows)
    df["start"] = pd.to_datetime(df["start_time"])
    df["end"] = pd.to_datetime(df["end_time"])
    fig = px.timeline(
        df,
        x_start="start",
        x_end="end",
        y="machine_id",
        color="order_id",
        hover_data={
            "operation_id": True,
            "worker_id": True,
            "start_time": True,
            "end_time": True,
            "order_id": False,
            "start": False,
            "end": False,
        },
    )
    fig.update_yaxes(title="设备", autorange="reversed")
    fig.update_xaxes(title="时间")
    fig.update_layout(height=max(360, df["machine_id"].nunique() * 80), legend_title_text="订单")
    st.plotly_chart(fig)


def render_issues_tab() -> None:
    issues = st.session_state.issues
    if issues is None:
        st.info("生成排产后自动执行校验。")
        return
    if issues.ok and not issues.warnings:
        st.success("校验通过：未发现硬冲突、漏排或延期警告。")
    else:
        if issues.errors:
            st.error(f"发现 {len(issues.errors)} 个硬冲突/未安排问题。")
            st.dataframe(issue_dataframe(issues.errors), hide_index=True)
        if issues.warnings:
            st.warning(f"发现 {len(issues.warnings)} 条警告。")
            st.dataframe(issue_dataframe(issues.warnings), hide_index=True)
    st.caption("延期属于警告；设备重叠、人员冲突、工序颠倒、技能不符和停机冲突属于硬错误。")


def render_data_tab() -> None:
    data = st.session_state.data
    table_labels = {
        "orders": "订单/在制品",
        "operations": "工艺路线",
        "machines": "设备",
        "workers": "人员",
        "skills": "技能",
        "calendars": "停机日历",
    }
    options = [key for key in table_labels if data.get(key)]
    if not options:
        st.info("暂无可预览数据。")
        return
    selected = st.selectbox("选择数据表", options, format_func=lambda key: table_labels[key])
    st.dataframe(pd.DataFrame(data.get(selected, [])), hide_index=True)


LOAD_STATUS_LABELS = {
    "normal": "正常",
    "high": "高负荷（≥90%）",
    "overload": "超载",
    "unconfigured": "未设产能",
    "missing_machines": "未匹配设备类别",
}


def render_load_section(schedule: list[dict], data: dict) -> None:
    st.subheader("工序类别周负荷")
    weekly_hours = st.number_input(
        "每台设备每周可用工时",
        min_value=0.0,
        max_value=168.0,
        value=DEFAULT_WEEKLY_HOURS_PER_MACHINE,
        step=5.0,
        help="默认 120 小时 = 20 小时/天 × 6 天，只是可修改的演示口径；0 表示只统计负荷，不计算负荷率。",
    )
    try:
        load_rows = build_weekly_load(schedule, data, weekly_hours)
    except ValueError as exc:
        st.error(str(exc))
        return

    excluded_count = count_excluded_operations(schedule)
    if excluded_count:
        st.warning(
            f"另有 {excluded_count} 条未安排、缺少起止时间或时间无效的工序未计入负荷；"
            "请先在“校验与延期”和排产明细中处理，避免低估实际工作量。"
        )
    if not load_rows:
        st.warning("当前没有可统计的已安排工序。")
        return

    overload = [row for row in load_rows if row["status"] == "overload"]
    high = [row for row in load_rows if row["status"] == "high"]
    missing = [row for row in load_rows if row["status"] == "missing_machines"]
    total_load = sum(row["load_hours"] for row in load_rows)
    week_count = len({row["week"] for row in load_rows})

    col1, col2, col3, col4 = st.columns(4)
    col1.metric("统计周数", week_count)
    col2.metric("总占用工时", f"{total_load:.1f} h")
    col3.metric("超载类别周", len(overload))
    col4.metric("高负荷类别周", len(high))

    table_rows = []
    for row in load_rows:
        utilization = row["utilization"]
        overload_hours = row["overload_hours"]
        table_rows.append(
            {
                "周": row["week"],
                "日期范围": row["period"],
                "工序类别": row["machine_group"],
                "负荷工时": f"{row['load_hours']:.1f}",
                "设备数": row["machine_count"],
                "产能工时": (
                    f"{row['capacity_hours']:.1f}" if row["machine_count"] else "未匹配"
                ),
                "负荷率": f"{utilization:.0%}" if utilization is not None else "—",
                "超载工时": (
                    f"{overload_hours:.1f}" if overload_hours is not None else "—"
                ),
                "订单数": row["order_count"],
                "状态": LOAD_STATUS_LABELS.get(row["status"], row["status"]),
            }
        )
    st.dataframe(pd.DataFrame(table_rows), hide_index=True)

    chart_df = pd.DataFrame(load_rows)
    fig = px.bar(
        chart_df,
        x="period",
        y="load_hours",
        color="machine_group",
        barmode="group",
        hover_data={
            "week": True,
            "machine_group": False,
            "load_hours": ":.1f",
            "machine_count": True,
            "capacity_hours": ":.1f",
            "order_count": True,
        },
        labels={"period": "周（周一至周日）", "load_hours": "负荷工时", "machine_group": "工序类别"},
    )
    fig.update_layout(height=380, legend_title_text="工序类别")
    st.plotly_chart(fig)

    for row in overload[:6]:
        st.error(
            f"{row['week']} {row['machine_group']}：负荷 {row['load_hours']:.1f}h，"
            f"产能 {row['capacity_hours']:.1f}h，超载 {row['overload_hours']:.1f}h。"
        )
    if len(overload) > 6:
        st.caption(f"另有 {len(overload) - 6} 个超载类别周，请查看上表。")
    if high:
        st.warning(f"有 {len(high)} 个“周 × 工序类别”负荷率达到 90% 以上，请提前关注产能。")
    if missing:
        st.warning(f"有 {len(missing)} 个类别未匹配到设备清单，无法计算设备数量和产能。")
    if weekly_hours == 0:
        st.info("当前只显示负荷工时；把“每台设备每周可用工时”调大后可查看负荷率。")
    elif not overload and not high and not missing:
        st.success("按当前填写的周产能口径，未发现高负荷或超载类别。")

    st.caption(
        "统计口径：按任务开始/结束的自然时长跨周分摊，周一为一周起点；"
        "周产能 = 类别设备数 × 每台周可用工时。设备类别按 machines.machine_group "
        "的原始字符串分组，组合类别不拆分、不与其他类别合并。"
        "当前初始排产和重排均按设备、人员连续可用时间估算，负荷也按自然时长计算；"
        "正式接入班次、节假日和保养日历前仅作演示。周产能未扣除人员资格和效率差异，"
        "只用于粗粒度预警，不能替代逐台设备详细排产。"
    )


def render_trial_section(schedule: list[dict], data: dict) -> None:
    st.divider()
    st.subheader("新订单接单试算（不覆盖当前计划）")
    product_ids = sorted({
        as_text(get_field(operation, "product_id"))
        for operation in data.get("operations", [])
        if as_text(get_field(operation, "product_id"))
    })
    default_due = datetime.now().replace(hour=18, minute=0, second=0, microsecond=0) + timedelta(days=7)

    with st.form("what_if_order_form"):
        col1, col2, col3 = st.columns(3)
        order_id = col1.text_input("试算订单编号", value="TRIAL-DEMO-001")
        product_id = col2.selectbox("试算产品/图号", options=product_ids)
        quantity = col3.number_input("试算数量", min_value=1, value=1)
        col4, col5 = st.columns(2)
        due_date = col4.datetime_input("试算客户交期", value=default_due)
        baseline = col5.datetime_input("试算重排基准时间", value=st.session_state.schedule_start)
        priority = st.number_input("试算优先级（越大越优先）", min_value=0, value=10)
        submitted = st.form_submit_button("仅试算，不替换计划")

    if submitted:
        order_id = order_id.strip()
        st.session_state.what_if_report = None
        if not order_id:
            st.error("请填写试算订单编号。")
            return
        event = {
            "type": "urgent_order",
            "order": {
                "order_id": order_id,
                "product_id": product_id,
                "quantity": quantity,
                "priority": priority,
                "due_date": due_date.isoformat(),
                "status": "未开始",
            },
        }
        try:
            result = replan_schedule(
                deepcopy(schedule),
                event,
                data,
                {"replan_time": baseline, "version": "what_if"},
            )
        except Exception as exc:
            st.error(f"试算失败：{exc}")
            with st.expander("详细报错（开发排查用）"):
                st.code(traceback.format_exc())
            return

        if not result.success:
            report = {
                "success": False,
                "order_id": order_id,
                "message": result.message,
                "errors": list(result.issues.errors),
                "plan_version": st.session_state.version,
            }
        else:
            report = {
                "success": True,
                "order_id": order_id,
                "message": result.message,
                "summary": summarize_trial(result, order_id),
                "changes": len(result.changes),
                "new_late_orders": list(result.new_late_orders),
                "plan_version": st.session_state.version,
                "errors": [],
            }
        st.session_state.what_if_report = report

    report = st.session_state.what_if_report
    if not report:
        st.caption("试算只生成临时结果，不会改变当前排产、版本号或撤销记录。")
        return

    if not report["success"]:
        st.error(f"试算未通过：{report['message']} 当前计划未改变。")
        if report.get("errors"):
            st.dataframe(issue_dataframe(report["errors"]), hide_index=True)
    else:
        summary = report["summary"]
        order_id = report["order_id"]
        other_late = [value for value in report["new_late_orders"] if value != order_id]
        complete = (
            summary["found"]
            and summary["total_operations"] > 0
            and summary["scheduled_operations"] == summary["total_operations"]
        )
        if not complete:
            st.warning("试算订单未能完整安排，需要人工调整或核实工艺路线；当前计划未改变。")
        elif summary["late"] or other_late:
            details = []
            if summary["late"]:
                details.append(f"试算订单预计延期 {summary['delay_hours']:.1f} 小时")
            if other_late:
                details.append("其他订单新增延期：" + "、".join(other_late))
            st.warning("可以生成临时计划，但存在交付风险：" + "；".join(details) + "。当前计划未改变。")
        else:
            st.success("试算订单可完整排入，且未发现该订单或其他订单新增延期。当前计划未改变。")

        col1, col2, col3, col4 = st.columns(4)
        col1.metric(
            "试算工序",
            f"{summary['scheduled_operations']}/{summary['total_operations']}",
        )
        col2.metric("试算订单延期", f"{summary['delay_hours']:.1f} h")
        col3.metric("牵动原计划工序", report["changes"])
        col4.metric(
            "试算最新完成",
            summary["latest_end"][5:16].replace("T", " ") if summary["latest_end"] else "—",
        )
        if report["new_late_orders"]:
            st.caption("新增延期订单：" + "、".join(report["new_late_orders"]))

    st.caption(
        f"当前页面计划仍为 {report['plan_version']}。以上只是基于现有数据、规则和 "
        "重排基准时间的 What-if 结果，不构成正式交期承诺；如需采用，请使用“紧急插单”。"
    )


def render_capacity_tab() -> None:
    schedule = st.session_state.schedule
    if not schedule:
        st.info("请先生成基础排产，再查看负荷或进行接单试算。")
        return
    render_load_section(schedule, st.session_state.data)
    render_trial_section(schedule, st.session_state.data)


def render_urgent_tab() -> None:
    schedule = st.session_state.schedule
    data = st.session_state.data
    if not schedule:
        st.info("请先生成基础排产，再进行紧急插单。")
        return
    product_ids = sorted({
        as_text(get_field(operation, "product_id"))
        for operation in data.get("operations", [])
        if as_text(get_field(operation, "product_id"))
    })
    default_due = datetime.now().replace(hour=18, minute=0, second=0, microsecond=0) + timedelta(days=3)
    with st.form("urgent_order_form"):
        st.subheader("新增紧急订单")
        col1, col2, col3 = st.columns(3)
        order_id = col1.text_input("生产编号/订单号", value="U-DEMO-001")
        product_id = col2.selectbox("产品/图号", options=product_ids)
        quantity = col3.number_input("数量", min_value=1, value=1)
        col4, col5 = st.columns(2)
        due_date = col4.datetime_input("客户交期", value=default_due)
        baseline = col5.datetime_input("重排基准时间（此前开工保持不动）", value=st.session_state.schedule_start)
        priority = st.number_input("优先级（越大越优先）", min_value=0, value=10)
        submitted = st.form_submit_button("紧急插单并重排")

    if submitted:
        event = {
            "type": "urgent_order",
            "order": {
                "order_id": order_id.strip(),
                "product_id": product_id,
                "quantity": quantity,
                "priority": priority,
                "due_date": due_date.isoformat(),
                "status": "未开始",
            },
        }
        try:
            result = replan_schedule(
                schedule,
                event,
                data,
                {"replan_time": baseline, "version": "urgent_v2"},
            )
        except ReplanError as exc:
            st.error(f"无法执行插单，原计划未改变：{exc}")
            return
        if not result.success:
            st.error(result.message + " 原计划未替换，请查看以下问题。")
            st.dataframe(issue_dataframe(result.issues.errors), hide_index=True)
            return
        replace_schedule(
            result,
            result.issues,
            "urgent_v2",
            f"紧急插单完成：{result.message}",
            {"changes": result.changes, "new_late_orders": result.new_late_orders},
        )


def render_failure_tab() -> None:
    schedule = st.session_state.schedule
    data = st.session_state.data
    if not schedule:
        st.info("请先生成基础排产，再模拟设备故障。")
        return
    machine_ids = sorted({
        as_text(get_field(machine, "machine_id"))
        for machine in data.get("machines", [])
        if as_text(get_field(machine, "machine_id"))
    })
    with st.form("machine_failure_form"):
        st.subheader("设备故障重排")
        machine_id = st.selectbox("故障设备", options=machine_ids)
        col1, col2, col3 = st.columns(3)
        fault_start = col1.datetime_input("故障开始", value=st.session_state.schedule_start)
        fault_end = col2.datetime_input("故障结束", value=st.session_state.schedule_start + timedelta(hours=4))
        baseline = col3.datetime_input("重排基准时间", value=st.session_state.schedule_start)
        reason = st.text_input("原因", value="设备突发故障")
        submitted = st.form_submit_button("加入故障时段并重排")

    if submitted:
        event = {
            "type": "machine_failure",
            "machine_id": machine_id,
            "start_time": fault_start.isoformat(),
            "end_time": fault_end.isoformat(),
            "reason": reason,
        }
        try:
            result = replan_schedule(
                schedule,
                event,
                data,
                {"replan_time": baseline, "version": "failure_v2"},
            )
        except ReplanError as exc:
            st.error(f"无法执行故障重排，原计划未改变：{exc}")
            return
        if not result.success:
            st.error(result.message + " 原计划未替换，请查看以下问题。")
            st.dataframe(issue_dataframe(result.issues.errors), hide_index=True)
            return
        replace_schedule(
            result,
            result.issues,
            "failure_v2",
            f"设备故障重排完成：{result.message}",
            {"changes": result.changes, "new_late_orders": result.new_late_orders},
        )


def main() -> None:
    st.set_page_config(page_title="一木乐业智能排产", page_icon="🏭", layout="wide")
    init_state()

    st.title("一木乐业智能排产与进度管控")
    st.caption("WJ-2026-04 · 最小可用版本 · 本地运行，不依赖在线 AI")

    if st.session_state.flash:
        st.success(st.session_state.flash)
        st.session_state.flash = ""

    with st.sidebar:
        st.header("1. 数据")
        source = st.radio("数据来源", ["内置示例数据", "上传标准 Excel"], horizontal=False)
        if source == "内置示例数据":
            if st.button("重新载入示例数据"):
                try:
                    st.session_state.data = load_demo_data()
                    reset_schedule()
                    st.success("示例数据已载入。")
                    st.rerun()
                except DataLoaderError as exc:
                    st.error(str(exc))
        else:
            uploaded = st.file_uploader("上传 xlsx / xls / xlsm", type=["xlsx", "xls", "xlsm"])
            if uploaded is not None and st.button("读取并导入"):
                try:
                    st.session_state.data = load_data(uploaded)
                    reset_schedule()
                    st.success("数据导入成功。")
                    st.rerun()
                except DataLoaderError as exc:
                    st.error(str(exc))
        if TEMPLATE_PATH.exists():
            st.download_button(
                "下载 Excel 导入模板",
                data=TEMPLATE_PATH.read_bytes(),
                file_name="一木乐业排产导入模板.xlsx",
                mime="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            )

        warnings = st.session_state.data.get("warnings", [])
        for warning in warnings:
            st.warning(warning)

        st.header("2. 排产参数")
        schedule_start = st.datetime_input(
            "计划开始时间",
            value=st.session_state.schedule_start,
            key="schedule_start_input",
        )
        st.session_state.schedule_start = schedule_start
        priority_first = st.checkbox("先按优先级，再按交期", value=False)
        if st.button("开始排产", type="primary"):
            try:
                with st.spinner("正在排产，请稍候…"):
                    schedule = generate_schedule(
                        st.session_state.data,
                        {"schedule_start": schedule_start, "priority_first": priority_first},
                    )
                    issues = validate_schedule(schedule, st.session_state.data)
                st.session_state.schedule = schedule
                st.session_state.issues = issues
                st.session_state.version = "v1"
                st.session_state.previous_schedule = None
                st.session_state.previous_issues = None
                st.session_state.last_changes = None
                st.session_state.what_if_report = None
                st.rerun()
            except Exception as exc:
                st.error(f"排产失败：{exc}")
                with st.expander("详细报错（开发排查用）"):
                    st.code(traceback.format_exc())

        if st.session_state.schedule:
            st.header("3. 结果")
            issues = st.session_state.issues
            st.caption(f"当前版本：{st.session_state.version}")
            if st.button("导出 Excel 到 output/"):
                try:
                    saved = export_schedule(
                        st.session_state.schedule, issues, st.session_state.version
                    )
                    st.success(f"已保存：{saved}")
                except Exception as exc:
                    st.error(f"导出失败：{exc}")
                    with st.expander("详细报错（开发排查用）"):
                        st.code(traceback.format_exc())
            st.download_button(
                "或直接下载 Excel",
                data=build_excel_bytes(st.session_state.schedule, issues),
                file_name=f"排产结果_{st.session_state.version}.xlsx",
                mime=EXCEL_MIME,
            )
            if st.session_state.previous_schedule is not None and st.button("撤销上次重排"):
                st.session_state.schedule = st.session_state.previous_schedule
                st.session_state.issues = st.session_state.previous_issues
                st.session_state.version = "v1"
                st.session_state.previous_schedule = None
                st.session_state.previous_issues = None
                st.session_state.what_if_report = None
                st.rerun()

    schedule = st.session_state.schedule
    issues = st.session_state.issues
    if schedule and issues is not None:
        scheduled_count = sum(1 for row in schedule if row.get("start_time") and row.get("end_time"))
        unscheduled_count = len(schedule) - scheduled_count
        late_count = sum(1 for issue in issues if issue["issue_type"] == "LATE_ORDER")
        col1, col2, col3, col4, col5 = st.columns(5)
        col1.metric("排产行数", len(schedule))
        col2.metric("已安排工序", scheduled_count)
        col3.metric("无法安排", unscheduled_count)
        col4.metric("延期订单", late_count)
        col5.metric("硬冲突", len(issues.errors))

    if st.session_state.last_changes:
        changes = st.session_state.last_changes
        with st.expander(
            f"本次重排变化：{len(changes['changes'])} 道工序；新增延期订单："
            f"{', '.join(changes['new_late_orders']) or '无'}",
            expanded=False,
        ):
            st.dataframe(pd.DataFrame(changes["changes"]), hide_index=True)

    tabs = st.tabs(["排产明细", "设备甘特图", "校验与延期", "紧急插单", "设备故障", "周负荷与接单", "数据预览"])
    with tabs[0]:
        render_schedule_tab()
    with tabs[1]:
        render_gantt_tab()
    with tabs[2]:
        render_issues_tab()
    with tabs[3]:
        render_urgent_tab()
    with tabs[4]:
        render_failure_tab()
    with tabs[5]:
        render_capacity_tab()
    with tabs[6]:
        render_data_tab()


if __name__ == "__main__":
    main()
