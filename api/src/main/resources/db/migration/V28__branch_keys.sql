-- A second branch (PI15, ADR 0024). What V27 left in place for the release before it goes: the keys
-- without a branch, and the triggers that gave a row or a save of the settings one. From here every
-- insert names its branch, and a business can have two.
-- The previous release (V27) starts on this schema and works: it names a branch on every row and
-- writes the first branch's calendar itself. A release older than that does not, and fails: its
-- inserts are refused rather than filed under the wrong branch (deploy/README.md). So this goes out
-- as a release of its own, once V27's has served.

-- As V27 takes them, and for its reason; the audit log, which a request writes last, comes last.
LOCK TABLE reseller, business, product, product_variant, sales_order, purchase_order, stock_level,
  stock_movement, cutoff_override, delivery_blackout, production_run, audit_entry
  IN ACCESS EXCLUSIVE MODE;

ALTER TABLE stock_level DROP CONSTRAINT stock_level_one_per_variant;
ALTER TABLE cutoff_override DROP CONSTRAINT cutoff_override_tenant_day_unique;
ALTER TABLE delivery_blackout DROP CONSTRAINT delivery_blackout_tenant_date_unique;

DROP TRIGGER fill_branch ON reseller;
DROP TRIGGER fill_branch ON sales_order;
DROP TRIGGER fill_branch ON purchase_order;
DROP TRIGGER fill_branch ON stock_level;
DROP TRIGGER fill_branch ON stock_movement;
DROP TRIGGER fill_branch ON cutoff_override;
DROP TRIGGER fill_branch ON delivery_blackout;
DROP TRIGGER fill_branch ON production_run;
DROP TRIGGER business_calendar_to_branch ON business;
DROP FUNCTION fill_first_branch();
DROP FUNCTION fill_resellers_branch();
DROP FUNCTION fill_levels_branch();
DROP FUNCTION business_calendar_to_branch();
DROP FUNCTION first_branch(BIGINT);

-- Every variant has a level at every branch, closed ones too, whichever of the two came last. Added
-- at once, neither would see the other, so both take one lock of the business first. It is taken in
-- these two triggers and nowhere else; no workflow takes the business row after a variant (ADR 0024).
CREATE OR REPLACE FUNCTION product_variant_stock_level() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  PERFORM pg_advisory_xact_lock(hashtextextended('county.levels:' || NEW.tenant_id, 0));
  INSERT INTO stock_level (tenant_id, variant_id, branch_id)
    SELECT NEW.tenant_id, NEW.id, b.id FROM branch b WHERE b.tenant_id = NEW.tenant_id ORDER BY b.id;
  RETURN NULL;
END;
$$;
CREATE FUNCTION branch_stock_levels() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  PERFORM pg_advisory_xact_lock(hashtextextended('county.levels:' || NEW.tenant_id, 0));
  INSERT INTO stock_level (tenant_id, variant_id, branch_id)
    SELECT v.tenant_id, v.id, NEW.id FROM product_variant v WHERE v.tenant_id = NEW.tenant_id
    ORDER BY v.id;
  RETURN NULL;
END;
$$;
CREATE TRIGGER branch_stock_levels AFTER INSERT ON branch
  FOR EACH ROW EXECUTE FUNCTION branch_stock_levels();

-- The branch an entry is about, beside its target.
ALTER TABLE audit_entry ADD COLUMN branch_id BIGINT,
  ADD FOREIGN KEY (tenant_id, branch_id) REFERENCES branch(tenant_id, id);
