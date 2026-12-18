-- 体验账号 / 初始账号强制改密标记：1 表示登录后必须先修改密码，
-- 在改密完成前只能访问 /api/auth/password 等少量自助接口。
ALTER TABLE app_user
    ADD COLUMN must_change_password TINYINT(1) NOT NULL DEFAULT 0 AFTER active;
