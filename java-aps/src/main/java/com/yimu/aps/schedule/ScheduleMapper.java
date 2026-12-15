package com.yimu.aps.schedule;

import com.yimu.aps.order.OrderPersistence.OrderOperation;
import com.yimu.aps.order.OrderPersistence.SalesOrder;
import com.yimu.aps.schedule.SchedulePersistence.CalendarExceptionRow;
import com.yimu.aps.schedule.SchedulePersistence.DowntimeRow;
import com.yimu.aps.schedule.SchedulePersistence.LeaveRow;
import com.yimu.aps.schedule.SchedulePersistence.ScheduleRunRow;
import com.yimu.aps.schedule.SchedulePersistence.ScheduleTaskRow;
import com.yimu.aps.schedule.SchedulePersistence.ShiftRow;
import com.yimu.aps.schedule.SchedulePersistence.SubstitutionRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface ScheduleMapper {
    List<SalesOrder> selectSchedulableOrders();

    List<OrderOperation> selectSchedulableOperations();

    List<ShiftRow> selectActiveShifts();

    List<CalendarExceptionRow> selectCalendarExceptions(
            @Param("fromDate") LocalDate fromDate,
            @Param("toDate") LocalDate toDate
    );

    List<SubstitutionRow> selectActiveSubstitutions();

    List<DowntimeRow> selectDowntime();

    List<DowntimeRow> selectActiveDowntime(
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to
    );

    DowntimeRow selectDowntimeById(@Param("id") long id);

    int insertDowntime(@Param("row") DowntimeRow row, @Param("createdBy") Long createdBy);

    int cancelDowntime(@Param("id") long id);

    int endDowntime(@Param("id") long id, @Param("endAt") LocalDateTime endAt);

    List<LeaveRow> selectLeave();

    List<LeaveRow> selectActiveLeave(
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to
    );

    LeaveRow selectLeaveById(@Param("id") long id);

    int insertLeave(@Param("row") LeaveRow row, @Param("createdBy") Long createdBy);

    int cancelLeave(@Param("id") long id);

    int endLeave(@Param("id") long id, @Param("endAt") LocalDateTime endAt);

    int insertRun(@Param("row") ScheduleRunRow row);

    long lastInsertId();

    int insertTask(@Param("task") ScheduleTaskRow task);

    ScheduleRunRow selectRunById(@Param("id") long id);

    ScheduleRunRow selectLatestRun();

    ScheduleRunRow selectPublishedRun();

    ScheduleRunRow selectBaselineRun();

    List<ScheduleRunRow> selectRuns();

    List<ScheduleTaskRow> selectTasks(@Param("runId") long runId);

    int clearPublished();

    int publishRun(@Param("id") long id, @Param("publishedAt") LocalDateTime publishedAt);

    int clearBaseline();

    int setBaseline(@Param("id") long id);
}
