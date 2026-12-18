package com.machining.aps.auth;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface AccountTemplateMapper {
    @Select("""
            SELECT code, name, description, base_role AS baseRole, data_scope AS dataScope,
                   built_in AS builtIn, active, sort_order AS sortOrder
            FROM account_template
            WHERE active = 1
            ORDER BY sort_order, code
            """)
    List<TemplateRow> findActive();

    @Select("""
            SELECT code, name, description, base_role AS baseRole, data_scope AS dataScope,
                   built_in AS builtIn, active, sort_order AS sortOrder
            FROM account_template
            WHERE code = #{code}
            """)
    TemplateRow findByCode(@Param("code") String code);

    @Select("""
            SELECT position_code FROM account_template_position
            WHERE template_code = #{code} ORDER BY position_code
            """)
    List<String> findPositions(@Param("code") String code);

    @Select("""
            SELECT permission_code AS permission, effect
            FROM account_template_override
            WHERE template_code = #{code}
            ORDER BY sort_order, permission_code
            """)
    List<TemplateOverrideRow> findOverrides(@Param("code") String code);

    record TemplateRow(String code, String name, String description, String baseRole,
                       String dataScope, boolean builtIn, boolean active, int sortOrder) {
    }

    record TemplateOverrideRow(String permission, String effect) {
    }
}
