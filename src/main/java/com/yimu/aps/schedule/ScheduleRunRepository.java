package com.yimu.aps.schedule;

import com.yimu.aps.schedule.ScheduleInputFactory.OperationKey;
import com.yimu.aps.schedule.ScheduleModels.ScheduleResult;
import com.yimu.aps.schedule.ScheduleModels.ScheduledTask;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.List;
import java.util.Map;

/** Persists one schedule run and its task rows in the existing MySQL schema. */
@Repository
public class ScheduleRunRepository {
    private final JdbcTemplate jdbcTemplate;

    public ScheduleRunRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public long save(
            ScheduleResult result,
            Map<OperationKey, Long> operationIds,
            String triggerType,
            String parametersJson,
            String metricsJson
    ) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO schedule_run (
                        parent_run_id, trigger_type, status, baseline,
                        parameters_json, metrics_json, note, created_by
                    ) VALUES (NULL, ?, 'PUBLISHED', 1, ?, ?, ?, NULL)
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, triggerType);
            statement.setString(2, parametersJson);
            statement.setString(3, metricsJson);
            statement.setString(4, "Java + MySQL 排产演示：" + triggerType);
            return statement;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("schedule_run 未返回主键");
        }
        long runId = key.longValue();

        List<ScheduledTask> tasks = result.tasks();
        jdbcTemplate.batchUpdate("""
                INSERT INTO schedule_task (
                    run_id, order_id, order_operation_id, equipment_code, person_code,
                    start_at, end_at, standard_minutes, scheduled_minutes, order_qty,
                    preferred, alternative, unassigned, locked
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, new org.springframework.jdbc.core.BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int index) throws java.sql.SQLException {
                ScheduledTask task = tasks.get(index);
                Long operationId = operationIds.get(
                        new OperationKey(task.orderId(), task.opIndex())
                );
                if (operationId == null) {
                    throw new IllegalStateException(
                            "缺少 order_operation_id：" + task.orderId() + "/" + task.opIndex()
                    );
                }
                ps.setLong(1, runId);
                ps.setLong(2, task.orderId());
                ps.setLong(3, operationId);
                ps.setString(4, task.machineCode());
                ps.setString(5, task.personCode());
                setTimestamp(ps, 6, task.startAt());
                setTimestamp(ps, 7, task.endAt());
                ps.setInt(8, task.standardDurationMinutes());
                ps.setInt(9, task.durationMinutes());
                ps.setInt(10, task.qty());
                ps.setInt(11, task.preferred() ? 1 : 0);
                ps.setInt(12, task.alternative() ? 1 : 0);
                ps.setInt(13, task.unassigned() ? 1 : 0);
                ps.setInt(14, task.locked() ? 1 : 0);
            }

            @Override
            public int getBatchSize() {
                return tasks.size();
            }
        });
        return runId;
    }

    public List<ScheduleHistoryDtos.RunSummary> findRecentRuns() {
        return jdbcTemplate.query("""
                SELECT r.id, r.trigger_type, r.status, r.baseline, r.created_at,
                       (SELECT COUNT(*) FROM schedule_task t WHERE t.run_id = r.id) AS task_count,
                       (SELECT COUNT(*) FROM schedule_task t
                        WHERE t.run_id = r.id AND t.start_at IS NULL) AS unassigned_count
                FROM schedule_run r
                ORDER BY r.id DESC
                LIMIT 20
                """, (rs, rowNum) -> new ScheduleHistoryDtos.RunSummary(
                rs.getLong("id"),
                rs.getString("trigger_type"),
                rs.getString("status"),
                rs.getBoolean("baseline"),
                rs.getTimestamp("created_at").toLocalDateTime(),
                rs.getInt("task_count"),
                rs.getInt("unassigned_count")
        ));
    }

    public ScheduleHistoryDtos.RunDetail findRunDetail(long runId) {
        List<ScheduleHistoryDtos.RunSummary> runs = jdbcTemplate.query("""
                SELECT id, trigger_type, status, baseline, created_at
                FROM schedule_run WHERE id = ?
                """, (rs, rowNum) -> new ScheduleHistoryDtos.RunSummary(
                rs.getLong("id"), rs.getString("trigger_type"), rs.getString("status"),
                rs.getBoolean("baseline"), rs.getTimestamp("created_at").toLocalDateTime(),
                0, 0
        ), runId);
        if (runs.isEmpty()) {
            return null;
        }
        ScheduleHistoryDtos.RunSummary run = runs.getFirst();

        List<ScheduleDtos.TaskView> tasks = jdbcTemplate.query("""
                SELECT t.order_id, o.production_no, oo.seq_no, oo.operation_name,
                       oo.operation_group, t.equipment_code, t.person_code,
                       t.start_at, t.end_at, t.scheduled_minutes, t.order_qty,
                       t.preferred, t.alternative, t.unassigned, t.locked
                FROM schedule_task t
                JOIN sales_order o ON o.id = t.order_id
                JOIN order_operation oo ON oo.id = t.order_operation_id
                WHERE t.run_id = ?
                ORDER BY t.order_id, oo.seq_no, t.id
                """, (rs, rowNum) -> new ScheduleDtos.TaskView(
                rs.getLong("order_id"),
                rs.getString("production_no"),
                Math.max(0, rs.getInt("seq_no") - 1),
                rs.getString("operation_name"),
                rs.getString("operation_group"),
                rs.getString("equipment_code"),
                rs.getString("person_code"),
                nullableDateTime(rs, "start_at"),
                nullableDateTime(rs, "end_at"),
                rs.getInt("scheduled_minutes"),
                rs.getInt("order_qty"),
                rs.getBoolean("preferred"),
                rs.getBoolean("alternative"),
                rs.getBoolean("unassigned"),
                rs.getBoolean("locked")
        ), runId);
        return new ScheduleHistoryDtos.RunDetail(
                run.id(), run.triggerType(), run.createdAt(), tasks
        );
    }

    private static java.time.LocalDateTime nullableDateTime(
            java.sql.ResultSet rs, String column
    ) throws java.sql.SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toLocalDateTime();
    }

    private static void setTimestamp(
            PreparedStatement statement,
            int index,
            java.time.LocalDateTime value
    ) throws java.sql.SQLException {
        if (value == null) {
            statement.setNull(index, Types.TIMESTAMP);
        } else {
            statement.setTimestamp(index, Timestamp.valueOf(value));
        }
    }
}
