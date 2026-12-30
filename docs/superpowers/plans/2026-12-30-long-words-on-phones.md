# Plan: a long word does not make the reseller's page scroll sideways, and small leftovers

Date: 2026-12-30. Work item: `SF2`. Source: playbook row `PI10-F1` and three
leftovers disclosed by the final reviews of PI10 and PI11. No ADR governs any
of them and none is contradicted; no ADR is needed.

**One pull request**, branch `sf2-long-words-on-phones`, cut from main at
`577afa4` (the merge of county #55; last migration `V21__stock_on_hand.sql`,
PI11 merged). It is the first item of this run, so it assumes nothing of PI12
to PI15; they stack on it. Every section and every test row below belongs to
this pull request.

Written without running anything (planning only). Where a row's first result
is a prediction, the row says so and says what the builder does either way.

**Refreshed against the code on 2026-12-30, just before the build.** No
earlier item of this run exists, so nothing was built in between and no
decision changed. Read and confirmed on `577afa4`: the stylesheet (4,651
bytes, no `overflow-wrap`), the three tables each inside a `.card`, the
helpers of section 4 by name, the two comments, `units.spec.ts` line 27, the
playbook rows and lines, the phone and print blocks of `ui.module.css`, the
pinned test classes of section 3. Made more exact: where each edit is (file
and line), how the dashboard's tables treat a long word, which test comment
stays, and what main shows for open question 1. The audit log (PI6) is in the
base; this item adds no mutation, so it writes no audit entry.

## 1. Scope and non-goals

In scope, quoted from the item ("Nothing else belongs in this item. Web and
docs only, apart from two comments."):

1. "Playbook row PI10-F1: a very long word in a product's name or a variant's
   label makes the reseller's page scroll sideways on a phone. Fix it wherever
   a name, a label or a unit's name is shown on that page (price list, order,
   orders, quotes, refusals, reports), starting with a browser test at 390 px
   that fails, within the page's CSS budget. Look for the same defect on the
   dashboard's screens and its printed production run at 390 px and fix it
   there only where a test shows it."
2. "web/e2e-real/units.spec.ts line 27: the locator of the row "g Takes
   fractions Active Retire" also matches the "kg" row and fails now and then.
   Make it exact."
3. "The comments in Quotes.java (class) and StockGate.java (hold) that say an
   acceptance "locks no product": api/README.md, lock target 4, has the right
   sentence."
4. "docs/agent-playbook.md: rows PI11 and W7 still say "under review, not
   merged"; both pull requests of PI11 (county #54 and #55) are merged and
   ADR 0023 is accepted."

Non-goals:

- No change to executable code under `api/src`, no migration, no OpenAPI
  change, no new dependency, page, route, endpoint, setting or validation
  bound. Names stay 80, labels 40, unit names 20 characters.
- No change to the reseller page's markup, script or `web/lib` logic: item 1
  is CSS in `web/lib/order-page/styles.ts` only. Changed in section 8: the unit
  has an element of its own in the three lines tables.
- No truncation, ellipsis or hyphenation; a long word breaks, nothing is cut.
- No dashboard CSS changes unless row D1 or P1 fails (section 4).
- Amounts at the money ceiling on the reseller's page are not hunted (they
  were a possible overflow before and are not a name, a label or a unit).
- The other playbook rows that say "not merged" are not edited ("Open for
  Jason", 1). Changed in section 8: lock target 2 of `api/README.md` is.
- No WebKit run; only Chromium runs in any tier.

## 2. Threat model

- **Assets:** none stored changes. The reseller's ability to use her page on a
  phone (reach "Place order", "Accept", "Send report"); the page's 8 KB CSS
  budget; the truth of the lock documentation; the trust in a green real-stack
  run.
- **Actors:** owner; staff member; removed staff member; reseller holding a
  link; anonymous caller; owner or staff of another tenant.
- **Entry points:** none new. Names, labels and unit names reach the page
  through the existing product, variant, unit and import operations, with their
  existing bounds and role gates. No endpoint, credential check, validation
  rule, tenant boundary, lock or log line changes, so there is no new
  isolation, authorisation or field-rejection test, and no audit row.

| # | Abuse case or failure | Control | Test |
|---|---|---|---|
| A1 | An owner or staff member types or imports a name, label or unit of one long word (by accident or to spoil the page); the reseller's page scrolls sideways and its buttons leave the screen | Text breaks inside the page (`overflow-wrap:anywhere`); a table too wide for its card scrolls inside the card, never the page | R1, R2 |
| A2 | The same word widens a dashboard screen or is cut off on the kitchen's printout | The dashboard's existing phone rules; a print rule only if P1 fails | D1, P1 |
| A3 | The fix makes ordinary words break, or the "Product" header break | `th` keeps `overflow-wrap:normal`; the quantity cell stays `nowrap`. Changed in section 8: `table` keeps `overflow-wrap:normal`, the quantity cell wraps between words, and only a name's word wider than its share of the screen or a unit's word wider than its column breaks, never an amount, and a quantity stays on the first line of its unit | R1 (header on one line), "phone: the reseller's lines tables keep ordinary words whole beside a large amount" and "phone: an order and a quote with unit prices of ₱12,500.00 and ₱125,000.00 show every figure whole, at 390 and at 360 px" and "a quantity is on the first line of its cell beside a unit with a space, on an order, a quote and a report at 390, 360 and 1280 px" (section 8; X1 cannot see a broken word) |
| A4 | Markup in a name runs on the reseller's page | Unchanged: every value goes through the escaping `html` template; no `raw` is added | X2 (existing), and three guards for a unit's own element (section 8) |
| A5 | The stylesheet outgrows the page budget | Unchanged test: CSS under 8 KB, page under 50 KB | X3 (existing) |
| A6 | A real-stack test passes on the wrong row ("kg" for "g") and hides a defect, or fails at random | The row is matched by its exact name | T1 |
| A7 | A comment says an acceptance locks no product; a later change relies on it and adds a `FOR UPDATE` on a product, which deadlocks with the key-share lock of the inserted lines | The comments say what lock target 4 says | review against `api/README.md`; `StockPlacementConcurrencyTest` (existing) |

A reseller cannot set a name, a label or a unit. A removed staff member, an
anonymous caller and another tenant reach nothing new: no operation is added
and no gate moves.

## 3. Design

No class under `api/` changes behaviour; `OwnerResource` and `Owners` are not
touched; nothing oversized grows.

**Item 1, reseller's page.** `web/lib/order-page/styles.ts`, three edits, about
75 bytes (the stylesheet is about 4.6 KB of its 8 KB):

- `body{…;overflow-wrap:anywhere}`. It is inherited, so it covers every place
  the item lists without naming each: `.row` and `legend` on the price list,
  the error block of a refusal, the lines' tables of the order, the quote and
  the report, the report form. `anywhere` (not `break-word`) is needed because
  only it lowers the min-content width, which is what lets the flex item
  `.row span` and a table's name column shrink.
- `th{…;overflow-wrap:normal}`, so a squeezed name column never breaks the
  word "Product". Changed in section 8: the declaration is on `table`.
- `.banner,.card{…;overflow-x:auto}` on the existing rule (or `.card` alone if
  shorter). The three tables are all inside a `.card`. The quantity cell
  (`.r`, `nowrap`) keeps "2 Tray × ₱210.00" on one line; with a unit of 20 wide
  characters the table is wider than the card and scrolls inside it, as the
  dashboard's tables do in `ui.module.css` ("Never the page"). Changed in
  section 8: `.r` has no `nowrap`, so a quantity wraps between words.

If the browser test shows one of these declarations does not do its job in
one of the two fonts, the builder changes declarations in `styles.ts` only,
keeps the three behaviours above, and says what and why in the body of the
fix commit. Markup and `web/lib` logic stay as they are.

**Item 1, dashboard.** Expected: no change. In the phone block of
`web/app/ui.module.css` (`@media screen and (max-width: 899px)`) `.main`
already has `overflow-wrap: anywhere`; `.table` and `.datePicker` are set
back to `normal` there on purpose, so in a table that stays a table a long
word is not broken and the table scrolls in `.tableScroll`. Existing tests
cover a name of 80 (`P`) on eleven pages, and
name, label and unit together on Stock; none covers a label of 40 and a unit
of 20 wide characters on the other screens. D1 does. If a page fails, the fix
is one rule in that phone block for the class that overflowed (or
`ui.tableScroll` on the wrapper of a table that has none), in that cycle's
fix commit. The `.table { overflow-wrap: normal }` rule stays.

**Item 1, printout.** Predicted to fail: the phone rules are `screen` only,
so in print a name without a space cannot wrap and runs off the paper (the
wrapper, `.tableScroll`, is `overflow-x: visible` in print, which the
existing print test pins). Fix, if P1 fails: inside `@media print` in
`ui.module.css`, `.table td { overflow-wrap: anywhere; }`. Nothing else in
print changes.

**Item 2.** `web/e2e-real/units.spec.ts` line 27: add `exact: true` to the
`getByRole("row", { name: … })` options. `name` is a substring match by
default, so "g Takes fractions Active Retire" also matches the seeded "kg"
row: the assertion can pass on "kg" before the "g" row is drawn, and matches
two rows after. Line 87 (`/^kg/`) is already anchored and stays. The row's
cells are the name (a button), "Takes fractions" or "Whole numbers only",
"Active" and the "Retire" button, so the exact name is the string already
there. If the real-stack run shows the accessible name differs, the builder
anchors a regular expression (`^…$`) instead and says so in the commit body.

**Item 3.** Comments only, reworded to lock target 4's sentence:

- `persistence/Quotes.java`, class comment (line 37): replace "and it locks no product,
  because the quote's captured prices are the order's prices" with: it takes
  no lock on a product itself, because the quote's captured prices are the
  order's prices; the order lines it inserts take a key-share lock on their
  products through the foreign key while it holds the levels, which
  `FOR NO KEY UPDATE` does not conflict with (`api/README.md`, lock target 4).
- `persistence/StockGate.java`, `hold(long, List<QuoteLine>)` (lines 82 and
  83; the phrase runs over the line break): replace "an acceptance locks no
  product" with "an acceptance holds no product (its
  inserted lines only key-share lock theirs, `api/README.md`, lock target 4)".

`StockLevels.tracked` ("with no product locked") describes its caller's state
correctly and stays. So does the comment "H5. An acceptance holds no product"
in `StockPlacementConcurrencyTest` (line 156): it is the README's wording, and
a test file. Lines stay within the formatter's width.

**Item 4.** `docs/agent-playbook.md`:

- Row `W7` (line 148): "built as PI11 (parity increment 11): PR A and PR B (the refusal)
  merged, county #54 and #55".
- Row `PI11` (line 177), status cell: "merged: PR A county #54, PR B county #55"; the
  sentence "PR A must not merge before ADR 0023, proposed, is accepted"
  becomes "ADR 0023 is accepted (merged in `county-architecture`; its own
  status line says it becomes accepted when merged)". The rest of the cell
  stays. Checked: ADR 0023 is on the main line of `county-architecture`
  (merge `50d3d07`, its pull request 12). The ADR itself is not edited.
- Section W7, "As built" (line 404): "the proposed ADR 0023" becomes
  "ADR 0023".
- Row `PI10-F1` (line 179): status "built as SF2" with this plan's path.
- New row `SF2` (section 7).

**Migrations:** none; the next free version stays free (V22, checked: V21 is
the last).
**Locks:** none. **OpenAPI:** no change; `updateOpenApi` is not run.

**Pinned tables and counts:** `AccessTable`, `AuditTable`,
`AuditCoverageTest`, `StaffAccessApiTest`, `OwnerAuthApiTest`,
`ResourceStructureTest`, the contract walk (`ContractOperations`) and
`PAGE_LINE_LIMIT` (340) in `web/lib/dashboard/structure.test.ts` do not
change: no operation, audited change or dashboard page is added. The fake-API browser
count rises by four tests (R1, R2, D1, P1; changed in section 8: by ten, and the unit count by three); the unit and
real-stack counts do not change.

**Hooks.** Earlier items: PI9 (units), PI10 (variants, `product-rows.ts`),
PI11 (the stock refusal's words, lock target 4). Later items (PI12 to PI15):
anything they add to the reseller's page inherits the `body` rule; a new
table there goes inside a `.card`.

**Web.** No logic changes, so nothing moves to `web/lib` beyond the stylesheet
constant that is already there.

**Version skew and rollback.** Web CSS, a test, comments and docs: nothing
stored, no API change. A new web works with an older API and an older web with
this API exactly as before. Rolling back restores the sideways scroll.

**Docs:** `web/README.md`, the row of `app/order/[token]/**/route.ts`: one
clause, "a word too long for the page breaks, and a table too wide scrolls
inside its card"; `docs/agent-playbook.md` (item 4); this plan's "as built"
note if the builder departs from section 3.

## 4. Test list

In build order. All new rows are in `web/e2e/demo.spec.ts`, on the fake API,
with the existing helpers (`freshBusiness`, `addUnits`, `variantOf`,
`placeOrder`, `confirmOrder`, `deliverOrder`, `draftQuote`, `fileReport`,
`trackStock`, `signedIn`, `expectFits`, `expectInView`, `visibleText`,
`unbroken`, the constant `PHONE`; all are in the file today). The reseller's
context is `browser.newContext({ javaScriptEnabled: false, viewport: { width:
PHONE, height: 844 } })`, as in the variants journey. The wide fixture, "the wide product": name
`unbroken("W", 80)`, its variant's label `unbroken("W", 40)`, its unit
`unbroken("W", 20)`. No fake-API change is expected; if one is needed it goes
in the test commit.

| # | Behaviour | Fails first because |
|---|---|---|
| R1 | Reseller, 390 px, JavaScript off: the wide product and a second product of 80 wide characters with two variants of 40 wide characters each. The price list fits; "Place order" is in view. An order under the wide product's minimum comes back refused and fits. An order that is placed shows its confirmation: it fits, "Back to price list" is in view, and the header "Product" is on one line (one client rect) | assertion: the price list is wider than 390 px (776 px was seen with 40 W's) |
| R2 | Reseller, 390 px, JavaScript off, the wide product with its stock tracked: a sent quote fits with "Accept and place order" in view; an acceptance above what is left comes back refused and fits; a delivered order's report form fits with "Send report" in view; a received quantity above the ordered one comes back refused and fits; the filed report fits | assertion: the quote's page is wider than 390 px |
| D1 | Dashboard, 390 px, the wide product with a confirmed order, a delivered order with a report, and a draft quote: `/orders`, `/orders/{id}`, `/production-run`, `/quotes`, `/quotes/new`, `/quotes/{id}`, `/discrepancies`, `/products`, `/price-tiers/{id}`, `/reports`, `/audit-log` each fit | predicted guard: passes when written. Mutation for the commit body: remove `overflow-wrap: anywhere` from `.main` in the phone block. Any page that fails instead is a red row and gets the fix of section 3 |
| P1 | Production run in print (`emulateMedia({ media: "print" })`) at 680 px, the width of A4 inside its 15 mm margins (D4), with the wide product confirmed: the page fits and the table is no wider than its wrapper | predicted assertion: the table is as wide as the 80-character name. If it passes when written it is a guard (mutation: `white-space: nowrap` on `.table td` in print) and no CSS changes |
| T1 | Real stack, `web/e2e-real/units.spec.ts`: the rows "Tray Whole numbers only Active Retire" and "g Takes fractions Active Retire" are found by exact name | a test repair, not a red row: see cycle 4 |
| X1 | Existing, unchanged, in both fonts: the reseller's pages with ordinary data ("the order page with a product sold by two units", "…of two variants", "the confirmation of an order of two variants", the quotes and report journeys) and the row names they assert, such as "Longganisa · 250 g 2 pack × ₱110.00 ₱220.00" | not new: stays green through every commit |
| X2 | Existing, unchanged: `handlers.test.ts`, `product-rows.test.ts`, `quotes.test.ts`, `discrepancy.test.ts` escape markup in names, labels and units | not new |
| X3 | Existing, unchanged: `handlers.test.ts` "stays within the page budget: under 50 KB with a 2 KB script and 8 KB of CSS", and the two 50-product budget tests; `web/lib/tokens.test.ts` | not new |
| X4 | Existing, unchanged: "phone: names of 80 characters without a space…", the Stock phone tests, "the printout of the production run keeps its padding and does not scroll" | not new |

No endpoint or validated field is added or changed, so the isolation and
rejection rows are those of PI9 to PI11, unchanged and still run.

## 5. Commit sequence

1. `docs: plan long words on phones` (this file, alone).
2. `test: a long word does not make the reseller's page scroll sideways`
   (R1, R2; body: the failing names and widths) →
   `fix: a long word does not make the reseller's page scroll sideways`
   (`styles.ts`). Body of the fix: nothing to clean up, if so.
3. `test: a long label and unit do not widen a dashboard screen` (D1; body:
   passes when written, with the mutation, or the failing pages) → only if a
   page failed, `fix: <that screen> wraps a long word`.
4. `test: the printed production run wraps a long word` (P1) →
   `fix: the printed production run wraps a long word` (`ui.module.css`), or
   no fix if P1 is a guard, said in the test commit's body.
5. `test: the units row is found by its exact name` (T1). Test file only; the
   body says why there is no green commit (the defect is in the test) and
   gives the result of the real-stack run of this spec.
6. `docs: an acceptance key-share locks its products; stock on hand is
   merged`: the two Java comments, the playbook rows, `web/README.md`.

Checks at the end, one at a time (ENV.md): in `web/`, `npm ci`, `npm run
lint`, `npm test`, `npm run build`, `npm run e2e -- --trace off` in both
fonts; the API build once (it compiles and formats the two edited comments;
no executable line changes); then the real-stack tier for `units.spec.ts` on
that jar.

## 6. Decisions

Decided by Claude under Jason's delegation of 2026-12-30 ("take over, decide
for me from this point moving forward. use context.dev to help decide in case
you need me."), not by Jason; each can be overruled:

- D1: one rule on `body`, not one per place. It is the fewest bytes and the
  item lists every screen of the page. It also wraps a business's name, a
  reseller's name and a note; that is the same defect on the same page and
  gets no row of its own.
- D2: in a lines table the unit is not broken; a table too wide scrolls
  inside its card. Breaking the unit needs either new markup with a fixed
  width cap, which breaks ordinary unit names longer than the cap, or a
  quantity cell that wraps, which changes how every ordinary order reads. The
  dashboard already made this choice for its tables. Changed in section 8: the
  quantity cell does wrap, between words, and a unit's word wider than its
  column breaks.
- D3: no unit test asserts the CSS text; the browser rows are the tests and
  the existing budget test bounds the size. A string match on a stylesheet
  pins spelling, not behaviour.
- D4: the printout is measured at 680 px, not 390 px. Paper is never 390 px
  wide, and at 390 px the four column headers alone may not fit in CI's wider
  font (not measured), which would be a failure no kitchen can see. The
  existing print test at 390 px stays as it is.
- D5: the dashboard is covered by one sweep (D1) on the screens that show a
  label or a unit and have no such test; Stock, Units, the variants dialog,
  the selling units dialog and price tiers with a wide unit already have one.
- D6: item 2 is a single `test:` commit with no green commit, since no
  production code is wrong.
- D7: the Java comments go in the `docs:` commit; they change no behaviour and
  need no test.
- D8: one pull request; the four parts are a few lines each.

### Open for Jason

Nothing here blocks the build; the builder does not stop at these.

1. Rows `W8`, `W9`, `PI6`, `PI7`, `PI8`, `SF1`, `PI9` and `PI10` of the
   playbook also say "under review, not merged". Main holds the merges of
   county #43 to #55 and every migration up to V21, so they appear merged;
   which pull request is which row was not matched one by one. The item names
   two rows, so they are left; say so if they should be corrected too.
2. `api/README.md`, lock target 2 (lines 613 and 614), says in a parenthesis
   that accepting "locks no product", two paragraphs above target 4's exact
   sentence. The
   item names two comments only, so the README is left. Closed in section 8:
   the sentence is corrected.
3. D2 can be overruled: say so if a long unit should break inside the table
   instead of the table scrolling in its card. Changed in section 8: it breaks.
4. Nothing here was checked on Safari or on a real phone.

## 7. Playbook row

`SF2`, after `PI10-F1` in the work queue of `docs/agent-playbook.md`: "A long
word does not make the reseller's page scroll sideways, and small leftovers",
priority "P2; priority proposed, not set by Jason", status "built on branch
`sf2-long-words-on-phones` and under review, not merged", with this plan's
path and the four parts in one line each. No dependency.

## 8. As built

Decided by Claude under Jason's delegation of 2026-12-30, not by Jason; he can overrule each.

- R2, a refused acceptance: the fake API took any acceptance, so it had nothing to refuse with. It now
  refuses one for more than is available, in the API's words for "some left" and "out of stock"
  (`web/e2e/fake-stock.mjs`, `short`, in the test commit). It still takes any order, which no test needs refused.
- R2, a refused report: a received quantity above the ordered one is not refused, it is filed as
  over-delivery. The test empties the box instead: the refusal names the product, so it holds the long words.
- D1 passed as written, so no screen of the dashboard changed. P1 failed as predicted and got its rule.
- Section 3 breaks ordinary words, which A3 says it must not, and no row of the list saw it: X1 matches rows
  by their text. With `overflow-wrap: anywhere` in a lines table the name column shrinks below a word, and an
  ordinary order read "Longgani/sa". `table` has `overflow-wrap: normal` instead of `th`, as the dashboard's
  tables do: a long name is broken on the price list, in a refusal and on the report's form, and in a lines
  table it scrolls inside the card.
- That scrolling cut the amounts of ordinary orders at the card's edge (round 1 review), with no sign that the
  card scrolls. On main the table was drawn over the card's border into the page's margin of 16 px, and the page
  scrolled only once that was used up: at 390 px, in the local font, a total of ₱15,600.00 was whole and the page
  was 390 px wide, and on this branch it was cut by 7 px. `.r` no longer has `white-space: nowrap`, so a
  quantity, a report's difference and the header "Qty × price" break between their words and leave the room to
  the amounts, which have no space to break at. This departs from D2, which rejected a quantity cell that
  wraps, and from A3, whose control was that the cell stays `nowrap`. The reason: a total the reseller cannot read is worse than a quantity
  over two lines. The cost: "50 pack × ₱120.00" reads over two lines on most ordinary orders on a phone, also on
  some where it fitted on one, and over three at 360 px in the wider font. What is left: with the two products of
  the test every total up to ₱984,000.00 is whole at 390 and 360 px in both fonts; one of ₱10,589,001.00 is cut
  at 360 px, and so is a table with a longer word than these in its name or unit, and scrolls inside its card.
  The next point changes that for a long word.
- A name, label or unit with no space still left only the Product column in view (final review, pass 1). A word of a
  name wider than `min(32vw, 9em)`, the name cell's `max-width`, now breaks, and so does a unit's word wider than
  its column (at first: wider than a cap of its own). This overrules D2 for such a unit, because a unit over
  several lines can be read and a total outside the card cannot.
- The unit's cap was on the whole quantity cell at first, so a unit price of about ₱10,000.00 or more broke in the
  middle of the figure: "₱125,000." over "00" (final review, pass 2). No row had a price above ₱1,320.00. The unit is
  now in a `<span class="unit">`, in the tables of the order, the quote and the report; only its text may break
  inside a word, and a price never does. This changes markup, which section 1 excludes: the stylesheet alone cannot tell a unit from the
  price beside it. A price kept whole by `white-space: nowrap` in the capped cell was refused, because it ran up to 16 px
  over the Total. The unit still goes through the escaping template; three unit tests guard that. The other
  choice, no cap on the unit, was refused because one unit of 20 letters puts the amounts outside the card again.
- The `<span>` was an inline block with the cap as its `max-width` at first, and a unit with a space that was wider
  than the cap wrapped inside it, with the quantity beside its last line: "tray of 30" over "9 pcs" (final review,
  pass 3). A unit's name may hold spaces, and no row and no measurement had one. It is plain inline text now, with
  `overflow-wrap: anywhere`, so quantity, unit and price wrap in reading order; the second cell of a row has a
  `min-width` of `min(24vw, 7em)`, the room that keeps an ordinary unit's word whole. The markup did not change.
  Two others were measured and refused. The quantity inside the capped block adds a line to about a third of the
  ordinary cells at 390 px. `vertical-align: top` on the block reads "9 tray of 30 ×" over "pcs".
- What was measured, in both fonts, in Chromium, each table of one line: 2,100 with a unit of one ordinary word
  (12 names, 7 units, 5 totals, 5 prices up to ₱125,000.00), 2,400 with a unit that has a space (8 units such as "box
  of 12 bottles" and "Malaking garapon"), 300 with a unit of 14 letters ("Kalahatingkilo") and 1,080 of a report. At
  320, 360, 390, 412, 480 and 1280 px no figure breaks and every quantity is on the first line of its cell. At 390 px no word
  of an ordinary name or unit breaks, and nothing is cut except, in the wider font, a total of ₱198,000.00 or more
  beside a price of ₱125,000.00 and the name "Unsweetened Chocolate" or "Longganisang Hubad", by up to 6 px. From
  412 px nothing is cut and no ordinary word breaks.
- A unit of about 14 letters in one word is not ordinary here: "Kalahatingkilo" breaks where its column is narrower
  than it is, in 47 of the 300 tables at 390 px in the local font and 140 in the wider one, and in 55 at 412 px in the
  wider one, all beside a total of ₱6,000.00 or more. At 480 px and wider it is whole. With the cap it broke in every
  table at 390 px, and in the wider font at 1280 px too.
- What is left at 360 px: in the wider font a name's word of about 11 letters ("Unsweetened") can break, and so can a
  unit's word of 9 or 10 ("Styrofoam" in 71 of its 300 tables, "kalahating" in 99), beside a total of ₱6,000.00 or
  more. A name with a word of about 8 letters or more, beside a price of ₱12,500.00 or more, can have its total cut,
  by up to 22 px in the local font and 32 px in the wider one; in the wider font so can one beside a lower price, by up
  to 11 px. The table then scrolls in its card. The column's `min-width` is behind 60 of the 378 tables of a one-word
  unit that are cut there in the wider font, by up to 8 px, all with a total of ₱198,000.00 or more beside a price of
  ₱120.00 or less; a smaller one breaks "Styrofoam" at 390 px. Before the price was kept whole it was broken there
  instead: a figure in two pieces can be read as another figure, a cut one shows that it is cut. Beside a long word a
  total of ₱15,600.00 is whole and one of ₱198,000.00 is cut by 8 px (whole in the local font).
- At 320 px, which the item does not name, "Marshmallow", "Unsweetened", "Styrofoam", "Container", "Malaking" and
  "kalahating" can break, and totals are cut by up to 50 px in the local font and 59 px in the wider one, most beside a price of
  ₱12,500.00 or more. Accepted.
- CSS 2.1 does not oblige a browser to honour `max-width` or `min-width` on a table cell. Chromium honours both, no
  other was tried. One that ignores the name's `max-width` scrolls the table inside its card; one that ignores the
  unit's `min-width` can break an ordinary unit where the table is tight, and never an amount.
- `api/README.md`, lock target 2, said that accepting "locks no product", against target 4 and the two comments. It
  says now what they say. The item named the comments only; one sentence that contradicts them is the same defect.
- In print, `.table td` broke a unit such as "Garapon" beside a long name. The rule is on `.table td:first-child`.
- Six rows were added for these, so the fake-API browser count rises by ten, not four: "phone: the reseller's
  lines tables keep ordinary words whole beside a large amount", "phone: an ordinary order, quote and report show
  every amount whole inside the card, at 390 and at 360 px", "phone: an order, a quote and a report show every
  amount inside the card beside words that have no space, at 390 and at 360 px", "phone: an order and a quote with unit
  prices of ₱12,500.00 and ₱125,000.00 show every figure whole, at 390 and at 360 px", "a quantity is on the first line
  of its cell beside a unit with a space, on an order, a quote and a report at 390, 360 and 1280 px" and "the printout
  of the production run keeps an ordinary unit whole beside a long name".
- Item 4 left one line of the playbook behind: the decision register's note on PD6 said that ADR 0023 is not
  accepted yet. It says accepted now, as row PI11 does.
