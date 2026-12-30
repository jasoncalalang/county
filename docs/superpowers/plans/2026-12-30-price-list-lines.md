# Plan: a price and what is already ordered are two lines of the price list

Date: 2026-12-30. Work item: `SF3`. Source: a defect reported on 2026-12-30:
on a reseller's price list, once they have ordered for the date, a product
with one orderable row reads "₱120.0010 pack already ordered". The item has
no playbook row yet; this pull request adds it. No ADR governs the layout of
a row and none is contradicted; no ADR is needed (nothing here weakens
isolation, authentication, validation or secrets handling).

**One pull request**, branch `sf3-price-list-lines`, cut from `ui5-logo` at
`92ff6b5`. Web and docs only.

Written without running anything (planning only). Where a row's first result
is a prediction, the row says so and says what the builder does either way.

**Refreshed against the code on 2026-12-30, just before the build.** The plan
was first read on `main` at `1d28543`; it is now read on `92ff6b5`, which
holds SF2, PI12 A and UI5. What the refresh found:

- The cause is unchanged. `web/lib/order-page/product-rows.ts` is as the plan
  read it; no earlier item touched it or `product-rows.test.ts`.
- SF2 changed `web/lib/order-page/styles.ts`: `body` now has
  `overflow-wrap:anywhere` and `table` has `overflow-wrap:normal`, with rules
  for table cells. None of them makes `.small` a block in a row, so the
  defect is still there. The stylesheet is about 5.1 KB of its 8 KB budget
  (`handlers.test.ts`, "stays within the page budget"); one more selector
  fits.
- UI5 changed only the `<head>` written by `page()` in `render.ts` (the tab
  icon). It does not touch a row. PI12 A changed nothing on the reseller's
  page.
- SF2 added browser helpers this item's test uses instead of writing its own:
  `resellerPhone(browser)`, `expectFits`, `expectInView`, `placeOrder`,
  `freshBusiness`, `shot`, all in `web/e2e/demo.spec.ts`.
- Reading for the scope's third bullet found one more place with the same
  shape, which the first plan did not name: the delivery banner in
  `catalogPage` (`render.ts`) puts `<span class="small">Orders placed after
  ... go to the next delivery day.</span>` and, when ordering closes today,
  `<span class="small">Order by ... today.</span>` side by side with nothing
  between them. `.banner strong` is a block; `.banner .small` is not. Test T3
  decides whether it is the same defect.
- Nothing an earlier item did makes a decision of this plan impossible. No
  decision changed.
- No migration, no access table, no pinned count, no OpenAPI change and no
  audit entry apply: the item adds no operation and no mutation. The next
  free Flyway version stays `V23` and is not used.

## 1. Scope and non-goals

In scope:

- In a `.row`, the price and "already ordered" are on lines of their own, as
  they already are in a product with several rows (`.product .small`).
- The smallest change to the stylesheet. The markup does not change unless a
  test shows it must.
- Every other place of the reseller's pages where two `.small` texts are
  siblings: fixed there only if a test shows the same defect. Read on
  `92ff6b5`, the only other such place is the delivery banner (above). The
  row of a delivery report (`discrepancy-render.ts`) has one `.small` after a
  block `<b>` and is not such a place.

Not in scope (YAGNI): the wording, the order of the texts, the dashboard, the
API, the fake API, the real-stack tests (`web/e2e-real/minimum-order.spec.ts`
looks for the text alone and stays as it is).

## 2. Threat model

Assets: the reseller's price list, as HTML built by `web/lib/order-page/`.
Actors and entry points are unchanged: a reseller holding a link reads
`GET /order/{token}`; the owner, an anonymous caller and the owner of another
tenant gain nothing, because no route, input, output or caller is added.

| Abuse case | Control | Test |
| --- | --- | --- |
| A product name, a variant label or a unit holding markup is shown in the row whose style changes | Everything shown stays escaped by the `html` template; the stylesheet is a constant passed through `raw`, and stays a constant | Existing: `handlers.test.ts` "1 &lt;b&gt;x&lt;/b&gt; already ordered" and `product-rows.test.ts`. Not changed by this item; they must stay green |
| The stylesheet grows past the page budget | The 8 KB bound | Existing: `handlers.test.ts` "stays within the page budget" |

There is no new endpoint and no new validated field, so there is no new
isolation test and no new rejection test.

## 3. Design

One file of production code: `web/lib/order-page/styles.ts`.

- The rule `.product .small{display:block}` gains `.row .small` (and
  `.banner .small` only if T3 fails first). That is the whole fix.
- The delivery report's row (`<b>` then one `.small`) becomes a block too. It
  already starts on its own line; its line is 20 px instead of 24 px high,
  inside a row whose `min-height` is 64 px. T4 guards that the row keeps its
  box.
- No class, package, migration, lock or OpenAPI change. No oversized class is
  touched. `product-rows.ts` and `render.ts` are not edited.

## 4. Test list

All in `web/e2e/demo.spec.ts`, on the fake API, with `resellerPhone` for
390 px and a second context for 1280 px.

How the lines are compared: by client rectangles of the texts
(`Range.getClientRects()` on each span), not by `boundingBox`, because an
inline span that wraps has a box that starts on the line where the text
before it ends. "Above" means the bottom of the last rectangle of the first
text is at or above the top of the first rectangle of the second.

| # | Behaviour | Fails first because |
| --- | --- | --- |
| T1 | A product with one orderable row and an order placed for the date (Longganisa Hamonado, pack, 120; 10 pack ordered through `placeOrder`), at 390 px and at 1280 px: the price ends above the line where "10 pack already ordered" starts; the row's `innerText` has a line break between "₱120.00" and "10 pack already ordered"; `expectFits`; the quantity box is inside its card and at the same left edge as the box of a product with nothing ordered | Both spans are inline: the two texts share a line and `innerText` reads "₱120.0010 pack already ordered" (assertion) |
| T2 | The same with a minimum (minimum 20 pack, 20 ordered): "... minimum 20 pack per delivery date" ends above the line where "20 pack already ordered" starts, at both widths; and in a refused row (`.bad .small`: a quantity the page refuses for that row, after the order is placed) the two are still on their own lines and both are in the danger colour | At 390 px the first text wraps and the second starts on its last line (assertion). The colour assertion is a guard: it passes when written; the commit body says so and shows that removing `.bad .small` makes it fail |
| T3 | The delivery banner inside ordering hours that close today (hours set through `PUT /settings/order-window`, the clock pinned through `/__now` as the ordering hours test does): "Orders placed after ... go to the next delivery day." ends above the line where "Order by 5:00 PM today." starts, and `innerText` has a line break between them, at 390 px | Prediction: fails, the two spans are inline and read "...next delivery day.Order by 5:00 PM today." If it passes when written, the banner is not this defect: keep the test as a guard, say so in the commit body with the mutation that makes it fail, and leave `.banner` alone |
| T4 | Guard: a delivery report's form at 390 px keeps "Ordered 10 pack" under the product name, the row at least 64 px high, and its quantity box inside the card | Passes when written and must still pass after the fix. The commit body says so and shows a mutation that makes it fail (for example `.row .small{display:none}`) |

Not added: unit tests of the markup (it does not change; the existing ones
pin it), a real-stack test (the CSS is the same there).

## 5. Commit sequence

1. `test: a price and what is already ordered are two lines of a row` (T1,
   T2, T4). The body names the failing tests and the failure, and the guards.
2. `fix: a price and what is already ordered are two lines of a row`: the
   `.row .small` selector. No test file changes. The body says there is
   nothing to clean up (one selector), so no `refactor:` follows.
3. `test: the banner's two lines are two lines` (T3).
4. `fix: the banner's two lines are two lines`: the `.banner .small`
   selector; only if T3 failed. Same note on `refactor:`.
5. `docs: SF3, a price and what is already ordered are two lines`: the
   playbook row (section 7).

Checks, one at a time, on the last commit: `npm ci`, `npm run lint`,
`npm test`, `npm run build` in `web/`; the fake-API e2e, and once more with
the wider font (`FONTCONFIG_FILE`); the real-stack e2e. No API run: `api/` is
not touched.

## 6. Decisions and open questions

Decided by Claude under Jason's delegation of 2026-12-30 ("take over, decide
for me from this point moving forward. use context.dev to help decide in case
you need me."). Jason can overrule any of them.

- Own lines rather than a separator between the two texts, because the other
  form of the same list (a product with several rows) already does so and a
  phone has no room for both on one line.
- The banner, if T3 shows the defect, gets the same answer for the same
  reason: one rule, and the two sentences already end in a full stop each.
  To overrule: drop commits 3 and 4; nothing else depends on them.
- A stylesheet change, not a markup change, so the unit tests that pin the
  markup keep their meaning.

Open for Jason: none. The builder does not stop for a question here.

## 7. Playbook row

One row for `SF3` in `docs/agent-playbook.md`, after `SF2`: "A price and what
is already ordered are two lines of the price list"; P2, priority proposed,
not set by Jason; built on branch `sf3-price-list-lines` and under review,
not merged; this plan's path; stacked on `ui5-logo`; web only, no migration,
no OpenAPI change; depends on SF2 (the same stylesheet) and UI5 (the base).

## 8. Deploy

Web only. No migration, no contract change. Rolling back restores the joined
text.
