package com.machining.aps.maintenance;

import com.machining.aps.maintenance.MaintenanceDtos.EquipmentOption;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface MaintenanceMapper {
    String PLAN_SELECT = """
            SELECT p.id,
                   p.equipment_code AS equipmentCode,
                   e.name AS equipmentName,
                   e.machine_group AS equipmentGroup,
                   p.title,
                   p.cycle_months AS cycleMonths,
                   p.day_of_month AS dayOfMonth,
                   p.duration_minutes AS durationMinutes,
                   p.next_due_at AS nextDueAt,
                   p.last_done_at AS lastDoneAt,
                   p.active,
                   p.created_at AS createdAt,
                   p.updated_at AS updatedAt
            FROM maintenance_plan p
            JOIN equipment e ON e.code = p.equipment_code
            """;

    @Select("""
            <script>
            """ + PLAN_SELECT + """
            <where>
                <if test="!includeInactive">p.active = 1</if>
                <if test="equipmentCode != null and equipmentCode != ''">
                    AND p.equipment_code = #{equipmentCode}
                </if>
                <if test="keyword != null and keyword != ''">
                    AND (p.title LIKE CONCAT('%', #{keyword}, '%')
                         OR p.equipment_code LIKE CONCAT('%', #{keyword}, '%')
                         OR e.name LIKE CONCAT('%', #{keyword}, '%'))
                </if>
            </where>
            ORDER BY p.active DESC, p.next_due_at ASC, p.id DESC
            </script>
            """)
    List<PlanRow> selectPlans(
            @Param("includeInactive") boolean includeInactive,
            @Param("equipmentCode") String equipmentCode,
            @Param("keyword") String keyword
    );

    @Select(PLAN_SELECT + " WHERE p.id = #{id}")
    PlanRow selectPlan(@Param("id") long id);

    @Select("""
            SELECT code, name, machine_group AS machineGroup, active
            FROM equipment
            ORDER BY active DESC, code
            """)
    List<EquipmentOption> selectEquipment();

    @Select("""
            SELECT code, name, machine_group AS machineGroup, active
            FROM equipment WHERE code = #{code}
            """)
    EquipmentOption selectEquipmentByCode(@Param("code") String code);

    @Select("""
            SELECT equipment_code, line_code
            FROM equipment_line
            """)
    List<EquipmentLineRow> selectEquipmentLines();

    @Insert("""
            INSERT INTO maintenance_plan
                (equipment_code, title, cycle_months, day_of_month, duration_minutes,
                 next_due_at, last_done_at, active, created_by)
            VALUES
                (#{equipmentCode}, #{title}, #{cycleMonths}, #{dayOfMonth},
                 #{durationMinutes}, #{nextDueAt}, #{lastDoneAt}, #{active}, #{userId})
            """)
    int insert(
            @Param("equipmentCode") String equipmentCode,
            @Param("title") String title,
            @Param("cycleMonths") int cycleMonths,
            @Param("dayOfMonth") int dayOfMonth,
            @Param("durationMinutes") int durationMinutes,
            @Param("nextDueAt") LocalDateTime nextDueAt,
            @Param("lastDoneAt") LocalDateTime lastDoneAt,
            @Param("active") boolean active,
            @Param("userId") Long userId
    );

    @Select("SELECT LAST_INSERT_ID()")
    long lastInsertId();

    @Update("""
            UPDATE maintenance_plan
            SET equipment_code = #{equipmentCode},
                title = #{title},
                cycle_months = #{cycleMonths},
                day_of_month = #{dayOfMonth},
                duration_minutes = #{durationMinutes},
                next_due_at = #{nextDueAt},
                last_done_at = #{lastDoneAt},
                active = #{active}
            WHERE id = #{id}
            """)
    int update(
            @Param("id") long id,
            @Param("equipmentCode") String equipmentCode,
            @Param("title") String title,
            @Param("cycleMonths") int cycleMonths,
            @Param("dayOfMonth") int dayOfMonth,
            @Param("durationMinutes") int durationMinutes,
            @Param("nextDueAt") LocalDateTime nextDueAt,
            @Param("lastDoneAt") LocalDateTime lastDoneAt,
            @Param("active") boolean active
    );

    @Update("UPDATE maintenance_plan SET active = #{active} WHERE id = #{id}")
    int setActive(@Param("id") long id, @Param("active") boolean active);

    @Update("""
            UPDATE maintenance_plan
            SET last_done_at = #{completedAt},
                next_due_at = #{nextDueAt}
            WHERE id = #{id}
            """)
    int complete(
            @Param("id") long id,
            @Param("completedAt") LocalDateTime completedAt,
            @Param("nextDueAt") LocalDateTime nextDueAt
    );

    record PlanRow(
            long id,
            String equipmentCode,
            String equipmentName,
            String equipmentGroup,
            String title,
            int cycleMonths,
            int dayOfMonth,
            int durationMinutes,
            LocalDateTime nextDueAt,
            LocalDateTime lastDoneAt,
            boolean active,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
    }

    record EquipmentLineRow(String equipmentCode, String lineCode) {
    }
}
