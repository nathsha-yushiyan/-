CREATE TABLE production_line (
    code VARCHAR(32) PRIMARY KEY,
    name VARCHAR(128) NOT NULL,
    short_name VARCHAR(64) NOT NULL,
    description VARCHAR(512) NULL,
    color VARCHAR(16) NOT NULL,
    active TINYINT(1) NOT NULL DEFAULT 1
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE equipment (
    code VARCHAR(32) PRIMARY KEY,
    name VARCHAR(64) NOT NULL,
    machine_group VARCHAR(32) NOT NULL,
    spec VARCHAR(128) NULL,
    max_size VARCHAR(16) NOT NULL DEFAULT 'small',
    active TINYINT(1) NOT NULL DEFAULT 1,
    INDEX idx_equipment_group (machine_group)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE equipment_line (
    equipment_code VARCHAR(32) NOT NULL,
    line_code VARCHAR(32) NOT NULL,
    PRIMARY KEY (equipment_code, line_code),
    CONSTRAINT fk_equipment_line_equipment FOREIGN KEY (equipment_code) REFERENCES equipment(code),
    CONSTRAINT fk_equipment_line_line FOREIGN KEY (line_code) REFERENCES production_line(code),
    INDEX idx_equipment_line_line (line_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE person (
    code VARCHAR(32) PRIMARY KEY,
    name VARCHAR(64) NOT NULL,
    skill_level VARCHAR(32) NULL,
    active TINYINT(1) NOT NULL DEFAULT 1
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE person_equipment_qualification (
    person_code VARCHAR(32) NOT NULL,
    equipment_code VARCHAR(32) NOT NULL,
    PRIMARY KEY (person_code, equipment_code),
    CONSTRAINT fk_qualification_person FOREIGN KEY (person_code) REFERENCES person(code),
    CONSTRAINT fk_qualification_equipment FOREIGN KEY (equipment_code) REFERENCES equipment(code),
    INDEX idx_qualification_equipment (equipment_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE substitution_rule (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    from_group VARCHAR(32) NOT NULL,
    to_group VARCHAR(32) NOT NULL,
    priority INT NOT NULL DEFAULT 100,
    active TINYINT(1) NOT NULL DEFAULT 1,
    UNIQUE KEY uk_substitution (from_group, to_group)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE process_route (
    code VARCHAR(32) PRIMARY KEY,
    line_code VARCHAR(32) NOT NULL,
    product_name VARCHAR(128) NOT NULL,
    label VARCHAR(256) NOT NULL,
    active TINYINT(1) NOT NULL DEFAULT 1,
    CONSTRAINT fk_route_line FOREIGN KEY (line_code) REFERENCES production_line(code),
    INDEX idx_route_line (line_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE route_operation (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    route_code VARCHAR(32) NOT NULL,
    seq_no INT NOT NULL,
    operation_name VARCHAR(128) NOT NULL,
    operation_group VARCHAR(32) NOT NULL,
    setup_minutes DECIMAL(10,2) NOT NULL,
    unit_minutes DECIMAL(10,2) NOT NULL,
    UNIQUE KEY uk_route_operation_seq (route_code, seq_no),
    CONSTRAINT fk_route_operation_route FOREIGN KEY (route_code) REFERENCES process_route(code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE weekly_shift (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    weekday INT NOT NULL COMMENT '1=Monday ... 7=Sunday',
    start_minute INT NOT NULL COMMENT 'Minutes from midnight; end may exceed 1440',
    end_minute INT NOT NULL,
    active TINYINT(1) NOT NULL DEFAULT 1,
    UNIQUE KEY uk_weekly_shift (weekday, start_minute),
    CONSTRAINT chk_weekly_shift CHECK (start_minute >= 0 AND end_minute > start_minute AND end_minute <= 2880)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE calendar_exception (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    exception_date DATE NOT NULL,
    working TINYINT(1) NOT NULL DEFAULT 0,
    start_minute INT NULL,
    end_minute INT NULL,
    note VARCHAR(256) NULL,
    UNIQUE KEY uk_calendar_exception_date (exception_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE app_user (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(64) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    display_name VARCHAR(64) NOT NULL,
    role VARCHAR(16) NOT NULL,
    active TINYINT(1) NOT NULL DEFAULT 1,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE sales_order (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    customer_order_no VARCHAR(64) NOT NULL,
    production_no VARCHAR(64) NOT NULL,
    product_name VARCHAR(128) NOT NULL,
    qty INT NOT NULL,
    due_at DATETIME NOT NULL,
    planned_due_at DATETIME NULL,
    order_date DATETIME NOT NULL,
    ready_at DATETIME NOT NULL,
    size_code VARCHAR(16) NOT NULL DEFAULT 'small',
    route_code VARCHAR(32) NOT NULL,
    line_code VARCHAR(32) NOT NULL,
    material_ready TINYINT(1) NOT NULL DEFAULT 1,
    program_ready TINYINT(1) NOT NULL DEFAULT 1,
    status VARCHAR(16) NOT NULL DEFAULT 'OPEN',
    version INT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_sales_order_production_no (production_no),
    INDEX idx_sales_order_due (due_at, id),
    INDEX idx_sales_order_page (status, order_date, id),
    INDEX idx_sales_order_line (line_code),
    CONSTRAINT fk_sales_order_route FOREIGN KEY (route_code) REFERENCES process_route(code),
    CONSTRAINT fk_sales_order_line FOREIGN KEY (line_code) REFERENCES production_line(code),
    CONSTRAINT chk_sales_order_qty CHECK (qty > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE order_operation (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    order_id BIGINT NOT NULL,
    seq_no INT NOT NULL,
    operation_name VARCHAR(128) NOT NULL,
    operation_group VARCHAR(32) NOT NULL,
    setup_minutes DECIMAL(10,2) NOT NULL,
    unit_minutes DECIMAL(10,2) NOT NULL,
    planned_qty INT NOT NULL,
    completed_qty INT NOT NULL DEFAULT 0,
    scrap_qty INT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    locked TINYINT(1) NOT NULL DEFAULT 0,
    actual_start_at DATETIME NULL,
    actual_end_at DATETIME NULL,
    version INT NOT NULL DEFAULT 0,
    UNIQUE KEY uk_order_operation_seq (order_id, seq_no),
    INDEX idx_order_operation_status (status),
    CONSTRAINT fk_order_operation_order FOREIGN KEY (order_id) REFERENCES sales_order(id),
    CONSTRAINT chk_order_operation_qty CHECK (planned_qty > 0 AND completed_qty >= 0 AND completed_qty <= planned_qty AND scrap_qty >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE work_report (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    order_operation_id BIGINT NOT NULL,
    good_qty INT NOT NULL,
    scrap_qty INT NOT NULL DEFAULT 0,
    actual_minutes DECIMAL(10,2) NULL,
    equipment_code VARCHAR(32) NULL,
    person_code VARCHAR(32) NULL,
    reporter_user_id BIGINT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    reported_at DATETIME NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_work_report_idempotency (idempotency_key),
    INDEX idx_work_report_operation (order_operation_id, reported_at),
    CONSTRAINT fk_work_report_operation FOREIGN KEY (order_operation_id) REFERENCES order_operation(id),
    CONSTRAINT fk_work_report_equipment FOREIGN KEY (equipment_code) REFERENCES equipment(code),
    CONSTRAINT fk_work_report_person FOREIGN KEY (person_code) REFERENCES person(code),
    CONSTRAINT fk_work_report_user FOREIGN KEY (reporter_user_id) REFERENCES app_user(id),
    CONSTRAINT chk_work_report_qty CHECK (good_qty >= 0 AND scrap_qty >= 0 AND (good_qty > 0 OR scrap_qty > 0))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE equipment_downtime (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    equipment_code VARCHAR(32) NOT NULL,
    start_at DATETIME NOT NULL,
    end_at DATETIME NOT NULL,
    reason VARCHAR(256) NOT NULL,
    kind VARCHAR(32) NOT NULL DEFAULT 'failure',
    created_by BIGINT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    INDEX idx_downtime_equipment_window (equipment_code, start_at, end_at),
    CONSTRAINT fk_downtime_equipment FOREIGN KEY (equipment_code) REFERENCES equipment(code),
    CONSTRAINT fk_downtime_user FOREIGN KEY (created_by) REFERENCES app_user(id),
    CONSTRAINT chk_downtime_window CHECK (end_at > start_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE person_leave (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    person_code VARCHAR(32) NOT NULL,
    start_at DATETIME NOT NULL,
    end_at DATETIME NOT NULL,
    reason VARCHAR(256) NOT NULL,
    created_by BIGINT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    INDEX idx_leave_person_window (person_code, start_at, end_at),
    CONSTRAINT fk_leave_person FOREIGN KEY (person_code) REFERENCES person(code),
    CONSTRAINT fk_leave_user FOREIGN KEY (created_by) REFERENCES app_user(id),
    CONSTRAINT chk_leave_window CHECK (end_at > start_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE schedule_run (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    parent_run_id BIGINT NULL,
    trigger_type VARCHAR(32) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    baseline TINYINT(1) NOT NULL DEFAULT 0,
    parameters_json JSON NULL,
    metrics_json JSON NULL,
    note VARCHAR(512) NULL,
    created_by BIGINT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    published_at DATETIME NULL,
    INDEX idx_schedule_run_created (created_at, id),
    INDEX idx_schedule_run_status (status, published_at),
    CONSTRAINT fk_schedule_run_parent FOREIGN KEY (parent_run_id) REFERENCES schedule_run(id),
    CONSTRAINT fk_schedule_run_user FOREIGN KEY (created_by) REFERENCES app_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE schedule_task (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    run_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    order_operation_id BIGINT NOT NULL,
    equipment_code VARCHAR(32) NULL,
    person_code VARCHAR(32) NULL,
    start_at DATETIME NULL,
    end_at DATETIME NULL,
    standard_minutes INT NOT NULL DEFAULT 0,
    scheduled_minutes INT NOT NULL DEFAULT 0,
    order_qty INT NOT NULL DEFAULT 0,
    preferred TINYINT(1) NOT NULL DEFAULT 0,
    alternative TINYINT(1) NOT NULL DEFAULT 0,
    unassigned TINYINT(1) NOT NULL DEFAULT 0,
    locked TINYINT(1) NOT NULL DEFAULT 0,
    UNIQUE KEY uk_schedule_task_operation (run_id, order_operation_id),
    INDEX idx_schedule_task_equipment_time (run_id, equipment_code, start_at),
    INDEX idx_schedule_task_person_time (run_id, person_code, start_at),
    INDEX idx_schedule_task_order (run_id, order_id),
    CONSTRAINT fk_schedule_task_run FOREIGN KEY (run_id) REFERENCES schedule_run(id),
    CONSTRAINT fk_schedule_task_order FOREIGN KEY (order_id) REFERENCES sales_order(id),
    CONSTRAINT fk_schedule_task_operation FOREIGN KEY (order_operation_id) REFERENCES order_operation(id),
    CONSTRAINT fk_schedule_task_equipment FOREIGN KEY (equipment_code) REFERENCES equipment(code),
    CONSTRAINT fk_schedule_task_person FOREIGN KEY (person_code) REFERENCES person(code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE number_sequence (
    sequence_name VARCHAR(64) PRIMARY KEY,
    next_value BIGINT NOT NULL,
    version INT NOT NULL DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE audit_log (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    actor_user_id BIGINT NULL,
    action VARCHAR(64) NOT NULL,
    entity_type VARCHAR(64) NOT NULL,
    entity_id VARCHAR(64) NULL,
    detail_json JSON NULL,
    ip_address VARCHAR(64) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    INDEX idx_audit_entity (entity_type, entity_id, created_at),
    INDEX idx_audit_actor_time (actor_user_id, created_at),
    CONSTRAINT fk_audit_user FOREIGN KEY (actor_user_id) REFERENCES app_user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
