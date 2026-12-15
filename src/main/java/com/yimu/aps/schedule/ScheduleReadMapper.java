package com.yimu.aps.schedule;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/** Calendar and substitution data used by the database-backed scheduler adapter. */
@Mapper
public interface ScheduleReadMapper {

    @Select("""
            SELECT weekday, start_minute, end_minute
            FROM weekly_shift
            WHERE active = 1
            ORDER BY weekday, start_minute
            """)
    List<ShiftRow> findActiveShifts();

    @Select("""
            SELECT equipment_code, start_at, end_at, reason
            FROM equipment_downtime
            WHERE end_at >= #{now}
            ORDER BY start_at
            """)
    List<IntervalRow> findFutureDowntime(@Param("now") LocalDateTime now);

    @Select("""
            SELECT person_code, start_at, end_at, reason
            FROM person_leave
            WHERE end_at >= #{now}
            ORDER BY start_at
            """)
    List<IntervalRow> findFutureLeave(@Param("now") LocalDateTime now);

    @Select("""
            SELECT from_group, to_group
            FROM substitution_rule
            WHERE active = 1
            ORDER BY from_group, priority, id
            """)
    List<SubstitutionRow> findActiveSubstitutions();

    record ShiftRow(int weekday, int startMinute, int endMinute) {
    }

    record IntervalRow(
            String resourceCode,
            LocalDateTime startAt,
            LocalDateTime endAt,
            String reason
    ) {
    }

    record SubstitutionRow(String fromGroup, String toGroup) {
    }
}
