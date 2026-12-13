-- PI5 (ADR 0022): which user acted for the business on a short-delivery report. Expand-first: two
-- nullable columns, which the previous release ignores. Existing rows stay null: with the party
-- 'owner', null means the owner, since nobody else could act then. A reseller has no user, so a user
-- id is only on the owner party's act. order_event needs no change: its rows already hold a user id.
ALTER TABLE discrepancy_report
  ADD COLUMN filed_by_user_id BIGINT REFERENCES app_user(id),
  ADD COLUMN resolved_by_user_id BIGINT REFERENCES app_user(id),
  ADD CONSTRAINT discrepancy_report_filed_by_user_owner
    CHECK (filed_by_user_id IS NULL OR filed_by = 'owner'),
  ADD CONSTRAINT discrepancy_report_resolved_by_user_owner
    CHECK (resolved_by_user_id IS NULL OR resolved_by = 'owner');

-- Resolving still changes nothing that was filed, and now that includes who filed it.
CREATE OR REPLACE FUNCTION discrepancy_report_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'discrepancy_report cannot be deleted';
  END IF;
  IF OLD.status <> 'open' THEN
    RAISE EXCEPTION 'a resolved discrepancy_report cannot change';
  END IF;
  IF NEW.status = 'open' THEN
    RAISE EXCEPTION 'a discrepancy_report changes only by being resolved';
  END IF;
  IF ROW(NEW.id, NEW.tenant_id, NEW.order_id, NEW.filed_by, NEW.filed_by_user_id, NEW.filed_at,
         NEW.note, NEW.shortfall_total, NEW.idempotency_key)
     IS DISTINCT FROM
     ROW(OLD.id, OLD.tenant_id, OLD.order_id, OLD.filed_by, OLD.filed_by_user_id, OLD.filed_at,
         OLD.note, OLD.shortfall_total, OLD.idempotency_key) THEN
    RAISE EXCEPTION 'resolving a discrepancy_report does not change what was filed';
  END IF;
  RETURN NEW;
END;
$$;
