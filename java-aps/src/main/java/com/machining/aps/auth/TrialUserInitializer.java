package com.machining.aps.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;

/**
 * 体验账号初始化器：仅在显式开启 APS_SEED_TRIAL（且同时给出不安全确认）时执行。
 * 四个账号覆盖主要角色视角，统一初始密码、首次登录强制改密、显示名带【体验】前缀，
 * 便于部署方给评审/试用人员体验，也便于在审计日志中与正式账号区分。
 */
final class TrialUserInitializer {
    private static final Logger log = LoggerFactory.getLogger(TrialUserInitializer.class);

    static final String DEFAULT_TRIAL_PASSWORD = "Aps@trial123";

    private final AppUserMapper userMapper;
    private final RbacMapper rbacMapper;
    private final AccountTemplateMapper templateMapper;
    private final PasswordEncoder passwordEncoder;
    private final String trialPassword;

    private List<TrialAccount> accounts() {
        return List.of(
                new TrialAccount("trial-admin", "【体验】系统管理员", "ADMIN", null),
                new TrialAccount("trial-planner", "【体验】计划员", "PLANNER", null),
                new TrialAccount("trial-operator", "【体验】操作员", "OPERATOR", null),
                new TrialAccount("trial-inspector", "【体验】检验员", "OPERATOR", "TPL_INSPECTOR"));
    }

    TrialUserInitializer(AppUserMapper userMapper, RbacMapper rbacMapper,
                         AccountTemplateMapper templateMapper, PasswordEncoder passwordEncoder,
                         String trialPassword) {
        this.userMapper = userMapper;
        this.rbacMapper = rbacMapper;
        this.templateMapper = templateMapper;
        this.passwordEncoder = passwordEncoder;
        this.trialPassword = trialPassword;
    }

    void seed() {
        String encoded = passwordEncoder.encode(
                AccountInitializer.requireValidPassword(trialPassword, "app.trial-users.password"));
        for (TrialAccount account : accounts()) {
            createIfMissing(account, encoded);
        }
    }

    private void createIfMissing(TrialAccount account, String encodedPassword) {
        if (userMapper.countByUsername(account.username()) > 0) {
            return;
        }
        userMapper.insertWithFlag(account.username(), encodedPassword, account.displayName(),
                account.role(), null, true);
        AppUser created = userMapper.findByUsername(account.username());
        if (account.templateCode() != null) {
            applyTemplate(created.id(), account.templateCode());
        }
        log.info("Created trial account '{}' with role {} (forced password change on first login); "
                + "trial accounts are for isolated demo environments only",
                account.username(), account.role());
    }

    private void applyTemplate(long userId, String templateCode) {
        AccountTemplateMapper.TemplateRow template = templateMapper.findByCode(templateCode);
        if (template == null) {
            log.warn("Trial account template '{}' not found; skip template grants", templateCode);
            return;
        }
        userMapper.updateDataScope(userId, template.dataScope());
        templateMapper.findPositions(template.code())
                .forEach(code -> rbacMapper.insertUserPosition(userId, code));
        templateMapper.findOverrides(template.code())
                .forEach(row -> rbacMapper.insertUserOverride(userId, row.permission(), row.effect()));
    }

    private record TrialAccount(String username, String displayName,
                                String role, String templateCode) {
    }
}
