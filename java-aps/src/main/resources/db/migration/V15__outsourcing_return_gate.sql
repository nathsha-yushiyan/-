-- 回厂复检与外协单建立直接关联，作为验收硬门的查询依据。
ALTER TABLE inspection_record
    ADD COLUMN outsourcing_order_id BIGINT NULL AFTER order_operation_id,
    ADD INDEX idx_inspection_outsourcing (outsourcing_order_id, inspection_type, result),
    ADD CONSTRAINT fk_inspection_outsourcing
        FOREIGN KEY (outsourcing_order_id) REFERENCES outsourcing_order(id);

-- 历史已存在的回厂复检按订单/批次/工序回填外协单（一单对应一道外协工序）。
UPDATE inspection_record i
JOIN outsourcing_order o
  ON o.id = (
      SELECT o2.id FROM outsourcing_order o2
      WHERE o2.order_id = i.order_id
        AND (i.lot_id IS NULL OR o2.lot_id = i.lot_id)
        AND (i.order_operation_id IS NULL OR o2.order_operation_id = i.order_operation_id)
      ORDER BY o2.id LIMIT 1
  )
SET i.outsourcing_order_id = o.id
WHERE i.inspection_type = 'OUTSOURCING_RETURN'
  AND i.outsourcing_order_id IS NULL;

-- 回厂复检门：外协单验收（ACCEPTED）前必须存在 PASS 的回厂复检，
-- 或 CONDITIONAL_PASS + 让步接收(CONCESSION)处置。默认开启。
INSERT INTO system_setting (setting_key, setting_value, value_type, category, description) VALUES
('quality.outsourcing_return_gate','true','BOOLEAN','quality','外协单验收前是否强制回厂复检 PASS（或让步接收）；默认开启，未复检不得验收闭环');
