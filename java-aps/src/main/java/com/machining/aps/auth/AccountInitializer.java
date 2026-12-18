package com.machining.aps.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
public class AccountInitializer implements CommandLineRunner {
    private static final Logger log = LoggerFactory.getLogger(AccountInitializer.class);

    private final AppUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final boolean seedDemoUsers;
    private final boolean confirmInsecureDemo;
    private final boolean seedTrial;
    private final String trialPassword;
    private final String bootstrapAdminPassword;
    private final String adminPassword;
    private final String plannerPassword;
    private final String operatorPassword;
    private final String rolesPassword;
    private final RbacMapper rbacMapper;
    private final AccountTemplateMapper accountTemplateMapper;

    public AccountInitializer(
            AppUserMapper userMapper,
            PasswordEncoder passwordEncoder,
            RbacMapper rbacMapper,
            AccountTemplateMapper accountTemplateMapper,
            @Value("${app.seed-demo-users:false}") boolean seedDemoUsers,
            @Value("${app.demo-users.confirm-insecure:false}") boolean confirmInsecureDemo,
            @Value("${app.seed-trial:false}") boolean seedTrial,
            @Value("${app.trial-users.password:" + TrialUserInitializer.DEFAULT_TRIAL_PASSWORD + "}")
            String trialPassword,
            @Value("${app.bootstrap.admin-password:}") String bootstrapAdminPassword,
            @Value("${app.demo-users.admin-password:Admin@123456}") String adminPassword,
            @Value("${app.demo-users.planner-password:Planner@123456}") String plannerPassword,
            @Value("${app.demo-users.operator-password:Operator@123456}") String operatorPassword,
            @Value("${app.demo-users.roles-password:Roles@123456}") String rolesPassword
    ) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.rbacMapper = rbacMapper;
        this.accountTemplateMapper = accountTemplateMapper;
        this.seedDemoUsers = seedDemoUsers;
        this.confirmInsecureDemo = confirmInsecureDemo;
        this.seedTrial = seedTrial;
        this.trialPassword = trialPassword;
        this.bootstrapAdminPassword = bootstrapAdminPassword;
        this.adminPassword = adminPassword;
        this.plannerPassword = plannerPassword;
        this.operatorPassword = operatorPassword;
        this.rolesPassword = rolesPassword;
    }

    @Override
    public void run(String... args) {
        if ((seedDemoUsers || seedTrial) && !confirmInsecureDemo) {
            throw new IllegalStateException("""
                    检测到 app.seed-demo-users=true（APS_SEED_DEMO_USERS）或 app.seed-trial=true
                    （APS_SEED_TRIAL），但未设置显式风险确认。
                    演示/体验账号带公开默认密码，只能用于隔离的本机演示、评审或试用环境。
                    如确需创建，请同时设置 app.demo-users.confirm-insecure=true
                    （环境变量 APS_CONFIRM_INSECURE_DEMO=true）；正式环境请保持这些开关均为 false。
                    """);
        }
        if (userMapper.countActiveAdmins() == 0) {
            if (userMapper.countByUsername("admin") > 0) {
                throw new IllegalStateException("""
                        未检测到启用的 ADMIN，但用户名 'admin' 已存在。
                        请由数据库管理员核对该账号的角色和启用状态后再启动，系统不会自动提升或覆盖它。
                        """);
            }
            String password = seedDemoUsers ? adminPassword : bootstrapAdminPassword;
            String passwordSetting = seedDemoUsers
                    ? "app.demo-users.admin-password" : "APS_ADMIN_INITIAL_PASSWORD";
            createAdmin(requireValidPassword(password, passwordSetting));
        }

        if (seedTrial) {
            new TrialUserInitializer(userMapper, rbacMapper, accountTemplateMapper, passwordEncoder,
                    trialPassword).seed();
        }

        if (!seedDemoUsers) {
            return;
        }
        new DemoUserInitializer(userMapper, rbacMapper, accountTemplateMapper, passwordEncoder,
                plannerPassword, operatorPassword, rolesPassword).seed();
    }

    private void createAdmin(String password) {
        userMapper.insert("admin", passwordEncoder.encode(password), "系统管理员", "ADMIN", null);
        log.info("Created initial ADMIN account 'admin' from deployment configuration; change its password after first login");
    }

    static String requireValidPassword(String password, String setting) {
        if (password == null || password.length() < 8 || password.length() > 72) {
            throw new IllegalStateException(
                    setting + " 必须为 8—72 位；全新生产环境请通过 APS_ADMIN_INITIAL_PASSWORD "
                            + "提供强初始管理员密码，或显式开启仅限演示的 APS_SEED_DEMO_USERS=true。");
        }
        return password;
    }
}
