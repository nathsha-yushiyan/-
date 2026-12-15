package com.yimu.aps.master;

import com.yimu.aps.master.MasterViews.EquipmentLineLink;
import com.yimu.aps.master.MasterViews.EquipmentRow;
import com.yimu.aps.master.MasterViews.PersonEquipmentLink;
import com.yimu.aps.master.MasterViews.PersonRow;
import com.yimu.aps.master.MasterViews.RouteOperation;
import com.yimu.aps.master.MasterViews.RouteSummary;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface MasterMapper {
    @Select("""
            SELECT code, name, short_name, description, color
            FROM production_line
            WHERE active = 1
            ORDER BY code
            """)
    List<LineTemplate> findActiveLines();

    @Select("""
            SELECT code, line_code, product_name, label
            FROM process_route
            WHERE active = 1
              AND (#{lineCode} IS NULL OR line_code = #{lineCode})
            ORDER BY line_code, code
            """)
    List<RouteSummary> findActiveRoutes(@Param("lineCode") String lineCode);

    @Select("""
            SELECT code, line_code, product_name, label
            FROM process_route
            WHERE code = #{code} AND active = 1
            """)
    RouteSummary findActiveRouteByCode(@Param("code") String code);

    @Select("""
            SELECT seq_no, operation_name, operation_group, setup_minutes, unit_minutes
            FROM route_operation
            WHERE route_code = #{routeCode}
            ORDER BY seq_no
            """)
    List<RouteOperation> findRouteOperations(@Param("routeCode") String routeCode);

    @Select("""
            SELECT code, name, machine_group, spec, max_size
            FROM equipment
            WHERE active = 1
            ORDER BY code
            """)
    List<EquipmentRow> findActiveEquipment();

    @Select("""
            SELECT el.equipment_code, el.line_code
            FROM equipment_line el
            JOIN equipment e ON e.code = el.equipment_code
            WHERE e.active = 1
            ORDER BY el.equipment_code, el.line_code
            """)
    List<EquipmentLineLink> findEquipmentLines();

    @Select("""
            SELECT code, name, skill_level
            FROM person
            WHERE active = 1
            ORDER BY code
            """)
    List<PersonRow> findActivePeople();

    @Select("""
            SELECT q.person_code, q.equipment_code
            FROM person_equipment_qualification q
            JOIN person p ON p.code = q.person_code
            WHERE p.active = 1
            ORDER BY q.person_code, q.equipment_code
            """)
    List<PersonEquipmentLink> findPersonEquipmentLinks();

    @Update("""
            UPDATE route_operation
            SET setup_minutes = #{setupMinutes},
                unit_minutes = #{unitMinutes}
            WHERE route_code = #{routeCode}
              AND seq_no = #{seqNo}
            """)
    int updateOperationHours(
            @Param("routeCode") String routeCode,
            @Param("seqNo") int seqNo,
            @Param("setupMinutes") double setupMinutes,
            @Param("unitMinutes") double unitMinutes
    );
}
