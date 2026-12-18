package com.machining.aps.importer;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Repository
public class ImportRepository {
    private final JdbcTemplate jdbc;

    public ImportRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long insertBatch(NewBatch batch) {
        String sql = """
                INSERT INTO import_batch (
                    import_type, original_filename, file_sha256, file_kind, status,
                    mapping_json, total_rows, valid_rows, failed_rows, committed_rows,
                    error_message, previewed_by, previewed_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?)
                """;
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, batch.importType());
            ps.setString(2, batch.originalFilename());
            ps.setString(3, batch.fileSha256());
            ps.setString(4, batch.fileKind());
            ps.setString(5, "PREVIEWED");
            ps.setString(6, batch.mappingJson());
            ps.setInt(7, batch.totalRows());
            ps.setInt(8, batch.validRows());
            ps.setInt(9, batch.failedRows());
            ps.setString(10, batch.errorMessage());
            setNullableLong(ps, 11, batch.previewedBy());
            setDateTime(ps, 12, batch.previewedAt());
            return ps;
        }, keys);
        Number key = keys.getKey();
        if (key == null) {
            throw new IllegalStateException("import_batch insert did not return an id");
        }
        return key.longValue();
    }

    public void insertRows(long batchId, List<NewRow> rows) {
        if (rows.isEmpty()) {
            return;
        }
        String sql = """
                INSERT INTO import_row (
                    batch_id, sheet_name, source_row_no, raw_json, normalized_json,
                    valid, error_message, action, entity_key, committed
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
                """;
        jdbc.batchUpdate(sql, rows, 500, (ps, row) -> {
            ps.setLong(1, batchId);
            ps.setString(2, row.sheetName());
            ps.setInt(3, row.rowNumber());
            ps.setString(4, row.rawJson());
            ps.setString(5, row.normalizedJson());
            ps.setBoolean(6, row.valid());
            ps.setString(7, row.errorMessage());
            ps.setString(8, row.action());
            ps.setString(9, row.entityKey());
        });
    }

    public Batch findBatch(long id) {
        List<Batch> rows = jdbc.query("SELECT " + BATCH_COLUMNS + " FROM import_batch WHERE id = ?",
                BATCH_MAPPER, id);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    public Batch lockBatch(long id) {
        List<Batch> rows = jdbc.query("SELECT " + BATCH_COLUMNS
                        + " FROM import_batch WHERE id = ? FOR UPDATE", BATCH_MAPPER, id);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    public List<Row> findRows(long batchId, boolean errorsOnly, int limit, int offset) {
        String sql = "SELECT " + ROW_COLUMNS + " FROM import_row WHERE batch_id = ?"
                + (errorsOnly ? " AND valid = 0" : "")
                + " ORDER BY id LIMIT ? OFFSET ?";
        return jdbc.query(sql, ROW_MAPPER, batchId, limit, offset);
    }

    public List<Row> findAllRows(long batchId) {
        return jdbc.query("SELECT " + ROW_COLUMNS
                + " FROM import_row WHERE batch_id = ? ORDER BY id", ROW_MAPPER, batchId);
    }

    public List<Row> findErrorRows(long batchId) {
        return jdbc.query("SELECT " + ROW_COLUMNS
                + " FROM import_row WHERE batch_id = ? AND valid = 0 ORDER BY id", ROW_MAPPER, batchId);
    }

    public void markRowsCommitted(long batchId) {
        jdbc.update("UPDATE import_row SET committed = 1 WHERE batch_id = ? AND valid = 1 AND committed = 0",
                batchId);
    }

    public void markBatchCommitted(long batchId, int committedRows, Long userId, LocalDateTime at) {
        jdbc.update("""
                UPDATE import_batch
                SET status = 'COMMITTED', committed_rows = ?, committed_by = ?, committed_at = ?,
                    error_message = NULL
                WHERE id = ?
                """, committedRows, userId, Timestamp.valueOf(at), batchId);
    }

    public boolean lineExists(String code) {
        return count("SELECT COUNT(*) FROM production_line WHERE code = ?", code) > 0;
    }

    public boolean equipmentExists(String code) {
        return count("SELECT COUNT(*) FROM equipment WHERE code = ?", code) > 0;
    }

    public String findEquipmentGroup(String code) {
        List<String> groups = jdbc.query("SELECT machine_group FROM equipment WHERE code = ?",
                (rs, rowNum) -> rs.getString(1), code);
        return groups.isEmpty() ? null : groups.getFirst();
    }

    public boolean routeExists(String code) {
        return count("SELECT COUNT(*) FROM process_route WHERE code = ?", code) > 0;
    }

    public void upsertEquipment(EquipmentData data) {
        jdbc.update("""
                INSERT INTO equipment (code, name, machine_group, spec, max_size, active)
                VALUES (?, ?, ?, ?, COALESCE(?, 'small'), 1)
                ON DUPLICATE KEY UPDATE
                    name = VALUES(name),
                    machine_group = VALUES(machine_group),
                    spec = COALESCE(VALUES(spec), spec),
                    max_size = COALESCE(?, max_size),
                    active = 1
                """, data.code(), data.name(), data.machineGroup(), data.spec(), data.maxSize(),
                data.maxSize());
    }

    public void linkEquipmentLine(String equipmentCode, String lineCode) {
        jdbc.update("INSERT IGNORE INTO equipment_line (equipment_code, line_code) VALUES (?, ?)",
                equipmentCode, lineCode);
    }

    public void upsertPerson(PersonData data) {
        jdbc.update("""
                INSERT INTO person (code, name, skill_level, active)
                VALUES (?, ?, ?, 1)
                ON DUPLICATE KEY UPDATE
                    name = VALUES(name),
                    skill_level = COALESCE(VALUES(skill_level), skill_level),
                    active = 1
                """, data.code(), data.name(), data.skillLevel());
    }

    public void linkPersonEquipment(String personCode, String equipmentCode) {
        jdbc.update("""
                INSERT IGNORE INTO person_equipment_qualification (person_code, equipment_code)
                VALUES (?, ?)
                """, personCode, equipmentCode);
    }

    public void insertRoute(String code, String lineCode, String productName, String label) {
        jdbc.update("""
                INSERT INTO process_route (code, line_code, product_name, label, active)
                VALUES (?, ?, ?, ?, 1)
                """, code, lineCode, productName, label);
    }

    public void upsertRouteOperation(RouteOperationData data) {
        String equipmentUpdate = data.overwriteDesignatedEquipment()
                ? "designated_equipment_code = VALUES(designated_equipment_code),"
                : "";
        String sql = """
                INSERT INTO route_operation (
                    route_code, seq_no, operation_name, operation_group,
                    designated_equipment_code, setup_minutes, unit_minutes
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE
                    operation_name = VALUES(operation_name),
                    operation_group = VALUES(operation_group),
                    %s
                    setup_minutes = VALUES(setup_minutes),
                    unit_minutes = VALUES(unit_minutes)
                """.formatted(equipmentUpdate);
        jdbc.update(sql, data.routeCode(), data.seqNo(), data.operationName(),
                data.operationGroup(), data.designatedEquipmentCode(),
                data.setupMinutes(), data.unitMinutes());
    }

    public void saveMapping(String importType, String name, String mappingJson,
                            String fingerprint, Long userId) {
        jdbc.update("""
                INSERT INTO import_mapping (
                    import_type, name, mapping_json, header_fingerprint, created_by
                ) VALUES (?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE
                    mapping_json = VALUES(mapping_json),
                    header_fingerprint = VALUES(header_fingerprint)
                """, importType, name, mappingJson, fingerprint, userId);
    }

    public Mapping findMapping(String importType, String name) {
        List<Mapping> rows = jdbc.query("SELECT " + MAPPING_COLUMNS
                        + " FROM import_mapping WHERE import_type = ? AND name = ?",
                MAPPING_MAPPER, importType, name);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    public List<Mapping> findMappings(String importType) {
        if (importType == null) {
            return jdbc.query("SELECT " + MAPPING_COLUMNS + " FROM import_mapping ORDER BY import_type, name",
                    MAPPING_MAPPER);
        }
        return jdbc.query("SELECT " + MAPPING_COLUMNS
                + " FROM import_mapping WHERE import_type = ? ORDER BY name", MAPPING_MAPPER, importType);
    }

    private int count(String sql, String code) {
        Integer value = jdbc.queryForObject(sql, Integer.class, code);
        return value == null ? 0 : value;
    }

    private static void setNullableLong(PreparedStatement ps, int index, Long value) throws java.sql.SQLException {
        if (value == null) {
            ps.setNull(index, java.sql.Types.BIGINT);
        } else {
            ps.setLong(index, value);
        }
    }

    private static void setDateTime(PreparedStatement ps, int index, LocalDateTime value)
            throws java.sql.SQLException {
        if (value == null) {
            ps.setNull(index, java.sql.Types.TIMESTAMP);
        } else {
            ps.setTimestamp(index, Timestamp.valueOf(value));
        }
    }

    private static LocalDateTime dateTime(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toLocalDateTime();
    }

    private static final String BATCH_COLUMNS = """
            id, import_type, original_filename, file_sha256, file_kind, status, mapping_json,
            total_rows, valid_rows, failed_rows, committed_rows, error_message,
            previewed_by, committed_by, created_at, previewed_at, committed_at
            """;

    private static final String ROW_COLUMNS = """
            id, batch_id, sheet_name, source_row_no, raw_json, normalized_json, valid,
            error_message, action, entity_key, committed
            """;

    private static final String MAPPING_COLUMNS = """
            id, import_type, name, mapping_json, header_fingerprint, created_by, created_at, updated_at
            """;

    private static final RowMapper<Batch> BATCH_MAPPER = (rs, rowNum) -> new Batch(
            rs.getLong("id"), rs.getString("import_type"), rs.getString("original_filename"),
            rs.getString("file_sha256"), rs.getString("file_kind"), rs.getString("status"),
            rs.getString("mapping_json"), rs.getInt("total_rows"), rs.getInt("valid_rows"),
            rs.getInt("failed_rows"), rs.getInt("committed_rows"), rs.getString("error_message"),
            nullableLong(rs, "previewed_by"), nullableLong(rs, "committed_by"),
            dateTime(rs, "created_at"), dateTime(rs, "previewed_at"), dateTime(rs, "committed_at")
    );

    private static final RowMapper<Row> ROW_MAPPER = (rs, rowNum) -> new Row(
            rs.getLong("id"), rs.getLong("batch_id"), rs.getString("sheet_name"),
            rs.getInt("source_row_no"), rs.getString("raw_json"), rs.getString("normalized_json"),
            rs.getBoolean("valid"), rs.getString("error_message"), rs.getString("action"),
            rs.getString("entity_key"), rs.getBoolean("committed")
    );

    private static final RowMapper<Mapping> MAPPING_MAPPER = (rs, rowNum) -> new Mapping(
            rs.getLong("id"), rs.getString("import_type"), rs.getString("name"),
            rs.getString("mapping_json"), rs.getString("header_fingerprint"),
            nullableLong(rs, "created_by"), dateTime(rs, "created_at"), dateTime(rs, "updated_at")
    );

    private static Long nullableLong(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    public record NewBatch(
            String importType, String originalFilename, String fileSha256, String fileKind,
            String mappingJson, int totalRows, int validRows, int failedRows,
            String errorMessage, Long previewedBy, LocalDateTime previewedAt
    ) {
    }

    public record NewRow(
            String sheetName, int rowNumber, String rawJson, String normalizedJson,
            boolean valid, String errorMessage, String action, String entityKey
    ) {
    }

    public record Batch(
            long id, String importType, String originalFilename, String fileSha256,
            String fileKind, String status, String mappingJson, int totalRows, int validRows,
            int failedRows, int committedRows, String errorMessage, Long previewedBy,
            Long committedBy, LocalDateTime createdAt, LocalDateTime previewedAt,
            LocalDateTime committedAt
    ) {
    }

    public record Row(
            long id, long batchId, String sheetName, int rowNumber, String rawJson,
            String normalizedJson, boolean valid, String errorMessage, String action,
            String entityKey, boolean committed
    ) {
    }

    public record Mapping(
            long id, String importType, String name, String mappingJson,
            String headerFingerprint, Long createdBy, LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
    }

    public record EquipmentData(String code, String name, String machineGroup,
                                String spec, String maxSize) {
    }

    public record PersonData(String code, String name, String skillLevel) {
    }

    public record RouteOperationData(String routeCode, int seqNo, String operationName,
                                     String operationGroup, String designatedEquipmentCode,
                                     boolean overwriteDesignatedEquipment,
                                     double setupMinutes, double unitMinutes) {
        public RouteOperationData(String routeCode, int seqNo, String operationName,
                                  String operationGroup, String designatedEquipmentCode,
                                  double setupMinutes, double unitMinutes) {
            this(routeCode, seqNo, operationName, operationGroup, designatedEquipmentCode,
                    true, setupMinutes, unitMinutes);
        }
    }
}
