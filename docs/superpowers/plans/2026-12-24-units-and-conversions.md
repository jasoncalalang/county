# Plan: units and conversions

Date: 2026-12-24. Work item: `PI9`, parity increment 9 of
`county-architecture/design/2026-12-01-itemcount-parity-roadmap.md` (ADR 0020): "Units and
conversions: tenant-editable units, conversions between them" (M, needs nothing first). It builds
what playbook row W1 deferred ("`measurement_unit` ... Build them with the first feature that
reads them"; Appendix A: "`MeasurementUnit` entity with conversions"). ADRs that govern it: 0009
(the schema works for the previous release), 0012 (a placed line never changes), 0013 and 0015
(tenant from the credential, a foreign row is 404, lock order), 0017 (three decimals, half up per
line, order total the sum of lines), 0022 (who may call what; deny by default). It follows the
phase 2 outline (`phase-2-outline.md`, 2026-12-24) except where section 6 says it does not, with
the reason. It needs no new ADR (decision 20).

Written against PI8 A, then **refreshed on 2026-12-24 against `sf1-phase-1-small-fixes` at
`fffaed3`** (PI8 B and SF1 built; migrations to `V17__import_batches.sql`), just before the
build. Read, not run. PI10 and PI11 are built after it, each stacked on the one before. The
refresh kept every decision; it wrote the real versions, counts and names, restored decision 16,
and added decisions 31 to 35 and the tests L5 and U10, which settle what the review of this
run's plans together found. The phase 2 outline and the plans of PI10 and PI11 are not in the
repository yet; what they need of this item is in section 8.

**Two pull requests, one plan** (decision 1). About 38 cycles together.

| PR | Branch | Contents | Migration |
|---|---|---|---|
| A | `pi9-units-and-conversions-a`, on `sf1-phase-1-small-fixes` | Units become the business's own names: the `unit` table, a Units screen, a product picks its unit, the fraction rule read from the unit, lines capture the unit's name and whether it takes fractions, the import matches a unit by name | `V18__units.sql` |
| B | `pi9-units-and-conversions-b`, on A | Conversions: a product is also sold in bigger units ("1 Case = 24 Pack"), each with its own price and tier prices; lines name a selling unit; the minimum, the production run and the sales file count base units | `V19__selling_units.sql` (the next free version when B starts, if anything took 19) |

Each ships alone and leaves `main` working. A changes no price's home and no line's key. B's
migration serves both A's release and PI8's as "the previous release".

## 1. Scope and non-goals

In scope, PR A ("tenant-editable units"):

- A business has its own list of units: a name of 1 to 20 characters, whether it takes fractions,
  active or retired. Every business starts with `pack`, `kg`, `pc` (today's fixed list), which it
  may rename or retire like any other. At most 50.
- The owner lists, adds, renames, retires and restores units. Nothing is deleted.
- A product's unit is one of the business's units (`unitId`). A retired unit cannot be picked.
- A quantity is a whole number unless the unit takes fractions (ADR 0017 for those that do).
- Order, quote and delivery-report lines capture the unit's name and whether it takes fractions
  when written, and keep both whatever happens to the product or the unit afterwards.
- A product's unit cannot change once an order line or a quote line names the product (today's
  409 counts order lines only, so a quote can be accepted in a unit its product has left).
- The CSV import's `unit` cell names one of the business's active units, ignoring case.

In scope, PR B ("conversions between them"):

- A conversion is one fact on one product: "one of unit U contains N of this product's base
  unit", N a whole number from 2 to 1000. It exists only as a **selling unit** of the product,
  with its own price. A product has its base selling unit (contains 1) and up to four bigger.
- A product's base unit cannot change once the product has a bigger selling unit, active or
  retired: "1 Case = 24 Pack" must never come to mean 24 of something else.
- What it is for on day one: a reseller orders by the case and the pack on one order; the owner
  prices the case and sets its tier prices; a quote can offer either; the minimum per delivery
  date is met in base units (one case of 24 meets a minimum of 20 packs); the production run and
  the sales-by-product file show one total in base units; the orders file carries the conversion.
- What later work takes from it: PI10 hangs selling units under several variants with no table
  moved. PI11 counts stock in base units and reads `base_quantity` for committed and delivered.
  The production run already has the one number recipes (13) multiply.

Non-goals (YAGNI; outline section 4):

- No unit categories, chains (a case of 12 packs of 6), shared conversion sets or global
  conversion table. No fractional or decimal `contains`. No derived price (a case is never 24 ×
  the pack). No changing `fractional` or `contains` after creation, no deleting a unit or a
  selling unit.
- No variants, labels or stock (PI10, PI11). `product_variant` is created with exactly one row
  per product and shown nowhere.
- No import of bigger selling units or tier prices; no unit created by an import.
- No showing stock or base totals "in cases" (a quotient and remainder), no per-unit rounding.
- No drop, rename or retype of a legacy column (`product.unit`, `product.price`,
  `product_tier_price`, the lines' `unit`): one cleanup after PI11, its own playbook row.
- No new navigation link, feature flag, runtime dependency or rate limit.

## 2. Threat model

**Assets.** Unit names (business data, shown to resellers on the order page and in files).
Selling-unit prices and tier prices (what a reseller is charged). Captured lines (ADR 0012).
`contains` (it sets what a minimum and, later, stock count). The audit log.

**Actors.** Owner; staff member; removed staff member; reseller holding a link; anonymous caller;
owner or staff of another tenant.

**Entry points.** New, A: `GET /units`, `POST /units`, `PUT /units/{id}`, all `OWNER`. New, B:
`POST /products/{id}/selling-units`, `PUT /products/{id}/selling-units/{sellingUnitId}`, `PUT` and
`DELETE /products/{id}/selling-units/{sellingUnitId}/tier-prices/{tierId}`, all `OWNER`. Changed:
`POST /products`, `PUT /products/{id}`, `POST /imports/products` (`unitId`); `POST
/order/{token}/orders`, `POST /quotes`, both delivery-report filings (`sellingUnitId` in a line);
every response that shows a unit.

| # | Abuse case or failure | Control | Test |
|---|---|---|---|
| T1 | Staff, a removed staff member or an anonymous caller reads or changes units or selling units | `@Requires(Access.OWNER)` on all seven; 403 staff, 404 removed, 401 anonymous, nothing written | S1, S6 (the pinned walks) |
| T2 | Another tenant's owner reads, renames or retires a unit, or adds or edits a selling unit or its tier price, by id | Every id is looked up with the caller's tenant; 404; nothing changes | I1, I4 |
| T3 | A product, an import row or a selling unit is pointed at another tenant's unit | The lookup is in the tenant: 404, and in an import row 422 on `rows[i].unitId` with the same words as for an unknown id; composite foreign keys `(tenant_id, unit_id)` make the row unstorable | I2, M1, I4, M4 |
| T4 | A reseller orders, or staff quotes, another tenant's selling unit or one of another product in a wrong path | Resolved in the token's or caller's tenant, and under the product in the path; 404 | I5, I4 |
| T5 | A reseller sees a retired selling unit, another tier's price, or an inactive product's units | The price list holds only active selling units of active products at that reseller's price | K1, K2 |
| T6 | A reseller orders half a case, or half of any whole unit, or a fraction of a base unit through a fractional bigger unit | `UnitRules.allows` on every quantity; a fractional unit cannot be a bigger unit of a whole base (422) | F1, U6, D2 |
| T7 | A zero, negative, fractional or absurd `contains`; a second base; the base unit as its own bigger unit | 422 on `contains` (2 to 1000, whole) and `unitId`; `CHECK` and the partial unique index behind it | U5, U6, M4 |
| T8 | A cycle or chain of conversions | Not storable: a selling unit holds a number and points only at its variant; there is no unit-to-unit reference | M5 |
| T9 | A duplicate unit name, or a duplicate selling unit of one product, by two requests at once | Units: the unique active index on `(tenant_id, lower(name))`, 409. Selling units: the check runs under the product's write lock, so the second request waits, sees the first and is 422; the unique index on `(variant_id, unit_id)` is only the backstop | N3, C1, U7, C3 |
| T10 | More than 50 units or 5 selling units by two requests at once | Counted under the business lock (units) or the product's write lock (selling units); 409 | N4, C1, U8, C3 |
| T11 | Renaming or retiring a unit, repricing or retiring a selling unit, rewrites a placed order, a sent quote or a filed report | Lines copy name, `contains` and price; nothing updates a line; acceptance copies the quote's lines | L2, O5, Q2 |
| T12 | A price edit or a new selling unit races a placement and the order mixes old and new | The product's lock guards its selling units and tier prices: writers take it exclusively, placement shared (ADR 0013) | C2 |
| T13 | A unit name or a file cell carries markup or a formula | Order page through the escaping `html` template only; `Csv.text`; React escapes the dashboard | W8, X1 |
| T14 | A unit name with a NUL, only spaces, or 21 characters; a `fractional` that is not a boolean | 422 with the `errors` map; nothing written | N2 |
| T15 | Changing whether a unit takes fractions after lines exist, so old quantities break the rule | `fractional` is not in the update input and no code writes it after creation | N6 |
| T16 | A line names both a selling unit and a product, neither, or the same selling unit twice (also once by each name) | 422 on the line as submitted, key `lines[i].sellingUnitId` | O2 |
| T17 | An import bypasses the unit rules | The same input record and creation code as `POST /products` | P4 |
| T18 | An unrecorded change of a price or a unit, including a move between two units of one name | Each of the six mutations writes its entry in its transaction; pinned by `AuditTable`; a product's unit change is decided by `unitId`, not by the name | AU1, AU2, AU3 |
| T19 | The previous release, on the new schema, writes a row the new release cannot read | Shim triggers fill what it omits; tested with that release's own statements | M2, M6, M7 |
| T20 | A unit name, a price or a link is logged; an answer repeats a rejected name | Nothing new is logged; refusals name the field, never the value | G1 |
| T21 | Line total or base quantity overflow from a large `contains` | `Money.line` is given the selling unit's own price and the quantity in that unit, so its bounds hold at a Case price; 9999 × 1000 fits `NUMERIC(10,3)` | O6, M4 |
| T22 | A reseller's page left open over B's deploy posts a field the new server reads as another product (selling unit ids overlap product ids) | Selling-unit inputs have their own field names, `qs<id>` and `rs<id>`; `q<id>` and `r<id>` keep meaning a product id | W10, W12 |
| T23 | An open tab of the old Price tier page, given a row per selling unit, writes a Case figure as the Pack's tier price | `TierPricesView.products` stays one row per product (its base selling unit); bigger units are nested | TP1, W13 |
| T24 | A base unit change re-means a conversion (Case = 24 Pack becomes 24 pc) or puts a fractional unit over a whole base | 409 once the product has a bigger selling unit; the mirror trigger refuses the previous release's same save | U9, M6 |
| T25 | A line is judged by its product's current unit, not its own (a quote in kg accepted after the product moved to pack) | Quote lines block a unit change; every line captures `fractional`; views, the received-quantity rule and the production run read the line | P6, L3, L4, R1 |
| T26 | A legacy column that is stale, null or has no row (after a rollback from PI10, which stops writing them) sets a price a reseller is charged, a unit, or the "before" of an audit entry | B writes the legacy columns and never reads them (decision 6); every price, unit and tier price is read from its new home | L5 |
| T27 | A product with two variants (after a rollback from PI10) makes every request that touches it a 500, so the owner cannot sell or reprice it | A product's base selling unit is the first base by variant id; nothing asserts there is exactly one (decision 32) | U10 |

## 3. Design

### Decisions the item asks for, in one place

- **How a unit is stored and edited.** A row of `unit` per business. `name` and `active` are
  editable; `fractional` is chosen at creation and never changes; `code` (`pack`, `kg`, `pc`)
  marks the three seeded rows so the legacy columns and old requests can name them.
- **Which units take fractions.** Those created with `fractional = true`; of the seeded three
  only `kg`. ADR 0017 holds unchanged for them: up to three decimals, half up per line. Every
  other unit is whole numbers, as `pack` and `pc` are today.
- **What a conversion is between.** A selling unit's unit and its product's base unit, as a whole
  `contains`. Never unit to unit, never shared between products.
- **How the fixed list becomes data.** Expand only: new table, new nullable columns, triggers
  that fill them for the previous release; the `VARCHAR(4)` columns and both `CHECK`s stay and
  keep being written (seeded unit: its `code`; any other: `kg` if fractional, else `pc`).
- **Past lines.** They show what they captured: the unit's name, whether it takes fractions, and
  in B `contains`, the price and the base unit's name. The migration gives existing lines the
  names `pack`, `kg`, `pc`, `fractional` from their own `unit`, and `contains` 1. A rename or a
  reprice changes no order, quote, delivery report or exported line. A statement lists orders
  and totals, no lines: unchanged.
- **Import.** The `unit` cell is the name of an active unit, ignoring case; anything else refuses
  the file before it is sent. The API takes `unitId`.
- **Refused.** See T6 to T10, T14 to T16 and T24. A unit in use can be renamed and retired
  (products keep working under it); it cannot be deleted, because nothing can. A product's unit
  cannot change once an order line or a quote line names the product (409 "Unit cannot change
  after ordering", today's words), nor, in B, once the product has a bigger selling unit, active
  or retired (409 "Base unit cannot change while the product has bigger selling units").
- **Who.** The owner only, for all seven operations, reads included (decision 8).
- **Audit.** `unit_created`, `unit_updated`, `selling_unit_created`, `selling_unit_updated`, and
  the existing `tier_price_set` and `tier_price_cleared`, each with its changed fields.

### Rules (`domain`, pure)

- `UnitRules` (A): `MAX_UNITS = 50`; `allows(boolean fractional, BigDecimal quantity)` (the body of
  today's `Unit.allows`); `legacyCode(String code, boolean fractional)` (`kg` if
  `fractional`, whatever the code; else `pack` for that code, else `pc`. Built so in B: the
  previous release judges a quantity by the code alone). `domain/Unit` (the enum) is deleted in A
  once nothing reads it.
- `SellingUnitRules` (B): `MIN_CONTAINS = 2`, `MAX_CONTAINS = 1000`, `MAX_PER_PRODUCT = 5`;
  `fractionsFit(boolean baseFractional, boolean unitFractional)` (false only for a fractional unit
  over a whole base).
- `MinimumOrder.met` is unchanged; B passes it base quantities.
- `Requests`: A: `Unit(name, fractional, active)`; `Product` takes a `UnitChoice`, a sealed type
  with `ById(long)` and `ByCode(String)`. B: `SellingUnit(unitId, contains, price)`,
  `SellingUnitEdit(price, active)`; `Requests.Line` and `Requests.ReceivedLine` take a
  `LineItem`, sealed with `OfSellingUnit(long)` and `BaseOf(long productId)`. The `api` package
  builds them; a service switches on the type, never on a null (decision 12).
- `Results`: A: `Unit`; `Product` gains `unitId` and `fractional`; `CatalogProduct` gains
  `fractional`; the line records gain the line's captured `fractional`. B: `SellingUnit`;
  `Product.sellingUnits`; lines gain `sellingUnitId`; `CatalogProduct.sellingUnits`;
  `TierProductPrice` stays one per product (its base selling unit) and gains `sellingUnitId` and
  `sellingUnits`, the bigger ones, each with its unit, `contains` and two prices. Each mirrored
  in `Views` (`PackageDependencyTest`).
- `Audit`: A: `Kind.UNIT`, `Action.UNIT_CREATED`, `UNIT_UPDATED` (area `CATALOG`),
  `Field.FRACTIONAL`, `Target.unit(id)`. B: `Kind.SELLING_UNIT`, `SELLING_UNIT_CREATED`,
  `SELLING_UNIT_UPDATED`, `Field.CONTAINS`, `Target.sellingUnit(productId, id)`;
  `Target.tierPrice` gains the selling unit. `AuditChanges` gains `created(Unit)`, `unit(before,
  after)`, `created(SellingUnit)`, `sellingUnit(before, after)`; `AuditChanges.product` decides a
  unit change by `unitId` and records the two names, as `resellerTier` does for a tier (two
  units, one retired, may share a name).

### `persistence`

PR A:

- `Unit` (entity), `Units` (new service): `list`, `create`, `update`, and package-private
  `seed(tenantId)` and `find(tenantId, UnitChoice)` (the caller's own unit, or empty).
- `Accounts` calls `units.seed` when it creates a business (one injected call; the trigger is for
  the previous release only).
- `Catalog` (135 lines): `add` (PI8 B's one creation path, used by `createProduct` and by
  `Imports.products`) and `updateProduct` turn an empty `find` into 404 and a retired unit into
  422 `unitId` "This unit is retired", unless it is the product's current one. `save` sets
  `unitId` and the legacy `unit`; the "Unit cannot change after ordering" check compares `unitId`
  (today `product.unit.equals(input.unit())`) and counts `OrderLine` and `QuoteLine`.
  `Results.Product.unit` is the unit's name. `Catalog.minimumRefusal(String unit, BigDecimal)`
  takes the chosen unit instead (its `fractional` and its name; today `Unit.of(unit)`).
- `Imports.checkProducts` (PI8 B) becomes an instance method and `Imports` injects `Units`. Per
  row, before the minimum and the name rules: the unit is found in the caller's tenant; an
  unknown or another tenant's id is `rows[i].unitId` "Choose one of your units", a retired one
  `rows[i].unitId` "This unit is retired" (also for a row that sent the code of a retired seeded
  unit); the minimum is then judged by that unit. A row with a unit error gets no other message.
- After A nothing reads `product.unit` or a line's `unit`: both are written (the legacy code) and
  every reader uses `product.unit_id`, `unit_name` and `fractional`.
- **Split instead of grown:** `LineCapture` (new, package-private) is the one place a line's
  captured fields are written, `unitName` and `fractional` among them: order line from a priced
  line, quote line from a priced line, order line from a quote line, report line from an order
  line. `Orders.place`, `Quotes.create`, `Quotes.accept` and `Discrepancies.capture` give those
  blocks up to it, so `Orders`, `Quotes` and `Discrepancies` shrink. The views and the
  received-quantity rule read the line's own `fractional` and `unitName`; nothing reads a
  product's unit for a line already written.
- `Pricing`: reads the product's unit once per line under the product's lock; the whole-number
  refusal names the unit's name.
- `Orders.production`: one row per product and captured `fractional`, so a rename gives one row
  and a kg line is never added to packs. The row's unit is the product's current unit name when
  that unit's `fractional` is the row's, else the lines' captured name. `Reports.SALES_BY_PRODUCT`:
  one row per product under its current unit name, as today. `Reports.ORDER_LINES`, `OrderLists`:
  the line's `unitName`.
- `AuditLog`, `AuditEntry`, `AuditLists`: the `unit_id` target and its name.

PR B:

- `ProductVariant`, `SellingUnit`, `SellingUnitTierPrice` (entities).
- `SellingUnits` (new service; the outline's split of `Catalog`): `add`, `update`, and
  package-private `addBase(Product)` (the variant and the base selling unit of a new product) and
  `resolve(tenant, LineItem)` (ids only, no lock). `Catalog.createProduct` and `updateProduct`
  call it for the base price and unit; `Catalog` gains no rule of its own.
- **Split instead of grown:** `TierPrices` (new) takes `setTierPrice`, `clearTierPrice` and the
  tier's price list out of `PriceTiers` (218 lines), now per selling unit. The list stays one row
  per product with the bigger units nested. The two product-level operations stay in the contract
  and mean the base selling unit.
- `Pricing` hands out priced selling units: `PricedLine(index, product, sellingUnit,
  baseUnitName, code, quantity, price, total)`; the line's unit name and `fractional` are read from
  `sellingUnit`, and `code` is what `legacyCode` needs. Price: the reseller's tier price for that
  selling unit, else its own. It refuses a retired selling unit and an inactive product ("no
  longer available").
- `OrderMinimums`: sums `baseQuantity`; this order counts each product's lines together; the
  message is in the base unit, on every submitted line of that product (today's "naming every
  such line").
- `Catalog.updateProduct`: refuses a unit change when the product has a selling unit with
  `contains > 1`, read under the product's write lock.
- `Discrepancies.capture`: maps the order's lines by selling unit, not by product.
- `ResellerCatalog`: active selling units of active products, base first then by id; a product
  with none is left out.
- `Orders.production`, `Reports`: `sum(baseQuantity)`, grouped as in A; the orders file's three
  new cells, `Base unit` being the line's captured `baseUnitName`.
- **The legacy columns are written and never read** (decision 6). `product.price`,
  `product.unit`, the three line tables' `unit` and `product_tier_price` have no reader in B: no
  service, query, view or audit "before" takes a value from them, and no write depends on a
  legacy row being there. The homes: `ProductView.price` and the "before" and "after" of a
  product's audit entry are the base selling unit's `price`; a product's unit is `unit_id`; the
  tier list's `basePrice` is `selling_unit.price` and its `tierPrice`
  `selling_unit_tier_price.price`; the price list and `Pricing` read `selling_unit` and
  `selling_unit_tier_price`; a line shows `unit_name`, `fractional`, `contains`, `price` and
  `base_unit_name`. Setting a tier price upserts the new row, then inserts or updates the
  `product_tier_price` row, whichever is there; clearing deletes the new row, then the legacy
  one if it exists, and its answer and its audit entry come from the new row alone. `Product`
  and `ProductTierPrice` keep the legacy fields mapped, for writing; a null read into them is
  never dereferenced.
- Write order (decision 6): the new home first, flushed, then the legacy row; a clear deletes
  the new row first.
- **"The base selling unit of a product" is the first base by variant id** (decision 32): the
  `contains = 1` row of the product's variant with the lowest id, read with a limit of one and
  never with a single-result assertion. It applies to: `Catalog.updateProduct` (the price it
  moves and the price it reports; a unit change moves `unit_id` on every base of the product,
  in one statement); `LineItem.BaseOf`; the two product-level tier-price operations; the tier
  list's one row per product, under which every other selling unit of the product is nested,
  by id; `ProductView.price` and `CatalogProductView.price`. `SellingUnits.add` adds to the
  product's first variant by id, and its "already sold" check and its bound of five count that
  variant's selling units. "Has a bigger selling unit" looks at every variant of the product.
  With one variant per product, which is all PI9 can make, none of this is visible.

### `api`

- `OwnerUnitResource` (new, A): the three operations. `OwnerSellingUnitResource` (new, B): add
  and update. The two selling-unit tier-price operations go in `OwnerPriceTierResource`, the
  price-tier area. All `@Authenticated`, `@Requires(Access.OWNER)`. `OwnerResource`,
  `OwnerCatalogResource` and `Owners` do not grow.
- `Inputs`, A: `Unit(@NotBlank @Size(max=20) @Storable name, @NotNull Boolean fractional)` for
  create; `UnitEdit(name, Boolean active)` for update (no `fractional`). `Product` gains
  `@Positive Long unitId`; `unit` stays `pack|kg|pc` but optional (`@NotNull` goes). Exactly one
  of the two: a body with neither, or with both, is 422 on the key `unitId`, "Choose a unit"
  (`rows[i].unitId` in an import; decision 31). A `unit` outside the three stays 422 on `unit`.
- `Inputs`, B: `SellingUnit(@NotNull @Positive Long unitId, @NotNull @Min(2) @Max(1000)
  @Digits(integer = 4, fraction = 0) BigDecimal contains, price as a product's)` (a `BigDecimal`
  because an `Integer` would read 2.5 as 2; the contract still says integer);
  `SellingUnitEdit(price, Boolean active)`. `Inputs.Line` and
  `Inputs.DiscrepancyLine` gain `@Positive Long sellingUnitId`; `productId` stays `@Positive` and
  becomes optional; exactly one of the two, else 422 on `lines[i].sellingUnitId`, "Name one
  item". The `productId` form is removed by PI10.
- `UnitViews`, `SellingUnitViews` (new): the wire forms. The `enumeration` of `pack, kg, pc`
  leaves every `unit` in `Views`.
- Refusals. Units: 422 `name`, `fractional`, `active`; 409 "A record with those details already
  exists" (name); 409 "A business has at most 50 units". Selling units: 404 unknown product, unit
  or selling unit; 422 `unitId` "This unit is retired", "This is the product's base unit", "This
  product is already sold by this unit", "A unit that takes fractions cannot contain whole units";
  422 `active` "This product is already sold by this unit" (restoring beside an active one); 422
  `contains`, `price`; 409 "A product has at most 5 selling units". Every one is checked under
  the product's write lock, so a request that lost a race gets the same answer as one that came
  later; the unique indexes are a backstop and their generic 409 is never the expected answer.

### Locks (ADR 0013, ADR 0015)

No lock target is added. `api/README.md` gains a paragraph, not a numbered entry.

- Units: create and update take the business row for writing (`Tenants.caller`, then
  `Tenants.locked`), as the settings saves do, so the bound, and the before and after of an entry,
  are read serially. No other workflow locks a unit. A placement that runs beside a rename
  captures the old or the new name, both true at that instant.
- Selling units and their tier prices are guarded by their product's lock, as tier prices are
  today: every write takes the product for writing first; placement and quote creation hold it
  shared. A line's product is found from ids alone (`selling_unit.variant_id` and
  `product_variant.product_id` never change), products are then locked in ascending id, and
  price, `active`, `contains` and the unit are read after the lock.
- A product save that picks a unit reads it unlocked: a retire that commits beside it is harmless.

### Migrations

Both are expand-only (outline 1.3) and each says in its header what the previous release does.

**A, `V18__units.sql`.**

- `unit(id, tenant_id → business, name VARCHAR(20) NOT NULL CHECK (name = btrim(name) AND name <>
  ''), fractional BOOLEAN NOT NULL, active BOOLEAN NOT NULL DEFAULT TRUE, code VARCHAR(4) CHECK
  (code IN ('pack','kg','pc')), UNIQUE (tenant_id, id), UNIQUE (tenant_id, code))`; unique index
  `unique_active_unit (tenant_id, lower(name)) WHERE active`. Three rows per existing business.
- `product.unit_id BIGINT` (nullable until PI10), `FOREIGN KEY (tenant_id, unit_id) → unit`, index;
  backfilled from `unit`.
- `order_line`, `quote_line`, `discrepancy_line`: `unit_name VARCHAR(20)` and `fractional
  BOOLEAN` (nullable until PI10), backfilled from the line's own `unit` (the name, and `unit =
  'kg'`), not from its product: the two can already differ. `discrepancy_line` is append-only by
  trigger: the migration disables `discrepancy_line_append_only`, fills the new columns, and
  enables it, in its one transaction.
- `audit_entry.unit_id BIGINT`, `FOREIGN KEY (tenant_id, unit_id) → unit`.
- Shim, dropped by PI10. `county_seed_units(tenant)`: the three rows if the business has none.
  `business_seed_units`: a deferred constraint trigger after insert on `business`.
  `product_fill_unit`: before insert, a null `unit_id` becomes the seeded unit of `unit` (seeding
  first if needed); before update, the same when `unit` changed and `unit_id` did not.
  `line_fill_unit`: before insert on the three line tables, a null `fractional` becomes `unit =
  'kg'` (the rule that release applied to the line), and a null `unit_name` the product's unit's
  name, or the name of the seeded unit of the line's `unit` when the product's unit has another
  legacy code (a quote that release accepts after a unit change).

**B, `V19__selling_units.sql`.**

- `product_variant(id, tenant_id, product_id, UNIQUE (tenant_id, id), CONSTRAINT
  product_variant_one_per_product UNIQUE (product_id), FK → product)`: one row per product. The
  constraint is named because PI10 drops it and U10 drops it for one test.
- `selling_unit(id, tenant_id, variant_id, unit_id, contains INTEGER NOT NULL CHECK (contains
  BETWEEN 1 AND 1000), price NUMERIC(12,2) NOT NULL CHECK (price > 0), active BOOLEAN NOT NULL
  DEFAULT TRUE, UNIQUE (tenant_id, id), composite FKs)`; unique `(variant_id) WHERE contains = 1`;
  unique `(variant_id, unit_id) WHERE active`. One base row per product from `product.price`.
- `selling_unit_tier_price(id, tenant_id, selling_unit_id, price_tier_id, price > 0, UNIQUE
  (tenant_id, selling_unit_id, price_tier_id), composite FKs)`, index by tier; copied from
  `product_tier_price`, which is locked (`SHARE ROW EXCLUSIVE`) before the copy: the previous
  release serves while the file runs, and a tier price it wrote between the copy and the mirror
  trigger would be lost (added after the round 1 review of PR B).
- The three line tables: `selling_unit_id BIGINT` with its composite FK (nullable until PI10),
  backfilled to the product's base (the report table with its trigger disabled as in A; captured
  `unit_name` and `fractional` are not touched); `contains INTEGER NOT NULL DEFAULT 1 CHECK
  (contains BETWEEN 1 AND 1000)`; on `order_line` and `quote_line`, `base_quantity NUMERIC(10,3)
  GENERATED ALWAYS AS (quantity * contains) STORED` and `base_unit_name VARCHAR(20)` (nullable
  until PI10), backfilled from `unit_name`; `UNIQUE (order_id, product_id)` and its two siblings
  dropped for `(order_id, selling_unit_id)`, `(quote_id, …)`, `(report_id, …)`; index
  `(tenant_id, selling_unit_id)`.
- `audit_entry.selling_unit_id BIGINT` with its composite FK.
- Shim, dropped by PI10. `product_has_base`: a deferred constraint trigger after insert on
  `product`; a product committed with no variant gets one and its base selling unit from the row
  as committed. `product_copy_base`: after any update of a product (not `UPDATE OF`: a
  column-list trigger does not fire for a `unit_id` the before trigger set), the base selling unit
  takes its `price` and `unit_id` when they differ; when `unit_id` differs and the product has a
  selling unit with `contains > 1`, it raises with `ERRCODE = 'unique_violation'` instead.
  `tier_price_mirror`: after insert, update or delete on `product_tier_price`, upserts or deletes
  the base selling unit's tier price. `line_fill_unit` is replaced by `line_fill_item`: as before,
  and a null `selling_unit_id` becomes the product's base selling unit and a null
  `base_unit_name` the line's `unit_name`. On `discrepancy_line` with a null `selling_unit_id` it
  first looks for the order's line of that product with the highest id (the one that release
  copied the quantity and price from) and takes that line's `selling_unit_id`, `unit_name`,
  `fractional` and `contains`.

Why the triggers are correct. Each fills only a null or copies a value that differs, so for the
new release's own writes it does nothing: the new code writes both homes with equal values, the
new one first. They are for the previous release's writes only: the new code works the same
with the mirror triggers disabled (L5 runs so) and with all of them dropped, as PI10's migration
does. The unit trigger fires on update only when the legacy `unit` moved alone, which
only the previous release does; the new code always moves `unit_id` with it (a tenant-made unit
would otherwise be reset to `pc`). The deferred triggers read the row at commit. One trigger
raises, on purpose: `product_copy_base`, for a base unit change of a product with bigger selling
units, which the new release refuses too. Without it that save would either re-mean the
conversion or fail half way on the unique index. The previous release maps SQLSTATE 23505 to
its 409, and its Products page shows a 409 on a unit change as "This product is in use; its unit
cannot change." No other trigger raises, so none refuses any other write that release makes.

### OpenAPI

`./gradlew updateOpenApi`, committed with each cycle that changes the contract.

- A: three operations; `UnitView`, `UnitInput`, `UnitEditInput`; `ProductInput.unitId`, `unit`
  optional; `unitId` and `fractional` on `ProductView`; `fractional` on `CatalogProductView`,
  `OrderLineView`, `QuoteLineView`, `DiscrepancyLineView` (the line's captured value); the `unit`
  enumeration removed everywhere; `AuditEntryView.unitName` and two actions.
- B: four operations; `SellingUnitView`, `SellingUnitInput`, `SellingUnitEditInput`;
  `ProductView.sellingUnits`; `CatalogProductView.sellingUnits` (its `price` stays: the base
  selling unit's, for a page rendered before the deploy; PI10 removes it); `sellingUnitId` in the
  three line inputs and line views, `productId` optional in the inputs; `TierPricesView.products`
  stays one row per product, and `TierProductPriceView` gains `sellingUnitId` and `sellingUnits`
  (`TierSellingUnitPriceView`: `sellingUnitId`, `unit`, `contains`, `basePrice`, `tierPrice`);
  `AuditEntryView.sellingUnitUnit` and two actions.
- The four CSV files are not in a schema: X1 to X3 pin their headers.

### Web (logic in `web/lib`, pages only wire)

PR A:

- `lib/api-types.ts`: `UnitView`; `unit: string` in the seven views that have it; `fractional`,
  `unitId`. The `Unit` union goes.
- `lib/quantity.ts` (today `parseQuantity(typed, unit?)`, `quantityAttrs(unit?)`):
  `parseQuantity(typed, fractional)`, `quantityAttrs(fractional)`,
  `takesFractions(view)` (`view.fractional`, else `unit === "kg"` for an API from before A).
- `lib/dashboard/units.ts` (new): `validateUnitName`, `unitInput`, `sortUnits` (active first, then
  name), `unitChoices(units, currentId)` (active, plus the product's own if retired, labelled
  "Tray (retired)" so two units of one name can be told apart), `unitFailure` (the two 409s).
- `app/(dashboard)/products/units/page.tsx` (new, inside `OwnerOnly`): the list, add (name, and
  "Takes fractions, such as 1.5: weighed or measured goods. This cannot be changed later"),
  rename, retire, restore. Products gains a "Units" link for the owner, no navigation link.
- Products page: the unit select reads `GET /units`, asked for only when the caller is the owner;
  staff open the page read-only, see `product.unit` as text, and make no such call (it would be
  403). The page is 319 lines; its row moves to `_components/product-row.tsx` in the `feat:`
  that adds the link, so `PAGE_LINE_LIMIT = 340` (`lib/dashboard/structure.test.ts`) holds.
- `product-form.ts`: `unitId`; the minimum by `fractional`; `saveProductFailure` picks the "its
  unit cannot change" message from `change.unitId` and `addProductFailure` shows a `unitId` error
  where it showed `unit`'s. `quotes.ts`, `discrepancy.ts`, `order-page/render.ts`, `handlers.ts`,
  `discrepancy-render.ts`: `takesFractions`.
- `production-run/page.tsx`: rows keyed by product and unit (two rows of one product can exist).
- `lib/dashboard/import.ts` (PI8 B): `readProductRows(text, units)`; `readProduct` matches the
  unit cell to an active unit by name, ignoring case, and the row carries `unitId` and no
  `unit`; none or two matches is the `Unit` column's error, which lists the units to use and
  does not repeat the cell (today "Use pack, kg or pc" from the constant `UNITS`, which goes);
  the minimum is parsed by the matched unit's `fractional`. `FIELD_COLUMN` gains `unitId` →
  `Unit` beside `unit` → `Unit`, so `importErrors` shows an API refusal on `rows[3].unitId` (a
  unit retired or removed from reach after the file was read, I2 and P4) as "Line 5, Unit" and
  not as the form's general message. `readImportFile` and `ImportReader.read` take the units.
  `_components/import-section.tsx` asks `GET /units` for `kind="products"` (the Import page is
  inside `OwnerOnly`), keeps the file chooser disabled until they arrive, and shows "Could not
  load units, try again" otherwise. `EXAMPLE` keeps `pack`, a seeded name; the screen already
  says to replace the example row (PI8 B, decision 18).
- `audit.ts`: two sentences, `fractional`. `proxy.ts`: the matcher's `/products` becomes
  `/products/:path*`. `e2e/fake-api.mjs`: the three operations in `OWNER_ONLY`, 404 while
  `db.legacy` is set, the seeded three, `fractional`, `unitId` on a product and in an import row.

PR B:

- `lib/dashboard/selling-units.ts` (new): `validateContains` (whole, 2 to 1000),
  `sellingUnitInput`, `containsText` ("1 Case = 24 Pack"), `unitsFor(product, units)` (active, not
  the base, not already sold), `sellingUnitFailure`.
- `_components/selling-units-dialog.tsx` (owner): a product's selling units, price and active
  inline, add one. Price tiers page: one row per selling unit, built by `tierRows(view)` from
  `products` and each one's `sellingUnits`, every row through the new operations.
- `lib/order-page`: `sellingUnitsOf(product)` (the list, else one row from the product's own
  fields for an API from before B); a product heading with a row per selling unit ("Case of 24
  Pack · ₱2,400.00"); the minimum and "already ordered" in base units. A selling unit's input is
  named `qs<sellingUnitId>` and sent as `sellingUnitId`. `q<productId>` is still read, for a page
  rendered before B and for a legacy row, and is sent as `productId`: a number after `q` is never
  taken for a selling unit. Labels and messages name the selling unit ("Quantity of Longganisa,
  Case").
- The reseller's report form: `rs<sellingUnitId>`, with `r<productId>` kept the same way; the
  label ("Received quantity of Longganisa, Case") and the error block name the selling unit.
- `quotes.ts` and the new-quote form: a line picks a selling unit, labelled the same way.
  `discrepancy.ts` and the owner's report form: lines keyed, labelled and sent by `sellingUnitId`.
- `lib/dashboard/lines.ts` (new): `lineKey(line, index)`, the selling unit id, or the position
  for an API from before B. Used for the rows of `orders/[id]/page.tsx`, `quotes/[id]/page.tsx`,
  `_components/discrepancy-section.tsx` and `_components/discrepancy-form.tsx`, which key by
  `productId` today and would give Case and Pack of one product the same key.
- `audit.ts`: two sentences, `contains`; `tier_price_set` and `tier_price_cleared` name the
  selling unit when `sellingUnitUnit` is present ("Set the Case price of product Longganisa for
  price tier Gold") and keep today's words for older entries.
- `e2e/fake-api.mjs`: the four operations, the line rules, base-unit minimum and production run.

### Hooks into the items built before this one

As built on `sf1-phase-1-small-fixes`:

- **PI8 B (import).** `Inputs.ProductImport` holds rows of `Inputs.Product`, so a row takes
  `unitId` with no change to `OwnerImportResource`. `Imports.products` creates each row through
  `Catalog.add(caller, at, row)`: A sets `unitId` there, and B calls `SellingUnits.addBase`
  there, so an imported product gets its unit, variant and base selling unit, and its
  `product_created` entry, by the code of a single create. `Imports.checkProducts` calls
  `Catalog.minimumRefusal(row.unit(), …)`, which reads `Unit.of`: A changes both as section 3
  says. `import.ts`, `import-section.tsx` and their tests change in A.
- **PI8 B's tests this item changes**, each in the `test:` commit of the cycle that changes the
  behaviour: `ProductImportApiTest`'s table of refused rows (its plan's B2) pins a row with no
  unit on `rows[1].unit`; that case moves to `rows[1].unitId` (cycle 7), and `box` stays on
  `rows[1].unit`. Its case "0.5 of a `pc`" keeps its key and its message now names the unit's
  name. `import.test.ts`: the rows it expects carry `unitId`; "Use pack, kg or pc" becomes the
  list of the business's units; `"rows[0].unit": "must match"` stays and a `rows[0].unitId`
  case joins it (W4). `ImportFixtures.product(name, unit, price)` keeps sending the code, which
  stays valid until PI10.
- **PI8 A (exports).** `Reports.orderLines` and `salesByProduct`, `ReportRows` and `ReportCsv`
  (`ORDERS`, `SALES_BY_PRODUCT`) change as section 3 says; new cells only at the end of a
  record. `fake-api.mjs` writes the same headers.
- **PI6 (audit).** Every mutation this item adds writes its entry through `AuditLog.record` or
  `recordIfChanged`, in its own transaction, after its last lock: `unit_created`,
  `unit_updated` (A); `selling_unit_created`, `selling_unit_updated`, and `tier_price_set` and
  `tier_price_cleared` from the two new tier-price operations (B). An imported product's entry
  comes from `Catalog.add` unchanged. The action, its `AuditTable` row, its operation and the
  contract land in one cycle (`AuditCoverageTest.everyActionIsWrittenByAnOperationOfTheTable`).
  `Views.AuditEntry`'s hand-written action list and `audit.ts` gain two in A and two in B.
- **H3.** `ignore-future-migrations` lets A's and PI8's releases start on B's schema.
- **SF1, PI7.** Nothing to hook. SF1 changed no file under `api/src`; its `save-file.ts` is not
  touched.

### Pinned tables and counts this item changes

The numbers as they are on the base. Each change goes in with the `test:` commit of the cycle
that adds its operation.

- `AccessTable.LEVELS`: 60 rows today (5 `SIGNED_IN`, 25 `MEMBER`, 30 `OWNER`). A adds three
  `OWNER` rows (33; 63 in all), B four (37; 67), with `validBody` for each mutation (a unit name
  and a selling unit no other walk body uses) and nothing for `validQuery`. The existing walk
  bodies (`"unit":"pack"`, `productId` lines) stay valid and stay as they are.
- `OwnerAuthApiTest.NAMED`: the same seven paths.
- `ResourceStructureTest`: `AREAS` gains `units` → `OwnerUnitResource`, and, listed before
  `products`, `products/{id}/selling-units/{sellingUnitId}/tier-prices` →
  `OwnerPriceTierResource` and then `products/{id}/selling-units` → `OwnerSellingUnitResource`;
  a test per new resource that it is `@Authenticated` and declares exactly its operations, all
  `OWNER`, as `theImportsAreOnlyInTheirOwnAuthenticatedResourceAndOnlyForTheOwner` does;
  `beforePi5()` gains one `removeIf` for the seven, so its 41 (3, 25, 13) stand.
- `AuditTable.RECORDED`: `POST units`, `PUT units/{id}` (A); the two selling-unit operations and
  the two tier-price operations (B). `AuditCoverageTest`'s count is in a method name, today
  `ofTheThirtyFiveMutationsTwentySevenAreRecordedAndEightAreRecordedElsewhereOrNotAtAll`: 37 and
  29 after A, 41 and 33 after B; the eight stay eight.
- `Audit.Action` has 25 constants: 27 after A, 29 after B. `AuditTest` and the action list in
  `Views.AuditEntry`: two actions, one kind and one field in each PR.
- `StaffAccessApiTest`: the walks cover the seven from the table; `everythingOf` (which reads
  `product`, `price_tier`, `product_tier_price`, `reseller`, `delivery_blackout`,
  `cutoff_override`, `import_batch`) also reads `unit` (A) and `product_variant`, `selling_unit`,
  `selling_unit_tier_price` (B); the walk's path filler gives `{sellingUnitId}` the world's own.
- The contract walk (`ContractOperations`, `OpenApiContractTest`): seven operations.
- `UnitTest` goes with the enum; its cases move to `UnitRulesTest` first.
- Web: `lib/dashboard/structure.test.ts` (guarded paths with `/products/units`; the page limit
  holds by the extraction); `roles.test.ts` unchanged (no new link); the fake API's `OWNER_ONLY`.
- `api/README.md`: "30 are `OWNER` only" becomes 33, then 37; "25 kinds of change" becomes 27,
  then 29.

### Version skew and rollback

| Mix | What happens | Why it is safe |
|---|---|---|
| Open tab of the old web, new API (A) | Every product save from it sends back `unit` as shown, now the unit's name. For a seeded unit that kept its name, that is its code and works. For a renamed or tenant-made unit, any save (price, name, active) is 422 on `unit` until the tab is reloaded. It treats only `kg` as fractional. Exception: see decision 30 | Nothing is written, but for that exception; the API decides every quantity |
| New web, API before A | Units is "Could not load units, try again"; a product save is the API's 422 on `unit`; quantities fall back to `kg` | Nothing is written |
| Reseller page rendered before B, posted to the new web | Its fields are `q<productId>` and `r<productId>`. They are read as product ids and sent as `productId`: the base selling unit, or the order's base line of a report. A retired base is 422 "no longer available" | Selling units use `qs` and `rs`, so an id is never read as the other kind (W10, W12) |
| Reseller page rendered by B, posted to the web before B (rollback) | No `q` field is found: "Add at least one product", and the old form is shown | Nothing is written |
| Open tab of the old Price tier page, new API (B) | One row per product, as before; it sets and clears the base selling unit's price. Bigger units appear after a reload | `products` is one row per product (TP1) |
| New web, API before B | The order page renders one row per product from the old fields and submits `productId`; the selling-unit dialog is 404 "try again" | `sellingUnitsOf` |
| Rollback from A to PI8's release | It starts (H3; nothing it maps changed). It writes `unit` and the triggers fill `unit_id`, `unit_name` and `fractional`. It shows `pc` or `kg` for a tenant-made unit and keeps the whole-number rule from that. It lets a unit change while only a quote names the product; the line then written still captures its own name and `fractional`. A report line or an accepted quote's order line that it writes takes the unit's name of that moment, not the one its order or quote captured (decision 36) | M2 |
| Rollback from B to A's or PI8's release | It starts. Its product, price and tier-price writes reach the selling units by trigger; its lines get the base selling unit. It lists and sells only base units, at the base price, and a product whose base selling unit was retired ("by the case only") is orderable by the base unit again, since it knows only `product.active`. A base unit change of a product with bigger units is its 409. A line of a bigger unit shows as, say, "2 pc × ₱2,400.00" (money right, label not); its minimum and production run count that line as 2 | M6, M7; deploy note |
| The same, a delivery report | It finds an order's lines by product, so on an order with Case and Pack of one product only the last line can be reported. The report line it writes takes the selling unit, name and `contains` of that order line, so a Case line is filed as Case | M6; deploy note |
| The same, with a sent quote that holds a bigger selling unit | Accepted on the old release it becomes a base-unit line at the quoted price; a quote with two selling units of one product is refused 409 | Deploy note: cancel such quotes before rolling back |
| Rollback from PI10's release to B | PI10 stops writing `product.unit`, `product.price`, the lines' `unit` and `product_tier_price`, lets them be null, drops the shim and allows a second variant. B starts, reads none of the four, and writes them again on its next save of a row. A product with two variants is served by its first base (decision 32) | L5, U10; decisions 6 and 32 |
| After a rollback, a PR is reverted on `main` | Its migration file stays | H3's rule |
| Mixed pods in a rollout | As the rows above, for seconds | The triggers |

The deploy note's queries are in `api/README.md`: sent quotes holding a bigger selling unit;
open orders holding one product twice; active products whose base selling unit is retired
(deactivate them, or restore the base, before rolling back).

### Docs, in each PR

`api/README.md` (Units; Selling units; the lock paragraph; the access and audit counts; the shim
and the rollback notes); `web/README.md`; `web/e2e-real/README.md`; `deploy/README.md` (the
rollback row); `docs/agent-playbook.md` (the PI9 row; W1's "As built" points here; a row for the
legacy-column cleanup after PI11); `AGENTS.md` only if a rule changes (none does).

## 4. Test list

"Stub" means the smallest signature that throws `UnsupportedOperationException`. A refusal test
also shows the rightful caller succeeding. Names that must sort are plain ASCII in one case; no
test assumes byte-order collation. A guard that passes when written says so in its commit body
with the mutation that fails it. Rows marked (grows) gain a case in each cycle that adds an
operation.

### PR A

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| D1 | `UnitRules.allows`: a whole unit refuses 1.5 and takes 2 and 2.000; a fractional one takes 0.001. `legacyCode`: `kg` for a fractional unit, else `pack` for that code, else `pc`. `UnitTest`'s cases are all here | `domain/UnitRulesTest` (new) | stub |
| M1 | `unit` exists with its columns; the three line tables have `unit_name` and `fractional`; refused: a 21-character or untrimmed name, a `code` outside the three, a second row of one code, two active rows whose names differ only by case, a product pointing at another tenant's unit | `api/UnitSchemaTest` (new) | no table |
| MG1 | The backfill, on rows that exist before the file runs. `MigrationScratch` (new test helper: a new schema, the migration files run in order up to a version, as `IdentityPersistenceTest.migrationPreservesExistingBusinessesAndCreatesUsableUserSequence` does) is built at the version before, with two businesses, products in pack, kg and pc, a tier price, and an order, a quote and a report line of each unit, one line's `unit` not its product's. After the file: each business has the three units; each product its `unit_id`; each line `unit_name` and `fractional` from its own `unit`; the report lines are filled and `discrepancy_line` still refuses an update | `api/UnitMigrationTest` (new) | the file is not there (`assertNotNull`) |
| M2 | With the PI8 release's own statements: a business inserted alone has the three units at commit; a product inserted with `unit = 'kg'` and no `unit_id` gets the seeded kg; an update of `unit` alone moves `unit_id`; an update of both leaves `unit_id` as written; each of the three line inserts gets the product's unit's name and `fractional` from its `unit`; a `kg` line of a product now on pack gets the seeded kg's name and `true` | `api/PreviousReleaseUnitWritesTest` (new) | no trigger |
| M3 | `discrepancy_line_append_only` is enabled after the migration and still refuses an update | `api/DiscrepancySchemaTest` | guard; passes when written, fails with the enable left out |
| S1 | (grows) `OwnerUnitResource` is `@Authenticated` and declares exactly its operations, all `OWNER`; `AREAS`, `AccessTable`, `NAMED`, `AuditTable` and the count have their rows; `beforePi5()` leaves them out | `ResourceStructureTest`, `AccessTable`, `OwnerAuthApiTest`, `AuditTable`, `AuditCoverageTest` | class missing |
| N0 | `GET /units` lists a new business's three, active first then by name; a business made through `POST /tenants` has the three | `api/UnitApiTest` (new) | 404 |
| N1 | `POST /units` is 201 with the trimmed name and its `fractional`, and the unit is then listed | same | 404 |
| N2 | 422 on the key shown, nothing written: `name` missing, blank, spaces, 21 characters, with a NUL; `fractional` missing, text; on update `active` text | same | 404 |
| N3 | A second active unit with a name differing only by case is 409; the same name as a retired one is 201 | same | 201 |
| N4 | The 51st unit is 409 "A business has at most 50 units" and nothing is written | same | 201 |
| N5 | `PUT /units/{id}` renames, retires and restores; restoring onto a taken name is 409; an unknown id is 404; `DELETE /units/{id}` is 405 | same | 404 |
| N6 | An update body carrying `fractional` leaves the stored value unchanged | same | 404 |
| C1 | Two creates of one name at once: one 201, one 409. Two creates at 49: one 201, one 409, held apart by the business lock (waits on the real lock) | `api/UnitConcurrencyTest` (new) | both 201 |
| I1 | Tenant B's owner: `GET /units` shows none of A's; `PUT /units/{A's id}` is 404 and A's unit is unchanged | `api/UnitIsolationTest` (new) | 404 before the operation exists, so the rightful caller's 200 fails |
| AU1 | A create writes `unit_created` with `name`, `fractional`, `active` from nothing; a rename and a retire write `unit_updated` with the changed field only; a save of the same values writes none; a refused save writes none; the entry lists with the unit's name | `api/AuditUnitApiTest` (new), `domain/AuditTest`, `domain/AuditChangesTest` | no action |
| P1 | `POST /products` with `unitId` of a tenant-made unit is 201; the view has `unit` (its name), `unitId`, `fractional`; the stored legacy `unit` is `pc`, or `kg` for a fractional one | `api/ProductUnitApiTest` (new) | 422 |
| P2 | A body with `unit: "kg"` and no `unitId` picks the seeded kg, also after it was renamed | same | the view lacks `unitId` |
| P3 | 422 on the key `unitId`, "Choose a unit": neither `unitId` nor `unit`; both. 422 on `unit`: `"box"`. 422 on `unitId`: 0, −1 and text, on `POST` and on `PUT`; a retired `unitId` on create or on a change ("This unit is retired"). 404: an unknown `unitId`. A save keeping a retired unit is 200. Changing the unit after an order line exists is still 409. An import row with neither is 422 on `rows[1].unitId` (PI8 B's B2 case, moved from `rows[1].unit`), with both the same, and `box` stays on `rows[1].unit` | same, `api/ProductImportApiTest` | 201; the import case: the key is `rows[1].unit` |
| P5 | A minimum of 0.5 is refused on a whole tenant-made unit, naming the unit, and taken on a fractional one | same | 422 on `unit` |
| P6 | A product named only by a quote line (sent, not accepted) refuses a unit change with 409 "Unit cannot change after ordering"; the quote is then accepted and its line's unit, name and `fractional` are the quote's | same, `api/QuoteApiTest` | 200 |
| AU3 | Moving a product from a retired whole unit "Tray" to an active fractional unit "Tray" writes `product_updated` with the unit field, Tray to Tray; a save that keeps the unit writes no unit change | `api/AuditUnitApiTest`, `domain/AuditChangesTest` | no entry |
| I2 | `POST` and `PUT /products` with tenant B's `unitId` are 404 and write nothing. An import with tenant B's `unitId` in a row, or an unknown one, is 422 on `rows[i].unitId` with the same words for both, and writes no product and no `import_batch` | `api/UnitIsolationTest` | 201 |
| P4 | An import row with `unitId` is created on that unit, with its `product_created` entry; a row with a retired unit refuses the file on `rows[i].unitId` ("This unit is retired"), also when the row sent the code of a retired seeded unit; a row's minimum of 0.5 on a whole tenant-made unit is refused on `rows[i].minOrderQuantity`, naming the unit; two bad rows are both named in one answer | `api/ProductImportApiTest` | 422 |
| F1 | 0.5 of a product on a whole tenant-made unit is refused on `lines[i].quantity`, at placement and in a quote, and the message names the unit (Tray) | `api/FractionalQuantityApiTest` | the message says `pc` |
| F2 | A product on a fractional tenant-made unit takes 0.5 at placement and in a quote, total half up (ADR 0017) | same | guard: passes when written, since step 7 stores `kg` as the legacy unit; fails with `Pricing` passing `false` to `UnitRules.allows` |
| L1 | An order line, a quote line, the order accepted from it and a report line carry the unit's name and `fractional`, stored on the line; the price list row carries both too | `api/LineUnitNameApiTest` (new) | `pc`, and no `fractional` |
| L2 | After the unit is renamed and then retired, the placed order, the sent quote, its acceptance and the filed report still show the first name; a new order shows the new one | same | the new name |
| L3 | A received quantity of 0.5 on a whole line is refused, for the owner and the reseller, and the message names the line's captured unit (Tray) | `api/DiscrepancyApiTest` | the message says `pc` |
| L4 | Lines that differ from their product, made by SQL as the migration leaves them (a `kg` line, `fractional` true, of a product now on pack): the order view says `kg` and `fractional: true`; a received 0.25 is taken; a quote line of that kind is accepted as `kg`, `fractional` true | `api/LineUnitNameApiTest`, `api/DiscrepancyApiTest` | guard: passes when written (the legacy `unit` is `kg`); fails with the rule or the view reading the product's unit |
| R1 | The production run shows one row per product under its unit's current name, also when the unit was renamed between two orders; a `kg` line and a pack line of one product (by SQL, as L4) stay two rows, 0.5 kg and 3 pack. Sales by product is one row per product under the current name | `api/ProductionRunApiTest`, `api/SalesExportApiTest` | `pc`; the two-row case is a guard, failing with a grouping by product alone |
| X1 | The orders file's `Unit` is the captured name; a name beginning `=` is neutralised in both files | `api/OrderExportApiTest`, `api/SalesExportApiTest` | `pc` |
| S6 | Staff are 403 on the three, a removed staff member 404, no token 401; the staff walk leaves `unit` unchanged and no audit entry | `StaffAccessApiTest`, `OwnerAuthApiTest` | covered once the table has the rows; red with S1 |
| G1 | Creating, renaming and refusing a unit logs no name; the 409 and 422 bodies do not repeat it | `api/PersonalDataLoggingTest`, `api/UnitApiTest` | guard; says so |
| V1 | Every entity matches the migrated schema | `api/SchemaValidationTest` | red with the first unmapped column |
| W1 | `validateUnitName`, `unitInput`, `sortUnits`, `unitChoices` (a retired current unit is kept and reads "Tray (retired)" beside an active Tray), `unitFailure` | `web/lib/dashboard/units.test.ts` (new) | stub |
| W2 | `parseQuantity` and `quantityAttrs` by `fractional`; `takesFractions` falls back to `kg` | `web/lib/quantity.test.ts` | type and assertion |
| W3 | The product form sends `unitId`; the minimum follows `fractional`; a 409 on a save that changed `unitId` reads "This product is in use; its unit cannot change.", on any other save "Another active product has that name."; a 422 on `unitId` when adding is shown | `product-form.test.ts` | sends `unit`; the name message |
| W4 | The import reads `Tray` and `tray` as the unit Tray, refuses an unknown and a retired name with the units to use and without the cell's text, and sends `unitId` and no `unit`; a minimum of 1.5 is taken on a fractional unit and refused on a whole one. `importErrors` turns `rows[3].unitId` into line 5, column `Unit`, with the API's words, beside `rows[3].unit`, which it already maps; neither becomes the general message | `import.test.ts` | `box` rule; `rows[3].unitId` is the general message |
| W5 | The audit log reads "Added the unit Tray", "Changed the unit Tray", and `fractional` as yes or no | `audit.test.ts` | "Made a change" |
| W6 | `/products/units` is guarded; the pages stay under the limit | `structure.test.ts` | unguarded path |
| W7 | The reseller page and both report forms take decimals for a fractional tenant-made unit | `order-page/handlers.test.ts`, `discrepancy.test.ts` | whole only |
| W8 | A unit named `<b>x</b>` is escaped on the order page | `order-page` render test | guard; fails with `raw` |
| E1 | Fake API: the owner adds Tray, puts a product on it, renames it, retires it; staff see no Units link, `/products/units` turns them away, and Products opens for them with no error and no call to `GET /units` | `e2e/demo.spec.ts` | no page |
| E2 | Real stack: the owner adds Tray and a fractional `g`; a reseller orders 2 Tray and 0.5 g; after a rename the order still says Tray; another business sees neither unit | `e2e-real/units.spec.ts` (new) | no page |

### PR B

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| D2 | `SellingUnitRules`: `contains` 2 and 1000 fit, 1 and 1001 do not; `fractionsFit` is false only for a fractional unit over a whole base | `domain/SellingUnitRulesTest` (new) | stub |
| M4 | The four tables and columns exist. Refused: `contains` 0 and 1001, a price of 0, a second base of one variant, two active selling units of one unit, a second variant of one product, a selling unit or a tier price across tenants, a line pointing at another tenant's selling unit. A line of 9999 with `contains` 1000 is stored with `base_quantity` 9999000. An order may hold one product twice but not one selling unit twice | `api/SellingUnitSchemaTest` (new) | no table |
| MG2 | The backfill, with `MigrationScratch` at A's version holding a business, products in the three units, tier prices, and order, quote and report lines (one order line's captured unit not its product's). After the file: every product has one variant and one base selling unit at `product.price` on its `unit_id`; every tier price is copied; every line has its product's base selling unit and `contains` 1; order and quote lines have `base_quantity` equal to `quantity` and `base_unit_name` equal to `unit_name`; no captured `unit_name` or `fractional` moved; the report lines are filled and the table still refuses an update | `api/SellingUnitMigrationTest` (new) | the file is not there (`assertNotNull`) |
| M5 | `selling_unit` has no foreign key to itself or from `unit` to `unit`: no chain can be stored | same | guard; says so |
| M6 | With the previous release's statements: a product inserted alone has a variant and a base at its price at commit (also 500 in one transaction); an update of `price` moves the base's; an update of `unit` moves the base's `unit_id` when the product has no bigger selling unit, and with one (active or retired, and also when the new unit is the active Case's) fails with SQLSTATE 23505 and changes neither home; an insert, update and delete of `product_tier_price` is mirrored; each of the three line inserts gets the base selling unit, its unit's name and, on order and quote lines, `base_unit_name`; a report line for a Case-only order gets the Case's selling unit, name and `contains` 24, and for an order with Case and Pack those of the product's last line | `api/PreviousReleaseCatalogWritesTest` (new) | no trigger |
| M7 | The new release's own product create, price save, tier price set and clear leave exactly one row in each home with equal values, with the triggers in place | same | duplicate or missing row |
| S2 | (grows) As S1 for `OwnerSellingUnitResource` and the two tier-price operations in `OwnerPriceTierResource` | as S1 | class missing |
| U1 | A new product's view has one selling unit: its unit, `contains` 1, its price, active. An imported product has the same | `api/SellingUnitApiTest` (new), `api/ProductImportApiTest` | no field |
| U2 | `PUT /products/{id}` with a new price moves the base selling unit's price and `product.price` together | same | old price |
| U3 | `POST /products/{id}/selling-units` (Case, 24, 2400) is 201; the product then lists base first, then Case | same | 404 |
| U4 | `PUT …/selling-units/{id}` reprices and retires; a body with `contains` or `unitId` changes neither; on the base it also moves `product.price` | same | 404 |
| U5 | 422 on the key shown: `contains` missing, 1, 0, −1, 1001, 2.5, text; `price` 0, negative, `1.005`, eleven digits; `unitId` missing; `active` text | same | 404 |
| U6 | 422 `unitId`: 0, −1 and text; the product's base unit; a unit the product already sells actively; a retired unit; a fractional unit on a whole base. 404: an unknown unit, product or selling unit | same | 201 |
| U7 | Retiring Case and adding Case again is 201; restoring the first is then 422 on `active` | same | 201 |
| U8 | The sixth selling unit of a product is 409 "A product has at most 5 selling units" | same | 201 |
| U9 | `PUT /products/{id}` with another `unitId` is 409 "Base unit cannot change while the product has bigger selling units", with nothing changed and no audit entry: (a) base Pack with Case = 24, to pc; (b) base kg with a fractional bigger unit, to pc; (c) to the unit the active Case uses (this 409, not the generic one); (d) when the only bigger unit is retired. A product with no bigger unit and no line still changes its base, and its base selling unit follows | `api/SellingUnitApiTest` | 200 in (a), (b), (d); the generic 409 in (c) |
| I4 | Tenant B's owner is 404, with nothing changed, on: adding to A's product; A's `unitId` on B's product; editing A's selling unit; A's selling unit under B's product, and under another product of A; a tier price on A's selling unit or with A's tier | `api/SellingUnitIsolationTest` (new) | rightful 201 fails |
| TP1 | A tier price on Case is set, replaced and cleared, read each time from `selling_unit_tier_price`. After Case is added the tier's `products` still has one row per product (the base, with its `sellingUnitId`), and Case is nested in `sellingUnits` with `contains` and its two prices. The two product-level operations still set and clear the base's, in both homes. A set and a clear on the base selling unit through the new operations also write and delete the `product_tier_price` row | `api/SellingUnitTierPriceApiTest` (new), `api/PriceTierApiTest` | 404 |
| TP2 | 422 on the tier price's `price` bounds; 404 for an unknown tier or selling unit | same | 404 |
| K1 | The price list has a product's active selling units, base first, each at the reseller's tier price for that selling unit, else its own; a Case with no tier price is never 24 × the pack's tier price | `api/SellingUnitCatalogApiTest` (new) | no field |
| K2 | A retired selling unit, and a product with none active, are not on the price list; another tier's price never is | same | listed |
| O1 | An order of 2 Case and 5 Pack of one product is 201: two lines, each with its unit name and price, total the sum of the half-up lines; the stored lines hold `contains` 24 and 1 and `base_quantity` 48 and 5; the legacy `unit` is `pc` and `pack` | `api/SellingUnitOrderingApiTest` (new) | 422 repeated product |
| O2 | 422 on the line as submitted. On `lines[i].sellingUnitId`: neither id; both ("Name one item"); 0, −1 and text; the same selling unit twice; a selling unit on one line and its product's `productId` on another. On `lines[i].quantity`: 0.5 of a whole selling unit | same | 201 or 500 |
| O3 | A line with `productId` alone orders the base selling unit | same | guard for the legacy form; says so |
| O4 | A retired selling unit, and any selling unit of an inactive product, is 422 "no longer available"; an unknown one is 404 | same | 201 |
| O5 | After Case is repriced and retired, the placed order's line is unchanged and its total stands | same | guard on ADR 0012; fails with a join to the live price |
| O6 | A Case at the highest price `Money` takes, in a quantity of 9999, gets what `Money.line` gives for that price and quantity, never a total from the base price × 24 | same | guard: passes when written; fails with the total computed from the base price and `base_quantity` |
| I5 | Through tenant A's link, a line naming tenant B's selling unit is 404 and no order exists; the same in `POST /quotes` | `api/SellingUnitIsolationTest` | 201 |
| C2 | A reprice of Case waits for a placement holding the product shared, and a placement waits for a reprice: the order has the old price or the new, never a mix across its lines of that product | `api/SellingUnitConcurrencyTest` (new) | no lock |
| C3 | Two adds of Case at once: one 201, one 422 on `unitId`, the second shown to wait on the product's real lock. Two adds at four selling units: one 201, one 409. Two orders naming the same two products' selling units in opposite order both finish | same | both 201, or the generic 409 |
| Q1 | A quote of 2 Case is created at the reseller's Case price; 0.5 Case, a retired Case and `sellingUnitId` 0, −1 and text are 422 | `api/SellingUnitQuoteApiTest` (new) | 422 |
| Q2 | Accepting it, after Case was repriced and retired, copies the quote's line: selling unit, name, `contains`, price | same | base unit |
| DR1 | A report on an order of Case and Pack names each line by `sellingUnitId`; received 1 of 2 Case is short by one Case at the Case price; `productId` alone means the Pack line | `api/SellingUnitDiscrepancyApiTest` (new) | 422 repeated product |
| DR2 | 422 on `lines[i].sellingUnitId`: a selling unit not on the order; the same one twice; neither or both ids; 0, −1 and text. On `lines[i].receivedQuantity`: 0.5 of a Case | same | 201 |
| L5 | (grows: cycles 3, 7, 8, 9) The legacy columns are never read. The test disables `product_fill_unit`, `product_copy_base` and `tier_price_mirror` and puts everything back in `finally`, as `SchemaValidationTest` undoes its rename. By SQL it then makes the two homes differ: `product.price` and `product.unit` another price and code than the base selling unit's; the legacy `unit` of a placed order line and of a sent quote line another code; one `product_tier_price` row another price, and the row of a second tier deleted. Shown from the new home: `GET /products` (`price`, `unit`, `unitId`, `sellingUnits`); the price list at the reseller's tier price; a placement's line price, unit name and total; the old order, the quote and its acceptance (`unit`, `fractional`); `GET /price-tiers/{id}/prices` (`basePrice`, `tierPrice`); a price save's `product_updated` entry, whose `from` is the selling unit's old price. A tier price is set where no `product_tier_price` row exists, by the product path and by the selling-unit path: 200, and both homes then hold it; cleared where none exists: the new row is gone, no error, and `tier_price_cleared` carries the new row's price. The same reads are then made with `product.unit` and `product.price` null (`NOT NULL` dropped for the test and restored after the values are put back), which is what PI10 leaves | `api/LegacyColumnsUnreadApiTest` (new) | red in each cycle: that cycle's reader is still on the legacy column (cycle 3 the view and the audit "before", 7 the tier list and set and clear, 8 the price list, 9 `Pricing`) |
| U10 | A product with two variants, as PI10 makes them. The test drops `product_variant_one_per_product`, inserts by SQL a second variant with its own base at another price and a bigger unit, and in `finally` deletes those rows and restores the constraint (the test changes and orders only the first variant's, so nothing references them). All 200 or 201, none 500: `GET /products` shows the first base's `price` and every selling unit; `PUT /products/{id}` with a new name and price moves the first base's price and no other; a `productId` line orders the first base at its price; the product-level tier price is set and cleared on the first base; the tier list has one row for the product, the first base, with the others nested; `POST …/selling-units` adds to the first variant; the price list lists every active selling unit | `api/SecondVariantApiTest` (new) | guard: passes when written if each lookup follows the rule; fails (500) with a single-result read of the base in any of the four places |
| MN1 | A minimum of 20 Pack is met by 1 Case; by 10 Pack today plus 10 Pack on an earlier order; not by 19 Pack; not by 9 Pack and 5 Bundle (a Bundle contains 2) on one order, where both lines carry the refusal, in Pack ("brings you to 19 Pack"); `orderedQuantity` on the price list is in Pack | `api/MinimumOrderApiTest` | refused |
| R2 | The production run of 2 Case and 5 Pack is one row: 53 Pack | `api/ProductionRunApiTest` | two rows |
| X2 | The orders file ends with `Contains`, `Base quantity`, `Base unit`; every earlier header and cell is as before; the Case line reads Case, 2, …, 24, 48, Pack. After Pack is renamed Packet, a second export of the same period has the same `Unit` and `Base unit` cells on every line: both are captured names | `api/OrderExportApiTest` | header |
| X3 | Sales by product: one row, quantity 53, unit Pack, sales the sum of both lines | `api/SalesExportApiTest` | 7 |
| AU2 | An add writes `selling_unit_created` (unit, contains, price, active); a reprice or a retire `selling_unit_updated` with the changed field; a tier price on Case `tier_price_set` and `tier_price_cleared` whose entry lists with `sellingUnitUnit` Case; the same values or a refusal write none | `api/AuditSellingUnitApiTest` (new), `domain/AuditTest`, `domain/AuditChangesTest` | no action |
| S7 | As S6 for the four; `everythingOf` reads the three new tables | `StaffAccessApiTest`, `OwnerAuthApiTest` | red with S2 |
| V2 | Every entity matches the schema, the generated column read-only | `api/SchemaValidationTest` | unmapped column |
| W9 | `validateContains`, `sellingUnitInput`, `containsText`, `unitsFor`, `sellingUnitFailure` | `web/lib/dashboard/selling-units.test.ts` (new) | stub |
| W10 | `sellingUnitsOf`: the list, else one legacy row. The order page reads `qs7=2` as `sellingUnitId: 7`. A form rendered before B, `q3=5`, where selling unit 3 belongs to another product, is sent as `productId: 3` and never as `sellingUnitId: 3`. A `lines[i]` error is tied to its row | `order-page/handlers.test.ts` | `qs7` is ignored |
| W11 | The order page renders a product heading, a row per selling unit with "Case of 24 Pack", inputs named `qs<id>` and labelled "Quantity of Longganisa, Case" and "Quantity of Longganisa, Pack", and the minimum in base units; an error names the selling unit; names are escaped | `order-page` render test | one row |
| W12 | The quote form's lines are keyed, labelled and sent by selling unit. Both report forms likewise ("Received quantity of Longganisa, Case"); the reseller's reads `rs7` as `sellingUnitId: 7` and a pre-B `r3`, where selling unit 3 is another product's, as `productId: 3`; its error block names the selling unit | `quotes.test.ts`, `discrepancy.test.ts`, `order-page/discrepancy.test.ts` | by product |
| W13 | `tierRows` gives a row per selling unit, each with its own path, from one `products` row and its `sellingUnits`. The audit log reads "Set the Case price of product Longganisa for price tier Gold" and "Cleared the Case price of …" when `sellingUnitUnit` is present, today's two sentences when it is not, the two new sentences, and `contains` | `tier-prices.test.ts`, `audit.test.ts` | by product; the old sentence |
| W14 | `lineKey` is the selling unit id, and the position when a line has none; Case and Pack of one product get different keys | `web/lib/dashboard/lines.test.ts` (new) | stub |
| E3 | Fake API: the owner adds Case of 24 to a product and prices it; the reseller page shows both rows and orders both; the order, a quote of both and the filed report each open with two lines | `e2e/demo.spec.ts` | no dialog |
| E4 | Real stack: Case of 24 at ₱2,400 with a tier price; a reseller on that tier orders 1 Case and 2 Pack against a minimum of 20 and is charged the tier's Case price; the order page shows both lines; the production run says 26 Pack; the owner files a report on the Case line and it shows both lines; the orders file has the three cells | `e2e-real/selling-units.spec.ts` (new) | no dialog |

## 5. Commit sequence

Each step is `test:` → `feat:` → `refactor:` (or the green body says there is nothing to clean
up). The full API suite runs after every green commit that touches `api/`. The final run of each
PR also runs the second collation (unit names are compared by `lower`).

PR A:

1. `docs: plan units and conversions` (this file, alone).
2. The rule: D1 → `UnitRules`.
3. The table and shim: M1, MG1, M2, M3, V1 → the migration, `Unit` entity, `MigrationScratch`.
4. List and seed: S1, N0, I1 (read), S6 → `Units.list`, `Units.seed`, `Accounts`,
   `OwnerUnitResource`, OpenAPI.
5. Create: N1 to N4, C1, AU1 (create), G1 → `Units.create`, the audit kind and column.
6. Update: N5, N6, I1 (write), AU1 (update) → `Units.update`.
7. A product picks its unit: P1 to P3, P5, I2 (products) → `UnitChoice`, `Units.find`, `Catalog`
   (the minimum reads the chosen unit). P3's `test:` commit moves PI8 B's missing-unit case to
   `rows[1].unitId`.
8. A quote line fixes the unit: P6 → the check counts `QuoteLine`.
9. A unit change is recorded by id: AU3 → `AuditChanges.product`.
10. The refusal names the unit: F1, F2 → `Pricing` reads the unit.
11. Lines capture the name and `fractional`: L1, L2 → the two fields on the three entities →
    `refactor:` `LineCapture` out of `Orders`, `Quotes`, `Discrepancies`.
12. A line is judged by itself: L3, L4 → `Discrepancies.capture` reads the line → `test:`
    `UnitTest` removed, its cases shown in D1 → `refactor:` `domain/Unit` deleted (nothing reads
    it after this step; not before).
13. Run and files: R1, X1 → the queries.
14. Import: P4, I2 (import) → `Imports.checkProducts` finds each row's unit.
15. Web logic: W1 to W8 → `units.ts`, `quantity.ts`, `product-form.ts`, `import.ts`, `audit.ts`,
    `proxy.ts`.
16. Screens: E1 → the Units page, the Products select and link, `product-row.tsx`, the
    production-run key, the fake API.
17. Real stack: E2.
18. `docs:` the READMEs and the playbook row.

PR B:

1. The rule: D2 → `SellingUnitRules`.
2. The tables and shim: M4, MG2, M5 to M7, V2 → the migration, the three entities,
   `SellingUnits.addBase` called from `Catalog` (M7 is green only with the new home written
   first).
3. A product shows its selling units, read from them: U1, U2, L5 (the view and the audit
   "before") → `Results`, `Views`, OpenAPI.
4. Add: S2, U3, U5, U6, U8, I4, C3, AU2 (create), S7 → `SellingUnits.add`,
   `OwnerSellingUnitResource`.
5. Update: U4, U7, AU2 (update) → `SellingUnits.update`.
6. The base unit is fixed once bigger units exist: U9 → `Catalog.updateProduct`.
7. Tier prices: TP1, TP2, AU2 (tier), L5 (the tier list; set and clear with no legacy row) →
   the two operations and the nested list → `refactor:` `TierPrices` out of `PriceTiers`.
8. The price list: K1, K2, L5 (the price list) → `ResellerCatalog`.
9. Lines name a selling unit: O1 to O6, I5, C2, L5 (placement) → `LineItem`,
   `SellingUnits.resolve`, `Pricing`, `LineCapture`.
10. Quotes: Q1, Q2.
11. Delivery reports: DR1, DR2.
12. The minimum in base units: MN1 → `OrderMinimums`.
13. Run and files: R2, X2, X3.
14. A second variant is served by its first base: U10 (a guard; if it is red, a `fix:` follows).
    Before it, a grep for `\.unit\b`, `\.price\b` and `ProductTierPrice` in `persistence`
    shows only writes; the green body lists what it found.
15. Web logic: W9 to W14.
16. Screens: E3 → the dialog, the tier screen, the order page, the quote and report forms, the
    line keys of the order, quote and report screens, the fake API.
17. Real stack: E4.
18. `docs:` the READMEs, the rollback note and its queries, the playbook.

## 6. Decisions

Every line is decided by Claude under Jason's delegation of 2026-12-03, not by Jason, unless it
says otherwise. Jason can overturn any before the build; 3, 4 and 11 are costly to change after.

1. **Two pull requests.** One would reshape every line path, move the price's home and add two
   areas in one review. A is useful alone (the owner's own unit names) and B changes nothing A
   stored. The outline's single migration becomes two; its shim still guards one boundary each.
2. **Units are names; the number is on the product's selling unit.** A box is 5 of one product and
   8 of another, which a shared conversion cannot say (the research's Zoho redesign). No chain, so
   no cycle can be stored.
3. **`fractional` is set at creation and never changes, and every line keeps its own copy.**
   Changing it on a unit would make stored quantities break the rule; a wrong choice is fixed by
   a new unit. A line is judged by what it captured, never by its product's current unit.
4. **Any new unit may take fractions if the owner says so**, not only `kg`. ADR 0017 limits
   decimals and rounding, not which units; the playbook's "only kg" was the built default. Grams,
   litres and metres are the same case as kilograms. The form defaults to whole numbers.
5. **`contains` is a whole number, 2 to 1000, fixed at creation.** Selling unit to base is then a
   multiplication and always exact; no inverse is stored. A new pack size is a new selling unit.
6. **The new home is written first, then the legacy column, and B never reads a legacy
   column.** The mirror triggers then find the row and write nothing; the other order makes a
   duplicate insert or a stale delete. `product.unit`, `product.price`, the lines' `unit` and
   `product_tier_price` are written for the previous release and read by nothing in B: every
   price, unit and tier price comes from `selling_unit`, `selling_unit_tier_price`,
   `product.unit_id` and the line's captured fields, and a tier price is set and cleared whether
   or not its legacy row exists. PI10 stops writing them, so after a rollback from PI10 this
   release meets null and stale values there; it must not see them (L5). Widened by the refresh.
7. **A fractional unit cannot be a bigger unit of a whole base.** Half a case of 25 pieces is 12.5
   pieces, a quantity the base unit refuses.
8. **`GET /units` is owner only**, where the outline says member. No staff screen reads the list in
   this increment, and staff already see a product's unit name; least privilege, and widening is
   one line with its test (ADR 0022).
9. **Lines get a fill trigger**, where the outline says they need none. A line the previous release
   writes during a rollback would otherwise have no `selling_unit_id`: a delivery report could not
   name it, and PI10's backfill would have to guess. With it, the new code never reads a null and
   needs no `coalesce`.
10. **`discrepancy_line` gets `selling_unit_id`, `unit_name` and `contains` but no
    `base_quantity`.** It has no `quantity` column to generate from and nothing reads a base
    figure of a report (PI11 gives reports no stock effect).
11. **Retiring a unit in use is allowed; nothing is deleted.** Products keep working under it and
    past lines keep its name. Seeded units can be renamed and retired like any other.
12. **A line names `sellingUnitId`; `productId` alone means the base selling unit**, as its own
    input form until PI10, so a page rendered before the deploy still submits. A product's
    `unit: "kg"` is kept the same way for the seeded three.
13. **The product-level tier-price operations stay and mean the base selling unit, and the
    tier's list stays one row per product** with bigger units nested. An open tab of the old
    page builds its paths from `productId` alone; a second row with that id would let it write a
    Case figure as the Pack's tier price.
14. **Bounds: 50 units a business, 5 selling units a product, counting retired ones.** Past the
    bound is 409, as the 50 staff places are. Retired rows can be renamed and restored.
15. **A minimum that is short is reported on every submitted line of that product**, in base
    units, with today's wording. Today's rule names every short line, the reseller may fix it on
    either row. PI10's plan, as it stood at this refresh, expects one message on the first
    line instead; section 8 names what its refresh must settle.
16. **The production run and the sales-by-product file count base units**, one total per product
    (53 Pack, not 2 Case and 5 Pack): the kitchen makes packs, and one number per product is what
    PI11's stock and a recipe multiply. Neither file shows a split by selling unit; the orders
    file carries the conversion for whoever needs it. (Restored by the refresh: an edit had left
    only its last line, at the end of decision 15.)
17. **The base selling unit can be retired** (sell by the case only), through the selling-unit
    update. The outline has no "last one" rule; a product with none active is off the price list.
18. **No navigation link.** Units is reached from Products; the app bar is pinned at three widths.
19. **Unit locks are the business row**, so no lock target is added and no ADR is needed.
20. **No ADR.** Nothing weakens isolation, authentication, validation or secrets, and none of ADR
    0009, 0012, 0013, 0015, 0017 or 0022 is contradicted. Filling new columns of
    `discrepancy_line` inside the migration changes no captured value.
21. **A quote line fixes a product's unit, as an order line does.** Otherwise a quote of 0.5 kg
    is accepted after the product moved to pack. Rows of that kind may exist already, which is
    why lines also capture `fractional` (decision 3) and the migration fills it from the line.
22. **The production run is one row per product and captured `fractional`.** A rename then gives
    one row, and kg is never added to packs. Lines from before this release whose whole unit is
    not their product's current whole unit (pack, then pc) are summed under the current name, as
    the sales file has always done; no such line can be made any more.
23. **The base unit cannot change once a bigger selling unit exists, retired ones included**, since
    a retired one can be restored. The previous release's same save is refused by the mirror
    trigger with the database's unique-violation code, which that release already shows as "its
    unit cannot change". This is the one trigger that raises.
24. **A selling unit a product already sells is 422, also for the request that lost a race.**
    Every write holds the product's lock before it reads, so the loser sees the winner's row.
    Unit names stay 409 from the index, as product and tier names are.
25. **Selling-unit inputs are `qs<id>` and `rs<id>`; `q<id>` and `r<id>` stay product ids.** The
    forms post to the web server, which reads field names, and the two id sequences overlap; the
    price list is kept by phones (`max-age=0`), so pages from before B will be posted.
26. **Order and quote lines capture the base unit's name** (`base_unit_name`), so the orders file
    does not change when a unit is renamed. Reports get none (decision 10).
27. **An unknown or another tenant's `unitId` in an import row is 422 on `rows[i].unitId`**, one
    message for both, so the import keeps PI8 B's promise of every refused row in one answer and
    tells nothing about other tenants. On `POST` and `PUT /products` it stays 404.
28. **A product's unit change is audited by id, and the select marks a retired unit**, because a
    retired and an active unit may share a name (N3) and differ in `fractional`.
29. **Each PR has a migration test on rows that exist before its file runs**, through
    `MigrationScratch`, which runs the files as an existing test does and needs no Flyway API.
    The suite's own schema is migrated empty and would never see a missing backfill. PI10 reuses
    the helper.
30. **An old tab's product save on a renamed or tenant-made unit is 422 until reloaded.** The API
    does not start taking unit names: two units may share one, and the tab loses nothing.
    *Exception, found in the round 1 review of PR A (the decision stands; Claude, under Jason's
    delegation of 2026-12-03):* a unit named exactly `pack`, `kg` or `pc` that is not the one
    seeded with that code is taken for the seeded one. The tab's save is then 200 and moves the
    product to the seeded unit, or 409 once a line has the product. `unit` is a code by contract
    and the API cannot tell such a save from a meant one, so the control is the deploy note in
    `api/README.md`: reload open dashboards after the deploy, before renaming or adding units.

Decided at the refresh of 2026-12-24, the same way (Claude, under Jason's delegation):

31. **A product with no unit, or with both forms, is refused on the key `unitId`**, in a single
    save and as `rows[i].unitId` in an import, and a line with no item or both on
    `lines[i].sellingUnitId`. `unitId` and `sellingUnitId` are the forms that stay; PI10 removes
    the other two and already expects these keys (its PU1 and L5), so the key does not move
    twice. PI8 B's test of a missing unit on `rows[1].unit` moves with it. The web maps both
    `unit` and `unitId` to the file's Unit column.
32. **The base selling unit of a product is the first base by variant id; nothing asserts there
    is exactly one.** PI9 makes one variant per product, so this costs a limit of one where a
    single-result read would stand. It is what lets this release serve a product with two
    variants after a rollback from PI10 instead of answering 500. A new selling unit goes to the
    first variant; a unit change moves every base, so no variant of a product is left on another
    base unit.
33. **L5 also runs with the legacy columns null**, dropping their `NOT NULL` for the test. Values
    that only differ would not catch a dereference (`product.unit.equals(…)` in today's
    `Catalog.updateProduct`), and null is what PI10 leaves.
34. **L5 and U10 change the suite's own schema and undo it in `finally`**, as
    `SchemaValidationTest` and `NewerSchemaStartTest` already do; the suite runs its classes one
    after another. A scratch schema cannot serve: both tests call the running API.
35. **An import row's unit is checked in `Imports.checkProducts`, before any row is created**, so
    PI8 B's promise holds: every refused row in one answer, and nothing created. A row whose unit
    is refused gets no second message about its minimum, which cannot be judged without a unit.

Decided at the final review of PR A, 2026-12-24, the same way (Claude, under Jason's delegation of
2026-12-03):

36. **A line the previous release copies during a rollback may show the unit's new name.** That
    release copies no `unit_name`, so `line_fill_unit` takes the name the product's unit has at
    that moment. An order placed as Tray, the unit renamed to Flat, a rollback, a report filed:
    the report says Flat and the order Tray. The same holds for the order line of a quote it
    accepts. Only the label differs: quantity and price are copied, and `fractional` comes from the
    line's own code. PR A keeps this, as M2 specifies. PR B settles it for reports, where
    `line_fill_item` reads the order's line. It stays for an accepted quote: that release links the
    quote to its order after it has written the lines, so a trigger on the line cannot find it.

Decided in the build of PR B and its round 1 review, 2026-12-24, the same way (Claude, under
Jason's delegation of 2026-12-03):

37. **A selling unit whose own unit is retired by now can be restored.** A retired unit cannot be
    newly picked, but a product keeps the unit it has, and the same goes for a selling unit.
38. **When a line and a bigger selling unit both keep a product's base unit, the refusal is
    "Unit cannot change after ordering"**, today's words.
39. **One selling unit takes one change at a time in the dialog**: its price does not open while
    the row saves, and its switch is off while the price is edited. Each change sends the price
    and answers with the whole selling unit, so two at once could put an old price back. That
    holds only while the dialog stays open: a save still running after Done can be answered after
    a later one. So the page also reloads its products after each selling unit added or saved, as
    it does after a saved product (added after the round 2 review).

### Open for Jason

None blocks the build; each has the default above.

- May the owner let any unit take fractions (decision 4), or should it stay `kg` only?
- Should staff see the Units list (decision 8)?
- Is it right that a base unit cannot change once a bigger selling unit exists, even a retired
  one (decision 23)? The way out is a new product.
- Is a whole `contains` enough, or does a real product need 12.5 kg a sack (decision 5)?
- Should a reseller see a per-pack figure beside a case price? Not built: it rarely divides into
  whole centavos.
- After a rollback from B, a sent quote holding a bigger selling unit is mislabelled or refused
  when accepted on the old release. The deploy note says to cancel such quotes first. Is that
  acceptable, or should B wait until no rollback is expected?
- The v1 functional spec (3.2) and the v1 design (the Product row) still give `pack`, `kg` and `pc`
  as the units. Each exists twice: here in `docs/superpowers/specs/`
  (`2026-10-31-county-v1-functional-spec.md`, `2026-10-16-county-v1-design.md`) and in
  `county-architecture/design/` (`2026-10-31-v1-functional-spec.md`, `2026-10-16-v1-design.md`).
  None of the four is edited here. Should they be updated, or stay as the record of v1?

## 7. Playbook row

| ID | Item | Priority | Status | Blocked by |
|---|---|---|---|---|
| PI9 | Units and conversions (parity increment 9): the business's own units; a product sold in bigger units with their own prices; lines name a selling unit; the minimum, the production run and sales count base units | P1; priority proposed, not set by Jason (accepted as parity increment 9 by ADR 0020) | planned (`docs/superpowers/plans/2026-12-24-units-and-conversions.md`; two pull requests, A `pi9-units-and-conversions-a` and B `pi9-units-and-conversions-b`) | — |

## 8. What this leaves for PI10 and PI11

- PI10: drop every shim trigger and function the two migrations create; make `product.unit_id`
  and the lines' `selling_unit_id`, `unit_name`, `fractional` and `base_unit_name` `NOT NULL`
  (already always written); remove the `productId` line form with the `q<id>` and `r<id>`
  fields, the `unit` code form and `CatalogProductView.price`; decide what the product-level
  tier-price operations and the one-row-per-product tier list mean with several variants. The
  minimum already refuses on every line of the product. `MigrationScratch` is there to reuse.
  Test fixtures that insert a business or a product by SQL rely on the shim today and must write
  units, a variant and a base themselves.
- PI10's build also runs the real-stack tier after each green commit that changes the order page.
  In PR B it ran only at the end, and older specs of that tier were red for several commits.
- PI11: `base_quantity` on `order_line` is the committed and delivered figure; every write under a
  product already takes its lock.

What PI10's plan asks of this one, and where it is now settled:

- "Every lookup of the base selling unit of a product takes the first base by variant id and
  never asserts there is exactly one, tested on data with two variants": done. The rule is in
  section 3 (`persistence`, PR B) and decision 32; the test is U10.
- "The PI9 release only writes the legacy columns, which nothing reads": now promised. Section 3
  (`persistence`, PR B), decision 6 and L5. PI10's refresh grep of this item's code should find
  no reader; cycle 14 of PR B runs the same grep first.
- The key of a product with no unit is `unitId` (decision 31), as PI10's PU1 expects.
- Names PI10 reads: the triggers `business_seed_units`, `product_fill_unit`, `line_fill_unit`
  (A; replaced in B by `line_fill_item`), `product_has_base`, `product_copy_base`,
  `tier_price_mirror`; the function `county_seed_units`; the constraint
  `product_variant_one_per_product`.
- **Not settled here, for PI10's refresh.** Decision 15 and MN1 report a short minimum on every
  submitted line of the product. PI10's plan (its decision 4, its hooks table and N1 to N3)
  says this item reports once, on the first line. Its refresh list already covers the case
  ("else N1 to N3 are red"). This plan keeps its decision: it is today's rule, and the reseller
  may fix either row. PI10 should change its three tests, not this behaviour, unless Jason
  prefers one message.
