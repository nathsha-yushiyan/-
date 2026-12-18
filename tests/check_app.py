"""Streamlit 无头界面冒烟检查；不属于 unit test 自动发现范围。"""

from __future__ import annotations

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from streamlit.testing.v1 import AppTest  # noqa: E402


def main() -> int:
    app = AppTest.from_file(str(ROOT / "app.py"), default_timeout=30).run()
    if app.exception:
        for exc in app.exception:
            print("INITIAL EXCEPTION:", exc.value)
        return 1

    start = next(button for button in app.button if button.label == "开始排产")
    start.click().run()
    if app.exception:
        for exc in app.exception:
            print("AFTER SCHEDULE EXCEPTION:", exc.value)
        return 1

    print("App smoke test passed: initial render and schedule click produced no exceptions.")
    print(f"dataframes={len(app.dataframe)}, plotly_charts={len(app.get('plotly_chart'))}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
