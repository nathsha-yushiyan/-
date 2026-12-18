package com.machining.aps.master;

import org.apache.ibatis.annotations.AutomapConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Read models for order entry, resource pages and resource administration. */
public final class MasterViews {
    private MasterViews() {
    }

    public record RouteSummary(
            String code,
            String lineCode,
            String productName,
            String label
    ) {
    }

    public record RouteOperation(
            int seqNo,
            String operationName,
            String operationGroup,
            String designatedEquipmentCode,
            double setupMinutes,
            double unitMinutes
    ) {
        @AutomapConstructor
        public RouteOperation {
        }

        public RouteOperation(int seqNo, String operationName, String operationGroup,
                              double setupMinutes, double unitMinutes) {
            this(seqNo, operationName, operationGroup, null, setupMinutes, unitMinutes);
        }
    }

    public record EquipmentRow(
            String code,
            String name,
            String machineGroup,
            String spec,
            String maxSize,
            int precisionLevel,
            int parallelCapacity,
            boolean active
    ) {
    }

    public record EquipmentLineLink(String equipmentCode, String lineCode) {
    }

    public record PersonRow(
            String code,
            String name,
            String skillLevel,
            String groupCode,
            String certificateNo,
            LocalDate certificateValidUntil,
            LocalDate independentSince,
            boolean active
    ) {
    }

    public record PersonEquipmentLink(String personCode, String equipmentCode) {
    }

    public record EquipmentEfficiencyRow(
            String equipmentCode,
            String operationGroup,
            double efficiency,
            int batchCapacity
    ) {
    }

    public record GroupEfficiency(
            String operationGroup,
            double efficiency,
            int batchCapacity
    ) {
    }

    public record EquipmentResource(
            String code,
            String name,
            String machineGroup,
            String spec,
            String maxSize,
            List<String> lineCodes,
            int precisionLevel,
            int parallelCapacity,
            boolean active,
            List<GroupEfficiency> efficiencies
    ) {
    }

    public record PersonResource(
            String code,
            String name,
            String skillLevel,
            List<String> equipmentCodes,
            String groupCode,
            String certificateNo,
            LocalDate certificateValidUntil,
            LocalDate independentSince,
            boolean active
    ) {
    }

    public record WorkGroup(
            String code,
            String name,
            String lineCode,
            boolean active
    ) {
    }

    public record ResourceDirectory(
            List<EquipmentResource> equipment,
            List<PersonResource> people,
            List<LineTemplate> lines,
            List<WorkGroup> workGroups,
            LocalDateTime loadedAt
    ) {
    }
}
