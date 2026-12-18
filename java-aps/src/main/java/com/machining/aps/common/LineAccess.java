package com.machining.aps.common;

import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.auth.CurrentUser;
import com.machining.aps.auth.RbacService;
import org.springframework.stereotype.Component;

import java.util.Set;

/** Shared line-scope checks for the M4 query modules. */
@Component
public class LineAccess {
    private final RbacService rbacService;

    public LineAccess(RbacService rbacService) {
        this.rbacService = rbacService;
    }

    public AppUserDetails requireUser() {
        return CurrentUser.details()
                .orElseThrow(() -> ApiException.unauthorized("UNAUTHORIZED", "请先登录"));
    }

    public boolean allLines(AppUserDetails user) {
        return "ALL".equals(user.dataScope());
    }

    public Set<String> lineCodes(AppUserDetails user) {
        return Set.copyOf(user.lineCodes());
    }

    public boolean canAccess(AppUserDetails user, String lineCode) {
        return rbacService.canAccessLine(user, lineCode);
    }

    public void assertCanAccess(AppUserDetails user, String lineCode) {
        if (!canAccess(user, lineCode)) {
            throw ApiException.forbidden("LINE_SCOPE_DENIED", "当前账号无权访问该产线数据");
        }
    }
}
