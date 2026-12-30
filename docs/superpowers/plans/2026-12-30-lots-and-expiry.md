# Plan: lots and expiry

Date: 2026-12-30. Work item: `PI12`, parity increment 12 of
`county-architecture/design/2026-12-01-itemcount-parity-roadmap.md` (ADR 0020). No playbook row
exists yet; section 7 adds one.
Governing: ADR 0009 (the previous release works on the new schema), 0012 (orders are immutable),
0013 and 0015 (lock order), 0017 (quantities), 0021 PD5 and PD6, 0022 (a level per operation),
0023 (stock on hand; its Consequences name this increment), and the second phase 2 outline
(`phase-2-second-outline.md`, sections 1, 2.1, 2.2, 2.6 to 2.9, 3). Evidence, not instruction:
`research/lots.md`.

Written against main at `577afa4`, then **refreshed on 2026-12-30, just before the build**, against
`sf2-long-words-on-phones` at `28a56f9`, the base of `pi12-lots-and-expiry-a` (last migration
`V21__stock_on_hand.sql`; SF2 added none). Planning only: nothing was built or run. Section 8 says
what the refresh confirmed and what it changed; no decision of section 6 changed.
Every decision marked **(C)** is decided by Claude under Jason's delegation of 2026-12-30 ("take
over, decide for me from this point moving forward. use context.dev to help decide in case you
need me."), not by Jason; section 6 gives each reason so that he can overrule it.

**This item needs a new ADR accepted before PR A merges.** It changes ADR 0023 in Decision 1 ("no
... lots"), Decision 2 and PD6 (what "available" is), Decision 3 (one `delivered` movement per
variant; adding by variant; the below-zero rule; the reasons only the system writes; what a spent
key matches) and Decision 4 (stock tracking can always stop). The draft, status proposed, is
`adr/0025-lots-and-expiry.md` (0024 is PI15's), which lists each line. It is not in
`county-architecture` yet (its ADRs end at 0023, accepted): the session that publishes adds it, and
this build edits no ADR. Nothing in it weakens tenant isolation, authentication, validation or
secrets handling.

**Two pull requests**, stacked on SF2, each leaving `main` working, **each its own release**:

- **PR A, `pi12-lots-and-expiry-a`: lots on the shelf.** The migration; an unknown stored reason
  no longer fails the history; lot tracking on (and off while the lots are empty); goods in name a
  lot; a variant's lots; write off and count per lot; delivery takes first-expiry-first-out; the
  lot in the history; the lots table and its dialogs. After A an owner turns lots on for a product,
  staff receive into lots, and deliveries empty the oldest first. About 18 cycles.
- **PR B, `pi12-lots-and-expiry-b`: sorting, expiry and recall.** Sort goods on hand into a lot;
  stopping lot tracking empties the lots; expired goods leave "available"; the expiring list; a
  lot's trace; the lots a delivered order took; the owner corrects a lot; Stock enters the app bar
  with its tabs. No migration. About 15 cycles.

A before B, and never in one deploy: B writes the reason `lotted`, and only A's release (not
PI11's) reads a history that holds it (see "Where the outline is wrong", 1). Between A and B expired
goods still count as available, exactly as today; A's screens mark them expired and say no more.

## 1. Scope and non-goals

Source. Roadmap row 12: "Lots and expiry: lots with expiry, first-expiry-first-out, expiring-soon
list" (M, needs 11). ADR 0023, Consequences: "12 (lots and expiry): `stock_lot` under
`stock_level`; `on_hand` stays the total; a movement gains a lot; first-expiry-first-out is chosen
by the one writer at delivery." Appendix A, Stock: "lots with expiry" (shape only).

In scope:

- A switch per product, on top of stock tracking: `product.lots_tracked`.
- A lot under a variant's level: a code, an expiry date, or both; its own on hand.
- "Without a lot" is on hand less the lots: worked out, never stored, may be negative.
- Goods in by hand (`received`, `returned`) name a lot when lots are on. Goods already on hand
  start without a lot and are sorted into one (B).
- Write off from one lot; count one lot. The existing adjust and count keep working (section 3).
- Delivery takes lots first-expiry-first-out, skips expired ones, and puts the rest on "without a
  lot". It is still never refused.
- B: expired goods are not available (list, low flag, placement, acceptance); the expiring list
  (7, 30, 60 or 90 days); a lot's page (where it came from, who received it); the lots of a
  delivered order; the owner corrects a mistyped code or date.

Non-goals (YAGNI; outline section 4): choosing or changing lots at delivery; a lot kept on a
placed order (ADR 0012: the order is not edited, and committed stays per variant); best-before,
removal, alert and manufacturing dates; shelf life that fills in an expiry; generated lot numbers;
automatic write-off; expiry notices (increment 19); a stored "days" setting; merging lots; an
`expired` reason (`spoiled` serves); lots, expiry or any new field on the reseller's page;
availability judged by the delivery date; a lot or stock export; an opening-stock import; cost per
lot; barcodes; reversing a movement; rate limiting in the API; any new runtime dependency.

## 2. Threat model

**Assets.** Lot codes, expiry dates and per-lot quantities of a tenant; the ledger that says which
lot went to which reseller (the recall record); "available", which must not promise expired goods.

**Actors.** Owner; staff member; removed staff member; reseller holding a link; anonymous caller;
owner or staff of another tenant.

**Entry points.** The twelve new member and owner operations (section 3); the changed
`POST /stock/{variantId}/adjustments`, `POST /products/{id}/stock-tracking/stop` and deliver;
placement and quote acceptance through a link (B, the new "available").

| # | Abuse case | Control | Test |
|---|---|---|---|
| T1 | A reseller reads a lot, an expiry or how much is expired | Nothing under `/api/order/{token}` gains an operation or a field. The lots of an order are their own member operation, not a field of the order view. A refusal keeps ADR 0023's four sentences and never says "expired" | RS1, RS2 |
| T2 | A reseller orders, or accepts a quote for, goods that only expired stock could fill | B: available = on hand − expired − committed, read after the levels are locked | AV3, AV4 |
| T3 | The system ships expired goods | The pick leaves out expired lots; one `domain` function decides "expired" everywhere | R2, D3 |
| T4 | A staff member makes expired goods good again by changing a lot's date | Correcting a lot is owner only (403 before the body is read). The audit entry always holds the lot's code and date before and after, changed or not, so it says which lot | Z3, U1 |
| T5 | A staff member turns lot tracking on or off | Owner only | Z1 |
| T6 | A staff member receives into a lot with a later date, or counts an expired lot to 0 and receives it again | Accepted, as ADR 0023 accepts adjusting: daily work. Every movement names who, when, which lot; movements are append-only | G1, H1 (the lot and the actor in the history) |
| T7 | A removed staff member, a link token or no credential calls a lot operation | 404, 401 and 401, as on every member operation | Z2, Z3, RS2 |
| T8 | Another tenant's caller names this tenant's lot, variant, product or order | Tenant from the membership; every id looked up inside it; 404 with no figure; composite foreign keys | I1, I2, M3 |
| T9 | A double tap receives, writes off, counts or sorts twice; a spent key is sent again with a corrected figure, or on another lot | An idempotency key per request, read under the level's lock before any other refusal: same content replays, anything else is 409 with no data | G4, W3, C3, N3, K5 |
| T10 | A lot count overwrites a delivery made since the screen loaded | The count carries the lot's on hand it saw; stale is 409 with nothing written | C2, K3 |
| T11 | More is written off or sorted than the bucket holds, hiding a shortage in another bucket | A write-off or a sort names its bucket and cannot overdraw it (422). Only a delivery and a count of the variant can leave "without a lot" below 0, and the screen then says how much is short | W2, V2, N2, V3 |
| T12 | A delivery racing a receipt, a lot count, a sort or the lot switch; two deliveries of one lot | `stock_lot` is read and written only under its level's lock; the levels keep their order (ADR 0023); pairs on real locks | K1 to K7 |
| T13 | An unbounded or malformed code, date, quantity, reason, note or `days` | Typed inputs, explicit bounds, enums; 422 with the errors map; no answer repeats the input | G3, W2, C4, N2, U3, Q3 |
| T14 | A request states today's date, that a lot is expired, an actor or a tenant | Never read from a request: the date is the injected clock's in Manila | R1, AV1 |
| T15 | One code typed as `a1`, `A1` and `A1 ` makes three lots, splitting a recall | Trimmed of every space nobody sees (section 9, 3); found by level, `lower(code)` and expiry, in SQL with the function the unique index uses, never Java's lower-casing | G2, M1 |
| T16 | Thousands of lots make every delivery of a variant slow | At most 50 lots with stock per variant: the one writer refuses (409) any change that takes a lot from 0 to above 0 when 50 hold stock, whichever operation asks; the pick reads only lots with stock | G5, N3 |
| T17 | A lot or a movement is removed or rewritten to hide where goods went | Movements are append-only; a lot is never deleted (its movements reference it) and its on hand is assigned only by the one writer; a correction is audited | M2, X2, U1 |
| T18 | The previous release delivers, counts or receives without knowing lots, and the figures stop adding up | "Without a lot" is worked out, so its movements (no lot) keep every sum true; its history never meets a reason it does not know | P1, P2, F1 |
| T19 | A lot code holding markup or a formula reaches a page or a file | The dashboard renders text through React only; no HTML is built and no file gains a lot column | W1, WA1 |
| T20 | Stopping lot tracking (B) puts expired goods back among the available ones: each lot is emptied onto "without a lot", which never expires | Owner only and audited; the dialog says how many expired goods become available before it saves; the `lotted` rows name each lot, and a lot keeps its date and its trace | O1, AV1, WB2, E3 |

No new secret, dependency or outbound call. Nothing new is logged; a lot code is not personal
data. Rate limiting stays at the Cloudflare edge.

## 3. Design

### What a lot is, and the rules (`domain/LotRules`, pure, new) — A unless marked

- A lot is `(level, code, expires_on)`. `code`: trimmed (section 9, 3), 0 to 40 characters, typed
  off the pack.
  `expires_on`: a date or none. **At least one of the two.** Nothing is generated.
- The same level, code (case ignored) and expiry is the same lot: goods in add to it.
- `expired(expiresOn, today)`: `expiresOn` is before `today`. The day itself is still good; a lot
  with no date never expires. This is the only place that decides it.
- `today` is the Manila date of the action's one clock read (`now.atZone(Orders.ZONE)`), taken
  after the level is held; a read takes its own clock read. No request carries a date of "now".
- `identity(code, expiresOn, today)`: refuses both empty (`code`: "Give a lot code or an expiry
  date"), a code above 40, a date before 2000-01-01 or more than 10 years after `today`
  (`expiresOn`: "Check the year"). A date already past is allowed: goods found expired are recorded
  and then written off.
- `pick(lots, quantity, today)`: lots with on hand above 0 and not expired, by `expires_on`
  (undated last), then id; each gives what it has until `quantity` is met; what is left over is the
  part for "without a lot". Sorted in Java, so no result depends on a collation or a window
  function (research 6: a running sum by date alone took 2 of 5).
- `MAX_WITH_STOCK = 50`: lots with stock per level (not `StockLists.MAX_OPEN`, the cap of the
  open-orders read, which stays). `DAYS = {7, 30, 60, 90}`, default 30 (B).
- `daysLeft(expiresOn, today)` (B's list; negative once expired).

### Schema: `V22__lots_and_expiry.sql` (PR A; PR B has none)

V22 is free: the base ends at V21 and SF2 added no migration. Expand-only (ADR 0009); the header
says what the previous release does (below).

```sql
ALTER TABLE product ADD COLUMN lots_tracked BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE stock_lot (
  id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
  tenant_id BIGINT NOT NULL,
  level_id BIGINT NOT NULL,
  code VARCHAR(40) NOT NULL DEFAULT '',
  expires_on DATE,
  on_hand NUMERIC(14,3) NOT NULL DEFAULT 0 CONSTRAINT stock_lot_on_hand_check CHECK (on_hand >= 0),
  created_at TIMESTAMPTZ NOT NULL,
  CONSTRAINT stock_lot_tenant_id_unique UNIQUE (tenant_id, id),
  CONSTRAINT stock_lot_named_check CHECK (code <> '' OR expires_on IS NOT NULL),
  FOREIGN KEY (tenant_id, level_id) REFERENCES stock_level(tenant_id, id)
);
CREATE UNIQUE INDEX stock_lot_identity ON stock_lot (level_id, lower(code), expires_on)
  NULLS NOT DISTINCT;

ALTER TABLE stock_movement ADD COLUMN lot_id BIGINT,
  ADD FOREIGN KEY (tenant_id, lot_id) REFERENCES stock_lot(tenant_id, id),
  ADD CONSTRAINT stock_movement_lot_check CHECK (lot_id IS NULL OR reason <> 'opening');
-- reason check: dropped and added again with 'lotted' (written from PR B's release on)
-- stock_movement_one_delivery: dropped and created again, in this transaction, as
--   (order_id, variant_id, lot_id) NULLS NOT DISTINCT WHERE reason = 'delivered'
CREATE INDEX stock_movement_lot ON stock_movement (tenant_id, lot_id, id) WHERE lot_id IS NOT NULL;
```

- A lot's on hand is never below 0: by hand cannot overdraw it and the pick takes at most what it
  has. Only "without a lot" goes negative.
- `on_hand_after` stays the **level's**. A level is the sum of its movements, a lot the sum of the
  movements that name it, "without a lot" the sum of those that name none (outline 1).
- `NULLS NOT DISTINCT` needs PostgreSQL 15; the builds run on 16, the chart and the final review
  on 17.
- The reason check and the delivery index keep their names (`stock_movement_reason_check`,
  `stock_movement_one_delivery`): `StockSchemaTest` finds both by name and is not edited.
- V21's `stock_movement_change_check` (a change of 0 only for `opening` and `count`) stays. So a
  delivery writes a row only for a part above 0 (no row without a lot when the lots cover the
  order), a `lotted` row is never 0, and an equal lot count is a `count` of 0.
- `lower(code)` folds a letter outside ASCII or not by the database's locale (the C locale leaves
  it). The index and the lookup use the same function, so they always agree; no test asserts the
  folding of such a letter.
- Lots hang on `level_id`, never on the variant: PI15 does not touch `stock_lot`.
- No delete trigger on `stock_lot`: a lot is made with its first movement, whose foreign key then
  refuses a delete. No trigger for a previous release: it never writes a lot.

### `persistence`

| Class | Job | PR |
|---|---|---|
| `StockLot` (new) | entity | A |
| `StockLots` (new) | under a held level: the lots with stock (`open`), find or make by identity (`lower(code) = lower(:code)` in the query), how many hold stock, their sum; `owner(tenant, lotId)`, an ids-only read of the lot's variant and product that loads no row; B: `expired(tenant, variantIds, today)`, the one place expired is summed | A, B |
| `StockLevels` | stays the lock and the **only writer** of a level, a lot's `on_hand` and a movement. `Change` carries the change (a delta) instead of the new total. Three calls, fixed for PI13 to PI15 (outline 2.4): `intoLot(level, lot, change)` put in; `takeFirstExpiring(level, quantity, change, today)` take out by the pick, one movement per bucket; `move` (the goods without a lot) and `moveLot` (one lot) for by-hand. `delivered` calls `takeFirstExpiring` for each tracked variant. `withoutLot(level)` = on hand less `StockLots` sum. It also holds the cap: any change that takes a lot from 0 to above 0 while `MAX_WITH_STOCK` lots of the level hold stock is 409 "This variant already has 50 lots with stock". Every call writes through one private method, so the file still has one `new StockMovement(`, one assignment of a level's `onHand` and one of a lot's (`StockStructureTest`, X2) | A |
| `StockMoves` (new, **split out of `Stock`**) | the keyed by-hand move of one bucket: today's private `Stock.move` and `Stock.Key`. Order kept: the level, then the key, then "not tracked", then the clock, then the rule. A key matches only the same bucket (variant and lot), reason, note and quantity | A |
| `Stock` (271 lines; must end smaller) | `adjust` and `count` call `StockMoves`; `adjust` gains the two lots-on rules below; `stop` refuses while lots are on. Nothing else | A |
| `LotTracking` (new) | `start`, `stop`: product for writing, then the levels of its variants; audit | A; B rewrites `stop` |
| `Lots` (new) | by hand, one method each: `receive`, `remove`, `count`; B: `sort`, `correct` | A, B |
| `MovementLists` (new, **split out of `StockLists`**) | the movement query and mapping (`MOVEMENTS`, `movement`, `movements`, `change`), with the lot joined; leaves out a reason the release does not know (`m.reason in :known`); B: a lot's movements, with the reseller's name on a delivery | A, B |
| `StockLists` (259 lines; must end smaller) | rows gain `lotsTracked` and `withoutLot`; B: `expired`, the new available, and the low filter said again in SQL with `:today` | A, B |
| `LotLists` (new) | a variant's lots; B: a lot, the expiring list, an order's lots | A, B |
| `StockGate` | B: `check(held, today)` subtracts `StockLots.expired`, read there, after the levels are held and never in `hold`; `Orders.place` and `Quotes.accept` pass the date of the clock read they already make after the last lock | B |

No method takes an optional lot or branches on a null id: without a lot and one lot are separate
methods and separate operations. Delivery does not read `lots_tracked`: it picks from the lots
that hold stock, and a product with lots off has none (stop requires them empty in A and empties
them in B).

### How each action moves stock

"Bucket" is one lot, or the goods without a lot. Level and bucket always change by the same amount.

| Action | Lots off | Lots on |
|---|---|---|
| `POST /stock/{variantId}/adjustments`, `received` or `returned` | as today | **409** "This product is tracked by lot: receive into a lot" |
| same, a removing reason | as today | removes from "without a lot"; more than is there: 422 `quantity` "Only N without a lot: write off from its lot, or count" (or "Nothing without a lot: ...") |
| `POST /stock/{variantId}/counts` | as today | **unchanged contract**: `counted` and `expectedOnHand` are the variant's totals; the difference lands on "without a lot"; no lot changes |
| `POST /stock/{variantId}/lots` (new) | 409 "Lots are not tracked for this product" | adds to the lot of that code and expiry, made if new; a new lot, or one at 0, when 50 hold stock: 409 (the cap) |
| `POST /lots/{lotId}/removals` (new) | 409, same text | removes from that lot; more than it has: 422 "Only N in this lot: count it instead" |
| `POST /lots/{lotId}/counts` (new) | 409 | sets that lot to `counted` if it still holds `expectedOnHand`, else 409 "This lot now holds N"; an equal count is a movement of 0; a lot at 0 counted above 0 when 50 hold stock: 409 (the cap). A lot left alone is not counted, never zeroed |
| `POST /stock/{variantId}/sorts` (new, B) | 409 | "without a lot" down, the lot up, same quantity, level unchanged: two `lotted` rows, the key on the one that names the lot. More than is without a lot: 422 "Only N without a lot"; the cap as for a receipt |
| `PUT /lots/{lotId}` (new, B) | the same as with lots on | changes the lot's code and date and moves nothing. It answers the same whatever the lot holds (0 included) and whether lots or stock are tracked: it corrects a record, and an emptied lot is still what a recall follows. The identity of another lot of the level, at 0 or not: 409. The lot's own identity in another case (`a1` to `A1`) is no conflict; values equal to the stored ones answer 200 and record nothing |
| Deliver | one `delivered` row | the pick: one `delivered` row per lot taken and one for the rest without a lot; never refused |
| Start stock tracking (opening count) | as today: all goods start without a lot | — |
| Stop stock tracking | as today | **409** "Stop lot tracking first" |
| Start lot tracking | needs stock tracking (409 "Track stock first"); writes the flag and the audit entry, no movement | 409 "Lots are already tracked" |
| Stop lot tracking | 409 "Lots are not tracked for this product" | A: 409 "Empty the lots first" unless every lot of the product is at 0. B: each lot with stock, expired ones too, is emptied onto "without a lot" (two `lotted` rows each), then the flag; expired goods so become available (T20) |
| Place, accept, confirm, cancel, a delivery report | move nothing | move nothing; no lot is reserved |

Replay of a lot count: the movement holds the level's `on_hand_after`, not the lot's, so the
counted total is compared with the sum of that lot's movements up to the one the key wrote (one
statement, on a replay only).

### `api`

`OwnerLotResource` (new area: lots and lot tracking; 6 operations in A, 9 after B) and, in B,
`OwnerLotTraceResource` (3 reads: `lots/expiring`, `lots/{lotId}/movements`, `orders/{id}/lots`).
`LotViews` (new, in A, beside `StockViews`) maps them; records in `Inputs`, `Views`, `Results`,
`Requests` beside the stock ones. Nothing is added to `OwnerStockResource` (9 operations),
`OwnerOrderResource` or `OwnerResource`.

Changed by the refresh: `GET /lots/{lotId}` is in `OwnerLotResource`, not in the trace resource.
`ResourceStructureTest.AREAS` gives a path prefix to one resource whatever the verb, and
`PUT /lots/{lotId}` is there. The operation, its level and its answer are as decided.

| Operation | Level | Answers | PR |
|---|---|---|---|
| `POST /products/{id}/lot-tracking/start` | OWNER | `ProductStockView` | A |
| `POST /products/{id}/lot-tracking/stop` | OWNER | `ProductStockView` | A (B: empties) |
| `GET /stock/{variantId}/lots` | MEMBER | `{items: [LotView]}`: lots with stock, soonest first, undated last; at most 50 by the cap | A |
| `POST /stock/{variantId}/lots` | MEMBER | 201 `LotChangeView {level, lot, movement}`; 200 replay | A |
| `POST /lots/{lotId}/removals` | MEMBER | 201 / 200 `LotChangeView` | A |
| `POST /lots/{lotId}/counts` | MEMBER | 201 / 200 `LotChangeView`; 409 stale | A |
| `POST /stock/{variantId}/sorts` | MEMBER | 201 / 200 `LotChangeView` (the lot's row) | B |
| `PUT /lots/{lotId}` | OWNER | `LotView`; 409 "Another lot has this code and date" (nothing merges) | B |
| `GET /lots/{lotId}` | MEMBER | `LotDetailView`: the lot with `productId`, `productName`, `variantLabel`, `unitName`, `createdAt`; a lot at 0 too | B |
| `GET /lots/{lotId}/movements?limit=&after=` | MEMBER | a page of `StockMovementView`, newest first: how it came and who received it | B |
| `GET /lots/expiring?days=` | MEMBER | `{days, count, items, withoutLotCount, withoutLot}`: lots with stock expiring within `days` or expired, soonest first, at most 100; and the variants of lot-tracked products whose goods without a lot are not 0, at most 50 `StockRowView` (as `open-orders` caps at 50 with a count) | B |
| `GET /orders/{id}/lots` | MEMBER | `{items: [{variantId, productName, variantLabel, unitName, lotId, code, expiresOn, quantity}]}`: the order's `delivered` movements; `lotId` null for the part without a lot; empty for an order not delivered or not tracked | B |

- `LotView {id, variantId, code, expiresOn, onHand, expired, daysLeft}`; `expiresOn` is
  `yyyy-MM-dd` or null; `expired` and `daysLeft` come from the API's clock, so the web holds no
  date rule.
- `StockRowView` and `ProductStockView` gain `lotsTracked`; `StockRowView` gains `withoutLot` (A)
  and `expired` (B, when `available` changes). `ProductView` gains `lotsTracked`.
- `StockMovementView` gains `lotId`, `lotCode`, `lotExpiresOn` (A) and `resellerName` (B, set on
  a `delivered` row). The reason enumeration gains `lotted` in B.

Inputs (every 422 is keyed; none repeats a value):

| Body | Field | Rule |
|---|---|---|
| receive | `reason` | `received` or `returned` |
| | `quantity` | `StockRules.quantity`; the level may not pass `StockRules.MAX` |
| | `code` | optional, at most 40, `@Storable`, trimmed |
| | `expiresOn` | optional, text, a real `yyyy-MM-dd` and nothing else (section 9, 2), within `LotRules.identity`'s bounds |
| | `code` (both empty) | "Give a lot code or an expiry date" |
| | `note`, `idempotencyKey` | as an adjustment's |
| removal | `reason` | `damaged`, `spoiled`, `lost` or `own_use` |
| | `quantity` | `StockRules.quantity`; at most what the lot holds |
| | `note`, `idempotencyKey` | as above |
| lot count | `counted` | `StockRules.total` |
| | `expectedOnHand` | a number, 0 or above, at most three decimals, `@Digits(11, 3)`, required |
| | `note`, `idempotencyKey` | as above |
| sort (B) | `quantity`, `code`, `expiresOn`, `note`, `idempotencyKey` | as receive; at most what is without a lot |
| correct (B) | `code`, `expiresOn` | as receive; the whole identity is sent |
| `days` (B) | query | absent is 30; else exactly `7`, `30`, `60` or `90`, 422 on `days` |

Order of the checks in a keyed operation: tenant and ids (404); the body's shape, which needs no
clock (types, formats, lengths, enumerations: 422); then under the level's lock the key, then "not
tracked" (stock, then lots), then the one clock read, then the rule. `LotRules.identity`, with its
bound on the date, is part of the rule, so it uses that same reading of today and a replay is
answered before it. `PUT /lots/{lotId}` has no key: ids, shape, the level, the clock, `identity`,
then the conflict. A lot's id leads to its variant by itself, so no operation takes a variant and
a lot together and none can disagree.

### What is available (B)

`StockRules.available(onHand, expired, committed)` = on hand − expired − committed, where expired
is the on hand of the level's lots that `LotRules.expired` says are expired today. Used by the
stock list, the low flag (and its SQL filter), placement and acceptance. Midnight in Manila can
therefore lower "available" with no write; it may go negative, shown as it is today when a count
falls below committed. The reseller's refusal is worded exactly as now.

### What people see

- **Owner and staff:** on a variant's page a lots table (lot, expiry, on hand, "Expired" or
  "expires in N days"), "N without a lot" or "N short without a lot: count each lot, then all of it"; the lot in
  each history line. B: "20 on hand, 4 expired" on the stock list; the Expiring tab; a lot's page;
  "Lots delivered" on a delivered order.
- **Nobody is told.** No notice, email or badge count: notices are increment 19. An expired lot
  stays on the books until a person writes it off (`spoiled`); nothing is written off by itself.
- **A reseller:** nothing new, in any answer.
- Dates read day, month in words, year ("14 Feb 2027"), as on a label.

### Who may do what (PD5, ADR 0022)

| Member (owner and staff) | Owner only |
|---|---|
| Read a variant's lots, a lot, its movements, the expiring list, an order's lots; receive into a lot, write off from one, count one, sort into one | Turn lot tracking on or off; correct a lot's code or date |

Owner-only changes are in the audit log; a movement names its own actor and records nothing there.

### Locks (ADR 0013, 0015, 0023)

No new lock target: `stock_lot` is read and written only under its level's lock, and its on hand
is never read before that lock in a transaction that changes it.

| Workflow | Locks, in order | PR |
|---|---|---|
| Lot tracking on, off | the product (writing), the levels of its variants | A |
| Receive, remove, count, sort | the variant's product (shared), its level | A, B |
| Correct a lot | the variant's product (shared), its level | B |
| Deliver, place, accept | as today; the pick and the expired sum are read under the levels they already hold, in a later statement | A, B |

An operation addressed by `lotId` finds the variant and product with `StockLots.owner`, which
selects ids only; the lot's row is loaded after the level is held. The clock is read after the
level, as today.

### Version skew and rollback

| Running | On | What happens |
|---|---|---|
| The release before A (PI11 with SF2) | A's schema, after a rollback | Starts and works; ignores the column, the table and `lot_id`. It delivers, counts and receives with no lot, so "without a lot" absorbs it (negative after a delivery) and every sum stays true. It lets stock tracking stop while lots are on. **After rolling forward: count each lot of every lot-tracked product, then its variant** (section 9, 1), and stop and restart nothing. It never meets `lotted`, because A writes none |
| A's release | B's data, after a rollback from B | Leaves `lotted` rows out of the history (F1's rule: it does not know the reason) and shows no sort or drain; on hand and the lots stay right. It still counts expired goods as available |
| A and B in one deploy, then a rollback | — | **Not allowed** (`deploy/README.md`, as PI9 before PI10): the release it would roll back to fails a history page holding `lotted` |
| New dashboard | the release before A | `GET /stock/{variantId}/lots` is 404: the lots table and the lot controls do not show (`lotsTracked` absent) |
| Old dashboard (PI11's, or a tab opened before A) | A or B API | Works for products with lots off. For a lot-tracked product nothing wrong is written, but it reads badly: its `save()` turns every 409 into its own text, so "Received" answers "On hand is now N. It changed since you opened this..." on each press and "Stop tracking" answers "Could not save, try again". Its count and its removals work. Shipped code cannot be changed; reloading the page gets the new dashboard, and lot tracking can only have been turned on from one. `deploy/README.md` says so |
| B dashboard | A's API (during a rollout, or the API alone rolled back) | `expired` is absent from a stock row: `lots.ts` `beforeExpiry` then hides the sort button, the lot links and "Correct", and the figures read as A's ("20 on hand, 6 promised, 14 available"). The Expiring tab's read is 404: "The expiring list is not available yet. Try again in a few minutes.", as Stock says of an older API. `GET /orders/{id}/lots` is 404: an order's page shows no "Lots delivered" and nothing else changes. Stopping lot tracking with stock in a lot shows A's sentence, "Empty the lots first" |
| A dashboard (a tab opened before B) | B API | Shows a `lotted` line as "Changed" (already how an unknown reason reads). Its stop dialog still says "Its lots have to be empty first", but B empties every lot, expired ones too, without the sentence on how many expired goods become available: T20's control on the screen is missing until a reload. Still owner only and audited. Shipped code cannot be changed; `deploy/README.md` says so |

Keep the migration file unchanged on `main` after a rollback.

### Where the outline is wrong or left, and why

1. **SF2 does not carry the fix the outline gives it** (outline 1.3, 1: "PI12's planner stops if
   SF2 is not on main"). SF2's plan (`2026-12-30-long-words-on-phones.md`) is web and docs only.
   Rather than stop: PR A makes the fix itself (F1) and writes no new reason; `lotted` is first
   written by B, whose previous release is A. That is why sort and the emptying stop are in B and
   why A and B are separate releases. The refresh read SF2 as built: it has no such fix, so F1
   is a `fix:` cycle of PR A.
2. **The variant count keeps counting the total** (outline 2.1: "counts one bucket"). The
   difference lands on "without a lot" either way; keeping the total leaves the contract, the old
   dashboard, the previous release and ADR 0023's replay rule as they are.
3. The key of a sort is on the row that names the lot, not "the first": a replay then compares the
   lot and the quantity from one row.
4. `GET /orders/{id}/lots` is added (the outline has only the lot's own trace): a complaint starts
   from an order, and the lot is what it must lead to.
5. The expiring list is capped, not paged, and a cap of 50 lots with stock per variant is added.
6. `Stock.move` and the movement reads are split out (`StockMoves`, `MovementLists`) so that
   `Stock` and `StockLists` shrink; the outline names only `StockLots`, `Lots`, `LotLists`.

### Pinned tables and counts this item changes

Read on the base at the refresh; these are the figures the build moves.

- `AccessTable` (5 `SIGNED_IN`, 31 `MEMBER`, 40 `OWNER`, 76 in all): A +4 `MEMBER`, +2 `OWNER`
  (35 and 42, 82 in all); B +5 `MEMBER`, +1 `OWNER` (40 and 43, 88 in all); `validBody` for the
  seven mutations; `validQuery` needs nothing (`days` absent is 30). `OwnerAuthApiTest.NAMED`: +6,
  then +6; its walk reads the contract and pins no count.
- `ResourceStructureTest`: `AREAS` gains `products/{id}/lot-tracking` (before `products`),
  `stock/{variantId}/lots` and `stock/{variantId}/sorts` (before `stock`) and `lots`, all
  `OwnerLotResource`; in B `lots/expiring` and `lots/{lotId}/movements` (before `lots`) and
  `orders/{id}/lots`, all `OwnerLotTraceResource` (`AREAS` has no `orders` row to come before).
  `beforePi5()` gains one `removeIf` for `lots`, `products/{id}/lot-tracking` and
  `orders/{id}/lots`; PI11's already drops everything under `stock`, so the 41, 3, 25 and 13 stay.
  A test pins each new resource's operations.
- `StaffAccessApiTest`: the owner-only walk gains the two switches (A) and `PUT lots/{lotId}` (B);
  a request per member operation; `World` gains a lot and `urlIn` learns `{lotId}`;
  `everythingOf` also reads `stock_lot`.
- `AuditCoverageTest` pins 46 mutations, 36 recorded and 2 with the reason `STOCK_MOVEMENT`: A
  makes them 51, 38 and 5; B 53, 39 and 6.
- `AuditTable`, `AuditCoverageTest`: A, `LOT_TRACKING_STARTED` and `LOT_TRACKING_STOPPED`
  (`Area.CATALOG`, `Kind.PRODUCT`); B, `LOT_CORRECTED` (`Kind.VARIANT`, `Target.variant`) with
  fields `LOT_CODE` and `LOT_EXPIRY`. **Both fields are in every `lot_corrected` entry, before and
  after, equal or not** (`AuditChanges.diff`'s set of forced fields), because the target is the
  variant and the two values are all that says which of its lots it was. No code, or no date, is
  recorded as the empty text, never null: `Audit.Change` refuses a value-carrying field with two
  nulls, and neither `audit_change` (V15) nor `AuditLists` refuses an empty text. A code is at
  most 40 characters, under `Audit.MAX_VALUE` (80). The four keyed mutations are not recorded,
  reason `STOCK_MOVEMENT`. `Audit.Action` +2 then +1 (34 on the base); `Audit.Field` +2 in B (19
  on the base). The hand-listed enumerations in `Views.AuditEntry` and `Views.AuditChange` gain
  them (`OpenApiContractTest` compares them with the enums). `web/lib/dashboard/audit.ts` gains the
  sentences; a correction reads "Corrected a lot of Tocino, 250 g. Lot code: A1 → A1. Expiry: 14
  Feb 2028 → 14 Feb 2027", with "no code" and "no date" for the empty text.
- `NulCharacterApiTest`: `code` and `note` of receive, sort and correct.
- `StockStructureTest` (package `county`, not `api`): its `SETS` pattern already matches any
  `.onHand =`, a lot's too, and it demands exactly one such line in `StockLevels`. X2 changes it
  in a `test:` commit: two lines there (a level's and a lot's) and none elsewhere, `update
  stock_lot` counted as a write, and a movement's `lotId` assigned only there. `new
  StockMovement(` stays at one.
- `ProductListApiTest`, `AuditChangesTest` (the new component of `Results.Product`),
  `PageParamsApiTest` (`days`), `SchemaValidationTest`.
- `web/e2e/fake-api.mjs` `OWNER_ONLY`: the three owner operations.
- The app bar, B only (Stock in, Price tiers out; the owner's count stays eleven, staff gain
  one). Price tiers is reached by an owner's button on Products beside Units; its page gains
  "← Products", as Units has; Stock loses its "← Products" and Products its "Stock" link. These
  look for a "Price tiers" link where it will no longer be, and are changed in the `test:` commit
  of B's screens cycle to go through Products:
  - `web/lib/dashboard/roles.test.ts` (the staff's six links become seven; "names each link"
    drops `/price-tiers`);
  - `web/e2e/demo.spec.ts` (line numbers checked on the base; SF2 added its 431 lines after line
    4848): "the app bar keeps the business name whole..." (line 2597), line 589 (the click from
    Orders), line 2275 (the owner's nav on an older API: it asserts the button on Products
    instead); lines 2203 and 2407 keep passing and also assert that staff have no button on
    Products; "phone: the Products header fits 390 px with Stock, for the owner and for staff"
    (line 4763) is rewritten: the owner's header fits with Price tiers, Import, Units and Add
    product, staff have no Price tiers button, and Stock is reached from the bar. Lines 4467,
    4486 and 4688, and `web/e2e-real/stock.spec.ts` line 53, click an unscoped "Stock" link from
    Products: after B that is the bar's link, so they should pass unchanged; one that does not
    is changed in the same `test:` commit;
  - `web/e2e-real/price-tiers.spec.ts` lines 49, 83 and 99;
  - `web/e2e-real/journey-owner.spec.ts` line 366 and `journey-owner-phone.spec.ts` line 102
    (both look inside `nav(...)`); line 427 there and `staff.spec.ts` line 72 as 2203 above.
  `structure.test.ts`: no limit or floor moves (`/stock/:path*` in `proxy.ts` already guards
  the new pages). `products/page.tsx` is 324 of the 340 lines a page may have, so the
  lot-tracking control and the Price tiers button are components of their own.
- `api/README.md`: "31 operations are `MEMBER`" and "40 are `OWNER` only" (line 83), "34 kinds of
  change" (line 120), the Stock section (its "All nine operations are in `OwnerStockResource`"
  stays true), lock target 4's note.

### Hooks

- **SF2** (read on the base: web, docs, two Java comments and `api/README.md`; no migration,
  operation, pinned count or behaviour of the API). It did not bring the history fix (F1 is a
  real `fix:`; see "wrong", 1). Where this item meets it:
  - it edited the comment above `StockGate.hold(tenantId, quoted)`; B changes `check` below it;
  - `fake-stock.mjs` gained `short(lines)`, which refuses an acceptance above `rowOf`'s
    `available`. B's fake lowers `available` in `rowOf`, so `short` follows with no change. The
    fake still takes any placement, so the refused order is shown on the real stack only (E4);
  - its rule for the dashboard, that a word with no space never makes a screen scroll sideways,
    covers a lot's code, 40 characters typed off a pack: E1b and E3b, with its helpers
    `unbroken`, `expectFits` and `expectInView` in `demo.spec.ts`;
  - nothing of lots reaches the reseller's page, so its stylesheet, its budget and SF2's tables
    are not touched.
- **PI6 (the audit log, in the base).** Every mutation this item adds is in `AuditTable`: the
  three owner-only ones write an entry, the four keyed ones are rows of `NOT_RECORDED` with the
  reason `STOCK_MOVEMENT`, as PI11's two are. `AuditLists` leaves out an action or a field it
  does not know, so the release before reads past `lot_tracking_started` and `lot_corrected`.
- **PI11**: everything in section 3 builds on `StockLevels`, `Stock`, `StockLists`, `StockGate`,
  `StockRules`, `OwnerStockResource`, `StockShop`, `StockApi`, `BlockedRequest`,
  `PreviousReleaseFixtures`, `MigrationScratch.before(source, "lots_and_expiry")`, `stock.ts`,
  `stock-forms.ts` (`saveKey`, the 409 re-read), `fake-stock.mjs`.
- **For PI13 to PI15**: the three calls on `StockLevels`; `LotRules.identity`; lots under
  `level_id`; `StockLots.expired` as the one sum; lots addressed by `lotId`; the tab strip.

### Web

Logic in `web/lib/dashboard/lots.ts` and `lot-forms.ts` (new, with tests). Pages and dialogs wire
and render. `expired` and `daysLeft` come from the API. The one thing the web works out from
today is what a form says of a typed date ("This date has passed", the ten-year bound); those
functions take a `now` argument.

**What a 409 shows** (A; `stock-forms.ts` `save`, and the same rule in `lot-forms.ts`). After a
409 the dialog reads again what it went by: the product's stock, and for a lot dialog the
variant's lots. Then, in this order:

1. `tracked` is no longer what the dialog needs, or (a lot dialog) `lotsTracked` is false: `over`,
   as today.
2. A figure the dialog showed is no longer the one it showed (the variant's on hand; in a lot
   dialog the lot's on hand, **0 when the lot is not in the list**, which holds only lots with
   stock): `changed` with the stale-figure sentence ("This lot now holds N..."), and the next save
   goes by the new figure.
3. Otherwise nothing it showed is stale, so **the 409's own sentence is shown** under the form
   (`problem.detail`, else "Could not save, try again"), as `variant-form.ts` does. This is where
   "This product is tracked by lot: receive into a lot", "Stop lot tracking first", "Empty the
   lots first", "This variant already has 50 lots with stock" and "Another lot has this code and
   date" are read. No sentence is ever read for a figure.

The key is renewed after any of the three, as today: a 409 wrote nothing.

PR A:
- `lots.ts`: a lot's name ("A1, expires 14 Feb 2027"; "Expires 14 Feb 2027"; "A1, no expiry
  date"), its mark, the without-a-lot sentence, the lot of a history line, the lot-tracking
  control's label, which actions a row offers when lots are on.
- `stock.ts`: `trackingControl` offers no "Stop tracking" while `lotsTracked` (the lot control
  beside it reads "Stop lot tracking"; a tab that still shows the button gets rule 3).
  `newVariantNote` with lots on reads "This product is tracked by lot: receive the new variant
  into a lot on Stock before resellers can order it."
- `lot-forms.ts`: the receive, removal and lot-count forms (the API's bounds; a typed past date
  shows "This date has passed" and still saves), the bodies, the saves with one key per dialog.
- `_components`: `lots-table.tsx`, `lot-receive-dialog.tsx`, `lot-remove-dialog.tsx`,
  `lot-count-dialog.tsx`, `lot-tracking-dialog.tsx` (Products, owner, only for a tracked product).
- `stock/[variantId]/page.tsx`: the lots table above the history. The lots are a **fourth read**
  beside the stock, the history and the open orders: polled every 30 seconds like them, and
  reloaded by the one function that reloads the other three, which every dialog calls when it is
  done, the adjust and count dialogs included. `stock-adjust-dialog.tsx` offers only the removing
  reasons when lots are on. On the Stock list a lot-tracked row links to its page instead of
  opening the receive dialog.
- `e2e/fake-lots.mjs` beside `fake-stock.mjs`: `expired`, `daysLeft` and the ten-year bound are
  worked out from the `now` that `fake-api.mjs` hands it (its `clockNow`, as `fakeStock` gets
  it), never from `Date.now()`; it has the cap and every 409
  of section 3. `e2e-real/lots.spec.ts`.

PR B:
- `_components/section-tabs.tsx` (On hand, Expiring), built once for PI13 to PI15.
- `roles.ts`: Stock (members) enters the bar, Price tiers leaves it ("Pinned tables").
- `stock/expiring/page.tsx` (the days choice kept in the URL), `stock/lots/[lotId]/page.tsx` (the
  trace; the owner's "Correct"), `lot-sort-dialog.tsx`, `lot-correct-dialog.tsx`; the expired
  figure on the stock list; `beforeExpiry` (see "Version skew").
- `lot-tracking-dialog.tsx`, stopping: when the product's stock rows hold expired goods it says
  "4 expired Pack will count as available again. Write them off first if they must not be sold."
- `orders/[id]`: a "Lots delivered" section that loads when the order's status is, or becomes,
  delivered (Deliver replaces the order in place), as `DiscrepancySection` loads its report.

### OpenAPI

A: six operations, their views and inputs, the new fields, two audit actions, the 409s in the
descriptions of adjust and stock-tracking stop. B: six operations, `expired`, `resellerName`,
`lotted`, one audit action and two fields, the new meaning of `available` in the descriptions of
the stock list, placement and acceptance. `updateOpenApi` in the cycle that changes it.

### Docs

A: `api/README.md` (lots under Stock; lock target 4: `stock_lot` is not a target; counts; the
skew note), `deploy/README.md` (A is its own release before B; the count after a rollback),
`web/e2e-real/README.md`, `docs/gap-analysis-vs-itemcount.md` line 47, `docs/agent-playbook.md`
(section 7). B: the README's "available" and refusal paragraphs, the expiring list, the trace;
the playbook row.

## 4. Test list

"Stub" is the smallest signature that throws `UnsupportedOperationException`. A guard passes when
written; its commit body says so and shows the mutation that fails it. API tests pin `TestClock`
at 2027-02-14 10:00 Manila unless they say otherwise. The shop is `StockShop`'s: Tocino (250 g and
500 g; Pack and Case of 24), Longganisa by the kg (fractional), Puto (untracked); `StockShop` gains
`lots(product)` and `lot(variant, code, expiresOn, onHand)`. Unlike `track`, `lot(...)` keeps the
books true: it inserts the lot, a `received` movement that names it, and raises the lot and the
level by the same amount, so the sums of C3 and P3 hold. A refusal test also shows the rightful
call succeeding.

**Rows that grow by cycle.** X1, I1 and Z2 (A) and I2, Z3 and RS2 (B) are not one commit each. The
case of an operation in `ResourceStructureTest`, `AccessTable`, `LotIsolationTest`,
`StaffAccessApiTest` and `OwnerAuthApiTest` is written in the `test:` commit that introduces that
operation, and is red there because the operation does not exist: the rightful call in the same
test is 404. No operation is on the branch for a commit without them.

**Days in browser tests.** E1 and E3 (fake API) pin the fake at 2027-02-14 10:00 Manila through
`/__now` and the page with `page.clock.setFixedTime`, as `pinSaturday` does for the calendar, and
use the dates of this plan. E2 and E4 (real stack, no pinned clock) work their dates out from
today in Manila: good lots 30 and 60 days ahead, an expired one 7 days back, never yesterday,
today or tomorrow, so neither midnight nor the day of the run changes a result.

### PR A

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| R1 | `expired`: a lot dated the 13th, 14th and 15th read on the 14th is expired, good, good; no date never expires | `domain/LotRulesTest` (new) | stub |
| R2 | `pick` of 5 from lots of 2 (15 Feb), 5 (20 Feb, lower id) and 5 (20 Feb): 2 and 3; an expired lot and an empty lot are passed over; an undated lot comes after dated ones; 12 from lots holding 7 leaves 5 for without a lot; no lots leaves all | same | stub |
| R3 | `identity`: both empty, a code of 41, a date before 2000 and one 10 years and a day ahead are refused on their field; the code is trimmed; a past date is taken | same | stub |
| M0 | A scratch schema at the version before, holding a tracked variant with `opening`, `received` and `delivered` movements written as PI11 writes them, migrates; every movement has no lot and a second `delivered` row for that order and variant is still refused | `api/LotMigrationTest` (new) | no migration |
| M1 | `lots_tracked` defaults to false; a lot with neither code nor date, a negative on hand, a second lot of the same level, code in another case and date (dated and undated), and another tenant's level are refused | `api/LotSchemaTest` (new) | no table |
| M2 | A lot with a movement cannot be deleted; an `opening` movement cannot name a lot | same | no table |
| M3 | A movement cannot name another tenant's lot; `delivered` rows for one order and variant are taken once per lot and once without; the reason check takes `lotted` and refuses an unknown one, also after F1 ran | same | no column |
| M4 | The mapped schema validates with `StockLot` and the new columns | `api/SchemaValidationTest` | guard; mutation: map `StockLot.onHand` to a missing column |
| F1 | A movement whose reason no release knows (`zz_later`) does not fail `GET /stock/{variantId}/movements`: 200, the row left out, its neighbours listed, paging intact. The test puts the row there in one transaction: it reads the definition of `stock_movement_reason_check` (`pg_get_constraintdef`), drops it, inserts, and adds that same definition again under that name, `NOT VALID`, which still refuses every later insert (M3 and `StockSchemaTest` hold in any order, and the test needs no edit when a later migration adds a reason). The reason is in no release's enumeration, so the test stays as it is through B (which learns `lotted`) and PI13 (`produced`, `used`) | `api/StockListApiTest` | 500: `Wire.parse` throws in `StockLists.movement`, the one place that parses a stored reason; SF2 did not change it |
| X1 | `OwnerLotResource` is `@Authenticated` and declares exactly its operations at their levels; `AccessTable`, `AREAS`, `beforePi5()`, `OwnerAuthApiTest.NAMED` hold them (grows by cycle) | `api/ResourceStructureTest`, `AccessTable`, `OwnerAuthApiTest` | class or operation missing |
| X2 | Only `StockLevels` assigns a level's `onHand`, a lot's `onHand` or a movement's lot, each in one place, and it still makes a movement in one place | `StockStructureTest` | it finds one assignment of `onHand` in `StockLevels` and now expects two; the lot's is missing until G1 is green. After that it guards; mutation: `Lots` assigns `onHand` |
| S1 | `GET /products/{id}/stock` and `GET /stock` carry `lotsTracked` false and `withoutLot` equal to on hand; `ProductView.lotsTracked` is false | `api/StockListApiTest`, `ProductListApiTest` | field missing |
| S2 | `GET /stock/{variantId}/lots` lists the lots with stock made by `StockShop.lot`, soonest first, undated last, then by id, with `expired` and `daysLeft` by the clock; not a lot at 0, not another variant's | `api/LotListApiTest` (new) | 404 |
| H1 | The history shows the lot's code and date on the lines of a `StockShop.lot` and nothing on the others | `api/StockListApiTest` | field missing |
| L1 | Start on a tracked product: `lotsTracked` true, no movement, all goods still without a lot, the audit log has `lot_tracking_started` | `api/LotTrackingApiTest` (new), `api/AuditLotApiTest` (new) | 404 |
| L2 | Start on an untracked product is 409 "Track stock first"; start again is 409; neither writes | same | 404 |
| L3 | Stop with no lot holding stock: `lotsTracked` false, recorded; stop again is 409; stop while a lot holds 3 is 409 "Empty the lots first" | same | 404 |
| L4 | Stopping stock tracking while lots are on is 409 "Stop lot tracking first" and stays tracked; after lots are stopped it is 200 | `api/StockTrackingApiTest` | 200 |
| G1 | `received` 10 of code A1 expiring 20 Feb, by a staff member: 201 with the level at +10, the lot at 10, a movement naming the lot and that staff member as staff; the lots list and the history show it; `withoutLot` unchanged | `api/LotReceiveApiTest` (new) | 404 |
| G2 | The same code as `a1 ` with the same date adds to that lot (ASCII codes only, see Schema); another date is a second lot; a date with no code and a code with no date each make a lot; `returned` adds too | same | 404 |
| G3 | Each row of the receive table is a 422 on its key and writes nothing: both empty, code 41, a malformed and an impossible date, a date out of bounds, reason `damaged` and `delivered`, quantity 0, negative, four decimals, above `MAX`, a fraction of a whole unit, a note of 201, no key; a NUL in `code` and in `note` | same, `api/NulCharacterApiTest` | 404 |
| G4 | The same body and key again is 200 with the first movement and adds nothing; the key with another quantity, code, date, reason or note is 409 "Idempotency key already used" with no data. W3 adds, once removals exist: the replay is still 200 after the lot was written off to 0, and the key sent to a removal is 409 | same | the repeat is not 200: G1's green step stores the key and never reads it, so `stock_movement_key_unique` refuses the second insert. The commit body records the status seen |
| G5 | With 50 lots holding stock: a receipt into a 51st is 409 and adds no lot row; a receipt into an existing lot at 0 is 409; a count of a lot at 0 to 5, expecting 0, is 409; an addition to one of the 50 is 201. After one is counted to 0, each of the three is 201 | same, `api/LotCountApiTest` | 201 |
| G6 | On a product with lots off the receive is 409 "Lots are not tracked for this product"; on an untracked product "Stock is not tracked for this product" | same | 404 |
| V1 | Lots on: `POST /stock/{variantId}/adjustments` with `received` or `returned` is 409 and writes nothing; the same on a product with lots off is 201 | `api/StockAdjustApiTest` | 201 |
| V2 | Lots on, 10 on hand of which 8 in a lot: `damaged` 3 by the variant is 422 "Only 2 without a lot: ..."; 2 is 201 and names no lot; at 0 or below without a lot the text is "Nothing without a lot: ..." | same | 201 |
| V3 | Lots on, 10 on hand of which 8 in a lot: a variant count of 11 expecting 10 is 201, the lot still 8, `withoutLot` 3; then a count of 5 expecting 11 is 201, the lot still 8, `withoutLot` −3; `StockCountApiTest` is not edited | `api/StockCountApiTest` | guard; mutation: the count changes the first lot |
| W1 | `spoiled` 3 from a lot of 10: 201, the lot 7, the level −3, the movement names the lot; an expired lot can be written off; a code holding `<b>` comes back as the same text | `api/LotRemovalApiTest` (new) | 404 |
| W2 | 422 on its key, nothing written: more than the lot holds ("Only 7 in this lot: count it instead"), reason `received`, quantity 0, four decimals, above `MAX`, note 201, no key | same | 404 |
| W3 | Replay is 200; the key with another quantity, or sent to another lot, is 409 | same | 404 |
| C1 | A lot of 10 counted 8 expecting 10: 201, the lot 8, the level −2; counted 10 expecting 10 is a movement of 0; the other lots are untouched | `api/LotCountApiTest` (new) | 404 |
| C2 | Expecting 10 when the lot holds 7 is 409 "This lot now holds 7" and nothing is written | same | 404 |
| C3 | Replay is 200 after the lot moved on; the key with counted 9 (and with counted 9 expecting 11, the same difference) is 409 | same | 404 |
| C4 | 422 on its key: counted negative, four decimals, above `MAX`; `expectedOnHand` missing, negative, four decimals; note 201; no key | same | 404 |
| D1 | An order for 12 Pack with lots of 5 (15 Feb), 10 (20 Feb) and 4 without a lot is delivered: `delivered` rows of −5 and −7 naming the lots, none without; lots at 0 and 3; the level −12; the last row's `onHandAfter` is the level | `api/LotDeliveryApiTest` (new) | one row with no lot |
| D2 | An order for 20 with lots holding 15: the lots at 0 and a `delivered` row of −5 without a lot; with no lot at all, one row of −20; delivery is 200 and on hand may go below 0 | same | one row |
| D3 | Clock at 15 Feb 00:30 Manila (16:30 UTC on the 14th): a lot dated 14 Feb is passed over though it holds stock, and the rest falls on without a lot; a lot dated 15 Feb is taken | same | the expired lot is taken |
| D4 | Two lines of one variant (Pack and Case) are picked as one quantity; a second variant on the order is picked from its own lots; delivering again is 409 and moves nothing; a product with lots off writes one row as before and `StockDeliveryApiTest` is not edited | same | one row |
| P1 | A `delivered` movement with no lot, written as the previous release writes it for an order of a lot-tracked variant, leaves the lots as they were and `withoutLot` lower by it, below 0 if need be; every read answers 200 | `api/LotPreviousReleaseApiTest` (new) | guard; mutation: `withoutLot` read from a stored figure |
| P2 | Stock tracking stopped by SQL while lots are on, as the previous release allows, then started again with an opening count: 200, the lots keep their figures, `withoutLot` is the count less the lots | same | guard; mutation: start refuses when `lots_tracked` |
| Z1 | Staff are refused 403, before the body is read and whatever the id, on both switches; nothing is written; the owner's calls succeed | `api/StaffAccessApiTest` | 404 |
| Z2 | A staff member makes every member lot call; a removed staff member is 404, a link token and no credential 401, on each of the six (grows by cycle) | same, `api/OwnerAuthApiTest` | the operation is 404 for the staff member too |
| I1 | Another tenant's product, variant and lot ids on each of the six operations are 404 with no figure, and nothing of either tenant changes; a lot id of this tenant never reaches another's level (grows by cycle) | `api/LotIsolationTest` (new) | the rightful call in the same test is 404: the operation does not exist yet |
| K1 | A delivery that waited for a receipt into a lot of its variant takes from that lot | `api/LotConcurrencyTest` (new) | guard; mutation: the lots read before `held` |
| K2 | Two orders of 8 delivered at once from a lot of 10: the lot at 0, one row of −8 and one of −2 naming it, −6 without a lot, never below 0 in the lot | same | guard; same mutation |
| K3 | A lot count that waited for a delivery is 409 with what the lot holds now; after the delivery rolls back it is 201 | same | guard; mutation: the lot loaded before the level |
| K5 | One receipt sent twice at once makes one movement and one lot, answered 201 and 200 | same | the second is refused by the unique index, as G4. After green it guards the lock; mutation: the key read before the level |
| K6 | A lot-tracking stop that waited for a receipt is 409 "Empty the lots first" (B rewrites this half, with O1); a receipt that waited for a stop is 409 "Lots are not tracked" | same | guard; mutation: stop takes no level |
| WA1 | `lots.ts`: a lot's name in its three forms, the date as "14 Feb 2027", the mark from `expired` and `daysLeft`, "3 without a lot" and "3 short without a lot: count each lot, then all of it", the history line's lot, the control's label, a lot-tracked row's actions; a code with markup stays text | `web/lib/dashboard/lots.test.ts` (new) | module missing |
| WA2 | `lot-forms.ts`: each form refuses what the API refuses, on the same field; the bodies; the date hints with `now`; the key is kept until the save is settled and renewed after. After a 409: a lot count whose lot now holds 7, and one whose lot is gone from the list (0), are `changed` with that figure and the next body expects it; the cap's 409, "Lots are not tracked" with lots still on in the re-read, and a key conflict with no figure moved show the 409's own sentence; lots or stock no longer tracked is `over` | `web/lib/dashboard/lot-forms.test.ts` (new) | module missing |
| WA3 | `stock.ts`: when `lotsTracked` is absent (an older API) no lot control shows; `trackingControl` is null while lots are on; the adjust dialog's reasons are the removing ones when lots are on; `newVariantNote` with lots on says to receive into a lot, and is unchanged with lots off | `web/lib/dashboard/stock.test.ts` | text missing |
| WA4 | `stock-forms.ts`: a 409 on `received` whose re-read shows the same on hand shows "This product is tracked by lot: receive into a lot", not "On hand is now"; a 409 on stop whose re-read is still tracked shows "Stop lot tracking first"; a 409 with a moved on hand still shows the stale-figure sentence; every existing case of `stock-forms.test.ts` is unchanged | `web/lib/dashboard/stock-forms.test.ts` | "On hand is now 10..." and "Could not save, try again" |
| E1 | Fake API, clock pinned, 1280 and 390 px, both fonts: the owner turns lots on and Products then offers "Stop lot tracking" and no "Stop tracking"; staff receive two lots, write off from one, count one; the table and the history show them, each after its save with no reload (and after an old count dialog too); a stock dialog opened before lots went on, then saved as Received, shows "...receive into a lot"; a lot count overtaken by a delivery that empties the lot shows "This lot now holds 0" and the next save is taken; a 51st lot shows the cap's sentence; stopping lots with stock in one shows "Empty the lots first"; no sideways scroll | `web/e2e/demo.spec.ts` | control missing |
| E1b | A lot whose code is 40 letters with no space (`unbroken("W", 40)`), at 390 px in both fonts: the lots table, its three dialogs and the history line fit, the on hand figure and the buttons stay in view, no sideways scroll | `web/e2e/demo.spec.ts` | control missing; once E1 is green it guards SF2's rule, and its commit body shows the width measured |
| E2 | Real stack, dates from today: lots on, two lots received (30 and 60 days ahead), an order delivered, the earlier lot emptied first | `web/e2e-real/lots.spec.ts` (new) | control missing |

### PR B

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| R4 | `StockRules.available(onHand, expired, committed)`; `low` on it; `LotRules.daysLeft` the day before, the day, the day after; `DAYS` | `domain/StockRulesTest`, `LotRulesTest` | stub |
| N1 | 4 without a lot, sort 3 into A1 expiring 20 Feb: 201, the lot 3, `withoutLot` 1, the level unchanged; two `lotted` rows of −3 and +3, the key and the lot on the second; the history shows both | `api/LotSortApiTest` (new) | 404 |
| N2 | 422 on its key, nothing written: more than is without a lot ("Only 4 without a lot"), and the receive table's rows for `quantity`, `code`, `expiresOn`, `note`, the key; NUL | same, `NulCharacterApiTest` | 404 |
| N3 | Replay is 200; the key with another quantity, code or date is 409; lots off is 409; with 50 lots holding stock a sort into a new lot or into one at 0 is 409 | same | 404 |
| O1 | 20 on hand, 6 committed, lots of 5 (20 Feb) and 4 (13 Feb, expired). Stop: each lot emptied by a pair of `lotted` rows naming it, `withoutLot` up by 9, the level unchanged, `lotsTracked` false, recorded once; each lot row keeps its code and date. Once AV1 is green (added there): `available` is 10 before the stop and 14 after. This `test:` commit replaces L3's 409 case and rewrites K6's first half (a stop that waited for a receipt now empties the lot the receipt made) | `api/LotTrackingApiTest`, `LotConcurrencyTest` | 409 |
| AV1 | 20 on hand, a lot of 4 dated 13 Feb, 6 committed: the list says `expired` 4, `available` 10; at 23:59 Manila on the 13th it said 0 and 14; with lots off or no lot `expired` is 0; the 500 g variant, with no expired lot, is unchanged by the 250 g's; stopping lots (O1's figures) takes `available` from 10 to 14 and `expired` to 0 | `api/StockListApiTest`, `LotTrackingApiTest` | field missing |
| AV2 | A reorder point of 10 with the figures of AV1 is low, in the row and under `low=true`, and was not the day before | `api/StockReorderApiTest` | not low |
| AV3 | A reseller orders 11 with the figures of AV1: 422 "Only 10 Pack of Tocino 250 g left"; 10 is placed. Only expired goods on hand: "is out of stock". No message holds "expired", a date or a lot | `api/StockPlacementApiTest` | placed |
| AV4 | The same on accepting a quote | `api/StockQuoteApiTest` | accepted |
| AV5 | A placement that waited for a receipt of 5 into an expired lot does not count the 5: an order for what was available plus 1 is refused. The same for accepting a quote | `api/StockPlacementConcurrencyTest` | guard; mutation, run and shown in the commit body: `StockGate` reads the expired sum before `levels.held` instead of in `check`. Expired is then 0 against an on hand 5 higher, and the order is placed |
| Q1 | `GET /lots/expiring`: default 30 days; lots with stock dated up to today + days and expired ones, soonest first, with product, variant, unit, `expired`, `daysLeft`; not a lot at 0, an undated lot, or one dated a day beyond; `count` is the whole number when more than 100 | `api/LotExpiringApiTest` (new) | 404 |
| Q2 | `withoutLot` lists the variants of lot-tracked products whose goods without a lot are above or below 0, not those at 0 or of products with lots off | same | 404 |
| Q3 | `days` of 7, 30, 60, 90 answer; `0`, `31`, `-7`, `abc` and empty are 422 on `days` | same, `PageParamsApiTest` | 404 |
| T1 | `GET /lots/{lotId}` answers a lot at 0 too; its movements, newest first and paged, show the receipt with its note and actor, a write-off, and each delivery with the order's number and the reseller's name; a bad `limit` or `after` is 422 | `api/LotTraceApiTest` (new) | 404 |
| Y1 | `GET /orders/{id}/lots` of the order of D1: two lots with their quantities, and for D2 the part without a lot with `lotId` null; a placed order and an untracked one answer no items | same | 404 |
| U1 | Tocino 250 g has A1 and B7, both dated 2028-02-14, received through the API. The owner corrects A1's date to 2027-02-14: the same lot id, on hand and movements; B7 untouched; the audit log has one `lot_corrected` whose changes are `lot_code` A1 to A1 and `lot_expiry` 2028-02-14 to 2027-02-14. A code change records both fields too; a lot with no code records the empty text; `a1` corrected to `A1` on the same lot is 200 and recorded; the same values again are 200 and record nothing | `api/LotCorrectApiTest` (new), `AuditLotApiTest` | 404 |
| U2 | Onto the code and date of another lot of the level, holding stock or at 0, is 409 "Another lot has this code and date" and nothing changes; the same code and date on another variant is no conflict. A lot at 0, a lot of a product whose lots were stopped, and one whose stock tracking was stopped are each corrected, 200, and no stock moves | same | 404 |
| U3 | 422 on its key: both empty, code 41, a malformed date, a date before 2000 and one more than ten years ahead (2072-02-14); NUL | same, `NulCharacterApiTest` | 404 |
| U4 | A date corrected to yesterday makes the lot expired at once: `available` falls and a delivery passes it over | same | guard once AV1 and D3 hold; mutation: the pick reads a cached date |
| RS1 | A reseller's price list, order, order list, quote and refusal, for a lot-tracked product with an expired lot and a delivered order, hold no key or text of a lot, a code, an expiry or "expired"; `/api/order/{token}/…/lots` is 404 | `api/LotResellerApiTest` (new) | guard; mutation: `lots` added to the reseller's order view |
| RS2 | Each of B's six operations with a link token or no credential is 401 (grows by cycle) | `api/OwnerAuthApiTest` | the owner's call is 404 too |
| Z3 | Staff are refused 403 on `PUT /lots/{lotId}` whatever the id and nothing is written; staff make the five member calls; a removed staff member is 404 on each (grows by cycle) | `api/StaffAccessApiTest` | the operation is 404 for the rightful caller too |
| I2 | Another tenant's lot, variant and order ids on each of B's six operations are 404; another tenant's lots and variants never appear in the expiring list (grows by cycle) | `api/LotIsolationTest` | the rightful call in the same test is 404: the operation does not exist yet |
| K4 | A delivery that waited for a lot-tracking stop writes one row with no lot; a stop that waited for a delivery empties what the delivery left | `api/LotConcurrencyTest` | guard; mutation: stop reads the lots before the levels |
| K7 | Lot X is corrected to A1, 20 Feb while a receipt of A1, 20 Feb waits, and the other way round. Correction first: both succeed and the receipt adds to X. Receipt first: it makes a new lot and the correction is 409, so two lots remain with different identities. Never two lots of the same code and date. A lot-tracking stop and an acceptance of a quote for its variant do not deadlock | same | guard; mutation: the correction takes no level |
| P3 | After a sort and a stop every sum still holds (level = movements; each lot = its movements; without a lot = the rest). A's release reading these rows is F1's rule | `api/LotSortApiTest`, `LotTrackingApiTest` | guard; mutation: one `lotted` row dropped |
| WB1 | `lots.ts`: "20 on hand, 4 expired, 6 promised, 10 available"; the expiring rows and groups (expired first); the days choice read from and written to the URL, anything else is 30; the trace lines; an order's lots; "Sorted into a lot" for `lotted`. On A's API (`expired` absent): `beforeExpiry` is true, the figures have no expired part, no sort, lot link or "Correct" is offered, a 404 from the expiring list reads "not available yet" and a 404 from an order's lots reads as no section | `web/lib/dashboard/lots.test.ts` | text missing |
| WB2 | `lot-forms.ts`: the sort and correct forms and saves; a correction's 409 shows "Another lot has this code and date"; the stop dialog's sentence with 4 expired, and none when nothing is expired. `audit.ts`: the `lot_corrected` sentence gives the lot's code and date before and after, with "no code" and "no date" for the empty text | `web/lib/dashboard/lot-forms.test.ts`, `audit.test.ts` | function missing |
| WB3 | `navFor`: the owner's eleven with Stock and without Price tiers; staff's seven with Stock | `web/lib/dashboard/roles.test.ts` | Stock missing |
| E3 | Fake API, clock pinned, both widths and fonts: the app bar test with the new links; Price tiers opens from Products and goes back there; the tabs; sort 3 into a lot; the Expiring tab at 30 and 90 days with the line for goods without a lot; a lot's page; on an order's page press Deliver and "Lots delivered" appears with no reload; the owner corrects a date and the audit log names the lot; the stop dialog says how many expired goods become available | `web/e2e/demo.spec.ts` and the files listed under "Pinned tables" | link missing |
| E3b | The lot of 40 letters at 390 px in both fonts: the Expiring tab, the lot's page, "Lots delivered" on an order and the audit log's `lot_corrected` line fit with no sideways scroll | `web/e2e/demo.spec.ts` | link missing; then a guard, as E1b |
| E4 | Real stack, dates from today: a lot 7 days expired is not offered (the reseller is refused, JavaScript off at 390 px, with the old words), the owner writes it off, sorts the rest, and finds the reseller of a delivered lot on its page | `web/e2e-real/lots.spec.ts` | placed |

## 5. Commit sequence

Each step is `test:` → `feat:` or `fix:` → `refactor:` (or the green commit's body says there is
nothing to clean). The full API suite runs after every green commit that touches `api/`.

Every `test:` commit that introduces an operation also holds that operation's cases of X1, I1 or
I2, Z1 to Z3 and RS2 (section 4, "Rows that grow by cycle"); they are not repeated below.

PR A:

1. `docs: plan lots and expiry` (this file, alone; the ADR draft goes to `county-architecture`).
2. Rules: R1 to R3 → `LotRules`.
3. Schema: M0 to M3, M4 guard → the migration, `StockLot`, `Product.lotsTracked`, `StockMovement.lotId`.
4. `fix:` the history survives an unknown reason: F1 → `MovementLists` (the split is the refactor).
5. Reads: S1, H1 → `lotsTracked`, `withoutLot`, the lot on a movement, `StockLots`; then S2 →
   `OwnerLotResource`, `LotLists` (`GET /stock/{variantId}/lots`).
6. Lot tracking: L1 to L3, Z1 → `LotTracking`, two audit actions.
7. Stock tracking stop: L4 → the refusal in `Stock.stop`.
8. Receive: G1 to G3, G6, X2 (the change to `StockStructureTest` is in this `test:` commit) →
   `Lots.receive`, `StockLevels.intoLot`; refactor: `Change` as a delta. This green step stores
   the key and does not read it.
9. The key: G4, K5 → the receipt goes through the keyed move; refactor: `StockMoves` out of
   `Stock`.
10. The variant's adjust: V1, V2 → the two rules in `Stock.adjust`; V3 guard.
11. Write off: W1 to W3 → `Lots.remove`, `StockLevels.moveLot`.
12. Count: C1 to C4, K3 → `Lots.count`.
13. The cap: G5 → the check in `StockLevels`.
14. Delivery: D1 to D4, K1, K2 → `StockLevels.takeFirstExpiring`, the index's use.
15. Guards: P1, P2, K6.
16. Web logic: WA1 to WA4 → `lots.ts`, `lot-forms.ts`, `stock.ts`, `stock-forms.ts`, `api-types.ts`.
17. Screens: E1, E1b → the table, four dialogs, the fourth read, the fake API. A browser test
    that holds an answer uses `holdAnswer`, never `page.route(..., { times: 1 })` before a
    `waitForResponse`.
18. Real stack: E2. Then `docs:` READMEs, `deploy/README.md`, gap analysis, playbook.

Last runs of A, one at a time: the full API suite on the ICU cluster and once on `cutf8` (the lot
lookup compares text), the web checks, the fake-API e2e in both fonts, the real-stack e2e. B the
same; its correction also compares text.

PR B:

1. Rules: R4.
2. Sort: N1 to N3, P3 → `Lots.sort`, `Reason.LOTTED`, `OwnerLotResource`. F1 is not touched and
   stays green.
3. Stop empties: O1, K4, with L3's case and K6's first half rewritten in the `test:` commit →
   `LotTracking.stop`.
4. Available: AV1, AV2 → `StockLots.expired`, `StockLists`; then AV3, AV4 → `StockGate.check`;
   AV5 guard.
5. Expiring: Q1 to Q3 → `OwnerLotTraceResource`, `LotLists.expiring`.
6. A lot and its trace: T1 → `LotLists`, `MovementLists`. Then an order's lots: Y1, RS1.
7. Correct: U1 to U4, K7 → `Lots.correct`, the audit action and fields.
8. Web logic: WB1 to WB3.
9. Screens: E3, E3b; the `test:` commit of E3 also changes the app-bar files listed under
   "Pinned tables".
10. Real stack: E4. Then `docs:` README, playbook.

## 6. Decisions

### Decided by Claude under Jason's delegation of 2026-12-30; Jason can overrule each

1. **A switch per product, owner only, on top of stock tracking.** Rice may not need lots, milk
   does. Only a switch lets the system insist on a lot at the door, and without that the trace has
   holes (Zoho's optional batches need a "missing details" report to chase them).
2. **A lot is a code, a date, or both; nothing else and nothing generated.** A pack may carry only
   one of them (alcohol has no date; a repacked bag has no code). A generated number is on no pack,
   so nobody can match it in a recall. No shelf life: a filled-in date is one nobody read.
3. **"Without a lot" is worked out, not a row.** Turning lots on writes nothing, existing stock is
   never refused or given an invented date, and a release that knows no lots cannot break a sum.
4. **Goods in must name a lot once lots are on; goods already there are sorted when someone has
   time.** Refusing the switch until everything is sorted (ERPNext) makes people give up on it.
5. **A lot is counted alone, with the figure the screen showed; the variant's count stays a count
   of the total.** A lot left alone is not counted, never zeroed (ERPNext's "all" does that).
6. **A write-off names one bucket and cannot overdraw it.** A shortage then shows where it is,
   and the answer is a count of that bucket. The goods without a lot have no count of their own:
   theirs is the variant's, once each of its lots is right.
7. **A return goes into the lot the person names**, by the same operation as a receipt. county
   cannot know which lot came back; the pack says.
8. **The system picks, first-expiry-first-out; nobody picks at delivery.** ADR 0023 says "chosen
   by the one writer"; delivering stays one tap; a wrong pick is righted by a lot count. Undated
   lots after dated, goods without a lot last: they have no date to rank by, and the screen
   presses to sort them.
9. **Delivery is never refused, and what the lots do not cover falls on "without a lot"**, which
   may go below 0: "5 short without a lot: count each lot, then all of it". The goods have left (ADR 0023).
10. **Expired means before today in Manila; the day itself is good.** One function, tested the
    day before, the day and the day after; three ERPNext screens once disagreed on this.
11. **An expired lot is never picked and is not available, so no order is taken that only it
    could fill.** The labelling order says such food "should not be regarded as marketable". It is
    not blocked from write-off or count, and nothing is written off by itself. Two things make it
    sellable again, both the owner's and both on the record: correcting a mistyped date, and
    stopping lot tracking (decision 26).
12. **Nobody is notified.** Notices are increment 19; until then the list and the marks say it.
13. **The expiring list offers 7, 30, 60 or 90 days, 30 first, chosen on the screen and kept in
    the URL; no setting.** A stored threshold only matters once something is sent.
14. **A placed order keeps no lot** (ADR 0012; committed stays per variant). **A delivered order's
    lots are read by a member-only operation of their own**, not as a field of the order, so the
    reseller's view cannot gain one by accident.
15. **A reseller sees nothing of lots or expiry**, and a refusal never says "expired": it would
    tell a link what the wholesaler holds.
16. **Staff receive, write off, count, sort and read; the owner switches and corrects.** As ADR
    0023 split it: daily work against settings, and a correction can un-expire goods.
17. **No new lock target**: a lot lives under its level's lock.
18. **At most 50 lots with stock per variant; a date within 2000 and ten years ahead.** The first
    bounds every delivery, and is held by the one writer so that a receipt, a sort and a count of
    an emptied lot all meet it; the second catches 2072 typed for 2027.
19. **PR A carries the fix the outline gave to SF2, and `lotted` waits for PR B.** See "wrong", 1.
20. **In A lot tracking stops only when the lots are empty; B empties them.** A then has a way
    back for a switch turned on by mistake without writing a reason its predecessor cannot read.
21. **A correction cannot land on another lot** (409): merging two histories is not undoable.
22. **Stock enters the app bar and Price tiers leaves it** (outline 3): stock is daily work for
    staff, tiers are set up once. Price tiers opens from Products and goes back there, as Units
    does; Stock, now in the bar, loses its back link.
23. **A dialog shows a 409's own sentence unless a figure it showed is stale.** Today every 409
    is read as a stale figure, which was true when stale figures were the only 409s. With lots
    most are rules ("receive into a lot", the cap), and the sentence is the only way out. The
    sentence is shown, never read for a figure. A dashboard already shipped keeps the old
    behaviour until it is reloaded; that is stated, not fixed.
24. **"Stop tracking" is not offered while lots are on**, and a tab that still shows it reads
    "Stop lot tracking first". Both, because hiding alone leaves the stale tab a dead end.
25. **The entry of a correction always holds the lot's code and date, before and after.** The
    target is the variant; without both values a change of one date among several lots does not
    say which lot. No new audit kind or target: two forced fields do it.
26. **Stopping lot tracking still empties expired lots, and the dialog says how many goods become
    available.** Refusing the stop until expired lots are written off was considered: it keeps
    decision 11 absolute, but it blocks the way back from a switch turned on by mistake behind a
    write-off the owner may not want. The stop is the owner's, is audited, and its `lotted` rows
    name each lot.
27. **A correction answers the same whatever the lot holds and whether lots or stock are
    tracked.** It moves no stock, and an emptied lot is still what a recall follows; a typo in
    its code matters as much after the goods have gone.
28. **The date bound is checked under the lock, after the key, with the action's one clock
    read.** A second clock read at the boundary could disagree with the first across midnight;
    the boundary keeps every check that needs no clock.
29. **F1 uses a reason no release knows, written past the check by the test itself.** A test
    built on `lotted` goes red the day B teaches the reason, and then nothing guards the rule
    PI13 relies on. The check is put back `NOT VALID` in the same transaction, so it refuses
    every later insert; only this test's schema, new for each run, is touched.
30. **Browser tests on the fake API run on a pinned day; those on the real stack work their
    dates out from today, a week clear of it.** The ten-year bound rules out the suite's usual
    far-future date.

31. **No guard test that another tenant's expired lot leaves this tenant's available alone.** The
    sum is keyed by this tenant's variants and the composite foreign keys tie a lot to its
    tenant, so no local mutation makes such a test fail; I2 and M3 carry the isolation, and AV1
    shows one variant's expired lot not lowering another's.

### Open for Jason (does not block the build)

- Should the owner be able to deliver an expired lot after a warning (Odoo), instead of only by
  correcting its date?
- Should stopping lot tracking be refused while an expired lot holds stock, instead of warning
  (decision 26)?
- Is 30 days the right first view, and should expired goods also show on the Orders screen?
- How long must lot and delivery records be kept? No period was found (research 8); nothing is
  deleted meanwhile.
- The app never says selling expired food is illegal; a lawyer should say what it may say.
- Should a person be able to choose the lot at delivery when they did not ship the oldest?

## 7. Playbook row

Add `PI12 | Lots and expiry (parity increment 12): lot tracking per product, a code or an expiry
per lot, first-expiry-first-out at delivery, expired goods not available, the expiring list, a
lot's trace | P1; priority proposed, not set by Jason | plan
docs/superpowers/plans/2026-12-30-lots-and-expiry.md | PI11, SF2`. The decision register gains ADR
0025 as proposed until Jason merges it. "no lots or expiry (increment 12)" leaves line 47 of
`docs/gap-analysis-vs-itemcount.md` with PR B; PR A says there what is built and what is not.

## 8. Refreshed on 2026-12-30

Read on `sf2-long-words-on-phones` at `28a56f9`; nothing was built or run. The decisions of
section 6 stand. What follows was decided by Claude under Jason's delegation of 2026-12-30, not by
Jason, and he can overrule each.

Confirmed as written: V22 is the next migration; SF2 changed no behaviour, operation or count of
the API and did not bring F1's fix; `AccessTable` 31 and 40; `Audit.Action` 34 and `Audit.Field`
19; `Stock` 271 lines and `StockLists` 259; `OwnerStockResource` 9 operations; the owner's eleven
links and the staff's six; every helper of "Hooks" by name; the spec lines of the app bar; no
constraint refuses an empty text as a recorded value.

Changed, and why:

1. `GET /lots/{lotId}` is in `OwnerLotResource`. The pinned `AREAS` cannot give one path to two
   resources. Overrule by changing `AREAS` to tell verbs apart; nothing else depends on it.
2. X2 is a red test, not a guard: `StockStructureTest` allows one assignment of `onHand` and the
   lot needs a second. The alternative, a lot's on hand written by SQL, hides the write from the
   test that exists to see it.
3. `LotViews` is new in A (A already answers `LotView` and `LotChangeView`), and
   `MAX_OPEN` is `MAX_WITH_STOCK`, since `StockLists` has a `MAX_OPEN` that means something else.
4. F1 puts back the definition it read, not a list typed in the test, so M3 and PI13 need no edit
   of it.
5. The lot is looked up with the database's `lower`, and tests use ASCII codes: Java and a C-locale
   database fold other letters differently, and a mismatch would be a 500 from the unique index.
   Whether a code may hold such letters at all is left as it was: it may.
6. E1b and E3b are new: SF2 made "no sideways scroll for a word with no space" a rule of the
   dashboard, and a lot's code is such a word.
7. The pinned figures of `AuditCoverageTest` (46, 36, 2), the phone test of the Products header
   and the README's lines were not in the plan and are now.

Left for the builder's first cycle, each a check and none a decision: that `lots/expiring` beside
`lots/{lotId}` resolves as written in RESTEasy; the 390 px fit of the lots table (E1, E1b) and of
the Products header with the Price tiers button (E3); that dropping and re-adding the reason
check inside F1 disturbs no other test of the run (it takes the table's exclusive lock for one
short transaction); that the four tests which click "Stock" from Products pass through the bar.

## 9. Corrected after the review of PR A

Decided by Claude under Jason's delegation of 2026-12-30, not by Jason; he can overrule each.

1. **A shortage without a lot is cleared by counting each lot and then the variant.** The plan
   said "count the lots", which cannot clear one: a count of a lot moves the lot and the level by
   as much, so what is without a lot stays, and after a rollback it makes a right total wrong (7 on
   hand with 10 in a lot becomes 4 on hand with 7 in it). Only the variant's count (decision 5)
   moves the goods without a lot. When a delivery emptied every lot there is none to count, and the
   variant's count is all there is to do. The operations and what they move are as they were; the
   sentence, `deploy/README.md`, `api/README.md` and V22's header now say this, and
   `LotPreviousReleaseApiTest` holds it. A lot count that takes its difference out of the goods
   without a lot was the alternative: it breaks "level and bucket always change by the same
   amount", on which every sum rests. ADR 0025's Consequences need the same words before it merges.
2. **A date is text of four, two and two digits, checked before the key.** It needs no clock, so
   it belongs with the shape of the body (section 3, order of the checks), and a year PostgreSQL
   has no date for never reaches it. Which years are taken stays a rule, after the key.
3. **A code is trimmed of every space nobody sees**, before it and after it: spaces of every kind,
   the no-break ones too, controls, and format characters such as the zero-width space. "Trimmed"
   was built as Java's `trim()`, which stops at U+0020, so through the API `A1` and a no-break
   space was a second lot (T15) and a no-break space alone was a code. Java's `strip()` leaves the
   no-break spaces too. It is the set `VariantRules` calls unseen in a label. One inside a code
   stays: it was typed there, and taking it out would change what the pack says.
4. **The sum of a variant's lots leaves the emptied ones out, and gets no index.** The figure is the
   same. PostgreSQL still reads the emptied lots to pass over them: with a new lot each day for
   three years, 50 variants took 7 ms instead of 17 on a scratch table. An index of the lots with
   stock alone would end that (under 1 ms) and can be added by any later migration, once a
   business's figures ask for it.

## 10. Corrected after the review of PR B

Decided by Claude under Jason's delegation of 2026-12-30, not by Jason; he can overrule each.

1. **The history says which way goods moved between a lot and none.** WB1 fixed "Sorted into a lot"
   for every `lotted` movement, which says the opposite of a lot that was emptied, on the page a
   recall starts from. A movement that names a lot is "Sorted into a lot" or, below 0, "Taken out
   of the lot"; the one of the goods in no lot is "Moved between lots and no lot", with its change
   saying which way. Overrule by changing the wording in `web/lib/dashboard/stock.ts`; no rule
   depends on it.
2. **A receipt or a sort sent again after its lot was corrected is 409, not the 200 of T9.** The key
   is compared with the code and date the lot has now, because no movement stores what was typed.
   That request writes nothing twice. A 200 needs those two on the movement, a migration, and B has
   none; it can come with the next item that has one. `LotCorrectApiTest` holds the 409. What is left:
   the dialog takes a new key after a 409, so a person who presses Save again can receive or sort
   twice. It takes an answer that was lost and a correction of that same lot before the retry, and the
   dialog first says "On hand is now N" (of a sort, "Without a lot is now N") "... or an earlier save
   went through: check before saving again", unless other movements put that figure back.
3. **K8 is new in `LotConcurrencyTest`**: two sorts of 3 from 4 without a lot, both waiting for the
   level, answer 201 and 422 "Only 1 without a lot". T11 and T12 name the case and K1 to K7 did not.
4. **"Without a lot" is said of a product with no lots when something else on its order was of one.**
   It is true of those goods, and the operation does not say which products have lots. Only an order
   with nothing of a lot has no "Lots delivered". `lots.test.ts` holds both.
