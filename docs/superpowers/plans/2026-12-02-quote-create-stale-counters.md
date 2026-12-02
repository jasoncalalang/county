# Plan: creating a quote reads the business under its lock

Date: 2026-12-02. Work item: bug fix found in review, reproduced on `main`. Branch
`fix-quote-create-stale-counters`, stacked on `pi2-order-windows`. Rules: `CLAUDE.md`
(concurrency and replay; a bug gets a reproducing test before its fix), ADR 0013 (numbers come
from a counter on the business row, lock order reseller, business, products, order), ADR 0015.
No migration (next free version stays V12). No OpenAPI change.

## 1. Scope and non-goals

The defect, as reported:

> `Quotes.java:88` calls `tenants.of(subject).id`, which loads the Business entity unlocked.
> `Quotes.java:96` then calls `Business.findById(tenant, PESSIMISTIC_WRITE)`. That finds the
> already-loaded entity, so it only takes the row lock and does not re-read the row. The quote
> number comes from a stale `nextQuoteNumber`. Business has no `@DynamicUpdate`, so the flush
> writes stale `next_order_number` and `next_quote_number` back.

Reproduced: a transaction holding the row raised both counters by 41 and committed while
`POST /api/quotes` waited; the answer was 201 with quote number 1 and the row ended at
`next_order_number=1, next_quote_number=2`. Every later placement and acceptance then collides
on `UNIQUE (tenant_id, number)` (500), and two concurrent creates can take the same number.

In scope:

- `Quotes.create` reads the business for the first time under `PESSIMISTIC_WRITE`, after the
  reseller share lock, so the number it takes, the `deliveryDate` it computes
  (`Orders.delivery(business, now)`) and every column it flushes are the row as committed.
- `Tenants.idOf(subject)`: the tenant id with no `Business` entity loaded.
- `api/README.md` lock note, and the Javadoc of `Quotes` and `Tenants`.

Audit of every other `Business` load in `persistence/` (done for this plan; the builder
re-checks with `grep -rn "Business\b\|tenants\." api/src/main/java` and says so in the `fix:`
body):

| Path | Loads | Verdict |
|---|---|---|
| `Orders.place` | `links.resolve` (reseller only), then `Business.findById(.., PESSIMISTIC_WRITE)` | first load is locked; correct |
| `Quotes.accept` | same as placement | correct |
| `Owners.saveSettings`, `OrderWindows.save` | `tenants.lockedOf` | fixed on this branch (`BusinessSaveLockApiTest`) |
| `Owners.me`, `Owners.settings`, `ResellerCatalog`, `OrderHistory` | unlocked, read only, never modified | no write, nothing flushed |
| `OrderActions`, `Discrepancies`, `Catalog`, `PriceTiers`, `Resellers`, `Orders` and `Quotes` reads, send, cancel | `tenants.of(subject)` for the id (and the name in `OrderActions`); no later locked load, no field written | not the pattern |
| `Quotes.create` | unlocked, then locked, then `nextQuoteNumber++` | **the only instance** |

The only writers of the counters are `Orders.place`, `Quotes.accept` and `Quotes.create`.

Non-goals:

- No `@DynamicUpdate` on `Business`: it would hide the stale write of the other counter but not
  the stale quote number.
- The other `tenants.of(subject).id` callers stay as they are. Moving them all to `idOf` would
  remove the hazard for future code; it is not this item (proposed follow-up, not decided).
- No change to the lock order, the endpoint, its validation, its responses or the web.
- No retry, no sequence, no repair of rows already damaged in a deployed database.

## 2. Threat model

Assets: the business row's `next_order_number` and `next_quote_number` (availability of
ordering for the whole tenant), its settings and window columns, quote numbers. Entry point:
`POST /api/quotes` (owner bearer token), racing `POST /api/order/{token}/orders`,
`.../quotes/{id}/accept`, `PUT /api/settings`, `PUT /api/settings/order-window` and another
`POST /api/quotes`.

| # | Actor | Abuse case | Control | Test |
|---|---|---|---|---|
| A1 | owner; reseller holding a link (timing only) | A quote created while a placement, acceptance or another create holds the row rewinds the counters; later placements and acceptances answer 500 until someone repairs the row. A reseller can widen the window by placing orders but cannot create quotes | first read of the business is the locked one | T1 |
| A2 | owner (two tabs, a retry) | Two creates take the same quote number: a duplicate, or a 500 for the second | same | T1 (the holder numbers a quote as a concurrent create does) |
| A3 | owner | A settings or window save committed while the create waited is written back as it was read, and the quote's delivery date uses the old cut-off and days | same | T1 (name), T2 (date) |
| A4 | owner of another tenant | `idOf` resolves a tenant from anything but the verified subject, or a reseller id of another tenant is accepted | `idOf` takes only the subject; the reseller is still read `inTenant` | T3 (existing `QuoteIsolationTest`, unchanged) |
| A5 | signed-in subject with no business; anonymous caller | `idOf` answers something other than the 404 `of` gives; the endpoint opens up | `idOf` throws `Refusal.notFound()`; `@Authenticated` untouched | T4, T5 |
| A6 | any | The new lookup locks the business before the reseller and can deadlock with a placement | `idOf` takes no lock; `lockedOf` is not used here | T6 (existing lock tests), review of the SQL |

No new input, secret, log line or response field.

## 3. Design

Choice: **id-only lookup**, not `em.refresh(business, PESSIMISTIC_WRITE)`.

- Refresh would also be correct (one `SELECT ... FOR UPDATE` that re-reads), but it leaves a
  stale managed `Business` in the unit of work between line 88 and the refresh and makes
  correctness depend on a call a later edit can drop or reorder without any test of structure
  noticing. With `idOf` there is no unlocked entity to be stale: `Business.findById(tenant,
  PESSIMISTIC_WRITE)` is the first load, so Hibernate reads the row in the locking select, and
  under READ COMMITTED that select returns the version committed by whoever it waited for.
- It is the same shape as the two correct paths (`Orders.place`, `Quotes.accept`), which hold
  only an id before the locked load. `Quotes` needs no `EntityManager`.
- It cannot be `tenants.lockedOf`: that locks the business before the reseller (ADR 0013).
- Statement count is unchanged: identity, id projection, reseller, locked business.

Changes, all in `persistence/` (`api` → services → `domain` untouched; nothing oversized is
grown: `Tenants` is 31 lines, `Quotes.create` changes one line):

- `Business.idOwnedBy(long userId)`: a projection of the id only
  (`select b.id from Business b where b.ownerUserId = ?1`, parameterised), `null` when none.
  It must not return or load a `Business`.
- `Tenants.idOf(String subject)`: `long`, or `Refusal.notFound()` exactly as `of`.
- `Quotes.create`: `long tenant = tenants.idOf(subject);`. Nothing else moves; the reseller
  share lock, the business write lock, `Times.now` after the locks and `pricing.price` keep
  their order.

Lock targets: unchanged (reseller share, business write, products share by ascending id).
Migrations: none. OpenAPI: none (`verifyOpenApi` passes unchanged).

## 4. Test list

New class `QuoteCreateLockApiTest` (`@QuarkusTest`, modelled on `BusinessSaveLockApiTest`:
`DiscrepancyFixtures.shop`, `BlockedRequest.whileHeld(source, held, true, request)`, the create
body of `QuoteLockClockApiTest.aCreateThatWaitsRecordsTheTimeItGotTheLock`). The holder takes
`SELECT id FROM business WHERE id = ? FOR UPDATE`, updates, and commits once the request waits.

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| T1 | Holder: `next_order_number + 41`, `next_quote_number + 41`, `name = 'Renamed elsewhere'`. The create answers 201 with `number` 42; the row holds `next_order_number` 42, `next_quote_number` 43, name `Renamed elsewhere`; the one stored quote of the tenant has number 42 | `QuoteCreateLockApiTest.creatingAQuoteKeepsTheNumbersAndTheSettingsThatCommittedWhileItWaited` | assertion: number 1, row 1 / 2, old name |
| T2 | Clock pinned at Monday 2026-11-16 10:00 Manila (released in `@AfterEach`). Holder: `delivery_days = '{6}'`. The quote's `deliveryDate` is `2026-11-21`. The builder confirms the fixture's own days give another date, else picks a day that does | `QuoteCreateLockApiTest.aQuoteCreatedAfterAWaitIsDatedByTheDeliveryDaysThatCommitted` | assertion: date from the days read before the wait |
| T3 | Isolation: another tenant's reseller id in `POST /api/quotes` is 404 and writes nothing | `QuoteIsolationTest.anotherTenantsQuotesAndResellersAreNotFound` (existing; add the create case only if it is not already there) | guard, passes when written |
| T4 | A signed-in subject with no business posting a valid quote body gets 404 `application/problem+json` | `IsolationApiTest.anOwnerWithNoBusinessCannotCreateAQuote` (beside `anOwnerWithNoBusinessCannotSaveAWindow`) | guard, passes when written; pins `idOf` to `of`'s refusal |
| T5 | An anonymous `POST /api/quotes` is 401 | `OwnerAuthApiTest` (existing, unchanged) | n/a |
| T6 | Lock order and clock tests pass unchanged: `QuoteConcurrencyTest`, `QuoteLockClockApiTest`, `BusinessSaveLockApiTest`, `RefusalRollbackApiTest` | existing | n/a |

No validated field is added or changed, so there is no new rejection test; `QuoteApiTest`'s
stay green. The `test:` commit needs no stub signature: T1 and T2 fail on assertions.

## 5. Commit sequence

1. `docs: plan the quote creation stale counter fix` (this file, alone).
2. `test: creating a quote keeps the numbers and the settings that committed while it waited`
   T1 to T4; red: T1, T2. Body: the failing names and their assertion messages.
3. `fix: creating a quote reads the business only under its lock` `Business.idOwnedBy`,
   `Tenants.idOf`, the one line in `Quotes.create`. No test changes. Body: the audit result of
   section 1.
4. `refactor:` only if step 3 left `Tenants` resolving the identity in two copies; else the body
   of 3 says there is nothing to clean up.
5. `docs: creating a quote resolves the tenant by id, in the API README and the Javadoc`
   the lock note's `quote` entry ("Creating a quote takes no quote lock ...") gains: the tenant
   is resolved by id (`Tenants.idOf`), so the locked read is the first read of the business; a
   workflow that numbers from the business row never loads it unlocked first. `Tenants.of` in
   the layering paragraph mentions `idOf`. `Quotes` and `Tenants` Javadoc say the same.

Checks before review: `cd api && COUNTY_TEST_SCHEMA=county_test_$(date +%s) ./gradlew build`.
Web is untouched.

## 6. Open questions

None for the fix. For Jason, outside this item: whether a deployed database needs its counters
checked against `max(number)` of orders and quotes (the defect is on `main`).
