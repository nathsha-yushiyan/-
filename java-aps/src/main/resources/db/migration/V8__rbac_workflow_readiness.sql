-- V8: personalized RBAC, approvals, generic workflows, readiness and resource calendars.

CREATE TABLE permission_definition (
    code VARCHAR(64) NOT NULL PRIMARY KEY,
    name VARCHAR(128) NOT NULL,
    module VARCHAR(32) NOT NULL,
    description VARCHAR(512) NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE role_permission (
    role VARCHAR(16) NOT NULL,
    permission_code VARCHAR(64) NOT NULL,
    PRIMARY KEY (role, permission_code),
    CONSTRAINT fk_role_permission_definition FOREIGN KEY (permission_code)
        REFERENCES permission_definition(code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE position_template (
    code VARCHAR(64) NOT NULL PRIMARY KEY,
    name VARCHAR(128) NOT NULL,
    description VARCHAR(512) NULL,
    built_in TINYINT(1) NOT NULL DEFAULT 1,
    active TINYINT(1) NOT NULL DEFAULT 1,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE position_permission (
    position_code VARCHAR(64) NOT NULL,
    permission_code VARCHAR(64) NOT NULL,
    PRIMARY KEY (position_code, permission_code),
    CONSTRAINT fk_position_permission_position FOREIGN KEY (position_code)
        REFERENCES position_template(code),
    CONSTRAINT fk_position_permission_definition FOREIGN KEY (permission_code)
        REFERENCES permission_definition(code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE user_position (
    user_id BIGINT NOT NULL,
    position_code VARCHAR(64) NOT NULL,
    PRIMARY KEY (user_id, position_code),
    CONSTRAINT fk_user_position_user FOREIGN KEY (user_id) REFERENCES app_user(id),
    CONSTRAINT fk_user_position_position FOREIGN KEY (position_code) REFERENCES position_template(code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE user_permission_override (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    permission_code VARCHAR(64) NOT NULL,
    effect VARCHAR(8) NOT NULL COMMENT 'ALLOW or DENY; DENY wins',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_user_permission_override (user_id, permission_code),
    CONSTRAINT fk_user_override_user FOREIGN KEY (user_id) REFERENCES app_user(id),
    CONSTRAINT fk_user_override_definition FOREIGN KEY (permission_code)
        REFERENCES permission_definition(code),
    CONSTRAINT chk_user_override_effect CHECK (effect IN ('ALLOW', 'DENY'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE user_line_scope (
    user_id BIGINT NOT NULL,
    line_code VARCHAR(32) NOT NULL,
    PRIMARY KEY (user_id, line_code),
    CONSTRAINT fk_user_line_user FOREIGN KEY (user_id) REFERENCES app_user(id),
    CONSTRAINT fk_user_line_line FOREIGN KEY (line_code) REFERENCES production_line(code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE app_user
    ADD COLUMN data_scope VARCHAR(16) NOT NULL DEFAULT 'ALL' AFTER role;

UPDATE app_user SET data_scope = 'SELF' WHERE role = 'OPERATOR';

CREATE TABLE plan_approval (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    run_id BIGINT NOT NULL,
    node VARCHAR(16) NOT NULL COMMENT 'SUBMIT, APPROVE or SIGN',
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    line_code VARCHAR(32) NULL,
    comment VARCHAR(1024) NULL,
    requested_by BIGINT NULL,
    acted_by BIGINT NULL,
    requested_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    acted_at DATETIME NULL,
    INDEX idx_plan_approval_run (run_id, node, status),
    INDEX idx_plan_approval_actor (acted_by, acted_at),
    CONSTRAINT fk_plan_approval_run FOREIGN KEY (run_id) REFERENCES schedule_run(id),
    CONSTRAINT fk_plan_approval_line FOREIGN KEY (line_code) REFERENCES production_line(code),
    CONSTRAINT fk_plan_approval_requester FOREIGN KEY (requested_by) REFERENCES app_user(id),
    CONSTRAINT fk_plan_approval_actor FOREIGN KEY (acted_by) REFERENCES app_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE schedule_run
    ADD COLUMN flow_status VARCHAR(24) NOT NULL DEFAULT 'DRAFT' AFTER status,
    ADD COLUMN submitted_at DATETIME NULL AFTER flow_status,
    ADD COLUMN approved_at DATETIME NULL AFTER submitted_at,
    ADD COLUMN signed_at DATETIME NULL AFTER approved_at;

CREATE TABLE workflow_request (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    request_no VARCHAR(64) NOT NULL UNIQUE,
    request_type VARCHAR(32) NOT NULL,
    entity_type VARCHAR(32) NULL,
    entity_id VARCHAR(64) NULL,
    title VARCHAR(256) NOT NULL,
    payload_json JSON NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    requested_by BIGINT NOT NULL,
    decided_by BIGINT NULL,
    decided_at DATETIME NULL,
    decision_comment VARCHAR(1024) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    INDEX idx_workflow_status_type (status, request_type, created_at),
    INDEX idx_workflow_entity (entity_type, entity_id),
    CONSTRAINT fk_workflow_requester FOREIGN KEY (requested_by) REFERENCES app_user(id),
    CONSTRAINT fk_workflow_decider FOREIGN KEY (decided_by) REFERENCES app_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE workflow_action (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    request_id BIGINT NOT NULL,
    action VARCHAR(32) NOT NULL,
    comment VARCHAR(1024) NULL,
    detail_json JSON NULL,
    actor_user_id BIGINT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    INDEX idx_workflow_action_request (request_id, created_at),
    CONSTRAINT fk_workflow_action_request FOREIGN KEY (request_id) REFERENCES workflow_request(id),
    CONSTRAINT fk_workflow_action_user FOREIGN KEY (actor_user_id) REFERENCES app_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE work_group (
    code VARCHAR(32) NOT NULL PRIMARY KEY,
    name VARCHAR(128) NOT NULL,
    line_code VARCHAR(32) NULL,
    active TINYINT(1) NOT NULL DEFAULT 1,
    CONSTRAINT fk_work_group_line FOREIGN KEY (line_code) REFERENCES production_line(code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE person
    ADD COLUMN group_code VARCHAR(32) NULL AFTER skill_level,
    ADD COLUMN certificate_no VARCHAR(64) NULL AFTER group_code,
    ADD COLUMN certificate_valid_until DATE NULL AFTER certificate_no,
    ADD COLUMN independent_since DATE NULL AFTER certificate_valid_until,
    ADD INDEX idx_person_group (group_code),
    ADD CONSTRAINT fk_person_work_group FOREIGN KEY (group_code) REFERENCES work_group(code);

CREATE TABLE maintenance_plan (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    equipment_code VARCHAR(32) NOT NULL,
    title VARCHAR(128) NOT NULL,
    cycle_months INT NOT NULL DEFAULT 1,
    day_of_month INT NOT NULL DEFAULT 1,
    duration_minutes INT NOT NULL DEFAULT 120,
    next_due_at DATETIME NOT NULL,
    last_done_at DATETIME NULL,
    active TINYINT(1) NOT NULL DEFAULT 1,
    created_by BIGINT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    INDEX idx_maintenance_due (active, next_due_at),
    CONSTRAINT fk_maintenance_equipment FOREIGN KEY (equipment_code) REFERENCES equipment(code),
    CONSTRAINT fk_maintenance_user FOREIGN KEY (created_by) REFERENCES app_user(id),
    CONSTRAINT chk_maintenance_cycle CHECK (cycle_months > 0 AND day_of_month BETWEEN 1 AND 31
        AND duration_minutes > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE order_readiness (
    order_id BIGINT NOT NULL PRIMARY KEY,
    material_required_at DATETIME NULL,
    program_required_at DATETIME NULL,
    material_completed_at DATETIME NULL,
    program_completed_at DATETIME NULL,
    incoming_inspection_required TINYINT(1) NOT NULL DEFAULT 0,
    incoming_inspection_completed_at DATETIME NULL,
    owner_person_code VARCHAR(32) NULL,
    missing_reason VARCHAR(512) NULL,
    updated_by BIGINT NULL,
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    INDEX idx_order_readiness_material (material_completed_at, material_required_at),
    INDEX idx_order_readiness_program (program_completed_at, program_required_at),
    CONSTRAINT fk_readiness_order FOREIGN KEY (order_id) REFERENCES sales_order(id),
    CONSTRAINT fk_readiness_person FOREIGN KEY (owner_person_code) REFERENCES person(code),
    CONSTRAINT fk_readiness_user FOREIGN KEY (updated_by) REFERENCES app_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO order_readiness (order_id, material_completed_at, program_completed_at)
SELECT id, CASE WHEN material_ready = 1 THEN ready_at ELSE NULL END,
       CASE WHEN program_ready = 1 THEN ready_at ELSE NULL END
FROM sales_order;

CREATE TABLE resource_calendar_window (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    window_type VARCHAR(24) NOT NULL COMMENT 'OVERTIME or APPROVED_EXCEPTION',
    resource_type VARCHAR(16) NOT NULL COMMENT 'ALL, EQUIPMENT, PERSON or GROUP',
    resource_code VARCHAR(32) NULL,
    start_at DATETIME NOT NULL,
    end_at DATETIME NOT NULL,
    request_id BIGINT NULL,
    active TINYINT(1) NOT NULL DEFAULT 1,
    note VARCHAR(512) NULL,
    created_by BIGINT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    INDEX idx_resource_window_range (active, start_at, end_at),
    CONSTRAINT fk_resource_window_request FOREIGN KEY (request_id) REFERENCES workflow_request(id),
    CONSTRAINT fk_resource_window_user FOREIGN KEY (created_by) REFERENCES app_user(id),
    CONSTRAINT chk_resource_window_range CHECK (end_at > start_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE alert_acknowledgement (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    alert_key VARCHAR(128) NOT NULL,
    acknowledged_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_alert_ack (user_id, alert_key),
    CONSTRAINT fk_alert_ack_user FOREIGN KEY (user_id) REFERENCES app_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE system_setting (
    setting_key VARCHAR(96) NOT NULL PRIMARY KEY,
    setting_value VARCHAR(1024) NOT NULL,
    value_type VARCHAR(16) NOT NULL,
    category VARCHAR(32) NOT NULL,
    description VARCHAR(512) NULL,
    updated_by BIGINT NULL,
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_system_setting_user FOREIGN KEY (updated_by) REFERENCES app_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO permission_definition (code, name, module, description) VALUES
('dashboard:view','经营看板查看','dashboard','查看首页预测和风险摘要'),
('order:view','订单查看','order','查看订单、工序与交期'),
('order:edit','订单维护','order','新增、修改和取消订单'),
('schedule:view','排产查看','schedule','查看试排、甘特、负荷和版本比较'),
('schedule:edit','排产试排','schedule','生成和编辑排产草稿'),
('schedule:publish','排产直接发布','schedule','审批关闭时直接发布；开启后仍需审批签收'),
('plan:submit','提交审批','workflow','将排产版本提交审批'),
('plan:approve','排产审批','workflow','批准或驳回待审批排产'),
('plan:sign','排产签收','workflow','按产线签收主管确认'),
('master:view','主数据查看','master','查看设备、人员、路线和班次'),
('master:edit','主数据维护','master','新增、编辑、停用设备人员路线等'),
('process:edit','工艺与定额维护','process','维护工艺路线、指定设备、精度和额定工时'),
('exception:view','异常查看','exception','查看停机、请假和资源异常'),
('exception:edit','异常登记','exception','登记、取消停机请假和加班'),
('report:view','报工查看','report','查看授权范围内报工记录'),
('report:create','工序报工','report','提交实际报工'),
('report:view-all','全部报工查看','report','跨人员查看报工流水'),
('report:export','报工导出','report','导出授权范围内报工'),
('trace:view','生产追溯','trace','查看订单、批次、报工、质量和交付全链路'),
('batch:view','批次查看','batch','查看生产批次和批次工序'),
('batch:edit','批次维护','batch','创建批次、调整批次数量和锁定状态'),
('delivery:view','交付查看','delivery','查看分批交付与签收'),
('delivery:edit','交付维护','delivery','登记发货、签收和实际交付时间'),
('quality:view','质量查看','quality','查看检验、返工和质量附件元数据'),
('quality:inspect','质量检验','quality','录入来料、首件、自检、终检和回厂复检'),
('quality:attachment','质量附件管理','quality','上传和下载质量证据；保留期内不可普通删除'),
('quality:disposition','不合格品处置','quality','决定让步、报废或返工；未明确授权时不默认授予检验员'),
('rework:manage','返工登记与追加','quality','依据已确认处置登记返工、质量损失和追加返工任务'),
('outsourcing:view','外协查看','outsourcing','查看外协厂商、发出和返回状态'),
('outsourcing:edit','外协维护','outsourcing','登记外协发出、返回、复检和费用'),
('readiness:view','齐套查看','readiness','查看物料、程序和来料检验准备状态'),
('readiness:edit','齐套维护','readiness','登记物料程序完成时间、责任人和缺料原因'),
('alert:view','预警中心','alert','查看交期、准备、瓶颈、质量和外协预警'),
('urgent:decide','急单审批','workflow','决定紧急插单申请'),
('overtime:approve','加班审批','workflow','批准加班并生成可用资源窗口'),
('worktime:approve','工时调整审批','workflow','批准工序工时调整并保留原值'),
('maintenance:view','保养查看','maintenance','查看设备保养计划'),
('maintenance:edit','保养维护','maintenance','制定和完成保养计划'),
('board:view','车间看板','board','按产线查看任务和电子看板'),
('kpi:view','经营分析','kpi','查看实际交付、质量、人员和设备 KPI'),
('kpi:export','KPI 导出','kpi','导出经营分析明细'),
('import:manage','Excel 导入','import','上传、映射、校验并显式导入主数据和在制数据'),
('settings:manage','系统设置','settings','修改阈值、优先级、审批和冻结策略'),
('user:manage','账号权限管理','auth','管理账号、岗位包、数据范围和个人覆盖'),
('audit:view','审计查看','audit','查看操作审计'),
('schedule:async','大规模后台试排','schedule','提交和轮询后台大排产任务');

INSERT INTO role_permission (role, permission_code) VALUES
('ADMIN','dashboard:view'),('ADMIN','order:view'),('ADMIN','order:edit'),
('ADMIN','schedule:view'),('ADMIN','schedule:edit'),('ADMIN','schedule:publish'),
('ADMIN','plan:submit'),('ADMIN','master:view'),('ADMIN','master:edit'),('ADMIN','process:edit'),
('ADMIN','exception:view'),('ADMIN','exception:edit'),
('ADMIN','report:view'),('ADMIN','report:create'),('ADMIN','report:view-all'),
('ADMIN','report:export'),('ADMIN','trace:view'),('ADMIN','batch:view'),
('ADMIN','batch:edit'),('ADMIN','delivery:view'),('ADMIN','delivery:edit'),
('ADMIN','quality:view'),('ADMIN','quality:inspect'),('ADMIN','quality:attachment'),
('ADMIN','quality:disposition'),('ADMIN','rework:manage'),('ADMIN','outsourcing:view'),('ADMIN','outsourcing:edit'),
('ADMIN','readiness:view'),('ADMIN','readiness:edit'),('ADMIN','alert:view'),
('ADMIN','maintenance:view'),('ADMIN','maintenance:edit'),('ADMIN','board:view'),
('ADMIN','kpi:view'),('ADMIN','kpi:export'),('ADMIN','import:manage'),
('ADMIN','settings:manage'),('ADMIN','user:manage'),('ADMIN','audit:view'),
('ADMIN','schedule:async'),
('PLANNER','dashboard:view'),('PLANNER','order:view'),('PLANNER','order:edit'),
('PLANNER','schedule:view'),('PLANNER','schedule:edit'),('PLANNER','schedule:publish'),
('PLANNER','plan:submit'),('PLANNER','master:view'),('PLANNER','master:edit'),('PLANNER','process:edit'),
('PLANNER','exception:view'),('PLANNER','exception:edit'),
('PLANNER','report:view'),('PLANNER','report:create'),('PLANNER','report:view-all'),
('PLANNER','report:export'),('PLANNER','trace:view'),('PLANNER','batch:view'),
('PLANNER','batch:edit'),('PLANNER','delivery:view'),('PLANNER','delivery:edit'),
('PLANNER','quality:view'),('PLANNER','outsourcing:view'),('PLANNER','outsourcing:edit'),
('PLANNER','readiness:view'),('PLANNER','readiness:edit'),('PLANNER','alert:view'),
('PLANNER','maintenance:view'),('PLANNER','board:view'),
('PLANNER','kpi:view'),('PLANNER','kpi:export'),('PLANNER','schedule:async'),
('OPERATOR','report:view'),('OPERATOR','report:create');

INSERT INTO position_template (code, name, description, built_in) VALUES
('PRODUCTION_VP','生产副总','全厂经营与计划审批；不自动获得工艺和账号修改权',1),
('WORKSHOP_SUPERVISOR','车间主管/主任','授权产线看板、异常处理和计划签收；不默认审批计划或急单',1),
('TEAM_LEADER','班组长','现场任务、报工和进度查看；报工审核权需另行授权',1),
('PROCESS_TECHNICIAN','技术部/工艺员','工艺路线、指定设备、适配要求和额定工时维护',1),
('QUALITY_INSPECTOR','检验人员','来料、首件、自检、终检、外协和质量证据；不默认拥有最终处置权',1),
('WAREHOUSE_READINESS','备料/仓库','物料、程序和齐套确认以及交付登记',1),
('SALES_ORDER','销售/订单协调','客户订单需求、交付状态和追溯；不能自行批准急单或改内部优先级',1),
('EXECUTIVE_VIEW','老板/经营层','准时交付、质量和经营数据查看；不默认承担日常审批',1);

INSERT INTO position_permission (position_code, permission_code) VALUES
('PRODUCTION_VP','dashboard:view'),('PRODUCTION_VP','order:view'),
('PRODUCTION_VP','schedule:view'),('PRODUCTION_VP','plan:approve'),
('PRODUCTION_VP','urgent:decide'),('PRODUCTION_VP','alert:view'),
('PRODUCTION_VP','kpi:view'),('PRODUCTION_VP','kpi:export'),
('PRODUCTION_VP','report:view-all'),('PRODUCTION_VP','trace:view'),
('PRODUCTION_VP','quality:view'),('PRODUCTION_VP','delivery:view'),
('WORKSHOP_SUPERVISOR','board:view'),('WORKSHOP_SUPERVISOR','schedule:view'),
('WORKSHOP_SUPERVISOR','plan:sign'),('WORKSHOP_SUPERVISOR','exception:view'),
('WORKSHOP_SUPERVISOR','exception:edit'),('WORKSHOP_SUPERVISOR','readiness:view'),
('WORKSHOP_SUPERVISOR','alert:view'),('WORKSHOP_SUPERVISOR','report:view-all'),
('WORKSHOP_SUPERVISOR','maintenance:view'),('WORKSHOP_SUPERVISOR','trace:view'),
('TEAM_LEADER','board:view'),('TEAM_LEADER','report:view'),
('TEAM_LEADER','report:view-all'),('TEAM_LEADER','schedule:view'),
('TEAM_LEADER','trace:view'),('TEAM_LEADER','alert:view'),
('PROCESS_TECHNICIAN','master:view'),('PROCESS_TECHNICIAN','process:edit'),
('PROCESS_TECHNICIAN','order:view'),('PROCESS_TECHNICIAN','quality:view'),
('PROCESS_TECHNICIAN','trace:view'),
('QUALITY_INSPECTOR','quality:view'),('QUALITY_INSPECTOR','quality:inspect'),
('QUALITY_INSPECTOR','quality:attachment'),
('QUALITY_INSPECTOR','trace:view'),('QUALITY_INSPECTOR','outsourcing:view'),
('WAREHOUSE_READINESS','readiness:view'),('WAREHOUSE_READINESS','readiness:edit'),
('WAREHOUSE_READINESS','order:view'),('WAREHOUSE_READINESS','batch:view'),
('WAREHOUSE_READINESS','delivery:view'),('WAREHOUSE_READINESS','delivery:edit'),
('WAREHOUSE_READINESS','alert:view'),
('SALES_ORDER','order:view'),('SALES_ORDER','order:edit'),
('SALES_ORDER','delivery:view'),('SALES_ORDER','delivery:edit'),
('SALES_ORDER','trace:view'),('SALES_ORDER','alert:view'),
('EXECUTIVE_VIEW','dashboard:view'),('EXECUTIVE_VIEW','order:view'),
('EXECUTIVE_VIEW','schedule:view'),('EXECUTIVE_VIEW','delivery:view'),
('EXECUTIVE_VIEW','report:view-all'),('EXECUTIVE_VIEW','quality:view'),
('EXECUTIVE_VIEW','alert:view'),('EXECUTIVE_VIEW','kpi:view'),
('EXECUTIVE_VIEW','kpi:export');

INSERT INTO system_setting (setting_key, setting_value, value_type, category, description) VALUES
('scheduler.priority_policy','DUE_DATE','STRING','scheduling','DUE_DATE、CUSTOMER_LEVEL、URGENT_APPROVED 或 COMBINED；默认交期优先'),
('scheduler.warning_days','7','NUMBER','scheduling','到期预警天数，默认 7'),
('scheduler.urgent_days','3','NUMBER','scheduling','特急/临期变色天数，默认 3'),
('scheduler.preparation_days','3','NUMBER','readiness','下单后齐套准备预警天数，默认 3'),
('scheduler.allow_split','true','BOOLEAN','scheduling','是否允许同一批次同一工序在产能不足时拆到多台兼容设备'),
('scheduler.freeze_days','0','NUMBER','scheduling','从当前时间起冻结的天数；0 表示只冻结已开工/锁定任务'),
('scheduler.min_change_preference','true','BOOLEAN','scheduling','重排时是否优先保留上一发布版本的设备、人员和开始时间'),
('approval.enabled','false','BOOLEAN','workflow','是否启用提交—审批—签收流程；默认关闭以保持旧流程'),
('approval.sign_required','true','BOOLEAN','workflow','启用审批后是否还需产线主管签收'),
('approval.allow_self','false','BOOLEAN','workflow','是否允许提交人审批自己的计划'),
('approval.admin_fallback','true','BOOLEAN','workflow','无专用审批岗位时是否允许具有发布权的 ADMIN/PLANNER 代办'),
('quality.first_article_gate','true','BOOLEAN','quality','工序要求首件门时，首件通过前是否禁止批量报工'),
('quality.retention_years','3','NUMBER','quality','质量附件最短保留年限'),
('delivery.default_buffer_minutes','0','NUMBER','delivery','新订单默认发货/签收缓冲，0 保持旧交期口径'),
('board.refresh_seconds','30','NUMBER','board','电子看板自动刷新秒数'),
('performance.async_order_threshold','5000','NUMBER','performance','超过该未完成订单数时建议/使用后台试排');
