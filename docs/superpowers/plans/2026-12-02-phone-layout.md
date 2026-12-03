# Plan: phone layout fix

Date: 2026-12-02. Work item: `UI1` in `docs/agent-playbook.md`, which is parity increment 3
(`PI3`, "Phone layout fix") of
`county-architecture/design/2026-12-01-itemcount-parity-roadmap.md`, accepted by ADR 0020. The
rules it is built to are the UI design `county-architecture/design/2026-10-31-v1-ui-design.md`,
sections 4, 6.3 to 6.5 and 9. Branch `pi3-phone-layout`, stacked on county #31. Web only, and
layout only: nothing under `api/` changes, no migration (next free Flyway version stays `V10`),
no lock target, no OpenAPI or contract change, no new package, nothing under `web/lib`.

## 1. Scope and non-goals

The source, in full. Roadmap: "Phone layout fix. Orders and Production run fit 390 px (playbook
UI1)". Playbook: "Orders and Production run scroll sideways at 390 px (found by E2) ... the
page is 498 px wide at 390 px because the delivery date picker is 482 px wide; the status chips
scrolling sideways is by design, UI design section 9; `web/journey-screens/owner-phone/01` to
`06` show it; start with a reproducing `fitsWidth` assertion on Orders and Production run in
`journey-owner-phone.spec.ts`, then fix". UI design section 9: "The date picker keeps its
arrows at every width; chips scroll horizontally when they do not fit."

The planner was also told to check every other dashboard page at 390 px and include what it
found. Measured on this branch (production build, `e2e/fake-api.mjs`, Chromium, 390 x 900,
`document.documentElement.scrollWidth`):

| Page | Ordinary data | Longest valid unbroken text (*) | Cause |
|---|---|---|---|
| Orders (with orders, and empty) | 498 | 874 | date picker; then a card line |
| Production run (with rows, and empty) | 498 | 1097 | date picker; then the table |
| Order detail (also with a delivery report, and with the report form open) | 423 to 434 | 3123 | `.detail` is a grid whose one column grows to the lines table |
| Quote detail | 411 to 426 | 2490 | the same |
| Quotes, New quote, Delivery reports, Resellers, Products, Price tiers, tier prices | 390 | 862 to 1284 | text with no space never wraps |
| Settings | 390 | 390 | |

(*) An 80-character name with no space for a product, a reseller and a tier, a price of
`9999999999.99`, and an order note and a report note with no space. All pass validation today.

In scope, in three parts, each its own cycle:

- **A, the item.** Orders and Production run fit 390 px. The date picker keeps its label, both
  arrows, the date and the native input, all reachable.
- **B, the same defect on two more pages.** Order detail and Quote detail fit 390 px with
  ordinary data, with the Line total column in view.
- **C, text without spaces.** No dashboard page scrolls sideways at 390 px whatever valid text
  it shows. Kept because one of the texts comes from a reseller (section 2, L1). It is the last
  cycle and can be dropped without touching A or B.

Non-goals (YAGNI):

- No API, fake-API route, behaviour, wording or `web/lib` change. No new colour, size or token.
- No redesign: Production run and the detail lines stay tables below 900 px, as they are today
  (open question 1). The chips and the navigation keep scrolling inside themselves.
- No width other than 390 px is asserted. (After the candidate fix every page also fitted 360
  and 320 px with ordinary data; that is a measurement, not a promise.)
- No change at 900 px and up. The same text without spaces makes the tables up to 4111 px wide
  at 1280 px; that is a new row (section 5, step 6), not this item.
- No change to the reseller's order page (`app/order`), to dialogs or to the print layout.
- No shared e2e helper module: `fitsWidth` exists in the journey spec and inline in
  `demo.spec.ts`; the tiers do not share code today.

## 2. Threat model

Assets: the owner's working screens on a phone (the buttons that confirm, deliver and mark
paid; the totals; the delivery date control). No data, credential or request changes hands
differently: the change is one stylesheet and four wrapper elements.

Actors: owner; reseller holding a link; anonymous caller; owner of another tenant.

Entry points: none new. No endpoint, route, parameter or input is added or changed, so there
is no new `IsolationApiTest` case, no validated field and no rejection test. An anonymous
caller still stops at `proxy.ts` and an owner of another tenant still gets the API's 404; both
are untouched and already tested (`structure.test.ts`, `demo.spec.ts`, `isolation.spec.ts`).
The one path by which someone else's input reaches these screens is text a reseller typed: the
order note and the short-delivery report note (500 characters each, shown on Order detail and
Delivery reports).

| # | Abuse case | Control | Test |
|---|---|---|---|
| L1 | A reseller holding a link sends an order note or a report note with no space. The owner's Order detail becomes about 2,400 px wide on a phone and the action buttons leave the screen | Text wraps inside the page below 900 px; tables scroll inside their own box | F7 |
| L2 | An owner's own long name (product, reseller, tier) does the same to every list | The same | F8 |
| L3 | The fix hides what does not fit instead of fitting it (a clipped date input, a Line total behind a scroll), so the owner cannot pick a date or read a total | No `overflow: hidden` or `clip` on `html`, `body`, `.main` or the shell. The tests assert each control's right edge is inside the viewport, not only that the page does not scroll | F3, F5 |
| L4 | The new wrapper or class is used to put data into markup | React text only; no new element renders data. The existing scan bans inner HTML in every dashboard file | `structure.test.ts` (existing, must stay green) |
| L5 | A phone rule leaks into the kitchen printout: A4 is narrower than 900 px, so a bare `max-width: 899px` query matches when printing | Every new phone rule is `@media screen and (max-width: 899px)`; the wrapper's scroll rule is screen only | G2 |

## 3. Design

`api/`: untouched. No oversized class is touched or split: `OwnerResource` and `Owners` are
not near this change, and every page stays far under the 340-line limit of
`structure.test.ts` (the four edited files are 106 to 256 lines).

All CSS is in `web/app/ui.module.css`. The tests in section 4 are the contract; the rules
below are what passed the planner's measurement and the builder may adjust them, but not the
tests.

**A. Date picker.** `.datePicker` gets `flex-wrap: wrap`, so the native input drops to a
second line: line one is the label, `‹`, the date, `›`; line two is the input. Two traps:

- With wrapping on, the label stops shrinking and line one is 357 px in a 358 px box. One
  pixel of font difference on the CI runner would push `›` to line two. Keep the label at its
  present two-line width (`width: min-content` on `.datePicker > .label`), which leaves 42 px.
- Cycle C's `overflow-wrap: anywhere` turns that `min-content` label into one letter per line.
  The date picker must be excluded (`overflow-wrap: normal`). F3 catches both traps.

No markup change in `_components/date-picker.tsx` is expected.

**B. Detail pages.**

- `.detail` gets `grid-template-columns: minmax(0, 1fr)` (the 900 px rule keeps `2fr 1fr`).
- `@media screen and (max-width: 899px)`: `.table th, .table td` side padding 8 px instead of
  12 px, and `.table th { white-space: normal }` so "Unit price" may take two lines. With
  both, a line of ₱48,000.00 fits 390 px. Tables inside `.tableWrap` are hidden at this width,
  so only the four tables below change.
- New class `.tableScroll { overflow-x: auto }`, on a `div` around the four tables that stay
  tables on a phone: the lines table in `orders/[id]/page.tsx` and `quotes/[id]/page.tsx`, the
  report table in `_components/discrepancy-section.tsx`, and the table in
  `production-run/page.tsx`. It is the backstop for amounts and names the tightening cannot
  fit, the same rule the design gives the chips: scroll inside the element, never the page.
  Not `.tableWrap`, which hides its table below 900 px. In print it must not clip (L5).

**C. Text without spaces.** `@media screen and (max-width: 899px)`: `.main { overflow-wrap:
anywhere }`; `.table` and `.datePicker` go back to `overflow-wrap: normal` (with `anywhere` a
table breaks "Longganisa" in the middle to save width; the planner saw it); `.field select`
gets `width: 100%; min-width: 0` (the reseller select on New quote is 870 px wide with a long
name).

`web/e2e/fake-api.mjs`: no change expected. If it refuses a valid input a test needs, the
builder stops and reports; it does not loosen the fake.

## 4. Test list

No unit tests: there is no logic to put in `web/lib`. `npm test` must stay green unchanged.

### End to end, fake API (`web/e2e/demo.spec.ts`, appended)

In this file because the fake API holds one database that this serial file resets. Each test
calls `freshBusiness`, seeds through the fake API as the PI1 tests do, and opens the dashboard
with `signedIn(browser, baseURL!, 390)`. "Fits" is the file's existing check,
`scrollWidth <= clientWidth`, with the path in the message. "In view" means
`boundingBox().x + width <= 390`. Ordinary data: Longganisa Hamonado (pack, 120), Tocino (kg,
320), Aling Rosa, one order of 10 pack and 150 kg placed through her link.

| # | Behaviour | Fails first because |
|---|---|---|
| F1 | Orders fits at 390 px: with an order, and on a date with none (`?date=2020-01-01`) | 498 px wide |
| F2 | Production run fits at 390 px: with a confirmed order, and on a date with none | 498 px wide |
| F3 | On both pages at 390 px, on `?date=2026-09-30`: the two arrows, the date text and the "Choose a delivery date" input are each in view; the two arrows have the same `y`; the "Delivery date" label is no taller than 44 px (L3) | the input's right edge is at 498 |
| F4 | Order detail fits at 390 px in three states: confirmed; delivered with "Report a short delivery" open; delivered with a report filed. Quote detail fits for a draft with the same two lines | 434 and 426 px wide |
| F5 | On Order detail and Quote detail at 390 px the "Line total" header cell is in view, the lines table's wrapper does not scroll (`scrollWidth <= clientWidth`), and a lines-table cell's computed `overflow-wrap` is `normal` (L3) | the cell's right edge is at 434 |
| F7 | A reseller's order note of 500 characters with no space, and her report note of 500 with no space (sent through her link's API routes): Order detail and Delivery reports fit at 390 px, and "Mark paid" is in view (L1) | Order detail is about 2,400 px wide |
| F8 | A product, a reseller and a tier each named with 80 characters and no space, the product priced `9999999999.99`, with an order, a quote and a report on them: Orders, Order detail, Production run, Quotes, New quote, Quote detail, Delivery reports, Resellers, Products, Price tiers and tier prices each fit at 390 px (L2) | Orders is 874 px wide |

Guards, written last. They pass when written; the commit body says so and shows, per row, the
failure seen with the fix for that row removed (not committed):

| # | Behaviour |
|---|---|
| G1 | With ordinary data, Quotes, New quote and Delivery reports fit at 390 px (no test walks them at this width today) |
| G2 | With `page.emulateMedia({ media: "print" })` at 390 px, a Production run cell keeps 12 px side padding and the table's wrapper has `overflow-x: visible` (L5) |

### End to end, real stack (`web/e2e-real/journey-owner-phone.spec.ts`)

| # | Behaviour | Fails first because |
|---|---|---|
| J1 | `expect(await fitsWidth(phone)).toBe(true)` at the end of each of the six steps of J3.1 and J3.2 (the order card, confirmed, the production run, the paid dialog, delivered, marked paid) | `false`: 498 px wide on all six |

This is the reproducing assertion UI1 asks for and it goes in the first `test:` commit. The
real stack needs a PostgreSQL the session can sign in to; if the default role cannot, point
`E2E_DB_*` at a throwaway cluster (`web/e2e-real/README.md`). If it cannot be run at all, the
commit body says the red was seen on F1 and F2 only and that the `web` workflow is the
evidence for J1. Never report a failure or a pass that was not observed.

## 5. Commit sequence

Tests never change in a `fix:` commit. Each `test:` body lists the failing tests and the
widths they report. Each `refactor:` may be skipped only if the `fix:` body says there is
nothing to clean.

1. `docs: plan the phone layout fix` (this file, alone).
2. Cycle A. `test: Orders and Production run fit a 390 px phone` (J1, F1, F2, F3) /
   `fix: wrap the delivery date picker below its row width` / `refactor:`.
3. Cycle B. `test: order and quote detail fit a 390 px phone` (F4, F5) /
   `fix: keep the detail lines table inside a 390 px page` / `refactor:`.
4. Cycle C. `test: text without spaces does not widen a phone page` (F7, F8) /
   `fix: wrap unbroken text below 900 px` / `refactor:`.
5. `test: the phone rules leave the other pages and the printout alone` (G1, G2).
6. `docs:` playbook row `UI1` done (this plan, the pages fixed, the widths before); a new row
   `UI2`, open, "priority proposed, not set by Jason": text with no space widens the dashboard
   tables at 900 px and up (Orders 1914 px at 1280 px with an 80-character reseller name).
   `web/e2e-real/README.md`: drop both mentions of the open defect UI1 (the journey table row
   and "What a journey may not do").

Checks before the last commit: `cd web && npm ci && npm run lint && npm test && npm run build`,
`npm run e2e -- --trace off`, then `npm run e2e:real -- --trace off journey`. Look at all ten
pictures in `web/journey-screens/owner-phone/` and at Order detail and Quote detail at 390 px
(`E2E_SCREENSHOTS`), and at Orders at 1280 px: nothing above 899 px may look different.
`git diff --stat claude/project-thread-3ky7o8 -- api/ web/lib/` must be empty.

## 6. Open questions

Neither stops the build: the plan changes no design decision, it makes what is on screen today
fit. Jason can overturn either at review.

1. **Should the lines on Order detail and Quote detail, and the Production run, be cards on a
   phone?** UI design section 9 says "every table becomes a list of cards" below 900 px;
   section 6.4 calls it a lines table, and all three are tables on a phone today (the phone
   journey asserts the Production run row). Cards need new wording for a line (quantity, unit
   price, line total), which is a design change in `county-architecture`, so this plan keeps
   the tables and makes them fit.
2. **Is the native date input on its own second line acceptable?** Section 9 only says the
   picker keeps its arrows. The other ways to fit 390 px drop something from the row: the
   words "Delivery date", or the native input.
