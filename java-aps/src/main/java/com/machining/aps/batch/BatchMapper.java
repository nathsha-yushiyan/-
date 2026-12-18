package com.machining.aps.batch;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface BatchMapper {
    @Select("SELECT id FROM sales_order WHERE id = #{orderId} FOR UPDATE")
    Long lockOrder(@Param("orderId") long orderId);

    @Select("SELECT COUNT(*) FROM sales_order WHERE id = #{orderId}")
    int countOrder(@Param("orderId") long orderId);

    @Select("""
            SELECT l.id, l.order_id AS orderId, o.production_no AS productionNo,
                   l.lot_no AS lotNo, l.qty, l.completed_qty AS completedQty,
                   l.scrap_qty AS scrapQty, l.rework_qty AS reworkQty, l.status,
                   l.planned_start_at AS plannedStartAt,
                   l.actual_start_at AS actualStartAt, l.actual_end_at AS actualEndAt
            FROM production_lot l
            JOIN sales_order o ON o.id = l.order_id
            WHERE l.order_id = #{orderId}
            ORDER BY l.id
            """)
    List<LotRow> selectLots(@Param("orderId") long orderId);

    @Select("""
            SELECT l.id, l.order_id AS orderId, o.production_no AS productionNo,
                   l.lot_no AS lotNo, l.qty, l.completed_qty AS completedQty,
                   l.scrap_qty AS scrapQty, l.rework_qty AS reworkQty, l.status,
                   l.planned_start_at AS plannedStartAt,
                   l.actual_start_at AS actualStartAt, l.actual_end_at AS actualEndAt
            FROM production_lot l
            JOIN sales_order o ON o.id = l.order_id
            WHERE l.id = #{lotId}
            """)
    LotRow selectLot(@Param("lotId") long lotId);

    @Select("""
            SELECT l.id, l.order_id AS orderId, o.production_no AS productionNo,
                   l.lot_no AS lotNo, l.qty, l.completed_qty AS completedQty,
                   l.scrap_qty AS scrapQty, l.rework_qty AS reworkQty, l.status,
                   l.planned_start_at AS plannedStartAt,
                   l.actual_start_at AS actualStartAt, l.actual_end_at AS actualEndAt
            FROM production_lot l
            JOIN sales_order o ON o.id = l.order_id
            WHERE l.id = #{lotId}
            FOR UPDATE
            """)
    LotRow lockLot(@Param("lotId") long lotId);

    @Select("""
            SELECT lo.id, lo.order_operation_id AS orderOperationId, oo.seq_no AS seqNo,
                   oo.operation_name AS operationName, oo.operation_group AS operationGroup,
                   lo.planned_qty AS plannedQty, lo.completed_qty AS completedQty,
                   lo.scrap_qty AS scrapQty, lo.rework_qty AS reworkQty, lo.status,
                   lo.locked, lo.actual_start_at AS actualStartAt,
                   lo.actual_end_at AS actualEndAt,
                   lo.actual_equipment_code AS actualEquipmentCode,
                   lo.actual_person_code AS actualPersonCode
            FROM lot_operation lo
            JOIN order_operation oo ON oo.id = lo.order_operation_id
            WHERE lo.lot_id = #{lotId}
            ORDER BY oo.seq_no, oo.id
            """)
    List<BatchDtos.LotOperationView> selectLotOperations(@Param("lotId") long lotId);

    @Select("SELECT lot_no FROM production_lot WHERE order_id = #{orderId}")
    List<String> selectLotNos(@Param("orderId") long orderId);

    @Select("SELECT COALESCE(SUM(qty), 0) FROM production_lot WHERE order_id = #{orderId}")
    int sumLotQty(@Param("orderId") long orderId);

    @Select("SELECT qty FROM sales_order WHERE id = #{orderId}")
    int selectOrderQty(@Param("orderId") long orderId);

    @Select("SELECT COUNT(*) FROM order_operation WHERE order_id = #{orderId}")
    int countOrderOperations(@Param("orderId") long orderId);

    @Select("""
            SELECT COUNT(*) FROM lot_operation lo
            WHERE lo.lot_id = #{lotId}
              AND lo.completed_qty > #{remainingQty}
            """)
    int countCompletedAbove(@Param("lotId") long lotId,
                            @Param("remainingQty") int remainingQty);

    @Insert("""
            INSERT INTO production_lot (order_id, lot_no, qty, status)
            VALUES (#{orderId}, #{lotNo}, #{qty}, 'PENDING')
            """)
    int insertLot(@Param("orderId") long orderId,
                  @Param("lotNo") String lotNo,
                  @Param("qty") int qty);

    @Select("SELECT LAST_INSERT_ID()")
    long lastInsertId();

    @Insert("""
            INSERT INTO lot_operation (lot_id, order_operation_id, planned_qty)
            SELECT #{lotId}, oo.id, #{qty}
            FROM order_operation oo
            WHERE oo.order_id = #{orderId}
            ORDER BY oo.seq_no, oo.id
            """)
    int insertLotOperations(@Param("lotId") long lotId,
                            @Param("orderId") long orderId,
                            @Param("qty") int qty);

    @Update("""
            UPDATE production_lot
            SET qty = qty - #{moveQty},
                status = CASE WHEN qty - #{moveQty} = 0 THEN 'PENDING' ELSE status END
            WHERE id = #{lotId}
            """)
    int reduceLotQty(@Param("lotId") long lotId, @Param("moveQty") int moveQty);

    @Update("""
            UPDATE lot_operation
            SET planned_qty = planned_qty - #{moveQty},
                version = version + 1
            WHERE lot_id = #{lotId}
            """)
    int reduceLotOperationQty(@Param("lotId") long lotId, @Param("moveQty") int moveQty);

    @Update("UPDATE production_lot SET qty = #{qty} WHERE order_id = #{orderId}")
    int setOrderLotQty(@Param("orderId") long orderId, @Param("qty") int qty);

    @Update("""
            UPDATE lot_operation lo
            JOIN production_lot l ON l.id = lo.lot_id
            SET lo.planned_qty = #{qty}, lo.version = lo.version + 1
            WHERE l.order_id = #{orderId}
            """)
    int setOrderLotOperationQty(@Param("orderId") long orderId, @Param("qty") int qty);

    @Select("""
            <script>
            SELECT d.id, d.order_id AS orderId, d.lot_id AS lotId,
                   d.delivery_no AS deliveryNo, d.qty,
                   d.planned_ship_at AS plannedShipAt,
                   d.actual_ship_at AS actualShipAt, d.received_at AS receivedAt,
                   d.receiver, d.status, d.note
            FROM delivery_batch d
            JOIN sales_order o ON o.id = d.order_id
            <where>
                <if test="orderId != null">AND d.order_id = #{orderId}</if>
                <if test="restrictLines">
                    <choose>
                        <when test="lineCodes != null and lineCodes.size() > 0">
                            AND o.line_code IN
                            <foreach collection="lineCodes" item="lineCode" open="(" separator="," close=")">
                                #{lineCode}
                            </foreach>
                        </when>
                        <otherwise>AND 1 = 0</otherwise>
                    </choose>
                </if>
                <if test="createdBy != null">AND d.created_by = #{createdBy}</if>
            </where>
            ORDER BY d.order_id, d.id
            </script>
            """)
    List<BatchDtos.DeliveryView> selectDeliveries(@Param("orderId") Long orderId,
                                                  @Param("restrictLines") boolean restrictLines,
                                                  @Param("lineCodes") java.util.Set<String> lineCodes,
                                                  @Param("createdBy") Long createdBy);

    @Select("SELECT COALESCE(SUM(qty), 0) FROM delivery_batch WHERE order_id = #{orderId}")
    int sumDeliveryQty(@Param("orderId") long orderId);

    @Select("""
            SELECT d.id, d.order_id AS orderId, o.line_code AS lineCode,
                   d.created_by AS createdBy, d.status
            FROM delivery_batch d
            JOIN sales_order o ON o.id = d.order_id
            WHERE d.id = #{id}
            """)
    DeliveryAccessRow selectDeliveryAccess(@Param("id") long id);

    @Select("""
            SELECT d.id, d.order_id AS orderId, d.lot_id AS lotId,
                   d.delivery_no AS deliveryNo, d.qty,
                   d.planned_ship_at AS plannedShipAt,
                   d.actual_ship_at AS actualShipAt, d.received_at AS receivedAt,
                   d.receiver, d.status, d.note
            FROM delivery_batch d
            WHERE d.id = #{id}
            FOR UPDATE
            """)
    BatchDtos.DeliveryView lockDelivery(@Param("id") long id);

    @Select("SELECT delivery_no FROM delivery_batch WHERE order_id = #{orderId}")
    List<String> selectDeliveryNos(@Param("orderId") long orderId);

    @Insert("""
            INSERT INTO delivery_batch
                (order_id, lot_id, delivery_no, qty, planned_ship_at, status, note, created_by)
            VALUES
                (#{orderId}, #{lotId}, #{deliveryNo}, #{qty}, #{plannedShipAt},
                 'PLANNED', #{note}, #{createdBy})
            """)
    int insertDelivery(@Param("orderId") long orderId,
                       @Param("lotId") Long lotId,
                       @Param("deliveryNo") String deliveryNo,
                       @Param("qty") int qty,
                       @Param("plannedShipAt") LocalDateTime plannedShipAt,
                       @Param("note") String note,
                       @Param("createdBy") Long createdBy);

    @Update("""
            UPDATE delivery_batch
            SET status = 'SHIPPED', actual_ship_at = #{actualShipAt},
                note = COALESCE(#{note}, note)
            WHERE id = #{id}
            """)
    int markShipped(@Param("id") long id,
                    @Param("actualShipAt") LocalDateTime actualShipAt,
                    @Param("note") String note);

    @Update("""
            UPDATE delivery_batch
            SET status = 'RECEIVED', received_at = #{receivedAt},
                receiver = COALESCE(#{receiver}, receiver)
            WHERE id = #{id}
            """)
    int markReceived(@Param("id") long id,
                     @Param("receivedAt") LocalDateTime receivedAt,
                     @Param("receiver") String receiver);

    record LotRow(long id, long orderId, String productionNo, String lotNo, int qty,
                  int completedQty, int scrapQty, int reworkQty, String status,
                  LocalDateTime plannedStartAt, LocalDateTime actualStartAt,
                  LocalDateTime actualEndAt) {
    }

    record DeliveryAccessRow(long id, long orderId, String lineCode, Long createdBy,
                             String status) {
    }
}
