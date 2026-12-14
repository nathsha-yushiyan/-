package com.yimu.aps.master;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@Transactional(readOnly = true)
public class MasterService {
    private final MasterMapper mapper;
    private final BusinessClock clock;

    public MasterService(MasterMapper mapper, BusinessClock clock) {
        this.mapper = mapper;
        this.clock = clock;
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
