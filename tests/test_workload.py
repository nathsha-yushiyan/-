from __future__ import annotations

import unittest

from tests.demo_data import make_data, make_schedule
from workload import build_weekly_load, count_excluded_operations, summarize_trial


class WeeklyLoadTests(unittest.TestCase):
    def setUp(self):
        self.data = make_data()
        self.schedule = make_schedule()

    def test_groups_load_by_week_and_machine_group(self):
        rows = build_weekly_load(self.schedule, self.data, 120)
        by_group = {row["machine_group"]: row for row in rows}

        self.assertEqual(set(by_group), {"turning", "milling"})
        turning = by_group["turning"]
        milling = by_group["milling"]
        self.assertAlmostEqual(turning["load_hours"], 4.0)
        self.assertAlmostEqual(milling["load_hours"], 3.0)
        self.assertEqual(turning["machine_count"], 2)
        self.assertEqual(milling["machine_count"], 1)
        self.assertEqual(turning["capacity_hours"], 240)
        self.assertEqual(milling["capacity_hours"], 120)
        self.assertEqual(turning["order_count"], 2)
        self.assertEqual(turning["status"], "normal")

    def test_overload_and_high_load_status(self):
        rows = build_weekly_load(self.schedule, self.data, 1)
        by_group = {row["machine_group"]: row for row in rows}
        turning = by_group["turning"]
        self.assertEqual(turning["status"], "overload")
        self.assertEqual(turning["utilization"], 2.0)
        self.assertEqual(turning["overload_hours"], 2.0)

        high_rows = build_weekly_load(self.schedule, self.data, 3.2)
        milling = next(row for row in high_rows if row["machine_group"] == "milling")
        # 3h / 3.2h = 93.75%，达到 90% 高负荷提醒但尚未超载。
        self.assertEqual(milling["status"], "high")
        self.assertAlmostEqual(milling["utilization"], 0.9375)

        normal_rows = build_weekly_load(self.schedule, self.data, 4)
        milling = next(row for row in normal_rows if row["machine_group"] == "milling")
        self.assertEqual(milling["status"], "normal")

    def test_zero_capacity_only_reports_load(self):
        rows = build_weekly_load(self.schedule, self.data, 0)
        self.assertTrue(rows)
        for row in rows:
            self.assertEqual(row["status"], "unconfigured")
            self.assertIsNone(row["utilization"])
            self.assertIsNone(row["overload_hours"])

    def test_cross_week_operation_is_split_at_monday(self):
        row = dict(self.schedule[0])
        row.update(
            {
                "machine_id": "M10",
                "start_time": "2026-12-20T22:00:00",
                "end_time": "2026-12-21T02:00:00",
            }
        )
        rows = build_weekly_load([row], self.data, 120)
        self.assertEqual(len(rows), 2)
        self.assertEqual([row["week"] for row in rows], ["2026-W51", "2026-W52"])
        self.assertAlmostEqual(rows[0]["load_hours"], 2.0)
        self.assertAlmostEqual(rows[1]["load_hours"], 2.0)

    def test_unknown_machine_falls_back_to_route_group(self):
        row = dict(self.schedule[0])
        row["machine_id"] = "M999"
        rows = build_weekly_load([row], self.data, 120)
        self.assertEqual(rows[0]["machine_group"], "turning")
        self.assertEqual(rows[0]["machine_count"], 2)

        self.data["operations"][0]["machine_group"] = "external"
        rows = build_weekly_load([row], self.data, 120)
        self.assertEqual(rows[0]["machine_group"], "external")
        self.assertEqual(rows[0]["machine_count"], 0)
        self.assertEqual(rows[0]["status"], "missing_machines")

    def test_unscheduled_rows_and_empty_schedule_are_ignored(self):
        self.assertEqual(count_excluded_operations(self.schedule), 0)
        row = dict(self.schedule[0])
        row.update({"start_time": None, "end_time": None})
        self.assertEqual(build_weekly_load([row], self.data), [])
        self.assertEqual(count_excluded_operations([row]), 1)
        row["start_time"] = "2026-12-17T08:00:00"
        row["end_time"] = row["start_time"]
        self.assertEqual(count_excluded_operations([row]), 1)
        self.assertEqual(build_weekly_load([], self.data), [])
        self.assertEqual(count_excluded_operations([]), 0)

    def test_negative_capacity_is_rejected(self):
        with self.assertRaises(ValueError):
            build_weekly_load(self.schedule, self.data, -1)


class TrialSummaryTests(unittest.TestCase):
    def test_latest_end_and_maximum_delay(self):
        rows = [
            {
                "order_id": "U1",
                "start_time": "2026-12-17T07:00:00",
                "end_time": "2026-12-17T09:00:00",
                "delay_hours": 0,
            },
            {
                "order_id": "U1",
                "start_time": "2026-12-17T10:00:00",
                "end_time": "2026-12-18T12:00:00",
                "delay_hours": 3.5,
            },
        ]
        summary = summarize_trial(rows, "U1")
        self.assertTrue(summary["found"])
        self.assertEqual(summary["total_operations"], 2)
        self.assertEqual(summary["scheduled_operations"], 2)
        self.assertEqual(summary["latest_end"], "2026-12-18T12:00:00")
        self.assertEqual(summary["delay_hours"], 3.5)
        self.assertTrue(summary["late"])

    def test_missing_order(self):
        summary = summarize_trial([], "U404")
        self.assertFalse(summary["found"])
        self.assertEqual(summary["total_operations"], 0)


if __name__ == "__main__":
    unittest.main()
