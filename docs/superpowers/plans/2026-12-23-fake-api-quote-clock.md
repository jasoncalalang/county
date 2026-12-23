# Plan: the fake API reads a quote's expiry day from the pinned clock

Date: 2026-12-23. Work item: `E2E1`. Found by the H3 build on 2026-12-23: the
fake-API end to end tier (`npm run e2e`) has been red on `main` since
2026-12-21, and `.github/workflows/web.yml` runs that tier on every pull
request that touches `web/` or `api/`. No ADR governs it. Stacked on
`h3-rollback-starts` and published with it, because that pull request cannot
be green without it.

## 1. Scope and non-goals

Confirmed defect, on `main` at `c7a5e1d`: `web/e2e/fake-api.mjs` has a clock a
test can pin (`clockNow()`, set by `POST /__now`, cleared by the next reset),
and the delivery date and the ordering hours read it. `manilaToday()` (line
189) does not: it reads `Date.now()`. Two rules use it: a new quote's
`expiresOn` must be today or later (line 807), and a sent quote past its last
day reads as expired (`quoteStatus`, line 191).

So a test that pins the clock still has its quotes judged by the real date.
`e2e/demo.spec.ts` "the other readers see past the first page: New quote,
Order detail, Quote detail and Price tiers" pins 2 December 2026 and creates a
quote that expires on `2026-12-20`. From 21 December 2026 in Manila the fake
answers 422, the test reads `quote.id` as undefined, opens `/quotes/undefined`
and fails on "Quote not found". 49 pass, 1 fails, 20 do not run.

This also breaks the repository rule that code reading time takes a clock.

In scope: `manilaToday()` reads `clockNow()`; a test that fails for that
reason on any calendar day; the playbook row. Also in this branch, as a
separate `docs:` commit: the three small corrections the final review of H3
listed as worth fixing (section 5).

Non-goals:

- No change under `api/`, no migration, no OpenAPI change, no change to any
  page, route or `web/lib` module. The real API already takes a
  `java.time.Clock`.
- The stale literal `2026-12-20` in the existing test stays. With the fix it
  is judged against the pinned 2 December and is valid again; changing it
  would hide the defect, not fix it.
- `linkExpiry` and `liveReseller` (lines 18 to 20) also read `Date.now()`.
  They are left alone: both sides of that comparison read the same real clock,
  so it cannot go stale, and no test pins a clock to move a link's expiry.
- So do `now()` (line 15: every `createdAt`, `placedAt`, `sentAt` and
  `invitedAt`), `invitationExpiry` (line 47) and the `/__expire` hook. The
  fake therefore still reads two clocks after this fix: the pinned one for
  the delivery date, the ordering hours and a quote's last day, and the real
  one for timestamps and for link and invitation expiry. A later test that
  pins the clock and asserts one of those against it would need them moved
  to `clockNow()` first. Not done here: no test does (YAGNI).
- The real-stack tier (`e2e-real/`) does not use the fake and is not touched.

## 2. Threat model

- **Assets:** none in production. `fake-api.mjs` is a test stand-in that is
  started only by `web/playwright.config.ts`; it is not in either image.
- **Actors and entry points:** no owner, reseller, anonymous caller or other
  tenant reaches this code. The only caller is the test run.
- **Abuse cases:** none. No endpoint, credential, validation rule of the real
  API, tenant boundary, lock or log line changes, so there is no isolation,
  authorisation or rejection test to add.
- **What can go wrong instead:** the fake drifting from the real API's rule.
  The real rule is unchanged ("today or a later day" in Manila, expired after
  the last day); only the clock the fake reads changes. T1 and T2 pin both
  edges.

## 3. Tests, in order

Both are new tests in `web/e2e/demo.spec.ts`, beside the other tests that pin
the clock. They use the `request` fixture only (no page), `freshBusiness` with
one product and one reseller, and the owner headers.

- **T1, red: a new quote's last day is judged by the pinned clock.** Pin
  `2099-06-14T16:00:00Z` (00:00 on 15 June 2099 in Manila). A quote with
  `expiresOn` `2099-06-14` is refused with 422 and the field message "Choose
  today or a later day"; one with `2099-06-15` is created (201) and, once
  sent, reads `sent` (corrected after the build: a new quote is a draft, in
  the fake and in the API, so the test sends it first). Red on the base by
  assertion: the first create answers 201.
- **T2, red: a sent quote expires by the pinned clock.** Pin as in T1, create
  a quote with `expiresOn` `2099-06-15`, then pin `2099-06-15T16:00:00Z`
  (00:00 on 16 June in Manila): `GET /quotes/{id}` reads `expired`, and
  accepting it through the reseller's link is refused with 409 "Quote is now
  expired" if the fake's accept route is reachable with the helpers the file
  already has; otherwise assert the status only and say so in the commit body.
  Red on the base by assertion: the status is still `sent`.
- **Existing, unchanged:** "the other readers see past the first page" is red
  on the base on any day after 20 December 2026 and green after the fix. It is
  not edited.

The far-future year keeps both tests independent of the day they run on.

## 4. Commit sequence

1. `docs: plan fake api quote clock` (this file).
2. `test: the fake API judges a quote's last day by the pinned clock`: T1 and
   T2 only. Body: the two failing test names and their assertion failures,
   and that the existing test is red for the same cause.
3. `fix: the fake API judges a quote's last day by the pinned clock`:
   `manilaToday()` reads `clockNow()`. No test changes. If there is nothing to
   clean up, the body says so and there is no `refactor:` commit.
4. `docs: the fake API's quote clock in the playbook`: a new row `E2E1` at the
   end of the work queue table in `docs/agent-playbook.md`, after `LOG1`:
   priority "P0; priority proposed, not set by Jason", status "done once
   branch `e2e1-fake-api-quote-clock` is merged", with this plan's path, what
   was wrong, the fix and the two tests.
5. `docs: an edited migration stops the next start, and a start is not proof`:
   section 5.
6. Added after the review (CLEAN, four minor findings): `docs: the review's
   four small corrections to E2E1`.
7. Added after the final review (READY, four small findings): `docs: nothing
   enforces ADR 0009 rule 2 at start, and the fake still reads two clocks`.

Checks, in the worktree's `web/`: `npm ci`, `npm run lint`, `npm test`,
`npm run build`, and `npm run e2e -- --trace off` (72 tests, all
passing). One font is enough: no layout changes. No Gradle run and no
real-stack run: nothing under `api/` or `e2e-real/` changes, and CI runs both.

## 5. H3 final review, worth fixing

From the final review of `h3-rollback-starts` at `6bc4024` (verdict READY).
Docs only, one commit:

1. `deploy/README.md`, Roll back row, last sentence, and the H3 plan's row R7
   and section 3: "deleting or editing one makes the next release that adds a
   migration refuse to start" is true for a deleted file only. Reword: an
   edited one stops the next start (checksum mismatch); a deleted one stops
   the first later release that adds a migration.
2. `deploy/README.md`, Roll back row: add that a start is not proof the
   previous release works: a constraint, or a NOT NULL column without a
   default, added by the newer release is not checked at start and fails the
   previous release's writes. The H3 plan's threat model gains one row for
   it, whose control is ADR 0009 rule 2 and the rollback row of each later
   plan.
3. The H3 plan, line 10: "the three corrections" is now five.

## 6. Decisions and open questions

Decided by Claude under Jason's delegation of 2026-12-03, not by Jason:

- D1: fix the clock, not the date. Moving the literal to a later day would go
  stale again and leaves a quote's last day on the real clock while the test
  pins the other.
- D2: ship it in the H3 pull request. `web.yml` runs on that pull request, so
  it would be red for a cause outside it, and only one branch can be pushed.

Open for Jason: none.
