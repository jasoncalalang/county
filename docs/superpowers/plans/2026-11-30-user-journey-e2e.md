# Plan: user journey Playwright tests

Date: 2026-11-30. Work item: Jason's request of 2026-11-30, made right after he asked to see
the screens built so far. It is not in `docs/agent-playbook.md` yet; the last commit adds it as
`E2`. Web tests only: no change under `api/`, `web/app` or `web/lib`, no migration, no contract
change, no new package.

## 1. Scope and non-goals

The source, in full: "I would appreciate it if we have a journey of playwright tests".

Reading: Playwright tests that walk the app as whole user journeys, start to finish and screen
to screen, and that show him each screen on the way.

### What exists, and what the journeys add

`web/e2e-real/` already has seven story specs (demo script, quotes, short-delivery reports,
history, fractions, link expiry, isolation). Each proves one feature on its own tenant, takes
no screenshots and has no named steps. The journeys do not repeat their feature assertions
(rounding, 422 bodies, expiry dates, history lines). They add:

1. **One continuous journey per actor and goal on one tenant**, so state made on one screen is
   what the next screen shows (a renamed business on the reseller's page, a deactivated
   product missing from it, a cancelled order missing from the production run).
2. **Each user step is a named `test.step`** with a full-page screenshot, saved as
   `web/journey-screens/<journey>/<NN>-<step>.png` and attached to the Playwright report.
3. **Screens and actions no spec in either tier walks today** (checked by grep on 2026-11-30):
   product inline edit (name, price) and the Active switch; Settings **Save** and "Saved";
   **Sign out**; the status filter chips on Orders and Quotes (today only reached by URL); the
   production run notice "N orders are not yet confirmed and are not included" and its
   "Nothing to make" empty state; the owner's **Cancel order** dialog with **Keep**; deliver
   answered **Yes**; **Cancel quote**; the reseller's stale cancel ("Order #N is confirmed.
   Contact your supplier to change it."); and the whole dashboard below 900 px, where tables
   become cards (UI design section 9: the owner uses it "on a phone at the market").

Already walked and therefore only passed through, not re-asserted in depth: the Delivery
reports list (`discrepancy.spec.ts`), reissue and expiry (`link-expiry.spec.ts`), block and
unblock (`demo.spec.ts`).

### The three journeys

| File | Actor and goal | Viewport |
|---|---|---|
| `journey-owner.spec.ts` | A new owner goes from sign-in to a delivered, paid order, through every dashboard screen, and signs out | 1280 x 900 |
| `journey-reseller.spec.ts` | A reseller with a link orders, cancels, accepts a quote, reports a short delivery and sees it answered; JavaScript off | 390 x 844 |
| `journey-owner-phone.spec.ts` | The owner at the market confirms, delivers and marks paid on a phone | 390 x 900 |

### Decisions

- **Tier: real stack** (`web/e2e-real`). The pictures Jason looks at must be what the
  production build renders from the real API and PostgreSQL: real totals, dates, 404 pages and
  error wording. The fake API would need new routes for several of the unwalked actions, and
  would then show screens no real server produced. Cost: about 35 more screenshots and a few
  minutes on a job with a 25 minute limit; the builder records the measured time in the PR.
  `web/e2e/` and `fake-api.mjs` are not touched.
- **How the screens reach Jason.** Locally, `web/journey-screens/` (git-ignored; each journey
  empties its own folder when it takes its first screenshot). In CI, the same folder is
  uploaded as the `journey-screens` artifact on success and on failure, kept 14 days.
- **Determinism.** Fixed viewports, `fullPage: true`, `animations: "disabled"`,
  `caret: "hide"`, fixed fixture names and prices, one worker. Dates and times differ per run
  because the real tier has no injectable clock and must not get one. So: **no pixel
  assertions and no visual-diff baselines** (they would fail every day, and fonts differ
  between the runner and a laptop); date text is asserted by shape, as the existing specs do.
  A toast may or may not be in a picture; nothing asserts on it. As with the existing specs,
  a run that crosses midnight Manila between two steps may fail.
- **Settings change only the business name.** Changing the cut-off or delivery days in the
  journey would make the later dates depend on the hour of the run.

### Non-goals

- No visual regression testing, baselines, video, HAR or trace. No HTML reporter and no
  contact-sheet page: numbered files in a folder are enough, and the attachments appear in any
  reporter someone chooses to run.
- No test endpoint, clock override or flag in the API or web app. No product code change. If
  a journey exposes a defect, stop, keep the failing journey out of the branch and report it:
  the fix is its own work item.
- No new npm package; `package.json` and the lockfile do not change. No new npm script: the
  file filter runs the journeys alone.
- Google sign-in itself stays uncovered, as `web/e2e-real/README.md` says.
- Price tiers have no screen yet; not in a journey.

## 2. Threat model

Assets: nothing in production. The journeys touch a throwaway `county_e2e_*` schema. What is
new is **pictures of screens leaving the machine**: the repository is public, so a workflow
artifact can be downloaded by any signed-in GitHub user. The other risk is in what the tests
prove.

Actors: owner (`journey-*` subjects, signed by the local issuer); reseller holding a link;
anonymous caller; owner of another tenant; and, new here, **anyone who downloads the artifact**.

Entry points: the dashboard pages, `/order/{token}` and its sub-routes, the owner API used for
set-up, the screenshot folder, the workflow artifact.

| # | Abuse case | Control | Test |
|---|---|---|---|
| A1 | An order link (a credential) is readable in a published screenshot, in the link dialog or the quote share dialog | The helper masks every element whose text matches the order-link pattern, on every screenshot, with no opt-in. The links are also dead when the run ends (schema on a runner that is destroyed), but pictures get forwarded, so they are masked anyway | U2 (pattern), J1.3 and J1.8 (the mask has a target on those two screens) |
| A2 | A session cookie, ID token or `Authorization` header lands in the artifact | The artifact path is `web/journey-screens` only, which holds PNG files only. Tracing stays off (`--trace off`); no video, HAR or HTML report is produced. Tokens are never rendered on a page | U1 (the helper can only name a `.png` inside the journey folder); review of the workflow diff |
| A3 | A real person's mobile number or name is published | Fixtures only: the names and the numbers already in this public repository's specs (`0917 123 4567`, `0917 000 1111`). No new number is introduced | review |
| A4 | A step title with `../` or a slash writes a file outside the screenshot folder | File names are built only from digits, `a-z` and `-`; an empty result is refused | U1 |
| A5 | A journey's shared tenant weakens isolation, or its set-up shortcut hides a hole: another owner reaches the journey tenant's order or quote by id | Each journey has its own subject and tenant; the tenant still comes only from the verified token | J1.10 |
| A6 | An anonymous caller reaches the dashboard or the API after sign-out | Sign-out clears the session; the API denies by default | J1.10 |
| A7 | A reseller holding a link opens another reseller's order by id | The order is looked up under the token's reseller | J2.8 |
| A8 | A blocked reseller still sees the price list | Blocked, unknown and expired tokens answer the same 404 | J2.9 |
| A9 | The workflow gains permissions or an unpinned action | `permissions: contents: read` unchanged; the upload reuses the `actions/upload-artifact` commit SHA already pinned in `web.yml` | review |
| A10 | A secret enters the repository | Only the existing test-only values in `e2e-real/env.ts` | review |

For A5, A7 and A8 the expected answer is `404` (CLAUDE.md, tenant isolation). If the real
stack answers anything else, that is a defect: stop and report.

## 3. Design

No `api/` change: no class split, no migration (next free Flyway version untouched), no lock
target, no OpenAPI change. `web/app` and `web/lib` are unchanged.

New files, all in `web/e2e-real/`:

- `journey-names.ts`: pure, no Playwright import.
  - `shotFile(index: number, title: string): string` gives `"03-add-three-products.png"`:
    two-digit index, lower case, every run of other characters becomes one `-`, leading and
    trailing `-` removed, slug cut to 60 characters; throws if the slug is empty or the index
    is below 1.
  - `ORDER_LINK: RegExp` matches the text of an order link or quote link
    (`/order/` followed by the 22-character token).
- `journey-names.test.ts`: Vitest. `vitest.config.ts` gains `"e2e-real/**/*.test.ts"` in
  `include`. It lives here and not in `web/lib` because it is test tooling, not app logic; the
  Playwright configs match only `*.spec.ts` in this folder, so neither tier picks it up.
- `journey.ts`: the Playwright glue. `createJourney(name)` returns:
  - `step(title, page, body)`: runs `body` inside `test.step(title, ...)`, then takes the
    screenshot of `page` with the options in section 1 and `mask: [page.getByText(ORDER_LINK)]`,
    writes it to `journey-screens/<name>/<shotFile(n, title)>`, and attaches it with
    `test.info().attach(title, { path, contentType: "image/png" })`. The first screenshot of a
    run empties `journey-screens/<name>/` first.
  - `expectScreens()`: asserts the folder holds exactly the files this run wrote, numbered
    without a gap.
  - `orderLinkText(page)`: the locator the mask uses, exported so J1.3 and J1.8 can assert it
    is visible.
- `journey-owner.spec.ts`, `journey-reseller.spec.ts`, `journey-owner-phone.spec.ts`: serial
  tests as chapters, as the existing specs are; module variables carry the link and ids
  between chapters. Each uses `signedIn`, `resellerPage`, `ownerApi`, `createBusiness`,
  `addProduct`, `addResellerDialog`, `readLink` from `support.ts` unchanged.

Changed files: `web/.gitignore` (`/journey-screens/`), `web/vitest.config.ts`,
`web/e2e-real/README.md`, `.github/workflows/web.yml`, `docs/agent-playbook.md`.
`support.ts` changes only in the refactor commit, if the three journeys repeat set-up.

Workflow step, after the real-stack run and before the existing failure upload:

```yaml
      - name: Upload the journey screenshots
        uses: actions/upload-artifact@ea165f8d65b6e75b540449e92b4886f43607fa02 # v4
        if: ${{ !cancelled() }}
        with:
          name: journey-screens
          path: web/journey-screens
          if-no-files-found: warn
          retention-days: 14
```

How to run:

```bash
pg_ctlcluster 16 main start                        # cloud sessions
(cd api && ./gradlew quarkusBuild -x test)
cd web && npm run e2e:real -- --trace off          # everything
cd web && npm run e2e:real -- --trace off journey  # the journeys alone
# screens: web/journey-screens/<journey>/NN-step.png
```

Database settings are the `E2E_DB_*` variables in `web/e2e-real/README.md`.

## 4. Test list

### Unit (Vitest, `web/e2e-real/journey-names.test.ts`)

Each fails first because the function is a stub that throws `not implemented` (U2: the pattern
is a stub that matches nothing).

| # | Behaviour |
|---|---|
| U1 | `shotFile` numbers and slugs a title: `(3, "Add three products")` gives `03-add-three-products.png`; `(12, "Was order #1 paid? Yes")` gives `12-was-order-1-paid-yes.png`; `(1, "../../etc/passwd")` gives `01-etc-passwd.png` with no `/`, `\` or `..`; a 200-character title gives a slug of 60; `(1, "???")` and `(0, "x")` throw (A2, A4) |
| U2 | `ORDER_LINK` matches `http://127.0.0.1:3200/order/<22 chars>` and the same with `/quotes/7`; it does not match `Order #1`, `/orders/12` or `/order/short` (A1) |

### Journeys (Playwright, real stack)

One row is one chapter (a serial `test`); the steps in it are `test.step`s, each with a
screenshot. All are written against behaviour that exists, so they are expected to **pass on
first run**; section 5 says how each is shown able to fail. Exact labels come from the page
source, not from this table.

**J1 `journey-owner.spec.ts`**, subject `journey-owner`, business "Nena's Longganisa".

| # | Chapter | Steps and what each asserts |
|---|---|---|
| J1.1 | Signs in and sets up | Signed out, `/orders` lands on the sign-in screen. Signed in, `/` lands on set-up; create the business; Orders shows "No orders yet" |
| J1.2 | Builds the price list | Products empty state; add Longganisa Hamonado (pack, 120), Longganisa Recado (pack, 110), Tocino (kg, 320), Chicharon (pack, 85); edit Tocino's price in the row to 340 and see ₱340.00; rename Longganisa Recado to Longganisa Recado Spicy in the row; switch Chicharon off and see Inactive |
| J1.3 | Invites a reseller | Resellers empty state; add Aling Rosa; the link dialog shows a link (`orderLinkText` visible, A1) and it is read; the row shows Invited and a link expiry |
| J1.4 | Renames the business | Settings: change the name to "Nena's Longganisa House", Save, see "Saved"; the app bar shows the new name; the delivery preview line is shown |
| J1.5 | The reseller orders twice | On a 390 x 844 page the link shows the new business name and three products, no Chicharon; order #1 is 10 Hamonado and 2 Tocino (₱1,880.00); order #2 is 5 Recado Spicy |
| J1.6 | Checks what to make | Orders nav reads "Orders, 2 to confirm"; the Placed chip is pressed and the URL has `status=placed`; Production run shows "Nothing to make" and "2 orders are not yet confirmed and are not included."; the notice leads to the placed orders; confirm #1; Production run lists Hamonado 10 and Tocino 2, "1 order is not yet confirmed" and "1 confirmed order · ₱1,880.00" |
| J1.7 | Cancels one, delivers one | Cancel #2: the dialog, Keep leaves it Placed; again, Cancel order, it reads Cancelled; Production run has no "not yet confirmed" notice; Deliver #1 answered Yes reads Paid; the order page shows Order #1 with the reseller, the note-free lines and the total |
| J1.8 | Offers quotes | Quotes empty state; draft Q1 for Aling Rosa (1 Tocino at the new price, ₱340.00) and send it; the share dialog shows a link (`orderLinkText` visible, A1); draft Q2 and cancel it through the Cancel quote dialog; on the list, the Sent chip shows only Q1 and the Cancelled chip only Q2 |
| J1.9 | Files a delivery report | Delivery reports shows "No open reports"; on order #1, report 9 of 10 Hamonado received; the list shows #1, Aling Rosa and ₱120.00 short |
| J1.10 | Signs out; nobody else gets in | Sign out lands on the sign-in screen and `/orders` goes back to it; the API without a token answers 401 for `/orders` (A6); another owner with their own business (`journey-other-owner`, made through the API) gets 404 for order #1 by id, for its confirm, and for quote Q1 by id, and the journey owner still gets 200 (A5); `expectScreens()` |

**J2 `journey-reseller.spec.ts`**, subject `journey-reseller-owner`. The owner's side
(business, two products, two resellers, confirm, deliver, quote, approve, block) is done
through `ownerApi`: this journey's screens are the reseller's. Every page has JavaScript off.

| # | Chapter | Steps and what each asserts |
|---|---|---|
| J2.1 | Opens the link | The price list: business name, "Ordering as Aling Rosa", a delivery date, no recent orders, no cookies set |
| J2.2 | Sends an empty order | The validation re-render says "Add at least one product." |
| J2.3 | Places an order | Order #1 placed with its total; back on the price list it is under "Your recent orders" |
| J2.4 | Changes her mind | Order #2 placed; the cancel question; Order #2 cancelled |
| J2.5 | Is too late to cancel | Order #3 placed; the owner confirms it; her cancel, from the page she still has open, answers "Order #3 is confirmed. Contact your supplier to change it." |
| J2.6 | Accepts a quote | "Quotes for you" lists Q1; the quote page; accept places order #4; the price list no longer offers the quote |
| J2.7 | Reports a short delivery | The owner delivers #1; she reports 8 of 10 received; the report reads Open and "Waiting for your supplier"; the owner approves; her page reads Approved |
| J2.8 | Cannot see another reseller's order | With the second reseller's link, order #1's page answers 404 (A7) |
| J2.9 | Is blocked | The owner blocks her; the link answers 404 with "This link is no longer active." and no business name (A8); `expectScreens()` |

**J3 `journey-owner-phone.spec.ts`**, subject `journey-phone-owner`, `signedIn(browser, sub, 390)`.
Set-up through `ownerApi`, and one order placed through the order page without screenshots.

| # | Chapter | Steps and what each asserts |
|---|---|---|
| J3.1 | Sees the order as a card | Orders at 390 px: no table is visible, the card reads "#1 · Aling Rosa" with its total and Placed |
| J3.2 | Confirms, delivers, marks paid | Confirm from the card; Production run lists the product; Deliver answered No reads Unpaid; Mark paid reads Paid |
| J3.3 | Looks through the rest | Resellers, Products and Settings each render as cards or a form within 390 px (the page does not scroll sideways: `scrollWidth <= clientWidth`); `expectScreens()` |

Not applicable, and why: an `IsolationApiTest` case per endpoint and a rejection test per
validated field apply to new endpoints and fields; this item adds none. The isolation and
denial behaviour the journeys rely on is tested in J1.10, J2.8 and J2.9.

## 5. Commit sequence

The helper is the only new logic, so it goes red, green, refactor. The journeys test behaviour
that is already built, so a `test:` commit that passes has no `feat:` after it. For each
journey commit the builder must:

- say in the commit body that the tests pass on first run and why (existing behaviour);
- **show each chapter can fail**: run it once with one expectation of that chapter made wrong
  (not committed), and put the chapter number and the first line of the failure in the body;
- never soften an assertion to get green. A real failure is a defect to report (section 1).

1. `docs: plan user journey end-to-end tests` (this file, alone).
2. `test: screenshot file names and the order-link pattern` (U1, U2; stubs in
   `journey-names.ts`; the Vitest include line). Body: the failing test names and failures.
3. `feat: screenshot file names and the order-link pattern`. Tests unchanged.
4. `refactor:` only if the green step left something to clean; otherwise commit 3 says so.
5. `test: the owner's journey from sign-in to a paid order` (`journey.ts`,
   `journey-owner.spec.ts`, the `.gitignore` line; J1.1 to J1.10).
6. `test: the reseller's journey from the link to an answered report` (J2.1 to J2.9).
7. `test: the owner's journey on a phone` (J3.1 to J3.3).
8. `refactor: shared journey set-up` moves set-up repeated in three journeys into
   `support.ts`. Skip, and say so in commit 7, if nothing repeats three times.
9. `ci: upload the journey screenshots` (`web.yml`, the step in section 3 and nothing else).
10. `docs:` `web/e2e-real/README.md` (the journeys, the folder, the artifact, masking, why
    there are no baselines) and playbook row `E2`.

Checks before the last commit: `cd web && npm ci && npm run lint && npm test && npm run build`,
`npm run e2e -- --trace off`, then the real-stack commands in section 3. The builder opens
three or four of the PNG files and confirms the link in `03-*` of the owner journey is covered.

## 6. Open questions

None that stop the build. Three defaults Jason can overturn at review, each a one-line change:
the artifact is kept 14 days; order links are masked in the pictures; fixture mobile numbers
are shown.
