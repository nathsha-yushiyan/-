package com.yimu.aps.master;

import java.time.LocalDateTime;
import java.util.List;

/** Read models for order entry and resource pages. */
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
            double setupMinutes,
            double unitMinutes
    ) {
    }

    public record EquipmentRow(
            String code,
            String name,
            String machineGroup,
            String spec,
            String maxSize
    ) {
    }

    public record EquipmentLineLink(String equipmentCode, String lineCode) {
    }

    public record PersonRow(
            String code,
            String name,
            String skillLevel
    ) {
    }

    public record PersonEquipmentLink(String personCode, String equipmentCode) {
    }

    public record EquipmentResource(
            String code,
            String name,
            String machineGroup,
            String spec,
            String maxSize,
            List<String> lineCodes
    ) {
    }

    public record PersonResource(
            String code,
            String name,
            String skillLevel,
            List<String> equipmentCodes
    ) {
    }

    public record ResourceDirectory(
            List<EquipmentResource> equipment,
            List<PersonResource> people,
            LocalDateTime loadedAt
    ) {
    }
}
