-- 账号模板：以 ADMIN/PLANNER/OPERATOR 基础角色为“继承基类”，
-- 预置岗位包、数据范围和个人 DENY 覆盖，用于快速创建特性化岗位账号。
-- 模板内容依据《人员职权与分工总结》第四部分的“系统权限建议”，
-- 属于设计建议而非企业已发布授权制度；上线前须经企业书面岗位说明确认。

CREATE TABLE account_template (
    code VARCHAR(64) NOT NULL PRIMARY KEY,
    name VARCHAR(128) NOT NULL,
    description VARCHAR(512) NULL,
    base_role VARCHAR(32) NOT NULL,
    data_scope VARCHAR(16) NOT NULL,
    built_in TINYINT NOT NULL DEFAULT 0,
    active TINYINT NOT NULL DEFAULT 1,
    sort_order INT NOT NULL DEFAULT 0,
    CONSTRAINT chk_account_template_role CHECK (base_role IN ('ADMIN','PLANNER','OPERATOR')),
    CONSTRAINT chk_account_template_scope CHECK (data_scope IN ('ALL','LINE','SELF','LINE_SELF'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE account_template_position (
    template_code VARCHAR(64) NOT NULL,
    position_code VARCHAR(64) NOT NULL,
    PRIMARY KEY (template_code, position_code),
    CONSTRAINT fk_atp_template FOREIGN KEY (template_code) REFERENCES account_template(code),
    CONSTRAINT fk_atp_position FOREIGN KEY (position_code) REFERENCES position_template(code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE account_template_override (
    template_code VARCHAR(64) NOT NULL,
    permission_code VARCHAR(96) NOT NULL,
    effect VARCHAR(8) NOT NULL,
    sort_order INT NOT NULL DEFAULT 0,
    PRIMARY KEY (template_code, permission_code),
    CONSTRAINT fk_ato_template FOREIGN KEY (template_code) REFERENCES account_template(code),
    CONSTRAINT fk_ato_permission FOREIGN KEY (permission_code) REFERENCES permission_definition(code),
    CONSTRAINT chk_ato_effect CHECK (effect IN ('ALLOW','DENY'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO account_template (code, name, description, base_role, data_scope, built_in, sort_order) VALUES
('TPL_VP','生产副总','继承计划员的排产查看与日常能力，叠加生产副总岗位包（计划审批、急单决定）；工艺、定额和设备主数据改由个人 DENY 收起。系统采购/上线验收及审批额度仍需企业确认。','PLANNER','ALL',1,10),
('TPL_PLANNER','计划员/排产员','标准计划员账号：维护订单与计划草案、运行预警、提交审批；无自审自批权，不能改变已锁定任务。','PLANNER','ALL',1,20),
('TPL_SUPERVISOR','车间主管/主任','以操作员为基础，叠加车间主管岗位包：产线看板、计划签收、异常登记；限定本产线数据，不能改工艺、定额、跨车间优先级或客户交期。','OPERATOR','LINE',1,30),
('TPL_TECH','技术部/工艺员','继承计划员账号并叠加技术岗位包，保留工艺路线、指定设备与额定工时维护；排产编制/发布、订单交期和批次调整以个人 DENY 收起。','PLANNER','ALL',1,40),
('TPL_TEAM_LEADER','班组长','以操作员为基础叠加班组长岗位包：公共报工点报工、本班任务与进度查看；不能修改交期、工艺、定额和他人报工。','OPERATOR','LINE_SELF',1,50),
('TPL_INSPECTOR','检验人员','以操作员为基础叠加检验岗位包：来料/首件/自检/终检/回厂复检录入与质量证据；不默认拥有让步、报废、返工等不合格品处置权。','OPERATOR','ALL',1,60),
('TPL_WAREHOUSE','库房/生产准备','以操作员为基础叠加齐套岗位包：物料程序齐套、缺料原因、发货交付登记；不能修改排产优先级或工时定额。','OPERATOR','ALL',1,70),
('TPL_SALES','销售/订单协调','继承计划员账号并叠加销售岗位包：客户订单与交期维护、交付状态查看；排产、工艺、批次、外协等内部执行权限以个人 DENY 收起；急单仍须生产副总确认。','PLANNER','ALL',1,80),
('TPL_BOSS','老板/经营层','以操作员为基础叠加经营层只读岗位包：准时交付、质量和经营看板；不承担日常计划审批（如需重大事项审批应另行书面授权后个人 ALLOW）。','OPERATOR','ALL',1,90);

INSERT INTO account_template_position (template_code, position_code) VALUES
('TPL_VP','PRODUCTION_VP'),
('TPL_SUPERVISOR','WORKSHOP_SUPERVISOR'),
('TPL_TECH','PROCESS_TECHNICIAN'),
('TPL_TEAM_LEADER','TEAM_LEADER'),
('TPL_INSPECTOR','QUALITY_INSPECTOR'),
('TPL_WAREHOUSE','WAREHOUSE_READINESS'),
('TPL_SALES','SALES_ORDER'),
('TPL_BOSS','EXECUTIVE_VIEW');

-- 生产副总：不代替技术部维护工艺、工时和设备/人员主数据（设计建议，见职权总结第四部分）
INSERT INTO account_template_override (template_code, permission_code, effect, sort_order) VALUES
('TPL_VP','process:edit','DENY',10),
('TPL_VP','master:edit','DENY',20);

-- 技术部：不直接编制/发布排产、不维护订单交期/批次/外协/齐套执行数据
INSERT INTO account_template_override (template_code, permission_code, effect, sort_order) VALUES
('TPL_TECH','schedule:edit','DENY',10),
('TPL_TECH','schedule:publish','DENY',20),
('TPL_TECH','schedule:async','DENY',30),
('TPL_TECH','plan:submit','DENY',40),
('TPL_TECH','order:edit','DENY',50),
('TPL_TECH','batch:edit','DENY',60),
('TPL_TECH','delivery:edit','DENY',70),
('TPL_TECH','outsourcing:edit','DENY',80),
('TPL_TECH','readiness:edit','DENY',90),
('TPL_TECH','exception:edit','DENY',100),
('TPL_TECH','maintenance:edit','DENY',110),
('TPL_TECH','master:edit','DENY',120),
('TPL_TECH','import:manage','DENY',130);

-- 销售：不能自行排产、插单或更改内部生产优先级，也不触碰工艺/齐套/外协等执行环节
INSERT INTO account_template_override (template_code, permission_code, effect, sort_order) VALUES
('TPL_SALES','schedule:edit','DENY',10),
('TPL_SALES','schedule:publish','DENY',20),
('TPL_SALES','schedule:async','DENY',30),
('TPL_SALES','plan:submit','DENY',40),
('TPL_SALES','process:edit','DENY',50),
('TPL_SALES','master:edit','DENY',60),
('TPL_SALES','batch:edit','DENY',70),
('TPL_SALES','outsourcing:edit','DENY',80),
('TPL_SALES','readiness:edit','DENY',90),
('TPL_SALES','exception:edit','DENY',100),
('TPL_SALES','maintenance:edit','DENY',110),
('TPL_SALES','import:manage','DENY',120),
('TPL_SALES','report:view-all','DENY',130),
('TPL_SALES','report:export','DENY',140);
