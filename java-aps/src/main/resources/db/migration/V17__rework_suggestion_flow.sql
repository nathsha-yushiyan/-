-- V17: inspection-triggered rework suggestions confirmed by the planner (#61).
-- SUGGESTED rework rows are created by a REWORK disposition and do NOT occupy
-- capacity until a planner confirms them (status OPEN, lot_operation.rework_qty
-- is incremented and the scheduler picks the extra demand up).

ALTER TABLE rework_task
    ADD COLUMN quality_inspection_id BIGINT NULL AFTER request_key,
    ADD COLUMN confirmed_by BIGINT NULL AFTER created_by,
    ADD COLUMN confirmed_at DATETIME NULL AFTER confirmed_by,
    ADD CONSTRAINT fk_rework_inspection
        FOREIGN KEY (quality_inspection_id) REFERENCES inspection_record(id),
    ADD CONSTRAINT fk_rework_confirmed_user
        FOREIGN KEY (confirmed_by) REFERENCES app_user(id),
    -- At most one rework (suggestion or confirmed task) per inspection record.
    -- MySQL permits multiple NULLs, so manually registered reworks are unaffected.
    ADD UNIQUE KEY uk_rework_inspection (quality_inspection_id);
