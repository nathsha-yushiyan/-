ALTER TABLE workflow_request
    ADD COLUMN idempotency_key VARCHAR(80) NULL AFTER request_no,
    ADD COLUMN request_hash CHAR(64) NULL AFTER payload_json,
    ADD UNIQUE KEY uk_workflow_requester_idem (requested_by, idempotency_key);
