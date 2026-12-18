package com.machining.aps.kpi;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Paginated fact details and keyset batches for CSV. The FROM clause and the
 * selected columns are chosen exclusively from {@link KpiDetailType}.
 */
@Repository
public class KpiDetailRepository {
    public static final int EXPORT_BATCH_SIZE = 1000;

    private final NamedParameterJdbcTemplate jdbc;

    public KpiDetailRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long count(KpiFilter filter, KpiDetailType type) {
        QueryParts parts = parts(type);
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) ").append(parts.from);
        appendWhere(sql, filter, type, parts);
        Long total = jdbc.queryForObject(sql.toString(), parameters(filter), Long.class);
        return total == null ? 0 : total;
    }

    public List<Map<String, Object>> page(KpiFilter filter, KpiDetailType type,
                                          int page, int size) {
        QueryParts parts = parts(type);
        StringBuilder sql = new StringBuilder("SELECT ").append(parts.select)
                .append(' ').append(parts.from);
        appendWhere(sql, filter, type, parts);
        sql.append(" ORDER BY ").append(parts.alias).append(".id DESC LIMIT :size OFFSET :offset");
        MapSqlParameterSource params = parameters(filter)
                .addValue("size", size)
                .addValue("offset", (page - 1) * size);
        return normalize(type, jdbc.queryForList(sql.toString(), params));
    }

    /**
     * Streams one keyset page at a time. The caller owns writing/flushing each
     * batch; no complete export is accumulated in heap.
     */
    public void forEachBatch(KpiFilter filter, KpiDetailType type,
                             Consumer<List<Map<String, Object>>> consumer) {
        QueryParts parts = parts(type);
        long cursor = 0;
        while (true) {
            StringBuilder sql = new StringBuilder("SELECT ").append(parts.select)
                    .append(' ').append(parts.from);
            appendWhere(sql, filter, type, parts);
            sql.append(" AND ").append(parts.alias).append(".id > :cursor");
            sql.append(" ORDER BY ").append(parts.alias).append(".id ASC LIMIT :limit");
            MapSqlParameterSource params = parameters(filter)
                    .addValue("cursor", cursor)
                    .addValue("limit", EXPORT_BATCH_SIZE);
            List<Map<String, Object>> sourceRows = jdbc.queryForList(sql.toString(), params);
            if (sourceRows.isEmpty()) {
                return;
            }
            int rowCount = sourceRows.size();
            Object lastId = sourceRows.get(rowCount - 1).get("id");
            cursor = ((Number) lastId).longValue();
            consumer.accept(normalize(type, sourceRows));
            if (rowCount < EXPORT_BATCH_SIZE) {
                return;
            }
        }
    }

    private void appendWhere(StringBuilder sql, KpiFilter filter, KpiDetailType type,
                             QueryParts parts) {
        sql.append(" WHERE 1 = 1");
        if (type == KpiDetailType.DELIVERY || type == KpiDetailType.OUTSOURCING) {
            sql.append(" AND ").append(parts.dateColumn).append(" IS NOT NULL");
        }
        KpiSqlSupport.appendDateRange(sql, filter, parts.dateColumn);
        if (type == KpiDetailType.REPORT) {
            KpiSqlSupport.appendOrderFilters(sql, filter, "o", false, false);
            if (filter.scope().personRestricted()) {
                sql.append(" AND wr.person_code = :selfPerson");
            }
            if (filter.groupCode() != null) {
                sql.append(" AND p.group_code = :groupCode");
            }
        } else {
            KpiSqlSupport.appendOrderFilters(sql, filter, "o", true);
        }
    }

    private MapSqlParameterSource parameters(KpiFilter filter) {
        return KpiSqlSupport.parameters(filter);
    }

    private List<Map<String, Object>> normalize(KpiDetailType type,
                                                List<Map<String, Object>> sourceRows) {
        List<Map<String, Object>> result = new ArrayList<>(sourceRows.size());
        for (Map<String, Object> source : sourceRows) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (KpiDtos.Column column : type.columns()) {
                String key = column.key();
                Object value = source.get(key);
                if (value instanceof Timestamp timestamp) {
                    value = timestamp.toLocalDateTime();
                } else if (value instanceof java.sql.Date date) {
                    value = date.toLocalDate();
                } else if (value instanceof LocalDateTime time) {
                    value = time;
                }
                if (("onTime".equals(key) || "timely24h".equals(key)) && value != null) {
                    value = ((Number) value).intValue() != 0;
                }
                row.put(key, value);
            }
            if (type == KpiDetailType.REPORT) {
                row.put("timely24h", KpiCalculator.timely24h(
                        (LocalDateTime) row.get("endedAt"),
                        (LocalDateTime) row.get("reportedAt")));
            } else if (type == KpiDetailType.DELIVERY) {
                LocalDateTime dueAt = (LocalDateTime) row.get("dueAt");
                LocalDateTime receivedAt = (LocalDateTime) row.get("receivedAt");
                row.put("lateCalendarDays", KpiCalculator.lateCalendarDays(dueAt, receivedAt));
                row.put("lateElapsedDays", KpiCalculator.lateElapsedDays(dueAt, receivedAt));
            }
            result.add(row);
        }
        return result;
    }

    private QueryParts parts(KpiDetailType type) {
        return switch (type) {
            case DELIVERY -> new QueryParts("d", "d.received_at", """
                    d.id, d.delivery_no AS deliveryNo, o.production_no AS productionNo,
                    o.customer_code AS customerCode, o.line_code AS lineCode, d.qty,
                    o.due_at AS dueAt, d.received_at AS receivedAt,
                    CASE WHEN d.received_at <= o.due_at THEN 1 ELSE 0 END AS onTime,
                    CASE WHEN d.received_at > o.due_at
                        THEN DATEDIFF(DATE(d.received_at), DATE(o.due_at)) ELSE 0 END AS lateCalendarDays,
                    CASE WHEN d.received_at > o.due_at
                        THEN TIMESTAMPDIFF(SECOND, o.due_at, d.received_at) / 86400.0 ELSE 0 END
                        AS lateElapsedDays,
                    d.receiver
                    """, """
                    FROM delivery_batch d
                    JOIN sales_order o ON o.id = d.order_id
                    LEFT JOIN production_lot l ON l.id = d.lot_id
                    """);
            case REPORT -> new QueryParts("wr", "wr.reported_at", """
                    wr.id, o.production_no AS productionNo, o.customer_code AS customerCode,
                    o.line_code AS lineCode, oo.operation_name AS operationName,
                    wr.person_code AS personCode, p.name AS personName,
                    p.group_code AS groupCode, wr.equipment_code AS equipmentCode,
                    wr.good_qty AS goodQty, wr.scrap_qty AS scrapQty,
                    wr.actual_minutes AS actualMinutes, wr.started_at AS startedAt,
                    wr.ended_at AS endedAt, wr.reported_at AS reportedAt,
                    CASE WHEN wr.ended_at IS NULL OR wr.ended_at > wr.reported_at THEN NULL
                         ELSE TIMESTAMPDIFF(SECOND, wr.ended_at, wr.reported_at) / 3600.0 END
                        AS reportDelayHours,
                    CASE WHEN wr.ended_at IS NULL OR wr.ended_at > wr.reported_at THEN NULL
                         WHEN wr.reported_at <= DATE_ADD(wr.ended_at, INTERVAL 24 HOUR) THEN 1
                         ELSE 0 END AS timely24h
                    """, """
                    FROM work_report wr
                    JOIN order_operation oo ON oo.id = wr.order_operation_id
                    JOIN sales_order o ON o.id = oo.order_id
                    LEFT JOIN person p ON p.code = wr.person_code
                    """);
            case REWORK -> new QueryParts("r", "r.created_at", """
                    r.id, o.production_no AS productionNo, o.customer_code AS customerCode,
                    o.line_code AS lineCode, l.lot_no AS lotNo,
                    oo.operation_name AS operationName, r.qty,
                    r.quality_loss AS qualityLoss, r.status, r.reason,
                    r.created_at AS createdAt, r.closed_at AS closedAt
                    """, """
                    FROM rework_task r
                    JOIN sales_order o ON o.id = r.order_id
                    LEFT JOIN production_lot l ON l.id = r.lot_id
                    LEFT JOIN order_operation oo ON oo.id = r.order_operation_id
                    """);
            case INSPECTION -> new QueryParts("i", "i.inspected_at", """
                    i.id, o.production_no AS productionNo, o.customer_code AS customerCode,
                    o.line_code AS lineCode, i.inspection_type AS inspectionType,
                    i.result, i.defect_reason AS defectReason, i.disposition,
                    i.inspector_person_code AS inspectorPersonCode, i.inspected_at AS inspectedAt
                    """, """
                    FROM inspection_record i
                    JOIN sales_order o ON o.id = i.order_id
                    """);
            case OUTSOURCING -> new QueryParts("os", "os.returned_at", """
                    os.id, os.outsourcing_no AS outsourcingNo, os.vendor_name AS vendorName,
                    o.production_no AS productionNo, o.customer_code AS customerCode,
                    o.line_code AS lineCode, os.qty, os.sent_at AS sentAt,
                    os.expected_return_at AS expectedReturnAt, os.returned_at AS returnedAt,
                    CASE WHEN os.expected_return_at IS NULL THEN NULL
                         WHEN os.returned_at <= os.expected_return_at THEN 1 ELSE 0 END AS onTime,
                    CASE WHEN os.expected_return_at IS NOT NULL
                              AND os.returned_at > os.expected_return_at
                        THEN DATEDIFF(DATE(os.returned_at), DATE(os.expected_return_at)) ELSE 0 END
                        AS lateCalendarDays,
                    os.status
                    """, """
                    FROM outsourcing_order os
                    JOIN sales_order o ON o.id = os.order_id
                    """);
        };
    }

    private record QueryParts(String alias, String dateColumn, String select, String from) {
    }
}
