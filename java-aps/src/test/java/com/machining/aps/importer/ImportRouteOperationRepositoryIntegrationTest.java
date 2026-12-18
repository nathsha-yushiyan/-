package com.machining.aps.importer;

import com.machining.aps.importer.ImportRepository.RouteOperationData;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ImportRouteOperationRepositoryIntegrationTest {
    @Autowired
    private ImportRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void missingEquipmentColumnPreservesExistingValueWhileExplicitBlankClearsIt() {
        String routeCode = "IT-R-" + UUID.randomUUID().toString().substring(0, 8);
        jdbcTemplate.update("""
                INSERT INTO process_route (code, line_code, product_name, label, active)
                VALUES (?, 'flex', '虚拟导入零件', '虚拟导入路线', 1)
                """, routeCode);

        repository.upsertRouteOperation(data(routeCode, "M01", true));
        assertThat(currentEquipment(routeCode)).isEqualTo("M01");

        repository.upsertRouteOperation(data(routeCode, null, false));
        assertThat(currentEquipment(routeCode)).isEqualTo("M01");

        repository.upsertRouteOperation(data(routeCode, null, true));
        assertThat(currentEquipment(routeCode)).isNull();
    }

    private String currentEquipment(String routeCode) {
        return jdbcTemplate.queryForObject("""
                SELECT designated_equipment_code
                FROM route_operation
                WHERE route_code = ? AND seq_no = 1
                """, String.class, routeCode);
    }

    private static RouteOperationData data(String routeCode, String equipmentCode,
                                           boolean overwrite) {
        return new RouteOperationData(routeCode, 1, "虚拟工序", "three", equipmentCode,
                overwrite, 30.0, 2.0);
    }
}
