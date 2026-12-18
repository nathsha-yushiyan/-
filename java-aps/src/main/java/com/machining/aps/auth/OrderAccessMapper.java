package com.machining.aps.auth;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface OrderAccessMapper {
    @Select("""
            SELECT id, production_no AS productionNo, line_code AS lineCode
            FROM sales_order
            WHERE id = #{orderId}
            """)
    OrderScope findOrderScope(@Param("orderId") long orderId);

    record OrderScope(long id, String productionNo, String lineCode) {
    }
}
