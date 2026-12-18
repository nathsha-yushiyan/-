package com.machining.aps.settings;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface SystemSettingMapper {
    @Select("""
            SELECT setting_key AS `key`, setting_value AS `value`, value_type AS valueType,
                   category, description, updated_at AS updatedAt
            FROM system_setting
            ORDER BY category, setting_key
            """)
    List<SettingView> findAll();

    @Select("""
            SELECT setting_key AS `key`, setting_value AS `value`, value_type AS valueType,
                   category, description, updated_at AS updatedAt
            FROM system_setting
            WHERE setting_key = #{key}
            """)
    SettingView findByKey(@Param("key") String key);

    @Select("SELECT setting_value FROM system_setting WHERE setting_key = #{key}")
    String findValue(@Param("key") String key);

    @Update("""
            UPDATE system_setting
            SET setting_value = #{value}, updated_by = #{userId}
            WHERE setting_key = #{key}
            """)
    int updateValue(@Param("key") String key, @Param("value") String value,
                     @Param("userId") Long userId);

    record SettingView(String key, String value, String valueType, String category,
                       String description, java.time.LocalDateTime updatedAt) {
    }
}
