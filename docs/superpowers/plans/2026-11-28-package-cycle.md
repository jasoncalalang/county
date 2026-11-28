# Plan: break the `api` and `persistence` package cycle

Date: 2026-11-28. Work item: code review fix 6 ("Break the `api` ↔ `persistence` cycle:
services return domain results and throw domain exceptions; `api` maps to `Views` and
`Problem`"). Rule: `CLAUDE.md`, dependency inversion ("Packages depend downward only: `api` →
services → `domain`. Services return domain results and throw domain exceptions; only `api` maps
them to `Views` and `Problem`. Collaborators and the clock are injected, not called through
statics"). No migration. The wire contract does not change: same paths, status codes, bodies,
error details and field keys, and `api/contract/openapi.yaml` is byte for byte the same.

## 1. Scope and non-goals

State today: every resource in `api` calls a service in `persistence`, and 13 of the service
classes import `api` back: `Views` (return types), `Problem` (52 throws: 20 not found, 10
conflict, 21 field errors, 1 sign-in), and `Inputs` (parameters). `Owners.tenant(subject)` is a
static that eight services call, with `Owners.view` and `Owners.cutoff` beside it. `domain` is
plain Java and imports neither package. Apart from `IdentityPersistenceTest`, the tests drive the
application over HTTP, so they pin the behaviour this item must keep.

In scope, in this order:

1. **Domain exception.** One class, `domain/Refusal extends RuntimeException`, with
   `Kind { UNAUTHENTICATED, NOT_FOUND, CONFLICT, INVALID }`, a `detail` and an `errors` map, and
   the factories `notFound()`, `conflict(detail)`, `field(name, message)`, `unauthenticated()`.
   It knows no status code. `api/Problems` maps the kind to 401, 404, 409 or 422 and writes the
   same body `Problem` writes today. Every `Problem` thrown in `persistence` becomes a `Refusal`
   with the same detail and the same field key. `Problem` stays in `api` for the resources and
   the mapper. One class and not four, because the mapper only needs the kind (YAGNI).
2. **Domain results.** `domain/Results`, nested records that mirror `Views` one for one but
   hold typed values: `Instant`, `LocalDate`, `LocalTime`, `BigDecimal`, and the status and
   actor enums. Services return these. Per-area mappers in `api` turn them into `Views`:
   `BusinessViews` (me, business, settings preview), `CatalogViews` (products, tiers, tier
   prices, production run), `ResellerViews`, `OrderViews`, `QuoteViews`, `DiscrepancyViews`.
   Mappers are pure static functions with no state and no I/O; that is formatting, not a
   collaborator. The text forms (`wire()`, the `Times.instant` and `Times.clock` formats) move
   to the mappers; `Times.now(clock)` stays. The reseller's `orderLink` stays computed in
   `Resellers`, which owns `county.public-url`; the result carries it as text.
3. **Inputs.** Services stop taking `Inputs`. A resource passes validated values: plain
   arguments where there are one to four (`createReseller(subject, name, mobile)`,
   `deliver(subject, id, paid)`, `resolve(..., note)`), and a small domain record where a list or
   a group travels together: `domain/Requests.Line(productId, quantity)`,
   `Requests.ReceivedLine(productId, receivedQuantity)`,
   `Requests.Product(name, unit, price, active)`,
   `Requests.Settings(name, cutoff, deliveryDays)`. `Inputs`, its bean validation and `Storable`
   stay in `api`, at the boundary. A service method keeps its nullable argument only where null
   already means a value today (`active` unset, a reseller's tier cleared); do not add any.
   `cutoff` keeps being parsed where it is parsed today, so the order of errors does not move.
4. **Injected tenant lookup.** `persistence/Tenants` (`@ApplicationScoped`) with
   `Business of(String subject)` replaces the static `Owners.tenant`. Services inject it.
   `Owners.view` and `Owners.cutoff` lose their other callers through steps 2 and 3. Other
   package-private statics that only compute from their arguments (`Orders.delivery`,
   `Quotes.status`) stay; a static that reads the database from another class
   (`Orders.resellerNames`, `Orders.order`, `Orders.view`) moves to an instance method of the
   bean that owns it, injected where it is used.
5. **A dependency test** so the cycle does not come back.

Non-goals:

- No behaviour change, no endpoint, no renamed path, no change to `web/`, no migration.
- No change to transaction boundaries, lock modes or lock order (ADR 0013, ADR 0015), or to
  where the clock is read (after the last row lock).
- No rename of the `persistence` package to `services`, and no split of entities from services.
- No new dependency (no ArchUnit, no MapStruct). The dependency test scans sources, as
  `ClockUsageTest` and `StatusLiteralTest` do.
- No interface in front of a service or a mapper.

## 2. Threat model

Assets: tenant data behind every endpoint; reseller tokens and order links; the uniform error
body. Actors: owner; reseller holding a link; anonymous caller; owner of another tenant. Entry
points: every operation, since every service signature changes.

| # | Abuse case | Control | Test |
|---|---|---|---|
| C1 | A refusal maps to the wrong status or a different body (a 404 becomes a 500 and leaks that a row exists; a field key moves) | `Problems` maps each `Refusal.Kind`; body members unchanged | D1, D5 |
| C2 | Unknown, blocked and expired reseller tokens stop answering the same 404 | `ResellerLinks` throws `Refusal.notFound()` for all three | D5 (`ResellerLinkApiTest` unchanged) |
| C3 | The injected tenant lookup takes the tenant from anywhere but the verified subject, or a service skips it | `Tenants.of(subject)` is the only lookup; `Owners.tenant` is gone | D3, D5 (`IsolationApiTest` unchanged) |
| C4 | A mapper puts a field on the wire that the view did not carry (another reseller's token, an internal id, a tenant id) | `Results` mirror `Views` field for field and hold no tenant id; contract unchanged | D4, D6 |
| C5 | A refusal thrown after a write no longer rolls the transaction back | `Refusal` is a `RuntimeException`; no `dontRollbackOn` anywhere | D2 |
| C6 | A stack trace or SQL reaches a response through the new exception path | `Problems` writes only kind, detail and errors; anything else stays the generic 500 | D1 |
| C7 | Validation is lost when resources unpack `Inputs` (a bound, `@Valid`, `@Storable`) | Annotations and `Inputs` do not change; rejection tests unchanged | D5 |
| C8 | Locking or the clock read order shifts while signatures change | Non-goal, pinned by the existing concurrency and clock tests | D5 |
| C9 | The cycle returns | Dependency test | D3 |

## 3. Test list

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| D1 | `Problems.toResponse` answers a `Refusal` of each kind with 401, 404, 409, 422, the matching title, the refusal's detail and its `errors` map, as `application/problem+json`; an unrelated `RuntimeException` is still the generic 500 with an empty `errors` map and no message text | `api/RefusalMappingTest` (new, plain unit test) | `Refusal` exists but `Problems` answers it 500 |
| D2 | Placing an order whose second line names an unknown product answers 422 and leaves no order, line or event row for that reseller; the same for a quote | existing test if one pins it, else `api/RefusalRollbackApiTest` (new) | guard; passes when written, say so |
| D3 | No file under `persistence` or `domain` imports `ph.com.ridgewell.county.api` (wildcard or named) or uses it fully qualified; no file under `domain` imports `persistence`, `jakarta.` or `io.quarkus`; no source contains `Owners.tenant(`; no file under `persistence` names `Response` or `WebApplicationException` | `PackageDependencyTest` (new, source scan, lists every offending file and line) | 13 service classes import `api` |
| D4 | No record in `domain/Results` has a component named `tenantId`, and each `Results` record has the same component names as the `Views` record of the same name, in the same order | `PackageDependencyTest` | `Results` is empty when written |
| D5 | The full existing suite passes unchanged after every refactor commit. The only test edit allowed is the `IdentityPersistenceTest` call into `Owners`, if its signature moves | all | n/a |
| D6 | `verifyOpenApi` green and `git diff main -- api/contract/openapi.yaml` empty | build | n/a |

## 4. Commit sequence

A refactor under test, as the split was. Each refactor commit builds and keeps D5 green; D3 and
D4 turn green area by area and are fully green only after commit 10. Say so in each body, with
the D3 offenders still left.

1. `docs: plan breaking the api and persistence package cycle` (this file, alone).
2. `test:` D1 with the `Refusal` signature (red on the 500), D2 (guard), D3 and D4 (red).
3. `fix:` `Problems` maps `Refusal` (D1 green).
4. `refactor:` services throw `Refusal`; no `Problem` in `persistence`.
5. `refactor:` `Tenants` replaces the static `Owners.tenant`.
6. `refactor:` identity, settings and the preview return `Results`; `BusinessViews`;
   `Requests.Settings`.
7. `refactor:` catalog, price tiers and the production run; `CatalogViews`; `Requests.Product`.
8. `refactor:` resellers; `ResellerViews`.
9. `refactor:` orders and order history; `OrderViews`; `Requests.Line`; the database-reading
   statics of `Orders` become instance methods.
10. `refactor:` quotes and discrepancy reports; `QuoteViews`, `DiscrepancyViews`;
    `Requests.ReceivedLine`. D3 and D4 fully green.
11. `docs:` playbook status; `AGENTS.md` or `api/README.md` where they name the old shape.

If commit 9 or 10 grows past about 500 changed lines, split it by service, not by layer.

## 5. Corrections found while building

- D2: an unknown product on a line answers 404, not 422; an inactive one answers 422. The rollback
  test pins both, and adds first sign-in with a bad cut-off, where a write does precede the refusal.
- Scope 3: the reseller's tier is not kept as one nullable argument. `PriceTiers` has
  `assignResellerTier` and `clearResellerTier`, and the resource picks one, because
  `ResourceStructureTest` and the one-method-per-action rule forbid the nullable id.
- `Refusal` is complete in the `test:` commit: D1 has to fail on the 500, which a stub cannot do.
- One refactor commit beyond the sequence: `Wire.parse`, the inverse of `wire()`, replaces nine
  repeated conversions.

## 6. Open questions

None that block. One to report, not to act on: `status=` and upper case are read differently by
the quote list and the report list (found in fix 5). Behaviour stays as it is here.
