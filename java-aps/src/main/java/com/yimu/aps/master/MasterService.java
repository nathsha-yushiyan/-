package com.yimu.aps.master;

import com.yimu.aps.audit.AuditService;
import com.yimu.aps.common.ApiException;
import com.yimu.aps.common.BusinessClock;
import com.yimu.aps.master.MasterViews.EquipmentResource;
import com.yimu.aps.master.MasterViews.EquipmentRow;
import com.yimu.aps.master.MasterViews.PersonResource;
import com.yimu.aps.master.MasterViews.PersonRow;
import com.yimu.aps.master.MasterViews.ResourceDirectory;
import com.yimu.aps.master.MasterViews.RouteOperation;
import com.yimu.aps.master.MasterViews.RouteSummary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@Transactional(readOnly = true)
public class MasterService {
    private final MasterMapper mapper;
    private final BusinessClock clock;
    private final AuditService auditService;

    public MasterService(MasterMapper mapper, BusinessClock clock, AuditService auditService) {
        this.mapper = mapper;
        this.clock = clock;
        this.auditService = auditService;
    }

    public List<LineTemplate> lines() {
        return mapper.findActiveLines();
    }

    public List<RouteTemplate> routes(String lineCode) {
        String normalizedLine = blankToNull(lineCode);
        List<RouteTemplate> result = new ArrayList<>();
        for (RouteSummary route : mapper.findActiveRoutes(normalizedLine)) {
            List<RouteOperation> operations = mapper.findRouteOperations(route.code());
            result.add(new RouteTemplate(route.code(), route.lineCode(), route.productName(),
                    route.label(), operations.stream()
                    .map(op -> new RouteTemplate.OperationTemplate(op.seqNo(), op.operationName(),
                            op.operationGroup(), op.setupMinutes(), op.unitMinutes()))
                    .toList()));
        }
        return result;
    }

    @Transactional
    public RouteTemplate updateRouteHours(String routeCode, RouteHoursRequest request) {
        if (mapper.findActiveRouteByCode(routeCode) == null) {
            throw ApiException.notFound("工艺路线不存在或已停用");
        }
        Set<Integer> sequenceSet = new HashSet<>();
        for (RouteHoursRequest.OperationHours operation : request.operations()) {
            if (!sequenceSet.add(operation.seqNo())) {
                throw ApiException.badRequest("同一工序不能重复提交");
            }
            int changed = mapper.updateOperationHours(routeCode, operation.seqNo(),
                    operation.setupMinutes(), operation.unitMinutes());
            if (changed != 1) {
                throw ApiException.conflict("ROUTE_OPERATION_CHANGED",
                        "工序已发生变化，请刷新后重新提交");
            }
        }
        auditService.record("ROUTE_HOURS_UPDATED", "PROCESS_ROUTE", routeCode,
                Map.of("operationCount", request.operations().size()));
        return routes(null).stream()
                .filter(route -> route.code().equals(routeCode))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Route disappeared after update"));
    }

    public ResourceDirectory resources() {
        Map<String, List<String>> equipmentLines = new LinkedHashMap<>();
        mapper.findEquipmentLines().forEach(link ->
                equipmentLines.computeIfAbsent(link.equipmentCode(), ignored -> new ArrayList<>())
                        .add(link.lineCode()));
        List<EquipmentResource> equipment = new ArrayList<>();
        for (EquipmentRow row : mapper.findActiveEquipment()) {
            equipment.add(new EquipmentResource(row.code(), row.name(), row.machineGroup(),
                    row.spec(), row.maxSize(),
                    equipmentLines.getOrDefault(row.code(), List.of())));
        }

        Map<String, List<String>> qualifications = new LinkedHashMap<>();
        mapper.findPersonEquipmentLinks().forEach(link ->
                qualifications.computeIfAbsent(link.personCode(), ignored -> new ArrayList<>())
                        .add(link.equipmentCode()));
        List<PersonResource> people = new ArrayList<>();
        for (PersonRow row : mapper.findActivePeople()) {
            people.add(new PersonResource(row.code(), row.name(), row.skillLevel(),
                    qualifications.getOrDefault(row.code(), List.of())));
        }
        return new ResourceDirectory(equipment, people, clock.now());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
