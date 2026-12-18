-- V9: staged spreadsheet imports, saved mappings and asynchronous large scheduling jobs.

CREATE TABLE import_batch (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    import_type VARCHAR(32) NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    file_sha256 CHAR(64) NOT NULL,
    file_kind VARCHAR(16) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PREVIEWED',
    mapping_json JSON NULL,
    total_rows INT NOT NULL DEFAULT 0,
    valid_rows INT NOT NULL DEFAULT 0,
    failed_rows INT NOT NULL DEFAULT 0,
    committed_rows INT NOT NULL DEFAULT 0,
    error_message VARCHAR(1024) NULL,
    previewed_by BIGINT NULL,
    committed_by BIGINT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    previewed_at DATETIME NULL,
    committed_at DATETIME NULL,
    INDEX idx_import_batch_status (status, created_at),
    CONSTRAINT fk_import_batch_previewer FOREIGN KEY (previewed_by) REFERENCES app_user(id),
    CONSTRAINT fk_import_batch_committer FOREIGN KEY (committed_by) REFERENCES app_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE import_row (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    batch_id BIGINT NOT NULL,
    sheet_name VARCHAR(128) NULL,
    source_row_no INT NOT NULL,
    raw_json JSON NOT NULL,
    normalized_json JSON NULL,
    valid TINYINT(1) NOT NULL DEFAULT 0,
    error_message VARCHAR(1024) NULL,
    action VARCHAR(16) NOT NULL DEFAULT 'CREATE',
    entity_key VARCHAR(128) NULL,
    committed TINYINT(1) NOT NULL DEFAULT 0,
    INDEX idx_import_row_batch (batch_id, source_row_no),
    INDEX idx_import_row_valid (batch_id, valid, committed),
    CONSTRAINT fk_import_row_batch FOREIGN KEY (batch_id) REFERENCES import_batch(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE import_mapping (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    import_type VARCHAR(32) NOT NULL,
    name VARCHAR(128) NOT NULL,
    mapping_json JSON NOT NULL,
    header_fingerprint CHAR(64) NULL,
    created_by BIGINT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_import_mapping_name (import_type, name),
    CONSTRAINT fk_import_mapping_user FOREIGN KEY (created_by) REFERENCES app_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE schedule_job (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    requested_by BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'QUEUED',
    parameters_json JSON NULL,
    run_id BIGINT NULL,
    error_message VARCHAR(1024) NULL,
    progress INT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    started_at DATETIME NULL,
    finished_at DATETIME NULL,
    INDEX idx_schedule_job_status (status, created_at),
    CONSTRAINT fk_schedule_job_user FOREIGN KEY (requested_by) REFERENCES app_user(id),
    CONSTRAINT fk_schedule_job_run FOREIGN KEY (run_id) REFERENCES schedule_run(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_work_report_person_time ON work_report(person_code, reported_at);
CREATE INDEX idx_work_report_reporter_time ON work_report(reporter_user_id, reported_at);
CREATE INDEX idx_order_operation_order_status ON order_operation(order_id, seq_no, status);
CREATE INDEX idx_production_lot_order_status ON production_lot(order_id, status);
CREATE INDEX idx_delivery_order_received ON delivery_batch(order_id, received_at);
CREATE INDEX idx_schedule_run_status_created ON schedule_run(status, created_at, id);
