# Plan: suppliers and purchase orders

Date: 2026-12-30. Work item: `PI14`, parity increment 14 of
`county-architecture/design/2026-12-01-itemcount-parity-roadmap.md` (ADR 0020).
Governing: ADR 0009 (the previous release works on the new schema), 0013 and 0015 (lock order),
0016 ("purchase order" is the name kept for what the business buys), 0017 (rounding), 0021 PD5,
0022 (a level per operation), 0023 (stock; its Consequences: "14 (suppliers): receiving is a
`received` movement that names a purchase line"), 0025 (lots and expiry: a receipt of a product
with lots enters a lot), and the second outline (`phase-2-second-outline.md`, sections 1.1, 1.2,
2.1, 2.4, 2.6, 2.8 to 2.11, 3). Evidence, not instruction: `research/purchasing.md`.

Written against main at `577afa4`, then **refreshed on 2026-12-30, just before the build**,
against `pi13-recipes-b` at `8caa3b8` (migrations to V24), which holds SF2, PI12, UI5, SF3 and
PI13 as built. Section 8 says what the refresh confirmed and what it changed. No decision of
section 6 changed; decisions 27 to 32 were added by the refresh. Every decision in section 6 is
Claude's, under Jason's delegation of 2026-12-30, not Jason's own answer.

**No ADR is needed.** Nothing here weakens tenant isolation, authentication, validation or
secrets handling. `purchase_order` is a lock target added under ADR 0015's rule, a README line.
It is listed **before** `stock_level`, which keeps ADR 0023 Decision 9's rule ("no workflow takes
a stock row before any other lock"); only that decision's ordinal ("fourth") no longer matches the
README.

**Two pull requests**, stacked on PI13 (`pi13-recipes-b`), each leaving `main` working:

- **PR A, `pi14-suppliers-and-purchase-orders-a`: the paper.** Suppliers; purchase orders
  drafted, edited, ordered, closed and cancelled; the page the owner prints or copies for the
  supplier. One migration, `V25__purchasing.sql`. No stock moves: goods are still received by
  hand (PI11, PI12), and the order is then closed. About 20 cycles.
- **PR B, `pi14-suppliers-and-purchase-orders-b`, stacked on A: receiving.** Receipts against an
  ordered purchase order, in parts, with lots; the movement names its receipt; "on order" on the
  stock list. One migration, `V26__purchase_receipts.sql`. About 17 cycles.

A before B: a receipt needs an ordered purchase order to name.

## 1. Scope and non-goals

Source. Roadmap row 14: "Suppliers and purchase orders: suppliers, purchase orders, receiving
into stock" (L, needs 11). ADR 0023, Consequences: "receiving is a `received` movement that names
a purchase line"; "Not decided here: ... cost or valuation". ADR 0016: "'Purchase order' is kept
for orders the business places with its suppliers". Outline 1.2: "A supplier is a name and a
contact. No supplier price list ... Four stored statuses; 'partly received' is worked out from
receipts. An ordered purchase order is not edited ... No bills, no payment."

In scope:

- A supplier: a name, contact details, a note, active or retired. Owner only.
- A purchase order: numbered per business; a supplier, an expected date, a note, up to 50 lines.
  A line is a variant, the unit it is bought in, what one of that unit contains of the product's
  base unit, a quantity and a cost per unit. Its total is the sum of its lines; nothing else is
  costed.
- Statuses `draft`, `ordered`, `closed`, `cancelled`; one operation per action.
- A draft is edited whole. An ordered purchase order is never edited. What is ordered is the
  draft the owner's screen showed: ordering names the draft's `revision`.
- The owner prints an ordered or closed purchase order, or copies it as text. county sends
  nothing.
- PR B: a receipt against an ordered purchase order: part, all or more than ordered; a lot code
  and expiry per line where the product tracks lots; a `received` movement per line of a tracked
  product. A receipt says what its screen showed as received so far, and is refused when that
  moved. The last outstanding quantity received closes the order; the owner closes one short.
- PR B: "on order" per variant on the stock list, beside the low mark.
- A product's base unit cannot change once a variant of it is on a purchase order.

Non-goals (YAGNI): supplier price lists, price breaks, lead times, a preferred supplier, supplier
item codes; editing or reopening an ordered purchase order; reversing or editing a receipt;
average or last cost on a product, valuation, margin, freight, tax; bills, payables, payment;
reorder suggestions and target levels (the row does not ask; "on order" only stops a second order
of the same goods); emailing or messaging a supplier; approval; receiving what is not on the
order (that is "received" by hand); a rejected-goods record; a purchasing or supplier export or
import; a supplier search; anything on the reseller's page; branches (PI15).

## 2. Threat model

Assets: suppliers' contact details (personal data: a contact's name, mobile, email, address);
what the business pays (costs and totals); the stock figures a receipt moves and the ledger that
says who received what; the purchase numbering.

Actors: owner; staff member; removed staff member; reseller holding a link; anonymous caller;
owner or staff of another tenant.

Entry points: the 14 new operations (section 3); `PUT /products/{id}` (the unit); `GET /stock`,
`GET /products/{id}/stock`, `GET /stock/{variantId}/movements`, PI12's lot trace (`GET
/lots/{lotId}/movements`); `GET /audit-log`; the Stock screens; the printed page and the copied
text.

| # | Abuse case | Control | Test |
|---|---|---|---|
| T1 | Staff read a cost, a total or a supplier's contact details | All 11 supplier and purchase order operations are `@Requires(Access.OWNER)`: 403 before the body is read. The three receiving operations answer views that have no cost, total, note or contact field; a supplier is a name there. Staff can read an ordered or a closed purchase order's quantities by id, and nothing of a draft or a cancelled one | Z1, V2, V3 |
| T2 | Staff create, edit, order, close or cancel a purchase order, or change a supplier | The same level; 403, nothing written | Z1 |
| T3 | A reseller, through a link, reads a cost, a supplier or what is on order | Nothing under `/api/order/{token}` gains an operation or a field | Z3 |
| T4 | Removed staff member, no credential, or a link token as bearer | 404, 401, 401, as on every member operation | Z2, the walks |
| T5 | Owner or staff of tenant B reads, edits or receives A's supplier, purchase order or line; names A's supplier, variant or unit in B's order; B's orders count in A's "on order" | Tenant from the membership; every id in a path or body looked up inside it, 404 with the same answer for unknown and foreign; composite foreign keys; "on order" filtered by tenant | I1, I2, M1, M5 |
| T6 | A contact's mobile or email reaches a log, a request address, the audit log or another tenant | No logger in the new classes; suppliers are addressed by id only and no operation takes a search or filter on them; the audit log records name and contact as changed with no value; a refusal never repeats an input | S6, S7, S8 |
| T7 | A double tap or a retried request makes two purchase orders or receives goods twice; a spent key is sent again with other figures and is reported as saved | An idempotency key on create (looked up under the business lock) and on a receipt (looked up under the purchase order's lock, before any other refusal); unique `(tenant_id, idempotency_key)`. A receipt replayed with other content is 409 with no data. A create replayed answers **200, never 201**, with the stored purchase order and writes nothing; the web compares that answer with what it sent and, when they differ, says the later figures are not saved and keeps them to save by `PUT` | P3, C8, K6, W3, E1, I2 |
| T8 | Ordering, closing or cancelling twice, or two at once; editing a purchase order while it is being ordered | The purchase order's row lock, then `PurchaseRules`: the second is 409 "This purchase order is now ..." | P7 to P9, K4, K4e |
| T9 | A receipt against a draft, closed or cancelled purchase order, or one that races a close or a cancel | Status read under the purchase order's lock: 409, nothing written | C9, K5 |
| T10 | Cancelling a purchase order whose goods are partly in stock, to hide them; PR A's API, which knows no receipts, doing so on PR B's schema | Cancel is refused once a receipt exists; close keeps receipts and stock. Behind the rule, a trigger of PR B's migration refuses a move to `cancelled` while a receipt names the purchase order | C10, M7 |
| T11 | A receipt names a line of another purchase order (one closed, or with more outstanding) | Each line id is looked up by tenant **and** purchase order: 404 | C11 |
| T12 | A purchase order or a receipt is edited or removed after the fact to hide what was ordered or received | No operation changes an ordered purchase order's lines; `purchase_receipt` and its lines are append-only by trigger; a movement is already append-only; each names its user from the credential and its time from the clock | P6, M5, X2 |
| T13 | Staff inflate stock with a receipt far above what was ordered; two people receive the same goods, each on a screen that shows nothing received | A deliberate excess is accepted, as ADR 0023 Decision 10 accepts an adjustment: receiving is daily work. The receipt names who, when and how much, shows beside the ordered quantity, and the dialog states the excess before saving. The excess stated is true: each line sends `expectedReceived`, what its screen showed as received, compared under the purchase order's lock; when it moved the receipt is 409 "Goods were received meanwhile" and nothing is written. Bounded by `StockRules.MAX` per line | C3, C12, K9, W7 |
| T14 | A request names the number, the total, a status, an actor, a time, a captured name or a tenant | Never read: numbered under the business lock, totals computed, names captured from the catalog | P1 |
| T15 | The base unit of a product on a purchase order is changed, so "10 Sack of 25 kg" becomes 250 of another unit | `Catalog.checkUnitChange` refuses with 409 once a variant of the product is on any purchase order line; creating and editing share-lock the product | N1, K3, K3e |
| T16 | Bad input (each row of "Inputs" in section 3): a blank or over-long name, a mobile that is not one, a malformed address, a quantity of 0, a fourth decimal, a fraction of a whole unit, `contains` 0 or 1001, a negative cost or one with a third decimal, a total above the `Money` ceiling, 0 or 51 lines, a variant twice, a date that is not one or is outside its range (a year of five digits, which PostgreSQL or the paper cannot hold), an unknown status filter, a NUL, a missing or malformed key or revision | Typed, bounded inputs; `PurchaseRules`; 422 with the `errors` map, never a 500; `CHECK`s behind them | S3, P2, C5, C7, R2, M1, M5 |
| T17 | Two receipts, a receipt and a delivery, a receipt and the tracking switch, or two creates deadlock or decide on a stale figure | One lock order (section 3, "Locks"); the purchase order before any level; levels last and ascending through `StockLevels.held`; tests on real locks | K1 to K9 |
| T18 | The 201st supplier, or a second active supplier of one name, slips in beside another request | Both read under the business lock; a unique index behind the name | S4, S5, K1 |
| T19 | Markup or control characters in a name, a note or a lot code reach a screen, the printed page or the copied text | React text on every screen and on the printed page; the copied text is plain text, markup left as the characters typed and direction controls removed; no `dangerouslySetInnerHTML` (`structure.test.ts`) | W5, W8, E1 |
| T20 | An owner-only change leaves no record, or a record that does not say which supplier or purchase order; a receipt by staff closes a purchase order and nothing says who | `AuditLog` in the change's transaction, a row of `AuditTable` each; an entry answers the supplier's name or the purchase order's number. A receipt names its actor; the owner's view shows who closed the order, with the role | S6, P1, P6 to P9, C2 |
| T21 | The previous release runs on the new schema and breaks, or its rows break this release. For PR B the previous release is PR A's | Expand-only migrations; defaults and nullable columns; tests that write as the previous release does, PR A's cancel included | M0, M6, M7 |
| T22 | What the business keeps to itself goes out on the supplier's paper: who received what, lot codes, references, received figures, the tabs and buttons; or a cancelled or draft order reads as live | One block of the detail page prints (`purchase-paper.tsx`); everything else on it is `noPrint`. The paper of a draft or a cancelled order is headed so. Print and copy are offered for an ordered or closed one only | W5, E1, E3 |
| T23 | The owner orders lines other than the ones on screen: the form was changed and not saved, or another tab saved the draft meanwhile | Order is offered only while the form equals what is stored; `POST .../order` names the draft's `revision`, compared under the purchase order's lock: 409 when it moved, nothing changed | P6, P7, W3, E1 |
| T24 | A receipt opens a 51st lot with stock under one variant, past the cap that bounds every pick of a delivery and a run (PI12); or the refusal is shown as "received so far changed", so the user presses again for ever | The cap has one writer: `StockLevels.moveLot` refuses with 409 and PI12's sentence, and the receipt is refused whole (no receipt, line, lot or movement). `Receiving` has no cap of its own and no way round it. The web shows that sentence when no received figure moved (PI12 decision 23) | C13, W7, E3 |

## 3. Design

### Rules (`domain/PurchaseRules`, pure, new)

- `enum Status implements Wire { DRAFT, ORDERED, CLOSED, CANCELLED }`.
- One method per action, each answering the new status or throwing "This purchase order is now
  `<status>`": `ordered(current)` (from `DRAFT`); `cancelled(current)` (from `DRAFT` or
  `ORDERED`); `closed(current)` (from `ORDERED`). PR B, each in the cycle of the test that needs
  it: `cancelled` gains `anyReceived` (from `ORDERED` with a receipt: "Goods were received: close
  it instead"), and `received(current, complete)` (from `ORDERED`; answers `CLOSED` when nothing
  is outstanding on any line, else `ORDERED`).
- `quantity(value, fractional)`: above 0, at most 9999, up to three decimals, whole unless the
  purchase unit takes fractions. `contains(value, unitIsBase)`: 1 to
  `SellingUnitRules.MAX_CONTAINS`; exactly 1 when the unit is the product's base unit.
  `cost(value)`: 0 to `Money.MAXIMUM`, through `Money.price` (a third decimal is refused, never
  rounded). `lineTotal(cost, quantity)`: half up to centavos (ADR 0017). `total(lines)`: their
  sum, refused above `Money.MAXIMUM`. `Money.line` is not reused: it refuses a price of 0.
- `expected(date, today)`: none, or from one year before `today` to two years after it, both
  included; else `expectedOn`: "Check the year". `today` is the Manila date of the action's one
  clock read. A past date is allowed: an order agreed by phone last week is written down today.
- PR B: `outstanding(orderedBase, receivedBase)`: the difference, never below 0.
  `enum Progress { NONE, PARTLY, FULLY }`, worked out, never stored.
- A purchase unit that takes fractions needs a base unit that does
  (`SellingUnitRules.fractionsFit`).

### Schema

**PR A: `V25__purchasing.sql`.** Expand-only.

- `supplier`: `id`, `tenant_id`, `name VARCHAR(80)`, `contact_name VARCHAR(80) NOT NULL DEFAULT
  ''`, `mobile VARCHAR(13) NULL`, `email VARCHAR(254) NULL`, `address VARCHAR(200) NOT NULL
  DEFAULT ''`, `note VARCHAR(200) NOT NULL DEFAULT ''`, `active BOOLEAN NOT NULL DEFAULT TRUE`.
  `UNIQUE (tenant_id, id)`; unique index `(tenant_id, lower(name)) WHERE active`.
- `business.next_purchase_number BIGINT NOT NULL DEFAULT 1`.
- `purchase_order`: `id`, `tenant_id`, `number BIGINT`, `supplier_id`, `supplier_name
  VARCHAR(80) NULL` (captured when ordered), `status VARCHAR(10)`, `expected_on DATE NULL`, `note
  VARCHAR(200) NOT NULL DEFAULT ''`, `total NUMERIC(12,2) NOT NULL`, `created_by_user_id`,
  `created_at`, `ordered_by_user_id NULL`, `ordered_at NULL`, `closed_by_user_id NULL`,
  `closed_at NULL` (closed or cancelled), `idempotency_key UUID NOT NULL`, `revision INTEGER NOT
  NULL DEFAULT 1` (one more at each edit). `UNIQUE (tenant_id, id)`, `UNIQUE (tenant_id,
  number)`, `UNIQUE (tenant_id, idempotency_key)`; `CHECK (status IN
  ('draft','ordered','closed','cancelled'))`; `CHECK (status IN ('draft','cancelled') OR
  supplier_name IS NOT NULL)`; `FOREIGN KEY (tenant_id, supplier_id)`.
- `purchase_order_line`: `id`, `tenant_id`, `po_id`, `variant_id`, captured `product_name`,
  `variant_label`, `unit_id`, `unit_name VARCHAR(20)`, `fractional BOOLEAN`, `contains INTEGER`,
  `base_unit_name VARCHAR(20)`, `quantity NUMERIC(7,3)`, `cost NUMERIC(12,2)`, `total
  NUMERIC(12,2)`, `base_quantity NUMERIC(10,3) GENERATED ALWAYS AS (quantity * contains) STORED`.
  `UNIQUE (tenant_id, id)`, `UNIQUE (po_id, variant_id)`; `CHECK`s `quantity > 0`, `contains
  BETWEEN 1 AND 1000`, `cost >= 0`; composite foreign keys to `purchase_order`,
  `product_variant` and `unit`.
- `audit_entry` gains `supplier_id` and `purchase_order_id`, nullable, each with a composite
  foreign key, as V20 added `variant_id`.

**PR B: `V26__purchase_receipts.sql`.** Expand-only.

- `purchase_receipt`: `id`, `tenant_id`, `po_id`, `reference VARCHAR(40) NOT NULL DEFAULT ''`
  (the supplier's delivery receipt), `actor_user_id`, `at`, `idempotency_key UUID NOT NULL`.
  `UNIQUE (tenant_id, id)`, `UNIQUE (tenant_id, idempotency_key)`; append-only triggers
  (`UPDATE`, `DELETE`, `TRUNCATE`), as `stock_movement` has.
- `purchase_receipt_line`: `id`, `tenant_id`, `receipt_id`, `po_line_id`, `base_quantity
  NUMERIC(10,3) CHECK (> 0)`, `lot_code VARCHAR(40) NOT NULL DEFAULT ''`, `expires_on DATE NULL`.
  Unique `(receipt_id, po_line_id, lower(lot_code), expires_on) NULLS NOT DISTINCT`; composite
  foreign keys; append-only.
- `stock_movement` gains `purchase_receipt_id BIGINT NULL`, a composite foreign key, and `CHECK
  (purchase_receipt_id IS NULL OR reason = 'received')`, beside V24's `stock_movement_run_check`.
  The reason list of `stock_movement_reason_check` does not change: this item adds no reason. A
  unique index `(purchase_receipt_id, variant_id, lot_id) NULLS NOT DISTINCT WHERE
  purchase_receipt_id IS NOT NULL`, as V24 has for a run: a receipt moves each lot of a variant
  once.
- A `BEFORE UPDATE OF status` trigger on `purchase_order` refuses a move to `cancelled` while a
  receipt names the row. PR B's own cancel never reaches it (the rule refuses first, under the
  same row lock every receipt takes). It is there for PR A's API on this schema, whose cancel
  knows no receipts: that cancel then fails as a whole, answers PR A's 500 and changes nothing.

**How a movement "names a purchase line".** It names its receipt; a purchase order has one line
per variant (`UNIQUE (po_id, variant_id)`), so the receipt and the movement's variant give the
line, and the movement's lot gives the receipt line. This is the outline's column.

**`SchemaNamingTest` is restated, not weakened.** It asserts today that no relation or
constraint is named `purchase_order%`. ADR 0016 keeps that name for exactly this table. Its
`test:` commit (cycle 3) replaces the two assertions with: `sales_order` holds the reseller's
orders (it has `reseller_id`); `purchase_order` holds none (it has `supplier_id` and no
`reseller_id`); no constraint, index or sequence **of `sales_order`** is named
`purchase_order%`. The commit body says why.

### `persistence`

| Class | Job | PR |
|---|---|---|
| `Supplier`, `PurchaseOrder`, `PurchaseOrderLine` | entities | A |
| `Suppliers` | `create`, `update` (the whole supplier, `active` included): business for writing, the 200 cap and the name read under it, audit | A |
| `PurchaseOrders` | one method per action: `create`, `edit`, `order`, `close`, `cancel` | A |
| `PurchaseLists` | reads: suppliers; the page of purchase orders; one purchase order; a supplier's last line per variant; PR B: what is received per line, `onOrder(tenant, variants)`, the receiving list and view, `sources(tenant, receiptIds)` (number and supplier name per receipt) | A, B |
| `LineCapture.purchased(...)` | the one place a purchase line's captured fields are written | A |
| `PurchaseReceipt`, `PurchaseReceiptLine` | entities, `@Immutable` | B |
| `Receiving` | `receive`: the one action that writes a receipt | B |

- **Split instead of grown.** Nothing is added to `Stock` (226 lines), `OwnerStockResource`,
  `Orders`, `Quotes`, `Owners` or `OwnerResource`. No new record goes into `Views` (882 lines),
  `Inputs` (536), `Results` (645) or `Requests`: they live in `api/PurchaseViews`,
  `api/PurchaseInputs` and `domain/Purchases` (requests and results). Records that exist there
  gain fields only: `StockMovement` three, `StockRow` one, `AuditEntry` two, in `Results` and in
  `Views`. `Catalog` gains one refusal.
- **Where the reads hook in.** PI12 moved the movement query and its mapping out of `StockLists`
  into `MovementLists`, whose private `page(...)` serves both a variant's history (`page`) and a
  lot's trace (`pageOfLot`); PI13 maps `productionRunId` there. `MovementLists.page(...)` calls
  `PurchaseLists.sources(tenant, receiptIds)` **once**, with the receipt ids of the page it read,
  and `movement(row, sources)` maps the three fields; `change(movement)`, of a movement by hand,
  passes none. `StockLists` gains **one** call, `PurchaseLists.onOrder`, in `rows(...)`, which
  every stock row passes through, and no query of its own. `LotLists` is not touched.
  `PurchaseLists` injects neither of them.
- `StockLevels` stays the only writer of a level, of a lot's `on_hand` and of a movement, and
  gains no method. Its `Change` record gains one field, `purchaseReceiptId`, beside `orderId`
  (PI11) and `productionRunId` (PI13), and one factory, `Change.received(quantity, receiptId)`
  (reason `RECEIVED`, no note and no key: the key is the receipt's). `part` copies the field and
  the private `write` sets `movement.purchaseReceiptId`, the one place that does
  (`StockStructureTest`). `Receiving` never assigns `onHand`. It is expected to split in its
  `refactor:` commits as `Production` did (`ProductionGoods`, `ProductionMoves`,
  `ProductionReplays`), not before it grows.
- `Catalog.checkUnitChange` gains: a variant of the product is on a purchase order line, draft
  or not: 409 "Unit cannot change once the product is on a purchase order", after its existing
  refusals.
- `AuditLists.ENTRIES` gains two joins inside the entry's tenant, `Supplier` on `e.supplierId`
  and `PurchaseOrder` on `e.purchaseOrderId`; `Results.AuditEntry` and `Views.AuditEntry` gain
  `supplierName` (as it is now) and `purchaseOrderNumber`, null for any other entry.

**Create.** Caller; business for writing; the key (a spent key answers the stored purchase order
as it is now, 200, and writes nothing, whatever the body says: the body is not compared, since
the draft may have been edited since, and 200 means "this is what is stored", not "saved");
supplier in the tenant (404) and active (422 `supplierId`); products of the lines share-locked
by ascending id; each line's variant active, unit usable (below) and of the business,
`contains`, quantity, cost; the expected date; totals; `number = business.nextPurchaseNumber++`;
the clock; rows; audit. A refusal uses no number.

**A usable unit** is an active unit of the business, or the product's own base unit even when
retired: `Catalog.unit` lets a product stay on a retired unit, and it must still be bought by
it. Any other retired unit is 422 `lines[i].unitId`.

**Edit.** Products of the new lines shared, then the purchase order for writing; `DRAFT` only
(409 otherwise); supplier, expected date, note and lines replaced whole and captured again;
`revision` one more. A `PUT` takes no key: sent twice it stores the same draft.

**Order.** The purchase order for writing; `PurchaseRules.ordered`; the `revision` sent equals
the stored one (else 409 "This draft was changed: check it before ordering"); the supplier's
name captured (409 "This supplier is retired" if it is); who and when. Lines keep what the last
save captured. **Close**, **cancel**: the purchase order, the rule, who and when.

**The supplier's name** in a view is the captured one once ordered, and the supplier's current
name for a draft and for a cancelled draft, whose `supplier_name` is null.

**Receive (PR B).** In this order. Steps 3 to 5 follow PI12's decision 28 as `Production.record`
does: the key, every rule that needs no clock, the levels, the action's one clock read, then the
rules that need today, then the writes. Nothing reads the clock twice.

1. Caller. The lines' variants and products, read with no lock (a line's variant never changes).
2. Products of the received lines, shared, by ascending id (`Product.inTenant(...,
   PESSIMISTIC_READ)`): stock tracking and lot tracking cannot change from here on.
3. The purchase order for writing. Under it, in this order, with no clock:
   1. the key: a replay is 200 with the stored receipt when the content is the same (below),
      else 409 "Idempotency key already used";
   2. the status (`PurchaseRules.received`): 409;
   3. each line is a line of this purchase order: 404;
   4. each line's `expectedReceived` against what is received of it now: 409 "Goods were
      received meanwhile";
   5. each quantity by the base unit's `fractional` and `StockRules.MAX`; the same line and lot
      twice (the code as `LotRules.Identity.typed` trims it, case ignored): 422.
4. The levels of the variants of tracked products, through `StockLevels.held` (ascending id):
   the last locks.
5. **The clock, once**: `at = Times.now(clock)`, `today = Quotes.today(at)`.
6. The lot rules, per line. A product "has lots" when it is tracked and `lotsTracked`: then
   `LotRules.identity(lotCode, expiresOn, today)` decides. Its refusal is keyed `code` in PI12;
   `Receiving` answers it on `lines[i].lotCode`, and `expiresOn` on `lines[i].expiresOn`, by
   catching the field refusal and naming the line's field as `Production.lot` does. No rule of
   it is copied. A line of a product without lots that carries a code or an expiry is 422 on the
   field sent, "Lots are not tracked for this product" (the sentence PI12 and PI13 use).
7. The receipt and its lines, the code as trimmed, with `at`.
8. For each line of a tracked product, one `received` movement through `StockLevels`, each
   `Change.received(quantity, receipt.id)`:
   - **lots on**: `StockLots.named(level, identity, at)` finds the lot or makes it, then
     `StockLevels.moveLot(level, lot, change, caller, at)`;
   - **lots off**: `StockLevels.move(level, change, caller, at)`.
   Before each, `StockRules.adjusted(level.onHand, RECEIVED, quantity)` against the level as it
   then is: on hand above `MAX` is 422 on that line. A line of an untracked product is recorded
   and moves nothing (outline section 1).
9. **The 51st lot.** When a line would fill a new or an empty lot and its level already has 50
   with stock, `moveLot` answers PI12's 409 with PI12's sentence, "This variant already has 50
   lots with stock", and the receipt is refused whole: the transaction rolls back and nothing
   is written, the lot `named` made included. The way through needs no clean-up: the code and
   date of a lot that holds stock are found, not filled anew.
10. What is now received per line; the status the rule answers, with `closed_by_user_id` and
    `closed_at` (`at`) when it closes. All or nothing.

**The same content** of a receipt: the same purchase order, the same reference after trimming,
and the same set of lines whatever their order, a line being its line id, its quantity compared
as a number (100 is 100.000), its lot code as `LotRules.Identity.typed` trims it with case
ignored (as the unique index reads it) and its expiry. None of it needs the clock.
`expectedReceived` is not part of it: it is not stored, and a true retry repeats it anyway.

**Lots (PI12).** Two lots of one item are two lines. **Ingredients (PI13)** need nothing: a
not-for-sale product's variant is a variant; it is bought and received like any other.

### `api`

Three resources, one per area, each `@Authenticated`, every method with `@Requires`.

| Operation | Level | Answers | PR |
|---|---|---|---|
| `GET /suppliers` | OWNER | every supplier of the business (at most 200), by name | A |
| `POST /suppliers` | OWNER | 201 `SupplierView` | A |
| `PUT /suppliers/{id}` | OWNER | `SupplierView` | A |
| `GET /suppliers/{id}/last-lines` | OWNER | for each variant, its line on this supplier's newest purchase order that is `ordered` or `closed` now: `{variantId, unitId, unitName, contains, cost}`; at most 200. A draft's and a cancelled one's lines never count, ordered before it was cancelled or not | A |
| `GET /purchase-orders?status=&limit=&after=` | OWNER | a page of `PurchaseOrderRowView {id, number, status, supplierName, expectedOn, total, createdAt}`, newest number first; an unknown `status` is 422 | A |
| `POST /purchase-orders` | OWNER | 201 `PurchaseOrderView`; 200 on a replayed key | A |
| `GET /purchase-orders/{id}` | OWNER | `PurchaseOrderView`; unknown: 404 | A |
| `PUT /purchase-orders/{id}` | OWNER | `PurchaseOrderView`; 409 unless draft | A |
| `POST /purchase-orders/{id}/order` | OWNER | body `{revision}`; `PurchaseOrderView`; 409 from the wrong status or another revision | A |
| `POST /purchase-orders/{id}/close`, `/cancel` | OWNER | `PurchaseOrderView`; 409 from the wrong status | A |
| `GET /receiving?limit=&after=` | MEMBER | a page `{items, nextCursor}`, as every list: the ordered purchase orders by expected date, those with none last, then by number; each `{id, number, supplierName, expectedOn, progress}` | B |
| `GET /receiving/{purchaseOrderId}` | MEMBER | `ReceivingView` of an ordered or a closed purchase order; a draft or a cancelled one: 404 | B |
| `POST /receiving/{purchaseOrderId}/receipts` | MEMBER | 201 `ReceivingView`; 200 on a replayed key | B |

`SupplierView {id, name, contactName, mobile, email, address, note, active}`.
`PurchaseOrderView {id, number, status, revision, supplierId, supplierName, expectedOn, note,
total, createdAt, orderedAt, closedAt, lines: [{id, variantId, productName, variantLabel, unitId,
unitName, fractional, contains, baseUnitName, quantity, cost, total, baseQuantity}]}`; PR B adds
`progress`, per line `received` and `outstanding`, `receipts`, and `closedByName` and
`closedByRole` (null unless closed or cancelled).
`ReceivingView {id, number, status, supplierName, expectedOn, progress, lines: [{id, variantId,
productId, productName, variantLabel, unitName, contains, baseUnitName, baseFractional, ordered,
received, outstanding, tracked, lotsTracked}], receipts: [{id, at, reference, actorName,
actorRole, lines: [{lineId, baseQuantity, lotCode, expiresOn}]}]}`: quantities in the base unit;
no cost, total, note or contact. PR B also adds `onOrder` to `StockRowView`, and
`purchaseOrderId`, `purchaseOrderNumber` and `supplierName` (null for any other movement) to
`StockMovementView`. PR A adds `supplierName` and `purchaseOrderNumber` to the audit entry.
Cursors in `Cursors`, each with its key in `domain/Paging`: `PURCHASE_ORDERS`, `["po", number]`
(A, `Paging.PurchaseKey`); `RECEIVING`, `["rcv", expectedOn or null, number]` (B,
`Paging.ReceivingKey`), the date a `YYYY-MM-DD` text that is a real day, or JSON null. **No
other list uses either tag.** The first draft's `p` and `r` are taken: `PRODUCTS` is `p` with
two parts, `RESELLERS` is `r` with two parts (text, then an id), and PI13's `RUNS` is `r` with
one. A dated `["r", "2027-01-05", 12]` would have decoded as a reseller cursor. With a tag of
its own neither new cursor is another list's, whatever its part count.

Inputs (every 422 is keyed; none repeats a value; every text is `@Storable`; every date is read
by `DayDeserializer`, which takes `YYYY-MM-DD` with a four-digit year and nothing else):

| Body | Field | Rule |
|---|---|---|
| supplier | `name` | required, at most 80; an active supplier of that name, case ignored: 409 |
| | `contactName` | optional, at most 80 |
| | `mobile` | optional; `PhilippineMobile.normalize` when given |
| | `email` | optional; `InvitationRules.canonical` when given (at most 254) |
| | `address`, `note` | optional, at most 200 each |
| | `active` | `PUT` only; a boolean |
| | (the business) | the 201st supplier, retired ones included: 409 |
| purchase order | `supplierId` | required; unknown or foreign: 404; retired: 422 |
| | `expectedOn` | optional; `PurchaseRules.expected`: from one year before today to two years after, by the injected clock in Manila |
| | `note` | optional, at most 200 |
| | `idempotencyKey` | `POST` only; a UUID, required |
| | `lines` | 1 to 50; a variant twice: 422 on the second; the total above `Money.MAXIMUM`: 422 `lines` |
| | `lines[i].variantId` | required; unknown or foreign: 404; retired, or of an inactive product: 422 |
| | `lines[i].unitId` | required; unknown or foreign: 404; retired and not the product's own base unit, or taking fractions where the base unit does not: 422 |
| | `lines[i].contains` | `PurchaseRules.contains` |
| | `lines[i].quantity` | `PurchaseRules.quantity` |
| | `lines[i].cost` | `PurchaseRules.cost` |
| order | `revision` | required, an integer from 1; another than the stored one: 409 |
| list | `status`, `limit`, `after` | one of the four; 1 to 200; a cursor of this list |
| receiving list | `limit`, `after` | 1 to 200; a cursor of this list |
| receipt | `idempotencyKey` | a UUID, required |
| | `reference` | optional, at most 40 |
| | `lines` | 1 to 100; the same line with the same lot twice: 422 on the second |
| | `lines[i].lineId` | required; not a line of this purchase order: 404 |
| | `lines[i].baseQuantity` | `StockRules.quantity` by the base unit's `fractional`; `@Digits` |
| | `lines[i].expectedReceived` | required; 0 to `StockRules.MAX`, `@Digits`; another than what is received of that order line now: 409 |
| | `lines[i].lotCode`, `lines[i].expiresOn` | PI12's `LotRules.identity`, after the clock, where the product has lots: a code of at most 40, a date from 2000-01-01 to ten years after today by the clock, at least one of the two (422 on `lines[i].lotCode`). Where it has none, either is 422 on the field sent. A line that would open a 51st lot with stock: 409, the whole receipt |

More than was ordered is **not** refused (decision 9).

### Locks (ADR 0013, 0015, 0023)

`purchase_order` joins the README list before `stock_level`: ... (7) `staff_invitation`, (8)
`purchase_order`, (9) `stock_level`, always last.

| Workflow | Locks, in order | PR |
|---|---|---|
| Add or change a supplier | business (writing) | A |
| Create a purchase order | business (writing: the key, the number), products of its lines (shared, ascending) | A |
| Edit a draft | products of its new lines (shared, ascending), the purchase order | A |
| Order, close, cancel | the purchase order | A |
| Save a product (the unit check) | unchanged: the product (writing) | A |
| Receive | products of the received lines (shared, ascending), the purchase order, the levels of the tracked variants (ascending) | B |

Not lock targets: `supplier` (the business lock; a retire beside a create is harmless, since a
retired supplier keeps its purchase orders); `purchase_order_line` (its purchase order's lock);
`purchase_receipt` and its lines (inserted under the purchase order's lock, append-only). The
clock is read after the last row lock. What is received is summed in a statement after the lock,
never inside the locking one. The trigger of PR B reads receipts while its statement holds the
purchase order's row, the lock every receipt is inserted under.

### OpenAPI

PR A: 11 operations, `SupplierView`, `PurchaseOrderView`, `PurchaseOrderRowView`, their inputs
(the order's `revision` among them), the status enumeration, seven audit actions, two audit
fields, the audit area `purchasing`, `supplierName` and `purchaseOrderNumber` on the audit entry
(nullable), the new 409 in the description of `PUT /products/{id}`. PR B: 3 operations,
`ReceivingView`, the receiving page, the receipt input, `progress`, the received figures and who
closed it on `PurchaseOrderView`, `onOrder`, the three fields of `StockMovementView`. The
description of `POST /receiving/{purchaseOrderId}/receipts` names each 409: the purchase order
is not ordered; goods were received meanwhile; the key was used for another receipt; and a line
would open a 51st lot with stock under its variant, with what gets past it (the code and date
of a lot that holds stock).

### Pinned tables and counts this item changes

Read on the base at the refresh; these are the figures the build moves.

- `AccessTable`: now 5 `SIGNED_IN`, 44 `MEMBER`, 46 `OWNER` (95). A: 57 `OWNER` (106). B: 47
  `MEMBER` (109). `validBody` for the six mutations with a body (A five, the order among them; B
  one). `OwnerAuthApiTest.NAMED`: A eleven, B three.
- `ResourceStructureTest`: `AREAS` gains `suppliers` -> `OwnerSupplierResource` and
  `purchase-orders` -> `OwnerPurchaseOrderResource` (A), `receiving` -> `OwnerReceivingResource`
  (B); `beforePi5()` gains a `removeIf` for `(suppliers|purchase-orders|receiving)(/.*)?`, and
  its counts stay 41, 3, 25 and 13; a pin of each resource's operations, as
  `whatThereIsToMakeAndWhatWasMadeAreOnlyInTheProductionResource` pins PI13's. The contract walk:
  11, then 3.
- `StaffAccessApiTest`: `World` gains a supplier and an ordered purchase order with a line;
  `urlIn` learns `/api/suppliers/`, `/api/purchase-orders/` and `/api/receiving/`; a list of the
  eleven owner-only operations and one of the three member operations, with a test that every
  operation of the three resources is in one of the walks (as `LOTS`, `RECIPES` and
  `everyOperationOfRecipesIsInOneOfTheirWalks`); `everythingOf` reads the new tables.
- `AuditTable`, `AuditCoverageTest`: now 42 recorded rows and 15 unrecorded (57 mutations). A:
  seven recorded (49 of 64): `SUPPLIER_CREATED`, `SUPPLIER_UPDATED` (`Kind.SUPPLIER`),
  `PURCHASE_ORDER_CREATED`, `_UPDATED`, `_ORDERED`, `_CLOSED`, `_CANCELLED`
  (`Kind.PURCHASE_ORDER`), all `Area.PURCHASING`. `Audit.Action` goes from 39 to 46, `Audit.Area`
  from 5 to 6, `Audit.Kind` from 11 to 13; `Audit.Target` gains `supplier(id)` and
  `purchaseOrder(id)` and their two ids. `Audit.Field` goes from 23 to 25: `SUPPLIER_NAME` and
  `SUPPLIER_CONTACT` (contact name, mobile, email, address or note), both left out of
  `carriesValue()`; `ACTIVE` is reused. Purchase order entries record no field: a cost stays out
  of the log. B: one unrecorded row (16 of 65), `POST receiving/{purchaseOrderId}/receipts`,
  with a new reason constant `PURCHASE_RECEIPT` ("purchase receipt": the receipt names its user
  and its time), beside `PRODUCTION_RUN`. The hand-listed enumerations in `Views.AuditEntry` and
  `Views.AuditChange`, the area filter, and `AUDIT_AREAS` in `web/lib/dashboard/audit.ts` gain
  them. `AuditLists.ENTRIES`, `Results.AuditEntry`, `Views.AuditEntry` and the web's
  `AuditEntryView` gain `supplierName` and `purchaseOrderNumber`; in the web type both are
  optional, absent from an older API.
- `StockStructureTest` (B): a pattern for `.purchaseReceiptId =` with one place, in
  `StockLevels`, as `NAMES_A_RUN`; `REWRITES` also refuses an update, a delete or a truncate of
  `purchase_receipt` and its lines, and `theSearchesRecogniseWhatTheyLookFor` gains their lines.
- `CursorsTest`: the two new codecs, and that neither reads a cursor of `PRODUCTS`, `RESELLERS`
  or `RUNS`, nor they one of these (P10, V1).
- `SchemaNamingTest` (above). `NulCharacterApiTest`: every text of the three bodies.
  `PersonalDataLoggingTest`: S7. `PageParamsApiTest`: both new lists (A, B).
  `StatusFilterApiTest`: the purchase order list.
  `StockListApiTest`, `ProductListApiTest`: only if they pin a row's fields (`onOrder`, B).
- `web/e2e/fake-api.mjs` `OWNER_ONLY`: the eleven. `web/lib/dashboard/roles.test.ts`: the nav
  lists do not change (Stock is in the bar since PI12). `structure.test.ts`: `PAGE_LINE_LIMIT`
  (340) and the floors do not move; `proxy.ts` already guards `/stock/:path*`, and S-W0 below
  guards that it stays so.
- `api/README.md`: "44 operations are `MEMBER`" becomes 47 (B) and "46 are `OWNER` only" 57 (A),
  each with its list; "39 kinds of change" becomes 46 (A); the lock list. In the list of added
  targets `purchase_order` becomes item 4 and `stock_level` item 5, so the text of item 2
  (`quote`), "the stock levels (4)", is corrected to "(5)"; the builder greps the README and the
  Javadoc for any other reference to a target by its number.

### Hooks into the items built before this one

Confirmed on the base at the refresh. What this item calls, and nothing else of them:

- **SF2, UI5, SF3**: nothing. This item adds no movement reason, no logo and no price list line.
- **PI12** (both pull requests): `product.lots_tracked`; `stock_movement.lot_id`;
  `LotRules.identity(code, expiresOn, today)` and `LotRules.Identity.typed`; `StockLots.named`;
  `StockLevels.moveLot` for a line with lots and `StockLevels.move` for one without (there is no
  single put-in call, and no `intoLot`: PI12 built `moveLot`); the cap and its 409, which stay
  `moveLot`'s, text unchanged; `MovementLists` (the history and the lot's trace, above);
  `DayDeserializer`; `StockTabs` in `_components/section-tabs.tsx` and Stock in the app bar;
  `LotFields` (`lot-fields.tsx`) and the readers of `lot-forms.ts`; `historyLine` and
  `stock-history.tsx`, which the variant's page and the lot's page both use; `fake-stock.mjs`,
  `fake-lots.mjs`. Its decisions 23 (what a 409 shows) and 28 (the clock) bind this item.
- **PI13** (both pull requests): not-for-sale products (their variants appear in the line picker;
  the picker reads products, not the price list); `StockLevels.Change.productionRunId` and V24's
  `stock_movement_run_check`, beside which this item's field and `CHECK` sit; `Production.record`
  as the model of the order of steps, and `Production.lot` of the re-keying; `LOT_HINT`,
  `saveRun` and `isUnanswered` in the web; `RecipeShop` (Flour) and `ProductionLotApiTest` (50
  lots with stock) for the tests; `OwnerProductionResource` is not touched.
- **PI11**: `StockRules.quantity`, `adjusted`, `MAX`; `StockLevels.held`; the key rule of its
  decision 23 in the web (`saveKey` of `stock-forms.ts`, reused, with `unanswered` and
  `mayBeSaved`); `overtaken`; `auditActor` and its `DIRECTION_CONTROLS`, which `audit.ts` now
  exports, for a name beside other text; `Catalog.checkUnitChange`, which has four refusals now
  (a line, a bigger selling unit, a stock movement, a recipe): this item's is the fifth.
- **PI9, PI10**: `unit` (name, `fractional`, `active`); `VariantRules.named`; `MigrationScratch`;
  `CatalogFixtures`, `SizeShop`.
- **PI6**: `AuditLog.record`, `recordIfChanged`; `audit_entry` and its typed target columns.
  Every mutation this item adds has its `AuditTable` row: seven recorded, one with its reason.

### Web

Logic in `web/lib/dashboard` with unit tests; pages and dialogs only wire and render. Everything
is under `/stock`, as tabs of PI12's strip: no navigation link, no `proxy.ts` change. `StockTabs`
(`section-tabs.tsx`) lists "On hand" and "Expiring" today and marks a tab by an exact address;
it gains "Receiving" (B) and, for the owner only, "Purchase orders" (A), and marks a tab for
the pages under it too (`/stock/purchase-orders/12`). The role reaches it as an argument.

**PR A, owner only** (tabs hidden from staff; a staff member who opens the address sees
`owner-only.tsx`):

- `stock/purchase-orders/page.tsx` (list, status filter, Load more, "New purchase order",
  "Suppliers"); `stock/purchase-orders/new/page.tsx` and `stock/purchase-orders/[id]/page.tsx`,
  both on `_components/purchase-order-form.tsx` (the detail is the form while draft; read-only
  after); `stock/suppliers/page.tsx` with `_components/supplier-dialog.tsx`.
- The note field is labelled "Note for the supplier (optional)", as the quote form's "Note for
  the reseller": it is printed.
- **Actions by status** (`lib/dashboard/purchase-orders.ts`): draft: Save, Order, Cancel;
  ordered: Close, Cancel, Print, "Copy as text"; closed: Print, "Copy as text"; cancelled: none.
- **Order only what is stored.** Order is offered while the form equals the stored draft
  (`unchanged(form, stored)`); otherwise it is disabled beside "Save your changes first". It
  sends the `revision` the page read. A 409 re-reads the purchase order: still a draft, the page
  shows the stored draft with "This draft was changed in another window: check it before
  ordering"; otherwise the status it has now.
- **The key of a new purchase order.** The new form holds one key (`saveKey`, PI11's decision
  23): kept through every press until a 201 or a 200 arrives, so through a 422, a 5xx and a cut
  answer. A 201 opens the draft. A 200 is compared with what was sent (`sameDraft(sent,
  answer)`: supplier, date, note and lines as numbers): the same, it opens the draft; another,
  the form stays as typed, now the form of that stored draft, under "An earlier press was saved
  as PO 12. Your later changes are not in it: check them and press Save", and Save is a `PUT`.
  A stored draft's Save is always a `PUT` and needs no key.
- **The paper** is the detail page printed (`window.print()`). One block prints,
  `_components/purchase-paper.tsx`: business name, "Purchase order 12", date, expected date,
  supplier's name, items with quantity in the purchase unit and what it contains, cost, line
  total, total, the note. No stock figure, selling price, reseller or contact detail. Everything
  else on the page is `noPrint`: PI12's tab strip, the back link, every action button, the
  editable form of a draft, the status line and notices. A draft's paper is headed "DRAFT, not
  ordered" and a cancelled one's "CANCELLED", so that a page printed from the browser's own
  menu never reads as live; a closed one prints as an ordered one, since closing is the
  business's own bookkeeping.
- `lib/dashboard/suppliers.ts`: the form's rules and body. `lib/dashboard/purchase-orders.ts`:
  line and order totals (half up, as the API), "10 Sack of 25 kg = 250 kg", status labels, the
  actions above, `unchanged`, `sameDraft`, the paper's heading, the form's rules (the date range
  by a `now` argument) and body, a 404 from `GET /purchase-orders` read as an older server, and
  the prefill: unit, contains and cost from `last-lines`, else the variant's own units. The unit
  choices are the active units and the product's own base unit when retired, shown "(retired)"
  as `units.ts` does; a prefill naming any other retired unit is dropped for the next choice.
- `lib/dashboard/purchase-text.ts`: the copied text, for an ordered or closed purchase order
  only. Every text from data (business, supplier, product, label, unit, note) loses its
  direction controls (`DIRECTION_CONTROLS`, exported from `audit.ts`); markup stays the
  characters typed.
- `audit.ts`: seven sentences that name their record: "Added supplier Acme", "Changed supplier
  Acme", "Created purchase order 12", "Changed ...", "Ordered ...", "Closed ...", "Cancelled
  purchase order 12"; without the name or number (an older API) "a supplier", "a purchase
  order".

**PR B, members:**

- `stock/receiving/page.tsx` (what is to come, by expected date, Load more) with
  `_components/receive-dialog.tsx`: per line the outstanding quantity as the default, typed in
  the purchase unit or the base unit, PI12's `LotFields` where lots are on, with PI13's
  `LOT_HINT` under them ("A lot this product already has is found by its code and date."), and
  "Supplier's delivery receipt no. (optional)" for `reference`; before saving it states what
  will go into stock and any excess ("12 kg more than ordered").
- `lib/dashboard/receiving.ts`: the conversion, the default, the excess sentence, the body (each
  line with the `received` figure the dialog shows as `expectedReceived`), the progress
  sentence, and what a save does (`savePurchaseReceipt`; `saveReceipt` is PI12's, of a lot). One
  key per dialog, kept and renewed by decision 23 of PI11. A 422 on `lines[i].lotCode` or
  `lines[i].expiresOn` shows under that line's field.
- **What a 409 shows** is PI12's rule (its decision 23). The web never reads a figure or a
  meaning from the Problem's sentence; it re-reads `GET /receiving/{id}`, and what that answers
  decides, in this order:
  - 404: **over**. "This purchase order was cancelled." The list reloads.
  - closed: **over**. No form; "Purchase order 12 is now closed: nothing more can be received.
    If you pressed Save before, that receipt is below", with the receipts (who, when, how much).
    Closing the dialog reloads the list.
  - still ordered, and a `received` figure the dialog showed has moved (each line's figure
    compared with the one shown): **changed**. The dialog stays open with the typed values and
    the figures and receipts now, under "Received so far changed since you opened this, or an
    earlier save went through: check the receipts below before saving again". The next save
    sends the figures re-read, under a new key.
  - still ordered, and no figure moved: **a rule**. The dialog stays open with the typed values
    and shows the 409's own `problem.detail`, else "Could not save, try again" (`TRY_AGAIN`).
    That is where "This variant already has 50 lots with stock" and "Idempotency key already
    used" are read, each as the API wrote it; the "changed" sentence is never shown when
    nothing changed. A new key, as after any 409.
- This is the third copy of "409, read again, over, moved, else the rule's own sentence" (`save`
  in `stock-forms.ts`, `saveRun` in `production.ts`): the `refactor:` commit of this cycle makes
  it one function that the three call.
- The owner's detail page gains, all `noPrint`: received and outstanding per line, the receipts
  (who with the role, when, the reference, lots), and "Closed by Ana (staff)" through
  `auditActor`. The paper block does not change.
- `stock.ts` gains "8 on order" in the row's sentence and, in `historyLine`, "Received from
  `<supplier>`, purchase order 12", the supplier's name without its direction controls. The
  variant's page and the lot's page both render `historyLine` through `stock-history.tsx`, so
  the one change serves both.
- In `api-types.ts`, `onOrder`, and on `PurchaseOrderView` `progress`, `received`,
  `outstanding`, `receipts`, `closedByName` and `closedByRole`, are optional: PR A's API sends
  none, and the page then shows no received column, no receipts and no closed-by line.
- `e2e/fake-purchasing.mjs` beside `fake-stock.mjs`; `e2e-real/purchasing.spec.ts`.

### Version skew and rollback

| Running | On | What happens |
|---|---|---|
| PI13 API (rollback, or an old pod) | A's or B's schema | Starts and works. It ignores the new tables and columns; a business it creates starts at number 1 by default; a movement it writes names no receipt. A receipt's movement reads as an ordinary `received`. It does not refuse a unit change of a product on a purchase order: change none while it runs. Goods it receives by hand do not lower what is outstanding: after rolling forward, close those purchase orders instead of receiving them again. Note in `deploy/README.md`, pointer in `api/README.md` |
| A API | A's schema, B not yet out | Purchase orders are written, ordered, printed and closed. Goods are received by hand, as before; a purchase order whose goods came in that way is closed, not received again after B |
| A API (rollback of B, or A's pod while B rolls out) | B's schema | Starts and works on purchase orders as before; it shows no receipt and no received figure. Its close keeps receipts and stock. Its cancel of an order with a receipt is refused by B's trigger: a 500 "The request could not be completed", nothing changed; close it instead. Goods it receives by hand do not lower what is outstanding, as above. "Rolling back from the second part to the first" in `deploy/README.md` |
| B API | purchase orders ordered under A | Received as any other |
| New dashboard | PI13 API (or A's, for Receiving) | `GET /purchase-orders` or `GET /receiving` is 404: the tab says it is not available yet. On A's API the detail page shows no received figure, receipt or closed-by line, and the stock row no "on order" |
| Old dashboard | new API | Unaffected: no new field is required of it; a receipt's history line reads "Received". A's dashboard on B's API has no Receiving tab |

Nothing drifts across a rollback: a purchase order moves no stock, what is on order is worked
out, and an order with a receipt cannot be cancelled by either release. Keep both migration
files unchanged on `main` after a rollback.

### Where this departs from the outline, and why

- `SchemaNamingTest` forbids the table's name today; the outline does not say so.
- `audit_entry` needs two target columns; the outline's 1.1 lists none.
- The unit of a product on a purchase order is frozen (T15); not in the outline.
- `purchase_order` gains `total`, `idempotency_key` and `revision`; a line gains `fractional`,
  `base_unit_name` and `total`; a receipt line gains its unique index; `purchase_order` gains
  the trigger that keeps a received order from being cancelled.
- Editing a draft share-locks its products before the purchase order (the outline: the purchase
  order only), so the unit check cannot race it.
- A receipt that completes every line closes the order (the outline is silent).
- A receipt states what its screen showed as received (T13); not in the outline.
- Staff see a supplier's **name** on what they receive (the outline: "everything of suppliers"
  is the owner's). They cannot tell two deliveries apart without it.

### Docs

PR A: `api/README.md` (Purchasing section, the lock list with the corrected number in item 2,
the counts, the unit refusal), `deploy/README.md` (rollback note), `docs/agent-playbook.md` (a
`PI14` row; the buying side in Appendix A and the gap list), `docs/gap-analysis-vs-itemcount.md`
(the "Buying from suppliers" row), `web/e2e-real/README.md`. PR B: the README's receiving
paragraph and lock line, the deploy note's second half (B back to A, the cancel that is
refused), the playbook row.

## 4. Test list

"Stub" is the smallest signature that throws `UnsupportedOperationException`. A guard passes when
written; its commit body says so and shows the mutation that fails it. API tests pin `TestClock`.
The shop: Tocino (tracked; Pack, Case of 24), Longganisa by the kg (tracked, fractional), Puto
(untracked), and from PI13's `RecipeShop` Flour by the kg (not for sale, tracked); units Sack and
Case. Requests are built by a `PurchaseApi` helper, as `StockApi`, `LotApi` and `ProductionApi`
build theirs. A refusal test also shows the rightful call succeeding. Section 5 gives the cycle
of each row; no row needs behaviour of a later cycle, and none writes a status by SQL.

### PR A

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| R1 | `Status` wire names; `ordered`, `closed`, `cancelled` allow exactly the moves of section 3 and word every other as "This purchase order is now ..." | `domain/PurchaseRulesTest` (new) | stub |
| R2 | `quantity` (0, negative, 9999.001, a fourth decimal, a fraction of a whole unit); `contains` (0, 1001, 2 for the base unit); `cost` (negative, a third decimal, above the ceiling; 0 allowed); `lineTotal` rounds half up; `total` above the ceiling refused; `expected`: none, a year before and two years after today pass, a day beyond either and the year 10000 are refused | same | stub |
| M0 | A scratch schema at the previous version, holding a business, migrates: its `next_purchase_number` is 1; a business then inserted as the previous release does also gets 1 | `api/PurchaseMigrationTest` (new) | no migration |
| M1 | Refused by the database: a second active supplier of one name in other case (a retired one allowed); a number or a key twice in a tenant; an unknown status; an ordered purchase order with no supplier name; a variant twice on one purchase order; `contains` 0 and 1001; quantity 0; a negative cost; another tenant's supplier, variant or unit. `base_quantity` is quantity times contains; `revision` starts at 1 | `api/PurchaseSchemaTest` (new) | no table |
| M2 | `sales_order` holds the reseller's orders, `purchase_order` the supplier's, and nothing of `sales_order` keeps the old name | `api/SchemaNamingTest` (restated) | no `purchase_order` table |
| M3 | The mapped schema validates with the three entities | `api/SchemaValidationTest` | guard; mutation: map `PurchaseOrder.total` to a column the migration lacks |
| M4 | An audit entry may name a supplier or a purchase order of its tenant, and not another tenant's | `api/AuditSchemaTest` | no column |
| X1 | The two resources are `@Authenticated` and declare exactly their operations at `OWNER`; `AccessTable`, `AREAS`, `beforePi5()`, `OwnerAuthApiTest.NAMED` hold them (grows with each operation's cycle) | `api/ResourceStructureTest`, `AccessTable`, `OwnerAuthApiTest` | class missing |
| S1 | `POST /suppliers` answers 201 with every field, the mobile normalised; `GET /suppliers` lists by name | `api/SupplierApiTest` (new) | 404 |
| S2 | `PUT` replaces every field; retiring keeps the supplier; a retired name may be taken by a new supplier; restoring beside an active namesake is 409 | same | 404 |
| S3 | Each supplier row of "Inputs" is a 422 on its key, saves nothing and repeats no value; a NUL in each text is 422 | same, `api/NulCharacterApiTest` | 404 |
| S4 | An active supplier of the same name in other case is 409 on create and on rename | same | 201 |
| S5 | The 201st supplier is 409 | same | 201 |
| S6 | Create and update are in `GET /audit-log` with `supplierName`, the name as it is now; a changed name and a changed mobile are recorded as changed with no value, `active` with its values; an unchanged save records nothing | `api/AuditPurchaseApiTest` (new), `domain/AuditTest`, `AuditChangesTest` | no action |
| S7 | Creating, updating and refusing a supplier (a duplicate name; a bad mobile) put neither name, mobile, email nor address in the log | `api/PersonalDataLoggingTest` | guard once S4 is green; mutation: a logger line in `Suppliers` |
| S8 | No supplier operation of the contract takes a query parameter; the answers are `no-store` with no referrer | `api/OpenApiContractTest`, `SupplierApiTest` | guard; mutation: a `q` parameter on `GET /suppliers` |
| K1 | A holder holds the business; a create of a supplier waits, then is 409 for the name the holder took | `api/PurchaseConcurrencyTest` (new) | the create does not wait |
| P1 | `POST /purchase-orders`: 201, draft, number 1, revision 1, lines captured (product, label, unit, contains, base unit), `baseQuantity`, line totals and total, `supplierName` the supplier's name; a body that also sends `number`, `total`, `status`, `revision` and `supplierName` changes none; `purchase_order_created` in `GET /audit-log` with `purchaseOrderNumber` 1 and no field | `api/PurchaseOrderApiTest` (new), `AuditPurchaseApiTest` | 404 |
| P2 | Each purchase order row of "Inputs" is a 422 on its key or a 404, writes nothing, uses no number; a NUL in the note is 422. With the clock pinned: `expectedOn` a year before and two years after today pass; a day beyond either, `10000-01-01` and `+999999999-12-31` are 422 on `expectedOn`, not a 500 | same, `NulCharacterApiTest` | 404 |
| P5 | A not-for-sale product's variant can be on a line. A product on a retired base unit is bought by that unit (201); another retired unit, a retired variant and a retired supplier are 422 on their keys | same | 404 |
| P3 | The same key again answers 200 with the one purchase order, and the next new one is number 2, not 3. The same key with other figures (10 Sack, then 100) is 200 with the stored 10 and nothing changed. A missing or malformed key is 422 | same | a second purchase order |
| P4 | Numbers run 1, 2, 3 in one business and start at 1 in another; a refused create leaves the next number | same | guard once P1 is green; mutation: the number taken before the lines are checked |
| K2 | A holder holds the business (a placement); a create waits, then takes the next number; two creates at once get two numbers | `PurchaseConcurrencyTest` | the create does not wait |
| G1 | `GET /purchase-orders/{id}`: a draft's whole body; after the supplier is renamed, the draft shows the new name; an unknown id is 404 | `PurchaseOrderApiTest` | 404 for the known id |
| S9 | Retiring a supplier leaves its purchase order as it was, and the order still reads | `SupplierApiTest` | guard once G1 is green; mutation: `Suppliers.update` refuses to retire a supplier that has a purchase order |
| P7 | Order with the draft's revision: status, the supplier's name captured, who and when, `purchase_order_ordered` with its number in the audit log; `GET` then shows the captured name after the supplier and the product are renamed; ordering again is 409; a retired supplier is 409; a missing `revision` is 422 and another one (2 for a draft at 1) is 409 with nothing changed | `api/PurchaseOrderStatusApiTest` (new) | 404 |
| K4 | A holder holds the purchase order (an order); a second order waits, then is 409 | `PurchaseConcurrencyTest` | the second order does not wait |
| P9 | Close an ordered one: status, who and when, audit with the number; close a draft and close again are 409 | `PurchaseOrderStatusApiTest` | 404 |
| P8 | Cancel a draft and an ordered one: status, who and when, audit with the number; a cancelled draft reads with the supplier's current name; a cancelled one cannot be cancelled, ordered or closed (409), nor a closed one cancelled; its number is not reused | same | 404 |
| P10 | `GET /purchase-orders` pages newest first with `limit` and `after`; `status` filters each of the four; a draft's and a cancelled draft's row carries the supplier's current name; an unknown status and a bad `limit` are 422. Its cursor is tagged `po`: a cursor of `GET /products` (`p`), of `GET /resellers` (`r`, two parts) and of `GET /production-runs` (`r`, one part) is 422 here, and this list's cursor is 422 on each of those three | `api/PurchaseOrderListApiTest` (new), `PageParamsApiTest`, `StatusFilterApiTest`, `CursorsTest` | 404 |
| P6 | `PUT` on a draft replaces supplier, date, note and lines, captures again, recomputes the total and answers revision 2; ordering with revision 1 is then 409 and with 2 succeeds; on an ordered, closed or cancelled one `PUT` is 409 and nothing changes; `purchase_order_updated` with its number | `PurchaseOrderApiTest`, `AuditPurchaseApiTest` | 404 |
| K4e | A holder holds the purchase order (an order); an edit waits, then is 409 | `PurchaseConcurrencyTest` | the edit does not wait |
| K3e | A holder holds a product for writing (a save naming another unit); an edit that adds that product's variant to a draft waits, then the line is of the new unit, or the holder is refused: never both | same | the edit does not wait |
| P11 | `GET /suppliers/{id}/last-lines`: per variant the line of the newest ordered or closed purchase order; the lines of a draft, of a cancelled draft and of one ordered and then cancelled are not in it, and an older ordered one then answers | `PurchaseOrderListApiTest` | 404 |
| N1 | A product with no order line and no bigger selling unit, on a draft purchase order: `PUT /products/{id}` naming another unit is 409 "Unit cannot change once the product is on a purchase order" and nothing changes; the same save keeping the unit is 200; the earlier refusals keep their texts and order | `api/PurchaseUnitChangeApiTest` (new) | 200 |
| K3 | A holder holds a product for writing (a save naming another unit); a create naming its variant waits, then the holder's commit stands and the line is of the new unit, or the holder is refused: never both | `PurchaseConcurrencyTest` | the create does not wait |
| Z1 | Staff on each of the eleven: 403 before the body is read, for a known and an unknown id, and nothing changes (grows with each operation's cycle) | `api/StaffAccessApiTest` | 404 |
| Z2 | A removed staff member is 404 and no credential 401 on each | `StaffAccessApiTest`, `OwnerAuthApiTest` walk | guard; the body shows the calls succeed for the owner first |
| Z3 | No schema of an operation under `/api/order/{token}` has a property named `cost`, `supplier...` or `onOrder` | `api/OpenApiContractTest` | guard; mutation: `cost` on the reseller's order line view |
| I1 | Tenant B's owner on each of the eleven with A's supplier or purchase order id: 404, nothing read or written; B's purchase order naming A's supplier, variant or unit: 404; B's list, `last-lines` and audit log hold nothing of A (grows with each operation's cycle) | `api/PurchaseIsolationTest` (new) | 404 for the wrong reason: the operation is missing |
| W1 | Supplier form: each rule of the API, the body, an empty optional sent as absent | `web/lib/dashboard/suppliers.test.ts` (new) | no module |
| W2 | Line and order totals round as the API; "10 Sack of 25 kg = 250 kg"; a whole unit refuses a fraction | `web/lib/dashboard/purchase-orders.test.ts` (new) | no module |
| W3 | The form's rules (the date range at a fixed `now`) and body; the prefill from `last-lines`, else the variant's own unit; a product on a retired base unit is offered it as "(retired)", and a prefill naming another retired unit is dropped; the actions each status offers; `unchanged`: Order is offered for a form equal to the stored draft and not after one figure changes; the order's body carries the revision read; `sameDraft`: a 200 equal to what was sent opens the draft, a 200 that differs keeps the typed values with the "earlier press" notice and saves by `PUT`; the key is kept through a 422 and a 502; a 404 list read as an older server | same | no function |
| W4 | Seven audit sentences that name their record: "Changed supplier Acme", "Ordered purchase order 12"; without the name or number "a supplier", "a purchase order"; a supplier's contact reads "changed" with no value | `web/lib/dashboard/audit.test.ts` | no sentence |
| W5 | The copied text of an ordered and of a closed purchase order: number, dates, lines, total, note; a name with markup comes out as the characters typed, and one with a direction control without it; no stock, price, reseller or contact. The paper's heading: "DRAFT, not ordered", "CANCELLED", none for ordered and closed | `web/lib/dashboard/purchase-text.test.ts` (new), `purchase-orders.test.ts` | no module |
| S-W0 | `proxy.ts` still guards `/stock/:path*`; the new pages stay under the page limit and parse no input | `web/lib/dashboard/structure.test.ts` | guard; mutation: `Number(` in a new page |
| E1 | Fake API: the owner adds a supplier and drafts. A changed figure disables Order under "Save your changes first"; after Save, Order sends the revision. A create whose first answer is lost and whose figure is then changed shows the "earlier press" notice and saves the change by `PUT`. Ordered: Print and "Copy as text" appear; with `page.emulateMedia({ media: "print" })` the paper's number, supplier, lines, total and note are visible and the tabs, the back link and every button are hidden. A cancelled one in print is headed "CANCELLED" and offers no Print. A product named `<b>x</b>` shows as text; staff see neither tab and the notice at the address; at 390 px nothing scrolls sideways, in both fonts | `web/e2e/demo.spec.ts` | no screen |
| E2 | Real stack: supplier, draft, order, cancel; the audit log names the supplier and "purchase order 1" | `web/e2e-real/purchasing.spec.ts` (new) | no screen |

### PR B

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| R3 | `outstanding` never below 0; `Progress` for none, part, all and more; `received` keeps `ORDERED` while anything is outstanding, answers `CLOSED` when nothing is, and refuses every other status | `domain/PurchaseRulesTest` | stub |
| M5 | Refused by the database: a key twice in a tenant; a receipt line of 0; the same line and lot twice in a receipt, the code in other case included; another tenant's purchase order or line; `UPDATE`, `DELETE` and `TRUNCATE` of a receipt and of a line; a movement that names a receipt with a reason other than `received`, or another tenant's receipt | `api/ReceivingSchemaTest` (new) | no table |
| M6 | A scratch schema at A's version, with movements and a purchase order ordered under A, migrates; a movement inserted as the previous release does, naming no receipt, is accepted; the schema validates | `api/PurchaseMigrationTest`, `SchemaValidationTest` | no migration |
| M7 | As PR A's cancel writes it (`UPDATE purchase_order SET status = 'cancelled', closed_by_user_id, closed_at`): refused for an ordered purchase order with a receipt, the row unchanged; accepted for one with no receipt and for a draft. As PR A's close writes it, with a receipt: accepted | `ReceivingSchemaTest` | the update is accepted |
| X2 | `OwnerReceivingResource` is `@Authenticated` and declares exactly its operations at `MEMBER` (grows: two reads, then the receipt); only `StockLevels` constructs a movement, assigns `onHand` or names a movement's receipt (one place); nothing updates, deletes or truncates a receipt or its lines; `AuditTable` holds the receipt with `PURCHASE_RECEIPT` once it exists | `ResourceStructureTest`, `StockStructureTest`, `AuditCoverageTest` | class missing |
| V1 | `GET /receiving` lists ordered purchase orders only, by expected date, those with none last, then by number; pages with `limit` and `after` across the dated and the undated ones, so the 51st is reached; a bad `limit` is 422. Its cursor is tagged `rcv`: a dated and an undated cursor of this list are each 422 on `GET /resellers`, `GET /production-runs`, `GET /products` and `GET /purchase-orders`, and a cursor of each of those four is 422 here; a date part that is no day is 422 | `api/ReceivingApiTest` (new), `PageParamsApiTest`, `CursorsTest` | 404 |
| V2 | `GET /receiving/{id}` answers the lines in the base unit; the JSON has no key `cost`, `total`, `note`, `mobile`, `email`, `address` or `contactName`, called by staff and by the owner; a draft or a cancelled one is 404 | same | 404 |
| V3 | `GET /receiving/{id}` of a purchase order the owner closed answers it with status `closed` | same | 404 |
| C1 | Staff receive 100 of 250 kg ordered, `expectedReceived` 0: 201; a receipt with its reference; one `received` movement of 100 naming the receipt and the staff member; on hand up 100; outstanding 150; the order stays ordered, `progress` partly | same | 404 |
| C7 | Each receipt row of "Inputs" but the lot fields is a 422 on its key, writes nothing and repeats no value; a NUL in the reference is 422; a quantity that takes on hand above `MAX` is 422 on its line | same, `NulCharacterApiTest` | 404 |
| C9 | A receipt on a draft, a closed and a cancelled purchase order is 409 and writes nothing | same | 404 |
| C11 | A line id of another purchase order of the same business, and of another tenant, is 404 and writes nothing | `ReceivingApiTest`, `PurchaseIsolationTest` | 404 for the wrong reason |
| K5 | A holder holds the purchase order (a close): a receipt waits, holding no level meanwhile (a `SKIP LOCKED` probe by the holder takes the level), then is 409 and moves nothing. The other way round: a close waits for a receipt, then closes with the receipt kept | `api/ReceivingConcurrencyTest` (new) | the receipt does not wait |
| C4 | A line of an untracked product is recorded and counted as received, and writes no movement; tracking started later starts from its own count | `ReceivingApiTest` | a movement is written |
| K8 | A holder holds the product for writing (tracking being stopped): a receipt waits, then records its line and writes no movement | `ReceivingConcurrencyTest` | the receipt does not wait |
| C12 | 250 kg ordered and 100 received. A receipt of 250 that still says `expectedReceived` 0 is 409 "Goods were received meanwhile": no receipt, no movement, on hand unchanged. The same with `expectedReceived` 100 is 201 | `ReceivingApiTest` | 201 |
| K9 | A holder holds the purchase order (a receipt of 100): a second receipt opened on the same figures waits, then is 409 and moves nothing | `ReceivingConcurrencyTest` | guard once C12 is green; mutation: what is received is read before the purchase order is locked |
| C8 | The same key and content again: 200, one receipt, stock moved once, also after the owner closed the order, and also with the lines in another order, 100 sent as 100.000 and a padded reference. The same key with another quantity, reference or purchase order: 409 with no data | `ReceivingApiTest` | a second receipt |
| K6 | Two receipts with one key at once: one 201, one 200, stock moved once | `ReceivingConcurrencyTest` | moved twice |
| C2 | Receiving the rest closes it; the owner's view answers the receiver as `closedByName` with `closedByRole` staff, and the time; `GET /receiving` no longer lists it and `GET /receiving/{id}` answers it closed with both receipts; a replay of the closing receipt is 200; the audit log gains nothing | `ReceivingApiTest`, `PurchaseOrderStatusApiTest` | still ordered |
| C3 | More than ordered is accepted, moves stock by what was typed, and shows outstanding 0, not below | `ReceivingApiTest` | guard once C2 is green; mutation: a cap at the ordered quantity |
| C5 | Lots on: a line with neither code nor expiry is 422 on `lines[i].lotCode`; two lines of one item with two expiries make two lots with their quantities and two movements, each naming its lot and the receipt; a line into the code and date of a lot the variant has adds to that lot; lots off, or untracked, with a code or with an expiry is 422 on the field sent; a code above 40 and a NUL in it are 422 on `lines[i].lotCode`; with the clock pinned, an expiry of 1999-12-31, of a day past ten years from today and of the year 10000 is 422 on `lines[i].expiresOn`; a retry that differs only in the case of the lot code replays | `api/ReceivingLotApiTest` (new), `NulCharacterApiTest` | no lot |
| C13 | Tocino with lots on and 50 lots holding stock (set up as PI13's B37 does): a receipt whose line would open a 51st is 409 with "This variant already has 50 lots with stock" and writes no receipt, receipt line, lot or movement, and received and on hand stay; so is one whose second line would, with nothing of its first line kept; the same receipt with the code and date of one of the 50 is 201 | `ReceivingLotApiTest` | guard once C5 is green; mutation: `Receiving` puts the line with the goods in no lot (`move`) when the cap is met |
| C6 | Flour, not for sale, is received and its on hand rises | `ReceivingApiTest` | guard once C1 is green; mutation: `Receiving` filters on an active selling unit |
| K7 | A receipt takes its levels by ascending id whatever the order of its lines: a holder holds the level of the lower id; a receipt that names the variant of the higher id first waits and holds neither (the holder's `SKIP LOCKED` probe takes the level of the higher id); released, it finishes and both are on hand. On the pattern of `StockConcurrencyTest.aDeliveryHoldsTheLevelsByAscendingIdWhateverTheOrderOfItsLines`, so a receipt and a delivery of the same variants cannot hold one level each | `ReceivingConcurrencyTest` | guard; mutation: `Receiving` takes the levels one at a time in the order its lines are named, not through `StockLevels.held` |
| R4 | `cancelled(current, anyReceived)`: from `ORDERED` with a receipt it refuses with "Goods were received: close it instead"; without one, and from `DRAFT`, it answers `CANCELLED` | `domain/PurchaseRulesTest` | stub of the new signature |
| C10 | Cancel after a receipt is 409 "Goods were received: close it instead", not the trigger's 500; close short keeps the receipt and the stock; the owner's view shows received, outstanding and the receipts | `PurchaseOrderStatusApiTest` | 500 |
| H1 | A variant's history shows the receipt's movement with the purchase order's id and number and the supplier's name; a by-hand `received` shows none; the lot's trace (`GET /lots/{lotId}/movements`) shows the same three on the receipt's movement, and none on a run's | `api/StockListApiTest`, `api/LotTraceApiTest` | the fields are absent |
| O1 | `onOrder` on `GET /stock` and `GET /products/{id}/stock`: the outstanding base quantity of ordered purchase orders; a draft, a closed and a cancelled one count nothing; an over-received line counts 0; another tenant's count nothing; `low` does not change | `api/StockOnOrderApiTest` (new), `PurchaseIsolationTest` | the field is absent |
| Z4 | Staff may call each of the three; a removed staff member is 404, no credential 401; a receipt's actor shows with the role (grows: the reads, then the receipt) | `StaffAccessApiTest`, `OwnerAuthApiTest` walk | 404 |
| I2 | Tenant B on each of the three with A's purchase order id: 404, nothing read or written; B's receiving list holds nothing of A (grows: the reads, then the receipt). B receives with a key A received with: 201, A's rows unchanged | `PurchaseIsolationTest` | 404 for the wrong reason |
| W6 | Outstanding as the default; purchase units to base and back ("6 Sack = 150 kg"); the body in the base unit with the shown `received` as `expectedReceived`; lot fields only where lots are on; the progress sentence | `web/lib/dashboard/receiving.test.ts` (new) | no module |
| W7 | The sentence before saving states what goes into stock and any excess. A save: 201 is saved; a 409 re-read as ordered with a `received` figure moved is "changed", with the figures now, and the next body sends them under a new key; a 409 re-read as ordered with **no figure moved** shows the Problem's own sentence ("This variant already has 50 lots with stock"), never the "changed" sentence, keeps what was typed and takes a new key, and with no `detail` shows "Could not save, try again"; re-read as closed is "over" with the receipts; re-read as 404 is "over", cancelled; the key is kept through a 422 and a 502; a 422 on `lines[1].lotCode` shows under the second line's code | same | no function |
| W8 | "8 on order" in a stock row; "Received from Acme, purchase order 12" in a history line, a direction control in the supplier's name removed; "Received" without a receipt | `web/lib/dashboard/stock.test.ts` | no sentence |
| W9 | A `PurchaseOrderView` without `progress`, `received`, `outstanding`, `receipts` and who closed it (PR A's API) yields no received column, no receipts and no closed-by line; a stock row without `onOrder` no sentence | `web/lib/dashboard/purchase-orders.test.ts`, `stock.test.ts` | no function |
| E3 | Fake API: staff open Receiving, receive part, see the rest outstanding, receive more than the rest after the notice, and the order leaves the list. A 409 where figures moved shows the figures now and saves on the next press. A 409 for a 51st lot, with no figure moved, shows "This variant already has 50 lots with stock" and not the "changed" sentence, keeps what was typed, and the same goods saved into the code and date of a lot the variant has go through. A 409 because the order closed meanwhile shows "now closed" with the receipt and no form, and the list reloads. The owner's page shows the receipts and who closed it; in print, with a receipt present, the paper is as in E1 and the received figures, the receipts, the closed-by line, the tabs and the buttons are hidden | `web/e2e/demo.spec.ts` | no screen |
| E4 | Real stack: order, receive in two parts with a lot, the stock and the history show it, the order closes | `web/e2e-real/purchasing.spec.ts` | no screen |

## 5. Commit sequence

Each step is `test:` → `feat:` → `refactor:` (or the `feat:` body says there is nothing to
clean).
The full API suite runs after every green commit that touches `api/`. A step's tests need only
that step and the ones before it. X1, Z1 and I1 (PR A) and X2, Z4 and I2 (PR B) gain the cases
of an operation in the step that adds it.

PR A:

1. `docs: plan suppliers and purchase orders` (this file, alone).
2. Rules: R1, R2 → `PurchaseRules`.
3. Schema: M0, M1, M2, M4 red, M3 guard → the migration, the entities,
   `Business.nextPurchaseNumber`, `Audit.Kind`, `Target`, the two columns.
4. Suppliers, create and list: S1 → `Suppliers`, `PurchaseLists`, `OwnerSupplierResource`,
   `PurchaseViews`, `PurchaseInputs`, OpenAPI.
5. Suppliers, edit and bounds: S2 to S5, K1 → `Suppliers.update`, the cap, the name.
6. Suppliers, the record and the log: S6 → the audit actions and fields, the join and
   `supplierName` in `AuditLists`; then S7, S8 as guards.
7. Create a purchase order: P1, P2, P5 → `PurchaseOrders.create`, `LineCapture.purchased`,
   `OwnerPurchaseOrderResource`, the join and `purchaseOrderNumber` in `AuditLists`, README lock
   target.
8. The key and the number: P3, K2 → the lookup under the business lock; P4 as a guard.
9. Read one: G1 → `PurchaseLists.one`; S9 as a guard.
10. Order: P7, K4 → `PurchaseOrders.order`, the revision.
11. Close: P9 → `PurchaseOrders.close`.
12. Cancel: P8 → `PurchaseOrders.cancel`.
13. List: P10 → `PurchaseLists.page`, `Cursors.PURCHASE_ORDERS` (`po`), `Paging.PurchaseKey`.
14. Edit a draft: P6, K4e, K3e → `PurchaseOrders.edit`.
15. Last lines: P11 → `PurchaseLists.lastLines`.
16. The unit: N1, K3 → the refusal in `Catalog.checkUnitChange`, the OpenAPI description.
17. Access: Z2, Z3 → guards.
18. Web logic: W1 to W5, S-W0 → the three modules, `audit.ts`, `api-types.ts`, `api.ts`.
19. Screens: E1 → the pages, the form, the paper, the dialog, the tabs, the fake API. Real
    stack: E2.
20. `docs:` READMEs, deploy note, gap analysis, playbook.

PR B:

1. Rules: R3 → `outstanding`, `Progress`, `received`.
2. Schema: M5, M6, M7 → the migration with its trigger, the two entities,
   `StockMovement.purchaseReceiptId`.
3. Reading what is to come: V1, V2, V3 → `PurchaseLists`, `OwnerReceivingResource` with its two
   reads, `Cursors.RECEIVING` (`rcv`), `Paging.ReceivingKey`.
4. Receive: C1, C7, C9, C11, K5 → `Receiving.receive` in the order of section 3 (the purchase
   order's lock, the status, the lines, the quantities, the levels through `StockLevels.held`,
   then the clock), `purchaseReceiptId` on `StockLevels.Change` with `Change.received`, written
   through `StockLevels.move`, the third operation, README lock line. `expectedReceived` is
   validated and not yet compared; the input has no lot field yet.
5. Untracked products: C4 → a movement only for a product tracked now. Then K8 → the shared
   lock on the products.
6. What the screen showed: C12 → the comparison under the lock; K9 as a guard.
7. The key: C8, K6 → the lookup under the purchase order's lock, the same content.
8. Closing by receipt: C2 → `PurchaseRules.received` applied, who closed it on the owner's
   view; C3 as a guard.
9. Lots: C5 → the lot fields of the input; after the clock, `LotRules.identity` answered on
   `lines[i].lotCode`; a line with lots on through `StockLots.named` then `StockLevels.moveLot`,
   one with lots off through `move` as before. C13 (the cap is `moveLot`'s), C6 and K7 as
   guards.
10. After a receipt: R4, C10 → `cancelled(current, anyReceived)`, cancel reads what is
    received; the owner's view gains the figures and the receipts.
11. History and trace: H1 → `PurchaseLists.sources`, called once, from `MovementLists.page(...)`,
    which the history and the lot's trace both read; the three fields on `Results.StockMovement`
    and `Views.StockMovement`.
12. On order: O1 → `PurchaseLists.onOrder`, called once, from `StockLists.rows`; `onOrder` on
    `Results.StockRow` and `Views.StockRow`.
13. Web logic: W6 to W9; its `refactor:` makes the three copies of what a 409 does one
    function. Screens: E3. Real stack: E4.
14. `docs:` README, deploy note, playbook.

## 6. Decisions

### Decided here by Claude under Jason's delegation of 2026-12-30; Jason can overrule each

1. **A supplier is a name, a contact person, a mobile, an email, an address and a note.** Enough
   to call them and to head the paper; anything richer (terms, tax id, price list) has no screen
   that uses it.
2. **Only the owner sees or changes suppliers.** Their contact details are personal data, and
   PD5 gives the owner what costs money. Staff see a supplier's name on what they receive and
   nothing else. Contact details are recorded in the audit log as changed, with no value, are
   never logged, and no address carries them: suppliers are found by id, with no search.
3. **The mobile is a Philippine mobile when given; the email a plain address.** They reuse two
   tested validators. A landline goes in the note until a wholesaler asks.
4. **Four stored statuses: draft, ordered, closed, cancelled.** "Partly received" is worked out
   from receipts, so it cannot disagree with them (research: one list of statuses multiplies
   combinations).
5. **A line is bought in one of the business's units, with what it contains typed on the line**
   (a Sack of 25 kg), prefilled from the variant's own units or the supplier's last order. The
   same unit holds different amounts of different goods (research, Zoho), and an ingredient has
   no selling unit to borrow from. A product that stays on a retired base unit is still bought
   by it, as `Catalog.unit` lets it be saved by it; no other retired unit is accepted.
6. **The cost is per purchase unit, 0 or more, never rounded; a line total rounds half up and
   the order total is their sum** (ADR 0017). 0 is allowed for goods given free. Nothing else is
   costed: no last cost on the product, no average, no valuation. ADR 0023 leaves valuation
   undecided, and the roadmap row asks for none.
7. **Nothing changes after it is ordered.** Cancel it while nothing is received, or close it and
   make another. county sends nothing, so the paper the supplier holds must be the one on screen
   (research: "the vendor might fulfil the older unchanged order").
8. **Lines are captured when the draft is saved, not again when it is ordered, and ordering
   names the draft's revision.** An ordered purchase order cannot be edited, so ordering lines
   other than the ones on screen costs a cancel and a new order. Two controls make "the owner
   orders what the screen showed" true: the web offers Order only for a form equal to the stored
   draft, and the API refuses an order whose revision is not the stored one, which covers a
   second window. A total was not used as the token: two drafts can have one total. An edit from
   a stale window still overwrites a draft (last save wins); that is visible before ordering and
   costs nothing.
9. **More than was ordered is received as typed, but never blindly.** The goods are on the
   floor, and a refusal invites a made-up adjustment (research: Shopify allows it). The dialog
   states the excess before saving, and the receipt carries what the dialog showed as received:
   if someone else received meanwhile, it is refused and shows the figures now, as ADR 0023 does
   for a count (`expectedOnHand`). Without that, two people receiving one pallet would double
   stock with no sign, and a receipt cannot be reversed. Less is simply a part.
10. **A receipt that leaves nothing outstanding closes the order; the owner closes one short.**
    The receiving list then holds only what is still to come, with no chore. A weighed delivery
    that arrives a little under stays open until the owner closes it; the list is paged, so old
    open orders never hide a new one.
11. **A receipt is never edited or reversed** (outline 1.2). A slip in stock is put right by a
    count or a write-off, which the history shows beside the receipt; the order's received
    figure stays as entered. Residual: a mistyped receipt can close an order early, and what
    still arrives is then received by hand.
12. **A purchase order is cancelled only while nothing is received.** Otherwise it is closed:
    stock that came in stays, with its record. The database refuses it too, so PR A's release
    running on PR B's schema cannot do it; its owner then sees a plain failure and closes the
    order instead. Accepting such a cancel and showing "cancelled, with receipts" was the
    alternative; it would leave on-hand stock tied to an order that says nothing came.
13. **Receiving is in the base unit.** A broken sack and a weighed delivery can be recorded; the
    screen converts from the purchase unit.
14. **A line of an untracked product is received on paper only.** PI11's rule for a delivery: a
    movement is written only for a product tracked then.
15. **Staff receive and never see a cost** (outline 2.8; research: Shopify separates cost
    viewing). Receiving is daily work; the receiving views carry no cost, total or note, since a
    note may quote a price. Staff can read an ordered purchase order's quantities and, by its
    id, a closed one's: after a refusal the dialog must be able to say "now closed, and this is
    the receipt that was saved". A draft's and a cancelled one's are never theirs.
16. **What the supplier gets is the printed page or text copied for a chat.** No sending from
    county, no PDF library, no new dependency. Only the paper block prints; receipts, received
    figures and who did what stay inside the business. The note is labelled as the supplier's.
17. **Numbered per business from 1, under the business lock, as quotes are; shown as "PO 12".**
    A cancelled number is not reused. A sequence would leave gaps on a rollback (research).
18. **No suggested quantities.** The roadmap row does not ask. "On order" beside the low mark is
    the one figure built, so that low stock already ordered is not ordered twice; low itself
    stays on available (ADR 0023 Decision 8).
19. **Owner actions are in the audit log, naming the supplier or the purchase order's number,
    with no cost and no field; a receipt is not, because it names its own user**, as a movement
    and an order event do. When a receipt closes an order, the owner's page says who closed it,
    with the role.
20. **Creating takes an idempotency key; a replay answers 200 with the purchase order as it is
    now, and the web says so when that is not what was typed.** The API does not compare the
    body: the draft may have been edited since, so a comparison would refuse an honest retry,
    and storing the first body only to compare it is more than a draft needs. 200 is not 201:
    the API never reports the later figures as saved, and the web compares, keeps what was typed
    and saves it by `PUT`. A receipt, which cannot be edited, follows ADR 0023 Decision 3
    exactly: other content under a spent key is 409.
21. **No purchasing export.** Outline 2.10; nothing reads one.
22. **A product on a purchase order keeps its base unit**, draft included: the line's `contains`
    is in that unit.
23. **Two pull requests and two migrations**, the paper then receiving: each is useful and safe
    alone, and PR A's release keeps working on PR B's schema.
24. **The expected date is from one year before today to two years after.** A past date is
    allowed, for an order agreed earlier and written down now; two years ahead is the limit
    `BlackoutDates` already uses. Anything else, a five-digit year included, is a keyed 422. A
    receipt's expiry keeps PI12's own range (2000-01-01 to ten years ahead).
25. **Print and copy are offered for an ordered or a closed purchase order, not a cancelled
    one.** A closed order's paper is still what was agreed. A cancellation is told to the
    supplier in the owner's own words; a page printed from the browser's menu is headed
    "CANCELLED", or "DRAFT, not ordered", so it cannot read as live.
26. **`last-lines` reads ordered and closed purchase orders only.** A cancelled order was taken
    back, perhaps because of the very cost or unit on it, so it does not prefill the next one.

### Decided at the refresh of 2026-12-30, also by Claude under the delegation

No earlier decision changed. Each of these settles how a decision above meets the code as built.

27. **A receipt that would open a 51st lot with stock is refused whole (409), with PI12's
    sentence.** The cap bounds every pick of a delivery and a run, and it has one writer,
    `StockLevels.moveLot`; a receipt that passed it would undo it for all. The goods are still
    received: into the code and date of a lot that holds stock, or after a lot is counted to 0.
    This is the one case where goods on the floor are refused (decision 9 stands otherwise).
    Overrule only together with PI12's cap and PI13's decision 23.
28. **A 409 on a purchase order that is still ordered shows the API's own sentence unless a
    received figure the dialog showed has moved** (PI12 decision 23). The first draft read every
    such 409 as "received so far changed", which is false for the cap and for a spent key, and
    each press would have repeated it under a new key. Overrule by giving the dialog a sentence
    of its own per refusal; it would then have to tell them apart by their text.
29. **A receipt reads the clock once, after the levels and before the lot rules** (PI12 decision
    28, as a run does). The first draft checked the expiry's bound of ten years before the clock
    was read. Every rule that needs no clock still runs before the levels are taken. Overrule
    only together with PI12's.
30. **The two new cursors are tagged `po` and `rcv`.** A cursor of another list must be 422, and
    `p` and `r` are in use; a dated receiving cursor under `r` would have been a valid reseller
    cursor. Any tag no list has would do.
31. **A lot's code is answered on `lines[i].lotCode` and its date on `lines[i].expiresOn`; a
    line of a product without lots that carries either is 422 on the field sent, "Lots are not
    tracked for this product".** The sentence is the one PI12 and PI13 already use, in place of
    the first draft's "This product does not track lots": one text for one refusal.
32. **A replayed receipt compares the lot code with case ignored** (decision kept from "The same
    content"). PI13 as built compares a run's code as typed, so "a1" under the key of "A1" is a
    409 there and a replay here. They differ on purpose: a receipt's lines are unique by
    `lower(lot_code)`, so "a1" and "A1" are one lot line of one receipt, and a run stores one
    code. The web resends a body unchanged, so no user meets the difference. Overrule by
    comparing as typed, as PI13 does; test C5's last case then expects 409.

### Open for Jason (does not block the build)

- Should a supplier take a landline or a foreign number (decision 3)?
- Should a full receipt close the order by itself (decision 10), or only the owner?
- Is "no reversal of a receipt" acceptable for a first release (decision 11)?
- Should staff see the supplier's name on Receiving (decision 15), or only the number?
- Should a cancelled purchase order have a paper of its own to send the supplier (decision 25)?
- Does a Philippine purchase order need any wording for tax purposes? The research could not
  confirm it; ask an accountant before a supplier relies on the printed page.
- ADR 0023 Decision 9 calls `stock_level` the fourth added target; it becomes the fifth. A line
  in the next stock ADR can say so.
- A receipt is refused for a 51st lot with stock (decision 27), as a run is: say if the cap of
  50 should be higher, or if received goods should be allowed past it.

## 7. Playbook row

`PI14 | Suppliers and purchase orders (parity increment 14): suppliers, purchase orders drafted,
ordered, closed and cancelled, receipts into stock in parts and by lot, "on order" on the stock
list | accepted as parity increment 14 by ADR 0020 | two pull requests, this plan | PI13`.

## 8. Refreshed on 2026-12-30

Read: `CLAUDE.md`, the plans of SF2, PI12, UI5, SF3 and PI13, and the code on `pi13-recipes-b`
(`8caa3b8`). No build or test was run.

Confirmed as written: the two pull requests and their order; the schema of both migrations but
for the index below; the lock order and `purchase_order` before `stock_level`; the 14
operations and their levels; the audit hook (PI6 is in the base: seven recorded rows, one
unrecorded with its reason); every decision of section 6.

Changed, with the reason:

- Migrations are `V25__purchasing.sql` and `V26__purchase_receipts.sql` (the base ends at V24).
- Branches are `pi14-suppliers-and-purchase-orders-a` and `-b`.
- Pinned counts are the real ones (section 3, "Pinned tables").
- V26 gains the unique index of a receipt's movements, as V22 and V24 have for a delivery and a
  run.
- Names as built: `moveLot` (not `intoLot`), `StockLots.named`, `MovementLists`, `StockTabs`,
  `LotFields`, `historyLine`, `LotTraceApiTest`, `DayDeserializer`; `Stock` is 226 lines and
  `Views` 882.

The five points of the review of the plans read together, each held and settled:

1. **PI12's cap.** Held. Receive step 9, T24, decision 27 and 28, test C13 (the API, on the
   pattern of PI13's B37), W7 and E3 (the web shows the 409's own sentence when no received
   figure moved), and the 409 in the OpenAPI text.
2. **The clock and the lot rules.** Held. Receive is ordered key, status, lines,
   `expectedReceived`, quantities, levels, the clock, then the lot rules and the writes
   (decision 29).
3. **Where the reads go.** Held. `MovementLists.page(...)` calls `sources` once, for the history
   and the trace; `StockLists` gains only the `onOrder` call; `LotLists` is not touched
   (section 3 `persistence`, Hooks, PR B commits 11 and 12).
4. **The put-in call.** Held. A line with lots on goes through `StockLots.named` then
   `StockLevels.moveLot`, one with lots off through `move`; the receipt id is a field of
   `StockLevels.Change` beside the order and the run; `identity`'s refusal on `code` is
   answered on `lines[i].lotCode` (Receive steps 6 and 8, PR B commits 4 and 9, decision 31).
5. **The cursors.** Held. `po` and `rcv`, which no list uses; P10 and V1 assert that each list
   refuses the others' cursors, the reseller list's included (decision 30).
