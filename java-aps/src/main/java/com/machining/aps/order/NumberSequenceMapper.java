package com.machining.aps.order;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface NumberSequenceMapper {
    @Select("""
            SELECT next_value
            FROM number_sequence
            WHERE sequence_name = #{name}
            FOR UPDATE
            """)
    Long lockNextValue(@Param("name") String name);

    @Update("""
            UPDATE number_sequence
            SET next_value = next_value + 1,
                version = version + 1
            WHERE sequence_name = #{name}
            """)
    int increment(@Param("name") String name);
}
