package com.machining.aps.kpi;

import com.machining.aps.kpi.KpiDtos.Option;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/**
 * All KPI SQL is fixed by the server-side query type. User values are bound as
 * named parameters; only date granularity and resource kind select SQL fragments.
 */
@Repository
public class KpiRepository {
    private final NamedParameterJdbcTemplate jdbc;
    private final String productionNoPrefix;

    public KpiRepository(NamedParameterJdbcTemplate jdbc,
                         @Value("${app.numbering.production-prefix:APS-DEMO-}") String productionNoPrefix) {
        this.jdbc = jdbc;
        this.productionNoPrefix = productionNoPrefix == null ? "" : productionNoPrefix;
    }

    public DeliveryTotals deliveryTotals(KpiFilter filter) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*) AS receivedBatchCount,
                       COALESCE(SUM(CASE WHEN d.received_at <= o.due_at THEN 1 ELSE 0 END), 0) AS onTimeBatchCount,
                       COALESCE(SUM(CASE WHEN d.received_at > o.due_at THEN 1 ELSE 0 END), 0) AS lateBatchCount,
                       COUNT(DISTINCT o.id) AS orderCount,
                       COALESCE(SUM(CASE WHEN d.received_at > o.due_at
                           THEN DATEDIFF(DATE(d.received_at), DATE(o.due_at)) ELSE 0 END), 0)
                           AS lateBatchCalendarDays,
                       COALESCE(SUM(CASE WHEN d.received_at > o.due_at
                           THEN TIMESTAMPDIFF(SECOND, o.due_at, d.received_at) / 86400.0 ELSE 0 END), 0)
                           AS lateBatchElapsedDays
                FROM delivery_batch d
                JOIN sales_order o ON o.id = d.order_id
                WHERE d.received_at IS NOT NULL
                """);
        appendFactFilters(sql, filter, "d.received_at", "o", true);
        return jdbc.queryForObject(sql.toString(), parameters(filter), (rs, rowNum) ->
                new DeliveryTotals(rs.getLong("receivedBatchCount"),
                        rs.getLong("onTimeBatchCount"), rs.getLong("lateBatchCount"),
                        rs.getLong("orderCount"), decimal(rs, "lateBatchCalendarDays"),
                        decimal(rs, "lateBatchElapsedDays")));
    }

    public OrderDelayTotals orderDelayTotals(KpiFilter filter) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*) AS lateOrderCount,
                       COALESCE(SUM(DATEDIFF(DATE(lastReceived), DATE(dueAt))), 0) AS lateOrderCalendarDays,
                       COALESCE(MAX(DATEDIFF(DATE(lastReceived), DATE(dueAt))), 0) AS maxCalendarDays,
                       COALESCE(SUM(TIMESTAMPDIFF(SECOND, dueAt, lastReceived) / 86400.0), 0)
                           AS lateOrderElapsedDays
                FROM (
                    SELECT o.id, o.due_at AS dueAt, MAX(d.received_at) AS lastReceived
                    FROM delivery_batch d
                    JOIN sales_order o ON o.id = d.order_id
                    WHERE d.received_at IS NOT NULL
                """);
        appendFactFilters(sql, filter, "d.received_at", "o", true);
        sql.append("""
                    GROUP BY o.id, o.due_at
                    HAVING MAX(d.received_at) > o.due_at
                ) late_orders
                """);
        return jdbc.queryForObject(sql.toString(), parameters(filter), (rs, rowNum) ->
                new OrderDelayTotals(rs.getLong("lateOrderCount"),
                        decimal(rs, "lateOrderCalendarDays"),
                        rs.getLong("maxCalendarDays"),
                        decimal(rs, "lateOrderElapsedDays")));
    }

    public ProductionTotals productionTotals(KpiFilter filter) {
        StringBuilder sql = productionFrom(false);
        appendProductionFilters(sql, filter);
        if (filter.groupCode() != null) {
            sql.append(" AND p.group_code = :groupCode");
        }
        return jdbc.queryForObject(sql.toString(), parameters(filter), (rs, rowNum) ->
                new ProductionTotals(rs.getLong("reportCount"), rs.getLong("goodQty"),
                        rs.getLong("scrapQty"), rs.getLong("reporterCount"),
                        rs.getLong("personGoodQty"), rs.getLong("endedReportCount"),
                        rs.getLong("eligibleTimelyCount"), rs.getLong("timelyReportCount"),
                        rs.getLong("invalidEndedCount"), decimal(rs, "reportedMinutes"),
                        rs.getLong("minuteReportCount")));
    }

    public List<GroupAggregate> groupOutput(KpiFilter filter) {
        StringBuilder sql = productionFrom(true);
        appendProductionFilters(sql, filter);
        if (filter.groupCode() != null) {
            sql.append(" AND p.group_code = :groupCode");
        }
        sql.append(" GROUP BY p.group_code, g.name ORDER BY p.group_code IS NULL, p.group_code");
        return jdbc.query(sql.toString(), parameters(filter), (rs, rowNum) ->
                new GroupAggregate(rs.getString("groupCode"), rs.getString("groupName"),
                        rs.getLong("goodQty"), rs.getLong("scrapQty"), rs.getLong("reportCount"),
                        rs.getLong("reporterCount"), decimal(rs, "reportedMinutes"),
                        rs.getLong("minuteReportCount")));
    }

    public List<ActivePersonCount> activePeopleByGroup(KpiFilter filter) {
        StringBuilder sql = new StringBuilder("""
                SELECT p.group_code AS groupCode, COUNT(DISTINCT p.code) AS activePersonCount
                FROM person p
                WHERE p.active = 1
                """);
        if (filter.groupCode() != null) {
            sql.append(" AND p.group_code = :groupCode");
        }
        KpiSqlSupport.appendPersonLineFilter(sql, filter, "p", """
                SELECT 1 FROM person_equipment_qualification line_pq
                JOIN equipment_line line_el ON line_el.equipment_code = line_pq.equipment_code
                WHERE line_pq.person_code = p.code
                """);
        sql.append(" GROUP BY p.group_code");
        return jdbc.query(sql.toString(), parameters(filter), (rs, rowNum) ->
                new ActivePersonCount(rs.getString("groupCode"), rs.getLong("activePersonCount")));
    }

    public ReworkTotals reworkTotals(KpiFilter filter) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*) AS taskCount, COALESCE(SUM(r.qty), 0) AS reworkQty,
                       COALESCE(SUM(r.quality_loss), 0) AS qualityLoss,
                       COALESCE(SUM(CASE WHEN r.quality_loss > 0 THEN 1 ELSE 0 END), 0) AS positiveLossTasks
                FROM rework_task r
                JOIN sales_order o ON o.id = r.order_id
                WHERE 1 = 1
                """);
        appendFactFilters(sql, filter, "r.created_at", "o", true);
        return jdbc.queryForObject(sql.toString(), parameters(filter), (rs, rowNum) ->
                new ReworkTotals(rs.getLong("taskCount"), rs.getLong("reworkQty"),
                        decimal(rs, "qualityLoss"), rs.getLong("positiveLossTasks")));
    }

    public InspectionTotals inspectionTotals(KpiFilter filter) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*) AS inspectionCount,
                       COALESCE(SUM(CASE WHEN i.result IN
                           ('PASS','FAIL','CONDITIONAL_PASS','ACCEPT','REJECT','OK','NG') THEN 1 ELSE 0 END), 0)
                           AS conclusiveCount,
                       COALESCE(SUM(CASE WHEN i.result IN ('FAIL','REJECT','NG') THEN 1 ELSE 0 END), 0)
                           AS failedCount,
                       COALESCE(SUM(CASE WHEN i.result = 'PENDING' THEN 1 ELSE 0 END), 0) AS pendingCount
                FROM inspection_record i
                JOIN sales_order o ON o.id = i.order_id
                WHERE 1 = 1
                """);
        appendFactFilters(sql, filter, "i.inspected_at", "o", true);
        return jdbc.queryForObject(sql.toString(), parameters(filter), (rs, rowNum) ->
                new InspectionTotals(rs.getLong("inspectionCount"), rs.getLong("conclusiveCount"),
                        rs.getLong("failedCount"), rs.getLong("pendingCount")));
    }

    public OutsourcingTotals outsourcingTotals(KpiFilter filter) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*) AS returnedCount,
                       COALESCE(SUM(CASE WHEN os.expected_return_at IS NOT NULL THEN 1 ELSE 0 END), 0)
                           AS expectedCount,
                       COALESCE(SUM(CASE WHEN os.expected_return_at IS NOT NULL
                           AND os.returned_at <= os.expected_return_at THEN 1 ELSE 0 END), 0) AS onTimeCount,
                       COALESCE(SUM(CASE WHEN os.expected_return_at IS NULL THEN 1 ELSE 0 END), 0)
                           AS missingExpectedCount
                FROM outsourcing_order os
                JOIN sales_order o ON o.id = os.order_id
                WHERE os.returned_at IS NOT NULL
                """);
        appendFactFilters(sql, filter, "os.returned_at", "o", true);
        return jdbc.queryForObject(sql.toString(), parameters(filter), (rs, rowNum) ->
                new OutsourcingTotals(rs.getLong("returnedCount"), rs.getLong("expectedCount"),
                        rs.getLong("onTimeCount"), rs.getLong("missingExpectedCount")));
    }

    public ScheduleTotals scheduleTotals(KpiFilter filter) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*) AS taskCount,
                       COALESCE(SUM(st.scheduled_minutes), 0) AS scheduledMinutes,
                       COALESCE(SUM(st.allocated_qty), 0) AS allocatedQty
                FROM schedule_task st
                JOIN schedule_run sr ON sr.id = st.run_id AND sr.status = 'PUBLISHED'
                JOIN sales_order o ON o.id = st.order_id
                LEFT JOIN person rsp ON rsp.code = st.person_code
                WHERE st.start_at IS NOT NULL
                """);
        appendScheduleFilters(sql, filter);
        if (filter.groupCode() != null) {
            sql.append(" AND rsp.group_code = :groupCode");
        }
        if (filter.scope().personRestricted()) {
            sql.append(" AND st.person_code = :selfPerson");
        }
        return jdbc.queryForObject(sql.toString(), parameters(filter), (rs, rowNum) ->
                new ScheduleTotals(rs.getLong("taskCount"), rs.getLong("scheduledMinutes"),
                        rs.getLong("allocatedQty")));
    }

    public List<ResourceLoadRow> resourceLoad(KpiFilter filter, boolean equipment) {
        String resourceJoin = equipment
                ? "JOIN equipment res ON res.code = st.equipment_code"
                : "JOIN person res ON res.code = st.person_code";
        String resourceColumn = equipment ? "st.equipment_code" : "st.person_code";
        StringBuilder sql = new StringBuilder("""
                SELECT %s AS resourceCode, res.name AS resourceName,
                """.formatted(resourceColumn));
        if (equipment) {
            sql.append(" NULL AS groupCode, ");
        } else {
            sql.append(" res.group_code AS groupCode, ");
        }
        sql.append("""
                       COUNT(*) AS taskCount,
                       COALESCE(SUM(st.scheduled_minutes), 0) AS scheduledMinutes,
                       COALESCE(SUM(st.allocated_qty), 0) AS allocatedQty
                FROM schedule_task st
                JOIN schedule_run sr ON sr.id = st.run_id AND sr.status = 'PUBLISHED'
                JOIN sales_order o ON o.id = st.order_id
                LEFT JOIN person rsp ON rsp.code = st.person_code
                """).append(resourceJoin).append("""

                WHERE st.start_at IS NOT NULL
                """);
        appendScheduleFilters(sql, filter);
        if (filter.groupCode() != null) {
            sql.append(equipment ? " AND rsp.group_code = :groupCode"
                    : " AND res.group_code = :groupCode");
        }
        if (filter.scope().personRestricted()) {
            sql.append(" AND st.person_code = :selfPerson");
        }
        sql.append(" GROUP BY ").append(resourceColumn);
        if (!equipment) {
            sql.append(", res.name, res.group_code");
        } else {
            sql.append(", res.name");
        }
        sql.append(" ORDER BY scheduledMinutes DESC, resourceCode LIMIT 500");
        return jdbc.query(sql.toString(), parameters(filter), (rs, rowNum) ->
                new ResourceLoadRow(rs.getString("resourceCode"), rs.getString("resourceName"),
                        rs.getString("groupCode"), rs.getLong("taskCount"),
                        rs.getLong("scheduledMinutes"), rs.getLong("allocatedQty")));
    }

    public MasterTotals equipmentMaster(KpiFilter filter) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*) AS total,
                       COALESCE(SUM(CASE WHEN NULLIF(TRIM(e.name), '') IS NOT NULL
                           AND NULLIF(TRIM(e.machine_group), '') IS NOT NULL
                           AND NULLIF(TRIM(e.max_size), '') IS NOT NULL
                           AND (e.machine_group = 'qc' OR EXISTS (
                               SELECT 1 FROM equipment_line elc WHERE elc.equipment_code = e.code))
                           THEN 1 ELSE 0 END), 0) AS complete
                FROM equipment e
                WHERE e.active = 1
                """);
        if (filter.lineCode() != null) {
            sql.append("""
                     AND EXISTS (SELECT 1 FROM equipment_line line_el
                         WHERE line_el.equipment_code = e.code AND line_el.line_code = :lineCode)
                    """);
        }
        if (filter.scope().lineRestricted()) {
            if (filter.scope().lineCodes().isEmpty()) {
                sql.append(" AND 1 = 0");
            } else {
                sql.append("""
                         AND EXISTS (SELECT 1 FROM equipment_line line_el
                             WHERE line_el.equipment_code = e.code
                             AND line_el.line_code IN (:scopeLines))
                        """);
            }
        }
        if (filter.groupCode() != null || filter.scope().personRestricted()) {
            if (filter.groupCode() != null) {
                sql.append(" AND EXISTS (SELECT 1 FROM person_equipment_qualification geq")
                        .append(" JOIN person gp ON gp.code = geq.person_code")
                        .append(" WHERE geq.equipment_code = e.code AND gp.group_code = :groupCode)");
            }
            if (filter.scope().personRestricted()) {
                sql.append(" AND EXISTS (SELECT 1 FROM person_equipment_qualification seq")
                        .append(" WHERE seq.equipment_code = e.code AND seq.person_code = :selfPerson)");
            }
        }
        return masterQuery(sql, filter);
    }

    public MasterTotals personMaster(KpiFilter filter) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*) AS total,
                       COALESCE(SUM(CASE WHEN NULLIF(TRIM(p.name), '') IS NOT NULL
                           AND p.group_code IS NOT NULL
                           AND EXISTS (SELECT 1 FROM person_equipment_qualification pqc
                               WHERE pqc.person_code = p.code)
                           THEN 1 ELSE 0 END), 0) AS complete
                FROM person p
                WHERE p.active = 1
                """);
        if (filter.groupCode() != null) {
            sql.append(" AND p.group_code = :groupCode");
        }
        KpiSqlSupport.appendPersonLineFilter(sql, filter, "p", """
                SELECT 1 FROM person_equipment_qualification line_pq
                JOIN equipment_line line_el ON line_el.equipment_code = line_pq.equipment_code
                WHERE line_pq.person_code = p.code
                """);
        return masterQuery(sql, filter);
    }

    public MasterTotals routeMaster(KpiFilter filter) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*) AS total,
                       COALESCE(SUM(CASE WHEN NULLIF(TRIM(r.product_name), '') IS NOT NULL
                           AND NULLIF(TRIM(r.label), '') IS NOT NULL
                           AND EXISTS (SELECT 1 FROM route_operation ro WHERE ro.route_code = r.code)
                           AND NOT EXISTS (
                               SELECT 1 FROM route_operation bad_ro
                               WHERE bad_ro.route_code = r.code
                                 AND (NULLIF(TRIM(bad_ro.operation_name), '') IS NULL
                                      OR NULLIF(TRIM(bad_ro.operation_group), '') IS NULL))
                           THEN 1 ELSE 0 END), 0) AS complete
                FROM process_route r
                WHERE r.active = 1
                """);
        if (filter.lineCode() != null) {
            sql.append(" AND r.line_code = :lineCode");
        }
        if (filter.scope().lineRestricted()) {
            if (filter.scope().lineCodes().isEmpty()) {
                sql.append(" AND 1 = 0");
            } else {
                sql.append(" AND r.line_code IN (:scopeLines)");
            }
        }
        if (filter.scope().personRestricted()) {
            sql.append("""
                     AND EXISTS (SELECT 1 FROM sales_order so
                         JOIN order_operation soo ON soo.order_id = so.id
                         JOIN work_report swr ON swr.order_operation_id = soo.id
                         WHERE so.route_code = r.code AND swr.person_code = :selfPerson)
                    """);
        }
        return masterQuery(sql, filter);
    }

    public boolean containsDemoOrders(KpiFilter filter) {
        KpiFilter scopeOnly = filter.scopeOnly();
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*) FROM sales_order o
                WHERE (
                    o.production_no LIKE 'DEMO-%'
                    OR (:productionPrefix <> ''
                        AND LEFT(o.production_no, CHAR_LENGTH(:productionPrefix)) = :productionPrefix)
                )
                """);
        KpiSqlSupport.appendOrderFilters(sql, scopeOnly, "o", false, false);
        if (scopeOnly.scope().personRestricted()) {
            KpiSqlSupport.appendReportedOrderExists(sql, "o");
        }
        MapSqlParameterSource params = parameters(scopeOnly)
                .addValue("productionPrefix", productionNoPrefix);
        Integer count = jdbc.queryForObject(sql.toString(), params, Integer.class);
        return count != null && count > 0;
    }

    public List<Map<String, Object>> deliveryTrend(KpiFilter filter, String granularity) {
        String period = periodExpression("d.received_at", granularity);
        StringBuilder sql = new StringBuilder("""
                SELECT %s AS period, COUNT(*) AS receivedBatchCount,
                       COALESCE(SUM(CASE WHEN d.received_at <= o.due_at THEN 1 ELSE 0 END), 0) AS onTimeBatchCount,
                       COALESCE(SUM(CASE WHEN d.received_at > o.due_at THEN 1 ELSE 0 END), 0) AS lateBatchCount,
                       COALESCE(SUM(CASE WHEN d.received_at > o.due_at
                           THEN DATEDIFF(DATE(d.received_at), DATE(o.due_at)) ELSE 0 END), 0)
                           AS lateBatchCalendarDays
                FROM delivery_batch d JOIN sales_order o ON o.id = d.order_id
                WHERE d.received_at IS NOT NULL
                """.formatted(period));
        appendFactFilters(sql, filter, "d.received_at", "o", true);
        return trendQuery(sql, filter, period);
    }

    public List<Map<String, Object>> productionTrend(KpiFilter filter, String granularity) {
        String period = periodExpression("wr.reported_at", granularity);
        StringBuilder sql = new StringBuilder("""
                SELECT %s AS period, COUNT(*) AS reportCount,
                       COALESCE(SUM(wr.good_qty), 0) AS goodQty,
                       COALESCE(SUM(wr.scrap_qty), 0) AS scrapQty,
                       COALESCE(SUM(CASE WHEN wr.ended_at IS NOT NULL
                           AND wr.ended_at <= wr.reported_at THEN 1 ELSE 0 END), 0) AS eligibleTimelyCount,
                       COALESCE(SUM(CASE WHEN wr.ended_at IS NOT NULL
                           AND wr.ended_at <= wr.reported_at
                           AND wr.reported_at <= DATE_ADD(wr.ended_at, INTERVAL 24 HOUR) THEN 1 ELSE 0 END), 0)
                           AS timelyReportCount
                FROM work_report wr
                JOIN order_operation oo ON oo.id = wr.order_operation_id
                JOIN sales_order o ON o.id = oo.order_id
                LEFT JOIN person p ON p.code = wr.person_code
                WHERE 1 = 1
                """.formatted(period));
        appendProductionFilters(sql, filter);
        if (filter.groupCode() != null) {
            sql.append(" AND p.group_code = :groupCode");
        }
        return trendQuery(sql, filter, period);
    }

    public List<Map<String, Object>> reworkTrend(KpiFilter filter, String granularity) {
        String period = periodExpression("r.created_at", granularity);
        StringBuilder sql = new StringBuilder("""
                SELECT %s AS period, COUNT(*) AS reworkTaskCount,
                       COALESCE(SUM(r.qty), 0) AS reworkQty,
                       COALESCE(SUM(r.quality_loss), 0) AS qualityLoss
                FROM rework_task r JOIN sales_order o ON o.id = r.order_id
                WHERE 1 = 1
                """.formatted(period));
        appendFactFilters(sql, filter, "r.created_at", "o", true);
        return trendQuery(sql, filter, period);
    }

    public List<Map<String, Object>> inspectionTrend(KpiFilter filter, String granularity) {
        String period = periodExpression("i.inspected_at", granularity);
        StringBuilder sql = new StringBuilder("""
                SELECT %s AS period, COUNT(*) AS inspectionCount,
                       COALESCE(SUM(CASE WHEN i.result IN
                           ('PASS','FAIL','CONDITIONAL_PASS','ACCEPT','REJECT','OK','NG') THEN 1 ELSE 0 END), 0)
                           AS conclusiveCount,
                       COALESCE(SUM(CASE WHEN i.result IN ('FAIL','REJECT','NG') THEN 1 ELSE 0 END), 0)
                           AS failedCount
                FROM inspection_record i JOIN sales_order o ON o.id = i.order_id
                WHERE 1 = 1
                """.formatted(period));
        appendFactFilters(sql, filter, "i.inspected_at", "o", true);
        return trendQuery(sql, filter, period);
    }

    public List<Map<String, Object>> outsourcingTrend(KpiFilter filter, String granularity) {
        String period = periodExpression("os.returned_at", granularity);
        StringBuilder sql = new StringBuilder("""
                SELECT %s AS period, COUNT(*) AS outsourcingReturnCount,
                       COALESCE(SUM(CASE WHEN os.expected_return_at IS NOT NULL THEN 1 ELSE 0 END), 0)
                           AS expectedReturnCount,
                       COALESCE(SUM(CASE WHEN os.expected_return_at IS NOT NULL
                           AND os.returned_at <= os.expected_return_at THEN 1 ELSE 0 END), 0)
                           AS onTimeReturnCount
                FROM outsourcing_order os JOIN sales_order o ON o.id = os.order_id
                WHERE os.returned_at IS NOT NULL
                """.formatted(period));
        appendFactFilters(sql, filter, "os.returned_at", "o", true);
        return trendQuery(sql, filter, period);
    }

    public List<Option> lineOptions(KpiFilter filter) {
        StringBuilder sql = new StringBuilder("""
                SELECT code, name FROM production_line WHERE active = 1
                """);
        if (filter.scope().lineRestricted()) {
            if (filter.scope().lineCodes().isEmpty()) {
                return List.of();
            }
            sql.append(" AND code IN (:scopeLines)");
        }
        if (filter.scope().personRestricted()) {
            sql.append("""
                     AND EXISTS (SELECT 1 FROM sales_order o
                         JOIN order_operation oo ON oo.order_id = o.id
                         JOIN work_report wr ON wr.order_operation_id = oo.id
                         WHERE o.line_code = production_line.code AND wr.person_code = :selfPerson)
                    """);
        }
        sql.append(" ORDER BY code");
        return jdbc.query(sql.toString(), parameters(filter), KpiRepository::optionMapper);
    }

    public List<Option> customerOptions(KpiFilter filter) {
        KpiFilter scopeOnly = filter.scopeOnly();
        StringBuilder sql = new StringBuilder("""
                SELECT DISTINCT o.customer_code AS code, o.customer_code AS name
                FROM sales_order o
                WHERE NULLIF(TRIM(o.customer_code), '') IS NOT NULL
                """);
        KpiSqlSupport.appendOrderFilters(sql, scopeOnly, "o", false, false);
        if (scopeOnly.scope().personRestricted()) {
            KpiSqlSupport.appendReportedOrderExists(sql, "o");
        }
        sql.append(" ORDER BY code");
        return jdbc.query(sql.toString(), parameters(scopeOnly), KpiRepository::optionMapper);
    }

    public List<Option> groupOptions(KpiFilter filter) {
        StringBuilder sql = new StringBuilder("""
                SELECT code, name FROM work_group WHERE active = 1
                """);
        if (filter.scope().personRestricted()) {
            sql.append(" AND code = (SELECT p.group_code FROM person p WHERE p.code = :selfPerson)");
        }
        if (filter.scope().lineRestricted()) {
            if (filter.scope().lineCodes().isEmpty()) {
                return List.of();
            }
            sql.append("""
                     AND EXISTS (SELECT 1 FROM person p
                         JOIN person_equipment_qualification pq ON pq.person_code = p.code
                         JOIN equipment_line el ON el.equipment_code = pq.equipment_code
                         WHERE p.group_code = work_group.code
                           AND el.line_code IN (:scopeLines))
                    """);
        }
        sql.append(" ORDER BY code");
        return jdbc.query(sql.toString(), parameters(filter), KpiRepository::optionMapper);
    }

    private StringBuilder productionFrom(boolean groupBy) {
        String select = groupBy ? """
                SELECT p.group_code AS groupCode, g.name AS groupName,
                       COALESCE(SUM(wr.good_qty), 0) AS goodQty,
                       COALESCE(SUM(wr.scrap_qty), 0) AS scrapQty,
                       COUNT(*) AS reportCount,
                       COUNT(DISTINCT wr.person_code) AS reporterCount,
                       COALESCE(SUM(wr.actual_minutes), 0) AS reportedMinutes,
                       COUNT(wr.actual_minutes) AS minuteReportCount
                """ : """
                SELECT COUNT(*) AS reportCount,
                       COALESCE(SUM(wr.good_qty), 0) AS goodQty,
                       COALESCE(SUM(wr.scrap_qty), 0) AS scrapQty,
                       COUNT(DISTINCT wr.person_code) AS reporterCount,
                       COALESCE(SUM(CASE WHEN wr.person_code IS NOT NULL THEN wr.good_qty ELSE 0 END), 0)
                           AS personGoodQty,
                       COALESCE(SUM(CASE WHEN wr.ended_at IS NOT NULL THEN 1 ELSE 0 END), 0) AS endedReportCount,
                       COALESCE(SUM(CASE WHEN wr.ended_at IS NOT NULL
                           AND wr.ended_at <= wr.reported_at THEN 1 ELSE 0 END), 0) AS eligibleTimelyCount,
                       COALESCE(SUM(CASE WHEN wr.ended_at IS NOT NULL
                           AND wr.ended_at <= wr.reported_at
                           AND wr.reported_at <= DATE_ADD(wr.ended_at, INTERVAL 24 HOUR) THEN 1 ELSE 0 END), 0)
                           AS timelyReportCount,
                       COALESCE(SUM(CASE WHEN wr.ended_at > wr.reported_at THEN 1 ELSE 0 END), 0)
                           AS invalidEndedCount,
                       COALESCE(SUM(wr.actual_minutes), 0) AS reportedMinutes,
                       COUNT(wr.actual_minutes) AS minuteReportCount
                """;
        return new StringBuilder(select).append("""
                FROM work_report wr
                JOIN order_operation oo ON oo.id = wr.order_operation_id
                JOIN sales_order o ON o.id = oo.order_id
                LEFT JOIN person p ON p.code = wr.person_code
                LEFT JOIN work_group g ON g.code = p.group_code
                WHERE 1 = 1
                """);
    }

    private void appendFactFilters(StringBuilder sql, KpiFilter filter, String dateColumn,
                                   String orderAlias, boolean groupOrderExists) {
        KpiSqlSupport.appendDateRange(sql, filter, dateColumn);
        KpiSqlSupport.appendOrderFilters(sql, filter, orderAlias, groupOrderExists);
    }

    private void appendScheduleFilters(StringBuilder sql, KpiFilter filter) {
        KpiSqlSupport.appendDateRange(sql, filter, "st.start_at");
        KpiSqlSupport.appendOrderFilters(sql, filter, "o", false, false);
    }

    private void appendProductionFilters(StringBuilder sql, KpiFilter filter) {
        KpiSqlSupport.appendDateRange(sql, filter, "wr.reported_at");
        KpiSqlSupport.appendOrderFilters(sql, filter, "o", false, false);
        if (filter.scope().personRestricted()) {
            sql.append(" AND wr.person_code = :selfPerson");
        }
    }

    private MapSqlParameterSource parameters(KpiFilter filter) {
        return KpiSqlSupport.parameters(filter);
    }

    private MasterTotals masterQuery(StringBuilder sql, KpiFilter filter) {
        return jdbc.queryForObject(sql.toString(), parameters(filter), (rs, rowNum) ->
                new MasterTotals(rs.getLong("total"), rs.getLong("complete")));
    }

    private List<Map<String, Object>> trendQuery(StringBuilder sql, KpiFilter filter, String period) {
        sql.append(" GROUP BY ").append(period).append(" ORDER BY period");
        return jdbc.queryForList(sql.toString(), parameters(filter));
    }

    private static String periodExpression(String column, String granularity) {
        return switch (granularity) {
            case "week" -> "DATE_FORMAT(DATE_SUB(DATE(" + column
                    + "), INTERVAL WEEKDAY(" + column + ") DAY), '%Y-%m-%d')";
            case "month" -> "DATE_FORMAT(" + column + ", '%Y-%m-01')";
            default -> "DATE_FORMAT(" + column + ", '%Y-%m-%d')";
        };
    }

    private static Option optionMapper(ResultSet rs, int rowNum) throws SQLException {
        return new Option(rs.getString("code"), rs.getString("name"));
    }

    private static BigDecimal decimal(ResultSet rs, String column) throws SQLException {
        BigDecimal value = rs.getBigDecimal(column);
        return value == null ? BigDecimal.ZERO : value;
    }

    public record DeliveryTotals(long receivedBatchCount, long onTimeBatchCount,
                                 long lateBatchCount, long orderCount,
                                 BigDecimal lateBatchCalendarDays,
                                 BigDecimal lateBatchElapsedDays) {
    }

    public record OrderDelayTotals(long lateOrderCount, BigDecimal lateOrderCalendarDays,
                                   long maxCalendarDays, BigDecimal lateOrderElapsedDays) {
    }

    public record ProductionTotals(long reportCount, long goodQty, long scrapQty,
                                   long reporterCount, long personGoodQty,
                                   long endedReportCount, long eligibleTimelyCount,
                                   long timelyReportCount, long invalidEndedCount,
                                   BigDecimal reportedMinutes, long minuteReportCount) {
    }

    public record GroupAggregate(String groupCode, String groupName, long goodQty, long scrapQty,
                                 long reportCount, long reporterCount,
                                 BigDecimal reportedMinutes, long minuteReportCount) {
    }

    public record ActivePersonCount(String groupCode, long activePersonCount) {
    }

    public record ReworkTotals(long taskCount, long reworkQty, BigDecimal qualityLoss,
                               long positiveLossTasks) {
    }

    public record InspectionTotals(long inspectionCount, long conclusiveCount, long failedCount,
                                   long pendingCount) {
    }

    public record OutsourcingTotals(long returnedCount, long expectedCount, long onTimeCount,
                                    long missingExpectedCount) {
    }

    public record ScheduleTotals(long taskCount, long scheduledMinutes, long allocatedQty) {
    }

    public record ResourceLoadRow(String resourceCode, String resourceName, String groupCode,
                                  long taskCount, long scheduledMinutes, long allocatedQty) {
    }

    public record MasterTotals(long total, long complete) {
    }
}
