# Plan: delivery calendar

Date: 2026-12-23. Work item: `PI7`, parity increment 7 of
`county-architecture/design/2026-12-01-itemcount-parity-roadmap.md` (ADR 0020), which is playbook
row `W9`. ADRs that govern it: 0009 (the schema works for the
previous release), 0012 (an order's delivery date never changes after placement), 0013 and 0015
(lock order, tenant from the credential, a foreign row is a 404), 0020, 0021 PD5 and PD9, and 0022
(only the owner changes settings; every operation declares its level). Functional spec section 1
("Delivery date: computed by the server, never chosen"), 4.4, 5.1 and 5.7. It sits beside
`docs/superpowers/plans/2026-12-02-moq-and-order-windows.md` (PI2).

Planned against `main` at `972e0ef`. Refreshed 2026-12-23 on branch `pi7-delivery-calendar`, cut
from `pi6-audit-log` at `adb9ce1` (H3, E2E1 and PI6), just before the build: section 8 lists what
was checked and what changed. PI8 is built after it, stacked on this branch.

`W9` reads "P2, do not start without a customer". ADR 0020 accepted it as increment 7 after that
line was written, and the playbook's own ADR 0020 paragraph says so; this plan follows the ADR.

No ADR is needed: nothing here weakens tenant isolation, authentication, validation or secrets
handling, and nothing contradicts an accepted ADR. ADR 0020 does not list increment 7 among those
that need their own.

**One pull request**, branch `pi7-delivery-calendar`, stacked on PI6 (audit log), which holds E2E1
and is stacked on H3. About 14 cycles. Every section and every test row belongs to it. The three
parts share one rule (`DeliveryCalendar`) and one migration, so a split would ship a rule with a
missing input.

## 1. Scope and non-goals

The source. Roadmap increment 7: "Holidays and blackout dates, per-day cut-off, per-reseller
delivery days (W9)" (M). Playbook W9: "Current rule is a weekday set plus one cut-off
(`DeliveryDates.compute`). Real needs: holiday/blackout dates, per-reseller delivery day, per-day
cut-off." `docs/gap-analysis-vs-itemcount.md` 4.6: "per-day cut-offs (e.g. Saturday closes
earlier)". Appendix A, Delivery: "restricted weekdays, frequency routes" (shape only).

In scope:

- **Days without delivery.** The owner lists calendar dates on which nothing is delivered, each
  with an optional note ("Christmas Day"). A holiday and a blackout date are the same thing.
- **A cut-off per weekday.** The owner gives a weekday its own cut-off; it replaces the business's
  cut-off for orders placed on that weekday.
- **A reseller's delivery days.** The owner limits a reseller to some of the business's delivery
  days.
- One rule dates every order: placing, a quote's estimate, accepting a quote, the reseller's price
  list, and the settings preview that the Settings line and the Orders default date read.

The rule, stated once. For a reseller, at instant `now`, in Asia/Manila:

1. The cut-off is the one saved for today's weekday, else the business's cut-off.
2. The earliest date is tomorrow when the time is before the cut-off, else the day after (as today).
3. The delivery date is the first date on or after the earliest that is one of the reseller's
   delivery days and is not a day without delivery.
4. A reseller's delivery days are the business's days that are also theirs. A reseller with no
   days of their own, or with none left in common, follows the business's days.

In this plan "closing a day" means making a date a day without delivery. PI2's weekdays on which
no orders are taken are always called "closed weekdays".

Worked examples, cut-off 16:00, delivery Monday to Saturday, week of Mon 16 Nov 2026:

| Calendar | Placed (Manila) | Delivery date |
|---|---|---|
| No delivery Tue 17 | Mon 16, 10:00 | Wed 18 |
| No delivery Sat 21 | Fri 20, 10:00 | Mon 23 |
| Friday cut-off 12:00 | Fri 20, 11:59 | Sat 21 |
| Friday cut-off 12:00 | Fri 20, 12:00 | Mon 23 |
| Friday cut-off 12:00 | Thu 19, 15:59 | Fri 20 |
| Reseller's days: Wed | Mon 16, 10:00 | Wed 18 |
| Reseller's days: Wed; no delivery Wed 18 | Mon 16, 10:00 | Wed 25 |
| Reseller's days: Sun (no longer a delivery day) | Mon 16, 10:00 | Tue 17 |

Rules that follow from ADR 0012, spec 5.7 and PI2:

- The calendar dates new orders only. An order keeps its delivery date whatever is saved later,
  including an order for a date that is then made a day without delivery. Saving that day is
  never refused; the calendar shows how many placed and confirmed orders are still due on it, and
  the owner delivers or cancels them. Confirm, deliver, cancel and mark paid are not gated.
- A day without delivery stops delivery, not ordering. PI2's ordering hours and closed days
  decide whether an order is taken; this calendar decides its date. An order placed on a day
  without delivery, in ordering hours, is taken and dated by the rule.
- The reseller never chooses a date (spec 1, 4.4). The page shows the one computed date; the
  request carries none; the date computed at submit wins (spec 5.1).
- The minimum order (PD9) is tallied against the date the order gets, as it is after the cut-off.
- A quote's `deliveryDate` is the estimate for its reseller when it was created and never changes;
  the order made by accepting it is dated when it is accepted, by the same rule. Accepting is not
  gated by the calendar, as it is not by a minimum or the ordering hours.
- A replayed placement (same key) returns the original order with its original date.

Non-goals (YAGNI):

- No yearly repeat, no list of Philippine holidays, no outbound call, no import of dates.
- No cut-off for one calendar date, no cut-off per reseller, no lead time longer than one day.
- No delivery on a day the business does not deliver on; no routes, no delivery frequency, no
  `deliveryStatus`.
- No date picker and no new field on the reseller's page; the note of a day is never shown to a
  reseller. No "no delivery on ..." line there.
- No automatic cancel, move or notice for orders on a day later made a day without delivery.
- No mark on the Orders or Production run date pickers; their arrows still stop on such a day.
- No staff screen for the calendar; no change to `PUT /settings` or `PUT /settings/order-window`.
- No change to the audit log's tables, its endpoint or its screen's layout: this item adds four
  actions and two fields to its vocabulary and nothing else. A day's note is not recorded.
- No clean-up job for past days. No rate limiting in the API. No new runtime dependency.
- The functional spec (sections 1, 5.1, 5.7) and the roadmap are in `county-architecture`; this
  item does not edit that repository.

## 2. Threat model

Assets: the owner's delivery rules (days without delivery, cut-offs, a reseller's days); the
integrity of the order book (no new order dated on a day the rules exclude, no existing order
changed); the kitchen's production run, which is read by delivery date.

Actors: owner; staff member; removed staff member; reseller holding a link; anonymous caller;
owner or staff of another tenant.

Entry points: the five new operations (section 3); `GET /settings/preview`;
`GET /resellers`, `POST /resellers`, `PUT /resellers/{id}`; `PUT /settings`,
`PUT /settings/order-window`; `POST /quotes`; under a link, `GET /api/order/{token}`,
`POST /api/order/{token}/orders`, `POST /api/order/{token}/quotes/{id}/accept`; the Settings and
Resellers screens; `GET /audit-log` and its screen, which now list this item's four actions.

| # | Abuse case | Control | Test |
|---|---|---|---|
| A1 | Reseller sends a delivery date (a day without delivery, an earlier day, a day that is not theirs), a cut-off, delivery days or a time with an order or an acceptance | `Inputs.Place` and `Inputs.AcceptQuote` carry none; unknown fields are ignored; the server computes the date from its own clock |P6, Q1 |
| A2 | Reseller orders from a page rendered before the day was closed | The date is computed again at submit, after the business lock | P7, K1 |
| A3 | Reseller beats a weekday's cut-off by posting at the instant, or with a request that waited on a lock | The cut-off instant is already after; the clock is read once, after the last row lock | P2, P3, K4 |
| A4 | Reseller limited to some days gets another day by accepting a quote, or by ordering while their days are being saved | Accept uses the same rule; the days are on the reseller row that placement and accept hold for writing, and that the save of the days holds too | Q1, K3, K7 |
| A5 | Reseller is dated by another reseller's days or another tenant's calendar | Every read is by the token's tenant and the token's own reseller row | P4, I1 |
| A6 | Reseller meets a minimum with orders left on a closed day, or is tallied against the wrong date | The tally reads the date the new order gets | P9 |
| A7 | Reseller replays a key to get an order on a day since closed | A replay returns the stored order and creates nothing | P8 |
| A8 | Staff member changes the calendar or a reseller's days | `@Requires(Access.OWNER)` on all five, checked in `AccessFilter` before the body is read: 403, nothing written | T1, the staff walk |
| A9 | Removed staff member reads or changes it | Membership read on every request: 404 | T2 |
| A10 | Owner or staff of tenant B reads or changes A's calendar or A's reseller's days, or B's calendar moves A's dates | Tenant from the caller's membership; days and cut-offs are keyed by date and weekday, so there is no id of A's to guess; A's reseller id is 404; the 403 for B's staff is the same with A's ids | I1, I2, T1 |
| A11 | No credential, or a reseller's link token as the bearer | `@Authenticated`: 401 | `OwnerAuthApiTest` walk (`NAMED` gains the five), I3 |
| A12 | `tenantId` or `role` in a body or query | Never read | I3 |
| A13 | Owner input that breaks dating: weekday 0 or 8, a cut-off that is not `HH:mm`, a weekday twice, a date that is not a date, a past date, a reseller day that is not a delivery day, a note of 81 characters or with a NUL | Typed, bounded inputs; 422 with the `errors` map; `CHECK` and `UNIQUE` constraints behind them | C3, C5, C6, R2, M1 |
| A14 | So many closed days that the date search never ends, or the table grows without bound | A date is between today and two years ahead and unique per business, so there are at most 732 upcoming rows; the search provably ends within `7 x (rows + 1)` days | D6, C5 |
| A15 | An older dashboard's `PUT /settings`, `PUT /settings/order-window`, `POST /resellers` or `PUT /resellers/{id}` clears the calendar or a reseller's days | Those bodies carry none; the stored values stay | C9, R1 |
| A16 | Markup in a day's note reaches a screen | The note is shown only on the owner's Settings screen, as React text; the price list carries no note | E1, P1 |
| A17 | The owner closes a day that has orders and they are silently stranded or silently changed | Orders never change (ADR 0012); `openOrders` on the day and a warning on the screen | C8, W3, E1 |
| A18 | A refusal or a log repeats a rejected note or date, or shows SQL | No logger (`NoLoggingTest`); refusals carry fixed text | C5, C6 |
| A19 | Two saves at once: the same day twice, or a save racing a placement | Every calendar save holds the business row for writing; `UNIQUE (tenant_id, blackout_date)` behind it | K1, K2, K5, K6 |
| A20 | Version skew shows a control that fails, or a stale cut-off | A 404 calendar hides the section; an absent `deliveryDays` hides the action; the cut-off shown comes from the API | W4, W5, W6, E3 |
| A21 | A calendar or reseller-days save commits without its audit entry, a refused or unchanged save leaves one, or one of the four ships unrecorded (PI6 A7, A8) | `AuditLog` (`MANDATORY`) writes the entry in the save's transaction, after its last check and flush, and none when nothing differs; `AuditTable` pins the four operations to their actions | AU2, AU3 |
| A22 | The audit log, which is never purged, gains the owner's free text or a reseller's personal data through this item (PI6 A10) | The note is never recorded; the recorded values are weekdays, times and one date; a reseller is its id | AU2 |
| A23 | A refused call leaves an entry, or an entry names the wrong actor: a staff member's 403, another tenant's 404 (PI6 A9) | Both are answered before the service runs; the actor is `Tenants.caller` of the verified subject, the time the clock read after the last lock | T1, I2, AU2, AU3 |

Residual, accepted: staff see each reseller's delivery days on the reseller list and the computed
dates on orders and quotes (they need both for the daily work, ADR 0022); an order placed in the
moment before the owner saves a day keeps that date (it shows in `openOrders`); the owner can
rename a day's note with no audit entry (the note dates nothing and is not recorded); the owner
can bury an entry under many of their own by adding and removing a day (PI6's X3, owner only
here). Logs gain nothing. Responses stay `no-store`.

## 3. Design

### Rule (`domain`, pure)

- `DeliveryCalendar` (new record): `cutoff`, `cutoffByDay` (`Map<DayOfWeek, LocalTime>`),
  `deliveryDays`, `blackouts` (`Set<LocalDate>`). `cutoffAt(now, zone)` is rule 1;
  `dateFor(now, zone)` is rules 1 to 3; static `effectiveDays(business, reseller)` is rule 4. It
  refuses a null or an empty set of days as `DeliveryDates.compute` does.
- `DeliveryDates.compute` keeps its signature and tests; the `refactor:` makes it call
  `DeliveryCalendar` with no cut-offs and no blackouts, so there is one algorithm.
- `BlackoutDates` (new): `LAST = Period.ofYears(2)`; `check(date, today)` gives the enum
  `ALLOWED`, `PAST` or `TOO_FAR` (today and today plus two years are both allowed).
- `Requests.DayCutoff(int day, String cutoff)`. `Results.DeliveryCalendar(cutoffs, blackouts)`
  with `DayCutoff(day, cutoff)` and `Blackout(date, label, openOrders)`. `Results.Reseller` gains
  `deliveryDays`; `Results.SettingsPreview` gains `cutoff`.
- `Audit` and `AuditChanges` (PI6) gain this item's words: see "Hook into PI6".

### `persistence`

- `DeliveryBlackout` and `CutoffOverride` (new entities); `Reseller.deliveryDays` (`Integer[]`).
- `DeliverySchedule` (new, package-private bean): the one place a calendar is read for dating.
  `of(business, reseller, now)` and `of(tenantId, cutoff, days, now)` each load the tenant's
  cut-offs and its days after today (two parameterised queries, no lock) and return a
  `DeliveryCalendar`.
- **Split, not grown:** `Orders` (213 lines) loses both static `delivery` methods to
  `DeliverySchedule`. `Orders.place`, `Quotes.create`, `Quotes.accept` and
  `ResellerCatalog.catalog` call `schedule.of(business, reseller, now)`; `Quotes` (328 lines
  since PI6) changes two lines and gains one injected field. The catalog's `cutoff` becomes
  `cutoffAt(now)`. `Owners` is not touched; `OwnerResource` changes one argument (below).
- `SettingsPreviews.preview(subject, cutoff, deliveryDays)`, now `@Transactional`: a caller with
  a business (`Tenants.member`) gets `schedule.of(tenantId, ...)` on the unsaved values, anyone
  else a calendar with no weekday cut-offs and no days without delivery; the answer gains the
  cut-off that applies today.
- `DeliveryCalendars` (new service; injects `AuditLog`, `Clock`, `Resellers`, `Tenants`), one
  method per action. `saveCutoffs`, `setBlackout` and `removeBlackout` start with
  `tenants.caller(subject)` and `tenants.locked(caller)`, as `BusinessSettings.save` does (PI6
  removed `Tenants.lockedOf`), and read the clock once after that lock (`Times.now(clock)`): it
  is today for `BlackoutDates.check` and the time of the audit entry. `saveResellerDays` resolves
  the caller the same way and never locks the business (the reseller is the first lock, ADR
  0013). Each save ends with its audit entry (below):
  - `view(subject)` (`Tenants.of`): cut-offs by weekday; days from today on, by date, each with
    the count of the tenant's `placed` and `confirmed` orders for it (one grouped query, statuses
    bound from `OrderRules.Status`).
  - `saveCutoffs(subject, cutoffs)`: a weekday twice is a 422 on `cutoffs`; replaces every row.
  - `setBlackout(subject, date, label)`: parses the date (`Orders.date`), refuses `PAST` and
    `TOO_FAR` on `date`, trims the note, inserts or relabels the tenant's row for that date.
  - `removeBlackout(subject, date)`: deletes the tenant's row, else 404.
  - `saveResellerDays(subject, resellerId, days)`: reads the business unlocked, locks the reseller
    for writing (404 in another tenant), refuses a day that is not one of the business's on
    `deliveryDays`, stores the days sorted; returns `resellers.view(reseller, null)`, as
    `PriceTiers.assignResellerTier` does.
  `view`, `saveCutoffs` and `setBlackout` return `Results.DeliveryCalendar`; `removeBlackout`
  returns nothing.

### `api`

`OwnerDeliveryCalendarResource` (new, `@Authenticated`, tag "Owner Resource"), all five
`@Requires(Access.OWNER)`:

| Operation | Body | Answer |
|---|---|---|
| `GET settings/delivery-calendar` | | `DeliveryCalendarView` |
| `PUT settings/delivery-calendar/cutoffs` | `{cutoffs: [{day, cutoff}]}`; `[]` clears | `DeliveryCalendarView` |
| `PUT settings/delivery-calendar/blackouts/{date}` | `{label}` (optional) | `DeliveryCalendarView` |
| `DELETE settings/delivery-calendar/blackouts/{date}` | | 204 |
| `PUT resellers/{id}/delivery-days` | `{deliveryDays: [2, 5]}`; `[]` clears | `ResellerView` |

- `{date}` is a `String` path parameter parsed by the service, so a bad date is a 422 on `date`
  and never the framework's 404.
- `Inputs.DayCutoffs(@NotNull @Size(max = 7) List<@NotNull @Valid DayCutoff> cutoffs)`;
  `Inputs.DayCutoff(@NotNull @Min(1) @Max(7) Integer day, @NotNull @Pattern(HOURS_AND_MINUTES)
  String cutoff)`; `Inputs.Blackout(@Size(max = 80) @Storable String label)`;
  `Inputs.ResellerDays(@NotNull Set<@NotNull @Min(1) @Max(7) Integer> deliveryDays)`.
- `DeliveryCalendarViews` (new mapper). `Views.Reseller` gains `deliveryDays`;
  `Views.SettingsPreview` gains `cutoff`. `OwnerResource.preview` passes the subject it already
  reads. Nothing under `/api/order/{token}` changes shape.
- No idempotency key: each save is keyed by its date, its weekday set or its reseller and
  replaces what is stored, so a retry changes nothing; a repeated delete is a 404.

Refusals (all 422 unless said; none repeats the input):

| Case | `errors` key | Message |
|---|---|---|
| `cutoffs` missing, or more than 7 | `cutoffs` | bean validation's |
| a weekday twice | `cutoffs` | "Give each day one cut-off" |
| `day` missing, 0 or 8 | `cutoffs[i].day` | bean validation's |
| `cutoff` missing, `25:00`, `12:00:30`, text | `cutoffs[i].cutoff` | "Enter a time such as 16:00" |
| `{date}` not a date, or `2027-02-30` | `date` | "Enter a date such as 2026-11-05" |
| `{date}` before today in Manila | `date` | "Choose today or a later day" |
| `{date}` more than two years ahead | `date` | "Choose a day within the next two years" |
| `label` over 80 characters, or with a NUL | `label` | bean validation's, `Storable`'s |
| `deliveryDays` missing, or a day 0, 8 or null | `deliveryDays` | bean validation's |
| a day the business does not deliver on | `deliveryDays` | "Choose from the days you deliver" |
| deleting a date that is not listed (a stored day before today included); another tenant's reseller | 404 | "Not found" |

### Locks (ADR 0013, ADR 0015)

No new lock target. `api/README.md`'s lock note gains: "The delivery calendar's rows
(`delivery_blackout`, `cutoff_override`) are not a lock target. Every save takes the business
row for writing first and locks nothing else; placing, creating a quote and accepting one read
the rows after they hold that row, on the clock read taken after the last row lock, so they see
every committed save and no other. A reseller's delivery days are on the reseller row: saving
them locks only that row, the first lock of every workflow." The price list reads without a lock;
the submit recomputes (spec 5.1).

The business lock is `Tenants.locked` (`FOR NO KEY UPDATE`). Each save's audit entry is inserted
after it and is never locked; its foreign keys take key-share locks only, which that lock does
not conflict with (the README's PI6 paragraph and `AuditLockApiTest` already cover it), so
`saveResellerDays` still never waits for a placement that holds the business. The holders of K1
to K7 lock with `FOR NO KEY UPDATE`, the application's lock: a literal `FOR UPDATE` is stronger
and would make a save that records wait on a key-share lock (PI6's plan, section 3).

### Migration

`V16__delivery_calendar.sql`: the base holds V1 to V15 (PI6 took V15; H3 and E2E1 took none).
Expand-first (ADR 0009). The previous release ignores the tables and inserts resellers without
the column.

```sql
CREATE TABLE delivery_blackout (
  id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
  tenant_id BIGINT NOT NULL REFERENCES business(id),
  blackout_date DATE NOT NULL,
  label VARCHAR(80) NOT NULL DEFAULT '',
  CONSTRAINT delivery_blackout_tenant_date_unique UNIQUE (tenant_id, blackout_date)
);
CREATE TABLE cutoff_override (
  id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
  tenant_id BIGINT NOT NULL REFERENCES business(id),
  day_of_week INTEGER NOT NULL CONSTRAINT cutoff_override_day_check CHECK (day_of_week BETWEEN 1 AND 7),
  cutoff TIME NOT NULL,
  CONSTRAINT cutoff_override_tenant_day_unique UNIQUE (tenant_id, day_of_week)
);
ALTER TABLE reseller ADD COLUMN delivery_days INTEGER[] NOT NULL DEFAULT '{}'
  CONSTRAINT reseller_delivery_days_check CHECK (delivery_days <@ ARRAY[1,2,3,4,5,6,7]);
```

The lists order by a date and by a weekday. The `openOrders` count compares `status` with two
bound values; PI6 ran the second collation for the same kind of comparison (`action in (...)`),
so the final run includes it (section 5).

### OpenAPI

`updateOpenApi`, the diff committed in the `feat:` that causes it. New: the five operations with
`DeliveryCalendarView {cutoffs: [DayCutoffView {day, cutoff}], blackouts: [BlackoutView {date,
label, openOrders}]}` and the four inputs. Changed: `ResellerView.deliveryDays`;
`SettingsPreviewView.cutoff`; the description of `CatalogView.cutoff` ("the cut-off that applies
today"); the enumerations of `AuditEntryView.action` (the four) and `AuditChangeView.field`
(`day_cutoffs`, `blackout_date`), which `Views.AuditEntry` and `Views.AuditChange` list by hand
and no test ties to the enums today (AU3 adds that test). Unchanged: every path and schema shape
under `/api/order/{token}`, and the path and parameters of `/api/audit-log`.

### Pinned tables and counts this item changes

The numbers are the base's (`adb9ce1`); in brackets, what steps 9, 10 and 11 leave.

- `AccessTable`: 48 rows (5 `SIGNED_IN`, 25 `MEMBER`, 18 `OWNER`) gain five `OWNER` rows (50, 52,
  53 rows; 20, 22, 23 `OWNER`), with `validBody` `{"cutoffs":[]}`, `{}` and `{"deliveryDays":[]}`.
- `ResourceStructureTest`: `AREAS` gains `settings/delivery-calendar` before `settings` and
  `resellers/{id}/delivery-days` beside `resellers/{id}/price-tier`; a test that
  `OwnerDeliveryCalendarResource` is `@Authenticated` and declares exactly the five, all `OWNER`,
  as `theAuditLogIsOnlyRead...` does; `beforePi5()` gains a third `removeIf`, for
  `settings/delivery-calendar` and `resellers/{id}/delivery-days`, so its 41, 3, 25 and 13 stand.
- `AuditTable.RECORDED`: 21 rows gain four (22, 24, 25). `AuditCoverageTest`'s count, whose
  method name spells its numbers, goes from 29 mutations and 21 recorded to 33 and 25 (30 and 22,
  32 and 24, 33 and 25). `AuditTest`: 21 actions become 25 (22, 24, 25), `SETTINGS` 2 becomes 5
  and `RESELLERS` 6 becomes 7.
- `StaffAccessApiTest` reads the table and the committed contract, so its walks cover the five
  once both are updated. The walks put `1` in every placeholder: for `{date}` that is a 403 or
  404 from `AccessFilter` before the service, and a 422 on `date` for the owner, which each walk
  accepts. Two helpers change: `everythingOf` also reads `delivery_blackout` and
  `cutoff_override`, and `urlIn` puts a date the owner could save in `{date}`, so PI6's G2 walk
  (`theStaffWalk...LeavesNoAuditEntry`) would catch a call that got through.
- `OwnerAuthApiTest.NAMED` gains the five paths. `ResellerLinkApiTest`'s walk is unchanged: no
  operation is added under a link.
- `api/README.md`: "18 are `OWNER` only" becomes 23 and names the five; "21 kinds of change are
  recorded" becomes 25 and names the four.
- For PI8: the next free migration is V17; every new mutation needs its `AuditTable` row, and
  `beforePi5()` and the counts above move again.
- `Inputs.Reseller` is not changed, so PI8's reseller import needs nothing from this item.

### Hook into PI6 (audit log)

Read from the code on the base. `AGENTS.md` now states the rule: every new mutation is written to
the audit log in the transaction of the change, or says why not, in a row of `AuditTable`. All
four mutations of this item are recorded; none takes a reason.

| Operation | `Audit.Action` (area, kind) | Target | Changes |
|---|---|---|---|
| `PUT settings/delivery-calendar/cutoffs` | `DAY_CUTOFFS_CHANGED` (settings, business) | `Target.business()` | `day_cutoffs`, before and after, as `5=12:00,6=12:00` by weekday, nothing for none |
| `PUT .../blackouts/{date}` | `DELIVERY_BLACKOUT_SET` (settings, business) | `Target.business()` | `blackout_date`, from nothing to the date, when the date is new; a renamed day writes no entry, because the note is not recorded |
| `DELETE .../blackouts/{date}` | `DELIVERY_BLACKOUT_REMOVED` (settings, business) | `Target.business()` | `blackout_date`, from the date to nothing |
| `PUT resellers/{id}/delivery-days` | `RESELLER_DELIVERY_DAYS_CHANGED` (resellers, reseller) | `Target.reseller(id)` | `delivery_days` (the field PI6 has), before and after, as `2,5`, nothing for none |

- `Audit.Field` gains `DAY_CUTOFFS` and `BLACKOUT_DATE`, both with a value. `AuditChanges` gains
  one function per diff, each returning no change for equal values: `dayCutoffs(before, after)`
  over `Results.DeliveryCalendar`, `blackoutSet(date)`, `blackoutRemoved(date)`, and
  `resellerDays(before, after)` over `Results.Reseller`. The longest value, seven cut-offs, is 55
  characters, under `Audit.MAX_VALUE` (80).
- Each save calls `auditLog.recordIfChanged(caller, at, action, target, changes)` once, after its
  last check and flush, with the "before" read under the lock it already holds. A refused save
  throws before the call.
- `Views.AuditEntry` and `Views.AuditChange` list the actions and fields by hand in their
  `@Schema(enumeration = ...)`: each gains its words in the cycle that adds them.
- Nothing else of PI6's changes: `AuditLog` stays the one writer (`AuditStructureTest`),
  `AuditLists` reads `Audit.Action.values()` and `Audit.Field.values()` and so lists the four
  under `area=settings` and `area=resellers` with no edit, `V15`'s checks are on form only
  (`^[a-z_]+$`, 40 characters), and an entry needs no new column.
- **One cycle per operation.** `AuditCoverageTest` fails on an action with no row and on a row
  with no operation in the contract. So an action, its `AuditTable` row, its operation and its
  OpenAPI diff land in one cycle (steps 9 to 11); the `test:` commit adds the enum constants as
  its compile stub and is red on the contract and on the missing entry.
- Web: `audit.ts` gains four `SENTENCES` and two `FIELDS` (W10); the fake API's `AUDIT_AREA`
  files `day_cutoffs_changed` and `delivery_blackout_set`/`_removed` under `settings` (its
  `^reseller_` already takes the fourth). The fake records no entry on a save: its log is seeded
  by `POST /__audit`, as PI6 left it.

### Web

No new page; `proxy.ts` is unchanged. The reseller's page code is unchanged: it already renders
`deliveryDate` and `cutoff` from the API.

- `lib/api-types.ts`: `DeliveryCalendarView`, `DayCutoff`, `BlackoutView`,
  `ResellerView.deliveryDays?`, `SettingsPreviewView.cutoff?`.
- `lib/dashboard/delivery-calendar.ts` (new): `loadCalendar(get)` (null on a 404);
  `readCutoffsForm(data)` (empty rows left out, `HH:mm`, the API's keys);
  `readBlackoutForm(data, now)` (a date, today in Manila or later, within two years, note at most
  80, trimmed); `blackoutWarning(blackout)`; `cutoffToday(business, preview)` (the preview's
  cut-off, else the business's).
- `lib/dashboard/reseller-days.ts` (new): `resellerDaysLabel(reseller, business)` (null with no
  days or an absent field; "Delivered Tue and Fri" for the days in common; "Follows your delivery
  days" with none in common); `readDaysChoice(data, business)`; `withDeliveryDays(reseller,
  answer)`, which keeps the row and takes only the days (the answer's `lastOrderAt` is null,
  PI1-F1); `saveDaysFailure(error)`; `daysSavedMessage(reseller, days)`.
- `_components/delivery-calendar-form.tsx` (new, wiring), on Settings under Ordering hours, a
  region "Delivery calendar": "Cut-off by day" (a time per weekday, empty uses the business's,
  "Save cut-offs") and "Days without delivery" (date, optional note, "Add day"; each row its date,
  note, the warning with a link to Orders on that date, "Remove"). Not rendered when
  `loadCalendar` gives null.
- `_components/reseller-days-dialog.tsx` (new, wiring) and, on Resellers, an owner-only "Delivery
  days" action and the label as a small line under the name (no new column, so 390 px holds).
  `resellers/page.tsx` is 321 of the 340 lines `structure.test.ts` allows: the dialog's state
  lives in the component, and the limit is not raised.
- `_components/use-cutoff-today.ts` (new, wiring): asks the preview with the business's settings;
  the Orders empty state reads "Orders placed before {today's cut-off} today will show here".
- `e2e/fake-api.mjs`: the five operations with the same refusals, 403 for staff (five rows in
  `OWNER_ONLY`), 404 in `/__legacy` (and no `deliveryDays` there), `cutoff` on the preview; its
  date skips days without delivery and follows a reseller's days. It has no cut-off logic today
  and gains none. "Today" for a day's date is `manilaToday()`, which reads the pinned clock since
  E2E1, so E1's past-date case pins the clock and never goes stale. `AUDIT_AREA` as in "Hook into
  PI6".
- `lib/dashboard/audit.ts`: the four sentences and the two fields of W10.
- Tests and scripts stay free of POSIX-only tools and `/` path assumptions (county #41).

### Version skew and rollback

| Mix | What happens | Why it is safe |
|---|---|---|
| New web, older API | `GET /settings/delivery-calendar` is 404: no section. No `deliveryDays`: no action, no line. No `cutoff` on the preview: the business's cut-off is shown | Less is shown, nothing wrong: the older API has no calendar. W4, W5, W6, E3 |
| Older web (open tab or older pod), new API | Settings and Resellers work as before; their saves carry no calendar field and clear nothing. The reseller's page shows the API's date and cut-off, so it is right without a web change. The Orders empty state names the business's cut-off on a weekday with its own. PI6's Audit log page reads the four new actions as "Made a change" and the two new fields by their text (PI6 A16) | The API dates every order; a reload fixes the sentences. C9, R1 |
| Rollback of the API to the release before this one (PI6's, built from H3 on) | It starts: Flyway ignores V16 and warns at each start (`... has a version (16) that is newer than the latest available migration (15) !`), and Hibernate validates, because this migration adds two tables and a column that release does not map. It ignores all three: orders are dated by weekdays and the one cut-off again, so one can land on a day without delivery or off a reseller's days. Nothing fails, nothing is lost; the rows apply again on the next roll forward. Its Audit log does not list this release's four actions (`AuditLists` reads only the actions its own enum knows); the entries stay and show again after the roll forward | Deploy note in `api/README.md` (where the Roll back row of `deploy/README.md` sends the operator): after a rollback, check Orders for the days you closed and for resellers with their own days. A start is not proof (H3's R8), so per constraint: that release inserts a reseller without `delivery_days` and gets the default `'{}'`, which meets the new `CHECK`; it never writes the two tables; nothing it writes can fail on V16. Read from the migration and the plans, not run on a cluster |
| Rollback to a release built before H3 (up to county #42) | It never starts on V16, and the chart's `maxUnavailable: 0` keeps this release serving | H3's plan. Do not force it with `QUARKUS_FLYWAY_IGNORE_FUTURE_MIGRATIONS` |
| After a rollback, this release is reverted on `main` | `V16__delivery_calendar.sql` stays on `main`, unchanged: an edited file stops the next start, a deleted one the first later release that adds a migration | H3's R7; `NewerSchemaStartTest` pins both refusals. The deploy note says so |
| New web against the rolled-back API | Row 1 | |

### Docs, in this PR

`api/README.md` (endpoint list; the access sentence, 18 `OWNER` to 23; the Audit log paragraph,
21 kinds of change to 25; a "Delivery calendar" paragraph with the rule, the four consequences
of section 1 and the deploy note; the lock note sentence), `web/README.md`,
`web/e2e-real/README.md` (the new spec), `docs/gap-analysis-vs-itemcount.md` (row "Delivery date
from cut-off" and 4.6), `docs/agent-playbook.md` (section 7 below; the W9 row and an "As built"
paragraph under W9).

## 4. Test list

"Stub" is the smallest signature that throws `UnsupportedOperationException`. API tests pin
`TestClock` and release it in `@AfterEach`; instants are Manila local times of the week of Mon
2026-11-16; shops are `DiscrepancyFixtures.shop` (cut-off 16:00, all seven days, resellers Rosa
and Ben). Until the owner operations exist (steps 5 to 8), tests write calendar rows through a
new `CalendarFixtures` (plain SQL). A test of a refusal also shows the rightful call succeeding.

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| D1 | With no cut-offs and no blackouts `dateFor` gives both tables of spec 5.1 | `domain/DeliveryCalendarTest` (new) | stub |
| D2 | Blackouts (Mon to Sat): Tue 17 closed, Mon 10:00 gives Wed 18; Tue and Wed closed gives Thu 19; Sat 21 closed, Fri 10:00 gives Mon 23; a closed Sunday, a closed today and a closed past day change nothing; 31 Dec and 1 Jan closed, Wed 30 Dec 10:00 gives Sat 2 Jan 2027 | same | stub |
| D3 | Friday cut-off 12:00: Fri 11:59:59.999999 gives Sat 21, Fri 12:00 gives Mon 23, Thu 15:59 gives Fri 20; Friday cut-off 18:00, Fri 17:00 gives Sat 21; `cutoffAt` is the weekday's, else the business's | same | stub |
| D4 | The Manila day decides (all seven days): Saturday cut-off 06:00, Sat 07:00 Manila (Friday in UTC) gives Mon 23 and Sat 05:59:59.999999 gives Sun 22; Saturday cut-off 00:00, Fri 23:59:59.999999 gives Sun 22 and Sat 00:00:00 gives Mon 23 | same | stub |
| D5 | `effectiveDays`: none of their own gives the business's; a subset gives it; a partial overlap gives the days in common; none in common gives the business's | same | stub |
| D6 | 732 closed days in a row from tomorrow give the first delivery day after them; a null argument, no days and a null day are refused | same | stub |
| D7 | `BlackoutDates.check`: today and today plus two years are `ALLOWED`, yesterday `PAST`, two years and a day `TOO_FAR` | `domain/BlackoutDatesTest` (new) | stub |
| D8 | `DeliveryDates.compute` still passes `DomainRulesTest` unchanged after it delegates | `domain/DomainRulesTest` | guard for the `refactor:`; passes when written, say so |
| M1 | Schema: both tables; a second row for a date or a weekday in one business, weekday 0 and 8, and a note of 81 characters are refused; two businesses may close one date; `reseller.delivery_days` is `NOT NULL DEFAULT '{}'`, refuses 0 and 8, and a reseller inserted without it gets `{}` | `api/DeliveryCalendarSchemaTest` (new) | no table |
| X1 | `Orders` declares no method named `delivery`; `DeliverySchedule` exists | `api/ResourceStructureTest` | `Orders.delivery` exists |
| P1 | Mon 10:00, Tue 17 closed: the price list and a placement both say Wed 18; without the row, Tue 17; the price list's keys are unchanged and carry no note | `api/DeliveryCalendarDatesApiTest` (new) | Tue 17 |
| P2 | Friday cut-off 12:00, through the price list and a placement: Fri 11:59:59.999999 gives Sat 21, 12:00:00 and 12:00:00.000001 give Sun 22, and the price list's `cutoff` is `12:00:00`; Thu 15:59:59.999999 gives Fri 20 with `cutoff` `16:00:00` | same | Sat 21 at 12:00; `cutoff` 16:00 |
| P3 | D4's four instants through the price list and a placement | same | Sun 22 for Sat 07:00 |
| P4 | Rosa's days Wed, Mon 10:00: Rosa gets Wed 18, Ben Tue 17; with the business's days then set to Mon and Tue, Rosa gets Tue 17 | same | Rosa gets Tue 17 at first |
| P5 | Rosa's days Wed and Wed 18 closed: Rosa gets Wed 25, Ben Tue 17 | same | Tue 17 |
| P6 | `deliveryDate` (the closed Tue 17, and a day before today), `cutoff`, `deliveryDays` and `blackouts` in the placement body change nothing: the order is for Wed 18 | same | Tue 17 |
| P7 | The day is closed between the price list (Tue 17) and the placement: the order and its answer say Wed 18 | same | Tue 17 |
| P8 | An order for Tue 17, then Tue 17 closed: the replayed key is 200 with the same order for Tue 17; a new key gets Wed 18 | same | the new key gets Tue 17 |
| P9 | Minimum 5: an order of 5 for Tue 17; Tue 17 closed; an order of 1 is 422 naming 2026-11-18 and a total of 1; the price list shows `orderedQuantity` 0 for Wed 18; an order of 5 is 201 for Wed 18; the first order is still `placed` for Tue 17 | same | the order of 1 is 201 |
| P10 | Beside PI2: Mon 16 and Tue 17 are days without delivery; an order placed Mon 10:00, in ordering hours, is 201 for Wed 18; with Monday a closed weekday it is still 422 "Ordering is closed"; `orderingOpen`, `opensAt` and `closesAt` are what they were without the calendar | same | the 201 is for Tue 17 |
| Q1 | Rosa's days Wed, Mon 10:00: a new quote estimates Wed 18; Wed 18 is then closed; the quote still says Wed 18; accepting, with `deliveryDate` 2026-11-18 added to its body, is 201 and the order is for Wed 25 | same | the quote estimates Tue 17 |
| S1 | `GET /settings/preview` with `cutoff=16:00` and all seven days, for a caller with a business: Mon 10:00 with Tue 17 closed gives 2026-11-18 and `cutoff` `16:00:00`; Fri 12:30 with a Friday cut-off of 12:00 gives Sun 22 and `cutoff` `12:00:00`; a staff member gets the same; a caller with no business gets Tue 17 and the cut-off sent | `api/SettingsPreviewApiTest` | Tue 17; no `cutoff` |
| K1 | A holder holds the business row and closes Tue 17; a placement waits; after the commit it is for Wed 18, after a rollback for Tue 17 | `api/DeliveryCalendarConcurrencyTest` (new; `BlockedRequest`) | Tue 17 after the commit |
| K3 | A holder holds Rosa's row and sets her days to Wed; her placement waits; after the commit it is for Wed 18 | same | Tue 17 |
| K4 | Friday cut-off 12:00: a placement that arrives at 11:59:59 and gets the business lock at 12:00:00 is for Sun 22 | same | Sat 21 |
| S2 | `OwnerDeliveryCalendarResource` is `@Authenticated` and declares exactly its operations, all `OWNER`; `AREAS`, `AccessTable` and `OwnerAuthApiTest.NAMED` hold them, and the "before PI5" count still passes with its third filter (grows in steps 9 to 11: 50, 52, 53 rows) | `api/ResourceStructureTest`, `api/AccessTable`, `api/OwnerAuthApiTest` | class missing |
| C1 | A new business's calendar is `{cutoffs: [], blackouts: []}` | `api/DeliveryCalendarApiTest` (new) | 404, no path |
| C2 | `PUT .../cutoffs` replaces every cut-off and answers them by weekday; `[]` clears; `GET /settings` still has the business's `cutoff`; a placement follows the saved cut-off | same | 404 |
| C3 | Each row of the refusal table for `cutoffs`, `cutoffs[i].day` and `cutoffs[i].cutoff` is a 422 on that key, and nothing is saved | same | 404 |
| C4 | `PUT .../blackouts/{date}` with a padded note saves it trimmed, with no body field saves `""`; again relabels the one row; the calendar lists days from today on, by date, and not a past row; a placement follows it | same | 404 |
| C5 | `{date}` of `tomorrow`, `2027-02-30`, yesterday, and two years and a day ahead are each a 422 on `date` that does not repeat the value; today and two years ahead are saved; at 23:59:59.999999 Manila today's date is saved, and at 00:00:00 the same date is refused | same | 404 |
| C6 | A note of 81 characters and one with a NUL are each a 422 on `label` that does not repeat it; `<img src=x onerror=alert(1)>` is saved and answered as that text | same | 404 |
| C7 | `DELETE` is 204 and the day is gone; again is 404; a date never listed is 404; `tomorrow` is a 422 on `date`; a placement no longer skips the day; a stored day before today is 404, stays stored and is not recorded | same | 404 on the first |
| C8 | Tue 17 has a placed, a confirmed, a delivered and a cancelled order and another tenant has one: closing it is 200 with `openOrders` 2; each order has the date and status it had; the owner delivers the confirmed one, confirms and delivers a second placed order on Tue 17 (added after the count) with its date unchanged, and the reseller cancels the placed one | same | 404 |
| C9 | `PUT /settings` and `PUT /settings/order-window` leave the cut-offs and days as stored, and `cutoffs`, `blackouts` in their bodies are ignored | same | guard for A15: passes when written, say so |
| K2 | A holder holds the business row and closes a date; a `PUT` of the same date waits, then answers 200 with the holder's row relabelled: one row, no 409 and no 500 | `api/DeliveryCalendarConcurrencyTest` | 404 |
| K5 | A holder holds the business row and gives Friday 11:00; a `PUT .../cutoffs` of Friday 12:00 waits, then answers 200 with 12:00, and its audit entry reads `day_cutoffs 5=11:00 -> 5=12:00` (added after review round 1) | same | guard for A19: passes when written, say so |
| K6 | A holder holds the business row and closes Tue 17; a `DELETE` of Tue 17 waits, then answers 204, the row is gone and its entry reads `blackout_date 2026-11-17 -> null` (added after review round 1) | same | guard for A19: passes when written, say so |
| K7 | A holder holds Rosa's row and sets her days to Wed; a `PUT .../delivery-days` of `[5, 2]` waits, then answers `[2, 5]`, and its entry reads `delivery_days 3 -> 2,5` (added after review round 1) | same | guard for A4: passes when written, say so |
| R1 | `PUT /resellers/{id}/delivery-days` saves `[5, 2]` as `[2, 5]`; `GET /resellers` shows it to the owner and to a staff member; `[]` clears; a new reseller has `[]`; `POST /resellers` and `PUT /resellers/{id}` with `deliveryDays` in the body leave the stored days; a placement follows the saved days | `api/ResellerDeliveryDaysApiTest` (new) | 404 |
| R2 | `deliveryDays` missing, with 0, 8 or null, and with a day the business does not deliver on are each a 422 on `deliveryDays`; an unknown reseller is 404; nothing is saved | same | 404 |
| T1 | As staff, with valid bodies and real ids, the five are 403 "Only the owner can do this" and nothing is written (`everythingOf`, which now also reads the two new tables, is unchanged and the log is empty), while the owner's same call succeeds; with another tenant's reseller id the 403 is the same | `api/StaffAccessApiTest` | the owner's call is 404 |
| T2 | Once the staff row is deleted the five are 404 | `api/StaffAccessApiTest` | the owner's call is 404 |
| I1 | Owner of B: B's calendar shows nothing of A's; B closing a date A closed makes B's own row and leaves A's note; B deleting a date only A closed is 404 and A's stays; B's days and cut-offs do not move A's reseller's date; B's `openOrders` does not count A's orders | `api/DeliveryCalendarIsolationTest` (new) | 404, no path |
| I2 | Owner of A sets their reseller's days; owner of B setting days on that reseller is 404, A's days stay, and neither business's audit log gains an entry | same | A's own call is 404 |
| I3 | No credential and a link token as the bearer are 401 on the five; a signed-in user with no business gets 404; `tenantId` and `role` in a body or query change nothing | same | 404 where the owner's call should be 200 |
| AU1 | `Audit` has 25 actions, 5 in `settings` and 7 in `resellers`; the three calendar actions refer to the business, the fourth to a reseller. `AuditChanges.dayCutoffs` gives `day_cutoffs` as `5=12:00,6=12:00` by weekday, nothing for none; `blackoutSet` and `blackoutRemoved` give `blackout_date` to and from `2026-11-17`; `resellerDays` gives `delivery_days` as `2,5`, nothing for none; equal values give no change (grows in steps 9 to 11) | `domain/AuditTest`, `domain/AuditChangesTest` | stub; the counts are green once the constant exists as the compile stub, say so |
| AU2 | `PUT .../cutoffs` writes one `day_cutoffs_changed` with the owner's user id, the pinned time, no record column and `day_cutoffs null -> 5=12:00,6=12:00`; the same body again writes none; `[]` writes the reverse; a 422 writes none. A new day writes `delivery_blackout_set` with `blackout_date null -> 2026-11-17`; the same date with another note writes none; `DELETE` writes `delivery_blackout_removed` with the reverse; a 404 and a 422 write none. `PUT .../delivery-days` writes `reseller_delivery_days_changed` with the reseller's id and `delivery_days null -> 2,5`; the same days again, a 422 and a 404 write none. Each entry has the transaction id (`xmin`) of the row it describes (a `cutoff_override` row, the `delivery_blackout` row, the reseller). No value of either audit table holds a note saved here (grows in steps 9 to 11) | `api/DeliveryCalendarAuditApiTest` (new; `AuditRows`) | 404, no path |
| AU3 | `AuditTable.RECORDED` holds the four rows and `AuditCoverageTest` counts 33 mutations, 25 recorded; the contract's `AuditEntryView.action` and `AuditChangeView.field` enumerations are exactly the wire texts of `Audit.Action` and `Audit.Field`; `AuditLogApiTest.AREAS` gains the four, so PI6's T4 walks them under `settings` and `resellers` (25 entries); PI6's G2 walk, with a savable date in `{date}`, still leaves no entry (grows in steps 9 to 11) | `api/AuditTable`, `api/AuditCoverageTest`, `api/OpenApiContractTest`, `api/AuditLogApiTest`, `api/StaffAccessApiTest` | the contract has no such operation and its enumerations lack the new words |
| W1 | `readCutoffsForm`: empty rows are left out; `12:00` is sent; `25:00` is a message under `cutoffs[i].cutoff` | `web/lib/dashboard/delivery-calendar.test.ts` (new) | stub |
| W2 | `readBlackoutForm(data, now)`: no date, yesterday in Manila, and two years and a day are messages on `date`; a `now` of 23:59 Manila and of 00:00 the next day differ on the same date; a note of 81 is a message; the note is trimmed | same | stub |
| W3 | `blackoutWarning`: null for 0; "1 order is still due on this date. It keeps its date: deliver or cancel it."; the plural for 3 | same | stub |
| W4 | `loadCalendar`: the view; null on a 404; throws on anything else | same | stub |
| W5 | `cutoffToday`: the preview's cut-off; the business's when the preview has none or failed | same | stub |
| W6 | `resellerDaysLabel`: null with no days and with an absent field; "Delivered Tue and Fri"; only the days in common; "Follows your delivery days" with none in common | `web/lib/dashboard/reseller-days.test.ts` (new) | stub |
| W7 | `readDaysChoice`: the ticked days among the business's, sorted; none ticked is `[]`; a day that is not offered is dropped | same | stub |
| W8 | `withDeliveryDays` keeps the row's `lastOrderAt` and tier and takes only the days; `saveDaysFailure`: a 422 on `deliveryDays` is a field message, a 404 "This reseller no longer exists.", a 403 the owner-only text; `daysSavedMessage` for some days and for none | same | stub |
| W9 | The dashboard pages stay under `PAGE_LINE_LIMIT` and parse no input | `web/lib/dashboard/structure.test.ts` | guard: passes when written, say so |
| W10 | `auditSentence`: "Changed the cut-off by day", "Added a day without delivery", "Removed a day without delivery", "Changed the delivery days of reseller Aling Rosa" (and "of a reseller" with no name). `auditChangeLines`: `day_cutoffs` reads "Cut-off by day: none → Fri 12:00 PM, Sat 12:00 PM"; `blackout_date` reads "Day without delivery: none → " and the date through `formatLongDate`, with its year (changed by SF1, 2026-12-24: two years' days differed only by weekday); a reseller's `delivery_days` reads "Delivery days: none → Tue, Fri" | `web/lib/dashboard/audit.test.ts` | "Made a change"; the field by its text |
| E1 | Fake API: on Settings the owner saves a Saturday cut-off, adds a day with a note, reloads and sees both, the day with its year, "Sun, 14 Jun 2099" (changed by SF1, 2026-12-24: two years' days differed only by weekday); a past date shows its message; a day with two open orders shows the warning with a link to Orders on that date; a note of `<img src=x onerror=alert(1)>` is text; Remove takes the day away; the line "An order placed now would be delivered on" moves after Add day and back after Remove, with no reload | `web/e2e/demo.spec.ts` | no section |
| E2 | Fake API: the owner sets a reseller's days in the dialog, the row says "Delivered Tue and Fri" and keeps its last order; staff see the line and no "Delivery days" action; no request was answered 403 | same | no action |
| E3 | Fake API in `/__legacy`: Settings has no Delivery calendar, Resellers no action and no line, Orders names the business's cut-off, and nothing errors | same | guard for A20: passes when written, say so |
| E4 | phone: Settings with seven cut-offs and a day with an 80-character note, and Resellers with the line, fit 390 px (also with CI's wider font) | same | the section is missing |
| E5 | Real stack, JavaScript off for the reseller: the page shows a date; the owner closes that date on Settings; the reloaded page shows a later date; a direct `POST` with `deliveryDate` set to the closed date makes an order for the later date, and the confirmation shows it; the owner limits the reseller to one weekday and the page's date is that weekday; the owner removes the day; the Audit log then names the owner beside "Added a day without delivery", "Changed the delivery days of reseller" with the reseller's name, and "Removed a day without delivery" | `web/e2e-real/delivery-calendar.spec.ts` (new) | no section |
| E6 | The owner journey gains a Delivery calendar chapter with its screens (`journey-names` needs no change: it names a screen's file from its chapter title) | `web/e2e-real/journey-owner.spec.ts` | no section |

Every existing test passes unchanged, apart from the pinned tables, counts and helpers section 3
names, among them `CutoffApiTest`, `ClockApiTest`, `MinimumOrderApiTest`, `OrderWindowApiTest`,
`QuoteClockApiTest`, `SchemaValidationTest`, `NewerSchemaStartTest` (it seeds versions `9999` and
`0.5` and never asserts the newest, so V16 changes nothing in it), `AuditStructureTest`,
`AuditSchemaTest`, `NoLoggingTest`, `ClockUsageTest`, `StatusLiteralTest` and
`PackageDependencyTest`.

## 5. Commit sequence

Each step is `test:` then `feat:` then `refactor:` (or the reason there is none in the `feat:`
body). The full API suite runs after every green commit that touches `api/`.

1. `docs: plan delivery calendar` (this file, alone).
2. Rule: `test:` D1 to D7 → `feat:` `DeliveryCalendar`, `BlackoutDates` → `refactor:`
   `DeliveryDates.compute` calls it (D8).
3. Schema: `test:` M1 → `feat:` `V16__delivery_calendar.sql`, `DeliveryBlackout`,
   `CutoffOverride`, `Reseller.deliveryDays`.
4. One place dates an order: `test:` X1 (red) → `refactor:` `DeliverySchedule` takes
   `Orders.delivery`; it reads no calendar row yet, and the suite and the contract are unchanged.
5. Days without delivery date orders: `test:` P1, P6 to P10, K1 → `feat:` the schedule reads
   blackouts.
6. Cut-off by weekday: `test:` P2, P3, K4 → `feat:` the schedule reads cut-offs; the price
   list's `cutoff` is today's; OpenAPI (description).
7. A reseller's days: `test:` P4, P5, Q1, K3 → `feat:` `effectiveDays` in the schedule.
8. Preview: `test:` S1 → `feat:` `SettingsPreviews`, `cutoff` on the view, OpenAPI.
9. Read the calendar and save cut-offs: `test:` S2, C1 to C3, C9, and the `GET` and cut-off
   cases of T1, T2, I1, I3, AU1 to AU3 → `feat:` `OwnerDeliveryCalendarResource`,
   `DeliveryCalendars.view` and `saveCutoffs`, `DAY_CUTOFFS_CHANGED`, `Field.DAY_CUTOFFS`,
   `AuditChanges.dayCutoffs`, the `Views` enumerations, OpenAPI.
10. Days without delivery, owner operations: `test:` S2, C4 to C8, K2, the rest of I1, and their
    T1, T2, I3, AU1 to AU3 cases → `feat:` `setBlackout`, `removeBlackout`, `openOrders`,
    `DELIVERY_BLACKOUT_SET` and `_REMOVED`, `Field.BLACKOUT_DATE`, `AuditChanges.blackoutSet` and
    `blackoutRemoved`, the `Views` enumerations, OpenAPI, the README lock note.
11. A reseller's days, owner operation: `test:` S2, R1, R2, I2, and their T1, T2, I3, AU1 to AU3
    cases → `feat:` `saveResellerDays`, `ResellerView.deliveryDays`,
    `RESELLER_DELIVERY_DAYS_CHANGED`, `AuditChanges.resellerDays`, the `Views` enumeration,
    OpenAPI.
12. Web logic: `test:` W1 to W8, W10 → `feat:` the two `lib` files, the sentences and fields in
    `audit.ts`.
13. Settings screen: `test:` E1, E3, E4 (Settings), with the fake API → `feat:` the form, the
    Orders empty state, `use-cutoff-today`.
14. Resellers screen: `test:` E2, E4 (Resellers), W9 → `feat:` the dialog, the action, the line.
15. Real stack: `test:` E5, E6 → `feat:` or, if both pass, the guards' bodies say so.
16. `docs:` both READMEs, `web/e2e-real/README.md`, the gap analysis rows, the playbook.

No commit between 5 and 11 leaves a calendar that can be written but is not honoured: dating
(5 to 7) lands before the operations that write the rows (9 to 11). No `feat:` adds a save
without its audit entry: in steps 9 to 11 the `test:` commit adds the `Audit.Action` and
`Audit.Field` constants and the `AuditChanges` stubs as its compile stubs, with the `AuditTable`
rows and the counts, and is red on the contract and on the missing entry; the `feat:` adds the
operation, the entry and the OpenAPI diff together.

Checks at the end, one at a time: the full API suite on a fresh schema, and once more on the
second collation (section 3, Migration); the web checks; the fake-API e2e, also with CI's wider
font, because E4 asserts 390 px; the real-stack e2e.

## 6. Decisions

### Decided here, Jason can overturn

Decided by Claude, the planner, on 2026-12-23, under Jason's delegation of 2026-12-03 of decisions
that would otherwise block the work. **None of them is Jason's own answer.** The builder builds
them and does not stop.

1. **A holiday and a blackout date are one thing: a date with no delivery and an optional note,
   one row per date, entered by the owner. No yearly repeat and no holiday list.** Why: Philippine
   holidays are moved and added by proclamation each year, county makes no outbound call, and one
   kind of row is one rule to test.
2. **A day without delivery stops delivery, not ordering.** Why: PI2 already separates the two
   (closed days are about placing; delivery days and the cut-off about delivery). An order placed
   on such a day is taken and dated later, so the two settings never contradict.
3. **A day is added or renamed with `PUT .../blackouts/{date}` and removed with `DELETE`, between
   today and two years ahead.** Why: the date is the key, so a retry is harmless and there is no
   id to guess across tenants; the range bounds the table and the search, so a delivery date
   always exists and the reseller's page needs no "no date" state.
4. **"Per-day cut-off" is a cut-off per weekday of placement, in Manila. It replaces the
   business's cut-off for orders placed that weekday and nothing else: not the ordering hours, not
   the delivery days.** Why: W9 sets it against "one cut-off", the gap analysis gives "Saturday
   closes earlier", and the spec defines the cut-off by when an order is placed.
5. **A reseller's delivery days limit the business's days; they never add one.** A saved day must
   be a delivery day; if the business's days later leave none in common, the reseller follows the
   business's days. Why: the spec defines delivery days as "the weekdays the business delivers
   on", the Orders and Production run arrows step by them, and a reseller must never be left with
   no date at all. This is the least certain line.
6. **Only the owner changes the calendar and a reseller's days; reading the calendar is owner
   only too.** `POST /resellers` (staff) takes no days. Why: ADR 0022 and PD5 give settings to the
   owner; `PUT /resellers/{id}` and the reseller's price tier are already owner only; no staff
   screen reads the calendar, so deny by default. Staff still see a reseller's days on the list.
7. **The reseller's page offers the one computed date and takes none; a posted date is ignored,
   not refused.** Why: spec 1 and 4.4 say the date is never chosen, and spec 5.1 says the submit
   value wins. A date that is never read cannot be forged, so there is nothing to refuse.
8. **An order for a day later closed keeps its date; closing is never refused; the calendar shows
   the count of placed and confirmed orders on it.** Why: ADR 0012 and spec 5.7. Moving orders is
   an edit, and cancelling many at once is an action nobody asked for.
9. **Quotes: the estimate and the accepted order use the reseller's calendar; a stored estimate
   never changes; accepting is not gated.** Why: the existing rule dates the order at acceptance,
   and PI2 already leaves acceptance ungated.
10. **The minimum order is tallied against the date the calendar gives.** Why: PD9 is per
    delivery date, and that is the date the order has.
11. **The settings preview applies the caller's business calendar, and answers today's cut-off.**
    Why: the Settings line, the Orders default date and the Orders empty state would otherwise
    name a date or a time that no order gets.
12. **The note is the owner's; a reseller never sees it or any reason for the date.** Why: it can
    say anything ("supplier strike"); the page shows the date, as today.
13. **No idempotency key on the five operations.** Why: each is keyed by what it sets.
14. **One pull request.**
15. **Words**: "Delivery calendar", "Cut-off by day", "Save cut-offs", "Days without delivery",
    "Add day", "Note (optional)", "Remove", "Delivery days", "Delivered Tue and Fri", "Follows
    your delivery days", "Tick none to deliver on every delivery day", and the messages of
    section 3 and W3.
16. **Each of the four saves is one audit action, filed under Settings or Resellers; a day's
    note is never recorded, so a renamed day writes no entry; the Audit log's words are those of
    W10.** Added in the refresh of 2026-12-23, under the same delegation, once PI6 was in the
    base. Why: `AGENTS.md` now requires an entry or a stated reason for every mutation, and these
    change what dates every order, so none has a reason for none; PI6's decisions 3 and 5 write
    nothing for a call that changes nothing and keep free text and personal data out of a log
    that is never purged.

Follow-ups this plan proposes for the board, not started and not prioritised by Jason: marking
days without delivery on the Orders and Production run date pickers; a cut-off for one calendar
date (24 December at noon); a yearly repeat.

### Open for Jason

Nothing here blocks the build.

1. Should a day without delivery also stop ordering on that day? Built: no.
2. Should a reseller be allowed a delivery day the business does not otherwise deliver on, and
   what should happen when a change of the business's days leaves a reseller none? Built: no, and
   they follow the business's days.
3. May staff set a reseller's delivery days, or read the calendar? Built: owner only.
4. Should the reseller's page say why the date is later ("No delivery on Fri, 25 Dec"), or show
   the reseller their days? Built: the date only.
5. Orders already placed for a day you then close: is the count and the link to Orders enough, or
   do you want a "cancel all" or a notice to the resellers (increment 19)?
6. `county-architecture`: the functional spec's sections 1 (cut-off, delivery days), 5.1 and 5.7
   and the roadmap's increment 7 need to say this is built. Not part of this PR; say who updates
   them.
7. Should the audit log keep a day's note, or record that it was renamed? Built: neither.

## 7. Playbook row

For the status board when the PR opens, after the PI6 row (the W9 row becomes "built as PI7"):

| ID | Item | Priority | Status | Blocked by |
|---|---|---|---|---|
| PI7 | Delivery calendar (parity increment 7; W9): days without delivery, a cut-off per weekday, a reseller's delivery days | P2 in W9; accepted as parity increment 7 by ADR 0020; priority not set by Jason | planned (`docs/superpowers/plans/2026-12-23-delivery-calendar.md`; one pull request, branch `pi7-delivery-calendar`, stacked on `pi6-audit-log`: `V16__delivery_calendar.sql`, `DeliveryCalendar`, `BlackoutDates`, `DeliverySchedule` taking the dating out of `Orders`, `DeliveryCalendars`, `OwnerDeliveryCalendarResource` with `GET /settings/delivery-calendar`, `PUT /settings/delivery-calendar/cutoffs`, `PUT` and `DELETE /settings/delivery-calendar/blackouts/{date}` and `PUT /resellers/{id}/delivery-days`, all owner only, each of the four saves recorded in the audit log (25 kinds of change in all), `deliveryDays` on the reseller, `cutoff` on the settings preview, a Delivery calendar section on Settings and a Delivery days dialog on Resellers; the OpenAPI contract changes; nothing under `/api/order/{token}` changes shape. The plan's section 6 lists 16 decisions made by Claude under Jason's delegation, which he can overturn. Deploy note: rolled back, the previous release ignores the calendar and can date an order on a closed day, and its Audit log does not list this release's four actions; a release built before H3 does not start on this schema; after a rollback `V16__delivery_calendar.sql` stays unchanged on `main`) | — |

## 8. Refresh record

Refreshed 2026-12-23 on `pi7-delivery-calendar`, cut from `pi6-audit-log` at `adb9ce1`. That base
is `972e0ef`, which this plan was written against, plus H3 (one Flyway property,
`NewerSchemaStartTest`, docs), E2E1 (the fake API's `manilaToday()` reads the pinned clock) and
PI6 (the audit log). Read, not run: planning runs no build and no test.

No decision of section 6 changed, and the code makes none impossible. Decision 16 is new: it
settles what the plan had left conditional on PI6.

Checked against the base, and still as sections 3 and 4 say: `Orders` (213 lines, both `delivery`
methods, its four callers in `Orders`, `Quotes`, `ResellerCatalog` and `SettingsPreviews`);
`DeliveryDates` and `DomainRulesTest`; `OwnerResource` (three operations; `preview` reads the
subject); `Inputs`, `Requests`, `Results.Reseller` and `Resellers.view`;
`PriceTiers.assignResellerTier`; `OrderMinimums`; `Tenants.member`, `caller`, `of` and `locked`;
`Reseller` and its locks in placement, accept and quote create; `TestClock`, `BlockedRequest`,
`DiscrepancyFixtures.shop`, `ContractOperations`; `structure.test.ts` (340 lines) and
`resellers/page.tsx` (321); the Settings page (`OwnerOnly`); the lines quoted from the roadmap
and the playbook.

Changed in this refresh:

1. The migration is `V16__delivery_calendar.sql` (PI6 took V15).
2. The pinned counts are the real ones: `AccessTable` 48 to 53 and `OWNER` 18 to 23,
   `AuditTable` 21 to 25 of 33 mutations, `Audit.Action` 21 to 25, and the two README sentences.
   `beforePi5()` gains a third filter beside PI6's.
3. `Tenants.lockedOf` is gone (PI6's step 9): the three calendar saves use `tenants.caller` and
   `tenants.locked(caller)`, which also gives the audit entry its actor.
4. The audit hook is written against the code, not PI6's plan: `recordIfChanged`, the existing
   `Field.DELIVERY_DAYS` for a reseller's days, four `AuditChanges` functions, the enumerations
   `Views` lists by hand (and a test that ties them to the enums, which the base lacks), the
   `AuditLogApiTest.AREAS` map, and the rule that an action, its row and its operation land in
   one cycle because `AuditCoverageTest` checks both directions. The "if PI6 is not merged"
   branch is removed.
5. Three threat-model rows (A21 to A23) and three test rows (AU1 to AU3) replace the one
   conditional AU1; T1, I2, W10 and E5 name the audit log.
6. `StaffAccessApiTest`'s helpers: `everythingOf` reads the two new tables and `urlIn` gets a
   date, because its walks put `1` in every placeholder.
7. The fake API: `OWNER_ONLY`, `AUDIT_AREA`, and "today" from `manilaToday()` (E2E1).
8. The rollback rows are live and split as PI6's are: PI6's release starts on V16, with each new
   constraint checked against what it writes (H3's R8); a release before H3 never does; V16
   stays unchanged on `main` after a rollback (H3's R7).
9. `Quotes` is 328 lines and gains one injected field; the plan said 314 and none.
10. The second collation joins the final checks, by the standard PI6 set; section 5 lists the
    checks at the end.

Hooks into earlier items: PI6 as above. H3: the rollback rows; no code. E2E1: the fake's clock.

## 9. Build record

Corrections to commit bodies that cannot be amended; the pull request description repeats them.

1. `9cbad98` says C9 is red, in a garbled sentence ("C9 is a guard and is red only because
   nothing here is"). At `9cbad98` C9 passes, as its row says it should, and C1 to C3 fail with
   404. `f1d9695`'s body corrects it and names the mutation that makes C9 fail.
2. `b7368bc` says `delivery-calendar.test.ts` has 28 failing tests. It has 21; with
   `reseller-days.test.ts` (13) and `audit.test.ts` (6) that commit has 40 failing tests, each from
   the stub or the expected assertion.

Review round 1 (`CLEAN`, three minor findings): K5 to K7 guard the locks of the three saves no
test reached (A19, and A4 from the save side), and C8 now confirms an order dated on a closed day,
as its row and section 1 say. Each guard's commit names the mutation that makes it fail.

Final review pass 1 (`READY`, one medium and five low findings), each fixed in its own cycle or
noted:

1. The Settings line named a date no order gets after a calendar save, against decision 11.
   `DeliveryCalendarForm` takes `onChanged`, which Settings wires to the preview; E1 checks the
   line after Add day and Remove.
2. `DELETE` of a stored day before today answered 204 and wrote an audit entry, though GET does
   not list it. It is now 404 and the row stays, as the refusal table says (C7). Decided by
   Claude under Jason's delegation of 2026-12-03: the table already said so, and removing a past
   day changes no date any order can get.
3. `PUT .../blackouts/{date}` with no body and no `Content-Type` is 415; `api/README.md` says to
   send `Content-Type: application/json` even with no body.
4. Follow-up, not this pull request: no production code calls `DeliveryDates.compute` now; move
   `DomainRulesTest`'s delivery cases onto `DeliveryCalendar` and delete the class, in a
   `refactor:` commit.
5. Comments corrected: `DeliveryCalendars`' class comment (the reseller save locks only the
   reseller), two over-long lines, and `failures()` in `demo.spec.ts`.
6. Follow-up, not this pull request: the Orders empty state's cut-off is asked once per mount,
   so a tab left open past midnight in Manila names yesterday's cut-off until a reload, and a
   load without `?date=` asks the same preview twice.
