package com.yimu.aps.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
@Order(20)
public class DemoUserInitializer implements CommandLineRunner {
    private static final Logger log = LoggerFactory.getLogger(DemoUserInitializer.class);

    private final AppUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final boolean seedDemoUsers;
    private final String adminPassword;
    private final String plannerPassword;
    private final String operatorPassword;

    public DemoUserInitializer(
            AppUserMapper userMapper,
            PasswordEncoder passwordEncoder,
            @Value("${app.seed-demo-users:true}") boolean seedDemoUsers,
            @Value("${app.demo-users.admin-password:Admin@123456}") String adminPassword,
            @Value("${app.demo-users.planner-password:Planner@123456}") String plannerPassword,
            @Value("${app.demo-users.operator-password:Operator@123456}") String operatorPassword
    ) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.seedDemoUsers = seedDemoUsers;
        this.adminPassword = adminPassword;
        this.plannerPassword = plannerPassword;
        this.operatorPassword = operatorPassword;
    }

    @Override
    public void run(String... args) {
        if (!seedDemoUsers) {
            return;
        }
        createIfMissing("admin", adminPassword, "系统管理员", "ADMIN", null);
        createIfMissing("planner", plannerPassword, "计划员", "PLANNER", null);
        String personCode = userMapper.countPerson("P01") > 0 ? "P01" : null;
        createIfMissing("operator", operatorPassword, "操作员 A", "OPERATOR", personCode);
        if (personCode != null) {
            // 兼容账号先于演示人员数据创建的旧测试库/开发库；只补空绑定，不覆盖管理员调整。
            userMapper.bindPersonIfMissing("operator", personCode);
        }
    }

    private void createIfMissing(String username, String password, String displayName,
                                 String role, String personCode) {
        if (userMapper.countByUsername(username) > 0) {
            return;
        }
        userMapper.insert(username, passwordEncoder.encode(password), displayName, role, personCode);
        log.info("Created initial local account '{}' with role {}; change the password before network use",
                username, role);
    }
}
