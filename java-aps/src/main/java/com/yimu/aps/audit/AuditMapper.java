package com.yimu.aps.audit;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface AuditMapper {
    @Insert("""
            INSERT INTO audit_log
                (actor_user_id, action, entity_type, entity_id, detail_json, ip_address)
            VALUES
                (#{actorUserId}, #{action}, #{entityType}, #{entityId}, #{detailJson}, #{ipAddress})
            """)
    int insert(@Param("actorUserId") Long actorUserId,
               @Param("action") String action,
               @Param("entityType") String entityType,
               @Param("entityId") String entityId,
               @Param("detailJson") String detailJson,
               @Param("ipAddress") String ipAddress);

    @Select("""
            <script>
            SELECT a.id, a.actor_user_id AS actorUserId, u.display_name AS actorName,
                   u.username AS actorUsername, a.action, a.entity_type AS entityType,
                   a.entity_id AS entityId, a.detail_json AS detailJson,
                   a.ip_address AS ipAddress, a.created_at AS createdAt
            FROM audit_log a
            LEFT JOIN app_user u ON u.id = a.actor_user_id
            <where>
                <if test="entityType != null and entityType != ''">
                    AND a.entity_type = #{entityType}
                </if>
                <if test="actorUserId != null">
                    AND a.actor_user_id = #{actorUserId}
                </if>
            </where>
            ORDER BY a.id DESC
            LIMIT #{limit}
            </script>
            """)
    List<AuditView> selectRecent(@Param("entityType") String entityType,
                                 @Param("actorUserId") Long actorUserId,
                                 @Param("limit") int limit);
}
