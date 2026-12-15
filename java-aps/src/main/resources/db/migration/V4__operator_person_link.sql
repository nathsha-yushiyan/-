-- 登录账号可关联车间人员档案；操作员报工时由后端强制使用本人人员编码。
ALTER TABLE app_user
    ADD COLUMN person_code VARCHAR(32) NULL AFTER role,
    ADD INDEX idx_app_user_person (person_code),
    ADD CONSTRAINT fk_app_user_person FOREIGN KEY (person_code) REFERENCES person(code);
