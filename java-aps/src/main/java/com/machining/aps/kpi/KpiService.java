package com.machining.aps.kpi;

import com.machining.aps.auth.AppUserDetails;
import com.machining.aps.auth.CurrentUser;
import com.machining.aps.common.ApiException;
import com.machining.aps.kpi.KpiDtos.DataNotice;
import com.machining.aps.kpi.KpiDtos.DetailResponse;
import com.machining.aps.kpi.KpiDtos.FilterOptions;
import com.machining.aps.kpi.KpiDtos.GroupOutput;
import com.machining.aps.kpi.KpiDtos.MasterCategory;
import com.machining.aps.kpi.KpiDtos.MasterDataView;
import com.machining.aps.kpi.KpiDtos.Metric;
import com.machining.aps.kpi.KpiDtos.ResourceLoad;
import com.machining.aps.kpi.KpiDtos.SummaryResponse;
import com.machining.aps.kpi.KpiDtos.TrendResponse;
import com.machining.aps.kpi.KpiRepository.ActivePersonCount;
import com.machining.aps.kpi.KpiRepository.DeliveryTotals;
import com.machining.aps.kpi.KpiRepository.GroupAggregate;
import com.machining.aps.kpi.KpiRepository.InspectionTotals;
import com.machining.aps.kpi.KpiRepository.OrderDelayTotals;
import com.machining.aps.kpi.KpiRepository.OutsourcingTotals;
import com.machining.aps.kpi.KpiRepository.ProductionTotals;
import com.machining.aps.kpi.KpiRepository.ReworkTotals;
import com.machining.aps.kpi.KpiRepository.ScheduleTotals;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.Writer;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
@Transactional(readOnly = true)
public class KpiService {
    private static final String DELIVERY_BASIS =
            "按 delivery_batch.received_at 落入筛选自然日；半开区间 [from 00:00, to+1日 00:00)";
    private static final String ORDER_DELAY_BASIS =
            "按所选已签收批次的 received_at 筛选；订单延期使用该订单在当前筛选范围内的最晚签收时间";
    private static final String REPORT_BASIS =
            "按 work_report.reported_at（系统报工提交时间）落入筛选自然日";
    private static final String REWORK_BASIS =
            "按 rework_task.created_at（返工单创建时间）落入筛选自然日";
    private static final String INSPECTION_BASIS =
            "按 inspection_record.inspected_at（检验时间）落入筛选自然日";
    private static final String OUTSOURCING_BASIS =
            "按 outsourcing_order.returned_at（实际返回时间）落入筛选自然日";
    private static final String SCHEDULE_BASIS =
            "当前 PUBLISHED 排产版本中 schedule_task.start_at 落入筛选自然日；不是实际工时";
    private static final String MASTER_BASIS =
            "当前 active 主数据快照，不受 from/to 和 customer 影响；lineCode/groupCode 只缩小检查范围";
    private static final String PERSONAL_ORDER_SCOPE_MESSAGE =
            "SELF/LINE_SELF 只支持有明确本人归属的报工和被分配计划任务。交付、订单延期、返工、检验和外协单据没有可靠的个人归属，"
                    + "不按“本人曾参与该订单”扩大为整单数据，也不返回全厂汇总；请使用 ALL/LINE 账号查看这些订单级 KPI。";

    private final KpiRepository repository;
    private final KpiDetailRepository detailRepository;
    private final KpiCsv csv;

    public KpiService(KpiRepository repository, KpiDetailRepository detailRepository, KpiCsv csv) {
        this.repository = repository;
        this.detailRepository = detailRepository;
        this.csv = csv;
    }

    public KpiFilter createFilter(LocalDate from, LocalDate to, String lineCode,
                                  String customer, String groupCode) {
        AppUserDetails user = CurrentUser.details().orElseThrow(() ->
                ApiException.unauthorized("UNAUTHORIZED", "请先登录"));
        return KpiFilter.of(from, to, lineCode, customer, groupCode, user);
    }

    public SummaryResponse summary(KpiFilter filter) {
        boolean orderFacts = filter.scope().orderFactsSupported();
        DeliveryTotals delivery = orderFacts ? repository.deliveryTotals(filter) : null;
        OrderDelayTotals delay = orderFacts ? repository.orderDelayTotals(filter) : null;
        ProductionTotals production = repository.productionTotals(filter);
        ReworkTotals rework = orderFacts ? repository.reworkTotals(filter) : null;
        InspectionTotals inspection = orderFacts ? repository.inspectionTotals(filter) : null;
        OutsourcingTotals outsourcing = orderFacts ? repository.outsourcingTotals(filter) : null;
        ScheduleTotals schedule = repository.scheduleTotals(filter);
        List<GroupAggregate> groups = repository.groupOutput(filter);
        List<ActivePersonCount> activePeople = repository.activePeopleByGroup(filter);

        Map<String, Metric<?>> metrics = new LinkedHashMap<>();
        if (orderFacts) {
            addDeliveryMetrics(metrics, delivery, delay);
            addQualityMetrics(metrics, rework, inspection);
            addOutsourcingMetrics(metrics, outsourcing);
        } else {
            addRestrictedOrderMetrics(metrics);
        }
        addProductionMetrics(metrics, production);
        addScheduleMetrics(metrics, schedule);

        long activeTotal = activePeople.stream().mapToLong(ActivePersonCount::activePersonCount).sum();
        long activeForOutput = activePeople.stream()
                .filter(row -> row.groupCode() != null)
                .mapToLong(ActivePersonCount::activePersonCount).sum();
        if (production.reporterCount() > 0) {
            metrics.put("outputPerReporter", metric("outputPerReporter", "报工人员人均工序合格件次",
                    KpiCalculator.perUnit(production.personGoodQty(), production.reporterCount()),
                    "件次/人", "OK",
                    "仅统计有关联人员的报工；分母为去重实际报工人数，不是在册人数。",
                    production.personGoodQty(), production.reporterCount(), REPORT_BASIS,
                    "work_report.good_qty 中 person_code 非空部分 ÷ COUNT(DISTINCT person_code)；跨工序重复，不是最终订单产量"));
        } else {
            metrics.put("outputPerReporter", noData("outputPerReporter", "报工人员人均工序合格件次",
                    "件次/人", REPORT_BASIS,
                    "所选范围没有可统计的人员报工记录，人均产出暂无可靠数据。", null, 0L,
                    "有关联人员的 good_qty ÷ 去重实际报工人数；跨工序重复，不是最终订单产量"));
        }
        if (activeForOutput > 0) {
            metrics.put("outputPerActivePerson", metric("outputPerActivePerson", "当前班组在册人均工序合格件次",
                    KpiCalculator.perUnit(production.personGoodQty(), activeForOutput),
                    "件次/人", "PARTIAL",
                    "分母是当前 active 且有班组的人数，不是历史平均在册人数；无班组人员不计入该分母。",
                    production.personGoodQty(), activeForOutput, REPORT_BASIS,
                    "有关联人员的 good_qty ÷ 当前 active 且有班组人数；班组归属没有历史快照"));
        } else {
            metrics.put("outputPerActivePerson", noData("outputPerActivePerson", "当前班组在册人均工序合格件次",
                    "件次/人", REPORT_BASIS,
                    "当前筛选范围内没有可作为分母的 active 班组人员。", null, activeTotal,
                    "有关联人员的 good_qty ÷ 当前 active 且有班组人数"));
        }

        List<GroupOutput> groupViews = new ArrayList<>();
        for (GroupAggregate group : groups) {
            Long active = activePeople.stream()
                    .filter(row -> Objects.equals(row.groupCode(), group.groupCode()))
                    .findFirst().map(ActivePersonCount::activePersonCount).orElse(null);
            if (group.groupCode() == null) {
                active = null;
            }
            groupViews.add(new GroupOutput(group.groupCode(), group.groupName(), group.goodQty(),
                    group.scrapQty(), group.reportCount(), group.reporterCount(), active,
                    KpiCalculator.perUnit(group.goodQty(), group.reporterCount()),
                    active == null ? null : KpiCalculator.perUnit(group.goodQty(), active),
                    group.reportedMinutes(), group.minuteReportCount()));
        }

        List<ResourceLoad> equipmentLoad = repository.resourceLoad(filter, true).stream()
                .map(row -> new ResourceLoad(row.resourceCode(), row.resourceName(), row.groupCode(),
                        row.taskCount(), row.scheduledMinutes(), row.allocatedQty()))
                .toList();
        List<ResourceLoad> personLoad = repository.resourceLoad(filter, false).stream()
                .map(row -> new ResourceLoad(row.resourceCode(), row.resourceName(), row.groupCode(),
                        row.taskCount(), row.scheduledMinutes(), row.allocatedQty()))
                .toList();

        MasterDataView master = masterData(filter, metrics);
        boolean demo = repository.containsDemoOrders(filter);
        String notice = demo
                ? "检测到 production_no 以 DEMO- 开头的虚拟订单。当前结果混合了系统内订单数据，不能直接作为企业真实经营结果；其他演示数据也可能未使用该前缀。"
                : "仅统计当前系统内已记录数据，不自动等同于真实经营绩效；演示或导入数据需另行核验。系统未提供逐行真实性标识。";
        return new SummaryResponse(filter.view(), new DataNotice(demo, notice), LocalDateTime.now(),
                metrics, groupViews, equipmentLoad, personLoad, master);
    }

    public TrendResponse trend(KpiFilter filter, String metric, String granularity) {
        String normalizedMetric = metric == null ? "delivery" : metric.trim().toLowerCase();
        String normalizedGranularity = granularity == null ? "day" : granularity.trim().toLowerCase();
        if (!Set.of("day", "week", "month").contains(normalizedGranularity)) {
            throw ApiException.badRequest("granularity 仅支持 day/week/month");
        }
        if (Set.of("delivery", "rework", "inspection", "outsourcing").contains(normalizedMetric)) {
            assertOrderFactsSupported(filter);
        }
        List<Map<String, Object>> items = switch (normalizedMetric) {
            case "delivery" -> repository.deliveryTrend(filter, normalizedGranularity);
            case "production" -> repository.productionTrend(filter, normalizedGranularity);
            case "rework" -> repository.reworkTrend(filter, normalizedGranularity);
            case "inspection" -> repository.inspectionTrend(filter, normalizedGranularity);
            case "outsourcing" -> repository.outsourcingTrend(filter, normalizedGranularity);
            default -> throw ApiException.badRequest(
                    "metric 仅支持 delivery/production/rework/inspection/outsourcing");
        };
        String basis = switch (normalizedMetric) {
            case "delivery" -> DELIVERY_BASIS;
            case "production" -> REPORT_BASIS;
            case "rework" -> REWORK_BASIS;
            case "inspection" -> INSPECTION_BASIS;
            default -> OUTSOURCING_BASIS;
        };
        return new TrendResponse(normalizedMetric, normalizedGranularity, basis, items);
    }

    public DetailResponse details(KpiFilter filter, String typeValue, int page, int size) {
        if (page < 1) {
            throw ApiException.badRequest("page 必须从 1 开始");
        }
        if (size < 1 || size > 200) {
            throw ApiException.badRequest("size 必须在 1—200 之间");
        }
        KpiDetailType type = KpiDetailType.parse(typeValue);
        if (type != KpiDetailType.REPORT) {
            assertOrderFactsSupported(filter);
        }
        long total = detailRepository.count(filter, type);
        List<Map<String, Object>> items = page * (long) size > total && page > 1 && total == 0
                ? List.of() : detailRepository.page(filter, type, page, size);
        int pages = total == 0 ? 0 : (int) ((total + size - 1) / size);
        return new DetailResponse(type.type(), type.label(), type.dateBasis(), type.columns(),
                items, total, page, size, pages);
    }

    public FilterOptions options(KpiFilter filter) {
        return new FilterOptions(repository.lineOptions(filter),
                repository.customerOptions(filter), repository.groupOptions(filter));
    }

    public void assertExportAllowed(KpiFilter filter, KpiDetailType type) {
        if (type != KpiDetailType.REPORT) {
            assertOrderFactsSupported(filter);
        }
    }

    public String exportFileName(KpiDetailType type, LocalDate to) {
        String date = (to == null ? LocalDate.now() : to).toString().replace("-", "");
        return "kpi-" + type.type() + "-" + date + ".csv";
    }

    /** Runs in one read-only transaction so all keyset batches see the same snapshot. */
    @Transactional(readOnly = true)
    public void exportCsv(KpiFilter filter, KpiDetailType type, Writer writer) {
        if (type != KpiDetailType.REPORT) {
            assertOrderFactsSupported(filter);
        }
        csv.writeHeader(writer, type.columns());
        detailRepository.forEachBatch(filter, type, rows -> csv.writeRows(writer, type.columns(), rows));
        csv.flush(writer);
    }

    private void assertOrderFactsSupported(KpiFilter filter) {
        if (!filter.scope().orderFactsSupported()) {
            throw ApiException.forbidden("KPI_ORDER_FACT_SCOPE_RESTRICTED",
                    PERSONAL_ORDER_SCOPE_MESSAGE);
        }
    }

    private void addRestrictedOrderMetrics(Map<String, Metric<?>> metrics) {
        restrictedMetric(metrics, "actualOnTimeDeliveryRate", "实际准时交付率（批次）",
                "%", DELIVERY_BASIS);
        restrictedMetric(metrics, "lateOrderCount", "延期订单数", "单", ORDER_DELAY_BASIS);
        restrictedMetric(metrics, "lateOrderCalendarDays", "订单延期自然日", "天",
                ORDER_DELAY_BASIS);
        restrictedMetric(metrics, "lateOrderElapsedDays", "订单延期24小时日", "天",
                ORDER_DELAY_BASIS);
        restrictedMetric(metrics, "lateOrderRate", "延期订单占比", "%", ORDER_DELAY_BASIS);
        restrictedMetric(metrics, "lateOrderAvgCalendarDays", "平均延期自然日", "天",
                ORDER_DELAY_BASIS);
        restrictedMetric(metrics, "lateOrderMaxCalendarDays", "最大延期自然日", "天",
                ORDER_DELAY_BASIS);
        restrictedMetric(metrics, "reworkTaskCount", "返工单数", "单", REWORK_BASIS);
        restrictedMetric(metrics, "reworkQty", "返工数量", "件次", REWORK_BASIS);
        restrictedMetric(metrics, "recordedQualityLoss", "已记录质量损失金额", "元", REWORK_BASIS);
        restrictedMetric(metrics, "inspectionFailureRate", "检验不合格率", "%", INSPECTION_BASIS);
        restrictedMetric(metrics, "pendingInspectionCount", "待检/待判定记录", "条",
                INSPECTION_BASIS);
        restrictedMetric(metrics, "outsourcingOnTimeReturnRate", "外协准时返回率",
                "%", OUTSOURCING_BASIS);
    }

    private static void restrictedMetric(Map<String, Metric<?>> metrics, String code, String label,
                                         String unit, String dateBasis) {
        metrics.put(code, new Metric<>(code, label, null, unit, "SCOPE_RESTRICTED",
                PERSONAL_ORDER_SCOPE_MESSAGE, null, null, dateBasis,
                "订单级单据没有可靠的个人归属；不能以本人曾参与该订单为由放开整单数据"));
    }

    private void addDeliveryMetrics(Map<String, Metric<?>> metrics, DeliveryTotals delivery,
                                    OrderDelayTotals delay) {
        if (delivery.receivedBatchCount() == 0) {
            metrics.put("actualOnTimeDeliveryRate", noData("actualOnTimeDeliveryRate", "实际准时交付率（批次）",
                    "%", DELIVERY_BASIS,
                    "所选期间没有已签收交付批次；不能以预测准时率或 0% 替代实际准交率。",
                    0L, 0L,
                    "received_at <= sales_order.due_at 的已签收批次数 ÷ received_at 非空的交付批次数；按批次等权，不按数量加权"));
            metrics.put("lateOrderCount", noData("lateOrderCount", "延期订单数", "单", ORDER_DELAY_BASIS,
                    "所选期间没有已签收批次，无法判断该口径下的延期订单。", null, 0L,
                    "当前筛选签收批次中，至少一批晚于订单 due_at 的去重订单数"));
            metrics.put("lateOrderCalendarDays", noData("lateOrderCalendarDays", "订单延期自然日", "天",
                    ORDER_DELAY_BASIS, "没有可计算的已签收批次。", null, 0L,
                    "仅对延期订单，按当前筛选范围内 MAX(received_at) 的日期减 due_at 日期求和"));
            metrics.put("lateOrderElapsedDays", noData("lateOrderElapsedDays", "订单延期24小时日", "天",
                    ORDER_DELAY_BASIS, "没有可计算的已签收批次。", null, 0L,
                    "仅对延期订单，按当前筛选范围内 MAX(received_at)-due_at 的秒数 ÷ 86400 求和"));
            metrics.put("lateOrderRate", noData("lateOrderRate", "延期订单占比",
                    "%", ORDER_DELAY_BASIS,
                    "所选期间没有已签收批次，无法判断延期订单占比。", 0L, 0L,
                    "当前筛选范围内最晚签收晚于 due_at 的去重订单数 ÷ 有已签收批次的去重订单数"));
            metrics.put("lateOrderAvgCalendarDays", noData("lateOrderAvgCalendarDays", "平均延期自然日",
                    "天", ORDER_DELAY_BASIS, "没有可计算的延期订单。", null, 0L,
                    "延期订单延期自然日之和 ÷ 延期订单数；自然日按 DATEDIFF(DATE(MAX(received_at)), DATE(due_at))"));
            metrics.put("lateOrderMaxCalendarDays", noData("lateOrderMaxCalendarDays", "最大延期自然日",
                    "天", ORDER_DELAY_BASIS, "没有可计算的延期订单。", null, 0L,
                    "延期订单中 DATEDIFF(DATE(MAX(received_at)), DATE(due_at)) 的最大值"));
            return;
        }
        metrics.put("actualOnTimeDeliveryRate", metric("actualOnTimeDeliveryRate", "实际准时交付率（批次）",
                KpiCalculator.percent(delivery.onTimeBatchCount(), delivery.receivedBatchCount()),
                "%", "OK", "按实际签收时间计算，不是预测准交率；按交付批次等权，不代表订单/数量加权准交率。",
                delivery.onTimeBatchCount(), delivery.receivedBatchCount(), DELIVERY_BASIS,
                "received_at <= sales_order.due_at；分母为期间内所有已签收批次，延期包含晚于 due_at 的批次"));
        metrics.put("receivedBatchCount", metric("receivedBatchCount", "已签收交付批次",
                delivery.receivedBatchCount(), "批", "OK", null,
                delivery.receivedBatchCount(), delivery.receivedBatchCount(), DELIVERY_BASIS,
                "received_at 非空且落入期间的交付批次数"));
        metrics.put("lateOrderCount", metric("lateOrderCount", "延期订单数", delay.lateOrderCount(),
                "单", "PARTIAL",
                "只覆盖当前筛选范围内已签收批次；若订单还有其他批次未纳入，不代表订单全量最终延期。",
                delay.lateOrderCount(), delivery.orderCount(), ORDER_DELAY_BASIS,
                "当前筛选范围内最晚签收时间晚于 due_at 的去重订单数"));
        metrics.put("lateOrderCalendarDays", metric("lateOrderCalendarDays", "订单延期自然日",
                delay.lateOrderCalendarDays().setScale(2, java.math.RoundingMode.HALF_UP), "天", "PARTIAL",
                "按日期差计算，不足一个自然日也可能计为 1 天；仅汇总延期订单，且受当前筛选批次范围限制。",
                delay.lateOrderCount(), null, ORDER_DELAY_BASIS,
                "SUM(DATEDIFF(DATE(MAX(received_at)), DATE(due_at)))，仅 HAVING MAX(received_at) > due_at 的订单"));
        metrics.put("lateOrderElapsedDays", metric("lateOrderElapsedDays", "订单延期24小时日",
                delay.lateOrderElapsedDays().setScale(2, java.math.RoundingMode.HALF_UP), "天", "PARTIAL",
                "按实际经过时间 ÷ 24 小时计算，与自然日口径不同；受当前筛选批次范围限制。",
                delay.lateOrderCount(), null, ORDER_DELAY_BASIS,
                "SUM(TIMESTAMPDIFF(SECOND, due_at, MAX(received_at))/86400)，仅延期订单"));
        metrics.put("lateOrderRate", metric("lateOrderRate", "延期订单占比",
                KpiCalculator.percent(delay.lateOrderCount(), delivery.orderCount()),
                "%", "PARTIAL",
                "分母为当前筛选范围内有已签收批次的去重订单数；尚未全部签收的订单不计入，分批订单按最晚签收判定。",
                delay.lateOrderCount(), delivery.orderCount(), ORDER_DELAY_BASIS,
                "最晚签收晚于 due_at 的去重订单数 ÷ 有已签收批次的去重订单数"));
        BigDecimal avgCalendarDays = delay.lateOrderCount() == 0 ? BigDecimal.ZERO
                : delay.lateOrderCalendarDays().divide(BigDecimal.valueOf(delay.lateOrderCount()),
                        2, java.math.RoundingMode.HALF_UP);
        metrics.put("lateOrderAvgCalendarDays", metric("lateOrderAvgCalendarDays", "平均延期自然日",
                avgCalendarDays, "天", "PARTIAL",
                "仅对延期订单求平均，不按数量加权；受当前筛选批次范围限制。",
                delay.lateOrderCount(), delay.lateOrderCount(), ORDER_DELAY_BASIS,
                "SUM(DATEDIFF(DATE(MAX(received_at)), DATE(due_at))) ÷ 延期订单数"));
        metrics.put("lateOrderMaxCalendarDays", metric("lateOrderMaxCalendarDays", "最大延期自然日",
                delay.maxCalendarDays(), "天", "PARTIAL",
                "仅对延期订单取最大值；受当前筛选批次范围限制。",
                delay.maxCalendarDays(), delay.lateOrderCount(), ORDER_DELAY_BASIS,
                "MAX(DATEDIFF(DATE(MAX(received_at)), DATE(due_at)))"));
    }

    private void addProductionMetrics(Map<String, Metric<?>> metrics, ProductionTotals production) {
        long goodAndScrap = production.goodQty() + production.scrapQty();
        if (production.reportCount() == 0) {
            metrics.put("scrapQty", noData("scrapQty", "工序报废数量", "件次", REPORT_BASIS,
                    "所选期间没有报工记录，报废数量暂无可靠数据。", null, 0L,
                    "SUM(work_report.scrap_qty)；按报工流水汇总，跨工序可能重复"));
            metrics.put("scrapRate", noData("scrapRate", "工序报工报废率", "%", REPORT_BASIS,
                    "没有报工合格数与报废数作为分母。", 0L, 0L,
                    "SUM(scrap_qty) ÷ SUM(good_qty + scrap_qty)；不是首件合格率或最终订单报废率"));
        } else {
            metrics.put("scrapQty", metric("scrapQty", "工序报废数量", production.scrapQty(),
                    "件次", "OK", "工序报工口径，跨工序可能重复，不是最终订单报废台/件数。",
                    production.scrapQty(), production.reportCount(), REPORT_BASIS,
                    "SUM(work_report.scrap_qty)"));
            metrics.put("scrapRate", metric("scrapRate", "工序报工报废率",
                    KpiCalculator.percent(production.scrapQty(), goodAndScrap), "%", "OK",
                    "仅表示报工数量中的报废占比，不是首件检验合格率。",
                    production.scrapQty(), goodAndScrap, REPORT_BASIS,
                    "SUM(scrap_qty) ÷ SUM(good_qty + scrap_qty) × 100"));
        }

        long missingEnd = production.reportCount() - production.endedReportCount();
        long invalidEnd = production.invalidEndedCount();
        if (production.eligibleTimelyCount() == 0) {
            metrics.put("reportTimelyRate", noData("reportTimelyRate", "报工及时率（结束后24小时内）",
                    "%", REPORT_BASIS,
                    "没有 ended_at 非空且不晚于 reported_at 的有效报工，无法计算及时率；缺少实际结束时间不等于延迟。",
                    0L, 0L,
                    "有效结束至提交间隔 ≤24 小时的报工数 ÷ 有效结束时间报工数；24小时为暂定统计阈值，不是已确认考核SLA"));
        } else {
            boolean partial = missingEnd > 0 || invalidEnd > 0;
            metrics.put("reportTimelyRate", metric("reportTimelyRate", "报工及时率（结束后24小时内）",
                    KpiCalculator.percent(production.timelyReportCount(), production.eligibleTimelyCount()),
                    "%", partial ? "PARTIAL" : "OK",
                    partial ? "有 " + missingEnd + " 条缺少结束时间、" + invalidEnd
                            + " 条结束时间晚于提交时间，未进入分母；24小时是暂定阈值，不是已确认考核SLA。"
                            : "24小时是暂定统计阈值，不是已确认的企业考核SLA。",
                    production.timelyReportCount(), production.eligibleTimelyCount(), REPORT_BASIS,
                    "ended_at 非空且 ended_at <= reported_at；reported_at <= ended_at+24h 计为及时，边界含24小时"));
        }
    }

    private void addQualityMetrics(Map<String, Metric<?>> metrics, ReworkTotals rework,
                                   InspectionTotals inspection) {
        if (rework.taskCount() == 0) {
            metrics.put("reworkTaskCount", noData("reworkTaskCount", "返工单数", "单", REWORK_BASIS,
                    "所选期间没有返工单；可能是未发生，也可能是返工流程尚未积累记录，不能据此断言为0。",
                    null, 0L, "COUNT(rework_task.id)，按创建时间筛选"));
            metrics.put("reworkQty", noData("reworkQty", "返工数量", "件次", REWORK_BASIS,
                    "所选期间没有返工单，返工数量暂无可靠数据。", null, 0L,
                    "SUM(rework_task.qty)；按返工单数量汇总"));
            metrics.put("recordedQualityLoss", noData("recordedQualityLoss", "已记录质量损失金额", "元",
                    REWORK_BASIS, "没有返工记录，且系统没有完整财务质量成本归集，不能给出真实质量损失。",
                    null, 0L, "仅汇总 rework_task.quality_loss，不是完整质量成本"));
        } else {
            metrics.put("reworkTaskCount", metric("reworkTaskCount", "返工单数", rework.taskCount(),
                    "单", "OK", "按返工单创建时间统计，不区分是否已关闭。",
                    rework.taskCount(), null, REWORK_BASIS, "COUNT(rework_task.id)"));
            metrics.put("reworkQty", metric("reworkQty", "返工数量", rework.reworkQty(), "件次", "OK",
                    "按返工单填写数量汇总，可能与报工/批次工序口径不同。",
                    rework.reworkQty(), rework.taskCount(), REWORK_BASIS, "SUM(rework_task.qty)"));
            if (rework.positiveLossTasks() == 0) {
                metrics.put("recordedQualityLoss", noData("recordedQualityLoss", "已记录质量损失金额", "元",
                        REWORK_BASIS,
                        "返工单的 quality_loss 全部为 0；该列 NOT NULL DEFAULT 0，未填写也会存为0，因此不能认定实际质量损失为0。",
                        0L, rework.taskCount(),
                        "仅汇总已核定/已填写的 quality_loss；当前无法区分真实0与未估算，且不包含全部质量成本"));
            } else {
                metrics.put("recordedQualityLoss", metric("recordedQualityLoss", "已记录质量损失金额",
                        KpiCalculator.money(rework.qualityLoss()), "元", "PARTIAL",
                        rework.taskCount() - rework.positiveLossTasks()
                                + " 张返工单金额为0，可能表示未估算；本指标不是完整财务质量成本。",
                        rework.positiveLossTasks(), rework.taskCount(), REWORK_BASIS,
                        "SUM(rework_task.quality_loss)；只对大于0的记录视为可能已填写金额，0不代表已核定无损失"));
            }
        }

        if (inspection.inspectionCount() == 0) {
            metrics.put("inspectionFailureRate", noData("inspectionFailureRate", "检验不合格率", "%",
                    INSPECTION_BASIS, "所选期间没有检验记录，不能计算不合格率。", 0L, 0L,
                    "FAIL/REJECT/NG 数 ÷ 已有最终结论的检验记录数；PENDING 不计入分母"));
            metrics.put("pendingInspectionCount", noData("pendingInspectionCount", "待检/待判定记录", "条",
                    INSPECTION_BASIS, "所选期间没有检验记录。", null, 0L,
                    "result = 'PENDING' 的检验记录数，按 inspected_at 筛选"));
        } else {
            metrics.put("inspectionFailureRate", inspection.conclusiveCount() == 0
                    ? noData("inspectionFailureRate", "检验不合格率", "%", INSPECTION_BASIS,
                            "没有 PASS/FAIL/CONDITIONAL_PASS/ACCEPT/REJECT/OK/NG 等最终结论；PENDING 未进入分母。",
                            0L, 0L,
                            "FAIL/REJECT/NG ÷ 已有最终结论的检验记录数；不是一次合格率，因为可能含不同检验类型和复检")
                    : metric("inspectionFailureRate", "检验不合格率",
                            KpiCalculator.percent(inspection.failedCount(), inspection.conclusiveCount()),
                            "%", inspection.pendingCount() > 0 ? "PARTIAL" : "OK",
                            "分母只含已有最终结论的记录，PENDING 排除；不同检验类型及复检未区分，不是一次合格率。",
                            inspection.failedCount(), inspection.conclusiveCount(), INSPECTION_BASIS,
                            "FAIL/REJECT/NG 计为不合格；PENDING 不计入分母；CONDITIONAL_PASS 计入已判定但不计为失败"));
            metrics.put("pendingInspectionCount", metric("pendingInspectionCount", "待检/待判定记录",
                    inspection.pendingCount(), "条", "OK",
                    "仅指 result=PENDING；已创建但尚未填写 inspected_at 的记录不会进入该日期口径。",
                    inspection.pendingCount(), inspection.inspectionCount(), INSPECTION_BASIS,
                    "COUNT(result='PENDING') 且 inspected_at 落入期间"));
        }
    }

    private void addOutsourcingMetrics(Map<String, Metric<?>> metrics, OutsourcingTotals outsourcing) {
        if (outsourcing.returnedCount() == 0) {
            metrics.put("outsourcingOnTimeReturnRate", noData("outsourcingOnTimeReturnRate", "外协准时返回率",
                    "%", OUTSOURCING_BASIS,
                    "所选期间没有实际返回记录，不能计算外协准时返回率。", 0L, 0L,
                    "returned_at <= 当前 expected_return_at 的外协单数 ÷ 已返回且有期望返回时间的外协单数"));
            return;
        }
        if (outsourcing.expectedCount() == 0) {
            metrics.put("outsourcingOnTimeReturnRate", noData("outsourcingOnTimeReturnRate", "外协准时返回率",
                    "%", OUTSOURCING_BASIS,
                    "已返回外协单均缺少 expected_return_at，无法判断是否准时。", 0L,
                    outsourcing.returnedCount(),
                    "returned_at <= expected_return_at；期望返回时间取当前表值，没有修改历史"));
            return;
        }
        metrics.put("outsourcingOnTimeReturnRate", metric("outsourcingOnTimeReturnRate", "外协准时返回率",
                KpiCalculator.percent(outsourcing.onTimeCount(), outsourcing.expectedCount()), "%",
                outsourcing.missingExpectedCount() > 0 ? "PARTIAL" : "OK",
                outsourcing.missingExpectedCount() > 0
                        ? outsourcing.missingExpectedCount() + " 单缺少期望返回时间，未进入分母；"
                        + "期望返回时间为当前表值，修改无历史版本。"
                        : "按当前 expected_return_at 计算，修改没有历史版本；只衡量返回，不衡量验收合格。",
                outsourcing.onTimeCount(), outsourcing.expectedCount(), OUTSOURCING_BASIS,
                "已实际返回且 expected_return_at 非空；returned_at <= expected_return_at 为准时，按外协单等权"));
    }

    private void addScheduleMetrics(Map<String, Metric<?>> metrics, ScheduleTotals schedule) {
        if (schedule.taskCount() == 0) {
            metrics.put("publishedScheduleMinutes", noData("publishedScheduleMinutes", "已发布计划负荷分钟",
                    "分钟", SCHEDULE_BASIS, "所选期间没有当前已发布版本的排产任务。", null, 0L,
                    "SUM(schedule_task.scheduled_minutes)，仅当前 PUBLISHED 版本；不是实际报工工时"));
        } else {
            metrics.put("publishedScheduleMinutes", metric("publishedScheduleMinutes", "已发布计划负荷分钟",
                    schedule.scheduledMinutes(), "分钟", "PARTIAL",
                    "仅表示当前已发布计划的任务分钟，不是实际工时，也不是设备/人员利用率。",
                    schedule.taskCount(), null, SCHEDULE_BASIS,
                    "SUM(scheduled_minutes)，按任务 start_at 筛选；同一任务分别出现在设备和人员负荷列表"));
        }
        String utilizationDefinition =
                "当前缺少经核定的可用产能基准（工作日历、停机、加班、并行/替代资源及历史效率），不计算利用率";
        metrics.put("equipmentUtilization", noData("equipmentUtilization", "设备利用率", "%", SCHEDULE_BASIS,
                "暂无可靠数据：" + utilizationDefinition + "。", null, null, utilizationDefinition));
        metrics.put("personUtilization", noData("personUtilization", "人员负荷率", "%", SCHEDULE_BASIS,
                "暂无可靠数据：缺少按人员技能、班次、请假、加班和并行任务核定的可用工时。",
                null, null, "不能用 scheduled_minutes 直接除以自然时间或人数；仅提供计划分钟列表"));
    }

    private MasterDataView masterData(KpiFilter filter, Map<String, Metric<?>> metrics) {
        List<MasterCategory> categories = new ArrayList<>();
        addMasterCategory(categories, "equipment", "设备", repository.equipmentMaster(filter));
        addMasterCategory(categories, "person", "人员", repository.personMaster(filter));
        addMasterCategory(categories, "route", "工艺路线", repository.routeMaster(filter));
        long total = categories.stream().mapToLong(MasterCategory::total).sum();
        long complete = categories.stream().mapToLong(MasterCategory::complete).sum();
        BigDecimal overall = KpiCalculator.percent(complete, total);
        if (overall == null) {
            metrics.put("masterDataCompleteness", noData("masterDataCompleteness", "主数据完整率", "%",
                    MASTER_BASIS, "当前筛选范围没有适用的 active 主数据对象。", complete, total,
                    "完整对象数 ÷ 适用对象数；仅检查页面列出的必填字段和最小关联，不代表全部主数据质量"));
        } else {
            metrics.put("masterDataCompleteness", metric("masterDataCompleteness", "主数据完整率", overall,
                    "%", "PARTIAL", "仅覆盖设备、人员、工艺路线的最低必填/关联检查，不代表证书、能力或工艺参数全部准确。",
                    complete, total, MASTER_BASIS,
                    "设备：名称/设备组/max_size 非空且非qc至少一条产线；人员：姓名/当前班组/至少一项设备资格；路线：产品名/标签非空、至少一道工序且名称和组非空"));
        }
        return new MasterDataView(categories, total, complete,
                "当前 active 档案快照；日期和客户不作用。设备按产线/班组相关资格缩小范围，人员按产线相关资格和当前班组，路线按产线；SELF 仅本人及本人报工路线。");
    }

    private void addMasterCategory(List<MasterCategory> categories, String code, String label,
                                   KpiRepository.MasterTotals totals) {
        BigDecimal completeness = KpiCalculator.percent(totals.complete(), totals.total());
        String message = totals.total() == 0 ? "当前范围没有适用的 active 档案。" : null;
        categories.add(new MasterCategory(code, label, totals.total(), totals.complete(),
                totals.total() - totals.complete(), completeness, message));
    }

    private static <T> Metric<T> metric(String code, String label, T value, String unit, String state,
                                        String message, Long numerator, Long denominator,
                                        String dateBasis, String definition) {
        return new Metric<>(code, label, value, unit, state, message, numerator, denominator,
                dateBasis, definition);
    }

    private static <T> Metric<T> noData(String code, String label, String unit, String dateBasis,
                                        String message, Long numerator, Long denominator,
                                        String definition) {
        return new Metric<>(code, label, null, unit, "NO_DATA", message, numerator, denominator,
                dateBasis, definition);
    }
}
