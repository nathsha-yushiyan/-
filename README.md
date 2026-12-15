# 一木乐业机加智能排产 · Java + MySQL 版

当前分支 `feature/java-schedule-integration` 在刘的初始 demo 上接通了：

- MySQL 订单、工艺快照、设备、人员资格、班次、停机和请假数据读取；
- 纯 Java 有限容量排产器 `Scheduler`；
- `POST /api/schedule/run` 初始排产接口；
- `POST /api/schedule/replan/urgent` 紧急单模拟插单；
- `POST /api/schedule/replan/failure` 设备故障重排；
- 重排时固定基准中已开工、已锁定或早于基准时间的任务，并返回变化工序和订单影响；
- 排产结果写入 `schedule_run` / `schedule_task`（紧急单为模拟数据，不写正式订单和任务外键）；
- `/schedule.html` 设备甘特图、订单风险、7 天/3 天交期预警、重排变化和排产明细；
- 最近 20 次排产运行列表与历史任务回放；
- 简易报工：合格/报废数量、实际分钟、设备/人员，更新工序完成数量并显示最近报工；
- 原订单与交期页面 `/`。

当前是初赛可演示版本，不包含版本对比/回滚、审批发布、权限体系、扫码报工和真实 Excel 一键导入。

## 环境

- JDK 21
- Maven 3.9+
- MySQL 8.x

## 1. 创建数据库

```sql
CREATE DATABASE yimu_aps CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
```

Flyway 会在首次启动时自动执行 `src/main/resources/db/migration` 中的建表脚本。

## 2. 配置连接

通过环境变量配置，不要把真实密码提交到 Git：

```bash
export YIMU_DB_URL='jdbc:mysql://127.0.0.1:3306/yimu_aps?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false'
export YIMU_DB_USERNAME='root'
export YIMU_DB_PASSWORD='你的密码'
export YIMU_SERVER_PORT=8081
export YIMU_SEED_DEMO=true
```

Windows CMD 可使用 `set YIMU_DB_PASSWORD=...`，PowerShell 使用 `$env:YIMU_DB_PASSWORD="..."`。

`YIMU_SEED_DEMO=true` 只建议用于空数据库；它会写入虚拟产线、设备、人员、工艺和 26 张演示订单。正式数据环境请设为 `false`。

也可以把 `config/application-local.example.yml` 复制为 `config/application-local.yml` 并修改连接，然后双击 `start-schedule.bat`。`application-local.yml` 已被 Git 忽略，不会提交密码。本机独立 MySQL 3307 的开发启动脚本位于 `ops/local/start-local-demo.bat`（该目录不提交）。

## 3. 启动

```bash
mvn spring-boot:run
```

或先打包再运行：

```bash
mvn -DskipTests package
java -jar target/yimu-aps-0.1.0-SNAPSHOT.jar
```

访问：

- 排产甘特图：<http://127.0.0.1:8081/schedule.html>
- 订单与交期：<http://127.0.0.1:8081/>

## 4. 测试

不依赖数据库的排产黄金测试：

```bash
mvn -Dtest=SchedulerGoldenTest test
```

完整测试需要先创建 `yimu_aps_test`，并通过 `YIMU_TEST_DB_URL`、`YIMU_TEST_DB_USERNAME`、`YIMU_TEST_DB_PASSWORD` 指向测试库。

## 5. 当前排产口径

- 订单按交期、下单日期和生产编号排序；
- 工序按订单内顺序执行，前道完成后才安排后道；
- 设备需满足工序类别、产线和尺寸限制；
- 人员必须具备对应设备资格；
- 任务占用设备和人员的连续时间槽，并避开停机、请假和非工作窗口；
- 已完成数量会从工序数量中扣除，已开始/锁定工序保留其资源限制；
- 工序准备时间和单件工时来自订单工艺快照；
- 结果中的延期和负荷由 `OutcomeCalculator` 计算。

演示班次来自 `weekly_shift`，替代设备关系来自 `substitution_rule`。这些数据和企业真实规则仍需继续核对，不能把演示结果当作已验收的正式产能结论。

## Python 备份

原 Python + Streamlit MVP 已保留：

- 团队仓库提交：`bdd024c`；
- 备份分支：`backup/python-mvp-20261215`；
- 项目上级目录另有 `python-mvp-backup-20261215.zip`。
