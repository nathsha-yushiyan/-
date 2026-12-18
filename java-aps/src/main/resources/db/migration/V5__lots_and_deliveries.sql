-- V5: production lots, lot-level operation progress, split deliveries and report timing.
-- Existing orders receive one default lot so historical reports remain traceable.

CREATE TABLE production_lot (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    order_id BIGINT NOT NULL,
    lot_no VARCHAR(64) NOT NULL,
    qty INT NOT NULL,
    completed_qty INT NOT NULL DEFAULT 0,
    scrap_qty INT NOT NULL DEFAULT 0,
    rework_qty INT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    planned_start_at DATETIME NULL,
    actual_start_at DATETIME NULL,
    actual_end_at DATETIME NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_production_lot_no (order_id, lot_no),
    INDEX idx_production_lot_status (status, order_id),
    CONSTRAINT fk_production_lot_order FOREIGN KEY (order_id) REFERENCES sales_order(id),
    CONSTRAINT chk_production_lot_qty CHECK (qty > 0 AND completed_qty >= 0
        AND scrap_qty >= 0 AND rework_qty >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE lot_operation (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    lot_id BIGINT NOT NULL,
    order_operation_id BIGINT NOT NULL,
    planned_qty INT NOT NULL,
    completed_qty INT NOT NULL DEFAULT 0,
    scrap_qty INT NOT NULL DEFAULT 0,
    rework_qty INT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    locked TINYINT(1) NOT NULL DEFAULT 0,
    actual_start_at DATETIME NULL,
    actual_end_at DATETIME NULL,
    actual_equipment_code VARCHAR(32) NULL,
    actual_person_code VARCHAR(32) NULL,
    version INT NOT NULL DEFAULT 0,
    UNIQUE KEY uk_lot_operation (lot_id, order_operation_id),
    INDEX idx_lot_operation_operation (order_operation_id, status),
    CONSTRAINT fk_lot_operation_lot FOREIGN KEY (lot_id) REFERENCES production_lot(id),
    CONSTRAINT fk_lot_operation_order_operation FOREIGN KEY (order_operation_id) REFERENCES order_operation(id),
    CONSTRAINT fk_lot_operation_equipment FOREIGN KEY (actual_equipment_code) REFERENCES equipment(code),
    CONSTRAINT fk_lot_operation_person FOREIGN KEY (actual_person_code) REFERENCES person(code),
    CONSTRAINT chk_lot_operation_qty CHECK (planned_qty > 0 AND completed_qty >= 0
        AND completed_qty <= planned_qty AND scrap_qty >= 0 AND rework_qty >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE delivery_batch (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    order_id BIGINT NOT NULL,
    lot_id BIGINT NULL,
    delivery_no VARCHAR(64) NOT NULL,
    qty INT NOT NULL,
    planned_ship_at DATETIME NULL,
    actual_ship_at DATETIME NULL,
    received_at DATETIME NULL,
    receiver VARCHAR(128) NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PLANNED',
    note VARCHAR(512) NULL,
    created_by BIGINT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_delivery_batch_no (order_id, delivery_no),
    INDEX idx_delivery_batch_received (status, planned_ship_at, received_at),
    CONSTRAINT fk_delivery_batch_order FOREIGN KEY (order_id) REFERENCES sales_order(id),
    CONSTRAINT fk_delivery_batch_lot FOREIGN KEY (lot_id) REFERENCES production_lot(id),
    CONSTRAINT fk_delivery_batch_user FOREIGN KEY (created_by) REFERENCES app_user(id),
    CONSTRAINT chk_delivery_batch_qty CHECK (qty > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE work_report
    ADD COLUMN lot_id BIGINT NULL AFTER order_operation_id,
    ADD COLUMN lot_operation_id BIGINT NULL AFTER lot_id,
    ADD COLUMN started_at DATETIME NULL AFTER reported_at,
    ADD COLUMN ended_at DATETIME NULL AFTER started_at,
    ADD COLUMN defect_reason VARCHAR(256) NULL AFTER scrap_qty;

INSERT INTO production_lot (order_id, lot_no, qty, completed_qty, scrap_qty, status,
                            actual_start_at, actual_end_at)
SELECT o.id, 'L01', o.qty, 0, 0,
       CASE WHEN o.status = 'COMPLETED' THEN 'COMPLETED'
            WHEN EXISTS (SELECT 1 FROM order_operation op
                         WHERE op.order_id = o.id AND op.status <> 'PENDING') THEN 'IN_PROGRESS'
            ELSE 'PENDING' END,
       (SELECT MIN(op.actual_start_at) FROM order_operation op
        WHERE op.order_id = o.id),
       (SELECT MAX(op.actual_end_at) FROM order_operation op
        WHERE op.order_id = o.id AND op.actual_end_at IS NOT NULL)
FROM sales_order o;

INSERT INTO lot_operation (lot_id, order_operation_id, planned_qty, completed_qty, scrap_qty,
                           status, locked, actual_start_at, actual_end_at,
                           actual_equipment_code, actual_person_code)
SELECT l.id, op.id, op.planned_qty, op.completed_qty, op.scrap_qty, op.status, op.locked,
       op.actual_start_at, op.actual_end_at, op.actual_equipment_code, op.actual_person_code
FROM production_lot l
JOIN sales_order o ON o.id = l.order_id AND l.lot_no = 'L01'
JOIN order_operation op ON op.order_id = o.id;

UPDATE work_report wr
JOIN lot_operation lo ON lo.order_operation_id = wr.order_operation_id
SET wr.lot_id = lo.lot_id,
    wr.lot_operation_id = lo.id
WHERE wr.lot_id IS NULL;

ALTER TABLE work_report
    ADD INDEX idx_work_report_lot (lot_id, reported_at),
    ADD CONSTRAINT fk_work_report_lot FOREIGN KEY (lot_id) REFERENCES production_lot(id),
    ADD CONSTRAINT fk_work_report_lot_operation FOREIGN KEY (lot_operation_id) REFERENCES lot_operation(id);
