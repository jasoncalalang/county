-- Notifications (PI19, ADR 0028): the quote a notification is of, kept in its business as the order is.
-- Expand-only (ADR 0009): the previous release (V34) writes no notification.

-- A pod of the previous release may be serving while this runs. The key locks quote against who writes
-- it until this file is done: an acceptance, a decline or a quote being sent waits that long and then
-- goes on. It also locks notification, which only the release that brings these two files writes, and
-- no pod of that serves before both are done. Apart from V34 so that no file holds sales_order, and
-- with it every placement, while it waits for quote.
ALTER TABLE notification
  ADD FOREIGN KEY (tenant_id, quote_id) REFERENCES quote(tenant_id, id);
