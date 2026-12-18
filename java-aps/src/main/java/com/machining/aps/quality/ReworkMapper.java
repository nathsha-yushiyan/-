package com.machining.aps.quality;

import com.machining.aps.quality.QualityMapper.LotOperationRow;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface ReworkMapper {
    @Select("SELECT route_code FROM sales_order WHERE id = #{orderId}")
    String selectOrderRouteCode(@Param("orderId") long orderId);

    @Select("SELECT COUNT(*) FROM process_route WHERE code = #{routeCode}")
    int countRoute(@Param("routeCode") String routeCode);

    @Select("""
            SELECT wr.id, wr.order_operation_id AS orderOperationId, wr.lot_id AS lotId,
                   wr.lot_operation_id AS lotOperationId, wr.good_qty AS goodQty,
                   wr.scrap_qty AS scrapQty
            FROM work_report wr WHERE wr.id = #{reportId}
            """)
    SourceReportRow findSourceReport(@Param("reportId") long reportId);

    @Select("""
            SELECT COALESCE(SUM(qty), 0) FROM rework_task
            WHERE source_report_id = #{reportId} AND status <> 'CANCELLED'
            """)
    int sumActiveQtyBySourceReport(@Param("reportId") long reportId);

    @Select("""
            SELECT id, lot_id AS lotId, order_operation_id AS orderOperationId,
                   planned_qty AS plannedQty, completed_qty AS completedQty,
                   scrap_qty AS scrapQty, rework_qty AS reworkQty, status
            FROM lot_operation WHERE id = #{lotOperationId} FOR UPDATE
            """)
    LotOperationRow lockLotOperation(@Param("lotOperationId") long lotOperationId);

    @Insert("""
            INSERT INTO rework_task
                (order_id, lot_id, order_operation_id, source_report_id, request_key,
                 quality_inspection_id, production_no, reason, qty, quality_loss, route_code,
                 setup_minutes, unit_minutes, status, created_by)
            VALUES
                (#{orderId}, #{lotId}, #{orderOperationId}, #{sourceReportId}, #{requestKey},
                 #{qualityInspectionId}, #{productionNo}, #{reason}, #{qty}, #{qualityLoss},
                 #{routeCode}, #{setupMinutes}, #{unitMinutes}, #{status}, #{createdBy})
            """)
    int insertRework(@Param("orderId") long orderId,
                     @Param("lotId") long lotId,
                     @Param("orderOperationId") long orderOperationId,
                     @Param("sourceReportId") Long sourceReportId,
                     @Param("requestKey") String requestKey,
                     @Param("qualityInspectionId") Long qualityInspectionId,
                     @Param("productionNo") String productionNo,
                     @Param("reason") String reason,
                     @Param("qty") int qty,
                     @Param("qualityLoss") BigDecimal qualityLoss,
                     @Param("routeCode") String routeCode,
                     @Param("setupMinutes") BigDecimal setupMinutes,
                     @Param("unitMinutes") BigDecimal unitMinutes,
                     @Param("status") String status,
                     @Param("createdBy") Long createdBy);

    @Select("""
            SELECT id FROM rework_task
            WHERE quality_inspection_id = #{inspectionId} AND status <> 'CANCELLED'
            """)
    Long selectActiveIdByInspection(@Param("inspectionId") long inspectionId);

    @Update("""
            UPDATE rework_task
            SET qty = #{qty}, quality_loss = #{qualityLoss}, route_code = #{routeCode},
                setup_minutes = #{setupMinutes}, unit_minutes = #{unitMinutes},
                reason = #{reason},
                status = 'OPEN', confirmed_by = #{userId}, confirmed_at = #{now}
            WHERE id = #{id} AND status = 'SUGGESTED'
            """)
    int confirmSuggestion(@Param("id") long id,
                          @Param("qty") int qty,
                          @Param("qualityLoss") BigDecimal qualityLoss,
                          @Param("routeCode") String routeCode,
                          @Param("setupMinutes") BigDecimal setupMinutes,
                          @Param("unitMinutes") BigDecimal unitMinutes,
                          @Param("reason") String reason,
                          @Param("userId") Long userId,
                          @Param("now") LocalDateTime now);

    @Select("SELECT LAST_INSERT_ID()")
    long lastInsertId();

    @Update("""
            UPDATE lot_operation
            SET rework_qty = rework_qty + #{qty}, version = version + 1
            WHERE id = #{lotOperationId}
            """)
    int incrementLotReworkQty(@Param("lotOperationId") long lotOperationId,
                              @Param("qty") int qty);

    @Update("""
            UPDATE lot_operation
            SET rework_qty = rework_qty - #{qty}, version = version + 1
            WHERE id = #{lotOperationId} AND rework_qty >= #{qty}
            """)
    int decrementLotReworkQty(@Param("lotOperationId") long lotOperationId,
                              @Param("qty") int qty);

    String REWORK_SELECT = """
            SELECT r.id, r.order_id AS orderId, r.production_no AS productionNo,
                   r.lot_id AS lotId, l.lot_no AS lotNo,
                   r.order_operation_id AS orderOperationId,
                   lo.id AS lotOperationId, r.source_report_id AS sourceReportId,
                   r.quality_inspection_id AS qualityInspectionId,
                   r.confirmed_by AS confirmedBy, r.confirmed_at AS confirmedAt,
                   r.reason, r.qty, r.quality_loss AS qualityLoss,
                   r.route_code AS routeCode, r.setup_minutes AS setupMinutes,
                   r.unit_minutes AS unitMinutes, r.status, r.created_by AS createdBy,
                   r.created_at AS createdAt, r.closed_at AS closedAt
            FROM rework_task r
            LEFT JOIN production_lot l ON l.id = r.lot_id
            LEFT JOIN lot_operation lo ON lo.lot_id = r.lot_id
                AND lo.order_operation_id = r.order_operation_id
            """;

    @Select(REWORK_SELECT + " WHERE r.id = #{id}")
    ReworkRow selectRework(@Param("id") long id);

    @Select(REWORK_SELECT + " WHERE r.created_by = #{userId} AND r.request_key = #{requestKey}")
    ReworkRow selectByRequestKey(@Param("userId") long userId,
                                 @Param("requestKey") String requestKey);

    @Select(REWORK_SELECT + " WHERE r.id = #{id} FOR UPDATE")
    ReworkRow lockRework(@Param("id") long id);

    @Select("""
            <script>
            """ + REWORK_SELECT + """
            <where>
                <if test="orderId != null">r.order_id = #{orderId}</if>
                <if test="lotId != null">AND r.lot_id = #{lotId}</if>
                <if test="status != null and status != ''">AND r.status = #{status}</if>
                <if test="productionNo != null and productionNo != ''">
                    AND r.production_no LIKE CONCAT('%', #{productionNo}, '%')
                </if>
            </where>
            ORDER BY r.id DESC
            LIMIT #{limit}
            </script>
            """)
    List<ReworkRow> searchRework(@Param("orderId") Long orderId,
                                 @Param("lotId") Long lotId,
                                 @Param("status") String status,
                                 @Param("productionNo") String productionNo,
                                 @Param("limit") int limit);

    @Update("""
            UPDATE rework_task
            SET status = #{nextStatus},
                closed_at = CASE
                    WHEN #{nextStatus} IN ('CLOSED', 'CANCELLED') THEN #{now}
                    ELSE NULL
                END
            WHERE id = #{id} AND status = #{expectedStatus}
            """)
    int updateStatus(@Param("id") long id,
                     @Param("expectedStatus") String expectedStatus,
                     @Param("nextStatus") String nextStatus,
                     @Param("now") LocalDateTime now);

    record SourceReportRow(long id, long orderOperationId, Long lotId,
                           Long lotOperationId, int goodQty, int scrapQty) {
    }

    record ReworkRow(long id, long orderId, String productionNo, Long lotId, String lotNo,
                     long orderOperationId, Long lotOperationId, Long sourceReportId,
                     Long qualityInspectionId, Long confirmedBy, LocalDateTime confirmedAt,
                     String reason, int qty,
                     BigDecimal qualityLoss, String routeCode, BigDecimal setupMinutes,
                     BigDecimal unitMinutes, String status, Long createdBy,
                     LocalDateTime createdAt, LocalDateTime closedAt) {
    }
}
