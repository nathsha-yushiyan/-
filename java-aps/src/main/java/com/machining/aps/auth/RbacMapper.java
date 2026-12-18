package com.machining.aps.auth;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface RbacMapper {
    @Select("SELECT permission_code FROM role_permission WHERE role = #{role}")
    List<String> findRolePermissions(@Param("role") String role);

    @Select("""
            SELECT pp.permission_code
            FROM user_position up
            JOIN position_permission pp ON pp.position_code = up.position_code
            JOIN position_template pt ON pt.code = up.position_code AND pt.active = 1
            WHERE up.user_id = #{userId}
            """)
    List<String> findPositionPermissions(@Param("userId") long userId);

    @Select("SELECT position_code FROM user_position WHERE user_id = #{userId} ORDER BY position_code")
    List<String> findUserPositions(@Param("userId") long userId);

    @Select("SELECT line_code FROM user_line_scope WHERE user_id = #{userId} ORDER BY line_code")
    List<String> findLineScopes(@Param("userId") long userId);

    @Select("""
            SELECT permission_code AS code, effect
            FROM user_permission_override
            WHERE user_id = #{userId}
            """)
    List<PermissionOverrideRow> findOverrides(@Param("userId") long userId);

    @Select("SELECT code, name, module, description FROM permission_definition ORDER BY module, code")
    List<PermissionDefinitionView> findAllPermissions();

    @Select("SELECT code, name FROM production_line WHERE active = 1 ORDER BY code")
    List<NamedOption> findLineOptions();

    @Select("SELECT code, name FROM person WHERE active = 1 ORDER BY code")
    List<NamedOption> findPersonOptions();

    @Select("""
            SELECT code, name, description, built_in AS builtIn, active
            FROM position_template ORDER BY built_in DESC, code
            """)
    List<PositionView> findAllPositions();

    @Select("SELECT permission_code FROM position_permission WHERE position_code = #{code} ORDER BY permission_code")
    List<String> findPositionPermissionsByCode(@Param("code") String code);

    @Select("SELECT COUNT(*) FROM position_template WHERE code = #{code}")
    int countPosition(@Param("code") String code);

    @Select("SELECT COUNT(*) FROM permission_definition WHERE code = #{code}")
    int countPermission(@Param("code") String code);

    @Select("SELECT COUNT(*) FROM production_line WHERE code = #{code}")
    int countLine(@Param("code") String code);

    @org.apache.ibatis.annotations.Delete("DELETE FROM user_position WHERE user_id = #{userId}")
    int deleteUserPositions(@Param("userId") long userId);

    @org.apache.ibatis.annotations.Insert("INSERT INTO user_position (user_id, position_code) VALUES (#{userId}, #{code})")
    int insertUserPosition(@Param("userId") long userId, @Param("code") String code);

    @org.apache.ibatis.annotations.Delete("DELETE FROM user_line_scope WHERE user_id = #{userId}")
    int deleteUserLines(@Param("userId") long userId);

    @org.apache.ibatis.annotations.Insert("INSERT INTO user_line_scope (user_id, line_code) VALUES (#{userId}, #{code})")
    int insertUserLine(@Param("userId") long userId, @Param("code") String code);

    @org.apache.ibatis.annotations.Delete("DELETE FROM user_permission_override WHERE user_id = #{userId}")
    int deleteUserOverrides(@Param("userId") long userId);

    @org.apache.ibatis.annotations.Insert("""
            INSERT INTO user_permission_override (user_id, permission_code, effect)
            VALUES (#{userId}, #{code}, #{effect})
            """)
    int insertUserOverride(@Param("userId") long userId,
                           @Param("code") String code,
                           @Param("effect") String effect);

    @org.apache.ibatis.annotations.Delete("DELETE FROM position_permission WHERE position_code = #{code}")
    int deletePositionPermissions(@Param("code") String code);

    @org.apache.ibatis.annotations.Insert("INSERT INTO position_permission (position_code, permission_code) VALUES (#{code}, #{permission})")
    int insertPositionPermission(@Param("code") String code, @Param("permission") String permission);

    @org.apache.ibatis.annotations.Insert("""
            INSERT INTO position_template (code, name, description, built_in, active)
            VALUES (#{code}, #{name}, #{description}, 0, 1)
            """)
    int insertPosition(@Param("code") String code, @Param("name") String name,
                       @Param("description") String description);

    record PermissionOverrideRow(String code, String effect) {
    }

    record PermissionDefinitionView(String code, String name, String module, String description) {
    }

    record NamedOption(String code, String name) {
    }

    record PositionView(String code, String name, String description, boolean builtIn, boolean active) {
    }
}
