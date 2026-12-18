package com.machining.aps.auth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccountInitializerTest {
    private AppUserMapper userMapper;
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void setUp() {
        userMapper = mock(AppUserMapper.class);
        passwordEncoder = mock(PasswordEncoder.class);
        when(passwordEncoder.encode(anyString())).thenReturn("encoded-password");
    }

    @Test
    void failsWithoutAdminInitialPasswordInsteadOfUsingPublicDefault() {
        when(userMapper.countActiveAdmins()).thenReturn(0);

        assertThatThrownBy(() -> initializer(false, "").run())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APS_ADMIN_INITIAL_PASSWORD");

        verify(userMapper, never()).insert(anyString(), anyString(), anyString(),
                anyString(), any());
    }

    @Test
    void createsFirstAdminFromInitialPasswordWithoutCreatingOtherDemoUsers() {
        when(userMapper.countActiveAdmins()).thenReturn(0);

        assertThatCode(() -> initializer(false, "Strong@123").run())
                .doesNotThrowAnyException();

        verify(userMapper).insert(eq("admin"), eq("encoded-password"),
                eq("系统管理员"), eq("ADMIN"), eq(null));
        verify(userMapper, never()).insert(eq("planner"), anyString(), anyString(),
                anyString(), any());
        verify(userMapper, never()).insert(eq("operator"), anyString(), anyString(),
                anyString(), any());
    }

    @Test
    void existingActiveAdminIsNotResetAndInitialPasswordIsNotRequired() {
        when(userMapper.countActiveAdmins()).thenReturn(1);

        assertThatCode(() -> initializer(false, "").run()).doesNotThrowAnyException();

        verify(userMapper, never()).countByUsername(anyString());
        verify(userMapper, never()).insert(anyString(), anyString(), anyString(),
                anyString(), any());
    }

    @Test
    void existingAdminUsernameWithoutActiveAdminRequiresManualDatabaseReview() {
        when(userMapper.countActiveAdmins()).thenReturn(0);
        when(userMapper.countByUsername("admin")).thenReturn(1);

        assertThatThrownBy(() -> initializer(false, "Strong@123").run())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("用户名 'admin' 已存在")
                .hasMessageContaining("不会自动提升或覆盖");

        verify(userMapper, never()).insert(anyString(), anyString(), anyString(),
                anyString(), any());
    }

    @Test
    void explicitDemoModeCreatesPlannerAndBoundOperator() {
        when(userMapper.countActiveAdmins()).thenReturn(1);
        when(userMapper.countPerson("P01")).thenReturn(1);

        assertThatCode(() -> initializer(true, true, "").run()).doesNotThrowAnyException();

        verify(userMapper).insert(eq("planner"), eq("encoded-password"),
                eq("计划员"), eq("PLANNER"), eq(null));
        verify(userMapper).insert(eq("operator"), eq("encoded-password"),
                eq("操作员 A"), eq("OPERATOR"), eq("P01"));
    }

    @Test
    void demoSeedingWithoutExplicitRiskConfirmationFailsClosedBeforeAnyWrite() {
        when(userMapper.countActiveAdmins()).thenReturn(1);

        assertThatThrownBy(() -> initializer(true, false, "").run())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APS_CONFIRM_INSECURE_DEMO");

        verify(userMapper, never()).insert(anyString(), anyString(), anyString(),
                anyString(), any());
    }

    @Test
    void trialSeedingWithoutExplicitRiskConfirmationFailsClosedBeforeAnyWrite() {
        when(userMapper.countActiveAdmins()).thenReturn(1);

        assertThatThrownBy(() -> initializer(false, false, true, "").run())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APS_CONFIRM_INSECURE_DEMO");

        verify(userMapper, never()).insertWithFlag(anyString(), anyString(), anyString(),
                anyString(), any(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void confirmedTrialSeedingCreatesFourForceChangeAccounts() {
        when(userMapper.countActiveAdmins()).thenReturn(1);
        when(userMapper.findByUsername("trial-inspector")).thenReturn(new AppUser(99L,
                "trial-inspector", "encoded-password", "【体验】检验员", "OPERATOR", null,
                true, true, null, null));

        assertThatCode(() -> initializer(false, true, true, "").run()).doesNotThrowAnyException();

        verify(userMapper).insertWithFlag(eq("trial-admin"), eq("encoded-password"),
                eq("【体验】系统管理员"), eq("ADMIN"), eq(null), eq(true));
        verify(userMapper).insertWithFlag(eq("trial-planner"), eq("encoded-password"),
                eq("【体验】计划员"), eq("PLANNER"), eq(null), eq(true));
        verify(userMapper).insertWithFlag(eq("trial-operator"), eq("encoded-password"),
                eq("【体验】操作员"), eq("OPERATOR"), eq(null), eq(true));
        verify(userMapper).insertWithFlag(eq("trial-inspector"), eq("encoded-password"),
                eq("【体验】检验员"), eq("OPERATOR"), eq(null), eq(true));
        verify(userMapper, never()).insert(anyString(), anyString(), anyString(),
                anyString(), any());
    }

    private AccountInitializer initializer(boolean seedDemoUsers, String bootstrapPassword) {
        return initializer(seedDemoUsers, false, false, bootstrapPassword);
    }

    private AccountInitializer initializer(boolean seedDemoUsers, boolean confirmInsecureDemo,
                                           String bootstrapPassword) {
        return initializer(seedDemoUsers, confirmInsecureDemo, false, bootstrapPassword);
    }

    private AccountInitializer initializer(boolean seedDemoUsers, boolean confirmInsecureDemo,
                                           boolean seedTrial, String bootstrapPassword) {
        return new AccountInitializer(userMapper, passwordEncoder,
                mock(RbacMapper.class), mock(AccountTemplateMapper.class),
                seedDemoUsers, confirmInsecureDemo, seedTrial, "Aps@trial123",
                bootstrapPassword,
                "Admin@123456", "Planner@123456", "Operator@123456", "Roles@123456");
    }
}
