from __future__ import annotations

import unittest
from io import BytesIO

import openpyxl

from data_loader import build_excel_bytes, load_demo_data
from scheduler import generate_schedule
from validator import validate_schedule
from tests.demo_data import make_data


START = "2026-12-17T07:00:00"


class SchedulerTests(unittest.TestCase):
    def setUp(self):
        self.data = make_data()

    def test_generates_valid_schedule(self):
        schedule = generate_schedule(self.data, {"schedule_start": START})
        report = validate_schedule(schedule, self.data)
        self.assertTrue(report.ok, [issue["message"] for issue in report.errors])
        self.assertEqual(len(schedule), 4)
        self.assertTrue(all(row["start_time"] for row in schedule))

    def test_respects_requested_start(self):
        schedule = generate_schedule(self.data, {"schedule_start": START})
        self.assertTrue(all(row["start_time"] >= "2026-12-17T07:00:00" for row in schedule))

    def test_missing_route_is_reported_without_crashing(self):
        self.data["orders"][0]["product_id"] = "NO_ROUTE"
        schedule = generate_schedule(self.data, {"schedule_start": START})
        missing = [row for row in schedule if row["order_id"] == "O1"]
        self.assertEqual(len(missing), 1)
        self.assertEqual(missing[0]["status"], "无法安排")
        self.assertIn("没有工艺路线", missing[0]["note"])

    def test_demo_excel_loads_and_exports(self):
        data = load_demo_data()
        self.assertGreaterEqual(len(data["orders"]), 2)
        schedule = generate_schedule(data, {"schedule_start": START})
        report = validate_schedule(schedule, data)
        content = build_excel_bytes(schedule, report)
        self.assertTrue(content.startswith(b"PK"))
        workbook = openpyxl.load_workbook(BytesIO(content), read_only=True)
        self.assertEqual(workbook.sheetnames, ["排产明细", "校验问题", "汇总"])
        self.assertEqual(workbook["排产明细"].max_row, len(schedule) + 1)
        workbook.close()


if __name__ == "__main__":
    unittest.main()
