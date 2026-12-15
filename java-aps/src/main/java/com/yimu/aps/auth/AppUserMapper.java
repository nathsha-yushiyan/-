package com.yimu.aps.auth;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface AppUserMapper {
    @Select("""
            SELECT id, username, password_hash, display_name, role, person_code,
                   active, created_at, updated_at
            FROM app_user
            WHERE username = #{username}
            """)
    AppUser findByUsername(@Param("username") String username);

    @Select("""
            SELECT id, username, password_hash, display_name, role, person_code,
                   active, created_at, updated_at
            FROM app_user
            WHERE id = #{id}
            """)
    AppUser findById(@Param("id") long id);

    @Select("SELECT COUNT(*) FROM app_user WHERE username = #{username}")
    int countByUsername(@Param("username") String username);

    @Insert("""
            INSERT INTO app_user (username, password_hash, display_name, role, person_code, active)
            VALUES (#{username}, #{passwordHash}, #{displayName}, #{role}, #{personCode}, 1)
            """)
    int insert(@Param("username") String username,
               @Param("passwordHash") String passwordHash,
               @Param("displayName") String displayName,
               @Param("role") String role,
               @Param("personCode") String personCode);

    @Update("""
            UPDATE app_user
            SET password_hash = #{passwordHash}
            WHERE id = #{id}
            """)
    int updatePassword(@Param("id") long id, @Param("passwordHash") String passwordHash);

    @Select("SELECT COUNT(*) FROM person WHERE code = #{personCode}")
    int countPerson(@Param("personCode") String personCode);

    @Update("""
            UPDATE app_user
            SET person_code = #{personCode}
            WHERE username = #{username} AND person_code IS NULL
            """)
    int bindPersonIfMissing(
            @Param("username") String username,
            @Param("personCode") String personCode
    );

    @Select("""
            SELECT id, username, password_hash, display_name, role, person_code,
                   active, created_at, updated_at
            FROM app_user
            ORDER BY id
            """)
    List<AppUser> findAll();

    @Update("""
            UPDATE app_user
            SET display_name = #{displayName}, role = #{role},
                person_code = #{personCode}, active = #{active}
            WHERE id = #{id}
            """)
    int updateProfile(@Param("id") long id,
                      @Param("displayName") String displayName,
                      @Param("role") String role,
                      @Param("personCode") String personCode,
                      @Param("active") boolean active);
}
