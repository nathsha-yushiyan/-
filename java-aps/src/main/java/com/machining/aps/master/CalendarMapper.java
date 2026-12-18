package com.machining.aps.master;

import com.machining.aps.master.CalendarViews.ExceptionRow;
import com.machining.aps.master.CalendarViews.ShiftRow;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;
import java.util.List;

@Mapper
public interface CalendarMapper {
    @Select("""
            SELECT id, weekday, start_minute AS startMinute, end_minute AS endMinute, active
            FROM weekly_shift
            ORDER BY weekday, start_minute, id
            """)
    List<ShiftRow> findAllShifts();

    @Select("""
            SELECT id, exception_date AS exceptionDate, working,
                   start_minute AS startMinute, end_minute AS endMinute, note
            FROM calendar_exception
            ORDER BY exception_date DESC, id DESC
            """)
    List<ExceptionRow> findAllExceptions();

    @Select("SELECT COUNT(*) FROM weekly_shift WHERE weekday = #{weekday} AND start_minute = #{startMinute} AND id <> #{excludedId}")
    int countShiftConflict(@Param("weekday") int weekday,
                           @Param("startMinute") int startMinute,
                           @Param("excludedId") long excludedId);

    @Select("SELECT COUNT(*) FROM weekly_shift WHERE id = #{id}")
    int countShift(@Param("id") long id);

    @Insert("""
            INSERT INTO weekly_shift (weekday, start_minute, end_minute, active)
            VALUES (#{weekday}, #{startMinute}, #{endMinute}, #{active})
            """)
    int insertShift(@Param("weekday") int weekday,
                    @Param("startMinute") int startMinute,
                    @Param("endMinute") int endMinute,
                    @Param("active") boolean active);

    @Update("""
            UPDATE weekly_shift
            SET weekday = #{weekday}, start_minute = #{startMinute},
                end_minute = #{endMinute}, active = #{active}
            WHERE id = #{id}
            """)
    int updateShift(@Param("id") long id,
                    @Param("weekday") int weekday,
                    @Param("startMinute") int startMinute,
                    @Param("endMinute") int endMinute,
                    @Param("active") boolean active);

    @Select("SELECT COUNT(*) FROM calendar_exception WHERE exception_date = #{date} AND id <> #{excludedId}")
    int countExceptionConflict(@Param("date") LocalDate date, @Param("excludedId") long excludedId);

    @Select("SELECT COUNT(*) FROM calendar_exception WHERE id = #{id}")
    int countException(@Param("id") long id);

    @Insert("""
            INSERT INTO calendar_exception
                (exception_date, working, start_minute, end_minute, note)
            VALUES (#{date}, #{working}, #{startMinute,jdbcType=INTEGER},
                    #{endMinute,jdbcType=INTEGER}, #{note,jdbcType=VARCHAR})
            """)
    int insertException(@Param("date") LocalDate date,
                        @Param("working") boolean working,
                        @Param("startMinute") Integer startMinute,
                        @Param("endMinute") Integer endMinute,
                        @Param("note") String note);

    @Update("""
            UPDATE calendar_exception
            SET exception_date = #{date}, working = #{working},
                start_minute = #{startMinute,jdbcType=INTEGER},
                end_minute = #{endMinute,jdbcType=INTEGER}, note = #{note,jdbcType=VARCHAR}
            WHERE id = #{id}
            """)
    int updateException(@Param("id") long id,
                        @Param("date") LocalDate date,
                        @Param("working") boolean working,
                        @Param("startMinute") Integer startMinute,
                        @Param("endMinute") Integer endMinute,
                        @Param("note") String note);

    @Delete("DELETE FROM calendar_exception WHERE id = #{id}")
    int deleteException(@Param("id") long id);
}
