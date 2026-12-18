-- 换型/准备族切换加时开关：默认关闭，保持既有排产结果不变。
INSERT INTO system_setting (setting_key, setting_value, value_type, category, description) VALUES
('scheduler.changeover_enabled','false','BOOLEAN','scheduling','是否启用换型/准备族切换加时；启用后同一设备相邻任务的准备族不同且 changeover_rule 有配置时，按规则增加换型分钟数');
