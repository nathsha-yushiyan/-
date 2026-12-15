package com.yimu.aps.report;

import com.yimu.aps.report.ReportDtos.OperationView;
import com.yimu.aps.report.ReportPersistence.LockedOperation;
import com.yimu.aps.report.ReportPersistence.ReportRow;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface ReportMapper {
    @Select("""
            SELECT oo.id, oo.order_id AS orderId, oo.seq_no AS seqNo,
                   oo.planned_qty AS plannedQty, oo.completed_qty AS completedQty,
                   oo.scrap_qty AS scrapQty, oo.status, o.status AS orderStatus,
                   (SELECT MAX(oo2.seq_no) FROM order_operation oo2 WHERE oo2.order_id = oo.order_id)
                       AS lastSeqNo
            FROM order_operation oo
            JOIN sales_order o ON o.id = oo.order_id
            WHERE oo.id = #{operationId}
            FOR UPDATE
            """)
    LockedOperation lockOperation(@Param("operationId") long operationId);

    @Select("""
            SELECT id, order_operation_id AS operationId, good_qty AS goodQty,
                   scrap_qty AS scrapQty, actual_minutes AS actualMinutes,
                   equipment_code AS equipmentCode, person_code AS personCode,
                   reporter_user_id AS reporterUserId, reported_at AS reportedAt,
                   idempotency_key AS idempotencyKey
            FROM work_report
            WHERE idempotency_key = #{key}
            """)
    ExistingReport findIdempotency(@Param("key") String key);

    @Insert("""
            INSERT INTO work_report
                (order_operation_id, good_qty, scrap_qty, actual_minutes,
                 equipment_code, person_code, reporter_user_id, idempotency_key, reported_at)
            VALUES
                (#{operationId}, #{goodQty}, #{scrapQty}, #{actualMinutes},
                 #{equipmentCode}, #{personCode}, #{reporterUserId}, #{idempotencyKey}, #{reportedAt})
            """)
    int insertReport(@Param("operationId") long operationId,
                     @Param("goodQty") int goodQty,
                     @Param("scrapQty") int scrapQty,
                     @Param("actualMinutes") java.math.BigDecimal actualMinutes,
                     @Param("equipmentCode") String equipmentCode,
                     @Param("personCode") String personCode,
                     @Param("reporterUserId") long reporterUserId,
                     @Param("idempotencyKey") String idempotencyKey,
                     @Param("reportedAt") LocalDateTime reportedAt);

    @Select("SELECT LAST_INSERT_ID()")
    long lastInsertId();

    @Update("""
            UPDATE order_operation
            SET completed_qty = completed_qty + #{goodQty},
                scrap_qty = scrap_qty + #{scrapQty},
                status = #{status},
                actual_start_at = COALESCE(actual_start_at, #{now}),
                actual_end_at = #{actualEndAt},
                actual_equipment_code = COALESCE(actual_equipment_code, #{equipmentCode}),
                actual_person_code = COALESCE(actual_person_code, #{personCode}),
                version = version + 1
            WHERE id = #{operationId}
            """)
    int updateProgress(@Param("operationId") long operationId,
                       @Param("goodQty") int goodQty,
                       @Param("scrapQty") int scrapQty,
                       @Param("status") String status,
                       @Param("actualEndAt") LocalDateTime actualEndAt,
                       @Param("equipmentCode") String equipmentCode,
                       @Param("personCode") String personCode,
                       @Param("now") LocalDateTime now);

    @Update("""
            UPDATE sales_order
            SET status = #{status}, version = version + 1
            WHERE id = #{orderId}
            """)
    int updateOrderStatus(@Param("orderId") long orderId, @Param("status") String status);

    @Select("""
            SELECT COUNT(*) FROM equipment WHERE code = #{code} AND active = 1
            """)
    int activeEquipment(@Param("code") String code);

    @Select("""
            SELECT COUNT(*)
            FROM person_equipment_qualification
            WHERE person_code = #{personCode} AND equipment_code = #{equipmentCode}
            """)
    int qualified(@Param("personCode") String personCode,
                  @Param("equipmentCode") String equipmentCode);

    @Select("""
            <script>
            SELECT oo.id, oo.order_id AS orderId, o.production_no AS productionNo,
                   o.customer_order_no AS customerOrderNo, o.product_name AS productName,
                   oo.seq_no AS seqNo,
                   (SELECT MAX(oo2.seq_no) FROM order_operation oo2
                    WHERE oo2.order_id = oo.order_id) AS lastSeqNo,
                   oo.operation_name AS operationName, oo.operation_group AS operationGroup,
                   oo.planned_qty AS plannedQty, oo.completed_qty AS completedQty,
                   oo.scrap_qty AS scrapQty, oo.planned_qty - oo.completed_qty AS remainingQty,
                   oo.status, o.status AS orderStatus, o.due_at AS dueAt,
                   oo.actual_start_at AS actualStartAt, oo.actual_end_at AS actualEndAt,
                   oo.actual_equipment_code AS actualEquipmentCode,
                   oo.actual_person_code AS actualPersonCode
            FROM order_operation oo
            JOIN sales_order o ON o.id = oo.order_id
            <where>
                o.status &lt;&gt; 'CANCELLED'
                <if test="orderId != null">AND oo.order_id = #{orderId}</if>
                <if test="!includeCompleted">AND oo.status &lt;&gt; 'COMPLETED'</if>
                <if test="keyword != null and keyword != ''">
                    AND (o.production_no LIKE CONCAT('%', #{keyword}, '%')
                         OR o.customer_order_no LIKE CONCAT('%', #{keyword}, '%')
                         OR o.product_name LIKE CONCAT('%', #{keyword}, '%')
                         OR oo.operation_name LIKE CONCAT('%', #{keyword}, '%'))
                </if>
            </where>
            ORDER BY o.due_at, o.id, oo.seq_no
            LIMIT #{limit}
            </script>
            """)
    List<OperationView> selectOperations(@Param("orderId") Long orderId,
                                         @Param("keyword") String keyword,
                                         @Param("includeCompleted") boolean includeCompleted,
                                         @Param("limit") int limit);

    @Select("""
            <script>
            SELECT wr.id, wr.order_operation_id AS operationId, oo.order_id AS orderId,
                   o.production_no AS productionNo, o.customer_order_no AS customerOrderNo,
                   oo.seq_no AS seqNo, oo.operation_name AS operationName,
                   wr.good_qty AS goodQty, wr.scrap_qty AS scrapQty,
                   wr.actual_minutes AS actualMinutes,
                   wr.equipment_code AS equipmentCode, e.name AS equipmentName,
                   wr.person_code AS personCode, p.name AS personName,
                   wr.reporter_user_id AS reporterUserId, u.display_name AS reporterName,
                   wr.reported_at AS reportedAt, wr.idempotency_key AS idempotencyKey
            FROM work_report wr
            JOIN order_operation oo ON oo.id = wr.order_operation_id
            JOIN sales_order o ON o.id = oo.order_id
            LEFT JOIN equipment e ON e.code = wr.equipment_code
            LEFT JOIN person p ON p.code = wr.person_code
            LEFT JOIN app_user u ON u.id = wr.reporter_user_id
            <where>
                <if test="orderId != null">AND oo.order_id = #{orderId}</if>
            </where>
            ORDER BY wr.id DESC
            LIMIT #{limit}
            </script>
            """)
    List<ReportRow> selectReports(@Param("orderId") Long orderId, @Param("limit") int limit);

    @Select("""
            SELECT wr.id, wr.order_operation_id AS operationId, oo.order_id AS orderId,
                   o.production_no AS productionNo, o.customer_order_no AS customerOrderNo,
                   oo.seq_no AS seqNo, oo.operation_name AS operationName,
                   wr.good_qty AS goodQty, wr.scrap_qty AS scrapQty,
                   wr.actual_minutes AS actualMinutes,
                   wr.equipment_code AS equipmentCode, e.name AS equipmentName,
                   wr.person_code AS personCode, p.name AS personName,
                   wr.reporter_user_id AS reporterUserId, u.display_name AS reporterName,
                   wr.reported_at AS reportedAt, wr.idempotency_key AS idempotencyKey
            FROM work_report wr
            JOIN order_operation oo ON oo.id = wr.order_operation_id
            JOIN sales_order o ON o.id = oo.order_id
            LEFT JOIN equipment e ON e.code = wr.equipment_code
            LEFT JOIN person p ON p.code = wr.person_code
            LEFT JOIN app_user u ON u.id = wr.reporter_user_id
            WHERE wr.id = #{id}
            """)
    ReportRow selectReport(@Param("id") long id);

    record ExistingReport(long id, long operationId, int goodQty, int scrapQty,
                          java.math.BigDecimal actualMinutes, String equipmentCode,
                          String personCode, Long reporterUserId, String idempotencyKey) {
    }
}
