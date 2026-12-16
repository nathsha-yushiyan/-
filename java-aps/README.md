# 一木乐业机加排产系统（正式 MVP）

面向机加订单的工序级排产、版本对比、异常处理、工序报工和审计系统。PC 与手机浏览器共用同一个 Spring Boot 服务和 MySQL 数据库，不需要 Node 构建链或公网 CDN。

> 当前状态：M0—M4 的代码、自动化测试、原生 Windows 脚本、Docker 单机交付配置及本机虚拟数据验证已完成。**真实主数据核对、接收方现场重启/备份恢复、另一台 PC 和手机内网验收仍必须在实际使用环境完成。** 未完成这些验收前，不应把系统视为正式上线。

原概念 Demo 是独立的本地参考工程，不包含在本仓库中；本工程不会直接改写原 Demo。

## 1. 功能边界

当前已实现：

- 订单新增、标准 Excel 批量导入与模板下载、交期/数量修改、日期筛选、稳定分页和订单工序快照；
- 设备、人员、资格、替代关系、产线、工艺工时、班次和日历例外的数据装配；
- 按交期优先的有限能力排产，设备与具备资格的人员同时占用；
- 三轴优先使用三轴设备，产能不足且其他兼容设备空闲时才跨组替代；
- 试排草稿、发布、基线、两版比较、甘特图、设备/人员负荷和 CSV 导出；
- 随版本保存的独立排产校验报告：工序遗漏/顺序、设备与人员重叠、人员资格、设备组/产线/尺寸、停机请假、班次窗口、未分配和延期提醒；存在硬冲突的版本不能发布，有未排出工序时必须二次确认，无校验快照的历史版本需重新试排后才能发布；
- 设备停机、人员请假及恢复/取消，不静默覆盖已发布计划；
- 工序报工、合格/不合格数量校验、幂等提交、并发防超量和报工流水；
- 会话登录、BCrypt 密码、CSRF、`ADMIN / PLANNER / OPERATOR` 权限；
- 管理员账号新增、编辑、启停、人员绑定和重置密码；
- 登录、订单、工艺、排产、发布、异常、报工和账号审计。

当前明确不包含：设备效率系数、客户优先级、企业原始多表头 Excel 的一键无损导入、返工/拆分/并行批次、复杂遗传算法、APK/小程序、公网部署和自动开机常驻服务。标准订单模板导入已支持，原始在制品/工艺表仍需先映射为标准列。

### Excel 订单导入

计划员或管理员可在订单页下载 `orders-import-template.xlsx`，填写后上传。必填列为客户订单号、产品名称、数量、交期、工件尺寸和工艺路线编码；生产编号留空时自动生成。系统逐行调用正常下单逻辑并生成工序快照，返回成功订单数及每一行的失败原因；成功行不会因其他行失败而回滚。真实生产编号前缀、工艺路线、设备/人员资格、班次和工时仍需现场确认；`YM-DEMO-` 只是虚拟前缀。

## 2. 运行环境

- Windows 10/11，建议 64 位；
- JDK 21，`java -version` 能显示 21；
- MySQL 8.0；
- Maven 3.9+，或使用本机 IntelliJ IDEA 自带 Maven；
- 浏览器：近期版本的 Edge、Chrome 或手机浏览器。

应用使用 `Asia/Shanghai` 业务时区，数据库为 `DATETIME`，不做 UTC 转换。请保持 Windows 和 MySQL 时区/时间准确。

## 3. Docker 部署（推荐交付方式）

接收方优先阅读 **`docs/交付部署手册.md`**。Docker 方式不需要在宿主机安装 JDK、Maven 或 MySQL，应用与数据库运行在两个容器中，MySQL 数据保存在命名卷 `yimu-aps-mysql-data`。

联网构建机：

```bat
copy .env.example .env
rem 编辑 .env，设置两个不同的强密码，并在真实数据环境设置 YIMU_SEED_DEMO=false
ops\docker\build.cmd
ops\docker\up.cmd
```

离线目标机先加载交付镜像：

```bash
docker load -i yimu-aps-images-0.1.0.tar
```

然后解压运行包、配置 `.env` 并执行 `ops\docker\up.cmd`。默认仍只绑定 `127.0.0.1:8080`；MySQL 不发布宿主机端口。备份使用 `ops\docker\backup.cmd`，独立测试库恢复使用 `ops\docker\restore-test.cmd`。

不要执行 `docker compose down -v`，除非已明确要删除全部数据库数据。当前 Compose 是单机内网交付方案，不代表高可用集群或公网安全方案。

## 4. 原生 Windows 首次安装（不用 Docker 时）

### 4.1 准备独立数据库

用 MySQL 管理员在本机执行（密码请换成强密码，不要把真实密码写进 Git、截图或聊天记录）：

```sql
CREATE DATABASE yimu_aps
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

CREATE USER 'yimu_app'@'localhost' IDENTIFIED BY 'REPLACE_WITH_A_STRONG_PASSWORD';
CREATE USER 'yimu_app'@'127.0.0.1' IDENTIFIED BY 'REPLACE_WITH_A_STRONG_PASSWORD';

GRANT ALL PRIVILEGES ON yimu_aps.* TO 'yimu_app'@'localhost';
GRANT ALL PRIVILEGES ON yimu_aps.* TO 'yimu_app'@'127.0.0.1';
```

Flyway 首次启动会自动建表。不要把本系统连接到 PlayEdu 或其他业务库，也不要在未知库上执行清理、恢复或迁移回滚。

### 4.2 建立本机配置

在项目根目录执行：

```bat
copy config\local-env.example.cmd config\local-env.cmd
notepad config\local-env.cmd
```

`config\local-env.cmd` 已被 `.gitignore` 忽略。按实际环境修改：

- `YIMU_DB_HOST / PORT / NAME / USERNAME / PASSWORD`；
- `YIMU_DB_URL` 中的主机、端口和库名，应与上面一致；
- 首次本机验收保持 `YIMU_SERVER_ADDRESS=127.0.0.1`；
- `YIMU_MYSQL_BIN` 指向 MySQL 的 `bin` 目录（备份/恢复脚本需要）。

如果不希望把数据库密码保存在配置文件中，可将 `YIMU_DB_PASSWORD` 留空；备份/恢复脚本会隐藏输入密码。应用启动则仍需通过环境变量或本机配置提供密码。若密码中包含百分号，在 CMD 配置文件中需写成两个百分号。

### 4.3 构建并启动

```bat
ops\windows\build.cmd
ops\windows\start.cmd
```

构建脚本默认执行 `mvn -DskipTests package`。如需传入 Maven 参数，可执行 `ops\windows\build.cmd <参数>`；运行 `test` 前必须按第 9 节配置独立的 `yimu_aps_test` 和 `YIMU_TEST_DB_*`，不能让测试指向正式库。

启动成功后访问：

```text
http://127.0.0.1:8080/login.html
```

首次启动会自动执行数据库迁移，并在账号不存在时创建虚拟初始账号：

| 用户名 | 初始密码 | 角色 |
|---|---|---|
| `admin` | `Admin@123456` | 管理员 |
| `planner` | `Planner@123456` | 计划员 |
| `operator` | `Operator@123456` | 操作员；存在 `P01` 时绑定 `P01` |

**这些是公开的虚拟初始密码。任何内网或真实数据使用前，必须登录后通过“修改密码”全部更换；不用的账号由管理员停用，操作员必须绑定本人的人员档案。** 初始化器只在账号不存在时创建，不会在每次启动时重置已修改的密码。

停止应用：在运行应用的命令行窗口按 `Ctrl+C`。MySQL 服务保持运行；不要直接删除 MySQL 数据目录。

## 5. 日常使用顺序

1. 计划员维护/核对设备、人员、资格、替代关系、工艺工时和班次；
2. 新增订单，确认生产编号、客户订单号、数量、交期和工艺路线；
3. 生成试排，查看甘特、延期风险、设备/人员负荷和版本差异；
4. 确认后发布；必要时把某个版本设为基线；
5. 异常发生时登记停机/请假，再生成新的试排并比较影响；
6. 操作员按工序报工，订单完成数量以最后一道工序的合格进度为准；
7. 需要追溯时查看版本、任务、报工流水和管理员审计。

保存订单、修改交期、报工或登记异常**不会自动覆盖已发布计划**。新增订单后自动生成的也只是 `ORDER_CHANGE` 草稿；是否发布由计划员确认。

## 6. 原生 MySQL 备份与独立恢复演练（Docker 部署见交付手册）

### 6.1 备份

```bat
ops\windows\backup.cmd
```

默认在项目 `backups\` 下生成：

```text
yimu_aps-yyyyMMdd-HHmmss.sql
yimu_aps-yyyyMMdd-HHmmss.sql.counts.txt
yimu_aps-yyyyMMdd-HHmmss.sql.manifest.json
```

备份使用 `mysqldump --single-transaction`，密码通过 `MYSQL_PWD` 传给客户端，不放在命令行参数中。备份期间不要执行数据库迁移或升级应用。应定期把 SQL 及计数/清单文件复制到另一块磁盘或受控的安全位置；只备份在同一台电脑上不能防硬盘损坏或误删除。

本机空密码的独立测试实例可显式加 `-AllowEmptyPassword`；真实数据库不应使用空密码。

### 6.2 恢复到全新测试库

```bat
ops\windows\restore-test.cmd backups\yimu_aps-yyyyMMdd-HHmmss.sql
```

也可以指定一个新的测试库名：

```bat
ops\windows\restore-test.cmd D:\path\backup.sql -TargetDatabase yimu_aps_restore_check01
```

脚本有以下保护：

- 目标库必须以 `yimu_aps_restore_` 开头；
- 目标已存在时立即拒绝，不覆盖任何表；
- 拒绝包含 `USE`、`CREATE DATABASE`、`DROP DATABASE` 等切库/建库语句的转储；
- 不允许目标为 `yimu_aps` 或 `yimu_aps_test`；
- 恢复后核对订单、工序、报工、排产版本、任务、用户和审计行数。

恢复账号需要有创建新 schema 和在新 schema 中建表的权限。日常 `yimu_app` 账号若没有该权限，请在恢复演练时临时使用本机数据库管理员账号，不要把管理员密码长期保存在普通应用配置中。

恢复失败时，脚本会保留半成品测试库供排查，不会自动删除。**脚本不会把应用切换到恢复库；真实数据恢复到正式库也不在自动脚本范围内。** 正式库恢复必须先停止应用、另做当前备份、由数据库负责人确认方案并单独执行。

## 7. 内网 PC / 手机访问（人工执行）

在完成账号密码、真实主数据和本机重启验收前，继续使用 `127.0.0.1`，不要开放内网。

确认要开放后：

1. 给运行电脑设置固定内网 IP 或在路由器上做地址保留；
2. 确认当前网络是受信任的“专用网络”，不要在公共 Wi-Fi 或不可信网络开放；
3. 原生部署将 `config\local-env.cmd` 的 `YIMU_SERVER_ADDRESS` 改为运行电脑的实际内网 IPv4；Docker 部署将 `.env` 的 `YIMU_DOCKER_BIND` 改为该地址，例如 `192.168.1.50`，然后重新执行 `docker compose up -d`。不建议直接监听所有网卡；IP 改变后需同步修改；
4. 由用户或现场管理员检查 Windows 防火墙，只允许**专用网络、指定内网网段、TCP 8080**入站。不要做路由器端口映射、DMZ 或公网暴露；
5. 在另一台内网 PC 和手机访问：

   ```text
   http://192.168.1.50:8080/login.html
   ```

6. 分别用计划员、操作员账号验证权限、报工和刷新后的数据；
7. 如不再需要内网访问，把绑定地址改回 `127.0.0.1` 并移除相应入站规则。

当前内网 MVP 使用 HTTP 会话，未配置 HTTPS。只应在受信任的专用内网传输虚拟/已批准的数据；跨互联网、不可信无线网络或等保/保密要求不明确时，必须先由现场负责人评估 TLS、VPN 和访问控制，不能自行穿透公网。

电脑睡眠、休眠、关机或 IP 变化都会导致手机无法访问。试运行期间建议接通电源、设置为不睡眠，并保持 MySQL 与应用运行。当前未配置开机自启或后台服务；重启电脑后需按日常启动步骤重新启动。

## 8. 切换到真实主数据

不要直接在已有演示数据的库上把 `YIMU_SEED_DEMO` 改成 `false` 就认为演示数据已消失：该开关只阻止后续订单、设备等演示主数据初始化，不会删除已有订单、设备、人员或排产记录，也不会关闭初始账号创建。即使设为 `false`，首次启动仍会在账号不存在时创建 `admin/planner/operator`，必须按第 4 节修改或停用。

正式试运行建议使用**全新的空 schema**，并在首次启动前设置：

```bat
set "YIMU_SEED_DEMO=false"
set "YIMU_PRODUCTION_NO_PREFIX=请替换为已确认的真实规则"
```

然后由计划员/现场负责人录入并核对：

- 产线、设备组别、行程/尺寸和兼容关系；
- 人员及设备资格；
- 工序路线、准备工时、单件工时和默认设备组；
- 班次、休息、日历例外和停机口径；
- 订单生产编号、客户订单号、数量和交期；
- 已开工/已完成的在制订单如何迁入。

工艺路线修改只影响之后创建的订单；已有订单保留下单时的工序快照。若真实生产编号包含客户前缀、多位流水、零件或批次规则，应先确认规则再调整发号实现，不能继续把 `YM-DEMO-` 当作企业标准。

真实资料不得上传到外部 AI、公共网盘或未经批准的第三方服务。开发、测试和演示继续使用虚拟/脱敏数据。

## 9. 自动化测试

集成测试需要独立的 `yimu_aps_test` 库，不能指向开发库或正式库。测试会清理测试表，但 Flyway 配置为禁止 clean。

```bash
YIMU_TEST_DB_URL='jdbc:mysql://127.0.0.1:3307/yimu_aps_test?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false' \
YIMU_TEST_DB_USERNAME=root \
YIMU_TEST_DB_PASSWORD='' \
mvn test
```

请按本机实际端口、账号和密码修改。没有 MySQL 时不能用 H2 结果代替真实 MySQL 验证。

截至 2026-12-15，新增排产校验报告及发布确认后，真实 MySQL 全量测试为 **39 个测试，0 failures、0 errors**，其中校验器单测覆盖正常计划及工序遗漏/顺序、设备/人员重叠、资格、停机/请假、班次窗口、未分配、部分字段缺失和非法时间区间场景，流程测试覆盖硬冲突禁发、未排出工序确认和无快照旧版本拦截；另已在 Chromium/CDP 完成 **58 项浏览器检查，0 失败、0 JavaScript 运行时异常**，覆盖 1440px 和 390px 视口、订单/排产/版本/异常/报工/CSV/账号权限。校验面板另在 Edge/CDP 实测：73 道任务、0 项硬冲突、12 条延期提醒，报告展示和版本发布正常，无 JavaScript 运行时异常。Docker 全新命名卷还实测了 Flyway V1—V4、健康检查、登录/订单/试排/发布、`down/up` 数据保留、容器备份与独立 schema 恢复、默认不发布 MySQL 端口及调试覆盖仅绑定回环地址。本轮 V5 已在原生 MySQL 8.0 的全新 schema 和 V4→V5 升级路径验证；当前检查环境没有 Docker CLI，因此没有重新执行 V5 的 Docker 构建、卷恢复和备份演练。上述是开发环境虚拟数据证据，不等于现场业务验收；详见 `docs/人工验收清单.md`。

## 10. 常见问题

- **端口被占用**：修改 `YIMU_SERVER_PORT`，或找到并停止旧的测试应用；不要结束不认识的 Java 进程。
- **连不上 MySQL**：检查服务是否启动、端口是否为 3306/3307、账号 Host 是否匹配以及 `YIMU_DB_URL` 是否一致。
- **Flyway 校验失败**：不要随意删除 `flyway_schema_history` 或修改已执行迁移。先备份，再由开发人员核对迁移版本和校验和。
- **手机打不开**：确认手机与电脑在同一内网、电脑未睡眠、绑定的是内网 IP、防火墙仅对专用网络和内网网段放行，以及 URL 端口正确。
- **备份找不到 MySQL 工具**：把 `YIMU_MYSQL_BIN` 改为实际 `bin` 目录，或将 `mysql.exe`、`mysqldump.exe` 所在目录加入 PATH。
- **页面时间/日期不一致**：检查 Windows、MySQL 和 JVM 时区；不要把数据库 `DATETIME` 擅自改成 UTC 时间戳。
- **修改密码后旧会话仍有效**：当前会话有正常退出和失效机制；如怀疑账号泄露，应由管理员停用账号并排查审计，必要时重启应用使所有会话失效。

## 11. 文档索引

- `docs/交付部署手册.md`：面向接收方运维人员的 Docker、离线交付、备份、升级和内网部署说明；
- `docs/人工验收清单.md`：接收方现场必须执行的验收、记录和签字项；
- 私人学习任务卡、diff 和练习证据仅保存在本机 `ops/local/learning/`，不随 GitHub 或交付包分发。

代码分层为 `Controller → Service → Mapper/XML 或注解 SQL → MySQL`，接口 DTO 与数据库实体分离。数据库变更只通过 `src/main/resources/db/migration/` 中的版本化 SQL 追加。
