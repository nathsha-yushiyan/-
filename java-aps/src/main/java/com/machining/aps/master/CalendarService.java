package com.machining.aps.master;

import com.machining.aps.audit.AuditService;
import com.machining.aps.common.ApiException;
import com.machining.aps.master.CalendarRequests.ExceptionRequest;
import com.machining.aps.master.CalendarRequests.ShiftRequest;
import com.machining.aps.master.CalendarViews.CalendarDirectory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

@Service
@Transactional(readOnly = true)
public class CalendarService {
    private final CalendarMapper mapper;
    private final AuditService auditService;

    public CalendarService(CalendarMapper mapper, AuditService auditService) {
        this.mapper = mapper;
        this.auditService = auditService;
    }

    public CalendarDirectory directory() {
        return new CalendarDirectory(mapper.findAllShifts(), mapper.findAllExceptions());
    }

    @Transactional
    public CalendarDirectory createShift(ShiftRequest request) {
        validateShift(request);
        if (mapper.countShiftConflict(request.weekday(), request.startMinute(), 0) > 0) {
            throw ApiException.conflict("SHIFT_EXISTS", "该星期和开始时间已有班次，请直接编辑原班次");
        }
        mapper.insertShift(request.weekday(), request.startMinute(), request.endMinute(), request.active());
        auditService.record("CALENDAR_SHIFT_CREATED", "WEEKLY_SHIFT",
                request.weekday() + "@" + request.startMinute(),
                Map.of("weekday", request.weekday(), "active", request.active()));
        return directory();
    }

    @Transactional
    public CalendarDirectory updateShift(long id, ShiftRequest request) {
        if (mapper.countShift(id) == 0) {
            throw ApiException.notFound("班次不存在");
        }
        validateShift(request);
        if (mapper.countShiftConflict(request.weekday(), request.startMinute(), id) > 0) {
            throw ApiException.conflict("SHIFT_EXISTS", "该星期和开始时间已有其他班次");
        }
        mapper.updateShift(id, request.weekday(), request.startMinute(),
                request.endMinute(), request.active());
        auditService.record("CALENDAR_SHIFT_UPDATED", "WEEKLY_SHIFT", Long.toString(id),
                Map.of("weekday", request.weekday(), "active", request.active()));
        return directory();
    }

    @Transactional
    public CalendarDirectory createException(ExceptionRequest request) {
        ExceptionValues values = validateException(request);
        if (mapper.countExceptionConflict(request.exceptionDate(), 0) > 0) {
            throw ApiException.conflict("CALENDAR_EXCEPTION_EXISTS",
                    "该日期已有例外安排，请直接编辑原记录");
        }
        mapper.insertException(request.exceptionDate(), request.working(),
                values.startMinute(), values.endMinute(), values.note());
        auditService.record("CALENDAR_EXCEPTION_CREATED", "CALENDAR_EXCEPTION",
                request.exceptionDate().toString(), Map.of("working", request.working()));
        return directory();
    }

    @Transactional
    public CalendarDirectory updateException(long id, ExceptionRequest request) {
        if (mapper.countException(id) == 0) {
            throw ApiException.notFound("日期例外不存在");
        }
        ExceptionValues values = validateException(request);
        if (mapper.countExceptionConflict(request.exceptionDate(), id) > 0) {
            throw ApiException.conflict("CALENDAR_EXCEPTION_EXISTS", "该日期已有其他例外安排");
        }
        mapper.updateException(id, request.exceptionDate(), request.working(),
                values.startMinute(), values.endMinute(), values.note());
        auditService.record("CALENDAR_EXCEPTION_UPDATED", "CALENDAR_EXCEPTION",
                Long.toString(id), Map.of("date", request.exceptionDate().toString(),
                        "working", request.working()));
        return directory();
    }

    @Transactional
    public CalendarDirectory deleteException(long id) {
        if (mapper.deleteException(id) != 1) {
            throw ApiException.notFound("日期例外不存在");
        }
        auditService.record("CALENDAR_EXCEPTION_DELETED", "CALENDAR_EXCEPTION",
                Long.toString(id), Map.of());
        return directory();
    }

    private static void validateShift(ShiftRequest request) {
        if (request.endMinute() <= request.startMinute()) {
            throw ApiException.badRequest("结束时间必须晚于开始时间；跨夜班次请把结束时间记为次日");
        }
    }

    private static ExceptionValues validateException(ExceptionRequest request) {
        String note = request.note() == null || request.note().isBlank()
                ? null : request.note().trim();
        if (!request.working()) {
            return new ExceptionValues(null, null, note);
        }
        if (request.startMinute() == null || request.endMinute() == null) {
            throw ApiException.badRequest("临时工作日必须填写开始和结束时间");
        }
        if (request.endMinute() <= request.startMinute()) {
            throw ApiException.badRequest("结束时间必须晚于开始时间；跨夜安排请使用次日结束分钟");
        }
        return new ExceptionValues(request.startMinute(), request.endMinute(), note);
    }

    private record ExceptionValues(Integer startMinute, Integer endMinute, String note) {
    }
}
