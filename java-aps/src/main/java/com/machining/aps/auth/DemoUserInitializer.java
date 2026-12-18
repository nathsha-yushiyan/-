package com.machining.aps.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;

/** Creates optional demo accounts; only invoked when explicit demo seeding is enabled. */
final class DemoUserInitializer {
    private static final Logger log = LoggerFactory.getLogger(DemoUserInitializer.class);

    private final AppUserMapper userMapper;
    private final RbacMapper rbacMapper;
    private final AccountTemplateMapper templateMapper;
    private final PasswordEncoder passwordEncoder;
    private final String plannerPassword;
    private final String operatorPassword;
    private final String rolesPassword;

    /** 基于账号模板的演示岗位账号；人员绑定仅在演示档案存在时生效。 */
    private static final List<TemplateAccount> TEMPLATE_ACCOUNTS = List.of(
            new TemplateAccount("vp", "生产副总（演示）", "TPL_VP", false),
            new TemplateAccount("supervisor", "车间主管（演示）", "TPL_SUPERVISOR", false),
            new TemplateAccount("technician", "工艺技术员（演示）", "TPL_TECH", false),
            new TemplateAccount("teamleader", "班组长（演示）", "TPL_TEAM_LEADER", true),
            new TemplateAccount("inspector", "检验员（演示）", "TPL_INSPECTOR", false),
            new TemplateAccount("warehouse", "库房齐套员（演示）", "TPL_WAREHOUSE", false),
            new TemplateAccount("sales", "销售协调（演示）", "TPL_SALES", false),
            new TemplateAccount("boss", "经营层查看（演示）", "TPL_BOSS", false));

    DemoUserInitializer(AppUserMapper userMapper, RbacMapper rbacMapper,
                        AccountTemplateMapper templateMapper, PasswordEncoder passwordEncoder,
                        String plannerPassword, String operatorPassword, String rolesPassword) {
        this.userMapper = userMapper;
        this.rbacMapper = rbacMapper;
        this.templateMapper = templateMapper;
        this.passwordEncoder = passwordEncoder;
        this.plannerPassword = plannerPassword;
        this.operatorPassword = operatorPassword;
        this.rolesPassword = rolesPassword;
    }

    void seed() {
        createIfMissing("planner", plannerPassword, "计划员", "PLANNER", null);
        String personCode = userMapper.countPerson("P01") > 0 ? "P01" : null;
        createIfMissing("operator", operatorPassword, "操作员 A", "OPERATOR", personCode);

        for (TemplateAccount account : TEMPLATE_ACCOUNTS) {
            createFromTemplate(account, "P01".equals(personCode) ? personCode : null);
        }
    }

    private void createFromTemplate(TemplateAccount account, String personCode) {
        if (userMapper.countByUsername(account.username()) > 0) {
            return;
        }
        AccountTemplateMapper.TemplateRow template = templateMapper.findByCode(account.templateCode());
        if (template == null) {
            log.warn("Demo account template '{}' not found; skip demo account '{}'",
                    account.templateCode(), account.username());
            return;
        }
        String boundPerson = account.bindDemoPerson() ? personCode : null;
        String setting = "app.demo-users.roles-password";
        userMapper.insert(account.username(),
                passwordEncoder.encode(AccountInitializer.requireValidPassword(rolesPassword, setting)),
                account.displayName(), template.baseRole(), boundPerson);
        AppUser created = userMapper.findByUsername(account.username());
        userMapper.updateDataScope(created.id(), template.dataScope());
        templateMapper.findPositions(template.code())
                .forEach(code -> rbacMapper.insertUserPosition(created.id(), code));
        templateMapper.findOverrides(template.code())
                .forEach(row -> rbacMapper.insertUserOverride(created.id(),
                        row.permission(), row.effect()));
        if (template.dataScope().contains("LINE")) {
            rbacMapper.findLineOptions()
                    .forEach(line -> rbacMapper.insertUserLine(created.id(), line.code()));
        }
        log.info("Created explicit demo account '{}' from template {} with role {}; "
                + "do not use demo accounts in production",
                account.username(), template.code(), template.baseRole());
    }

    private void createIfMissing(String username, String password, String displayName,
                                 String role, String personCode) {
        if (userMapper.countByUsername(username) > 0) {
            return;
        }
        String setting = "app.demo-users." + username + "-password";
        userMapper.insert(username,
                passwordEncoder.encode(AccountInitializer.requireValidPassword(password, setting)),
                displayName, role, personCode);
        log.info("Created explicit demo account '{}' with role {}; do not use demo accounts in production",
                username, role);
    }

    private record TemplateAccount(String username, String displayName,
                                   String templateCode, boolean bindDemoPerson) {
    }
}
