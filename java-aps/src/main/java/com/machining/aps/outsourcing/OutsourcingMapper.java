package com.machining.aps.outsourcing;

import com.machining.aps.outsourcing.OutsourcingDtos.EventView;
import com.machining.aps.outsourcing.OutsourcingDtos.VendorView;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface OutsourcingMapper {
    @Select("""
            <script>
            SELECT id, name, contact, phone, default_lead_days AS defaultLeadDays,
                   active, created_at AS createdAt
            FROM outsourcing_vendor
            <where>
                <if test="includeInactive == false">active = 1</if>
                <if test="keyword != null and keyword != ''">
                    AND (name LIKE CONCAT('%', #{keyword}, '%')
                         OR contact LIKE CONCAT('%', #{keyword}, '%')
                         OR phone LIKE CONCAT('%', #{keyword}, '%'))
                </if>
            </where>
            ORDER BY active DESC, name
            </script>
            """)
    List<VendorView> selectVendors(@Param("includeInactive") boolean includeInactive,
                                   @Param("keyword") String keyword);

    @Select("""
            SELECT id, name, contact, phone, default_lead_days AS defaultLeadDays,
                   active, created_at AS createdAt
            FROM outsourcing_vendor WHERE id = #{id}
            """)
    VendorView selectVendor(@Param("id") long id);

    @Select("""
            SELECT id, name, contact, phone, default_lead_days AS defaultLeadDays,
                   active, created_at AS createdAt
            FROM outsourcing_vendor WHERE id = #{id} FOR UPDATE
            """)
    VendorView lockVendor(@Param("id") long id);

    @Insert("""
            INSERT INTO outsourcing_vendor (name, contact, phone, default_lead_days, active)
            VALUES (#{name}, #{contact}, #{phone}, #{defaultLeadDays}, #{active})
            """)
    int insertVendor(@Param("name") String name, @Param("contact") String contact,
                     @Param("phone") String phone,
                     @Param("defaultLeadDays") BigDecimal defaultLeadDays,
                     @Param("active") boolean active);

    @Update("""
            UPDATE outsourcing_vendor
            SET name = #{name}, contact = #{contact}, phone = #{phone},
                default_lead_days = #{defaultLeadDays}, active = #{active}
            WHERE id = #{id}
            """)
    int updateVendor(@Param("id") long id, @Param("name") String name,
                     @Param("contact") String contact, @Param("phone") String phone,
                     @Param("defaultLeadDays") BigDecimal defaultLeadDays,
                     @Param("active") boolean active);

    @Update("UPDATE outsourcing_vendor SET active = 0 WHERE id = #{id}")
    int deactivateVendor(@Param("id") long id);

    @Select("SELECT LAST_INSERT_ID()")
    long lastInsertId();

    @Insert("""
            INSERT INTO outsourcing_order
                (vendor_id, vendor_name, order_id, lot_id, order_operation_id,
                 outsourcing_no, qty, sent_at, expected_return_at, returned_at,
                 accepted_at, status, cost, note, created_by)
            VALUES
                (#{vendorId}, #{vendorName}, #{orderId}, #{lotId}, #{orderOperationId},
                 #{outsourcingNo}, #{qty}, #{sentAt}, #{expectedReturnAt}, NULL, NULL,
                 #{status}, #{cost}, #{note}, #{createdBy})
            """)
    int insertOrder(@Param("vendorId") Long vendorId,
                    @Param("vendorName") String vendorName,
                    @Param("orderId") long orderId,
                    @Param("lotId") long lotId,
                    @Param("orderOperationId") long orderOperationId,
                    @Param("outsourcingNo") String outsourcingNo,
                    @Param("qty") int qty,
                    @Param("sentAt") LocalDateTime sentAt,
                    @Param("expectedReturnAt") LocalDateTime expectedReturnAt,
                    @Param("status") String status,
                    @Param("cost") BigDecimal cost,
                    @Param("note") String note,
                    @Param("createdBy") Long createdBy);

    String ORDER_SELECT = """
            SELECT os.id, os.vendor_id AS vendorId, os.vendor_name AS vendorName,
                   os.order_id AS orderId, o.production_no AS productionNo,
                   os.lot_id AS lotId, l.lot_no AS lotNo,
                   os.order_operation_id AS orderOperationId, oo.seq_no AS seqNo,
                   oo.operation_name AS operationName, os.outsourcing_no AS outsourcingNo,
                   os.qty, os.sent_at AS sentAt, os.expected_return_at AS expectedReturnAt,
                   os.returned_at AS returnedAt, os.accepted_at AS acceptedAt, os.status,
                   os.cost, os.note, os.created_by AS createdBy, os.created_at AS createdAt,
                   os.updated_at AS updatedAt,
                   (SELECT COALESCE(SUM(e.qty), 0) FROM outsourcing_event e
                    WHERE e.outsourcing_order_id = os.id AND e.event_type = 'SENT') AS sentQty,
                   (SELECT COALESCE(SUM(e.qty), 0) FROM outsourcing_event e
                    WHERE e.outsourcing_order_id = os.id AND e.event_type = 'RETURNED') AS returnedQty
            FROM outsourcing_order os
            JOIN sales_order o ON o.id = os.order_id
            LEFT JOIN production_lot l ON l.id = os.lot_id
            JOIN order_operation oo ON oo.id = os.order_operation_id
            """;

    @Select(ORDER_SELECT + " WHERE os.id = #{id}")
    OrderRow selectOrder(@Param("id") long id);

    @Select(ORDER_SELECT + " WHERE os.id = #{id} FOR UPDATE")
    OrderRow lockOrder(@Param("id") long id);

    @Select("""
            <script>
            """ + ORDER_SELECT + """
            <where>
                <if test="orderId != null">os.order_id = #{orderId}</if>
                <if test="lotId != null">AND os.lot_id = #{lotId}</if>
                <if test="orderOperationId != null">
                    AND os.order_operation_id = #{orderOperationId}
                </if>
                <if test="vendorId != null">AND os.vendor_id = #{vendorId}</if>
                <if test="status != null and status != ''">AND os.status = #{status}</if>
                <if test="productionNo != null and productionNo != ''">
                    AND o.production_no LIKE CONCAT('%', #{productionNo}, '%')
                </if>
            </where>
            ORDER BY os.id DESC
            LIMIT #{limit}
            </script>
            """)
    List<OrderRow> searchOrders(@Param("orderId") Long orderId,
                                @Param("lotId") Long lotId,
                                @Param("orderOperationId") Long orderOperationId,
                                @Param("vendorId") Long vendorId,
                                @Param("status") String status,
                                @Param("productionNo") String productionNo,
                                @Param("limit") int limit);

    @Update("""
            UPDATE outsourcing_order
            SET sent_at = #{sentAt}, expected_return_at = #{expectedReturnAt},
                returned_at = #{returnedAt}, accepted_at = #{acceptedAt}, status = #{status}
            WHERE id = #{id} AND status = #{expectedStatus}
            """)
    int updateProgress(@Param("id") long id,
                       @Param("expectedStatus") String expectedStatus,
                       @Param("sentAt") LocalDateTime sentAt,
                       @Param("expectedReturnAt") LocalDateTime expectedReturnAt,
                       @Param("returnedAt") LocalDateTime returnedAt,
                       @Param("acceptedAt") LocalDateTime acceptedAt,
                       @Param("status") String status);

    @Update("""
            UPDATE outsourcing_order
            SET cost = #{cost}, expected_return_at = #{expectedReturnAt},
                note = #{note}
            WHERE id = #{id}
            """)
    int updateCommercial(@Param("id") long id, @Param("cost") BigDecimal cost,
                         @Param("expectedReturnAt") LocalDateTime expectedReturnAt,
                         @Param("note") String note);

    @Insert("""
            INSERT INTO outsourcing_event
                (outsourcing_order_id, event_type, event_at, qty, note, created_by)
            VALUES
                (#{outsourcingOrderId}, #{eventType}, #{eventAt}, #{qty}, #{note}, #{createdBy})
            """)
    int insertEvent(@Param("outsourcingOrderId") long outsourcingOrderId,
                    @Param("eventType") String eventType,
                    @Param("eventAt") LocalDateTime eventAt,
                    @Param("qty") Integer qty,
                    @Param("note") String note,
                    @Param("createdBy") Long createdBy);

    @Select("""
            SELECT e.id, e.outsourcing_order_id AS outsourcingOrderId,
                   e.event_type AS eventType, e.event_at AS eventAt, e.qty, e.note,
                   e.created_by AS createdBy, u.display_name AS createdByName,
                   e.created_at AS createdAt
            FROM outsourcing_event e
            LEFT JOIN app_user u ON u.id = e.created_by
            WHERE e.outsourcing_order_id = #{orderId}
            ORDER BY e.event_at, e.id
            """)
    List<EventView> selectEvents(@Param("orderId") long orderId);

    record OrderRow(
            long id, Long vendorId, String vendorName, long orderId, String productionNo,
            Long lotId, String lotNo, long orderOperationId, Integer seqNo,
            String operationName, String outsourcingNo, int qty, LocalDateTime sentAt,
            LocalDateTime expectedReturnAt, LocalDateTime returnedAt,
            LocalDateTime acceptedAt, String status, BigDecimal cost, String note,
            Long createdBy, LocalDateTime createdAt, LocalDateTime updatedAt,
            int sentQty, int returnedQty
    ) {
    }
}
