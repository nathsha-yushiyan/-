# 一木乐业智能排产与进度管控系统

对应榜单 **WJ-2026-04：精密加工 AI 智能排产与进度管控系统**。

当前版本是可运行的**最小可用系统（MVP）**：在刘的初始排产算法、谷的页面尚未合并前，先提供一套备用完整流程，保证比赛演示和初赛功能原型可以跑通。后续仍可用他们的模块替换内部实现，而不改变页面和校验/重排接口。

## 已实现功能

- 内置脱敏示例数据，也可上传标准 Excel 工作簿；
- 按交期和工艺路线生成初始排产；
- 检查工序先后、设备/人员时间重叠、人员技能等级、设备类别、停机区间；
- 排产明细表、设备甘特图、订单延期和硬冲突提示；
- 紧急插单：已开工任务保持不动，紧急订单优先，失败时保留原计划；
- 设备故障重排：优先替代设备，其次安排到故障结束后，人员停机同样纳入约束；
- 撤销上一次重排；
- 导出包含“排产明细、校验问题、汇总”的 Excel；
- 本地运行，不依赖在线 AI、付费 API 或账号。

## 启动方法

推荐 Python 3.11 或 3.12。

### Windows 一键启动

1. 在项目目录打开终端，安装依赖：

   ```bash
   python -m pip install -r requirements.txt
   ```

2. 双击 `start.bat`。
3. 浏览器打开终端显示的地址，通常是 `http://localhost:8501`。

也可以手动启动：

```bash
python -m streamlit run app.py
```

## 使用流程

1. 保留“内置示例数据”，或下载导入模板、填写后上传；
2. 设置计划开始时间；
3. 点击“开始排产”；
4. 在“排产明细”“设备甘特图”“校验与延期”中检查结果；
5. 在“紧急插单”或“设备故障”页执行动态重排；
6. 在左侧点击“导出 Excel 到 output/”，结果保存到项目 `output/` 目录；也可以点“或直接下载 Excel”直接下载。

## Excel 数据格式

标准导入文件包含以下工作表：

- `orders`：订单/生产编号、产品图号、数量、交期等；
- `operations`：产品、工序号、顺序、设备类别、准备工时、单件工时、技能要求；
- `machines`：设备编号、设备类别；
- `workers`：人员编号；
- `skills`：人员、工序或技能、等级；
- `calendars`：可选的停机/故障/保养区间。

可直接使用 `data/import_template.xlsx` 填写。真实在制品、工艺路线、设备和技能表的字段对应关系，以及生产编号主键规则，见 **[DATA_CONTRACT.md](DATA_CONTRACT.md)**。

注意：企业原始《技术工时统计》等多表头文件尚不能一键无损导入。尤其是工艺工时单位（分钟/小时）必须由企业确认后转换，系统不会自行猜测。

## 测试

```bash
python -I -X utf8 tests/run_tests.py
```

当前共 **31 项自动化测试**，覆盖：

- 初始排产和 Excel 导入/导出；
- 工序、设备、人员、技能、停机、漏排和延期校验；
- 紧急插单、固定已开工任务、设备故障、人员停机；
- 中文表头、生产编号和真实技能等级；
- 原有延期与变化记录的误报回归。

可选的 Streamlit 界面冒烟检查：

```bash
python -I -X utf8 tests/check_app.py
```

## 代码结构

| 文件 | 职责 |
|---|---|
| `app.py` | Streamlit 页面、表格、甘特图、表单和导出 |
| `data_loader.py` | 标准 Excel 读取、必要字段检查、Excel 结果导出 |
| `scheduler.py` | 备用初始排产器 |
| `validator.py` | 排产约束校验、延期分析、企业数据索引 |
| `replan.py` | 紧急插单、设备故障重排、变化报告 |
| `demo_scenarios.py` | 三个后端演示场景并生成 JSON/CSV |
| `data/demo_data.xlsx` | 脱敏示例数据 |
| `data/import_template.xlsx` | 标准导入模板 |

## 统一接口

```python
data = load_data("data/import_template.xlsx")
schedule = generate_schedule(data, {"schedule_start": "2026-12-17T07:00:00"})
issues = validate_schedule(schedule, data)

result = replan_schedule(
    schedule,
    {
        "type": "machine_failure",
        "machine_id": "M10",
        "start_time": "2026-12-17T08:30:00",
        "end_time": "2026-12-17T12:00:00",
    },
    data,
    {"replan_time": "2026-12-17T07:00:00"},
)
```

`ReplanResult` 本身是新排产行列表，并提供 `success`、`issues`、`unassigned`、`changes`、`new_late_orders` 和 `to_dict()`。

## 当前限制

为保证先跑通完整流程，以下内容尚未实现或仍需联调：

- 贪心排产不是全局最优算法，不包含遗传算法、CP-SAT 等复杂优化；
- 默认设备连续可用，尚未完整接入两班倒、日历和节假日；明确停机区间已支持；
- 尚未实现“新订单接单可行性/工序周负荷预测”；
- 尚未实现现场报工、进度追溯、检验实测尺寸和三年留痕；
- 尚未实现批次拆分、多工艺路线择优、外协、登录权限和真实 ERP/MES 接口；
- 尚未用完整企业真实数据做性能和准确性验收。

## 后续对接

- 刘的 `scheduler.py` / `data_loader.py` 提交后，可替换本仓库的备用实现，并复用现有 `validator.py`；
- 谷的页面提交后，可保留本 MVP 作为可运行备份，再合并视觉和交互改进；
- 合并前先统一 `order_id`（建议使用唯一生产编号）、工时单位、设备类别和人员技能映射。
