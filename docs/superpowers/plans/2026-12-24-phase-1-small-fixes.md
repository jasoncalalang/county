# Plan: small fixes left from the delivery calendar and the exports

Date: 2026-12-24. Work item: `SF1`. Source: the final reviews of PI7 (delivery
calendar) and PI8 A (exports), which disclosed four small gaps and left them
open. No ADR governs any of them and none is contradicted. Stacked on PI8 B
(CSV import); PI9 (units) is stacked on this.

**One pull request**, branch `sf1-phase-1-small-fixes`, cut from
`pi8-exports-and-import-b`. Every section and every test row below belongs to
it.

Refreshed on 2026-12-24 against that base, after PI8 B was built; what the
refresh changed is in section 8. No decision changed.

## 1. Scope and non-goals

In scope, quoted from the item ("Nothing else belongs in this item"):

1. "A day without delivery is shown without its year: the Settings row
   (`delivery-calendar-form.tsx`) and the audit log's `blackout_date` field
   (`web/lib/dashboard/audit.ts`) use `formatShortDate`, so 25 December 2026
   and 2027 differ only by weekday. Show the year (`formatLongDate`)."
2. "A downloaded file may not save on Safari: `download-button.tsx` revokes
   the object URL on a zero-delay timer right after the click. Move the save
   step to `web/lib` with its timer, URL and click functions passed in, pin
   that the URL is still live after the click and is revoked only after a
   fixed delay (FileSaver.js waits 40 seconds for this reason), then fix the
   delay."
3. "`api/README.md` says a 401 to a caller with no token on a file is
   `text/csv` "Not Authenticated"; the built API answers an empty 401 with
   `WWW-Authenticate: Bearer`. Correct the sentence."
4. "The fake API of the browser tests answers 404 where the real API answers
   422 for removing a day without delivery whose date is not a date. Make the
   fake answer as the real one does."

Non-goals:

- No change under `api/src`, no migration, no OpenAPI change, no new
  dependency, no new page, route, endpoint or setting.
- Every other use of `formatShortDate` stays: the Settings line "An order
  placed now would be delivered on Sun, 14 Jun.", the reseller's page, the
  lists. Only the two places the item names change.
- No WebKit run is added to the test tiers (it cannot be installed here; see
  "Open for Jason").
- No API test for the 401's header and no fix for the header gap the PI8 A
  final review observed beside it (D3, "Open for Jason").
- The fake's other differences from the real API are not hunted.

## 2. Threat model

- **Assets:** a downloaded file (resellers' names and mobile numbers; the
  import templates of PI8 B, which hold an example row and nothing personal)
  while it sits in the owner's tab as a blob; the dates of days without delivery
  (not personal data). Nothing stored changes.
- **Actors:** owner; staff member; removed staff member; reseller holding a
  link; anonymous caller; owner or staff of another tenant.
- **Entry points:** none new. No endpoint, credential check, validation rule,
  tenant boundary, lock or log line of the real API changes, so there is no
  new isolation, authorisation or field-rejection test: the exports, the
  imports and the calendar keep theirs (PI7, PI8 A, PI8 B). No mutation is
  added, so nothing new is written to the audit log (PI6) and `AuditTable`
  and `AuditCoverageTest` are untouched. `fake-api.mjs` is in no image.

| # | Abuse case or failure | Control | Test |
|---|---|---|---|
| A1 | The blob URL outlives its use, so the file stays reachable | A `blob:` URL is readable only by the same origin in the same browser profile, carries no token, and dies with the document. It is revoked once, 40 s after the click, not never | S2, S3 |
| A2 | The URL is revoked before the browser has read it and nothing is saved (Safari) | Revoke only from the timer, 40 s later | S2, S3 |
| A3 | The owner removes or reads the wrong year's day because two years look alike | The year is shown on the Settings row and in the audit log | W1, E1, R1 |
| A4 | The fake hides a web defect by answering 404 where production answers 422 | The fake refuses a non-date on `date` with the API's message, before it looks the day up | F1 |
| A5 | The README leads an integrator to parse a 401 body that does not exist | The sentence states what the built API sends | review of the sentence against the probe in D3 |

A staff member, a removed staff member, a reseller, an anonymous caller and
another tenant gain nothing: the role gate (`@Requires(Access.OWNER)`, the
fake's `OWNER_ONLY`) runs before the code F1 changes, and items 1 to 3 run
after the owner's own data has reached the owner's browser.

## 3. Design

No class under `api/` changes. `OwnerResource` and `Owners` are not touched;
nothing oversized grows (`download-button.tsx` shrinks).

**Item 1.** `web/lib/dashboard/audit.ts`: `FIELDS.blackout_date.value` becomes
`formatLongDate`. `delivery-calendar-form.tsx`: the row's `<strong>` uses
`formatLongDate`. Imports follow. Nothing else.

**Item 2.** New `web/lib/dashboard/save-file.ts` (no React, no `document`):

```ts
export const REVOKE_AFTER_MS = 40_000;
export interface SaveTools {
  createUrl(blob: Blob): string;
  revokeUrl(url: string): void;
  click(url: string, filename: string): void;   // the temporary download anchor
  later(run: () => void, ms: number): void;     // the timer
}
export function saveFile(tools: SaveTools, blob: Blob, filename: string): void;
```

`saveFile` creates the URL, clicks, then asks `later` to revoke that URL.
`download-button.tsx` keeps only the wiring (its private `save` function
goes): `URL.createObjectURL`, `URL.revokeObjectURL`, the anchor (append,
click, remove) and `window.setTimeout`, passed as `SaveTools`.
`DownloadButton`'s props and the `Fetched` type do not change, so its two
callers, `reports/page.tsx` and PI8 B's `import-section.tsx` ("Download a
template"), are not edited and both get the fix. It is a test seam at a real
boundary (the browser), with no second implementation. Vitest runs in node, so
the tests pass fakes and need no DOM.

**Item 3.** `api/README.md`, reports paragraph (the sentence "A 401 to a
caller with no token is not: …", now just above PI8 B's Imports paragraph,
which is not edited): replace "and on a file it is `text/csv` "Not
Authenticated"" so the sentence reads: a 401 to a caller with
no token, or with one that does not verify, comes from the authentication
layer before the reports' code runs, and is an empty answer with
`WWW-Authenticate: Bearer` and no `Content-Type`, on a file as on any other
operation.

**Item 4.** `web/e2e/fake-api.mjs`, the `DELETE` branch of
`/settings/delivery-calendar/blackouts/{date}`: first
`if (!isDate(date)) return field(res, "date", "Enter a date such as 2026-11-05")`,
then the existing 404. `isDate` and `field` are the fake's own helpers; the
`PUT` branch of the same route already words `date` this way. This is
`Orders.date` in `DeliveryCalendars.removeBlackout`, which parses before it
looks up. The staff 403 comes from `OWNER_ONLY`, which already lists this
`DELETE` and runs before the route.

**Migrations:** none. The base's last is `V17__import_batches.sql`; `V18`
stays free. **Locks:**
none. **OpenAPI:** no change; `updateOpenApi` is not run.

**Pinned tables and counts:** `AccessTable`, `AuditTable`,
`AuditCoverageTest`, `StaffAccessApiTest`, `OwnerAuthApiTest`,
`ResourceStructureTest`, `PackageDependencyTest`, the contract walk and
`PAGE_LINE_LIMIT` (340) in `structure.test.ts` do not change. The
web unit count rises by the tests of S1 to S3 and W1's added case; the
fake-API e2e count rises by one (F1); the real-stack count is unchanged.

**Hooks into earlier items.** PI7: the two formatters' callers, the fake's
blackout route, tests W10 and E1. PI8 A: `download-button.tsx`, the README
paragraph. PI8 B (import), checked in the refresh: it did not touch
`audit.ts`, `download-button.tsx` or the 401 sentence; it added a second
caller of `DownloadButton` (the template button of `import-section.tsx`),
which item 2 fixes with no edit to the import. PI6 (audit log): no hook, since
no mutation is added.

**Version skew and rollback.** Web only, nothing stored, no API change: a new
web works with an older API and an older web with a newer API exactly as
before. Rolling back restores the short dates and the immediate revoke.

**Not verified here:** that Safari saves the file. Only Chromium runs in any
tier. S2 and S3 pin the mechanism, not the browser.

**Docs:** `api/README.md` (item 3); the `web/README.md` row that lists
`_components/download-button.tsx` gains `lib/dashboard/save-file.ts`, and its
words "and revokes the URL" say 40 seconds after the click; the header
comment of `download-button.tsx` says the same (in the fix commit of cycle 5);
`docs/superpowers/plans/2026-12-23-delivery-calendar.md` rows W10 and E1
("through `formatLongDate`", the year in E1's dates), each with the note
"changed by SF1, 2026-12-24: two years' days differed only by weekday";
`docs/superpowers/plans/2026-12-23-exports-and-import.md` line on
`download-button.tsx` names `save-file.ts` and the 40 s delay;
`docs/agent-playbook.md` gains the row `SF1` (section 7).

## 4. Test list

In build order. No endpoint or validated field of the real API is added or
changed, so the isolation and rejection rows are those of PI7 and PI8 A,
unchanged and still run.

| # | Behaviour | Test class | Fails first because |
|---|---|---|---|
| W1 | `auditChangeLines`: `blackout_date` reads "Day without delivery: none → Tue, 17 Nov 2026" and "Fri, 25 Dec 2026 → none"; `2026-12-25` and `2027-12-25` read "Fri, 25 Dec 2026" and "Sat, 25 Dec 2027" (existing expectations edited, one case added) | `web/lib/dashboard/audit.test.ts` | assertion: the lines have no year |
| E1 | Fake API, the PI7 Settings test ("delivery calendar: the owner saves a Saturday cut-off and days without delivery, …"): the two `listitem` rows are found by "Sun, 14 Jun 2099" and "Sat, 20 Jun 2099"; the `deliveredOn` lines stay "Sun, 14 Jun" | `web/e2e/demo.spec.ts` | assertion: no list item holds the year |
| R1 | Real stack: the Settings row is found by `formatLongDate(first)`; the audit line of "Added a day without delivery" matches `→ \w{3}, \d{1,2} \w{3} \d{4}`. The two "Delivery on …" lines of the reseller's page keep `formatShortDate` | `web/e2e-real/delivery-calendar.spec.ts` | assertion, on the real-stack run: no year |
| F1 | Fake API, request only, owner: `DELETE …/blackouts/not-a-date` and `…/2099-02-30` are 422 with `errors.date` "Enter a date such as 2026-11-05"; a real date that is not listed is still 404; as staff the non-date is 403 | `web/e2e/demo.spec.ts` | assertion: 404, not 422 |
| S1 | `saveFile` makes one URL from the blob and clicks once with that URL and the file name, in that order | `web/lib/dashboard/save-file.test.ts` | guard: passes when written (after the move). Mutation: click before `createUrl` |
| S2 | When `click` returns and before the timer runs, `revokeUrl` has not been called | same | guard: passes when written. Mutation: call `revokeUrl` straight after `click` |
| S3 | The timer is asked once for `REVOKE_AFTER_MS`, which is 40 000; running it revokes that URL, once | same | assertion: the delay asked for is 0 |
| X1 | Existing, unchanged: PI8 A's Reports test ("reports: each button saves its file …") saves four files and PI8 B's Import test ("import: resellers come in from their own link, and each kind's template is a file the page accepts") saves two templates in Chromium (`page.waitForEvent("download")`); the phone test "Settings with seven cut-offs and a day with a note of 80 characters fits 390 px" still fits with the longer date, in both fonts. No phone test covers the longer date in the audit log: the fake API records no entry for a day without delivery. The risk is low, since the audit table scrolls in its own box on a phone (`tableScroll`) and a "Cut-off by day" line with two days is already longer; W1 and R1 pin the text | `web/e2e/demo.spec.ts` | not new: must stay green through every commit |

## 5. Commit sequence

1. `docs: plan phase 1 small fixes` (this file, alone).
2. `test: a day without delivery is shown with its year` (W1, E1, R1) →
   `feat: a day without delivery is shown with its year` (`audit.ts`, the
   form). Body of the green commit: nothing to clean up, if so.
3. `test: the fake API refuses removing a day whose date is not a date` (F1) →
   `fix: the fake API refuses removing a day whose date is not a date`.
4. `refactor: the save step of a download moves to web/lib with its tools
   passed in`: `save-file.ts` with the delay still 0, the button wires it.
   No test changes; X1 is the proof that behaviour is the same.
5. `test: a saved file's URL is revoked 40 seconds after the click` (S1 to
   S3; the body names S3's failure and says S1 and S2 pass when written, with
   their mutations) → `fix: a saved file's URL is revoked 40 seconds after
   the click` (`REVOKE_AFTER_MS`).
6. `docs: a 401 without a token is an empty answer with WWW-Authenticate`
   (item 3) and, in the same commit, the other docs of section 3.

Checks at the end, in `web/`: `npm ci`, `npm run lint`, `npm test`,
`npm run build`, `npm run e2e -- --trace off` in both fonts (item 1 widens two
lines of text), and the real-stack tier once for R1 on a jar built from this
branch. No Gradle suite beyond that build: nothing under `api/src` changes.
Commands and the one-at-a-time rule are in the session's `ENV.md`.

## 6. Decisions

Decided by Claude under Jason's delegation of 2026-12-03, not by Jason; each
can be overturned:

- D1: 40 000 ms, a named constant, not configurable. It is the delay the item
  names (FileSaver.js); a setting would be unused configuration.
- D2: the move is a `refactor:` commit before the test, as the item orders
  it ("move, pin, then fix"), so the red commit fails on an assertion about
  the delay and not on a missing module.
- D3: item 3 is a docs change with no new API test. The source is the PI8 A
  final review's probe of the built jar (no token, with or without
  `Accept: text/csv`, and a garbage bearer token: 401, `WWW-Authenticate:
  Bearer`, content-length 0, no `Content-Type`). The answer is the
  framework's, so no local mutation could show a guard test failing, and the
  item asks for the sentence only.
- D4: the fake's 422 uses the field `date` and the message of the API's
  `Orders.date`, and is checked before the 404, as the API does.
- D5: R1 edits the real-stack test although its `hasText` filter would still
  match the longer text, so that tier pins the year too.
- D6: one pull request; four fixes of a few lines each do not merit a split.
- D7 (refresh): the header gap of the invalid-token 401 (below, 2) is not
  fixed here. The item says "Nothing else belongs in this item", and the fix
  would change `api/src` and need its own tests.
- D8 (refresh): the Settings line "An order placed now would be delivered on
  …" and the reseller's page stay short. Both name the next delivery day,
  which is never a year away, and the item names two places only.

### Open for Jason

Nothing here blocks the build; the builder does not stop at these.

1. Download a report and an import template on Safari, ideally on an iPhone,
   after this is merged: no tier here runs WebKit, so the fix is pinned by
   mechanism only.
2. Seen by the PI8 A final review and left out by D7: a 401 for an invalid
   bearer token carries neither `Cache-Control: no-store` nor
   `Referrer-Policy` (the no-token 401 carries both; both bodies are empty).
   Whether a later item adds them is Jason's to queue.
   `api/README.md` names the exception until then.
3. D8 can be overturned: say so if the year should show in those two places
   too.

## 7. Playbook row

`SF1`, after PI8 in the work queue of `docs/agent-playbook.md`: "Small fixes
left from the delivery calendar and the exports", priority "P2; priority
proposed, not set by Jason", status "built on branch `sf1-phase-1-small-fixes` and under review, not
merged", with this plan's path and the four fixes in one line each. It goes
in the status board (section 3 of the playbook) under the `PI8` row. The
playbook has no `SF1` entry yet, so the four quotations of section 1 are the
item's text.

## 8. What the refresh of 2026-12-24 changed

Checked against `pi8-exports-and-import-b` (PI8 A and B built). Every
decision stands; none was made impossible.

- Branch name: `sf1-phase-1-small-fixes`, not `sf1-small-fixes`.
- `DownloadButton` now has a second caller, the template button of the Import
  screen: named in the threat model's assets, in item 2's design, in X1 and
  in the Safari check. No edit to the import.
- Migrations: the base ends at V17, so V18 is the next free version; this
  item still uses none.
- PI8 B did not touch `audit.ts`, `download-button.tsx`, the calendar form or
  the 401 sentence of `api/README.md`, so the conditional "rebase onto them"
  wording is gone. `FIELDS.blackout_date`, the form's `<strong>`, the fake's
  `DELETE` branch, the `audit.test.ts` expectations ("Tue, 17 Nov", "Fri, 25
  Dec"), the fake's year 2099 in E1 and the real-stack regex of R1 are all as
  the plan assumed.
- The audit log is in the base, and this item adds no mutation, so it writes
  no audit entry; said in the threat model.
- E1, R1 and X1 name the tests and the lines that change or stay.
- The two open product choices are decided as D7 and D8 under the delegation,
  so the builder has nothing to stop at.
- Docs: the web README's "revokes the URL" wording and the button's header
  comment join the list; the playbook row's status wording follows the PI8
  row's.
