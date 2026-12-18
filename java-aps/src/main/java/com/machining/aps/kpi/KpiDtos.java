package com.machining.aps.kpi;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** API models for the read-only KPI module. */
public final class KpiDtos {
    private KpiDtos() {
    }

    public record Metric<T>(
            String code,
            String label,
            T value,
            String unit,
            String state,
            String message,
            Long numerator,
            Long denominator,
            String dateBasis,
            String definition
    ) {
    }

    public record FilterView(
            String from,
            String to,
            String lineCode,
            String customer,
            String groupCode,
            String toExclusive,
            String scopeType,
            boolean personScoped,
            boolean orderFactsSupported
    ) {
    }

    public record DataNotice(
            boolean containsDemoOrders,
            String message
    ) {
    }

    public record GroupOutput(
            String groupCode,
            String groupName,
            long goodQty,
            long scrapQty,
            long reportCount,
            long reporterCount,
            Long activePersonCount,
            BigDecimal outputPerReporter,
            BigDecimal outputPerActivePerson,
            BigDecimal reportedMinutes,
            long minuteReportCount
    ) {
    }

    public record ResourceLoad(
            String resourceCode,
            String resourceName,
            String groupCode,
            long taskCount,
            long scheduledMinutes,
            long allocatedQty
    ) {
    }

    public record MasterCategory(
            String code,
            String label,
            Long total,
            Long complete,
            Long incomplete,
            BigDecimal completeness,
            String message
    ) {
    }

    public record MasterDataView(
            List<MasterCategory> categories,
            long totalApplicableObjects,
            long completeObjects,
            String note
    ) {
    }

    public record SummaryResponse(
            FilterView filters,
            DataNotice dataNotice,
            LocalDateTime generatedAt,
            Map<String, Metric<?>> metrics,
            List<GroupOutput> groupOutput,
            List<ResourceLoad> equipmentLoad,
            List<ResourceLoad> personLoad,
            MasterDataView masterData
    ) {
    }

    public record TrendResponse(
            String metric,
            String granularity,
            String periodBasis,
            List<Map<String, Object>> items
    ) {
    }

    public record Column(
            String key,
            String label
    ) {
    }

    public record DetailResponse(
            String type,
            String typeLabel,
            String dateBasis,
            List<Column> columns,
            List<Map<String, Object>> items,
            long total,
            int page,
            int size,
            int pages
    ) {
    }

    public record Option(
            String code,
            String name
    ) {
    }

    public record FilterOptions(
            List<Option> lines,
            List<Option> customers,
            List<Option> groups
    ) {
    }
}
