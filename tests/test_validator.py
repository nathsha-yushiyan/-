from __future__ import annotations

import unittest

from validator import DataIndex, validate_schedule
from tests.demo_data import cloned_schedule, find_row, make_data


class ValidatorTests(unittest.TestCase):
    def setUp(self):
        self.data = make_data()

    def types(self, schedule, calendars=None):
        report = validate_schedule(schedule, self.data, calendars)
        return report, {issue["issue_type"] for issue in report}

    def test_valid_schedule_has_no_errors(self):
        report, types = self.types(cloned_schedule())
        self.assertTrue(report.ok, [issue["message"] for issue in report.errors])
        self.assertNotIn("SKILL_CHECK_SKIPPED", types)

    def test_operation_sequence_conflict(self):
        schedule = cloned_schedule()
        row = find_row(schedule, "O1", "OP20")
        row["start_time"] = "2026-12-17T09:00:00"
        row["end_time"] = "2026-12-17T10:30:00"
        report, types = self.types(schedule)
        self.assertIn("ORDER_SEQUENCE_CONFLICT", types)
        issue = next(i for i in report if i["issue_type"] == "ORDER_SEQUENCE_CONFLICT")
        self.assertEqual(issue["order_id"], "O1")
        self.assertEqual(issue["related_operation_id"], "OP10")

    def test_machine_overlap(self):
        schedule = cloned_schedule()
        row = find_row(schedule, "O2", "OP10")
        row["machine_id"] = "M10"  # W3 与 O1 的 W1 不同，只制造设备冲突
        row["start_time"] = "2026-12-17T08:00:00"
        row["end_time"] = "2026-12-17T10:00:00"
        _, types = self.types(schedule)
        self.assertIn("MACHINE_OVERLAP", types)
        self.assertNotIn("WORKER_OVERLAP", types)

    def test_worker_overlap(self):
        schedule = cloned_schedule()
        row = find_row(schedule, "O2", "OP10")
        row["worker_id"] = "W1"  # 两台设备不同，只制造人员冲突
        row["start_time"] = "2026-12-17T08:00:00"
        row["end_time"] = "2026-12-17T10:00:00"
        _, types = self.types(schedule)
        self.assertIn("WORKER_OVERLAP", types)
        self.assertNotIn("MACHINE_OVERLAP", types)

    def test_skill_mismatch(self):
        schedule = cloned_schedule()
        find_row(schedule, "O1", "OP10")["worker_id"] = "W2"
        _, types = self.types(schedule)
        self.assertIn("WORKER_SKILL_MISMATCH", types)

    def test_machine_capability_mismatch(self):
        schedule = cloned_schedule()
        find_row(schedule, "O1", "OP10")["machine_id"] = "M20"
        _, types = self.types(schedule)
        self.assertIn("MACHINE_CAPABILITY_MISMATCH", types)

    def test_downtime_conflict(self):
        calendars = [
            {
                "machine_id": "M10",
                "start_time": "2026-12-17T09:00:00",
                "end_time": "2026-12-17T11:00:00",
                "reason": "计划维修",
            }
        ]
        report, types = self.types(cloned_schedule(), calendars)
        self.assertIn("DOWNTIME_CONFLICT", types)
        issue = next(i for i in report if i["issue_type"] == "DOWNTIME_CONFLICT")
        self.assertEqual(issue["machine_id"], "M10")
        self.assertIn("计划维修", issue["message"])

    def test_missing_operation(self):
        schedule = cloned_schedule()
        schedule = [row for row in schedule if not (row["order_id"] == "O1" and row["operation_id"] == "OP20")]
        _, types = self.types(schedule)
        self.assertIn("MISSING_OPERATION", types)

    def test_invalid_time_range(self):
        schedule = cloned_schedule()
        row = find_row(schedule, "O1", "OP10")
        row["end_time"] = "2026-12-17T07:00:00"
        _, types = self.types(schedule)
        self.assertIn("INVALID_TIME_RANGE", types)

    def test_unscheduled_operation_requires_reason(self):
        schedule = cloned_schedule()
        row = find_row(schedule, "O1", "OP20")
        row["status"] = "无法安排"
        row["note"] = ""
        _, types = self.types(schedule)
        self.assertIn("OPERATION_UNSCHEDULED", types)
        self.assertIn("MISSING_UNSCHEDULED_REASON", types)

    def test_late_order_is_warning_not_hard_conflict(self):
        schedule = cloned_schedule()
        row = find_row(schedule, "O1", "OP20")
        row["start_time"] = "2026-12-20T19:00:00"
        row["end_time"] = "2026-12-20T20:30:00"
        report, types = self.types(schedule)
        self.assertIn("LATE_ORDER", types)
        self.assertTrue(report.ok)
        issue = next(i for i in report if i["issue_type"] == "LATE_ORDER")
        self.assertGreater(issue["delay_hours"], 2)

    def test_issue_has_required_fields(self):
        schedule = cloned_schedule()
        find_row(schedule, "O1", "OP10")["worker_id"] = "W2"
        report = validate_schedule(schedule, self.data)
        issue = report.errors[0]
        for field in (
            "issue_type",
            "order_id",
            "operation_id",
            "machine_id",
            "worker_id",
            "conflict_time",
            "message",
        ):
            self.assertIn(field, issue)

    def test_chinese_column_names(self):
        schedule = [
            {
                "订单号": "O1",
                "工序号": "OP10",
                "设备编号": "M10",
                "人员编号": "W1",
                "开始时间": "2026-12-17 08:00:00",
                "结束时间": "2026-12-17 10:00:00",
                "状态": "未开始",
            }
        ]
        data = {
            "订单": [{"订单号": "O1", "产品编号": "P1", "交期": "2026-12-20 18:00:00"}],
            "工序": [
                {"产品编号": "P1", "工序号": "OP10", "顺序": 10, "设备类别": "turning"},
                {"产品编号": "P1", "工序号": "OP20", "顺序": 20, "设备类别": "milling"},
            ],
            "设备": [{"设备编号": "M10", "设备类别": "turning"}],
            "人员": [{"人员编号": "W1"}],
            "技能表": [{"人员编号": "W1", "工序号": "OP10"}],
        }
        report = validate_schedule(schedule, data)
        types = {issue["issue_type"] for issue in report}
        self.assertIn("MISSING_OPERATION", types)
        self.assertNotIn("MISSING_ID", types)

    def test_actual_skill_table_chinese_levels(self):
        data = make_data()
        data["skills"] = [
            {"姓名": "W1", "工种": "turning", "技能水平定级": "初级"},
            {"姓名": "W3", "工种": "turning", "技能水平定级": "高级"},
            {"姓名": "W2", "工种": "milling", "技能水平定级": "高级"},
        ]
        data["operations"][0]["required_level"] = "高级"  # O1/OP10：五轴等关键设备要求高级

        schedule = cloned_schedule()
        find_row(schedule, "O1", "OP10")["worker_id"] = "W1"
        report = validate_schedule(schedule, data)
        self.assertIn("WORKER_SKILL_MISMATCH", {i["issue_type"] for i in report})

        find_row(schedule, "O1", "OP10")["worker_id"] = "W3"
        report = validate_schedule(schedule, data)
        self.assertNotIn("WORKER_SKILL_MISMATCH", {i["issue_type"] for i in report.errors})

    def test_wip_production_numbers_are_unique_even_under_same_customer_order(self):
        data = make_data()
        data["orders"] = [
            {
                "生产编号": "YM26-001-1",
                "订单编号": "YMLY-C05-QS260001",
                "零件图号": "P1",
                "数量": 10,
                "要求交期": "2026-12-20 18:00:00",
            },
            {
                "生产编号": "YM26-001-2",
                "订单编号": "YMLY-C05-QS260001",
                "零件图号": "P1",
                "数量": 5,
                "要求交期": "2026-12-21 18:00:00",
            },
        ]
        schedule = [
            {
                "生产编号": "YM26-001-1",
                "工序号": "OP10",
                "设备编号": "M10",
                "人员编号": "W1",
                "开始时间": "2026-12-17T08:00:00",
                "结束时间": "2026-12-17T10:00:00",
                "状态": "未开始",
            },
            {
                "生产编号": "YM26-001-2",
                "工序号": "OP10",
                "设备编号": "M10",
                "人员编号": "W1",
                "开始时间": "2026-12-17T13:00:00",
                "结束时间": "2026-12-17T15:00:00",
                "状态": "未开始",
            },
        ]
        report = validate_schedule(schedule, data)
        types = {issue["issue_type"] for issue in report}
        self.assertNotIn("DUPLICATE_OPERATION", types)
        self.assertNotIn("DUE_DATE_MISSING", types)
        self.assertEqual(sum(t == "MISSING_OPERATION" for t in types), 1)
        missing_orders = {i["order_id"] for i in report if i["issue_type"] == "MISSING_OPERATION"}
        self.assertEqual(missing_orders, {"YM26-001-1", "YM26-001-2"})

    def test_chinese_setup_and_unit_time_headers(self):
        data = {
            "orders": [{"生产编号": "P-1", "零件图号": "P1", "数量": 10}],
            "operations": [
                {
                    "图号": "P1",
                    "工序号": "OP10",
                    "首件调试（准备工时）": 2,
                    "单件加工时间": 0.1,
                }
            ],
        }
        index = DataIndex(data)
        operation = index.operation("P-1", "OP10", "P1")
        self.assertEqual(index.duration_hours({"quantity": 10}, operation, "P-1"), 3.0)


if __name__ == "__main__":
    unittest.main()
