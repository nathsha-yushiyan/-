package com.yimu.aps.report;

import com.yimu.aps.common.ApiException;
import com.yimu.aps.report.WorkReportDtos.OperationOption;
import com.yimu.aps.report.WorkReportDtos.RecentReport;
import com.yimu.aps.report.WorkReportDtos.ReportRequest;
import com.yimu.aps.report.WorkReportDtos.ReportResult;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Minimal work-report ledger; updates completed quantity on the order operation. */
@Service
public class WorkReportService {
    private final JdbcTemplate jdbcTemplate;

    public WorkReportService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(readOnly = true)
    public List<OperationOption> operations() {
        return jdbcTemplate.query("""
                SELECT oo.id AS operation_id, o.production_no, oo.seq_no,
                       oo.operation_name, oo.status, oo.planned_qty, oo.completed_qty
                FROM order_operation oo
                JOIN sales_order o ON o.id = oo.order_id
                WHERE o.status NOT IN ('CANCELLED', 'COMPLETED')
                ORDER BY o.due_at, o.id, oo.seq_no
                """, (rs, rowNum) -> new OperationOption(
                rs.getLong("operation_id"),
                rs.getString("production_no"),
                rs.getInt("seq_no"),
                rs.getString("operation_name"),
                rs.getString("status"),
                rs.getInt("planned_qty"),
                rs.getInt("completed_qty")
        ));
    }

    @Transactional(readOnly = true)
    public List<RecentReport> recent() {
        return jdbcTemplate.query("""
                SELECT w.id, o.production_no, oo.seq_no, oo.operation_name,
                       w.good_qty, w.scrap_qty, w.actual_minutes,
                       w.equipment_code, w.person_code, w.reported_at
                FROM work_report w
                JOIN order_operation oo ON oo.id = w.order_operation_id
                JOIN sales_order o ON o.id = oo.order_id
                ORDER BY w.id DESC
                LIMIT 20
                """, (rs, rowNum) -> new RecentReport(
                rs.getLong("id"),
                rs.getString("production_no"),
                rs.getInt("seq_no"),
                rs.getString("operation_name"),
                rs.getInt("good_qty"),
                rs.getInt("scrap_qty"),
                rs.getObject("actual_minutes", Double.class),
                rs.getString("equipment_code"),
                rs.getString("person_code"),
                rs.getTimestamp("reported_at").toLocalDateTime()
        ));
    }

    @Transactional
    public ReportResult submit(ReportRequest request) {
        if (request == null || request.orderOperationId() == null) {
            throw ApiException.badRequest("请选择要报工的工序");
        }
        int good = request.goodQty() == null ? 0 : request.goodQty();
        int scrap = request.scrapQty() == null ? 0 : request.scrapQty();
        if (good < 0 || scrap < 0 || good + scrap <= 0) {
            throw ApiException.badRequest("合格数量和报废数量不能为负，且至少一项大于 0");
        }
        if (request.actualMinutes() != null && request.actualMinutes() <= 0) {
            throw ApiException.badRequest("实际加工分钟数必须大于 0，或留空");
        }

        Map<String, Object> operation;
        try {
            operation = jdbcTemplate.queryForMap("""
                    SELECT planned_qty, completed_qty
                    FROM order_operation
                    WHERE id = ?
                    FOR UPDATE
                    """, request.orderOperationId());
        } catch (EmptyResultDataAccessException exc) {
            throw ApiException.badRequest("工序不存在");
        }
        int planned = ((Number) operation.get("planned_qty")).intValue();
        int completed = ((Number) operation.get("completed_qty")).intValue();
        if (good > Math.max(0, planned - completed)) {
            throw ApiException.badRequest(
                    "合格数量超过当前未完成数量（剩余 " + Math.max(0, planned - completed) + "）"
            );
        }

        LocalDateTime now = LocalDateTime.now();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO work_report (
                        order_operation_id, good_qty, scrap_qty, actual_minutes,
                        equipment_code, person_code, reporter_user_id,
                        idempotency_key, reported_at
                    ) VALUES (?, ?, ?, ?, ?, ?, NULL, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, request.orderOperationId());
            ps.setInt(2, good);
            ps.setInt(3, scrap);
            if (request.actualMinutes() == null) {
                ps.setNull(4, Types.DECIMAL);
            } else {
                ps.setDouble(4, request.actualMinutes());
            }
            setNullableString(ps, 5, request.equipmentCode());
            setNullableString(ps, 6, request.personCode());
            ps.setString(7, UUID.randomUUID().toString());
            ps.setTimestamp(8, Timestamp.valueOf(now));
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        long reportId = key == null ? 0L : key.longValue();

        int newCompleted = completed + good;
        String status = newCompleted >= planned ? "COMPLETED" : "IN_PROGRESS";
        jdbcTemplate.update("""
                UPDATE order_operation
                SET completed_qty = ?,
                    status = ?,
                    actual_start_at = COALESCE(actual_start_at, ?),
                    actual_end_at = CASE WHEN ? = 'COMPLETED' THEN ? ELSE actual_end_at END,
                    version = version + 1
                WHERE id = ?
                """, newCompleted, status, Timestamp.valueOf(now), status,
                Timestamp.valueOf(now), request.orderOperationId());

        return new ReportResult(true, reportId, newCompleted, status);
    }

    private static void setNullableString(
            PreparedStatement ps, int index, String value
    ) throws java.sql.SQLException {
        String normalized = value == null || value.isBlank() ? null : value.trim();
        if (normalized == null) {
            ps.setNull(index, Types.VARCHAR);
        } else {
            ps.setString(index, normalized);
        }
    }
}
