-- V18: first-article and IQC inspection SLA settings (#60, #94).
-- Default policy is WARN ONLY: overdue PENDING inspections surface in the alert
-- centre but never block production. Blocking is opt-in per setting below.

INSERT INTO system_setting (setting_key, setting_value, value_type, category, description) VALUES
('quality.first_article_sla_minutes','60','NUMBER','quality',
 '首件检验 SLA 目标分钟数：自检验单创建到给出判定（PASS/FAIL）应在该时长内完成；PENDING 超时会在预警中心生成质量预警。0 表示不限制。默认只预警不阻断'),
('quality.first_article_sla_block','false','BOOLEAN','quality',
 '首件 SLA 超时是否阻断批产：默认 false 仅预警；true 时，只有在 SLA 时长内完成判定的 PASS 首件才放行批量报工，超过 SLA 才判定 PASS 的首件无效、须重新首件'),
('quality.iqc_sla_minutes','480','NUMBER','quality',
 '来料检验 IQC SLA 目标分钟数（默认 480，即当天 8 小时内完成判定）；PENDING 超时会在预警中心生成漏检/待检预警。0 表示不限制');
