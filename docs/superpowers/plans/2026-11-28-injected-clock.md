# Plan: one injected clock, and HTTP tests at fixed times

Date: 2026-11-28. Work item: code review fix 3 ("Inject a `java.time.Clock` into the
services, then add HTTP tests at fixed times around the cut-off"). Rule: `CLAUDE.md`, "Code
that reads time takes a `java.time.Clock`, so tests run at fixed times, including the 16:00
Manila cut-off" and "Collaborators and the clock are injected, not called through statics".
No migration. No OpenAPI change. No behaviour change in production.

## 1. Scope and non-goals

In scope:

- Every read of the current time in `api/src/main` goes through the injected `Clock`.
  Today `Orders` (`Instant.now()` for the delivery date, `Times.now()` for `placedAt`) and
  `Quotes` (`LocalDate.now(Orders.ZONE)`, five `Times.now()`) read it statically.
  `OrderActions`, `Discrepancies` and `ResellerLinks` already inject it.
- `Times.now()` without a clock is removed, so a static read cannot come back unnoticed.
- A test seam: tests can pin the clock the application uses, through HTTP, and release it.
- HTTP tests at fixed instants for each time-dependent rule: the delivery cut-off, quote
  expiry, reseller link expiry, and the timestamps the API records.
- `SettingsPreviewApiTest` stops recomputing the expected date from the wall clock.

Non-goals (YAGNI):

- No clock in the web app beyond what exists (`now` arguments are already there).
- No per-tenant time zone work, no change to `Orders.ZONE`, no change to any rule.
- No setting, header, parameter or endpoint that moves the clock. The seam exists only in
  `api/src/test`.
- Database-side `now()` in migrations and test fixtures stays.
- Statics other than time (`Owners.tenant`, `Orders.price`, ...) are fixes 4 to 6, not this.

## 2. Threat model

Assets: the rules that depend on time (cut-off, quote validity, link expiry) and the
recorded timestamps (order history, reports), which are evidence in a dispute.

Actors: owner; reseller holding a link; anonymous caller; owner of another tenant.

Entry points: `GET /api/order/{token}`, `POST /api/order/{token}/orders`, the quote
endpoints (create, send, accept, decline, read), `GET /api/settings/preview` or its current
path, every endpoint that records a timestamp.

| # | Abuse case | Control | Test |
|---|---|---|---|
| F1 | An order placed after the cut-off gets the earlier delivery date | The delivery date is computed from the injected clock in the business zone; the boundary instant behaves as `DomainRulesTest` says | K1 |
| F2 | The caller supplies the time (a body field, header or query parameter) to move the cut-off or an expiry | Nothing in a request reaches the clock; unknown fields are ignored | K2 |
| F3 | A quote is accepted after its validity ended | Expiry is computed from the injected clock; accept is refused the day after `validUntil`, allowed on it | K3 |
| F4 | A reseller link is used at or after its expiry instant | `token_expires_at > now` with the injected clock; 404 at the exact instant and after, served one microsecond before | K4 |
| F5 | Recorded timestamps drift from the time the rule used (two reads of the clock in one action) | One read per action where the rule and the record must agree; recorded `placedAt`, quote and order event times equal the pinned instant | K5 |
| F6 | The test seam ships in the production artifact and lets something move time | The pinnable clock lives in `api/src/test`; `api/src/main` has one producer returning `Clock.systemUTC()`; no main class has a clock setter | K6 |
| F7 | A static time read comes back later | No `Instant.now()`, `LocalDate.now(`, `LocalDateTime.now(`, `ZonedDateTime.now(`, `OffsetDateTime.now(`, `System.currentTimeMillis` or `Clock.system` in `api/src/main` outside `Clocks` | K6 |

## 3. Design

- `Orders` and `Quotes` inject `Clock`. Static helpers that read time (`Orders.delivery`,
  the quote "today" helper) take the instant or date as a parameter from their caller; each
  public service method reads the clock once and passes the value down.
- `Times.now()` (no argument) is deleted; `Times.now(Clock)` stays.
- Test seam, in `api/src/test` only: a `Clock` subclass (`TestClock`) that delegates to
  `Clock.systemUTC()` until a test pins it to an instant and returns to it on reset, and an
  `@Alternative` producer with a priority that replaces the `Clocks` bean in tests. If CDI
  cannot replace a `@Singleton` producer that way, the smallest change to `Clocks` that
  allows it is acceptable (for example its scope), with the reason in the commit body; a
  setter or a config switch in main is not.
- Every test that pins the clock releases it in `@AfterEach`. Tests that create data
  through HTTP while the clock is pinned in the past or future must not break the
  wall-clock assumptions of other tests in the same class.
- Postgres stores microseconds: pinned instants are whole microseconds.

## 4. Test list

Fixed instants are written in the tests as Manila local times converted to `Instant`, on a
weekday whose following days are delivery days in the fixture.

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| K0 | Pinning the test clock changes what the application records: an order placed at a pinned instant has that `placedAt` | `api/ClockApiTest` (new) | the seam does not exist; `Orders` reads the system clock |
| K1 | Cut-off through HTTP: catalog and placement at 15:59:59.999999, at 16:00:00 and at 16:00:00.000001 Manila give the delivery dates `DomainRulesTest` gives for the same instants; a 00:00 cut-off never selects tomorrow; the settings preview agrees | `api/CutoffApiTest` (new), `SettingsPreviewApiTest` | static clock |
| K2 | A `now`, `placedAt` or `clock` field in the order body, and `Date` / `X-Now` headers, do not change the delivery date or `placedAt` | `api/CutoffApiTest` | guard; passes when written, say so |
| K3 | A quote valid until day D: at 23:59:59 Manila on D it is `sent` and can be accepted; at 00:00:00 on D+1 it reads as expired and accept is 409; `createdAt`, `sentAt`, `cancelledAt`, `declinedAt` equal the pinned instants | `api/QuoteClockApiTest` (new) | static clock |
| K4 | A link with `token_expires_at = T`: catalog is 200 one microsecond before T and 404 at T and after | `api/ResellerLinkApiTest` | the clock cannot be pinned |
| K5 | Order history events of place, confirm, deliver and mark paid, and a filed discrepancy report, carry the pinned instants | `api/ClockApiTest` | the clock cannot be pinned (place) |
| K6 | Source scan of `api/src/main`: no static time read outside `Clocks`; `Clocks` produces `Clock.systemUTC()`; `Times` has no no-argument `now` | `domain` or `api` test, e.g. `ClockUsageTest` (new) | `Orders`, `Quotes` and `Times` still read statically |

## 5. Commit sequence

1. `docs: plan the injected clock` (this file, alone).
2. Cycle 1, seam and orders: `test:` K0, K1, K2, K5 → `feat:` or `fix:` `Orders` injects the
   clock, test seam in place → `refactor:` or reason.
3. Cycle 2, quotes: `test:` K3 → `fix:` `Quotes` injects the clock → `refactor:` or reason.
4. Cycle 3, links and the guard: `test:` K4, K6 → `fix:` remove `Times.now()` and whatever K6
   still finds → `refactor:` or reason.
5. `docs:` `api/README.md` (how tests pin time), playbook status.

The test seam itself is test code: it arrives in the first `test:` commit. If production
code must change for the seam to bind, that change is in the `feat:`/`fix:` commit.

## 6. Open questions

None.
