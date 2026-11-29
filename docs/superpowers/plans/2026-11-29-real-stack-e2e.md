# Plan: real-stack Playwright specs for order history, fractional quantities and link expiry

Date: 2026-11-29. Work item: follow-up Jason approved on 2026-11-29. These three features have
browser tests only against `web/e2e/fake-api.mjs`; nothing drives them through the production web
build, the real API and PostgreSQL, as `web/e2e-real/discrepancy.spec.ts` does for short-delivery
reports. Web tests only: no change under `api/`, no change to `web/app` or `web/lib`, no
migration, no contract change.

## 1. Scope and non-goals

In scope: three new spec files in `web/e2e-real/`, each one story on its own owner (its own
subject), following `discrepancy.spec.ts` and `support.ts`:

- `history.spec.ts`: order history.
- `fractions.spec.ts`: fractional quantities.
- `link-expiry.spec.ts`: expiring reseller links.
- Helpers they share go in `support.ts`; `README.md` lists the new specs and what each covers.

The expiry story needs 90 days to pass. The real API has no clock or test endpoint and must not
get one. The spec moves that one reseller's `token_expires_at` into the past directly in the
run's own schema, with the `psql` command-line client through `child_process.execFileSync`:
arguments as an array, the password in the `PGPASSWORD` environment variable of the child only,
the token passed as a `psql` variable (`-v`) and never spliced into the SQL text, connection
values from the same `E2E_DB_*` settings `playwright.real.config.ts` reads (move those to
`env.ts` so both read one place). `psql` is on the GitHub runner image and in the cloud
environment; this avoids a new package. If `psql` is missing the helper fails with a message
that says so. The README states this dependency.

Non-goals:

- No test endpoint, flag or clock override in the API or the web app.
- No new npm dependency; `package.json` and the lockfile do not change.
- No change to the fake-API tier (`web/e2e`).
- No product code change. If a spec exposes a real defect, stop, keep the failing spec out of the
  branch, and report it: the fix is its own work item.

## 2. Threat model

Assets: none in production; the specs touch only a throwaway schema. What can go wrong is in the
test code itself and in what the tests are meant to prove.

| # | Risk | Control | Test |
|---|---|---|---|
| E1 | A secret lands in the repository or a log (database password, a session secret) | Only the existing test-only values in `env.ts`; the password goes to `psql` by environment, never on the command line or in output | review |
| E2 | The SQL helper is built by string concatenation and becomes a copy-paste source of injection | `psql -v token=...` with `:'token'` in fixed SQL; `execFileSync` with an argument array, no shell | review |
| E3 | The helper touches another schema or database (a developer's `county` database) | It sets `search_path` to the run's `SCHEMA` only and updates by token; it refuses to run if `SCHEMA` does not start with `county_e2e_` | R7 |
| E4 | An expired link still opens the order page or accepts an order through the real API | R5 asserts 404 on the page and on a direct POST | R5 |
| E5 | A fractional quantity for a whole-unit product is accepted by the real API when the browser check is bypassed | R3 posts the form directly | R3 |
| E6 | History shows another tenant's or the wrong actor's name | R1 asserts the actor on each line; each spec uses its own owner | R1 |

## 3. Test list

Each line is a Playwright test in the real-stack tier. They are written against behaviour that
already exists, so they are expected to pass when written; the `test:` commit bodies say so.
To show each test can fail, the builder runs it once with one expectation deliberately wrong
(not committed) and records the failure text in the commit body.

| # | Story | File |
|---|---|---|
| R1 | A reseller places an order from the link; the owner confirms, delivers and marks it paid; the order page shows four history lines oldest first: placed by the reseller's name, then confirmed, delivered and marked paid by the owner's name | `history.spec.ts` |
| R2 | A reseller cancels an order from the link (JavaScript off); the owner's order page shows placed and cancelled, both by the reseller | `history.spec.ts` |
| R3 | A kg product takes 1.5 and 0.333; the order page with JavaScript on shows the running total rounded half up (99.99 x 0.333 = 33.30); with JavaScript off, a direct POST of 1.5 for a pack product answers 422 with the whole-number message | `fractions.spec.ts` |
| R4 | The placed order shows the fractional lines and totals to the reseller, and the owner's order page and the production run show the same quantities (1.5 kg, 0.333 kg) | `fractions.spec.ts` |
| R5 | A new reseller's link shows "Link expires" 90 days from today (Manila date); after the expiry is moved into the past the row shows "Link expired", the Link button is gone, the old link answers 404, and a direct POST of an order to it answers 404 | `link-expiry.spec.ts` |
| R6 | Reissuing gives a different link that expires in 90 days and opens the order page; the old link still answers 404 | `link-expiry.spec.ts` |
| R7 | The expiry helper refuses a schema name that does not start with `county_e2e_` | `link-expiry.spec.ts` (a plain assertion on the helper, no browser) |

The date assertions use the Manila calendar date computed in the test, as the fake-tier test
does; a run that crosses midnight Manila between two steps may fail, which the fake tier already
accepts.

## 4. Commit sequence

1. `docs: plan real-stack specs for history, fractions and link expiry` (this file, alone).
2. `test:` order history on the real stack (R1, R2).
3. `test:` fractional quantities on the real stack (R3, R4).
4. `refactor:` the database settings move to `env.ts` (config and helper read one place).
5. `test:` link expiry on the real stack (R5 to R7), with the helper.
6. `docs:` `web/e2e-real/README.md` and the playbook.

Checks before the last commit: `cd web && npm run lint && npm test && npm run build`,
`npm run e2e -- --trace off`, and the real-stack tier
(`(cd api && ./gradlew quarkusBuild -x test -q)`, then
`E2E_DB_PASSWORD=county npm run e2e:real -- --trace off` in the cloud session).

## 5. Open questions

None.
