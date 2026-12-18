package com.machining.aps.schedule;

import com.machining.aps.audit.AuditService;
import com.machining.aps.auth.CurrentUser;
import com.machining.aps.common.ApiException;
import com.machining.aps.common.BusinessClock;
import com.machining.aps.master.MasterMapper;
import com.machining.aps.schedule.ResourceDtos.DowntimeRequest;
import com.machining.aps.schedule.ResourceDtos.DowntimeView;
import com.machining.aps.schedule.ResourceDtos.LeaveRequest;
import com.machining.aps.schedule.ResourceDtos.LeaveView;
import com.machining.aps.schedule.SchedulePersistence.DowntimeRow;
import com.machining.aps.schedule.SchedulePersistence.LeaveRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Service
@Transactional(readOnly = true)
public class ResourceExceptionService {
    private final ScheduleMapper scheduleMapper;
    private final MasterMapper masterMapper;
    private final BusinessClock clock;
    private final AuditService auditService;

    public ResourceExceptionService(ScheduleMapper scheduleMapper, MasterMapper masterMapper,
                                    BusinessClock clock, AuditService auditService) {
        this.scheduleMapper = scheduleMapper;
        this.masterMapper = masterMapper;
        this.clock = clock;
        this.auditService = auditService;
    }

    public List<DowntimeView> downtime() {
        return scheduleMapper.selectDowntime().stream().map(DowntimeView::from).toList();
    }

    public List<LeaveView> leave() {
        return scheduleMapper.selectLeave().stream().map(LeaveView::from).toList();
    }

    @Transactional
    public DowntimeView createDowntime(DowntimeRequest request) {
        validateWindow(request.startAt(), request.endAt());
        String equipmentCode = request.equipmentCode().trim();
        boolean exists = masterMapper.findActiveEquipment().stream()
                .anyMatch(row -> row.code().equals(equipmentCode));
        if (!exists) {
            throw ApiException.badRequest("设备不存在或已停用");
        }
        String kind = request.kind() == null ? "failure" : request.kind();
        scheduleMapper.insertDowntime(new DowntimeRow(0, equipmentCode, request.startAt(),
                request.endAt(), request.reason().trim(), kind, false, null), CurrentUser.idOrNull());
        long id = scheduleMapper.lastInsertId();
        auditService.record("DOWNTIME_CREATED", "EQUIPMENT_DOWNTIME", id,
                Map.of("equipmentCode", equipmentCode, "kind", kind));
        return DowntimeView.from(scheduleMapper.selectDowntimeById(id));
    }

    @Transactional
    public LeaveView createLeave(LeaveRequest request) {
        validateWindow(request.startAt(), request.endAt());
        String personCode = request.personCode().trim();
        boolean exists = masterMapper.findActivePeople().stream()
                .anyMatch(row -> row.code().equals(personCode));
        if (!exists) {
            throw ApiException.badRequest("人员不存在或已停用");
        }
        scheduleMapper.insertLeave(new LeaveRow(0, personCode, request.startAt(),
                request.endAt(), request.reason().trim(), false, null), CurrentUser.idOrNull());
        long id = scheduleMapper.lastInsertId();
        auditService.record("LEAVE_CREATED", "PERSON_LEAVE", id,
                Map.of("personCode", personCode));
        return LeaveView.from(scheduleMapper.selectLeaveById(id));
    }

    @Transactional
    public DowntimeView releaseDowntime(long id) {
        DowntimeRow row = scheduleMapper.selectDowntimeById(id);
        if (row == null) {
            throw ApiException.notFound("停机记录不存在");
        }
        LocalDateTime now = clock.now();
        if (!row.cancelled() && row.endAt().isAfter(now)) {
            if (row.startAt().isBefore(now)) {
                scheduleMapper.endDowntime(id, now);
            } else {
                scheduleMapper.cancelDowntime(id);
            }
        }
        auditService.record("DOWNTIME_RELEASED", "EQUIPMENT_DOWNTIME", id, Map.of());
        return DowntimeView.from(scheduleMapper.selectDowntimeById(id));
    }

    @Transactional
    public LeaveView releaseLeave(long id) {
        LeaveRow row = scheduleMapper.selectLeaveById(id);
        if (row == null) {
            throw ApiException.notFound("请假记录不存在");
        }
        LocalDateTime now = clock.now();
        if (!row.cancelled() && row.endAt().isAfter(now)) {
            if (row.startAt().isBefore(now)) {
                scheduleMapper.endLeave(id, now);
            } else {
                scheduleMapper.cancelLeave(id);
            }
        }
        auditService.record("LEAVE_RELEASED", "PERSON_LEAVE", id, Map.of());
        return LeaveView.from(scheduleMapper.selectLeaveById(id));
    }

    private void validateWindow(LocalDateTime start, LocalDateTime end) {
        if (!end.isAfter(start)) {
            throw ApiException.badRequest("结束时间必须晚于开始时间");
        }
    }
}
