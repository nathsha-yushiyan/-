package com.machining.aps.master;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface ChangeoverRuleMapper {

    @Select("""
            SELECT id, from_family, to_family, changeover_minutes, active
            FROM changeover_rule
            WHERE active = 1
            ORDER BY from_family, to_family, id
            """)
    List<ChangeoverRuleDtos.RuleView> findActiveRules();

    @Select("""
            SELECT id, from_family, to_family, changeover_minutes, active
            FROM changeover_rule
            ORDER BY from_family, to_family, id
            """)
    List<ChangeoverRuleDtos.RuleView> findAllRules();

    @Select("""
            SELECT id, from_family, to_family, changeover_minutes, active
            FROM changeover_rule WHERE id = #{id}
            """)
    ChangeoverRuleDtos.RuleView findById(@Param("id") long id);

    @Select("""
            SELECT id FROM changeover_rule
            WHERE from_family = #{fromFamily} AND to_family = #{toFamily}
            """)
    Long findIdByFamilies(@Param("fromFamily") String fromFamily,
                          @Param("toFamily") String toFamily);

    @Insert("""
            INSERT INTO changeover_rule (from_family, to_family, changeover_minutes, active)
            VALUES (#{fromFamily}, #{toFamily}, #{changeoverMinutes}, #{active})
            """)
    int insert(@Param("fromFamily") String fromFamily,
               @Param("toFamily") String toFamily,
               @Param("changeoverMinutes") int changeoverMinutes,
               @Param("active") boolean active);

    @Update("""
            UPDATE changeover_rule
            SET changeover_minutes = #{changeoverMinutes}, active = #{active}
            WHERE id = #{id}
            """)
    int update(@Param("id") long id,
               @Param("changeoverMinutes") int changeoverMinutes,
               @Param("active") boolean active);
}
