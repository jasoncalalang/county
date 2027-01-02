-- Live updates (PI20, ADR 0029): a write to a business tells every pod that listens which business it
-- was, with the schema, because a channel is of the whole database. PostgreSQL sends it when the
-- transaction commits, never when it rolls back, and once for a transaction however many rows it wrote.
-- Expand-only (ADR 0009): the release before (V39) writes as it did, and what nobody hears is dropped.

CREATE FUNCTION county_changed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  PERFORM pg_notify('county_changed',
    TG_TABLE_SCHEMA || ':' || CASE TG_OP WHEN 'DELETE' THEN OLD.tenant_id ELSE NEW.tenant_id END);
  RETURN NULL;
END;
$$;

CREATE FUNCTION county_business_changed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  PERFORM pg_notify('county_changed',
    TG_TABLE_SCHEMA || ':' || CASE TG_OP WHEN 'DELETE' THEN OLD.id ELSE NEW.id END);
  RETURN NULL;
END;
$$;

-- The tables that are left out, with the reason of each, are in LiveTable of the tests, which fail for a
-- new table that is in neither.
-- A trigger locks its table against who writes it until this file is done, and a pod of the release
-- before may be serving: a placement writes sales_order and then business. So all the locks are taken at
-- once or none is, and this file never waits while it holds one: then no request can be in a deadlock
-- with it. Where some table is always busy for 5 seconds the file fails, and so does the start of the
-- pod, which is tried again.
DO $$
DECLARE
  tables CONSTANT text[] := ARRAY[
    'branch', 'cutoff_override', 'delivery_blackout', 'discrepancy_line', 'discrepancy_report',
    'order_event', 'order_line', 'payment', 'payment_allocation', 'payment_session', 'payment_void',
    'price_tier', 'product', 'product_tier_price', 'product_variant', 'production_run',
    'production_run_line', 'purchase_order', 'purchase_order_line', 'purchase_receipt',
    'purchase_receipt_line', 'quote', 'quote_line', 'recipe', 'recipe_line', 'reseller', 'sales_order',
    'selling_unit', 'selling_unit_tier_price', 'staff_member', 'stock_level', 'stock_lot',
    'stock_movement', 'stock_transfer', 'supplier', 'unit'];
  give_up CONSTANT timestamptz := clock_timestamp() + interval '5 seconds';
  written text;
BEGIN
  LOOP
    BEGIN
      EXECUTE 'LOCK TABLE business, notification, ' || array_to_string(tables, ', ')
        || ' IN SHARE ROW EXCLUSIVE MODE NOWAIT';
      EXIT;
    EXCEPTION WHEN lock_not_available THEN
      IF clock_timestamp() > give_up THEN RAISE; END IF;
    END;
    PERFORM pg_sleep(0.05);
  END LOOP;
  FOREACH written IN ARRAY tables LOOP
    EXECUTE format('CREATE TRIGGER county_changed AFTER INSERT OR UPDATE OR DELETE ON %I'
      ' FOR EACH ROW EXECUTE FUNCTION county_changed()', written);
  END LOOP;
END;
$$;

CREATE TRIGGER county_changed AFTER INSERT OR UPDATE OR DELETE ON business
  FOR EACH ROW EXECUTE FUNCTION county_business_changed();

-- Its rows are updated only to say that a round has seen to them, which no screen shows.
CREATE TRIGGER county_changed AFTER INSERT ON notification
  FOR EACH ROW EXECUTE FUNCTION county_changed();
