package com.machining.aps.quality;

import com.machining.aps.quality.QualityDtos.AttachmentMetadataView;
import com.machining.aps.quality.QualityDtos.LotOption;
import com.machining.aps.quality.QualityDtos.OperationOption;
import com.machining.aps.quality.QualityDtos.OrderOption;
import com.machining.aps.quality.QualityDtos.PersonOption;
import com.machining.aps.quality.QualityOrderAccess.OrderScope;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface QualityMapper {
    @Select("""
            SELECT id, production_no AS productionNo, line_code AS lineCode
            FROM sales_order WHERE id = #{orderId}
            """)
    OrderScope findOrderScope(@Param("orderId") long orderId);

    @Select("""
            SELECT id, production_no AS productionNo, line_code AS lineCode
            FROM sales_order WHERE production_no = #{productionNo}
            """)
    OrderScope findOrderScopeByProductionNo(@Param("productionNo") String productionNo);

    @Select("""
            SELECT id, production_no AS productionNo, customer_order_no AS customerOrderNo,
                   product_name AS productName, line_code AS lineCode, status
            FROM sales_order
            WHERE (#{keyword} IS NULL OR production_no LIKE CONCAT('%', #{keyword}, '%')
                   OR customer_order_no LIKE CONCAT('%', #{keyword}, '%')
                   OR product_name LIKE CONCAT('%', #{keyword}, '%'))
            ORDER BY id DESC
            LIMIT #{limit}
            """)
    List<OrderOption> searchOrders(@Param("keyword") String keyword, @Param("limit") int limit);

    @Select("""
            SELECT id, production_no AS productionNo, customer_order_no AS customerOrderNo,
                   product_name AS productName, line_code AS lineCode, status
            FROM sales_order WHERE id = #{orderId}
            """)
    OrderOption selectOrderOption(@Param("orderId") long orderId);

    @Select("""
            SELECT id, lot_no AS lotNo, qty, status
            FROM production_lot WHERE order_id = #{orderId} ORDER BY id
            """)
    List<LotOption> selectLots(@Param("orderId") long orderId);

    @Select("""
            SELECT oo.id, oo.seq_no AS seqNo, oo.operation_name AS operationName,
                   oo.operation_group AS operationGroup,
                   oo.first_article_required AS firstArticleRequired,
                   oo.inspection_required AS inspectionRequired,
                   oo.execution_mode AS executionMode, oo.status
            FROM order_operation oo
            WHERE oo.order_id = #{orderId}
            ORDER BY oo.seq_no, oo.id
            """)
    List<OperationOption> selectOperations(@Param("orderId") long orderId);

    @Select("SELECT COUNT(*) FROM production_lot WHERE order_id = #{orderId}")
    int countLots(@Param("orderId") long orderId);

    @Select("""
            SELECT id, order_id AS orderId, lot_no AS lotNo
            FROM production_lot WHERE id = #{lotId} AND order_id = #{orderId}
            """)
    LotRow findLot(@Param("orderId") long orderId, @Param("lotId") long lotId);

    @Select("""
            SELECT id, order_id AS orderId, seq_no AS seqNo,
                   operation_name AS operationName, operation_group AS operationGroup,
                   first_article_required AS firstArticleRequired,
                   inspection_required AS inspectionRequired,
                   execution_mode AS executionMode, status,
                   setup_minutes AS setupMinutes, unit_minutes AS unitMinutes
            FROM order_operation
            WHERE id = #{operationId} AND order_id = #{orderId}
            """)
    OperationRow findOperation(@Param("orderId") long orderId,
                               @Param("operationId") long operationId);

    @Select("""
            SELECT lo.id, lo.lot_id AS lotId, lo.order_operation_id AS orderOperationId,
                   lo.planned_qty AS plannedQty, lo.completed_qty AS completedQty,
                   lo.scrap_qty AS scrapQty, lo.rework_qty AS reworkQty, lo.status
            FROM lot_operation lo
            JOIN production_lot l ON l.id = lo.lot_id
            WHERE lo.lot_id = #{lotId}
              AND lo.order_operation_id = #{operationId}
              AND l.order_id = #{orderId}
            """)
    LotOperationRow findLotOperation(@Param("orderId") long orderId,
                                     @Param("lotId") long lotId,
                                     @Param("operationId") long operationId);

    @Select("SELECT COUNT(*) FROM person WHERE code = #{personCode} AND active = 1")
    int countActivePerson(@Param("personCode") String personCode);

    @Select("""
            SELECT code, name, group_code AS groupCode
            FROM person WHERE active = 1 ORDER BY code LIMIT #{limit}
            """)
    List<PersonOption> selectPeople(@Param("limit") int limit);

    @Select("""
            SELECT COUNT(*) FROM outsourcing_order
            WHERE id = #{outsourcingOrderId} AND order_id = #{orderId}
              AND lot_id = #{lotId} AND order_operation_id = #{operationId}
              AND (returned_at IS NOT NULL
                   OR status IN ('PARTIALLY_RETURNED', 'RETURNED', 'ACCEPTED'))
            """)
    int countOutsourcingRelation(@Param("outsourcingOrderId") long outsourcingOrderId,
                                 @Param("orderId") long orderId,
                                 @Param("lotId") long lotId,
                                 @Param("operationId") long operationId);

    @Insert("""
            INSERT INTO inspection_record
                (production_no, order_id, lot_id, order_operation_id, outsourcing_order_id,
                 inspection_type,
                 result, measured_values_json, defect_reason, disposition,
                 inspector_person_code, inspected_at, note, retention_until, created_by)
            VALUES
                (#{productionNo}, #{orderId}, #{lotId}, #{orderOperationId}, #{outsourcingOrderId},
                 #{inspectionType},
                 #{result}, #{measuredValuesJson}, #{defectReason}, #{disposition},
                 #{inspectorPersonCode}, #{inspectedAt}, #{note}, #{retentionUntil}, #{createdBy})
            """)
    int insertInspection(@Param("productionNo") String productionNo,
                         @Param("orderId") long orderId,
                         @Param("lotId") Long lotId,
                         @Param("orderOperationId") Long orderOperationId,
                         @Param("outsourcingOrderId") Long outsourcingOrderId,
                         @Param("inspectionType") String inspectionType,
                         @Param("result") String result,
                         @Param("measuredValuesJson") String measuredValuesJson,
                         @Param("defectReason") String defectReason,
                         @Param("disposition") String disposition,
                         @Param("inspectorPersonCode") String inspectorPersonCode,
                         @Param("inspectedAt") LocalDateTime inspectedAt,
                         @Param("note") String note,
                         @Param("retentionUntil") LocalDateTime retentionUntil,
                         @Param("createdBy") Long createdBy);

    @Select("SELECT LAST_INSERT_ID()")
    long lastInsertId();

    String INSPECTION_SELECT = """
            SELECT i.id, i.production_no AS productionNo,
                   o.customer_order_no AS customerOrderNo, o.product_name AS productName,
                   JSON_UNQUOTE(JSON_EXTRACT(i.measured_values_json, '$.drawingNo')) AS drawingNo,
                   i.order_id AS orderId, i.lot_id AS lotId, l.lot_no AS lotNo,
                   i.order_operation_id AS orderOperationId, oo.seq_no AS seqNo,
                   oo.operation_name AS operationName,
                   i.inspection_type AS inspectionType, i.result,
                   i.measured_values_json AS measuredValuesJson,
                   i.defect_reason AS defectReason, i.disposition,
                   i.inspector_person_code AS inspectorPersonCode,
                   p.name AS inspectorName, i.inspected_at AS inspectedAt, i.note,
                   i.retention_until AS retentionUntil, i.created_by AS createdBy,
                   u.display_name AS createdByName, i.created_at AS createdAt,
                   (SELECT COUNT(*) FROM quality_attachment a WHERE a.inspection_id = i.id)
                       AS attachmentCount
            FROM inspection_record i
            JOIN sales_order o ON o.id = i.order_id
            LEFT JOIN production_lot l ON l.id = i.lot_id
            LEFT JOIN order_operation oo ON oo.id = i.order_operation_id
            LEFT JOIN person p ON p.code = i.inspector_person_code
            LEFT JOIN app_user u ON u.id = i.created_by
            """;

    @Select(INSPECTION_SELECT + """
            WHERE i.id = #{id}
            """)
    InspectionRow selectInspection(@Param("id") long id);

    @Select(INSPECTION_SELECT + """
            WHERE i.id = #{id}
            FOR UPDATE
            """)
    InspectionRow lockInspection(@Param("id") long id);

    String INSPECTION_FILTER = """
            <where>
                <if test="orderId != null">AND i.order_id = #{orderId}</if>
                <if test="lotId != null">AND i.lot_id = #{lotId}</if>
                <if test="orderOperationId != null">
                    AND i.order_operation_id = #{orderOperationId}
                </if>
                <if test="inspectionType != null and inspectionType != ''">
                    AND i.inspection_type = #{inspectionType}
                </if>
                <if test="result != null and result != ''">AND i.result = #{result}</if>
                <if test="productionNo != null and productionNo != ''">
                    AND i.production_no LIKE CONCAT('%', #{productionNo}, '%')
                </if>
                <if test="lineCodes != null">
                    <choose>
                        <when test="lineCodes.size() > 0">
                            AND o.line_code IN
                            <foreach collection="lineCodes" item="lineCode"
                                     open="(" separator="," close=")">#{lineCode}</foreach>
                        </when>
                        <otherwise>AND 1 = 0</otherwise>
                    </choose>
                </if>
            </where>
            """;

    @Select("""
            <script>
            SELECT COUNT(*) FROM inspection_record i
            JOIN sales_order o ON o.id = i.order_id
            """ + INSPECTION_FILTER + """
            </script>
            """)
    long countInspections(@Param("orderId") Long orderId,
                          @Param("lotId") Long lotId,
                          @Param("orderOperationId") Long orderOperationId,
                          @Param("inspectionType") String inspectionType,
                          @Param("result") String result,
                          @Param("productionNo") String productionNo,
                          @Param("lineCodes") java.util.Collection<String> lineCodes);

    @Select("""
            <script>
            """ + INSPECTION_SELECT + """
            """ + INSPECTION_FILTER + """
            ORDER BY i.inspected_at DESC, i.id DESC
            LIMIT #{offset}, #{limit}
            </script>
            """)
    List<InspectionRow> searchInspections(@Param("orderId") Long orderId,
                                          @Param("lotId") Long lotId,
                                          @Param("orderOperationId") Long orderOperationId,
                                          @Param("inspectionType") String inspectionType,
                                          @Param("result") String result,
                                          @Param("productionNo") String productionNo,
                                          @Param("lineCodes") java.util.Collection<String> lineCodes,
                                          @Param("offset") int offset,
                                          @Param("limit") int limit);

    @Select("""
            SELECT COUNT(*) FROM inspection_record i
            WHERE i.order_operation_id = #{operationId}
              AND i.lot_id = #{lotId}
              AND i.inspection_type = 'FIRST_ARTICLE'
              AND i.result = 'PASS'
            """)
    int countPassedFirstArticle(@Param("operationId") long operationId,
                                @Param("lotId") long lotId);

    @Select("""
            SELECT COUNT(*) FROM inspection_record i
            WHERE i.order_operation_id = #{operationId}
              AND i.lot_id = #{lotId}
              AND i.inspection_type = 'FIRST_ARTICLE'
              AND i.result = 'PASS'
              AND TIMESTAMPDIFF(MINUTE, i.created_at, i.inspected_at) BETWEEN 0 AND #{slaMinutes}
            """)
    int countTimelyPassedFirstArticle(@Param("operationId") long operationId,
                                      @Param("lotId") long lotId,
                                      @Param("slaMinutes") int slaMinutes);

    @Select("""
            SELECT COUNT(*) FROM inspection_record i
            WHERE i.outsourcing_order_id = #{outsourcingOrderId}
              AND i.inspection_type = 'OUTSOURCING_RETURN'
              AND (i.result = 'PASS'
                   OR (i.result = 'CONDITIONAL_PASS' AND i.disposition = 'CONCESSION'))
            """)
    int countPassedOutsourcingReturn(@Param("outsourcingOrderId") long outsourcingOrderId);

    @Update("""
            UPDATE inspection_record
            SET disposition = #{disposition}
            WHERE id = #{id} AND disposition IS NULL
            """)
    int updateDispositionIfNull(@Param("id") long id,
                                @Param("disposition") String disposition);

    @Update("""
            UPDATE inspection_record
            SET disposition = #{disposition}
            WHERE id = #{id} AND disposition = #{expectedDisposition}
            """)
    int updateDispositionIfExpected(@Param("id") long id,
                                    @Param("disposition") String disposition,
                                    @Param("expectedDisposition") String expectedDisposition);

    @Insert("""
            INSERT INTO quality_attachment
                (inspection_id, original_name, content_type, file_size, sha256, content,
                 retention_until, uploaded_by)
            VALUES
                (#{inspectionId}, #{originalName}, #{contentType}, #{fileSize}, #{sha256},
                 #{content}, #{retentionUntil}, #{uploadedBy})
            """)
    int insertAttachment(@Param("inspectionId") Long inspectionId,
                         @Param("originalName") String originalName,
                         @Param("contentType") String contentType,
                         @Param("fileSize") long fileSize,
                         @Param("sha256") String sha256,
                         @Param("content") byte[] content,
                         @Param("retentionUntil") LocalDateTime retentionUntil,
                         @Param("uploadedBy") Long uploadedBy);

    String ATTACHMENT_SELECT = """
            SELECT a.id, a.inspection_id AS inspectionId, a.original_name AS originalName,
                   a.content_type AS contentType, a.file_size AS fileSize, a.sha256,
                   a.retention_until AS retentionUntil, a.uploaded_by AS uploadedBy,
                   u.display_name AS uploadedByName, a.created_at AS createdAt
            FROM quality_attachment a
            LEFT JOIN app_user u ON u.id = a.uploaded_by
            """;

    @Select(ATTACHMENT_SELECT + """
            WHERE a.id = #{id}
            """)
    AttachmentMetadataView selectAttachmentMetadata(@Param("id") long id);

    @Select(ATTACHMENT_SELECT + """
            WHERE a.inspection_id = #{inspectionId}
            ORDER BY a.id
            """)
    List<AttachmentMetadataView> selectAttachments(@Param("inspectionId") long inspectionId);

    @Select("""
            SELECT id, original_name AS originalName, content_type AS contentType, content
            FROM quality_attachment WHERE id = #{id}
            """)
    AttachmentContentRow selectAttachmentContent(@Param("id") long id);

    record LotRow(long id, long orderId, String lotNo) {
    }

    record OperationRow(long id, long orderId, int seqNo, String operationName,
                        String operationGroup, boolean firstArticleRequired,
                        boolean inspectionRequired, String executionMode, String status,
                        BigDecimal setupMinutes, BigDecimal unitMinutes) {
    }

    record LotOperationRow(long id, long lotId, long orderOperationId, int plannedQty,
                           int completedQty, int scrapQty, int reworkQty, String status) {
    }

    record InspectionRow(
            long id, String productionNo, String customerOrderNo, String productName,
            String drawingNo, long orderId, Long lotId, String lotNo,
            Long orderOperationId, Integer seqNo, String operationName,
            String inspectionType, String result, String measuredValuesJson,
            String defectReason, String disposition, String inspectorPersonCode,
            String inspectorName, LocalDateTime inspectedAt, String note,
            LocalDateTime retentionUntil, Long createdBy, String createdByName,
            LocalDateTime createdAt, int attachmentCount
    ) {
    }

    record AttachmentContentRow(long id, String originalName, String contentType,
                                byte[] content) {
    }
}
