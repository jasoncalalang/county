-- Using credit (PI16, ADR 0026, 4): money left over of payments already recorded is put on an order,
-- as new lines of those payments. The lines of one use share its key, by which a request sent again
-- is found; a line written with its payment has none.
-- Expand-only (ADR 0009): the previous release (V30) reads and writes lines without it. Nothing else
-- is locked, and a request that waits for this table holds nothing this file asks for.
ALTER TABLE payment_allocation ADD COLUMN credit_key UUID;

-- Not unique: one use may take from several payments.
CREATE INDEX payment_allocation_credit_key ON payment_allocation (tenant_id, credit_key);
