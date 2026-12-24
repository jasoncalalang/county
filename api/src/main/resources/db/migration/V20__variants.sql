-- Variants of a product (PI10): a label and an active flag on product_variant, and the label a line
-- captured (ADR 0012, ADR 0020). A product whose only variant has the empty label is a product
-- without variants, which is every product there is before this.
-- Only on the selling units release (V19): this is also the contract step of V18 and V19. The
-- columns they left "nullable until PI10" become NOT NULL, and the triggers that completed the
-- writes of the releases before V19 go. A pod of one of those can no longer create a product or
-- place an order here, so none may be running and no rollback to one is possible.
-- Expand-first for the V19 release (ADR 0009): nothing it maps is dropped, renamed or retyped, its
-- writes fill every column that is NOT NULL now, and a variant or a line it writes takes the
-- defaults. It shows a product's variants as rows without a label, takes a retired one for an
-- active one, and stores its lines of a labelled variant with no label, which stays so. Before a
-- rollback to it, run the statement in deploy/README.md.

-- Those releases' triggers have filled every row, so nothing is filled here: a row this cannot
-- accept stops the start, and names its table.
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM product WHERE unit_id IS NULL) THEN
    RAISE EXCEPTION 'product has a row without a unit_id';
  END IF;
  IF EXISTS (SELECT 1 FROM product p
      WHERE NOT EXISTS (SELECT 1 FROM product_variant v WHERE v.product_id = p.id)) THEN
    RAISE EXCEPTION 'product has a row without a variant';
  END IF;
  IF EXISTS (SELECT 1 FROM product_variant v
      WHERE NOT EXISTS (SELECT 1 FROM selling_unit s WHERE s.variant_id = v.id AND s.contains = 1)) THEN
    RAISE EXCEPTION 'product_variant has a row without a base selling unit';
  END IF;
  IF EXISTS (SELECT 1 FROM order_line
      WHERE selling_unit_id IS NULL OR unit_name IS NULL OR fractional IS NULL
        OR base_unit_name IS NULL) THEN
    RAISE EXCEPTION 'order_line has a row without its unit';
  END IF;
  IF EXISTS (SELECT 1 FROM quote_line
      WHERE selling_unit_id IS NULL OR unit_name IS NULL OR fractional IS NULL
        OR base_unit_name IS NULL) THEN
    RAISE EXCEPTION 'quote_line has a row without its unit';
  END IF;
  IF EXISTS (SELECT 1 FROM discrepancy_line
      WHERE selling_unit_id IS NULL OR unit_name IS NULL OR fractional IS NULL) THEN
    RAISE EXCEPTION 'discrepancy_line has a row without its unit';
  END IF;
END;
$$;

-- What V18 and V19 left nullable, and what only the releases before V19 read, which this release
-- stops writing: product.unit and price, and the lines' unit. Their CHECKs stay and pass a null.
ALTER TABLE product
  ALTER COLUMN unit_id SET NOT NULL,
  ALTER COLUMN unit DROP NOT NULL,
  ALTER COLUMN price DROP NOT NULL;

-- A product has several variants, and no two active ones with the same label. The index on
-- (tenant_id, product_id) replaces the one the dropped constraint had.
ALTER TABLE product_variant
  ADD COLUMN label VARCHAR(40) NOT NULL DEFAULT '',
  ADD COLUMN active BOOLEAN NOT NULL DEFAULT TRUE,
  DROP CONSTRAINT product_variant_one_per_product;
CREATE UNIQUE INDEX unique_active_variant ON product_variant (product_id, lower(label)) WHERE active;
CREATE INDEX product_variant_product ON product_variant (tenant_id, product_id);

-- A new column with a default touches no row, so a report's lines keep their append-only guard.
ALTER TABLE order_line
  ALTER COLUMN selling_unit_id SET NOT NULL,
  ALTER COLUMN unit_name SET NOT NULL,
  ALTER COLUMN fractional SET NOT NULL,
  ALTER COLUMN base_unit_name SET NOT NULL,
  ALTER COLUMN unit DROP NOT NULL,
  ADD COLUMN variant_label VARCHAR(40) NOT NULL DEFAULT '';
ALTER TABLE quote_line
  ALTER COLUMN selling_unit_id SET NOT NULL,
  ALTER COLUMN unit_name SET NOT NULL,
  ALTER COLUMN fractional SET NOT NULL,
  ALTER COLUMN base_unit_name SET NOT NULL,
  ALTER COLUMN unit DROP NOT NULL,
  ADD COLUMN variant_label VARCHAR(40) NOT NULL DEFAULT '';
ALTER TABLE discrepancy_line
  ALTER COLUMN selling_unit_id SET NOT NULL,
  ALTER COLUMN unit_name SET NOT NULL,
  ALTER COLUMN fractional SET NOT NULL,
  ALTER COLUMN unit DROP NOT NULL,
  ADD COLUMN variant_label VARCHAR(40) NOT NULL DEFAULT '';

ALTER TABLE audit_entry ADD COLUMN variant_id BIGINT;
ALTER TABLE audit_entry ADD CONSTRAINT audit_entry_tenant_id_variant_id_fkey
  FOREIGN KEY (tenant_id, variant_id) REFERENCES product_variant(tenant_id, id);

-- What V18 and V19 kept for the releases before them. V19 replaced line_fill_unit; one left over
-- from another path does not survive this either. The append-only guards of V6, V8 and V15 stay.
DROP TRIGGER business_seed_units ON business;
DROP TRIGGER product_fill_unit ON product;
DROP TRIGGER product_has_base ON product;
DROP TRIGGER product_copy_base ON product;
DROP TRIGGER tier_price_mirror ON product_tier_price;
DROP TRIGGER line_fill_item ON order_line;
DROP TRIGGER line_fill_item ON quote_line;
DROP TRIGGER line_fill_item ON discrepancy_line;
DROP TRIGGER IF EXISTS line_fill_unit ON order_line;
DROP TRIGGER IF EXISTS line_fill_unit ON quote_line;
DROP TRIGGER IF EXISTS line_fill_unit ON discrepancy_line;
DROP FUNCTION IF EXISTS line_fill_unit();
DROP FUNCTION business_seed_units();
DROP FUNCTION product_fill_unit();
DROP FUNCTION product_has_base();
DROP FUNCTION product_copy_base();
DROP FUNCTION tier_price_mirror();
DROP FUNCTION line_fill_item();
DROP FUNCTION county_seed_units(BIGINT);
DROP FUNCTION county_base_selling_unit(BIGINT);
