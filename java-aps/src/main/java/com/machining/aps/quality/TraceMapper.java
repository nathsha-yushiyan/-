package com.machining.aps.quality;

import com.machining.aps.quality.TraceDtos.DeliveryInfo;
import com.machining.aps.quality.TraceDtos.LotInfo;
import com.machining.aps.quality.TraceDtos.LotOperationInfo;
import com.machining.aps.quality.TraceDtos.OperationInfo;
import com.machining.aps.quality.TraceDtos.OrderInfo;
import com.machining.aps.quality.TraceDtos.ScheduleTaskInfo;
import com.machining.aps.quality.TraceDtos.WorkReportInfo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface TraceMapper {
    String ORDER_COLUMNS = """
            id, production_no AS productionNo, customer_order_no AS customerOrderNo,
            product_name AS productName, qty, status, line_code AS lineCode,
            route_code AS routeCode, size_code AS sizeCode, order_date AS orderDate,
            ready_at AS readyAt, due_at AS dueAt, planned_due_at AS plannedDueAt,
            created_at AS createdAt
            """;

    @Select("SELECT " + ORDER_COLUMNS + " FROM sales_order WHERE id = #{orderId}")
    OrderInfo selectOrder(@Param("orderId") long orderId);

    @Select("SELECT " + ORDER_COLUMNS + " FROM sales_order WHERE production_no = #{productionNo}")
    OrderInfo selectOrderByProductionNo(@Param("productionNo") String productionNo);

    @Select("""
            SELECT id, lot_no AS lotNo, qty, completed_qty AS completedQty,
                   scrap_qty AS scrapQty, rework_qty AS reworkQty, status,
                   planned_start_at AS plannedStartAt, actual_start_at AS actualStartAt,
                   actual_end_at AS actualEndAt, created_at AS createdAt
            FROM production_lot
            WHERE order_id = #{orderId}
            ORDER BY id
            """)
    List<LotInfo> selectLots(@Param("orderId") long orderId);

    @Select("""
            SELECT id, seq_no AS seqNo, operation_name AS operationName,
                   operation_group AS operationGroup, execution_mode AS executionMode,
                   first_article_required AS firstArticleRequired,
                   inspection_required AS inspectionRequired,
                   planned_qty AS plannedQty, completed_qty AS completedQty,
                   scrap_qty AS scrapQty, status, setup_minutes AS setupMinutes,
                   unit_minutes AS unitMinutes, actual_start_at AS actualStartAt,
                   actual_end_at AS actualEndAt, actual_equipment_code AS actualEquipmentCode,
                   actual_person_code AS actualPersonCode
            FROM order_operation
            WHERE order_id = #{orderId}
            ORDER BY seq_no, id
            """)
    List<OperationInfo> selectOperations(@Param("orderId") long orderId);

    @Select("""
            SELECT lo.id, lo.lot_id AS lotId, lo.order_operation_id AS orderOperationId,
                   oo.seq_no AS seqNo, oo.operation_name AS operationName,
                   lo.planned_qty AS plannedQty, lo.completed_qty AS completedQty,
                   lo.scrap_qty AS scrapQty, lo.rework_qty AS reworkQty, lo.status,
                   lo.actual_start_at AS actualStartAt, lo.actual_end_at AS actualEndAt,
                   lo.actual_equipment_code AS actualEquipmentCode,
                   lo.actual_person_code AS actualPersonCode
            FROM lot_operation lo
            JOIN order_operation oo ON oo.id = lo.order_operation_id
            JOIN production_lot l ON l.id = lo.lot_id
            WHERE l.order_id = #{orderId}
            ORDER BY lo.lot_id, oo.seq_no, lo.id
            """)
    List<LotOperationInfo> selectLotOperations(@Param("orderId") long orderId);

    @Select("""
            SELECT st.id, st.run_id AS runId, r.published_at AS publishedAt,
                   st.lot_id AS lotId, st.order_operation_id AS orderOperationId,
                   oo.seq_no AS seqNo, st.split_no AS splitNo,
                   st.allocated_qty AS allocatedQty, st.equipment_code AS equipmentCode,
                   e.name AS equipmentName, st.person_code AS personCode,
                   p.name AS personName, st.start_at AS startAt, st.end_at AS endAt,
                   st.scheduled_minutes AS scheduledMinutes, st.unassigned,
                   st.alternative, st.frozen, st.locked
            FROM schedule_task st
            JOIN schedule_run r ON r.id = st.run_id
            JOIN order_operation oo ON oo.id = st.order_operation_id
            LEFT JOIN equipment e ON e.code = st.equipment_code
            LEFT JOIN person p ON p.code = st.person_code
            WHERE st.order_id = #{orderId}
              AND r.status = 'PUBLISHED'
              AND r.id = (
                  SELECT latest.id FROM schedule_run latest
                  WHERE latest.status = 'PUBLISHED'
                  ORDER BY COALESCE(latest.published_at, latest.created_at) DESC, latest.id DESC
                  LIMIT 1
              )
            ORDER BY st.lot_id, oo.seq_no, st.split_no, st.id
            """)
    List<ScheduleTaskInfo> selectLatestPublishedTasks(@Param("orderId") long orderId);

    @Select("""
            SELECT wr.id, wr.lot_id AS lotId, wr.lot_operation_id AS lotOperationId,
                   wr.order_operation_id AS orderOperationId, oo.seq_no AS seqNo,
                   oo.operation_name AS operationName, wr.good_qty AS goodQty,
                   wr.scrap_qty AS scrapQty, wr.defect_reason AS defectReason,
                   wr.actual_minutes AS actualMinutes, wr.equipment_code AS equipmentCode,
                   wr.person_code AS personCode, u.display_name AS reporterName,
                   wr.reported_at AS reportedAt, wr.started_at AS startedAt,
                   wr.ended_at AS endedAt
            FROM work_report wr
            JOIN order_operation oo ON oo.id = wr.order_operation_id
            LEFT JOIN app_user u ON u.id = wr.reporter_user_id
            WHERE oo.order_id = #{orderId}
            ORDER BY wr.reported_at, wr.id
            """)
    List<WorkReportInfo> selectWorkReports(@Param("orderId") long orderId);

    @Select("""
            SELECT d.id, d.lot_id AS lotId, l.lot_no AS lotNo,
                   d.delivery_no AS deliveryNo, d.qty, d.status,
                   d.planned_ship_at AS plannedShipAt, d.actual_ship_at AS actualShipAt,
                   d.received_at AS receivedAt, d.receiver, d.note, d.created_at AS createdAt
            FROM delivery_batch d
            LEFT JOIN production_lot l ON l.id = d.lot_id
            WHERE d.order_id = #{orderId}
            ORDER BY d.id
            """)
    List<DeliveryInfo> selectDeliveries(@Param("orderId") long orderId);
}
