-- V7: inspection evidence, retained attachments, rework and outsourcing loops.

CREATE TABLE inspection_record (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    production_no VARCHAR(64) NOT NULL,
    order_id BIGINT NOT NULL,
    lot_id BIGINT NULL,
    order_operation_id BIGINT NULL,
    inspection_type VARCHAR(32) NOT NULL,
    result VARCHAR(24) NOT NULL,
    measured_values_json JSON NULL,
    defect_reason VARCHAR(256) NULL,
    disposition VARCHAR(32) NULL,
    inspector_person_code VARCHAR(32) NULL,
    inspected_at DATETIME NOT NULL,
    note VARCHAR(512) NULL,
    retention_until DATETIME NOT NULL,
    created_by BIGINT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    INDEX idx_inspection_production (production_no, inspected_at),
    INDEX idx_inspection_order (order_id, inspection_type, result),
    INDEX idx_inspection_pending (inspection_type, result, inspected_at),
    CONSTRAINT fk_inspection_order FOREIGN KEY (order_id) REFERENCES sales_order(id),
    CONSTRAINT fk_inspection_lot FOREIGN KEY (lot_id) REFERENCES production_lot(id),
    CONSTRAINT fk_inspection_operation FOREIGN KEY (order_operation_id) REFERENCES order_operation(id),
    CONSTRAINT fk_inspection_person FOREIGN KEY (inspector_person_code) REFERENCES person(code),
    CONSTRAINT fk_inspection_user FOREIGN KEY (created_by) REFERENCES app_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE quality_attachment (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    inspection_id BIGINT NULL,
    original_name VARCHAR(255) NOT NULL,
    content_type VARCHAR(128) NOT NULL,
    file_size BIGINT NOT NULL,
    sha256 CHAR(64) NOT NULL,
    content LONGBLOB NOT NULL,
    retention_until DATETIME NOT NULL,
    uploaded_by BIGINT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    INDEX idx_quality_attachment_inspection (inspection_id),
    INDEX idx_quality_attachment_retention (retention_until),
    CONSTRAINT fk_quality_attachment_inspection FOREIGN KEY (inspection_id) REFERENCES inspection_record(id),
    CONSTRAINT fk_quality_attachment_user FOREIGN KEY (uploaded_by) REFERENCES app_user(id),
    CONSTRAINT chk_quality_attachment_size CHECK (file_size > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE rework_task (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    order_id BIGINT NOT NULL,
    lot_id BIGINT NOT NULL,
    order_operation_id BIGINT NOT NULL,
    source_report_id BIGINT NULL,
    production_no VARCHAR(64) NOT NULL,
    reason VARCHAR(512) NOT NULL,
    qty INT NOT NULL,
    quality_loss DECIMAL(12,2) NOT NULL DEFAULT 0,
    route_code VARCHAR(32) NULL,
    setup_minutes DECIMAL(10,2) NOT NULL DEFAULT 0,
    unit_minutes DECIMAL(10,2) NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'OPEN',
    created_by BIGINT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    closed_at DATETIME NULL,
    INDEX idx_rework_order_status (order_id, status),
    CONSTRAINT fk_rework_order FOREIGN KEY (order_id) REFERENCES sales_order(id),
    CONSTRAINT fk_rework_lot FOREIGN KEY (lot_id) REFERENCES production_lot(id),
    CONSTRAINT fk_rework_operation FOREIGN KEY (order_operation_id) REFERENCES order_operation(id),
    CONSTRAINT fk_rework_report FOREIGN KEY (source_report_id) REFERENCES work_report(id),
    CONSTRAINT fk_rework_route FOREIGN KEY (route_code) REFERENCES process_route(code),
    CONSTRAINT fk_rework_user FOREIGN KEY (created_by) REFERENCES app_user(id),
    CONSTRAINT chk_rework_qty CHECK (qty > 0 AND quality_loss >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE outsourcing_vendor (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(128) NOT NULL UNIQUE,
    contact VARCHAR(64) NULL,
    phone VARCHAR(32) NULL,
    default_lead_days DECIMAL(8,2) NOT NULL DEFAULT 3,
    active TINYINT(1) NOT NULL DEFAULT 1,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE outsourcing_order (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    vendor_id BIGINT NULL,
    vendor_name VARCHAR(128) NOT NULL,
    order_id BIGINT NOT NULL,
    lot_id BIGINT NOT NULL,
    order_operation_id BIGINT NOT NULL,
    outsourcing_no VARCHAR(64) NOT NULL,
    qty INT NOT NULL,
    sent_at DATETIME NULL,
    expected_return_at DATETIME NULL,
    returned_at DATETIME NULL,
    accepted_at DATETIME NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PLANNED',
    cost DECIMAL(12,2) NULL,
    note VARCHAR(512) NULL,
    created_by BIGINT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_outsourcing_no (outsourcing_no),
    INDEX idx_outsourcing_expected (status, expected_return_at),
    INDEX idx_outsourcing_order (order_id, status),
    CONSTRAINT fk_outsourcing_vendor FOREIGN KEY (vendor_id) REFERENCES outsourcing_vendor(id),
    CONSTRAINT fk_outsourcing_order_sales FOREIGN KEY (order_id) REFERENCES sales_order(id),
    CONSTRAINT fk_outsourcing_lot FOREIGN KEY (lot_id) REFERENCES production_lot(id),
    CONSTRAINT fk_outsourcing_operation FOREIGN KEY (order_operation_id) REFERENCES order_operation(id),
    CONSTRAINT fk_outsourcing_user FOREIGN KEY (created_by) REFERENCES app_user(id),
    CONSTRAINT chk_outsourcing_qty CHECK (qty > 0 AND (cost IS NULL OR cost >= 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE outsourcing_event (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    outsourcing_order_id BIGINT NOT NULL,
    event_type VARCHAR(32) NOT NULL,
    event_at DATETIME NOT NULL,
    qty INT NULL,
    note VARCHAR(512) NULL,
    created_by BIGINT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    INDEX idx_outsourcing_event_order (outsourcing_order_id, event_at),
    CONSTRAINT fk_outsourcing_event_order FOREIGN KEY (outsourcing_order_id) REFERENCES outsourcing_order(id),
    CONSTRAINT fk_outsourcing_event_user FOREIGN KEY (created_by) REFERENCES app_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
