-- Ordering hours and closed weekdays (PI2). The defaults mean always open. Expand-first: the previous
-- release inserts businesses without the columns and ignores them, so a rollback does not break.
-- The second branch names both times because a comparison with NULL is not false: without it, a start
-- with no end would pass the check.
ALTER TABLE business
  ADD COLUMN order_window_start TIME,
  ADD COLUMN order_window_end TIME,
  ADD COLUMN restricted_days INTEGER[] NOT NULL DEFAULT '{}',
  ADD CONSTRAINT business_order_window_check CHECK (
    (order_window_start IS NULL AND order_window_end IS NULL)
    OR (order_window_start IS NOT NULL AND order_window_end IS NOT NULL
        AND order_window_start < order_window_end)),
  ADD CONSTRAINT business_restricted_days_check CHECK (
    restricted_days <@ ARRAY[1,2,3,4,5,6,7] AND cardinality(restricted_days) < 7);
