-- A product's minimum order per reseller per delivery date (PD9). 0 means none. Expand-first: the
-- previous release inserts products without the column and ignores it, so a rollback does not break.
ALTER TABLE product ADD COLUMN min_order_quantity NUMERIC(7,3) NOT NULL DEFAULT 0
  CONSTRAINT product_min_order_quantity_check
    CHECK (min_order_quantity >= 0 AND min_order_quantity <= 9999);

-- The tally a placement reads: a reseller's non-cancelled orders for one delivery date.
CREATE INDEX sales_order_reseller_delivery_idx
  ON sales_order (tenant_id, reseller_id, delivery_date, status);
