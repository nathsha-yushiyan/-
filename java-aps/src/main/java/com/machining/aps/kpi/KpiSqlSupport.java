package com.machining.aps.kpi;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;

/** Parameterized predicates shared by KPI aggregate and detail queries. */
final class KpiSqlSupport {
    private KpiSqlSupport() {
    }

    static MapSqlParameterSource parameters(KpiFilter filter) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        params.addValue("fromAt", filter.fromAtStart());
        params.addValue("toExclusive", filter.toExclusiveAtStart());
        params.addValue("lineCode", filter.lineCode());
        params.addValue("customer", filter.customer());
        params.addValue("groupCode", filter.groupCode());
        params.addValue("scopeLines", filter.scope().lineCodes());
        params.addValue("selfPerson", filter.scope().personCode());
        return params;
    }

    static void appendDateRange(StringBuilder sql, KpiFilter filter, String column) {
        if (filter.from() != null) {
            sql.append(" AND ").append(column).append(" >= :fromAt");
        }
        if (filter.to() != null) {
            sql.append(" AND ").append(column).append(" < :toExclusive");
        }
    }

    static void appendOrderFilters(StringBuilder sql, KpiFilter filter, String orderAlias,
                                   boolean includeGroupExists) {
        appendOrderFilters(sql, filter, orderAlias, includeGroupExists, true);
    }

    /**
     * Production/schedule fact tables pass false for orderLevelFact and constrain
     * their own person column directly. Order-level documents pass true so a
     * personal scope fails closed instead of becoming an order-wide EXISTS.
     */
    static void appendOrderFilters(StringBuilder sql, KpiFilter filter, String orderAlias,
                                   boolean includeGroupExists, boolean orderLevelFact) {
        if (filter.lineCode() != null) {
            sql.append(" AND ").append(orderAlias).append(".line_code = :lineCode");
        }
        if (filter.customer() != null) {
            sql.append(" AND ").append(orderAlias).append(".customer_code = :customer");
        }
        if (filter.scope().lineRestricted()) {
            if (filter.scope().lineCodes().isEmpty()) {
                sql.append(" AND 1 = 0");
            } else {
                sql.append(" AND ").append(orderAlias).append(".line_code IN (:scopeLines)");
            }
        }
        if (orderLevelFact && filter.scope().personRestricted()) {
            // An order having one report by the caller does not give its whole
            // delivery/quality/outsourcing documents a personal owner.
            sql.append(" AND 1 = 0");
        }
        if (includeGroupExists && filter.groupCode() != null) {
            sql.append("""
                     AND EXISTS (
                         SELECT 1 FROM order_operation group_oo
                         JOIN work_report group_wr ON group_wr.order_operation_id = group_oo.id
                         JOIN person group_p ON group_p.code = group_wr.person_code
                         WHERE group_oo.order_id =\s""").append(orderAlias)
                    .append(".id AND group_p.group_code = :groupCode)");
        }
    }

    static void appendPersonLineFilter(StringBuilder sql, KpiFilter filter, String personAlias,
                                        String existsPrefix) {
        // existsPrefix is intentionally supplied only by constants in KpiRepository.
        if (filter.lineCode() != null) {
            sql.append(" AND EXISTS (").append(existsPrefix)
                    .append(" AND line_el.line_code = :lineCode)");
        }
        if (filter.scope().lineRestricted()) {
            if (filter.scope().lineCodes().isEmpty()) {
                sql.append(" AND 1 = 0");
            } else {
                sql.append(" AND EXISTS (").append(existsPrefix)
                        .append(" AND line_el.line_code IN (:scopeLines))");
            }
        }
        if (filter.scope().personRestricted()) {
            sql.append(" AND ").append(personAlias).append(".code = :selfPerson");
        }
    }

    /**
     * Only for filter-option/demo detection: identifies orders on which the
     * person has a direct report. This is not used to expose order-level facts.
     */
    static void appendReportedOrderExists(StringBuilder sql, String orderAlias) {
        sql.append("""
                 AND EXISTS (
                     SELECT 1 FROM order_operation reported_oo
                     JOIN work_report reported_wr ON reported_wr.order_operation_id = reported_oo.id
                     WHERE reported_oo.order_id = """).append(orderAlias)
                .append(".id AND reported_wr.person_code = :selfPerson)");
    }
}
