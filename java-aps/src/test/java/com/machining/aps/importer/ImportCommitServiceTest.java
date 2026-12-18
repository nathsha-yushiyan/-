package com.machining.aps.importer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.machining.aps.audit.AuditService;
import com.machining.aps.common.ApiException;
import com.machining.aps.common.BusinessClock;
import com.machining.aps.master.MasterMapper;
import com.machining.aps.master.MasterViews.RouteOperation;
import com.machining.aps.master.MasterViews.RouteSummary;
import com.machining.aps.order.OrderDtos.CreateRequest;
import com.machining.aps.order.OrderMapper;
import com.machining.aps.order.OrderService;
import com.machining.aps.importer.ImportRepository.Batch;
import com.machining.aps.importer.ImportRepository.RouteOperationData;
import com.machining.aps.importer.ImportRepository.Row;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ImportCommitServiceTest {
    @Mock private ImportRepository repository;
    @Mock private OrderService orderService;
    @Mock private OrderMapper orderMapper;
    @Mock private MasterMapper masterMapper;
    @Mock private AuditService auditService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private ImportCommitService service;

    @BeforeEach
    void setUp() {
        service = new ImportCommitService(repository, orderService, orderMapper, masterMapper,
                objectMapper, new BusinessClock("Asia/Shanghai"), auditService);
    }

    @Test
    void commitsValidEquipmentAndMarksBatch() throws Exception {
        Batch batch = batch("EQUIPMENT", "PREVIEWED", 1, 1, 0, 0);
        Row row = row(101, 9, true, false, "V-EQ-001", Map.of(
                "code", "V-EQ-001", "name", "虚拟设备", "machineGroup", "V-CNC",
                "maxSize", "small", "lineCodes", List.of()));
        when(repository.lockBatch(9)).thenReturn(batch);
        when(repository.findAllRows(9)).thenReturn(List.of(row));

        ImportDtos.CommitResponse result = service.commit(9);

        assertThat(result.committedRows()).isEqualTo(1);
        assertThat(result.idempotent()).isFalse();
        verify(repository).upsertEquipment(argThat(data -> data.code().equals("V-EQ-001")
                && data.name().equals("虚拟设备") && data.maxSize().equals("small")));
        verify(repository).markRowsCommitted(9);
        verify(repository).markBatchCommitted(org.mockito.ArgumentMatchers.eq(9L),
                org.mockito.ArgumentMatchers.eq(1), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.any(LocalDateTime.class));
    }

    @Test
    void repeatedCommitReturnsOriginalCountWithoutWritingAgain() {
        Batch batch = batch("EQUIPMENT", "COMMITTED", 7, 7, 0, 7);
        when(repository.lockBatch(9)).thenReturn(batch);

        ImportDtos.CommitResponse result = service.commit(9);

        assertThat(result.idempotent()).isTrue();
        assertThat(result.committedRows()).isEqualTo(7);
        verify(repository, never()).findAllRows(9);
        verify(repository, never()).upsertEquipment(org.mockito.ArgumentMatchers.any());
        verify(repository, never()).markRowsCommitted(9);
        verifyNoInteractions(orderService, orderMapper, masterMapper);
    }

    @Test
    void rejectsWholeBatchWhenAnyPreviewRowFailed() throws Exception {
        Batch batch = batch("WIP_ORDER", "PREVIEWED", 2, 1, 1, 0);
        Row valid = row(201, 9, true, false, "V-PROD-OK", Map.of("productionNo", "V-PROD-OK"));
        Row failed = row(202, 9, false, false, "V-PROD-BAD", Map.of("productionNo", "V-PROD-BAD"));
        when(repository.lockBatch(9)).thenReturn(batch);
        when(repository.findAllRows(9)).thenReturn(List.of(valid, failed));

        assertThatThrownBy(() -> service.commit(9))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("存在校验失败行");
        verify(orderService, never()).create(org.mockito.ArgumentMatchers.any());
        verify(repository, never()).markRowsCommitted(9);
    }

    @Test
    void historyPlanCommitOnlyArchivesReferenceRowsAndDoesNotCreateOrders() throws Exception {
        Batch batch = batch("HISTORY_PLAN", "PREVIEWED", 1, 1, 0, 0);
        Row row = row(401, 9, true, false, "V-HISTORY-01", Map.of(
                "productionNo", "V-HISTORY-01",
                "marking", "HISTORY_ORDER_REFERENCE"));
        when(repository.lockBatch(9)).thenReturn(batch);
        when(repository.findAllRows(9)).thenReturn(List.of(row));

        ImportDtos.CommitResponse result = service.commit(9);

        assertThat(result.committedRows()).isEqualTo(1);
        assertThat(result.idempotent()).isFalse();
        verifyNoInteractions(orderService, orderMapper, masterMapper);
        verify(repository).markRowsCommitted(9);
        verify(repository).markBatchCommitted(org.mockito.ArgumentMatchers.eq(9L),
                org.mockito.ArgumentMatchers.eq(1), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.any(LocalDateTime.class));
    }

    @Test
    void wipCommitDelegatesToExistingOrderServiceAndOperationSnapshotLogic() throws Exception {
        Batch batch = batch("WIP_ORDER", "PREVIEWED", 1, 1, 0, 0);
        Row row = row(301, 9, true, false, "V-PROD-W1", Map.of(
                "productionNo", "V-PROD-W1",
                "customerOrderNo", "V-CUST-W1",
                "productName", "虚拟零件",
                "qty", 10,
                "dueAt", "2026-12-31T18:00",
                "sizeCode", "small",
                "routeCode", "V-ROUTE-W1"));
        RouteSummary route = new RouteSummary("V-ROUTE-W1", "V-LINE-W1", "虚拟零件", "虚拟路线");
        when(repository.lockBatch(9)).thenReturn(batch);
        when(repository.findAllRows(9)).thenReturn(List.of(row));
        when(orderMapper.selectByProductionNo("V-PROD-W1")).thenReturn(null);
        when(masterMapper.findActiveRouteByCode("V-ROUTE-W1")).thenReturn(route);
        when(masterMapper.findRouteOperations("V-ROUTE-W1"))
                .thenReturn(List.of(new RouteOperation(1, "虚拟工序", "V-CNC", null, 30, 2)));

        service.commit(9);

        ArgumentCaptor<CreateRequest> captor = ArgumentCaptor.forClass(CreateRequest.class);
        verify(orderService).create(captor.capture());
        CreateRequest request = captor.getValue();
        assertThat(request.productionNo()).isEqualTo("V-PROD-W1");
        assertThat(request.customerOrderNo()).isEqualTo("V-CUST-W1");
        assertThat(request.qty()).isEqualTo(10);
        assertThat(request.routeCode()).isEqualTo("V-ROUTE-W1");
        assertThat(request.dueAt()).isEqualTo(LocalDateTime.of(2026, 12, 31, 18, 0));
        verify(repository).markBatchCommitted(org.mockito.ArgumentMatchers.eq(9L),
                org.mockito.ArgumentMatchers.eq(1), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.any(LocalDateTime.class));
    }

    @Test
    void routeHoursCommitPassesTrimmedDesignatedEquipmentToOperationUpsert() throws Exception {
        Batch batch = batch("ROUTE_HOURS", "PREVIEWED", 1, 1, 0, 0);
        Row row = row(501, 9, true, false, "V-ROUTE-E1:1", Map.of(
                "routeCode", "V-ROUTE-E1",
                "seqNo", 1,
                "operationName", "虚拟工序",
                "setupMinutes", 30.0,
                "unitMinutes", 2.5,
                "equipmentCode", "  V-EQ-001  "));
        RouteSummary route = new RouteSummary("V-ROUTE-E1", "V-LINE-01", "虚拟零件", "虚拟路线");
        when(repository.lockBatch(9)).thenReturn(batch);
        when(repository.findAllRows(9)).thenReturn(List.of(row));
        when(masterMapper.findActiveRouteByCode("V-ROUTE-E1")).thenReturn(route);
        when(repository.equipmentExists("V-EQ-001")).thenReturn(true);
        when(repository.findEquipmentGroup("V-EQ-001")).thenReturn("V-CNC");

        service.commit(9);

        ArgumentCaptor<RouteOperationData> captor = ArgumentCaptor.forClass(RouteOperationData.class);
        verify(repository).upsertRouteOperation(captor.capture());
        RouteOperationData data = captor.getValue();
        assertThat(data.routeCode()).isEqualTo("V-ROUTE-E1");
        assertThat(data.seqNo()).isEqualTo(1);
        assertThat(data.operationGroup()).isEqualTo("V-CNC");
        assertThat(data.designatedEquipmentCode()).isEqualTo("V-EQ-001");
        assertThat(data.overwriteDesignatedEquipment()).isTrue();
        verify(repository).equipmentExists("V-EQ-001");
        verify(repository).findEquipmentGroup("V-EQ-001");
    }

    @Test
    void routeHoursCommitPreservesExistingEquipmentWhenEquipmentColumnIsMissing() throws Exception {
        Batch batch = batch("ROUTE_HOURS", "PREVIEWED", 1, 1, 0, 0);
        Row row = row(502, 9, true, false, "V-ROUTE-E2:1", Map.of(
                "routeCode", "V-ROUTE-E2",
                "seqNo", 1,
                "operationName", "虚拟工序",
                "operationGroup", "V-CNC",
                "setupMinutes", 0.0,
                "unitMinutes", 4.0));
        RouteSummary route = new RouteSummary("V-ROUTE-E2", "V-LINE-01", "虚拟零件", "虚拟路线");
        when(repository.lockBatch(9)).thenReturn(batch);
        when(repository.findAllRows(9)).thenReturn(List.of(row));
        when(masterMapper.findActiveRouteByCode("V-ROUTE-E2")).thenReturn(route);

        service.commit(9);

        ArgumentCaptor<RouteOperationData> captor = ArgumentCaptor.forClass(RouteOperationData.class);
        verify(repository).upsertRouteOperation(captor.capture());
        assertThat(captor.getValue().designatedEquipmentCode()).isNull();
        assertThat(captor.getValue().overwriteDesignatedEquipment()).isFalse();
        verify(repository, never()).equipmentExists(org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void routeHoursCommitClearsDesignatedEquipmentWhenMappedCellIsExplicitlyBlank() throws Exception {
        Batch batch = batch("ROUTE_HOURS", "PREVIEWED", 1, 1, 0, 0);
        Row row = row(503, 9, true, false, "V-ROUTE-E3:1", Map.of(
                "routeCode", "V-ROUTE-E3",
                "seqNo", 1,
                "operationName", "虚拟工序",
                "operationGroup", "V-CNC",
                "equipmentCode", "",
                "setupMinutes", 0.0,
                "unitMinutes", 4.0));
        RouteSummary route = new RouteSummary("V-ROUTE-E3", "V-LINE-01", "虚拟零件", "虚拟路线");
        when(repository.lockBatch(9)).thenReturn(batch);
        when(repository.findAllRows(9)).thenReturn(List.of(row));
        when(masterMapper.findActiveRouteByCode("V-ROUTE-E3")).thenReturn(route);

        service.commit(9);

        ArgumentCaptor<RouteOperationData> captor = ArgumentCaptor.forClass(RouteOperationData.class);
        verify(repository).upsertRouteOperation(captor.capture());
        assertThat(captor.getValue().designatedEquipmentCode()).isNull();
        assertThat(captor.getValue().overwriteDesignatedEquipment()).isTrue();
        verify(repository, never()).equipmentExists(org.mockito.ArgumentMatchers.anyString());
    }

    private static Batch batch(String type, String status, int total, int valid,
                               int failed, int committed) {
        LocalDateTime now = LocalDateTime.of(2026, 12, 16, 10, 0);
        return new Batch(9, type, "virtual.csv", "0".repeat(64), "CSV", status,
                null, total, valid, failed, committed, null, null, null, now, now,
                "COMMITTED".equals(status) ? now : null);
    }

    private Row row(long id, long batchId, boolean valid, boolean committed,
                    String key, Map<String, Object> normalized) throws Exception {
        return new Row(id, batchId, "CSV", 2, "{}", objectMapper.writeValueAsString(normalized),
                valid, valid ? null : "虚拟校验失败", "UPSERT", key, committed);
    }
}
