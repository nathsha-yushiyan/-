-- Scheduling snapshots and execution resources. Existing rows are preserved.
ALTER TABLE schedule_run
    ADD COLUMN order_results_json JSON NULL AFTER metrics_json;

ALTER TABLE schedule_task
    ADD COLUMN op_index INT NOT NULL DEFAULT 0 AFTER order_operation_id;

ALTER TABLE equipment_downtime
    ADD COLUMN cancelled TINYINT(1) NOT NULL DEFAULT 0 AFTER kind;

ALTER TABLE person_leave
    ADD COLUMN cancelled TINYINT(1) NOT NULL DEFAULT 0 AFTER reason;

ALTER TABLE order_operation
    ADD COLUMN actual_equipment_code VARCHAR(32) NULL AFTER actual_end_at,
    ADD COLUMN actual_person_code VARCHAR(32) NULL AFTER actual_equipment_code,
    ADD CONSTRAINT fk_order_operation_equipment
        FOREIGN KEY (actual_equipment_code) REFERENCES equipment(code),
    ADD CONSTRAINT fk_order_operation_person
        FOREIGN KEY (actual_person_code) REFERENCES person(code);

CREATE INDEX idx_schedule_run_parent ON schedule_run(parent_run_id);
CREATE INDEX idx_downtime_active_window
    ON equipment_downtime(cancelled, start_at, end_at);
CREATE INDEX idx_leave_active_window
    ON person_leave(cancelled, start_at, end_at);
