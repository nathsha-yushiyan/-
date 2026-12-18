package com.machining.aps.importer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.audit.AuditService;
import com.machining.aps.common.ApiException;
import com.machining.aps.auth.CurrentUser;
import com.machining.aps.common.BusinessClock;
import com.machining.aps.master.MasterMapper;
import com.machining.aps.master.MasterViews.RouteSummary;
import com.machining.aps.order.OrderDtos.CreateRequest;
import com.machining.aps.order.OrderMapper;
import com.machining.aps.order.OrderService;
import com.machining.aps.importer.ImportDtos.CommitResponse;
import com.machining.aps.importer.ImportRepository.Batch;
import com.machining.aps.importer.ImportRepository.EquipmentData;
import com.machining.aps.importer.ImportRepository.PersonData;
import com.machining.aps.importer.ImportRepository.RouteOperationData;
import com.machining.aps.importer.ImportRepository.Row;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class ImportCommitService {
    private static final TypeReference<LinkedHashMap<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final ImportRepository repository;
    private final OrderService orderService;
    private final OrderMapper orderMapper;
    private final MasterMapper masterMapper;
    private final ObjectMapper objectMapper;
    private final BusinessClock clock;
    private final AuditService auditService;

    public ImportCommitService(ImportRepository repository, OrderService orderService,
                               OrderMapper orderMapper, MasterMapper masterMapper,
                               ObjectMapper objectMapper, BusinessClock clock,
                               AuditService auditService) {
        this.repository = repository;
        this.orderService = orderService;
        this.orderMapper = orderMapper;
        this.masterMapper = masterMapper;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.auditService = auditService;
    }

    @Transactional
    public CommitResponse commit(long batchId) {
        Batch batch = repository.lockBatch(batchId);
        if (batch == null) {
            throw ImportErrors.notFound("导入批次不存在");
        }
        if ("COMMITTED".equals(batch.status())) {
            return new CommitResponse(batchId, "COMMITTED", batch.committedRows(), true);
        }
        if (!"PREVIEWED".equals(batch.status())) {
            throw ImportErrors.conflict("IMPORT_BATCH_STATUS",
                    "当前批次状态为 " + batch.status() + "，不能提交");
        }
        List<Row> rows = repository.findAllRows(batchId);
        if (rows.isEmpty()) {
            throw ImportErrors.conflict("IMPORT_EMPTY", "批次没有可提交的数据行");
        }
        if (batch.failedRows() > 0 || rows.stream().anyMatch(row -> !row.valid())) {
            throw ImportErrors.conflict("IMPORT_HAS_ERRORS",
                    "批次存在校验失败行；默认整批提交，未写入任何业务数据。请修正文件后重新预览");
        }

        ImportType type = ImportType.parse(batch.importType());
        int processed = switch (type) {
            case EQUIPMENT -> commitEquipment(rows);
            case PERSON -> commitPerson(rows);
            case WIP_ORDER -> commitOrders(rows);
            case HISTORY_PLAN -> commitHistoryReferences(rows);
            case ROUTE_HOURS -> commitRouteHours(rows);
        };

        Long userId = CurrentUser.idOrNull();
        LocalDateTime now = clock.now();
        repository.markRowsCommitted(batchId);
        repository.markBatchCommitted(batchId, rows.size(), userId, now);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("importType", type.name());
        detail.put("committedRows", rows.size());
        detail.put("processedRows", processed);
        if (type == ImportType.HISTORY_PLAN) {
            detail.put("marking", "HISTORY_ORDER_REFERENCE");
            detail.put("referenceStoredIn", "import_batch/import_row");
            detail.put("businessOrdersCreated", false);
            detail.put("scheduleTasksCreated", false);
        } else if (type == ImportType.WIP_ORDER) {
            detail.put("marking", "WIP_ORDER_REFERENCE");
            detail.put("businessOrdersCreated", true);
            detail.put("progressWritten", false);
            detail.put("orderOperationsStartAtZero", true);
        }
        auditService.record("IMPORT_COMMITTED", "IMPORT_BATCH", batchId, detail);
        return new CommitResponse(batchId, "COMMITTED", rows.size(), false);
    }

    private int commitEquipment(List<Row> rows) {
        List<EquipmentPlan> plans = new ArrayList<>();
        for (Row row : rows) {
            if (row.committed()) {
                continue;
            }
            Map<String, Object> values = values(row);
            String code = requiredText(row, values, "code");
            String name = requiredText(row, values, "name");
            String group = requiredText(row, values, "machineGroup");
            String maxSize = text(values, "maxSize");
            List<String> lines = codeList(values, "lineCodes");
            for (String line : lines) {
                if (!repository.lineExists(line)) {
                    throw rowError(row, "产线编码不存在：" + line);
                }
            }
            plans.add(new EquipmentPlan(code, name, group, text(values, "spec"), maxSize, lines));
        }
        for (EquipmentPlan plan : plans) {
            repository.upsertEquipment(new EquipmentData(plan.code(), plan.name(),
                    plan.machineGroup(), plan.spec(), plan.maxSize()));
            for (String line : plan.lineCodes()) {
                repository.linkEquipmentLine(plan.code(), line);
            }
        }
        return plans.size();
    }

    private int commitPerson(List<Row> rows) {
        List<PersonPlan> plans = new ArrayList<>();
        for (Row row : rows) {
            if (row.committed()) {
                continue;
            }
            Map<String, Object> values = values(row);
            String code = requiredText(row, values, "code");
            String name = requiredText(row, values, "name");
            List<String> equipmentCodes = codeList(values, "equipmentCodes");
            for (String equipment : equipmentCodes) {
                if (!repository.equipmentExists(equipment)) {
                    throw rowError(row, "资格设备编码不存在：" + equipment);
                }
            }
            plans.add(new PersonPlan(code, name, text(values, "skillLevel"), equipmentCodes));
        }
        for (PersonPlan plan : plans) {
            repository.upsertPerson(new PersonData(plan.code(), plan.name(), plan.skillLevel()));
            for (String equipment : plan.equipmentCodes()) {
                repository.linkPersonEquipment(plan.code(), equipment);
            }
        }
        return plans.size();
    }

    private int commitRouteHours(List<Row> rows) {
        Map<String, RouteSummary> activeRoutes = new HashMap<>();
        Set<String> missingRoutes = new LinkedHashSet<>();
        Map<String, String> newRouteLines = new HashMap<>();
        Map<String, String> newRouteProducts = new HashMap<>();
        Map<Long, Map<String, Object>> valuesByRow = new HashMap<>();

        for (Row row : rows) {
            if (row.committed()) {
                continue;
            }
            Map<String, Object> values = values(row);
            valuesByRow.put(row.id(), values);
            String routeCode = requiredText(row, values, "routeCode");
            RouteSummary route = activeRoutes.computeIfAbsent(routeCode,
                    code -> masterMapper.findActiveRouteByCode(code));
            if (route == null) {
                missingRoutes.add(routeCode);
                String line = text(values, "lineCode");
                String product = text(values, "productName");
                if (line != null) {
                    String previous = newRouteLines.putIfAbsent(routeCode, line);
                    if (previous != null && !previous.equals(line)) {
                        throw rowError(row, "新工艺路线 " + routeCode + " 的产线编码不一致："
                                + previous + " / " + line);
                    }
                }
                if (product != null) {
                    String previous = newRouteProducts.putIfAbsent(routeCode, product);
                    if (previous != null && !previous.equals(product)) {
                        throw rowError(row, "新工艺路线 " + routeCode + " 的产品名称不一致："
                                + previous + " / " + product);
                    }
                }
            }
        }
        for (String routeCode : missingRoutes) {
            if (repository.routeExists(routeCode)) {
                throw ImportErrors.badRequest("工艺路线已存在但已停用，不能通过导入新增工序：" + routeCode);
            }
            String line = newRouteLines.get(routeCode);
            String product = newRouteProducts.get(routeCode);
            if (line == null || product == null) {
                throw ImportErrors.badRequest("新工艺路线 " + routeCode
                        + " 不存在；所有数据行合并后必须提供 lineCode/产线编码和 productName/产品名称");
            }
            if (!repository.lineExists(line)) {
                throw ImportErrors.badRequest("新工艺路线 " + routeCode + " 的产线不存在：" + line);
            }
        }

        List<RoutePlan> plans = new ArrayList<>();
        for (Row row : rows) {
            if (row.committed()) {
                continue;
            }
            Map<String, Object> values = valuesByRow.get(row.id());
            String routeCode = text(values, "routeCode");
            RouteSummary existing = activeRoutes.get(routeCode);
            String suppliedLine = text(values, "lineCode");
            if (existing != null && suppliedLine != null && !existing.lineCode().equals(suppliedLine)) {
                throw rowError(row, "产线 " + suppliedLine + " 与已有工艺路线 " + routeCode
                        + " 的产线 " + existing.lineCode() + " 不一致");
            }
            boolean equipmentFieldPresent = values.containsKey("equipmentCode");
            String equipmentCode = text(values, "equipmentCode");
            String group = text(values, "operationGroup");
            if (equipmentCode != null && !repository.equipmentExists(equipmentCode)) {
                throw rowError(row, "加工机台/设备编码不存在：" + equipmentCode);
            }
            if (group == null && equipmentCode != null) {
                group = repository.findEquipmentGroup(equipmentCode);
            }
            if (group == null) {
                throw rowError(row, "缺少工序组 operationGroup，且无法由已存在的加工机台推导");
            }
            int seq = intValue(values, "seqNo", row, "工序序号");
            String operationName = requiredText(row, values, "operationName");
            double setup = doubleValue(values, "setupMinutes");
            double unit = doubleValue(values, "unitMinutes");
            plans.add(new RoutePlan(routeCode, seq, operationName, group, equipmentCode,
                    equipmentFieldPresent, setup, unit));
        }

        for (String routeCode : missingRoutes) {
            String product = newRouteProducts.get(routeCode);
            String label = product + " / " + routeCode;
            if (label.length() > 256) {
                label = label.substring(0, 256);
            }
            repository.insertRoute(routeCode, newRouteLines.get(routeCode), product, label);
        }
        for (RoutePlan plan : plans) {
            repository.upsertRouteOperation(new RouteOperationData(plan.routeCode(), plan.seqNo(),
                    plan.operationName(), plan.operationGroup(), plan.designatedEquipmentCode(),
                    plan.equipmentFieldPresent(), plan.setupMinutes(), plan.unitMinutes()));
        }
        return plans.size();
    }

    private int commitHistoryReferences(List<Row> rows) {
        // V9 rows already retain raw/normalized values and HISTORY_ORDER_REFERENCE.
        // Confirming the batch is the commit; no live sales order or schedule is created.
        for (Row row : rows) {
            values(row);
        }
        return rows.size();
    }

    private int commitOrders(List<Row> rows) {
        Map<String, List<RouteSummary>> routeCache = new HashMap<>();
        List<OrderPlan> plans = new ArrayList<>();
        for (Row row : rows) {
            if (row.committed()) {
                continue;
            }
            Map<String, Object> values = values(row);
            String customerOrderNo = requiredText(row, values, "customerOrderNo");
            String productName = requiredText(row, values, "productName");
            String productionNo = text(values, "productionNo");
            if (productionNo != null && orderMapper.selectByProductionNo(productionNo) != null) {
                throw rowError(row, "生产编号已存在：" + productionNo
                        + "；为避免重复插入，本批未创建订单或工序快照");
            }
            int qty = intValue(values, "qty", row, "数量");
            LocalDateTime dueAt = dateTimeValue(values, "dueAt", row, "要求交期");
            LocalDateTime readyAt = values.get("readyAt") == null
                    ? null : dateTimeValue(values, "readyAt", row, "可开工日期");
            String sizeCode = requiredText(row, values, "sizeCode");
            String lineCode = text(values, "lineCode");
            String routeCode = text(values, "routeCode");
            RouteSummary route;
            if (routeCode != null) {
                route = masterMapper.findActiveRouteByCode(routeCode);
                if (route == null) {
                    throw rowError(row, "工艺路线不存在或已停用：" + routeCode);
                }
            } else {
                String cacheKey = lineCode == null ? "*" : lineCode;
                List<RouteSummary> candidates = routeCache.computeIfAbsent(cacheKey,
                        key -> masterMapper.findActiveRoutes(lineCode)).stream()
                        .filter(candidate -> productName.equals(candidate.productName()))
                        .toList();
                if (candidates.isEmpty()) {
                    throw rowError(row, "未提供工艺路线，且无法按产品名称和产线匹配唯一启用路线");
                }
                if (candidates.size() > 1) {
                    throw rowError(row, "按产品名称匹配到多条工艺路线，请显式提供 routeCode");
                }
                route = candidates.getFirst();
                routeCode = route.code();
            }
            if (lineCode != null && !route.lineCode().equals(lineCode)) {
                throw rowError(row, "产线 " + lineCode + " 与工艺路线 " + routeCode
                        + " 的产线 " + route.lineCode() + " 不一致");
            }
            if (masterMapper.findRouteOperations(routeCode).isEmpty()) {
                throw rowError(row, "工艺路线还没有工序，不能创建订单：" + routeCode);
            }
            Boolean materialReady = booleanValue(values, "materialReady");
            Boolean programReady = booleanValue(values, "programReady");
            CreateRequest request = new CreateRequest(customerOrderNo, productionNo, productName,
                    qty, dueAt, readyAt, sizeCode, routeCode, materialReady, programReady);
            plans.add(new OrderPlan(request));
        }
        for (OrderPlan plan : plans) {
            // OrderService owns numbering, route validation and operation snapshot creation.
            orderService.create(plan.request());
        }
        return plans.size();
    }

    private Map<String, Object> values(Row row) {
        if (row.normalizedJson() == null || row.normalizedJson().isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> values = objectMapper.readValue(row.normalizedJson(), MAP_TYPE);
            values.remove("_warnings");
            values.remove("marking");
            return values;
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Invalid normalized JSON for import row " + row.id(), exception);
        }
    }

    private String requiredText(Row row, Map<String, Object> values, String field) {
        String value = text(values, field);
        if (value == null) {
            throw rowError(row, "缺少必填值 " + field);
        }
        return value;
    }

    private static String text(Map<String, Object> values, String field) {
        Object value = values.get(field);
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    private static int intValue(Map<String, Object> values, String field, Row row, String label) {
        Object value = values.get(field);
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException exception) {
            throw rowError(row, label + "不是有效整数");
        }
    }

    private static double doubleValue(Map<String, Object> values, String field) {
        Object value = values.get(field);
        return value instanceof Number number ? number.doubleValue() : 0.0d;
    }

    private static LocalDateTime dateTimeValue(Map<String, Object> values, String field,
                                                Row row, String label) {
        String value = text(values, field);
        if (value == null) {
            throw rowError(row, "缺少 " + label);
        }
        try {
            return LocalDateTime.parse(value);
        } catch (RuntimeException exception) {
            throw rowError(row, label + "不是有效日期时间");
        }
    }

    private static Boolean booleanValue(Map<String, Object> values, String field) {
        Object value = values.get(field);
        return value instanceof Boolean bool ? bool : null;
    }

    private static List<String> codeList(Map<String, Object> values, String field) {
        Object value = values.get(field);
        if (value instanceof List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        if (value == null) {
            return List.of();
        }
        return List.of(String.valueOf(value));
    }

    private static ApiException rowError(Row row, String message) {
        String location = row.sheetName() == null
                ? "第 " + row.rowNumber() + " 行"
                : row.sheetName() + " 第 " + row.rowNumber() + " 行";
        return ImportErrors.badRequest(location + "：" + message + "；整批未提交并已回滚");
    }

    private record EquipmentPlan(String code, String name, String machineGroup,
                                 String spec, String maxSize, List<String> lineCodes) {
    }

    private record PersonPlan(String code, String name, String skillLevel,
                              List<String> equipmentCodes) {
    }

    private record RoutePlan(String routeCode, int seqNo, String operationName,
                             String operationGroup, String designatedEquipmentCode,
                             boolean equipmentFieldPresent, double setupMinutes,
                             double unitMinutes) {
    }

    private record OrderPlan(CreateRequest request) {
    }
}
