-- V6: configurable scheduling constraints. New values deliberately preserve V1 behavior.

ALTER TABLE sales_order
    ADD COLUMN customer_code VARCHAR(64) NULL AFTER customer_order_no,
    ADD COLUMN customer_level VARCHAR(16) NULL AFTER customer_code,
    ADD COLUMN order_type VARCHAR(24) NOT NULL DEFAULT 'NORMAL' AFTER customer_level,
    ADD COLUMN urgent_level INT NOT NULL DEFAULT 0 AFTER order_type,
    ADD COLUMN customer_po_line VARCHAR(64) NULL AFTER customer_order_no,
    ADD COLUMN due_basis VARCHAR(24) NOT NULL DEFAULT 'COMPLETION' AFTER due_at,
    ADD COLUMN shipping_buffer_minutes INT NOT NULL DEFAULT 0 AFTER due_basis,
    ADD COLUMN internal_due_at DATETIME NULL AFTER shipping_buffer_minutes,
    ADD COLUMN required_good_qty INT NULL AFTER qty,
    ADD COLUMN production_qty INT NULL AFTER required_good_qty,
    ADD COLUMN expected_scrap_rate DECIMAL(7,4) NOT NULL DEFAULT 0 AFTER production_qty,
    ADD COLUMN expected_rework_rate DECIMAL(7,4) NOT NULL DEFAULT 0 AFTER expected_scrap_rate,
    ADD COLUMN actual_received_at DATETIME NULL AFTER planned_due_at,
    ADD INDEX idx_sales_order_customer (customer_code, customer_level),
    ADD INDEX idx_sales_order_internal_due (internal_due_at, id);

UPDATE sales_order
SET internal_due_at = due_at,
    required_good_qty = qty,
    production_qty = qty
WHERE internal_due_at IS NULL;

ALTER TABLE equipment
    ADD COLUMN precision_level INT NOT NULL DEFAULT 0 AFTER max_size,
    ADD COLUMN parallel_capacity INT NOT NULL DEFAULT 1 AFTER precision_level;

ALTER TABLE route_operation
    ADD COLUMN designated_equipment_code VARCHAR(32) NULL AFTER operation_group,
    ADD COLUMN min_precision_level INT NOT NULL DEFAULT 0 AFTER designated_equipment_code,
    ADD COLUMN preparation_family VARCHAR(64) NULL AFTER min_precision_level,
    ADD COLUMN tool_group VARCHAR(64) NULL AFTER preparation_family,
    ADD COLUMN fixture_group VARCHAR(64) NULL AFTER tool_group,
    ADD COLUMN execution_mode VARCHAR(16) NOT NULL DEFAULT 'INTERNAL' AFTER fixture_group,
    ADD COLUMN first_article_required TINYINT(1) NOT NULL DEFAULT 0 AFTER execution_mode,
    ADD COLUMN inspection_required TINYINT(1) NOT NULL DEFAULT 0 AFTER first_article_required,
    ADD COLUMN wait_minutes INT NOT NULL DEFAULT 0 AFTER inspection_required,
    ADD COLUMN outsourcing_lead_days DECIMAL(8,2) NULL AFTER wait_minutes,
    ADD CONSTRAINT fk_route_operation_designated_equipment
        FOREIGN KEY (designated_equipment_code) REFERENCES equipment(code);

ALTER TABLE order_operation
    ADD COLUMN designated_equipment_code VARCHAR(32) NULL AFTER operation_group,
    ADD COLUMN min_precision_level INT NOT NULL DEFAULT 0 AFTER designated_equipment_code,
    ADD COLUMN preparation_family VARCHAR(64) NULL AFTER min_precision_level,
    ADD COLUMN tool_group VARCHAR(64) NULL AFTER preparation_family,
    ADD COLUMN fixture_group VARCHAR(64) NULL AFTER tool_group,
    ADD COLUMN execution_mode VARCHAR(16) NOT NULL DEFAULT 'INTERNAL' AFTER fixture_group,
    ADD COLUMN first_article_required TINYINT(1) NOT NULL DEFAULT 0 AFTER execution_mode,
    ADD COLUMN inspection_required TINYINT(1) NOT NULL DEFAULT 0 AFTER first_article_required,
    ADD COLUMN wait_minutes INT NOT NULL DEFAULT 0 AFTER inspection_required,
    ADD COLUMN outsourcing_lead_days DECIMAL(8,2) NULL AFTER wait_minutes,
    ADD CONSTRAINT fk_order_operation_designated_equipment
        FOREIGN KEY (designated_equipment_code) REFERENCES equipment(code);

CREATE TABLE equipment_group_efficiency (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    equipment_code VARCHAR(32) NOT NULL,
    operation_group VARCHAR(32) NOT NULL,
    efficiency DECIMAL(8,4) NOT NULL DEFAULT 1.0000
        COMMENT 'standard minutes / actual minutes; 1 preserves legacy behavior',
    batch_capacity INT NOT NULL DEFAULT 1,
    active TINYINT(1) NOT NULL DEFAULT 1,
    UNIQUE KEY uk_equipment_group_efficiency (equipment_code, operation_group),
    CONSTRAINT fk_efficiency_equipment FOREIGN KEY (equipment_code) REFERENCES equipment(code),
    CONSTRAINT chk_efficiency_value CHECK (efficiency > 0 AND batch_capacity > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE changeover_rule (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    from_family VARCHAR(64) NOT NULL,
    to_family VARCHAR(64) NOT NULL,
    changeover_minutes INT NOT NULL,
    active TINYINT(1) NOT NULL DEFAULT 1,
    UNIQUE KEY uk_changeover_family (from_family, to_family),
    CONSTRAINT chk_changeover_minutes CHECK (changeover_minutes >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE process_route
    ADD COLUMN route_group VARCHAR(64) NULL AFTER product_name,
    ADD INDEX idx_process_route_group (route_group, active);

CREATE TABLE order_route_option (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    order_id BIGINT NOT NULL,
    route_code VARCHAR(32) NOT NULL,
    selected TINYINT(1) NOT NULL DEFAULT 0,
    comparison_json JSON NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_order_route_option (order_id, route_code),
    CONSTRAINT fk_order_route_option_order FOREIGN KEY (order_id) REFERENCES sales_order(id),
    CONSTRAINT fk_order_route_option_route FOREIGN KEY (route_code) REFERENCES process_route(code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE schedule_task
    ADD COLUMN lot_id BIGINT NULL AFTER order_operation_id,
    ADD COLUMN split_no INT NOT NULL DEFAULT 0 AFTER lot_id,
    ADD COLUMN allocated_qty INT NOT NULL DEFAULT 0 AFTER split_no,
    ADD COLUMN route_code VARCHAR(32) NULL AFTER allocated_qty,
    ADD COLUMN frozen TINYINT(1) NOT NULL DEFAULT 0 AFTER locked;

UPDATE schedule_task st
JOIN production_lot l ON l.order_id = st.order_id AND l.lot_no = 'L01'
SET st.lot_id = l.id,
    st.allocated_qty = st.order_qty
WHERE st.lot_id IS NULL;

ALTER TABLE schedule_task
    MODIFY lot_id BIGINT NOT NULL,
    DROP INDEX uk_schedule_task_operation,
    ADD UNIQUE KEY uk_schedule_task_lot_split
        (run_id, order_operation_id, lot_id, split_no),
    ADD INDEX idx_schedule_task_lot (run_id, lot_id),
    ADD CONSTRAINT fk_schedule_task_lot FOREIGN KEY (lot_id) REFERENCES production_lot(id),
    ADD CONSTRAINT fk_schedule_task_route FOREIGN KEY (route_code) REFERENCES process_route(code);
