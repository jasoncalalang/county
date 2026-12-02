# Plan: minimum order and order windows

Date: 2026-12-02. Work item: `PI2` in `docs/agent-playbook.md`, parity increment 2 of
`county-architecture/design/2026-12-01-itemcount-parity-roadmap.md` (ADR 0020), which is ADR
0014 feature 4. Design: Beyond-v1 build plan §5 (`design/2026-11-23-beyond-v1-itemcount-build-plan.md`).
ADRs that govern it: 0009 (expand-first migrations), 0012 (orders never change after placement),
0013 and 0015 (lock order), 0017 (decimal quantities), 0020. Decision PD9 (Jason, 2026-12-02):
a minimum order applies per reseller per delivery date; a reseller meets a product's minimum
with the total of all their non-cancelled orders for that delivery date, not per single order.

**Two pull requests, one plan.** The item is two independent gates with an API, a dashboard
screen and a reseller page change each, about 14 cycles together.

| PR | Branch | Contents | Migration |
|---|---|---|---|
| A | `pi2-moq-windows` (this one) | Minimum order per product | `V10__product_minimum_order.sql` |
| B | `pi2-order-windows`, stacked on A | Ordering hours and closed days | `V11__order_window.sql` |

Each PR runs the build and review loop on its own and is green without the other. If another
PR takes `V10` first, renumber both.

## 1. Scope and non-goals

The source. Build plan §5: "Per-product MOQ + per-delivery-date MOQ tally, plus an order-window
start/end time and restricted days of week". Roadmap: "Minimum order and order windows: ADR
0014 feature 4". Build plan §5.8: "All four checks are placement-time gates only; nothing is
written onto [the order] for them."

In scope, PR A:

- The owner sets a minimum quantity on a product (`0` means none, the default).
- Placing an order is refused when, for a product on it, the reseller's non-cancelled quantity
  of that product for the order's delivery date, plus the new line, is below the minimum (PD9).
- The reseller's price list shows each minimum and what they have already ordered for the next
  delivery date. The dashboard's Products screen shows and edits the minimum.

In scope, PR B:

- The owner sets ordering hours (a start and an end time, or none) and closed days of the week.
- Placing an order outside the hours or on a closed day is refused. The reseller's price list
  says ordering is closed and when it opens, and says when it closes today.
- A Settings section edits them through `PUT /settings/order-window`.

Rules that follow from PD9 and ADR 0012, stated once:

- The minimum applies only to products on the order being placed. The first order of a product
  for a delivery date must reach the minimum; later ones for that date can be any size.
- An order after the cut-off gets a later delivery date, so it is tallied against that date.
- **Cancel is never refused by a minimum.** If a cancel drops the day's total below a minimum,
  the reseller's other orders for that date stay exactly as they are (ADR 0012; build plan
  §5.8 a). Cancelled orders leave the tally, so the next order for that date has to bring the
  total back up. Each order still needs the owner's confirm, and the owner can cancel it.
- Raising, lowering or clearing a minimum, the hours or the closed days affects new orders only.
- **Accepting a quote is not gated** by a minimum, the hours or a closed day: the quote is the
  owner's own offer, as it already is for a deactivated product or a changed price
  (`api/README.md`). The order it places counts in the tally. Creating a quote is not gated.
  This is open question 2.
- A replayed placement (same key) returns the original order whatever the gates say now.

Where this plan departs from build plan §5, and why:

| Build plan §5 | This plan | Why |
|---|---|---|
| `min_order_quantity` checked per order line | Tallied per reseller per delivery date | PD9 |
| `INTEGER`, 1 to 9999, default 1 | `NUMERIC(7,3)`, 0 to 9999, default 0 = none | ADR 0017: a default of 1 would refuse every 0.5 kg order |
| `business.min_order_value`, a peso minimum per date | Not built | PD9 names a product's minimum only; open question 1 |
| `V3`, table `purchase_order` | `V10`, `V11`, table `sales_order` | V3 to V9 are taken; ADR 0016 |
| Window endpoint on the settings resource | Its own resource and service | `OwnerResource` and `Owners` do not grow (`CLAUDE.md`) |
| `CHECK (start <= end)` | `start < end` | An empty window is a lock-out; §5.6 already says "before" |

Non-goals (YAGNI):

- No peso minimum, no minimum per order, per tier or per reseller, no maximum, no pack multiples.
- No "below minimum" flag on orders, no automatic cancel, no change to any order view.
- No hours that cross midnight (22:00 to 04:00 is a 422), no per-day hours, no holidays or
  blackout dates (increment 7), no "pause ordering" switch (all seven days closed is a 422).
- No window or minimum on quotes. No rate limiting. No dashboard warning for a tight window.
- The functional spec §5.7 row and the roadmap's PD9 line are in `county-architecture`; this
  item does not edit that repository.

## 2. Threat model

Assets: the owner's ordering rules (minimums, hours, closed days); the integrity of the day's
order book (no order the rules refuse); a reseller's own order quantities, which the tally reads.

Actors: owner; reseller holding a link; anonymous caller; owner of another tenant.

Entry points: `POST`/`PUT /api/products`, `PUT /api/settings/order-window` (new),
`GET`/`PUT /api/settings`, `GET /api/me`; `GET /api/order/{token}`,
`POST /api/order/{token}/orders`, `POST /api/order/{token}/quotes/{id}/accept`,
`POST /api/order/{token}/orders/{id}/cancel`; the reseller page's form post.

| # | Abuse case | Control | Test |
|---|---|---|---|
| A1 | Reseller sends `minOrderQuantity`, a delivery date, a time or `orderingOpen` with the order | `Inputs.Place` carries none; unknown fields are ignored; the server computes the date and reads its own clock | M14, W14 |
| A2 | Reseller places a qualifying order, tops up with a small one, cancels the first, and keeps an under-minimum order | Accepted by rule (ADR 0012). The order still needs the owner's confirm; the tally drops the cancelled order, so no further small order gets in | M13 |
| A3 | Two requests from one reseller race so a small order is counted against an order that never commits | Both hold the reseller and business write locks; the tally is read after them and sees only committed orders | M17 |
| A4 | A placement slips past a minimum the owner is saving at that moment | The minimum is read from the product row under the share lock placement already takes; the edit holds the write lock | M18 |
| A5 | Reseller meets a minimum with another reseller's or another tenant's orders | The tally filters by the token's tenant and reseller id, both bound parameters | M12, M20 |
| A6 | Reseller reads another reseller's quantities from the refusal or the price list | Both show only the tally of the token's own reseller | M12, M21 |
| A7 | Reseller splits a product over two lines to confuse the tally | A repeated product is already a 422 | existing `OrderingApiTest`; M9 uses one line per product |
| A8 | Reseller replays an old key to get a new order while closed or under a minimum | A replay returns the stored order and creates nothing; another reseller's key is still a 409 | M15, W13 |
| A9 | Reseller orders in closed hours by posting straight to the API or from a cached page | The gate is in `Orders.place`, not the page | W10, W11, L6, E4 |
| A10 | Reseller cancels to escape, or is trapped by, a minimum | Cancel has no gate | M13, W15 |
| A11 | Owner of tenant B sets tenant A's minimum or window | Tenant from the verified subject; a product id of another tenant is 404; the window endpoint takes no id | M20, W8 |
| A12 | Anonymous caller sets a minimum or the window | `@Authenticated`; 401 | M20, W8 |
| A13 | Owner input breaks placement: a negative or huge minimum, a fraction of a pack, a window that never opens, a day 0 or 8 | Typed, bounded inputs; 422 with the `errors` map; `CHECK` constraints behind them | M2, M4 to M6, W2, W4 to W7 |
| A14 | An older dashboard's `PUT /products/{id}` or `PUT /settings` silently clears a minimum or the window | An omitted minimum keeps the stored one; `PUT /settings` takes no window from its body and keeps the stored one (its save reads the business row under the write lock, so it also keeps the numbers and window another request committed meanwhile) | M7, W9 |
| A15 | A product or business name with markup reaches the reseller page through the new text | Only the escaping `html` template; no `raw` for data | L3, L7 |
| A16 | Refusals leak ids, SQL or another tenant's settings | Messages carry the product's name, the minimum and the caller's own total only | M9, M20, W10 |
| A17 | Tenant B's window or minimum affects tenant A's resellers | Every read is by the token's tenant | M20, W8 |

Logs gain nothing: no token, link or mobile number is logged. Responses stay `no-store`.

## 3. Design

### PR A: minimum order

Migration `V10__product_minimum_order.sql` (expand-first: the previous release inserts products
without the column and ignores it):

```sql
ALTER TABLE product ADD COLUMN min_order_quantity NUMERIC(7,3) NOT NULL DEFAULT 0
  CONSTRAINT product_min_order_quantity_check
    CHECK (min_order_quantity >= 0 AND min_order_quantity <= 9999);
CREATE INDEX sales_order_reseller_delivery_idx
  ON sales_order (tenant_id, reseller_id, delivery_date, status);
```

`domain`:

- `MinimumOrder` (new, pure): `met(minimum, alreadyOrdered, quantity)` is true when the minimum
  is 0 or `alreadyOrdered + quantity >= minimum`, compared as decimals with no rounding.
- `Refusal.fields(Map<String,String>)` (new factory): one 422 naming every line under its
  minimum, so the reseller fixes them in one round trip.
- `Requests.Product`, `Results.Product` gain `minOrderQuantity`; `Results.CatalogProduct` gains
  `minOrderQuantity` and `orderedQuantity`.

`persistence`:

- `Product.minOrderQuantity` (`BigDecimal`).
- `Catalog.save`: a null minimum keeps the stored one (0 on create); a minimum the saved unit
  does not allow (`Unit.allows`) is a 422 on `minOrderQuantity`, including when only the unit
  changed.
- `OrderMinimums` (new, package-private bean): `ordered(reseller, deliveryDate, productIds)`
  is one parameterised JPQL aggregate, `sum(l.quantity)` grouped by product over the reseller's
  orders for that date whose status is not `CANCELLED` (bound from the enum); `check(reseller,
  deliveryDate, priced)` throws `Refusal.fields` for every line where `MinimumOrder.met` is
  false.
- `Pricing.PricedLine` gains `index`, the line's position as submitted, which `Pricing` already
  computes.
- `Orders.place` after the replay return: price the lines, read `now`, compute the delivery
  date, call `OrderMinimums.check`, then take the order number and insert. Three lines moved,
  one added.
- `Orders.catalog` moves to `ResellerCatalog` (new service) with `tierPrices`, and gains the two
  product fields; `orderedQuantity` is the tally for the delivery date the catalog shows.
  `Orders` shrinks; `ResellerResource` injects `ResellerCatalog`.
- `Quotes` is not touched.

`api`: `Inputs.Product` gains `@DecimalMin("0") @DecimalMax("9999") @Digits(integer = 4,
fraction = 3) BigDecimal minOrderQuantity` (nullable). `Views.Product` gains `minOrderQuantity`;
`Views.CatalogProduct` gains `minOrderQuantity` and `orderedQuantity`; all three leave through
`Quantity.wire`. No new path, no new resource.

Refusal: `422`, `detail` "Check the submitted fields", `errors` keyed `lines[i].quantity` for
each failing line as submitted: `"Tocino has a minimum of 5 kg per delivery date; this order
brings you to 3 kg for 2026-12-05"`.

Locks (ADR 0013, 0015): unchanged order, no new target. Placement holds the reseller (write),
the business (write) and each product (share, ascending id), reads the clock, then reads the
tally with no lock. It is race-free because the only writers of a non-cancelled order for a
reseller, `Orders.place` and `Quotes.accept`, both hold that reseller's row and the business
row for writing until commit, and the tally is a statement that starts after both are held, so
under read committed it sees every committed order and no uncommitted one. A cancel takes the
order lock only (and the reseller, for a reseller's cancel) and may commit on either side of a
placement; either way the result is one the cancel rule above allows. `api/README.md`'s lock
note gains: "The minimum-order tally is not a lock target."

Web:

- `lib/api-types.ts`: the three fields.
- `lib/dashboard/product-form.ts`: `validateProductMinimum(value, unit)` on `parseQuantity`
  (empty reads as 0); `readProductForm`, `productChange` (`"minimum"`), `productBody`,
  `addProductFailure` and `saveProductFailure` carry `minOrderQuantity`.
- `app/(dashboard)/products/page.tsx`: a "Minimum per delivery date" field in the add form and
  an inline-edit column, "None" for 0. Wiring only.
- `lib/order-page/render.ts`: a row with a minimum reads `kg · ₱120.00 · minimum 5 kg per
  delivery date`, and `3 kg already ordered` when `orderedQuantity` is above 0. No `min`
  attribute and no script change: 0 still means "not ordering" and a top-up may be small.
  `handlers.ts` is unchanged; it already maps `lines[i].quantity` to the row.
- `e2e/fake-api.mjs`: the fields and the same tally rule.

OpenAPI (`./gradlew updateOpenApi`, diff committed in the `feat:` commit that changes it):
`ProductView.minOrderQuantity`, `Product` input `minOrderQuantity`,
`CatalogProductView.minOrderQuantity` and `.orderedQuantity`. Order views unchanged.

### PR B: order window

Migration `V11__order_window.sql` (defaults mean always open):

```sql
ALTER TABLE business
  ADD COLUMN order_window_start TIME,
  ADD COLUMN order_window_end TIME,
  ADD COLUMN restricted_days INTEGER[] NOT NULL DEFAULT '{}',
  ADD CONSTRAINT business_order_window_check CHECK (
    (order_window_start IS NULL AND order_window_end IS NULL)
    OR order_window_start < order_window_end),
  ADD CONSTRAINT business_restricted_days_check CHECK (
    restricted_days <@ ARRAY[1,2,3,4,5,6,7] AND cardinality(restricted_days) < 7);
```

As built, the first check's second branch reads `(order_window_start IS NOT NULL AND
order_window_end IS NOT NULL AND order_window_start < order_window_end)`: with the SQL above, a start
with no end makes `start < end` NULL, which a CHECK accepts, and W2 refuses it.

`domain`:

- `OrderWindow` (new, pure, modelled on `DeliveryDates`): `state(now, zone, start, end,
  restrictedDays)` returns `State(open, opensAt, closesAt)`. Open when today in `zone` is not a
  restricted day and, if hours are set, `start <= time < end` (the end is exclusive, as the
  cut-off is). `opensAt` is the next instant it is open, null when open. `closesAt` is today's
  end, null when closed or when no hours are set.
- `Refusal.invalid(String detail)` (new factory): `INVALID` with an empty `errors` map.
- `Requests.OrderWindow(String start, String end, Set<Integer> restrictedDays)`.
  `Results.Business` gains `orderWindowStart`, `orderWindowEnd`, `restrictedDays`;
  `Results.Catalog` gains `orderingOpen`, `opensAt`, `closesAt`.

`persistence`:

- `Business` gains the three fields.
- `OrderWindows` (new service): `save(subject, Requests.OrderWindow)` replaces all three and
  returns `Results.Business`; package-private `check(business, now)` throws
  `Refusal.invalid("Ordering is closed")`; `state(business, now)` for the catalog. It takes the
  business row for writing as it reads it (`Tenants.lockedOf`), as `Owners.saveSettings` now does too: without
  the lock the flush writes back the order and quote numbers read before the wait.
- `BusinessResults.of(Business)` (new, package-private): the mapping moves out of `Owners.view`
  so `Owners` and `OrderWindows` share it and `Owners` does not grow.
- `Orders.place`: `windows.check(business, now)` before `OrderMinimums.check`. It runs after
  pricing because the clock is read once, after the last row lock (`api/README.md`), so a line
  error is reported before a closed window.
- `ResellerCatalog`: the three catalog fields. `Quotes` is not touched.

`api`:

- `OwnerOrderWindowResource` (new, `@Authenticated`): `PUT settings/order-window`, the only
  operation. `ResourceStructureTest` gets the area `settings/order-window` before `settings`.
- `Inputs.OrderWindow(@Schema(format = "time", nullable = true) String start, same for end,
  @NotNull Set<@NotNull @Min(1) @Max(7) Integer> restrictedDays)`.
- `Views.Business` gains `orderWindowStart`, `orderWindowEnd` (nullable `time`) and
  `restrictedDays`; `Views.Catalog` gains `orderingOpen`, `opensAt`, `closesAt` (nullable
  `date-time`, UTC, through `WireTimes.instant`). `WireTimes.clock` returns null for null.
- `Inputs.Business` is unchanged: `PUT /settings` and `POST /tenants` do not carry the window.

Refusals:

| Case | Status | `errors` |
|---|---|---|
| Placing while closed | 422, detail "Ordering is closed" | `{}` |
| `start` or `end` not a time | 422 | `start` / `end`: "Enter a time such as 08:00" |
| One of the two without the other | 422 | the missing one: "Enter both a start and an end time, or neither" |
| `end` not after `start` | 422 | `end`: "Use an end time after the start time" |
| `restrictedDays` missing, or a day outside 1 to 7 | 422 | `restrictedDays` (the key bean validation gives `deliveryDays` today) |
| All seven days | 422 | `restrictedDays`: "Leave at least one day open" |

Locks: no new target. The window is read from the business row placement already holds for
writing, so a window saved during a placement applies to the next one. Saving the window (and
`PUT /settings`) takes that row for writing before it reads it, and nothing else, so it never
writes back stale numbers (review of this PR found it; `Owners.saveSettings` had the same bug on main).

Web:

- `lib/api-types.ts`: the fields and `OrderWindowInput`.
- `lib/dashboard/order-window.ts` (new): `readOrderWindowForm(data)` returns the input or
  field errors with the API's rules and keys; `orderWindowSummary(business)` for the saved state.
- `app/(dashboard)/_components/order-window-form.tsx` (new) and a second form on
  `settings/page.tsx`, "Ordering hours": start, end, closed days, Save. Its own Save button,
  because it is its own endpoint. Wiring only.
- `lib/order-page/render.ts`: when closed, a banner "Ordering is closed. It opens Tue, 8 Dec
  at 8:00 AM." and the quantity inputs, the note and Place order are `disabled` (an HTML
  attribute, so it works with no script; typed values stay). When open with a `closesAt`,
  "Order by 5:00 PM today." Times are formatted in Asia/Manila by `lib/format.ts`.
- `lib/order-page/handlers.ts`: a 422 with no field errors re-renders the price list from a
  fresh catalog; when that catalog is closed the message is "Ordering is closed. Your order
  was not placed." instead of the generic one.
- `e2e/fake-api.mjs`: the endpoint, the fields and the gate.

OpenAPI: new path `PUT /settings/order-window` with `OrderWindow` input; `BusinessView` gains
three fields (so `GET /me`, `POST /tenants`, `GET`/`PUT /settings` answers do too);
`CatalogView` gains three.

### Docs, in each PR

`api/README.md`: the endpoint list, a paragraph of rules per gate, the lock note sentence.
`docs/agent-playbook.md`: PI2 row (A done, B open; then done). Deploy note for V10 and V11: a
rollback to the previous release ignores minimums and the window, it does not break.

## 4. Test list

API tests pin time with `TestClock` and release it in `@AfterEach`. "Stub" means the smallest
signature that throws `UnsupportedOperationException`.

### PR A

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| M1 | `MinimumOrder.met`: 0 is always met; 2.499 of 2.5 is not; 2.5 is; 2 already plus 0.5 is | `domain/MinimumOrderTest` (new) | stub |
| M2 | Schema: `min_order_quantity` is `NOT NULL DEFAULT 0`; the check rejects -1 and 9999.001; the index exists | `api/MinimumOrderSchemaTest` (new) | no column |
| M3 | Create and update a product with a minimum; `GET /products` returns it; a product created without one has 0 | `api/MinimumOrderApiTest` (new) | field absent |
| M4 | `minOrderQuantity` of -1 is 422 on `minOrderQuantity` | same | accepted |
| M5 | 10000, and 1.2345 (a fourth decimal), are each 422 on `minOrderQuantity` | same | accepted |
| M6 | 2.5 on a `pack` is 422 on `minOrderQuantity`; 2.5 on a `kg` is saved; changing a product with minimum 2.5 from `kg` to `pc` is 422 on `minOrderQuantity`; a string is 422 on the same key | same | accepted |
| M7 | `PUT /products/{id}` without `minOrderQuantity` keeps the stored minimum; `0` clears it | same | reset or absent |
| M8 | Minimum 5: a first order of 4 is 422; of 5 is 201; minimum 0 leaves placement as it is | same | 201 |
| M9 | The 422 has `errors["lines[i].quantity"]` at the submitted index (lines sent in descending product id), names the product, the minimum and the total, and reports two failing lines at once; no order row and no order number is consumed | same | 201 |
| M10 | After an order of 5, an order of 1 for the same delivery date is 201 | same | passes before the gate; written with M8, say so |
| M11 | Fractions: minimum 2.5 kg, 2.499 is 422, 2.5 is 201, then 0.001 is 201 | same | 201 for 2.499 |
| M12 | Another reseller's order of 5 does not let this reseller order 1; the refusal and the catalog's `orderedQuantity` show only this reseller's quantity | same | 201 |
| M13 | Cancel: order 5, order 1, cancel the 5 (as reseller, and in a second case as owner): both cancels are 200, the order of 1 is unchanged and still `placed`, the owner can confirm or cancel it, a new order of 1 is 422, a new order of 4 is 201 | same | 201 for the new order of 1 |
| M14 | `minOrderQuantity: 0`, `deliveryDate` and `orderedQuantity` in the placement body change nothing: 4 of 5 is still 422 | same | 201 |
| M15 | A replayed key returns the original order (200) after the owner raises the minimum above it; another reseller's key is still 409 | same | guard: passes when written, say so |
| M16 | With the clock pinned: an order of 5 before the cut-off, an order of 1 after it is 422, tallied against the later delivery date | same | 201 |
| M17 | Concurrency: a test connection holds the business row and inserts a qualifying order for the reseller; a top-up of 1 waits (`BlockedRequest`); after commit it is 201; when the holder rolls back instead it is 422 | `api/MinimumOrderConcurrencyTest` (new) | 201 after rollback |
| M18 | Concurrency: a placement of 4 waits on a product whose minimum is being raised from 0 to 5; after the edit commits it is 422 | same | 201 |
| M19 | Quotes: with minimum 5, creating, sending and accepting a quote for 2 all succeed; a direct order of 2 for that date is then 422 and of 3 is 201 | `api/QuoteApiTest` | 201 for the order of 2 |
| M20 | Isolation: tenant B's owner gets 404 setting a minimum on tenant A's product and A's minimum is unchanged; B's minimum on a same-named product does not gate A's reseller; no token is 401 | `api/IsolationApiTest` | the 404 and 401 assertions are guards; the gate assertion fails (A's order under B's minimum must be 201 and A's own minimum must still refuse) |
| M21 | The catalog gives each product's `minOrderQuantity` and the reseller's `orderedQuantity` for the delivery date shown, without cancelled orders, without trailing zeros | `api/MinimumOrderApiTest` | fields absent |
| P1 | `validateProductMinimum`: empty and 0 read as 0; 2.5 for kg; 2.5 for pack, -1, 10000 and text are messages | `web/lib/dashboard/product-form.test.ts` | stub |
| P2 | `readProductForm`, `productChange("minimum")` and `productBody` carry the minimum; a 422 on `minOrderQuantity` is shown on that field | same | absent |
| L1 | A row with a minimum shows it with its unit; a row with 0 shows nothing | `web/lib/order-page/handlers.test.ts` | not rendered |
| L2 | `orderedQuantity` above 0 shows "already ordered"; 0 shows nothing | same | not rendered |
| L3 | A product name with markup in a minimum refusal comes back escaped, linked to its row, with the typed quantities kept | same | guard for A15: passes when written, say so |
| E1 | Fake API: the owner sets a minimum on Products; the reseller page shows it; an order under it re-renders with the message; an order at it is placed | `web/e2e/demo.spec.ts` | not rendered |
| E2 | Real stack: the same path, then a small top-up is placed, with no JavaScript in the reseller's browser | `web/e2e-real/minimum-order.spec.ts` (new) | not rendered |

### PR B

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| W1 | `OrderWindow.state` in Asia/Manila: closed one minute before start, open at start, open one minute before end, closed at end; a restricted day is closed at any time; no hours and no days is always open; `opensAt` skips restricted days and lands on the next start (or midnight with no hours); `closesAt` is today's end, null with no hours | `domain/OrderWindowTest` (new) | stub |
| W2 | Schema: defaults are null, null, `{}`; the checks reject one time alone, start equal to end, day 8 and seven days | `api/OrderWindowSchemaTest` (new) | no columns |
| W3 | `PUT /settings/order-window` replaces start, end and days and returns the business; `GET /settings` and `GET /me` show them; nulls with `[]` reopen fully | `api/OrderWindowApiTest` (new) | 404, no path |
| W4 | `start` not a time is 422 on `start`; `end` not a time is 422 on `end` | same | no path |
| W5 | Only `start`, and only `end`, are each 422 on the missing field | same | no path |
| W6 | `end` equal to or before `start` is 422 on `end` | same | no path |
| W7 | `restrictedDays` missing, containing 0 or 8, or all seven days, are each 422 on `restrictedDays`; nothing is saved | same | no path |
| W8 | Isolation: tenant B saving a window leaves A's settings and A's reseller's `orderingOpen` unchanged; an owner with no business gets 404; no token is 401; a `tenantId` or `id` in the body is ignored | `api/IsolationApiTest` | no path |
| W9 | `PUT /settings` with today's body leaves the window as stored; window fields added to that body are ignored | `api/OrderWindowApiTest` | fields absent from the answer |
| W10 | Placing one minute before start, at end, and on a restricted day is 422 "Ordering is closed" with an empty `errors` map; no order row, no number consumed; placing at start is 201 | same | 201 |
| W11 | The window closes between the catalog read (`orderingOpen` true) and the placement: 422 | same | 201 |
| W12 | A placement that waits on the business lock past the end time is refused (`BlockedRequest`), and one that waits until the start is accepted | `api/QuoteLockClockApiTest` | 201 |
| W13 | A replayed key while closed returns the original order (200) | `api/OrderWindowApiTest` | guard: passes when written, say so |
| W14 | `orderingOpen: true`, a time or a timezone in the placement body changes nothing | same | 201 |
| W15 | While closed, accepting a sent quote is 201, and cancelling an order is 200 | same | guard for the stated rule: passes when written, say so |
| W16 | The catalog gives `orderingOpen`, `opensAt` and `closesAt` at pinned times: open with hours, open without, closed before start, closed on a restricted day | same | fields absent |
| W17 | `Refusal.invalid` maps to 422 with its detail and `{}` | `api/RefusalMappingTest` | stub |
| W18 | `PUT settings/order-window` is declared only by `OwnerOrderWindowResource`, which is `@Authenticated`; `OwnerResource` still declares its five operations | `api/ResourceStructureTest` | class missing |
| S1 | `readOrderWindowForm`: both empty is null and null; one alone, end not after start, and seven days are field errors with the API's keys; days read as a set | `web/lib/dashboard/order-window.test.ts` (new) | stub |
| S2 | `orderWindowSummary`: "Open all day, every day", hours, closed days | same | stub |
| L4 | Closed: the banner gives when it opens in Manila time; inputs, note and button are `disabled`; products and prices still show | `web/lib/order-page/handlers.test.ts` | not rendered |
| L5 | Open with `closesAt`: "Order by 5:00 PM today"; open without: nothing new | same | not rendered |
| L6 | A 422 with no field errors and a catalog that is now closed re-renders with "Ordering is closed. Your order was not placed.", status 422, typed quantities kept | same | generic message |
| L7 | A business name with markup on the closed page is escaped | same | guard for A15: passes when written, say so |
| E3 | Fake API: the owner saves hours and a closed day on Settings; a reload shows them; an invalid pair shows the field message | `web/e2e/demo.spec.ts` | not rendered |
| E4 | Real stack: the owner closes today's weekday (Manila); the reseller page is closed with the form disabled and a direct `POST` is 422; the owner reopens and the order is placed | `web/e2e-real/order-window.spec.ts` (new) | not rendered |

`OwnerAuthApiTest` and the expired-link walk in `ResellerLinkApiTest` read the committed
contract, so they cover the new path and the changed operations once OpenAPI is updated; the
builder confirms both ran against them.

## 5. Commit sequence

PR A, on `pi2-moq-windows`:

1. `docs: plan minimum order and order windows` (this file and the PD9 answer, alone).
2. Rule: `test:` M1 → `feat:` → `refactor:` or reason.
3. Product minimum: `test:` M2 to M7 → `feat:` V10, entity, input, view, OpenAPI →
   `refactor:` or reason.
4. Placement gate: `test:` M8 to M20 → `feat:` `OrderMinimums`, `Refusal.fields`,
   `PricedLine.index`, the call in `Orders.place` → `refactor:` or reason.
5. Catalog: `test:` M21 → `feat:` the two fields, OpenAPI → `refactor:` move the price list
   read from `Orders` to `ResellerCatalog`.
6. Products screen: `test:` P1, P2 → `feat:` → `refactor:` or reason.
7. Reseller page: `test:` L1 to L3 → `feat:` → `refactor:` or reason.
8. End to end: `test:` E1, E2 (with the fake API change) → `feat:` the Products page wiring →
   `refactor:` or reason.
9. `docs:` README, lock note, playbook PI2 row.

PR B, on `pi2-order-windows`:

1. Rule: `test:` W1 → `feat:` → `refactor:` or reason.
2. Owner endpoint: `test:` W2 to W9, W17, W18 → `feat:` V11, `OwnerOrderWindowResource`,
   `OrderWindows.save`, `Refusal.invalid`, views, OpenAPI → `refactor:` `BusinessResults` out
   of `Owners`.
3. Placement gate: `test:` W10 to W15 → `feat:` → `refactor:` or reason.
4. Catalog: `test:` W16 → `feat:` the three fields, OpenAPI → `refactor:` or reason.
5. Settings screen: `test:` S1, S2 → `feat:` → `refactor:` or reason.
6. Reseller page: `test:` L4 to L7 → `feat:` → `refactor:` or reason.
7. End to end: `test:` E3, E4 → `feat:` the Settings wiring → `refactor:` or reason.
8. `docs:` README, playbook PI2 row done.

## 6. Open questions for Jason

Each has the default this plan builds. An answer that differs is a follow-up cycle before the
PR merges; questions 1 and 2 change the most, so answer those first.

1. **A peso minimum per delivery date.** Build plan §5 also has `business.min_order_value`: a
   reseller's orders for a delivery date must total at least an amount. PD9 speaks of a
   product's minimum only. Default: not built. It is one additive column and one more tally
   later.
2. **Quotes.** Does accepting a quote have to meet the minimum and fall inside ordering hours?
   Default: no, the quote is your offer and its order counts toward the day's total. If yes,
   the quote page needs its own refusal text.
3. **Orders left under a minimum by a cancel.** They stay as placed (ADR 0012) and nothing
   marks them. Default: no flag on the Orders screen; you see them when you confirm. Say if you
   want a "below minimum" mark.
4. **Hours across midnight** (for example 22:00 to 04:00). Default: refused; start must be
   before end on one day.
5. **Closing every day**, as a pause. Default: refused, as the build plan says; at least one
   day stays open.
6. **Closed days are about placing, not delivery.** A closed Sunday stops orders being placed
   on Sunday; delivery days and the cut-off are unchanged. Default: as written.
7. **Words on the reseller page**: "minimum 5 kg per delivery date", "3 kg already ordered",
   "Ordering is closed. It opens Tue, 8 Dec at 8:00 AM.", "Order by 5:00 PM today." Default:
   these. Also: does "3 kg already ordered" show only on a product that has a minimum, or on any
   product? Built: any product with something already ordered for the date (L2 reads that way);
   limiting it to products with a minimum is a one-line change in `productNotes`.
8. **`county-architecture`**: the roadmap's PD9 line and functional spec §5.7 need the answer
   and the "new orders only" row. Not part of these PRs; say who updates them.
