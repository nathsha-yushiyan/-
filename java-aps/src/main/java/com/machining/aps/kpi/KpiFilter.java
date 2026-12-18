package com.machining.aps.kpi;

import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.common.ApiException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Set;

/** Validated date/dimension filters plus the caller's line/person data scope. */
public record KpiFilter(
        LocalDate from,
        LocalDate to,
        String lineCode,
        String customer,
        String groupCode,
        Scope scope
) {
    public static KpiFilter of(LocalDate from, LocalDate to, String lineCode, String customer,
                               String groupCode, AppUserDetails user) {
        if (from != null && to != null && from.isAfter(to)) {
            throw ApiException.badRequest("开始日期不能晚于结束日期");
        }
        String normalizedLine = trimToNull(lineCode, 32, "产线编码");
        String normalizedCustomer = trimToNull(customer, 64, "客户编码");
        String normalizedGroup = trimToNull(groupCode, 32, "班组编码");
        Scope scope = Scope.from(user);
        if (scope.personRestricted() && scope.personCode() == null) {
            throw ApiException.conflict("ACCOUNT_PERSON_MISSING",
                    "当前账号未关联人员档案，无法按本人范围查看经营 KPI 数据");
        }
        return new KpiFilter(from, to, normalizedLine, normalizedCustomer, normalizedGroup, scope);
    }

    public LocalDateTime fromAtStart() {
        return from == null ? null : from.atStartOfDay();
    }

    public LocalDateTime toExclusiveAtStart() {
        return to == null ? null : to.plusDays(1).atStartOfDay();
    }

    public KpiFilter scopeOnly() {
        return new KpiFilter(null, null, null, null, null, scope);
    }

    public KpiDtos.FilterView view() {
        return new KpiDtos.FilterView(
                from == null ? null : from.toString(),
                to == null ? null : to.toString(),
                lineCode, customer, groupCode,
                to == null ? null : to.plusDays(1).toString(),
                scope.type(), scope.personRestricted(), scope.orderFactsSupported());
    }

    private static String trimToNull(String value, int maxLength, String label) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > maxLength) {
            throw ApiException.badRequest(label + "过长");
        }
        return trimmed;
    }

    public record Scope(String type, Set<String> lineCodes, String personCode) {
        static Scope from(AppUserDetails user) {
            String dataScope = user.dataScope();
            Set<String> lines = user.lineCodes() == null ? Set.of() : Set.copyOf(user.lineCodes());
            if ("ALL".equals(dataScope)) {
                return new Scope("ALL", Set.of(), null);
            }
            if ("LINE".equals(dataScope)) {
                return new Scope("LINE", lines, null);
            }
            if ("SELF".equals(dataScope)) {
                return new Scope("SELF", Set.of(), user.personCode());
            }
            if ("LINE_SELF".equals(dataScope)) {
                return new Scope("LINE_SELF", lines, user.personCode());
            }
            // Unknown or missing scope must not fall back to line-wide/all-order data.
            throw ApiException.forbidden("KPI_DATA_SCOPE_UNSUPPORTED",
                    "当前账号的数据范围不受 KPI 支持，已拒绝读取");
        }

        public boolean lineRestricted() {
            return "LINE".equals(type) || "LINE_SELF".equals(type);
        }

        public boolean personRestricted() {
            return "SELF".equals(type) || "LINE_SELF".equals(type);
        }

        /**
         * Delivery/rework/inspection/outsourcing documents have no reliable
         * person owner. Personal scopes therefore cannot use them as order-wide
         * facts; only direct work-report/assignment rows are person-filtered.
         */
        public boolean orderFactsSupported() {
            return !personRestricted();
        }
    }
}
