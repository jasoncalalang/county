# Plan: stock on hand

Date: 2026-12-24. Work item: `PI11`, parity increment 11 of
`county-architecture/design/2026-12-01-itemcount-parity-roadmap.md` (ADR 0020), playbook row `W7`.
Governing: ADR 0009 (the previous release works on the new schema), 0012 (orders are immutable),
0013 and 0015 (lock order), 0017 (quantities), 0021 PD5 and PD6, 0022 (a level per operation), and
the phase 2 outline (`phase-2-outline.md`, sections 1.1, 2.3, 2.7, 2.8, 3).

Written before PI8 B, SF1, PI9 and PI10 were built; refreshed on 2026-12-25 against the code of
`pi10-variants-b` (migrations to V20), from which `pi11-stock-on-hand-a` is cut. The names this
plan takes from those items are in "Hooks"; section 8 records what the refresh changed.

**This item needs ADR 0023 accepted before PR A merges** (roadmap row 11; a new lock target). The
draft, status proposed, decided by Claude under Jason's delegation of 2026-12-03, is
`adr/0023-stock-on-hand.md`, filed as a proposal for `county-architecture` (its last accepted ADR
is 0022, so 0023 is free). Nothing in it weakens tenant isolation, authentication, validation or
secrets handling.

W7 as written (`product.stock_on_hand`, decrement at confirm, cancel does not restore) is
superseded by PD6 and by increments 9 and 10; this plan follows the ADR and the outline.

**Two pull requests**, stacked on PI10, each leaving `main` working:

- **PR A, `pi11-stock-on-hand-a`: the ledger and the business's side.** The migration, tracking on and
  off, stock list, history, adjust, count, reorder point, low flag, delivery lowers on hand, the
  Stock screen; the unit of a counted product can no longer change. After A a business counts
  its stock and sees promised and available; nothing a reseller does changes. About 19 cycles.
- **PR B, `pi11-stock-on-hand-b`: the refusal.** Placement and quote acceptance refuse above available;
  the reseller's page shows the short lines. No migration, no new operation. About 8 cycles.

A before B because B without A would refuse orders with no way to receive stock. Between A and B
a tracked product can still be oversold, exactly as today; A's screens do not say otherwise.

## 1. Scope and non-goals

Source. Roadmap row 11: "Stock on hand: tracked stock, adjustments, reorder point, low-stock flag
(W7)". ADR 0021 PD6: "Stock tracking is switched on per product ... A tracked product has stock
**on hand** and stock **committed**; **available** is the difference. Placing an order commits its
quantities. An order line above what is available is refused at placement, with the available
quantity in the refusal. Accepting a quote is a placement and is checked the same way. Confirming
changes no stock. Marking an order delivered lowers on hand and committed together. Cancelling
releases what the order committed. There is no switch to sell past zero". Appendix A, Stock:
"per-location counts, reorder points, lots with expiry, transfers, rejects" (shape only).

In scope:

- A switch per product; a count per variant in the product's base unit.
- A ledger of movements; on hand kept beside it; committed and available worked out.
- Turning tracking on with an opening count per variant, also when orders are open; turning off.
- Adjust (six reasons), count (compare and swap), history, the open orders of a variant.
- Delivery lowers on hand. Cancel releases by not counting. Confirm changes nothing.
- Reorder point per variant; a low mark and a low filter on the stock list.
- A product's base unit cannot change once any of its variants has a stock movement (ADR 0023
  Decision 1): the count, the reorder point and the history are in that unit.
- PR B: placement and acceptance refuse above available, naming each short line.

Non-goals (YAGNI): locations, lots, incoming, a stored committed counter, reservations that
expire, a sell-past-zero switch, an owner override of the refusal, any stock figure or sold-out
mark on the reseller's page, gating quote creation, notices or emails, reorder suggestions, a
stock export, an opening-stock import, stock effects of delivery reports, back-dated movements,
editing or deleting a movement, a free-form `correction` reason, cost or valuation, a navigation
link or any change to the app bar, a nav badge count, search on the stock list, the legacy-column
cleanup (its own playbook row), rate limiting in the API, any new runtime dependency. Nothing of
increments 12 to 15 is built.

## 2. Threat model

Assets: a tenant's stock figures and reorder points; the ledger of who moved stock and why; the
order book, which must not promise goods twice.

Actors: owner; staff member; removed staff member; reseller holding a link; anonymous caller;
owner or staff of another tenant.

Entry points: the nine new operations (section 3); `POST /orders/{id}/deliver`; `GET /products`;
`PUT /products/{id}` (the unit); PI10's `POST /products/{id}/variants`; under a link, `POST /api/order/{token}/orders`, `POST
/api/order/{token}/quotes/{id}/accept`, `GET /api/order/{token}`; the Stock and Products screens;
`GET /audit-log`.

| # | Abuse case | Control | Test |
|---|---|---|---|
| T1 | A reseller, or two at once, orders more than is available, in one line or across selling units of one variant | Stock rows locked after the products; on hand and committed read in the next statement; the whole order refused | G1, G2, H1, H2 |
| T2 | A reseller accepts a quote above available | The same gate in acceptance | Q1, H3 |
| T3 | A reseller reads the wholesaler's stock from the price list, an order, or a refusal | No stock field under `/api/order/{token}`; a refusal names only lines of a short variant and gives one figure for it (section 3, "The refusal"); a line that fits and an untracked product say nothing. Residual (PD6): one oversized order shows what is available of each product on it; it writes nothing | G2, G3, G4 |
| T4 | A reseller sends `onHand`, `available`, `stockTracked`, a tenant or a price with an order | Never read | G7 |
| T5 | A reseller replays a key to commit twice, or to get an order after stock ran out | A replay returns the stored order and writes nothing | G8, Q3 |
| T6 | A reseller holds stock for ever by placing and cancelling, or cancels and the stock stays held | Committed counts only placed and confirmed orders; rate limiting stays at the edge | G6 |
| T7 | Delivery is sent twice, or two at once | Order lock and status rule; unique `(order_id, variant_id)` for `delivered` | K1, M3 |
| T8 | An adjustment or a count is retried and applied twice; a key is reused elsewhere to read another movement; a key is reused with a corrected figure and the correction is silently dropped | Idempotency key checked under the stock row's lock, before every other refusal; unique `(tenant_id, idempotency_key)`; a key replayed with any other content, variant or action is a 409 with no data; the web keeps one key until the save is settled (3, "Keys") | A4, C4, K4, W2, W3 |
| T9 | A count overwrites a movement made since the screen loaded; an opening count includes goods that were delivered while the dialog was open | `expectedOnHand` (count) and `expectedCommitted` (start) compared under the lock; 409, nothing written | C2, K2, U4, K7 |
| T10 | A movement is edited or deleted to hide a loss; a request names its actor, time or resulting on hand | Append-only triggers; one writer in code; actor from the credential, time from the clock | M2, X2, A5 |
| T11 | Staff turns tracking on or off, or sets a reorder point | `@Requires(Access.OWNER)`: 403 before the body is read, the same for any id | Z1, the staff walk |
| T12 | Staff raises stock to let an order through, or writes stock off | Accepted: daily work (PD5). Each movement names the user and the role; history is append-only | A1 |
| T13 | Removed staff member reads or moves stock | Membership read on every request: 404 | Z2 |
| T14 | Owner or staff of tenant B reads or moves A's stock with A's product or variant id, counts A's variant into B's product, or B's orders count in A's committed | Tenant from the membership; every id looked up in it; 404; composite foreign keys; committed filtered by tenant | I1, M3 |
| T15 | No credential, or a link token as bearer | `@Authenticated`: 401 | `OwnerAuthApiTest` walk |
| T16 | Bad input: quantity 0, negative, a fourth decimal, above the bound, a fraction of a whole unit; an unknown or system reason; a note of 201 characters or with a NUL; a missing or malformed key; a count list that is not exactly the product's variants; a removal below zero; an addition above the bound; a bad `limit`, `after` or `low`; a cursor of the other list | Typed, bounded inputs; `StockRules`; 422 with the `errors` map; `CHECK`s behind them; columns wider than any valid result | R1, R4, U3, A3, C4, P2, S1, S3, L2 |
| T17 | Two orders naming variants in opposite order, or an order racing a delivery, a count or the tracking switch, deadlock or decide on a stale figure | One lock order (ADR 0023 Decision 9); stock rows by ascending id; decide in a separate statement | K3, K5, K6, H2 to H6 |
| T18 | The previous release adds a variant during or after the migration and leaves no row to lock | A trigger, created before the backfill, writes the `stock_level` row | M0, M1 |
| T19 | Markup in a note, a label or a product name reaches a screen or the order page | React text on the dashboard; the escaping `html` template on the order page | A6, W6, O3 |
| T20 | A refusal, a log or a request address repeats a note or shows SQL | No logger (`NoLoggingTest`); fixed texts; ids only in addresses | A3 |
| T21 | A change to tracking or a reorder point leaves no record | `AuditLog` in the change's transaction; `AuditTable` rows | U1, P1 |
| T22 | A staff member whose own display name is "Jason (owner)", with or without a direction control, reads as the owner on a movement that wrote stock off | The history line is built by `auditActor` (`web/lib/dashboard/audit.ts`): direction controls stripped, the role always appended, taken from the API | W8, S3 |
| T23 | The owner, or a retried save, moves a counted product to another unit: a new product tracked and counted at 12 Pack is moved to kg and its on hand, reorder point and ledger read 12 kg; a 2.5 kg count becomes 2.5 of a whole unit. PI9 and PI10 allow the change until a line or a bigger selling unit exists | `Catalog.checkUnitChange` refuses with 409 once any variant of the product has a movement, also after tracking has stopped; nothing is written. No new lock (section 3, "The unit of a counted product") | N1, N2, K8 |

## 3. Design

### Rules (`domain/StockRules`, pure)

- `Reason` (enum, `Wire`): `RECEIVED`, `RETURNED` (add, by hand); `DAMAGED`, `SPOILED`, `LOST`,
  `OWN_USE` (remove, by hand); `OPENING`, `COUNT`, `DELIVERED` (system). `Reason.byHand(text)`
  refuses anything else. Each by-hand reason has one direction, so the request carries a positive
  quantity and no sign.
- `available(onHand, committed)`; `low(tracked, productActive, variantActive, reorderPoint,
  available)`: true only when all three flags are true, a point is set, and available is at or
  below it.
- `quantity(value, fractional)`: 0.001 to `MAX` = 9 999 999.999 (a count and a reorder point also
  take 0), at most three decimals, whole unless the base unit is fractional.
- `adjusted(onHand, reason, quantity)`: the new on hand of an adjustment. It refuses an addition
  whose result is above `MAX` and a removal whose result is below 0. There is no lower bound on
  an addition: on hand may already be negative.
- `delivered(onHand, baseQuantity)`: the new on hand of a delivery. It refuses nothing.
- `shortage(available, lines, baseUnit)`: which of the four refusals a short variant gets, and
  its figures ("The refusal" below).

### The unit of a counted product (PR A)

Stock is stored in the product's base unit, and `Catalog.updateProduct` (PI9, PI10) lets that
unit change until `checkUnitChange` finds an order line, a quote line or a bigger selling unit.
A new product can be tracked and counted before any of those exists.

- `Catalog.checkUnitChange` gains a third refusal, after the two it has, so their texts and
  tests do not move: 409 `Unit cannot change once stock has been counted`, when any variant of
  the product has a row in `stock_movement`. Nothing is written and no audit entry is recorded.
- It holds after tracking has stopped: the history keeps the old figures. Starting tracking
  always writes an `opening` movement per variant, so "has a movement" is "was ever tracked".
- The read is one static finder beside the entity, `StockMovement.ofProduct(tenantId,
  productId)` (an `exists` over the product's variants, on the index `(tenant_id, variant_id,
  id)`), used as `onALine` uses `OrderLine.count`. `Catalog` gains no injected service.
- **No new lock.** The save already holds the product for writing when it reads. A movement is
  written by start (the product for writing), by adjust and count (the product shared), or by a
  delivery, and a delivered order has a line, which `onALine` refuses first. So no movement can
  appear between the check and the commit.
- A unit change is the only way a base unit moves: `SellingUnits.moveBase` is called from
  `updateProduct` alone, an import only creates products, and `Variants` reads the unit.
- The web needs no new text: `product-form.ts` already reads any 409 on a save that changes
  `unitId` as "This product is in use; its unit cannot change." The fake API refuses the same.
- The PI10 release does not know movements and does not refuse (Version skew).

### Schema: `V21__stock_on_hand.sql` (PR A)

Expand-only (outline 1.3). In this order, and the header says why:

1. `product.stock_tracked BOOLEAN NOT NULL DEFAULT FALSE`.
2. `stock_level(id, tenant_id, variant_id, on_hand NUMERIC(14,3) NOT NULL DEFAULT 0,
   reorder_point NUMERIC(10,3) NULL)`: `UNIQUE (tenant_id, id)`, `UNIQUE (variant_id)`, composite
   key to `product_variant`, `CHECK (reorder_point >= 0)`. No check on `on_hand`.
3. Trigger `product_variant_stock_level` (`AFTER INSERT ON product_variant`): inserts the level,
   `ON CONFLICT (variant_id) DO NOTHING`.
4. **Then** the backfill: one level for every existing variant, `ON CONFLICT DO NOTHING`.
   `CREATE TRIGGER` takes a lock that waits for every open insert on `product_variant` and holds
   new ones off until the migration commits, so the backfill's own snapshot sees every variant
   the previous release's pod committed before it, and the trigger covers every one after. The
   other order loses a variant committed between the two.
5. `stock_movement(id, tenant_id, variant_id, change NUMERIC(14,3), on_hand_after NUMERIC(14,3),
   reason VARCHAR(12), note VARCHAR(200) NOT NULL DEFAULT '', order_id NULL, actor_user_id, at,
   idempotency_key UUID NULL)`: composite keys to `product_variant` and to `sales_order`;
   `actor_user_id` to `app_user`; `CHECK` reason in the nine; `CHECK ((reason = 'delivered') =
   (order_id IS NOT NULL))`; `CHECK (change <> 0 OR reason IN ('opening','count'))`; unique
   `(order_id, variant_id) WHERE reason = 'delivered'`; unique `(tenant_id, idempotency_key)`;
   index `(tenant_id, variant_id, id)`; triggers refusing `UPDATE`, `DELETE` and `TRUNCATE`, as on
   `audit_entry`.

The application never inserts a level. Header comment and `api/README.md`: what the previous
release does (below).

**Widths.** Inputs keep the typed bound `MAX`. `on_hand`, `change` and `on_hand_after` are
`NUMERIC(14,3)` (to 99 999 999 999.999) because valid input reaches past `NUMERIC(10,3)`: one
delivery can lower a variant by 5 selling units x 9 999.999 x 1000, and a count of `MAX` over a
negative on hand has a change above `MAX`. The width is set now because outline 1.3 forbids
retyping a mapped column later. Residual, accepted: about two thousand maximal deliveries of one
variant with no count between them would pass the column; a count resets it.

### `persistence`

| Class | Job | PR |
|---|---|---|
| `StockLevel`, `StockMovement` | entities; `StockMovement.ofProduct` (above) | A |
| `StockLevels` | the lock (`held(tenant, variantIds)`: rows by ascending id, `PESSIMISTIC_WRITE`, never loaded unlocked first); `committed(tenant, variantIds)` (one grouped query: `order_line` of placed and confirmed orders, joined line → selling unit → variant, summing `base_quantity`); `move(...)`, the **only** writer of `on_hand` and of a movement; `delivered(order, caller, at)` | A |
| `Stock` | the business's actions, one method each: `start`, `stop`, `adjust`, `count`, `reorderPoint` | A |
| `StockLists` | reads: the list, a product's stock, a variant's movements and open orders. A movement's role is worked out as `AuditLists` does (the business's owner, else staff) | A |
| `StockGate` | `hold(...)` and `check(...)` for placement and acceptance, both on a list of `StockGate.Wanted(index, variantId, name, unitName, baseUnitName, contains, fractional, baseQuantity)`; words the refusal from `StockRules.shortage`, as `OrderMinimums` words its own | B |

- `OrderActions.deliver` gains the injected `StockLevels`: after the order lock it holds the stock
  rows of every variant on the order, then reads the clock, then `delivered(...)` writes one
  movement per variant whose product is tracked now, with `StockRules.delivered`. Never refused:
  it does not go through `adjusted`.
- `Orders.place` (B) gains the injected `StockGate`: `hold` after `pricing.price` and before the
  clock read (the README rule: the clock is read after the last row lock); `check` after
  `minimums.check`, so a stock figure is shown only to an order that would otherwise be taken.
  Each `Wanted` is built from the `Pricing.PricedLine` as it is now, `(index, product,
  sellingUnit, baseUnitName, quantity, price, total)`, with no new query: `index`;
  `sellingUnit.variantId()`; the name `VariantRules.named(product.name,
  sellingUnit.variantLabel())`, which is what `Pricing` itself calls the line; `sellingUnit.unit()`,
  `contains()` and `fractional()`; `baseUnitName()`; `baseQuantity()`. Whether the product is
  tracked is `product.stockTracked`, read under the shared lock `Pricing` took.
- `Quotes.accept` (B): `hold` after the quote lock and the replay return, before the clock read;
  `check` before the order is written. Each `Wanted` is built from the `QuoteLine`, the offer
  as captured (ADR 0012), not from today's catalog: the index by id order; the name from
  `productName` and `variantLabel`; `unitName`, `baseUnitName`, `contains` and `fractional`; the
  base quantity as `quantity` x `contains`, the formula of the line's generated column and of
  `PricedLine.baseQuantity()` (`QuoteLine` does not map `base_quantity` and stays as it is). The
  line has no variant id, so `hold` makes one read, the `variant_id` of each line's
  `selling_unit_id`, before it locks; a selling unit never moves to another variant. Creating a
  quote is not gated.
- `Catalog` gains the one refusal above. `Variants`, `Orders`, `Quotes`, `Owners` gain no stock
  logic. `Results.Product` gains `stockTracked`; `AuditChanges.product` and `created` do not
  read it, because tracking has its own actions.
- Split instead of grown: stock is four small services, not methods on `Catalog` or `Orders`.

**A variant added to a tracked product starts at 0** (outline 2.3). Its level comes from the
trigger; PI10's `Variants` is not touched. From PR B it is on the reseller's price list and every
order for it is refused as out of stock until it is received or counted. A restored variant keeps
the level it had. The Variants form says so (Web).

### `api`

`OwnerStockResource` (new area), `StockViews`, records in `Inputs`, `Views`, `Results`,
`Requests`; cursors `["s", productId, variantId]` and `["m", id]` in `Cursors`.

| Operation | Level | Answers |
|---|---|---|
| `GET /stock?limit=&after=&low=` | MEMBER | a page of `StockRowView` for variants of tracked products, by product id then variant id; `low=true` only the flagged; any other `low` is 422 |
| `GET /products/{id}/stock` | MEMBER | `ProductStockView {productId, productName, tracked, unitName, fractional, variants: [StockRowView]}`, tracked or not (the dialogs read it) |
| `GET /stock/{variantId}/movements?limit=&after=` | MEMBER | a page of `StockMovementView {id, at, reason, change, onHandAfter, note, orderId, orderNumber, actorName, actorRole}`, newest first |
| `GET /stock/{variantId}/open-orders` | MEMBER | `{count, items}`: the placed and confirmed orders holding the variant, by delivery date then number, at most 50, each `{orderId, number, resellerName, deliveryDate, status, baseQuantity}` |
| `POST /stock/{variantId}/adjustments` | MEMBER | 201 `StockChangeView {level, movement}`; 200 on a replayed key |
| `POST /stock/{variantId}/counts` | MEMBER | 201 `StockChangeView`; 200 replay; 409 when stale |
| `POST /products/{id}/stock-tracking/start` | OWNER | `ProductStockView` |
| `POST /products/{id}/stock-tracking/stop` | OWNER | `ProductStockView` |
| `PUT /stock/{variantId}/reorder-point` | OWNER | `StockRowView` |

`StockRowView {id, productId, productName, variantLabel, unitName, active, onHand, committed,
available, reorderPoint, low}`. `id` is the variant's id: the dashboard's `useRows` and `loadRows`
key and de-duplicate rows by `id`, and paths call it `variantId`. `ProductView` gains
`stockTracked`.

Inputs and refusals (every 422 is keyed; none repeats a value):

| Body | Field | Rule |
|---|---|---|
| adjust | `reason` | one of the six by-hand reasons |
| | `quantity` | `StockRules.quantity`, above 0; `StockRules.adjusted`: a removal may not take on hand below 0 ("Only N on hand: count the stock instead", or "Nothing on hand: ..." at 0 or below), an addition may not take it above `MAX` |
| | `note` | optional, at most 200, `@Storable`, trimmed |
| | `idempotencyKey` | a UUID, required |
| count | `counted` | `StockRules.quantity`, 0 allowed |
| | `expectedOnHand` | a number, at most three decimals, within the column's bound, required; differs from on hand under the lock: 409 "Stock on hand is now N" |
| | `note`, `idempotencyKey` | as above |
| start | `counts` | 1 to 20; exactly the product's variants, retired ones included, each once (`counts`: "Count every variant of this product") |
| | `counts[i].variantId` | not a variant of this product, whoever's it is: "This is not a variant of this product" |
| | `counts[i].counted` | as `counted` |
| | `counts[i].expectedCommitted` | the promised figure the dialog showed: a number, 0 or above, at most three decimals, within the column's bound, required. Differs from committed under the lock, for any variant: 409 "Orders changed while you were counting" and nothing is written |
| reorder | `reorderPoint` | null clears; else `StockRules.quantity`, 0 allowed |

Order of the checks in adjust and count: tenant and ids (404), the body's shape (422), then under
the lock the **key** (below), then "not tracked", then the stale figure or the below-zero rule.

The key. A key that already wrote a movement on this variant by this action, with the same
reason, quantity (adjust) or counted total (count), and note, answers 200 with that movement and
writes nothing, even if tracking has stopped or on hand has moved since. The same key with any of
those different, on another variant, or on the other action, is 409 "Idempotency key already
used" with no movement data. So a corrected figure sent under a spent key is never reported as
saved.

Other conflicts: start on a tracked product "Stock is already tracked"; stop on an untracked one,
and adjust, count or reorder point on an untracked product, "Stock is not tracked for this
product". A count equal to on hand writes a `count` movement of 0.

Why `expectedCommitted`: the opening count includes goods set aside for open orders. If one of
those orders is delivered while the dialog is open, the product is still untracked, no movement
is written, and a blind save would store goods that have left. Start holds the stock rows that
delivery and acceptance need, so the comparison is final for them; a cancel in between changes
committed but moves no goods, and costs only a second save.

### The refusal (B)

422 with `errors` keyed `lines[i].quantity` (`i` the line as submitted; on acceptance the quote's
line by id order), one entry for every line of a short variant. "Tocino 250 g" is PI10's line
name. `StockRules.shortage` picks one of four, in this order:

| When | Text, on each line of the variant |
|---|---|
| available is 0 or below | `Tocino 250 g is out of stock` |
| several lines name the variant | `These lines need 31 Pack of Tocino 250 g; only 30 left` (base unit, both figures) |
| one line; what is left in its unit, rounded down (three decimals when the unit is fractional), is above 0 | `Only 1 Case of Tocino 250 g left` |
| one line; the unit is bigger than what is left | `Only 23 Pack of Tocino 250 g left: not enough for one Case` (base unit) |

The base-unit figure tells a reseller nothing an order in the base unit would not.

"Pack" in the second and fourth rows is `Wanted.baseUnitName`; "Case" is `unitName`; "Tocino
250 g" is `name`. On an acceptance all three are the quote's captured words, so a refusal reads
as the quote does even if the product was renamed since.

### Locks (ADR 0013, 0015, proposed 0023)

`stock_level` is added target 4 in `api/README.md`, after `staff_invitation`.

| Workflow | Locks, in order | PR |
|---|---|---|
| Deliver | order, stock rows of every variant on the order | A |
| Adjust, count, reorder point | the variant's product (shared), its stock row | A |
| Tracking on, off | the product (writing), stock rows of its variants | A |
| Place | reseller, business, products (shared), stock rows of the tracked variants | B |
| Accept | reseller, business, quote, stock rows of every variant on the quote | B |
| Save a product (the unit check) | unchanged: the product (writing); no stock row | A |
| Confirm, cancel, mark paid | unchanged; no stock row | |

Stock rows are always last and ascending. After `held`, on hand, `stock_tracked` and committed are
read in a separate statement. Deliver and accept hold no product lock, so they hold every variant's
row and read `stock_tracked` after; the tracking switch holds the same rows.

### OpenAPI

PR A: the nine operations, their views and inputs, `ProductView.stockTracked`, three audit action
names and the field `reorder_point` in the audit enumerations, the 409 in the description of
`PUT /products/{id}`. PR B: descriptions only (the 422 on
placement and acceptance).

### Pinned tables and counts this item changes (all in PR A; PR B none)

- `AccessTable` (now 5 `SIGNED_IN`, 25 `MEMBER`, 37 `OWNER`): six more `MEMBER` and three more
  `OWNER`, so 31 and 40; `validBody` for the five mutations; `validQuery` unchanged.
  `OwnerAuthApiTest.NAMED`: nine.
- `ResourceStructureTest`: `beforePi5()` gains a `removeIf` for the nine (`stock(/.*)?`,
  `products/\{id}/stock(-tracking)?(/.*)?`) after PI10's, so its 41 (3, 25, 13) holds; `AREAS`
  gains `products/{id}/stock-tracking` and `products/{id}/stock`, both listed before `products`,
  and `stock`, all `OwnerStockResource`; a test of its own pins the nine operations of
  `OwnerStockResource`, as each earlier area has. The contract walk: nine operations.
- `StaffAccessApiTest`: three more owner-only requests in its walk and a request for each member
  operation. `World` already has the world's own variant (PI10) and `urlIn` already replaces
  `{variantId}` with it, so `/api/stock/{variantId}` reaches it with no change; `everythingOf`
  also reads `stock_level` and `stock_movement`.
- `AuditTable` and `AuditCoverageTest`: five mutations; three recorded with new actions
  `STOCK_TRACKING_STARTED`, `STOCK_TRACKING_STOPPED` (`Area.CATALOG`, `Kind.PRODUCT`, target
  `Target.product`) and `REORDER_POINT_CHANGED` (`Area.CATALOG`, `Kind.VARIANT`, target PI10's
  `Target.variant(productId, variantId)`, stored in `audit_entry.variant_id`; field
  `Audit.Field.REORDER_POINT` with the point before and after); two not recorded, with a new
  reason `STOCK_MOVEMENT` ("the movement names its user") beside `ORDER_HISTORY` and
  `DELIVERY_REPORT`. `Audit.Action` goes from 31 to 34 and `Audit.Field` from 18 to 19; the
  database checks both for form only, so the migration adds nothing for them. The hand-listed
  enumerations of actions and fields in `Views.AuditEntry` and `Views.AuditChange`, and `FIELDS`
  and the sentences in `web/lib/dashboard/audit.ts`, gain them. `PUT products/{id}` keeps its
  row: a refused unit change records nothing.
- `NulCharacterApiTest`: the note of an adjustment and of a count.
- `web/e2e/fake-api.mjs` `OWNER_ONLY`: the three owner operations.
- `web/lib/dashboard/structure.test.ts`: a guard that `proxy.ts` has `/stock` in `DASHBOARD` and
  `/stock/:path*` in the matcher, as it has for Staff, Audit log and Reports. The folder and page
  floors (8 and 12) are floors, already below the real counts, and do not move; `PAGE_LINE_LIMIT`
  (340) does not move.
- `web/lib/dashboard/roles.test.ts`: the exact link lists for owner and staff do **not** change.
  `web/e2e/demo.spec.ts` "the app bar keeps the business name whole beside every owner link, from
  900 px up" is not edited and stays green in both fonts.
- `api/README.md`: "25 operations are `MEMBER`" becomes 31 and "37 are `OWNER` only" 40, "31
  kinds of change" becomes 34, lock target 4.

### Hooks into the items built before this one

All confirmed in the code of `pi10-variants-b`.

- PI9: `order_line.base_quantity` and `quote_line.base_quantity` (V19, generated as `quantity *
  contains`; `OrderLine` maps it, `QuoteLine` does not; `discrepancy_line` has none and this
  item reads none); `selling_unit(variant_id, contains)`; `unit.fractional`;
  `Pricing.PricedLine(index, product, sellingUnit, baseUnitName, quantity, price, total)` with
  `baseQuantity()`, where `sellingUnit` is `Results.SellingUnit(id, variantId, variantLabel,
  unitId, unit, fractional, contains, price, active)`: there is no `unitName` or `fractional`
  on the line itself. `base_unit_name` on `order_line` and `quote_line`. `Catalog.checkUnitChange`
  and its two texts. `MigrationScratch` (`MigrationScratch.before(source, "stock_on_hand")`), the
  scratch-schema helper of `UnitMigrationTest` and `VariantMigrationTest`. PI9's bounds
  (quantity to 9 999.999, `SellingUnitRules.MAX_CONTAINS` 1000, `MAX_PER_VARIANT` 5) are what
  the column widths above are sized for.
- PI10: `product_variant.label` and `active`; `variant_label` on `order_line` and `quote_line`;
  `selling_unit_id`, `unit_name`, `fractional` and `base_unit_name` `NOT NULL` on both (V20), so
  committed misses no line; `VariantRules.MAX_PER_PRODUCT` 20 and `VariantRules.named`;
  `Kind.VARIANT`, `Target.variant` and `audit_entry.variant_id`; `Variants.add`, the one place a
  variant's row is made, and `POST /products/{id}/variants`; `variant-form.ts` and
  `_components/product-variants.tsx`; `CatalogFixtures` and `SizeShop` for test rows (V20
  dropped the triggers that completed a previous release's rows, so a test writes every parent).
- PI8 B: an imported product is untracked; no change to the import. An import never changes an
  existing product, so it cannot change a unit.
- PI6: `AuditLog.record` and `recordIfChanged` in the change's transaction, `AuditTable`;
  `auditActor` and the sentences in `web/lib/dashboard/audit.ts`.

### Web

Logic in `web/lib/dashboard/stock.ts` with tests; pages and dialogs only wire and render.

- **No navigation link.** The app bar holds eleven owner links and is pinned at 900, 1100 and
  1280 px in both fonts; the tenth already broke it once, and PI9 keeps Units off it for the same
  reason. Stock is reached from the Products page: a "Stock" link in its header for every member.
  The header's actions (Import, Units, Add product) are inside `owner &&` today, so the link
  goes outside that test, before them. `roles.ts` does not change. `proxy.ts` gains `/stock` in
  `DASHBOARD` and `/stock/:path*` in the matcher.
- `app/(dashboard)/stock/page.tsx`: the list through `useRows` (rows keyed by `id`), a "Low stock
  only" switch, Load more; per row Received or removed, Count, and for the owner Reorder point.
- `app/(dashboard)/stock/[variantId]/page.tsx`: level, history and the open orders.
- `_components`: `stock-adjust-dialog`, `stock-count-dialog`, `stock-tracking-dialog` (on
  Products, owner only: a count per variant, with "N promised, so M available" before saving),
  `reorder-point-dialog`.
- `stock.ts`: the row's sentence ("12 on hand, 5 promised, 7 available", "short by 4"); reason
  labels and direction; the four forms (the API's bounds, bodies built there; the opening body
  carries each variant's `expectedCommitted` as loaded); a 404 from `GET /stock` read as an older
  server.
- **Who did it.** A history line's actor is `auditActor(movement)`: always the role, direction
  controls stripped, "Owner" or "Staff" for no name. Not the bare name `orderHistory` shows.
- **Keys.** A dialog makes one idempotency key and sends it on every press until the save is
  settled: by a success that holds the new level, or by a 409 once the dialog shows the figures
  now. The next press then takes a new key. A lost answer, a 2xx whose body was cut off and any
  other status, a 422, a 5xx or a 429 from the edge, leave the key as it is, because an
  earlier press may have been saved. The same save sent again is then a 200; an edited one is a
  409, never "saved" (decision 23).
- **A 409.** The web never parses a figure out of a Problem's sentence. After a 409 on adjust,
  count or start, it re-reads `GET /products/{id}/stock`. If the product is no longer tracked
  (adjust, count) or already tracked (start), the dialog closes with that message. Otherwise it
  stays open with the typed values, shows the figures now ("On hand is now 10. It changed since
  you opened this, or an earlier save went through: check before saving again"; for start, the
  promised figures now), and the next save sends the re-read `expectedOnHand` or
  `expectedCommitted`.
- **What reloads.** After adjust, count or reorder point on the Stock list: the list from its
  first page (a row can leave "Low stock only"). After an adjustment or count made on the history
  page: its level, movements and open orders. After tracking starts or stops: the Products row.
  The Stock list and the history page poll every 30 s through `pollMs`, as Orders does, because
  a colleague's delivery changes them. An open dialog is not refreshed; the 409 covers it.
- **Variants form** (PI10's `product-variants.tsx`, text from `stock.ts`): for a tracked product,
  "Add a variant" says "This product is tracked: count the new variant on Stock". PR B appends
  "before resellers can order it".
- PR B, order page: a stock message goes where a minimum's goes in `render.ts`: in the error
  block above the form, linking to its row, with the row marked and the typed quantities kept. No
  new layout. Accepting a quote that is 422 with `errors` shows the quote with the short lines,
  not "This quote can no longer be accepted"; all through the `html` template. The tracking
  dialog gains the sentence that orders above what is available are refused.
- `e2e/fake-api.mjs` gains the stock operations; `e2e-real/stock.spec.ts`.

### Version skew and rollback

| Running | On | What happens |
|---|---|---|
| PI10 API (rollback, or an old pod) | this schema | Starts and works. Ignores both tables and the column; a variant it adds, during the migration or after, gets its level from the trigger. It neither refuses nor lowers: committed heals by itself, on hand does not, so count each tracked variant after rolling forward. It also does not refuse a unit change of a counted product: while it runs, do not change the unit of a product that was ever tracked; one changed anyway keeps its old figures under the new unit's name, and the remedy is to change the unit back before rolling forward. Deploy note in `deploy/README.md`, beside PI9's and PI10's rollback steps, and a pointer in `api/README.md` |
| A API | A schema, B not yet out | Stock is counted and shown; no refusal |
| New dashboard | PI10 API | `GET /stock` is 404: the Stock screen says it is not available yet; Products shows no tracking control and the Variants form no sentence when `stockTracked` is absent |
| Old dashboard | new API | Unaffected; delivering lowers stock unseen; a variant added to a tracked product gets no warning |
| Old order page | B API | The 422 is keyed `lines[i].quantity` as a minimum's is, and shows in the error block linked to its row; a refused acceptance shows the old notice |

Keep `V21__stock_on_hand.sql` unchanged on `main` after a rollback.

### Where this departs from the outline, and why

- No `correction` reason (outline 2.3): a count is the correction, and then no request carries a
  sign.
- A `stock_level` row for every variant, by trigger, not only for tracked ones: the previous
  release adds variants, and a missing lock target would need insert races handled in four places.
- `on_hand`, `change` and `on_hand_after` are `NUMERIC(14,3)`, not the `NUMERIC(10,3)` of outline
  1.1: see "Widths".
- Acceptance and delivery lock the rows of every variant on their lines, not only tracked ones
  (outline 2.7): they hold no product lock under which to read `stock_tracked` first.
- A removal by hand below zero is refused; only delivery may go below.
- Tracking on and off are two operations, not one flag. Turning on carries the promised figure
  it saw.
- The refusal gives one base-unit figure when lines share a variant or the unit is bigger than
  what is left (outline 2.3 says the line's own unit): the line's own unit has no true text then.

- A counted product's unit is frozen (not in the outline; ADR 0023 Decision 1): converting the
  figures would need a factor between two unrelated units, which nothing holds.

### What 12 to 15 will need (not built)

12: `stock_lot` under `stock_level`, `lot_id` on a movement, first-expiry chosen inside
`StockLevels.delivered`. 13: an ingredient is a tracked variant with no active selling unit;
reasons `produced`, `used`. 14: receiving is a `received` movement naming a purchase line. 15:
`branch_id` on both tables, the level's key `(variant_id, branch_id)`, committed filtered by the
order's branch; the lock target keeps its place.

### Docs

PR A: `api/README.md` (Stock section, lock target 4, counts, the unit refusal beside PI9's two);
`deploy/README.md` (the rollback note); `web/e2e-real/README.md`;
`docs/gap-analysis-vs-itemcount.md` lines 47, 151 and 229 (as built: committed at placement,
lowered at delivery, per variant; not "decrement on confirm"); `docs/agent-playbook.md`: "no
stock" leaves "Known-honest gaps" (line 120, where "no audit trail", "no pagination" and "no
variants" are stale too and go with it), row W7 (line 148) and its section (line 390) "as
built", a `PI11` row after `PI10`, the decision register, and a row for the legacy-column
cleanup, which no earlier item added. PR B: the
README's refusal paragraph and order of the gates, the lock note for place and accept, and the
README's sentences on quotes that say what acceptance does and does not check, which gain the
stock gate.

## 4. Test list

"Stub" is the smallest signature that throws `UnsupportedOperationException`. A guard passes when
written; its commit body says so and shows the mutation that makes it fail. API tests pin
`TestClock`. A shop has Tocino (variants 250 g and 500 g; selling units Pack and Case = 24 Pack),
Longganisa by the kg (fractional), and Puto (untracked). A refusal test also shows the rightful
call succeeding. Rows come from `CatalogFixtures` and `SizeShop`, which write every parent.

### PR A

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| R1 | Reasons: wire names, direction, by hand or system; `byHand` refuses `delivered`, `opening`, `count`, `correction`, empty | `domain/StockRulesTest` (new) | stub |
| R2 | `available`; `low` at the point, above it, with no point, on a retired variant, an inactive product, an untracked product | same | stub |
| R3 | `shortage`, one case per row of the refusal table: available 0 and -3 are out of stock; 30 with 2 Case is 1 Case; 23 with 1 Case is 23 Pack, not enough for one Case; 30 with 1 Case and 7 Pack needs 31 of 30; 2.5 kg with 2.501 kg is 2.5 kg | same | stub |
| R4 | `quantity`: 0, negative, a fourth decimal, above `MAX`, a fraction of a whole unit. `adjusted`: an addition above `MAX` and a removal below 0 are refused; an addition to a negative on hand is not. `delivered` refuses nothing and may go below 0 | same | stub |
| M0 | A scratch schema migrated to V20 (`MigrationScratch.before(source, "stock_on_hand")`), holding two products and three variants written as PI10 writes them, migrates, and every variant has exactly one level at 0 | `api/StockMigrationTest` (new) | no migration. In its cycle, show that deleting the backfill fails M0 while M1 still passes |
| M1 | The column defaults to false; a product and a variant inserted as the previous release does get a level at 0; a second level for a variant and a negative reorder point are refused; `on_hand` and `change` hold 10 008 999 and -10 008 999 | `api/StockSchemaTest` (new) | no table |
| M2 | A movement refuses `UPDATE`, `DELETE` and `TRUNCATE` | same | no table |
| M3 | Refused: a second `delivered` movement for an order and variant; one key twice in a tenant; `delivered` with no order and another reason with one; an unknown reason; a change of 0 for `received`; another tenant's variant or order | same | no table |
| M4 | The mapped schema validates with the two entities | `api/SchemaValidationTest` | guard: the entities arrive with the migration, so it passes. Mutation: map `StockLevel.onHand` to a column the migration does not create |
| X1 | `OwnerStockResource` is `@Authenticated` and declares exactly its operations at their levels; `AccessTable` (ending at 31 `MEMBER`, 40 `OWNER`), `AREAS`, `beforePi5()` (41), `OwnerAuthApiTest.NAMED` hold them (grows cycle by cycle) | `api/ResourceStructureTest`, `AccessTable`, `OwnerAuthApiTest` | class missing |
| X2 | Only `StockLevels` constructs a `StockMovement` or assigns `onHand`; nothing updates or deletes a movement | `StockStructureTest` (new) | guard; mutation: `Stock` assigns `onHand` |
| S0 | `GET /products/{id}/stock` for a new product: untracked, each variant 0 on hand; committed is the base quantity of its placed and confirmed orders (a Case counts 24), not of cancelled or delivered ones; `ProductView.stockTracked` is false | `api/StockListApiTest` (new) | 404 |
| U1 | Start with a count per variant and the promised figures shown: tracked; on hand is the count; one `opening` movement each naming the caller; available is count less committed; a count below committed is saved and available is negative; the audit log has `stock_tracking_started` | `api/StockTrackingApiTest` (new), `api/AuditStockApiTest` (new) | 404 |
| U2 | Start again is 409 and writes nothing; stop keeps levels and history and is recorded; stop again is 409; start after stop takes a new count and the movement's change is the difference | same | 404 |
| U3 | Each row of the start table is a 422 on its key and saves nothing, `expectedCommitted` missing, negative and with a fourth decimal included | `api/StockTrackingApiTest` | 404 |
| U4 | The dialog read 20 promised; that order is delivered; start with `expectedCommitted` 20 is 409 "Orders changed while you were counting", the product stays untracked and no movement is written; with 0 it is 200. The same after a cancel | same | 200 with the stale figure |
| N1 | A new product with no line and no bigger selling unit, tracked and counted at 12: `PUT /products/{id}` naming another unit is 409 "Unit cannot change once stock has been counted"; the product, its base selling unit, its level and the audit log are unchanged. Longganisa counted at 2.5 kg is refused a whole unit the same way. Still 409 after tracking is stopped. The same save keeping the unit is 200, and a product never tracked changes its unit with 200 | `api/StockUnitChangeApiTest` (new) | 200 |
| N2 | A counted product with an order line is still refused "Unit cannot change after ordering", and one with a bigger selling unit "Base unit cannot change while the product has bigger selling units"; `ProductUnitApiTest` is not edited | same | guard once N1 is green; mutation: the stock check moved first |
| K8 | A holder holds the product for writing and has written its `opening` movements (tracking being started); a save naming another unit waits on the product, then is 409; after a rollback it is 200 | `api/StockConcurrencyTest` | guard once N1 is green: the save's own lock does it. Mutation: the movement read before `Product.inTenant(..., PESSIMISTIC_WRITE)`, the save is 200 after the commit |
| S1 | `GET /stock` lists only tracked products' variants in order, each with its `id`; two variants of one product on either side of a page boundary come once each with `limit` and `after`; a bad `limit`, `after` or `low` is 422 on its name | `api/StockListApiTest` | 404 |
| V1 | A variant added to a tracked product through PI10's operation is on `GET /stock` at 0 on hand, and `received` 5 makes it 5; a variant restored on a tracked product keeps its level | `api/StockVariantApiTest` (new) | guard once S1 and A1 exist; mutation: drop the trigger in a scratch schema, the row is missing |
| A1 | `received` 10 adds 10 and answers 201 with the level and the movement; called by staff, the movement names the staff member with role `staff` | `api/StockAdjustApiTest` (new) | 404 |
| A2 | `returned` adds; `damaged`, `spoiled`, `lost`, `own_use` remove | same | 404 |
| A3 | Each row of the adjust table is a 422 on its key, writes nothing and does not repeat the note; a NUL in the note is 422 | same, `api/NulCharacterApiTest` | 404 |
| A4 | The same key and body again is 200 with the same movement and on hand unchanged, also after tracking was stopped and when the removal would now go below 0. The same key with another quantity, another reason or another note is 409 "Idempotency key already used", writes nothing and carries no movement data; so is the key on another variant or on a count | `api/StockAdjustApiTest` | 201 twice |
| A5 | An untracked product is 409; `actorUserId`, `at`, `onHandAfter`, `change`, `tenantId` in the body change nothing | same | 404 |
| A6 | A note of `<img src=x onerror=alert(1)>` is stored and answered as that text | same | 404 |
| C1 | A count with the on hand shown writes a `count` movement of the difference; an equal count writes one of 0 | `api/StockCountApiTest` (new) | 404 |
| C2 | A stale `expectedOnHand` is 409 "Stock on hand is now N" and writes nothing | same | 404 |
| C3 | A count below committed is saved; available is negative; `open-orders` lists the holding orders by delivery date then number with their base quantities and `count`, without cancelled or delivered ones, at most 50 | same, `api/StockListApiTest` | 404 |
| C4 | Each row of the count table is a 422 on its key. A replayed key and body is 200, also when on hand has moved since (the replay wins over the stale check). The same key with another counted total or note is 409 "Idempotency key already used". With on hand at -5, a count of 9 999 999.999 is 201 with a change of 10 000 004.999 | `api/StockCountApiTest` | 404 |
| P1 | A reorder point is set, changed and cleared; each change is in the audit log on the variant with the point before and after; an unchanged save records nothing; an untracked product is 409 | `api/StockReorderApiTest` (new), `api/AuditStockApiTest` | 404 |
| P2 | A negative point, a fourth decimal, above the bound, a fraction of a whole unit: 422 on `reorderPoint` | `api/StockReorderApiTest` | 404 |
| S2 | `low` is true at the point and false above it, with no point, on a retired variant and on an inactive product; `low=true` lists only the flagged | `api/StockListApiTest` | `low` missing |
| L1 | Delivering an order of 1 Case and 3 Pack of a tracked variant, and Puto: one `delivered` movement of -27 naming the order and the caller, none for Puto; committed falls by 27 and available is unchanged | `api/StockDeliveryApiTest` (new) | on hand unchanged |
| L2 | Delivering more than is on hand is 200 and on hand is negative. An order placed before tracking started, of 9 999 of a 1000-unit and 9 999 of the base unit of one variant, is delivered with 200 and one movement of -10 008 999 | same | on hand unchanged |
| L3 | Confirm, cancel by the owner, cancel by the reseller and mark paid write no movement; a cancel lowers committed; a refused deliver (order still placed) writes none | same | guard; mutation: a movement written on cancel |
| L4 | An order placed before tracking started and delivered after lowers on hand; one delivered while tracking is stopped writes nothing | same | on hand unchanged |
| S3 | Movements come newest first with actor name and role and, for `delivered`, the order number; pages; never another variant's; a bad `limit`, a malformed `after`, and an `after` that is a cursor of `GET /stock` are each 422 on their name | `api/StockListApiTest` | 404 |
| Z1 | Staff: 403 on the three owner operations, also with another tenant's ids and unknown ids; 200 or 201 on the six member ones, on the world's own variant; the staff walk leaves `stock_level` and `stock_movement` unchanged | `api/StaffAccessApiTest`, `api/StaffWorkApiTest` | 404 |
| Z2 | A removed staff member is 404 on all nine | `api/StaffRemovalApiTest` | guard once each path exists; mutation: `@Requires` dropped from one operation |
| I1 | B's owner and B's staff on each of the nine with A's product or variant id: 404 (403 for B's staff on the owner three); A's stock and history are unchanged; A's variant in B's `counts` is the same 422 as an unknown id; B's orders are not in A's committed | `api/StockIsolationTest` (new) | 404 for the wrong reason until each path exists: write with its operation |
| K1 | Two delivers of one order: one 200, one 409, one movement | `api/StockConcurrencyTest` (new; `BlockedRequest`) | two movements or no movement |
| K2 | A holder holds the stock row and adds 5; a count sent with the old figure waits, then is 409; after a rollback it is 201 | same | 201 after the commit |
| K3 | A holder holds the stock row; a deliver waits holding its order; after the commit on hand shows both | same | lost update |
| K4 | Two adjustments with one key and body at once: one movement, 201 and 200. One key on two variants at once: one movement, and the other request is 409 | same | two movements or a 500; the second half is a guard (mutation: `Problems` without its unique violation branch) |
| K5 | A holder holds the product for writing (tracking being started); an adjustment waits, and after the commit is 201 | same | 409 |
| K6 | With the higher-id stock row held, a deliver whose order names that variant first holds the lower-id row and waits on the higher | same | waits holding none, or the higher first |
| K7 | A holder holds the product's stock rows and delivers an open order of it; a start sent with the promised figure from before waits on those rows, then is 409 | same | 200 |
| W1 | Row sentences, short by, the low mark | `web/lib/dashboard/stock.test.ts` (new) | function missing |
| W2 | The adjust form: each bound, the body it builds, the direction per reason. The key: the same on the next press while no answer has come, after a 422, 500, 502, 504 or 429, after a 2xx without the level, and after a 409 whose re-read fails; new after a 201 and a 409 that shows the figures now. A 409 where the re-read shows the product tracked keeps the dialog open with the figure now and never reads as saved; one where it is untracked closes with "no longer tracked" | same | missing |
| W3 | The count form sends `expectedOnHand` as loaded. After a 409 it re-reads the product's stock and the next body carries that figure; the text of the Problem is not parsed. The three 409s (stale, key already used, not tracked) give: figure now, figure now, closed. The key rule as W2 | same | missing |
| W4 | The opening form needs a count for every variant, shows promised and available, and sends each `expectedCommitted` as loaded; a 409 re-reads and shows the promised figures now; "already tracked" closes | same | missing |
| W5 | A 404 from `GET /stock` reads as an older server; a product with no `stockTracked` shows no control; staff get no owner action; `navFor` is unchanged for owner and staff | same, `roles.test.ts` | missing; the `navFor` half is a guard (mutation: a Stock item in `NAV`) |
| W6 | The three audit sentences and the `reorder_point` field label; `proxy.ts` guards `/stock` and `/stock/:path*` | `audit.test.ts`, `structure.test.ts` | missing |
| W8 | A history line: a staff actor named "Jason (owner)" followed by U+202E reads "Jason (owner) (staff)" with no direction control; a null name reads "Staff" or "Owner" by role; the owner reads "Name (owner)" | `stock.test.ts` | missing |
| W9 | The Variants form's sentence shows for a tracked product only, and not when `stockTracked` is absent | `stock.test.ts` | missing |
| W10 | `loadRows` over two pages of stock rows where two variants of one product straddle the boundary keeps both and repeats none | `paging.test.ts` | guard; mutation: key the row by `productId` |
| E1 | Fake API: the owner opens Stock from the Products header, tracks Tocino, receives 10, counts, sees history with "(owner)"; the list reloads after each save and a row leaves "Low stock only" when received above its point; Load more shows both variants of a product once; staff adjust and see no Reorder point; the Variants form shows its sentence; changing the unit of the tracked product shows "This product is in use; its unit cannot change." The app bar test passes unedited | `web/e2e/demo.spec.ts`, both fonts | no screen |
| E1p | `phone:` at 390 px, both fonts: the Stock list, the history page and each of the four dialogs fit, with ordinary data and with a product name of 80 and a label of 40 characters without a space; the Products header with Stock, Import, Units and Add product fits for the owner, and with Stock alone for staff | `web/e2e/demo.spec.ts` | no screen |
| E2 | Real stack: track, an order is delivered, on hand falls, a markup note shows as text; holds with the wider font | `web/e2e-real/stock.spec.ts` (new) | no screen |

### PR B

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| G1 | Available 10 Pack: an order of 11 is 422 on `lines[0].quantity` "Only 10 Pack of Tocino 250 g left"; an order of 10 is 201; the next of 1 is "Tocino 250 g is out of stock"; a refusal writes nothing and uses no order number | `api/StockPlacementApiTest` (new) | 201 |
| G2 | Available 30: 1 Case and 7 Pack is 422 with "These lines need 31 Pack of Tocino 250 g; only 30 left" on both lines; 1 Case and 6 Pack is 201. Available 30: 2 Case is "Only 1 Case of Tocino 250 g left". Available 23: 1 Case is "Only 23 Pack of Tocino 250 g left: not enough for one Case", and 23 Pack is 201 | same | 201 |
| G3 | On a refused order, a line that fits, a line of another variant and an untracked product have no entry; `GET /api/order/{token}` has the keys it had and no stock field | same | 201; the second half is a guard (mutation: `stockTracked` added to the catalog view) |
| G4 | Longganisa, 2.5 kg available: 2.501 is "Only 2.5 kg of Longganisa left" | same | 201 |
| G5 | A line error, then a closed window ("Ordering is closed", empty `errors`), then a minimum each win over stock, and none shows a stock figure | same | guard on the order of gates; mutation: `check` before `minimums.check` |
| G6 | After the reseller's cancel, and after the owner's, the refused order is 201; a delivered order no longer holds stock and available is unchanged by delivering | same | 201 before the cancel |
| G7 | `onHand`, `available`, `stockTracked`, `tenantId` in the body change nothing | same | 201 where 422 is due |
| G8 | With nothing available, a replayed key is 200 with the original order | same | guard; mutation: `check` before the replay return |
| G9 | Tracking started with a count below committed: the next order is "out of stock"; the open orders are untouched and can be confirmed and delivered | same | 201 |
| G10 | A variant added to a tracked product: an order for it is 422 "... is out of stock"; after `received` 5 an order of 5 is 201 | same | 201 |
| Q1 | A sent quote for 8 with 5 available: accepting is 422 on `lines[0].quantity` "Only 5 ..."; the quote is still sent, no order, no number used; after receiving 3, accepting is 201 and committed is 8 | `api/StockQuoteApiTest` (new) | 201 |
| Q2 | Creating and sending a quote above available succeed | same | guard; mutation: `StockGate` called from `Quotes.create` |
| Q3 | Accepting again after stock ran out is 200 with the order | same | guard; mutation: `check` before the replay return |
| H1 | Two resellers each order 7 of 10 at once: one 201, one 422 | `api/StockPlacementConcurrencyTest` (new) | two 201 |
| H2 | A holder holds the stock row and removes 5 of 10; a placement of 8 waits on that row holding its product locks, then is 422 "Only 5"; after a rollback it is 201 | same | 201 after the commit |
| H3 | The same for accepting a quote | same | 201 |
| H4 | A holder holds the product for writing, starting tracking with a count of 5; a placement of 8 waits on the product and is then 422 | same | guard: both locks exist by then; mutation: `Stock.start` takes no product lock, the placement is 201 |
| H5 | A holder holds the stock rows, starting tracking; an acceptance waits on them and is then checked | same | 201 |
| H6a | With the higher-id row held, one placement naming its variants in descending id waits on the holder while a probe finds the lower-id row locked | same | guard; mutation: `held` orders by line, the lower row is free |
| H6b | The same for one acceptance | same | guard; the same mutation |
| H6c | The pair: with the higher-id row held, that placement is sent and waits on the holder; then a deliver of an order naming both variants is sent and waits on the placement's backend, not on the holder; released, both finish (201, 200) and no deadlock is reported. A helper beside `whileHeldByAll` waits for the chain; `whileHeldByAll` itself cannot, it counts only what the holder blocks | same | guard; the same mutation deadlocks or leaves the second waiting on the holder |
| O1 | A stock message is in the order page's error block, links to its row, the row is marked and the typed quantities are kept | `web/lib/order-page/handlers.test.ts` | guard if a minimum's path already does it; mutation: the error loses its row |
| O2 | An acceptance that is 422 with `errors` shows the quote with each short line; a 409, or a 422 with none, shows the old notice | `web/lib/order-page/quotes.test.ts` | the old notice |
| O3 | A product name or label with markup in a stock message is escaped | same | guard, with the `raw` mutation shown |
| W7 | The tracking dialog says orders above what is available are refused; the Variants form's sentence ends "before resellers can order it" | `web/lib/dashboard/stock.test.ts` | text missing |
| E3 | Real stack: a reseller, JavaScript off at 390 px, is refused with what is left; the owner receives stock; the same order is placed; a quote the same way | `web/e2e-real/stock.spec.ts` | placed at once |

## 5. Commit sequence

Each step is `test:` → `feat:` → `refactor:` (or the `feat:` body says there is nothing to clean).
The full API suite runs after every green commit that touches `api/`.

PR A:

1. `docs: plan stock on hand` (this file, alone).
2. Rules: R1 to R4 → `StockRules`.
3. Schema: M0 to M3 red, M4 guard → the migration, `StockLevel`, `StockMovement`,
   `Product.stockTracked`.
4. Reading a product's stock: S0, X1, X2 → `StockLevels` (`held`, `committed`, `move`),
   `OwnerStockResource`, `StockLists.product`, `GET /products/{id}/stock`,
   `ProductView.stockTracked`, OpenAPI, README lock target 4.
5. Tracking on: U1, U3, its Z1, I1 cases → `Stock.start`, audit action.
6. The promised figure: U4, K7 → the comparison in `Stock.start`.
7. Tracking off: U2 and its cases → `Stock.stop`, audit action.
8. The counted unit: N1 → `StockMovement.ofProduct` and the third refusal in
   `Catalog.checkUnitChange`, the OpenAPI description; then N2 and K8 as guards.
9. The list: S1 → `StockLists.page`, cursor.
10. Adjust: A1 to A3, A5, A6, K5 and its cases → `Stock.adjust`.
11. The key: A4, K4 → the replay check in `Stock.adjust`.
12. Count: C1 to C4, K2 and its cases → `Stock.count`, `open-orders`.
13. Reorder point and low: P1, P2, S2 → `Stock.reorderPoint`, audit action and field, `low`.
14. Delivery: L1 to L4, K1, K3, K6 → `StockLevels.delivered` called from `OrderActions.deliver`.
15. History: S3 and its cases → `StockLists.movements`, cursor.
16. Access and variants: Z2, V1, the rest of Z1 and I1 → nothing new expected; guards say so.
17. Web logic: W1 to W6, W8 to W10 → `stock.ts`, `api.ts`, `api-types.ts`, sentences, `proxy.ts`.
18. Screens: E1, E1p → the two pages, four dialogs, the Products header link, the Variants
    sentence, the fake API (the stock operations and the unit refusal).
19. Real stack: E2. Then `docs:` READMEs, `deploy/README.md`, gap analysis, playbook.

PR B:

1. Gate at placement: G1 to G4, G7, G9, G10, H1, H2 → `StockGate` and `Wanted`, two calls in
   `Orders.place`.
2. Gate order and release: G5, G6, G8 → guards, or the fix they show.
3. Acceptance: Q1 to Q3, H3, H5 → two calls in `Quotes.accept`, `Wanted` from the quote's lines.
4. Lock order: H4, H6a, H6b, H6c → guards on real locks, each with its mutation; the chain
   helper in `BlockedRequest`; README lock note; OpenAPI descriptions.
5. Order page: O1 to O3 → the error block's entries and the quote handler.
6. Sentences: W7. Real stack: E3.
7. `docs:` README refusal paragraph and quote sentences, playbook.

## 6. Decisions

### Decided here by Claude under Jason's delegation of 2026-12-03; Jason can overturn

1. Stock is per variant, in the product's base unit; the switch is per product (PD6). A case and a
   pack share a shelf; two sizes do not.
2. `on_hand` is stored beside an append-only ledger; committed and available are worked out.
   Cancel then needs no write, and nothing can drift.
3. A `stock_level` row for every variant, written by a trigger created before the backfill. The
   previous release adds variants, also while the migration runs.
4. Delivery is never refused and may take on hand below zero; a removal by hand may not.
5. Turning tracking on takes a count of every variant and is never refused for open orders. It
   is refused, with nothing written, when the promised figure the dialog showed has changed:
   otherwise a delivery made meanwhile leaves goods on the books that have left.
6. Six by-hand reasons, each one direction; no `correction`. A count is the correction.
7. A count carries the on hand it saw and is refused when stale; a count below committed is saved.
8. Adjusting, counting and reading are for staff too; tracking and the reorder point are the
   owner's and are audited. Movements name their user and are not in the audit log.
9. A reseller sees stock only in a refusal, with one figure per short variant: in the line's own
   unit rounded down when one line is short and at least one of that unit is left, otherwise in
   the base unit. No figure and no sold-out mark on the price list. Stock is checked last, after
   the window and the minimum.
10. Low is available at or below the reorder point; a mark and a filter, no notice.
11. Delivery reports move no stock.
12. Lock order: `stock_level` is added target 4; ADR 0023 Decision 9.
13. Two pull requests, the business's side first.
14. Quote creation is not gated; acceptance is (PD6).
15. Stored stock figures are `NUMERIC(14,3)`; inputs stay bounded at 9 999 999.999. Valid orders
    and counts reach past ten digits, and a mapped column cannot be widened by retyping later.
16. A spent idempotency key with different content is 409, and the key is checked first. A
    corrected figure is then never reported as saved, and a retry is never applied twice.
17. A variant added to a tracked product starts at 0 and cannot be ordered until received or
    counted; the form that adds it says so. A restored variant keeps its level, so it gets no
    warning.
18. No navigation link: Stock is reached from Products. The app bar is full at eleven links and
    a new layout for it is not part of this item.
19. A movement's actor is shown with the role, by the audit log's own function, so a display name
    cannot pass for the owner.
20. The Stock list and history poll every 30 s, as Orders does; after a 409 the web re-reads
    rather than parsing a sentence.

21. A product's base unit cannot change once any of its variants has a stock movement, also
    after tracking has stopped: 409 "Unit cannot change once stock has been counted". The
    figures cannot be converted, and silently relabelling them is worse than refusing. Added at
    the refresh, from the review of this run's plans; ADR 0023 Decision 1 already says it.
22. A refusal at acceptance uses the quote's captured names and units, not today's catalog: the
    quote is the offer (ADR 0012), and the reseller reads the same words on it.
23. The key of a save outlives every answer that does not say whether it was saved. Changed after
    the first review of PR A: this plan ended it on any HTTP answer, so a 502 for an adjustment
    that was saved led to a second one, against T8 and ADR 0023 Decision 3. A status only the
    edge gives (429) keeps it too, for the same reason. So does a 422, since the second review:
    the API reads the body before the key, so a 422 can follow an earlier press that was saved.
    And so does a 2xx without the level, since the final review: `api.ts` reads a body that was
    cut off as `{}`, and the dialog cannot say what was saved.
    Decided by Claude under Jason's delegation of 2026-12-03.

### Asked of Jason, answered by Claude on his behalf

On 2026-12-24 Jason answered the stock questions with "use context.dev to research and decide on my
behalf". ADR 0023 Decision 10 gives each answer and its reason; none changes this plan:
- a refusal keeps saying how much is left, with no setting to hide it;
- a placed order holds its goods until it is delivered or cancelled; nothing expires;
- staff may write goods off, `lost` and `own_use` too;
- approving a short-delivery report offers no `returned`;
- low is at or below the reorder point.

### Open for Jason (does not block the build)

- Should Stock have its own navigation link? It needs a new design for the app bar (for example
  a "More" menu), which would be its own item.

## 7. Playbook row

W7 becomes "as built (PI11)": per variant, committed at placement, on hand at delivery, ADR 0023;
the register gains ADR 0023 as proposed until Jason merges it.

## 8. Refresh record

Refreshed 2026-12-25 against `pi10-variants-b` (111 commits past `origin/main`: PI8 B, SF1, PI9 A
and B, PI10 A and B). No build or test was run. None of decisions 1 to 20 in section 6 changed; 21 and 22 are new.

Confirmed as planned: the names under "Hooks"; `Target.variant` and `audit_entry.variant_id`;
`auditActor`; `useRows`, `loadRows` and `pollMs`; `product-variants.tsx`; eleven links in
`roles.ts`; the app bar test in `demo.spec.ts`; lock targets 1 to 3 in `api/README.md`, so
`stock_level` is 4; the gap-analysis and playbook lines; 0023 free in `county-architecture`.

Changed by the refresh:

| What | Was | Is |
|---|---|---|
| Migration | `V<n>` | `V21__stock_on_hand.sql` (V17 imports, V18 units, V19 selling units, V20 variants are taken) |
| Branches | `pi11-stock-a`, `-b` | `pi11-stock-on-hand-a`, `-b` |
| `PricedLine` | `(index, product, sellingUnit, unitName, fractional, quantity, price, total)` | `(index, product, sellingUnit, baseUnitName, quantity, price, total)`; unit name, `fractional`, `contains`, the variant's id and label are on `sellingUnit`. The gate takes `baseUnitName` and the label too: two of the four refusals are worded in the base unit and all four name the variant (review point 2) |
| Acceptance | "on `quote_line.base_quantity`", "no new query" | `Wanted` from the quote line's captured `variant_label`, `unit_name`, `base_unit_name`, `contains`, `fractional`; base quantity computed, since `QuoteLine` does not map the column; one read of each line's variant id, since the line has none |
| Unit of a counted product | not mentioned | refused: T23, "The unit of a counted product", N1, N2, K8, decision 21, the deploy note (review point 1). The ADR draft needed no line: its Decision 1 and Security table already hold the rule |
| Scratch-schema helper | "the harness of `VariantMigrationTest`" | `MigrationScratch`, PI9's |
| Counts | "six `MEMBER`, three `OWNER`" | 25 to 31 `MEMBER`, 37 to 40 `OWNER`; 31 to 34 audit actions; 18 to 19 audit fields |
| `StaffAccessApiTest.World` | gains a variant; `urlIn` taught `{variantId}` | both already there from PI10 |
| `structure.test.ts` floors | rise by one and two | stay: they are floors below the real counts |
| `proxy.ts` | "guards `/stock`, `/stock/:path*`" | `/stock` in `DASHBOARD`, `/stock/:path*` in the matcher |
| Products header | "beside PI9's Units" | Units and Import are owner-only there; the Stock link sits outside that test |
| Deploy note | `api/README.md` | `deploy/README.md`, where PI9 and PI10 put theirs, with a pointer |
| Test rows | not said | `CatalogFixtures`, `SizeShop`: V20 dropped the triggers that completed rows |
| Legacy-column cleanup row | "if no earlier item added it" | none did; PR A's docs commit adds it |

Not checked by the refresh, for the builder to confirm in its first cycle: that the order page's
error block treats a `lines[i].quantity` error from the API as it does a minimum's (O1 is written
as a guard for that reason), and the 390 px fit of the Products header with a fourth control (E1p).

### As built, PR A

Where the build or its review found this plan wrong. PR B goes by these.

- **Z2.** `@Requires` dropped from one operation does not fail it: an operation that declares
  nothing is refused by default, and the service looks the business up again. The test makes the
  same calls as a member first, so it is not empty.
- **`urlIn`** in `StaffAccessApiTest` replaced `{variantId}` under `/api/products/` only. It
  gained a branch for `/api/stock/`.
- **Legacy columns.** The playbook already had a row for their cleanup, `PI9-F1`. None was added.
- **Tests that also changed**, not named under "Pinned tables": `ProductListApiTest` (the fields
  of a row), `PageParamsApiTest` (the stock list), `AuditChangesTest` (the new component of
  `Results.Product`) and `SellingUnitSchemaTest` (its product without a variant is inserted as
  one, since a variant with a stock level cannot be deleted).
- **The history page** is `/stock/{variantId}?product={productId}`: only the product's stock has
  the variant's figures. Without `product` it says "Stock not found". Link to it with `stockPath`.
- **Keys** follow decision 23, not "until an answer arrives, whatever its status".
- **`StockRules.total`, not `quantity`,** is the rule of `counted`, `counts[i].counted` and
  `reorderPoint` in the table of section 3: it allows 0, and `quantity` refuses it.
- **T16** left out a zero with a huge exponent. `0e-100000` is within every bound, and the
  arithmetic wrote out its decimals while the level was held. `StockRules` answers any zero as a
  plain 0. A decimal that `StockRules` does not bound needs `@Digits`.
- **Commits with no `feat:` or `fix:` after them.** `2a27580` is a cleanup of a fixture and passes
  before and after. `5d6c5b4`, `22b2119`, `b09f234`, `1143d9b` and `0e5a12b` are guards over
  behaviour that already held.
- **K4, one key on two variants at once.** The key is read under the level of one variant, so the
  other request does not see it. `stock_movement_key_unique` refuses its insert, and the answer is
  409 "A record with those details already exists", not "Idempotency key already used".
- **A reorder point left out of the body** clears it, as null does: the `PUT` holds the whole
  point. Decided by Claude under Jason's delegation of 2026-12-03.

### As built, PR B

- **H4.** "`Stock.start` takes no product lock" cannot fail it: the start is the test's own SQL,
  whose update of the product takes that lock anyway. The mutation is `Pricing` reading the
  products with no lock.
- **H6a to H6c.** "Naming its variants in descending id" is not a matter of the request:
  `Pricing` returns the lines by product and then by selling unit. The tests order the 500 g by
  the Pack and the 250 g by the Case, whose selling unit is the newest.
- **H2, H3, H5** fail first because the request never waits for the level, not with a 201.
- **T3 and T14 for a link** had no test of their own: `StockIsolationTest` now has another
  business's reseller name a tracked variant and accept a quote of this one, both 404 with no figure.
- **O2, the wording.** The page says "Your order was not placed." and then what is left, once for
  the lines of one variant, since the rows of a quote have nothing to link to. A 422 whose errors
  name no line shows the old notice. Decided by Claude under Jason's delegation of 2026-12-03.
- **The order of the messages.** The API's `errors` map has no order, so the order page sorts the
  messages by line, for a minimum and any other field error too.
- **W7, the sentence.** "From then on, orders above what is available are refused.", after what to
  count. The dialog's words moved to `stock.ts` (`openingNote`). Decided by Claude, as above.
- **Three rules no planned test held**, each true as built and now guarded: what open orders hold
  is read after the levels are locked (T17), the clock is read after them, and an expired or
  cancelled quote says so before stock is looked at (T3). The guards are in
  `StockPlacementConcurrencyTest` and `StockQuoteApiTest`.
- **The refusal of several lines** read "1 are left" when one was. It now ends "only 1 left", which
  holds for any figure; section 3 and G2 above have the new sentence. Decided by Claude under
  Jason's delegation of 2026-12-03, after the final review.
- **An acceptance does lock its products, implicitly.** The foreign keys of the order lines it
  inserts take a key-share lock on them while it holds the levels. That cannot deadlock with a
  start or a stop, which hold the product `FOR NO KEY UPDATE`. `StockPlacementConcurrencyTest`
  now chains the real start and an acceptance, and `api/README.md` says it at lock target 4.
- **G6** is a guard: it passed when written, in `6e63033`, whose body has its mutation. The gate of
  G1 already read what open orders hold, so a cancel freed it.
- **Commits.** `7af8efb` is labelled `docs:` but also adds the two `@Operation` descriptions in
  `ResellerResource` and their text in `api/contract/openapi.yaml`. `f3c7b6e` runs and fails as
  it says but does not type-check; `4fe2fc4` types it. `47bb659` is labelled `refactor:` but
  changes behaviour: it brought the order of the messages, above, to placing an order.
  `ec48271` guards that order.
