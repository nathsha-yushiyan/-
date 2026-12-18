ALTER TABLE rework_task
    ADD COLUMN request_key VARCHAR(128) NULL AFTER source_report_id,
    ADD UNIQUE KEY uk_rework_creator_request (created_by, request_key),
    ADD INDEX idx_rework_source_status (source_report_id, status);
