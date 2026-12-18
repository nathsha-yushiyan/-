-- 交期变更批准人尚未由企业明确，因此只登记权限，不授予任何内置角色或岗位。
INSERT INTO permission_definition (code, name, module, description)
VALUES ('due:change', '交期变更审批', 'workflow', '批准客户承诺交期变更并保留原值；需显式授权')
ON DUPLICATE KEY UPDATE
    name = VALUES(name),
    module = VALUES(module),
    description = VALUES(description);

INSERT INTO system_setting
    (setting_key, setting_value, value_type, category, description)
VALUES
    ('workflow.allow_self', 'false', 'BOOLEAN', 'workflow',
     '是否允许申请人审批自己的急单、加班、工时或交期申请，默认禁止')
ON DUPLICATE KEY UPDATE setting_key = setting_key;
