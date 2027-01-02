# County continuation playbook — Itemcount-informed work queue

Audience: the next agent (or human) who picks up this repository.
Purpose: turn an analysis of the production Itemcount client into an ordered, testable work queue
that respects this repository's own rules.

---

## 0. How to use this document

1. Read, in this order: [`AGENTS.md`](../AGENTS.md) → [`api/README.md`](../api/README.md) →
   [`docs/superpowers/specs/2026-10-31-county-v1-functional-spec.md`](superpowers/specs/2026-10-31-county-v1-functional-spec.md)
   → this file.
2. The canonical specification is **`jasoncalalang/county-architecture`** (baseline
   `2d00e76319dbf9efd7832a4a36428000987ef39c`). The copies under `docs/superpowers/` may predate
   amendments. If a work item here contradicts an amendment, the amendment wins — stop and report the
   conflict instead of "fixing" the spec.
3. Take **one work item at a time**, top of the board first. Do not bundle items into one PR unless a
   work item says to.
4. Update the status board (§3) in your PR. That table is the shared state between agents.
5. Nothing here is authorization to deploy. `AGENTS.md`: "Do not merge or deploy without explicit
   authorization."

**Where the Itemcount evidence lives.** The analysis is **not part of this repository**. It sits beside the
author's checkout in `../itemcount-rea/` (`REPORT.md`, `analysis/api-surface.md`,
`analysis/graphql/viewer-fields.md`, `analysis/routes.txt`, `analysis/rest-paths.json`). On a fresh clone that
folder will not exist — that is expected, not a setup failure. **Appendix A carries every Itemcount fact the
work items rely on**, so no item is blocked by a missing folder: if you have it, read `REPORT.md` for context;
if you do not, the work items are still complete as written.

Itemcount is evidence of **product shape**, never a specification, and never a mandate to copy code. It was
analysed statically without credentials, so any statement about its *server* behaviour is unknown.

### 0.1 First hour on a fresh machine (Linux, cloud session or CI-like box)

Prove the baseline is green before changing anything. An agent that cannot run the tests will silently
violate "tests first".

```bash
# 1. toolchain
java -version                     # must be 21
node --version && npm --version   # web only: Node >= 20.9 AND npm are both required

# 2. database — pick the branch that matches the host
pg_ctlcluster 16 main start       # cloud session: installed but NOT running
pg_isready                        # expect: accepting connections

# 3. api baseline
cd api && COUNTY_TEST_SCHEMA=county_test_$(date +%s) ./gradlew build

# 4. web baseline (independent of the database)
cd ../web && npm ci && npm run lint && npm test && npm run build
```

**If the host has no system PostgreSQL** (`pg_ctlcluster` / `pg_isready` not found — common on a plain VM),
run the same image CI uses and point the suite at it:

```bash
docker run -d --name county-pg -p 5432:5432 \
  -e POSTGRES_USER=county -e POSTGRES_PASSWORD=test-only -e POSTGRES_DB=county_test \
  postgres:17-alpine

export COUNTY_TEST_JDBC_URL=jdbc:postgresql://localhost:5432/county_test
export COUNTY_TEST_DB_USER=county
export COUNTY_TEST_DB_PASSWORD=test-only
cd api && COUNTY_TEST_SCHEMA=county_test_$(date +%s) ./gradlew build
```

Work on `deploy/` also needs Helm 3 and PyYAML on the machine (`python3 -m unittest discover deploy/tests`),
and a Docker daemon for the image smoke test (`deploy/tests/smoke.sh`, see `deploy/README.md`). Neither is
part of the api or web baseline above. Install Helm only from a pinned release with its published checksum
verified; `.github/workflows/deploy.yml` shows how.

Do not install or upgrade the JDK or Node to make a host fit. If the toolchain is wrong, report it and stop;
a local install silently diverges from CI.

Expected: `BUILD SUCCESSFUL` with the whole backend suite green, and `.next/standalone` written by the web
build. If `./gradlew` is not executable, `chmod +x api/gradlew` — do not substitute a system Gradle.

- **Postgres 16 here, 17 in CI.** Both must pass. Do not use syntax that only exists in 17; if you believe you
  need it, say so in the PR and expect the cloud session to fail.
- **`node` present is not enough.** Next 16 declares `engines.node >= 20.9.0` and `npm ci` is the only
  supported install; a host with an older Node or without npm cannot run the web checks.
- **Playwright browsers** are preinstalled only in the cloud session. On another Linux box run
  `cd web && npx playwright install chromium` once before `npm run e2e`.
- **Test schemas accumulate.** Every run needs a new `COUNTY_TEST_SCHEMA`; drop your own afterwards.
- **CI checks appear only for `api/**` changes** (`.github/workflows/backend.yml`). A docs-only PR legitimately
  shows no checks; an `api/**` PR must show the `Backend verification` job green. Never merge an API change on
  "no checks reported".

---

## 1. Non-negotiables (each is a check you can fail)

| Rule | Where it comes from | How you fail it |
|---|---|---|
| Tenant scope comes from the verified Google subject or the reseller token — **never** from a request field | `AGENTS.md` | Adding `tenantId` to any input record, path, or query parameter |
| Every endpoint change ships with isolation **and** validation tests | `AGENTS.md` | Merging a route change without a new `IsolationApiTest` case |
| Tests are written first | `AGENTS.md` | A PR whose tests could not have failed before the change |
| Flyway owns the schema; Hibernate never generates or alters it | `api/README.md`, `application.properties` (`schema-management.strategy=validate`) | Editing an entity without a `V*__*.sql` migration; the API then fails to start if a mapped table or column is missing or its type family changed |
| Migrations are append-only | Flyway convention | Editing `V1__ordering.sql` or `V2__owner_identities.sql` |
| Lock order is fixed: **reseller → business → products by ascending id → order** | `api/README.md` | A new workflow that locks in another order (deadlock) |
| API changes go through the contract: `./gradlew updateOpenApi`, inspect the diff, commit it; `verifyOpenApi` runs in `build` | `api/README.md` | Hand-editing `api/contract/openapi.yaml` without the generator, or letting drift through |
| Responses use typed DTOs (`Views`, `Inputs`), never database maps | `api/README.md` | Returning `Map<String,Object>` or a Panache entity |
| Never log bearer tokens, order-link tokens or mobile numbers | `api/README.md`, `application.properties` (log levels silenced for exactly this reason) | A `log.info` that interpolates a token; a new exception path that prints SQL values |
| Money is `numeric(12,2)` and never rounded silently | `Money.java` | Introducing a rounding mode without an ADR and tests |

---

## 2. Current state (measured at `3c425fa` — re-measure before trusting)

| | |
|---|---|
| Backend | Quarkus REST, Java 21, Postgres 17, Flyway. 25 main files / 1 332 lines, 14 test classes |
| API | 19 paths in `api/contract/openapi.yaml`; owner under `/api`, public under `/api/order/{token}` |
| Auth | Google ID token (OIDC, audience-checked); `external_identity(provider,subject)` → `app_user`; first `/me` provisions idempotently |
| Data | `business`, `product`, `reseller`, `purchase_order`, `order_line`, `app_user`, `external_identity` |
| Guarantees already implemented | pessimistic lock ordering; advisory lock on first sign-in; `(tenant_id, idempotency_key)` replay; back-button returns the same order |
| Web | **stub**: `web/app/page.tsx` (one `<h1>`) + `web/app/healthz/route.ts`. No UI, no Auth.js wiring |
| Known-honest gaps | rate limiting is a Cloudflare edge rule on `/api/order/*`, not in the API; no receipts |

Verification commands (from `CLAUDE.md` / `api/README.md`):

```bash
# backend (needs a real Postgres; no Docker, no Dev Services)
cd api && COUNTY_TEST_SCHEMA=county_test_$(date +%s) ./gradlew build

# web
cd web && npm ci && npm run lint && npm test && npm run build
cd web && npm run e2e -- --trace off
```

In a cloud session Postgres is **not running at start**: `pg_ctlcluster 16 main start`, then use the
provided `COUNTY_TEST_JDBC_URL`. Never point tests at production credentials.

---

## 3. Status board (edit this table in your PR)

| ID | Item | Priority | Status | Blocked by |
|---|---|---|---|---|
| W1 | Widen quantities + introduce units | P0 | done (V7 migration; `measurement_unit` deferred, built as `unit` by PI9) | — (D2: ADR 0017) |
| W2 | Harden the public order surface | P0 | done (V9 migration; link expiry, reissue, dashboard; rate limiting is a Cloudflare edge rule) | — (D3: ADR 0018) |
| W3 | `order_event` (actor-level history) | P0 | done (V6 migration) | — |
| W4 | Rename `purchase_order` → `sales_order` | P0 | done (V5 migration) | — |
| W5 | Web UI (owner screens + reseller page) | P0 | done (county #6, #8, #11; screens for every API area, price tiers last, see PI1) | — |
| W6 | Pagination on orders/products/resellers | P1 | built as PI4 (parity increment 4; merged as county #37 and #38) | — |
| W7 | Minimal stock (`stock_on_hand`) | P1 | built as PI11 (parity increment 11): PR A and PR B (the refusal) merged, county #54 and #55 | W1 |
| W8 | Product variants | P1 | built as PI10 (parity increment 10): merged, county #52 and #53 | W1 |
| W9 | Delivery calendar depth | P2 | built as PI7 (parity increment 7): merged, county #45 | — |
| W10 | Per-reseller pricing | P1 (ADR 0014) | done (county #4) | — |
| D5 | Deployment artifacts (images, Helm chart, Jenkinsfile; roadmap item 5) | P0 | built, never deployed; the api runtime image is pinned by digest (`docs/superpowers/plans/2026-11-29-pin-api-runtime-image.md`; its pull request's `images` job is the first run of the pinned line); waits for review and Jason's go-ahead (`deploy/README.md`) | — (ADR 0006 to 0011) |
| CR3 | One injected clock, and HTTP tests at fixed times (code review fix 3) | P0 | done (no migration, no OpenAPI change; `docs/superpowers/plans/2026-11-28-injected-clock.md`; tests pin time with `TestClock`, see `api/README.md`) | — |
| CR4 | Split `OwnerResource` and `Owners` by area (code review fix 4) | P0 | done (no migration, no wire change; `docs/superpowers/plans/2026-11-28-split-owner-resource.md`; `OwnerResource` is identity and settings, `OwnerCatalogResource`, `OwnerPriceTierResource` and `OwnerQuoteResource` take the rest; services `Owners`, `Catalog`, `PriceTiers`; `ResourceStructureTest` keeps it split) | — |
| CR5 | No raw status strings in the services (code review fix 5) | P0 | done (no migration, no OpenAPI change; `docs/superpowers/plans/2026-11-28-status-enums.md`; queries bind status parameters from the enums, entity defaults come from them, `domain/Wire` is the one enum-to-text conversion, `StatusLiteralTest` keeps literals out of `persistence`; CR8 later made the order and quote list filters exact) | — |
| CR6 | Break the `api` and `persistence` package cycle (code review fix 6) | P0 | done (no migration, no wire change, `api/contract/openapi.yaml` unchanged; `docs/superpowers/plans/2026-11-28-package-cycle.md`; services throw `domain/Refusal` and return `domain/Results`, `api` maps them with `Problems` and the `*Views` classes, `persistence/Tenants` replaces `Owners.tenant`, `PackageDependencyTest` keeps the layers apart; CR8 later made the three `status=` filters read alike) | — |
| CR7 | Dashboard page logic into tested `web/lib` (code review fix 7) | P0 | done (county #23; web only: no API, contract or visible change; `docs/superpowers/plans/2026-11-28-dashboard-logic.md`; `readPrice`, the 401 retry, the token refresh, the load state, and the products, resellers, quote and new-quote form logic are in `web/lib` with unit tests; `web/lib/dashboard/structure.test.ts` keeps pages thin) | — |
| CR8 | One rule for the `status` filter of every list (follow-up to CR5) | P0 | done (no migration, `api/contract/openapi.yaml` unchanged; `docs/superpowers/plans/2026-11-29-strict-status-filter.md`; Jason decided 2026-11-29 that the order and quote lists read `status` as the report list does: `Wire.exact` is the one reader, another case or an empty `status=` is a 422 on `status`, no parameter lists everything; web callers send only lowercase values, so web is unchanged) | — |
| E1 | Real-stack specs for order history, fractional quantities and link expiry (follow-up) | P1 | done (web tests only: no API, contract or product change; `docs/superpowers/plans/2026-11-29-real-stack-e2e.md`; `history.spec.ts`, `fractions.spec.ts` and `link-expiry.spec.ts` in `web/e2e-real`; the expiry spec moves one link's expiry with `psql`, which the tier now needs, see `web/e2e-real/README.md`) | — |
| E2 | User journey Playwright tests, with a picture of every step (follow-up to E1; Jason's request of 2026-11-30) | P1 | done (web tests only: no API, contract, `web/app` or `web/lib` change; `docs/superpowers/plans/2026-11-30-user-journey-e2e.md`; `journey-owner`, `journey-reseller` and `journey-owner-phone` specs in `web/e2e-real` write `web/journey-screens/<journey>/NN-<step>.png`, order links masked, and CI uploads the folder as the `journey-screens` artifact, see `web/e2e-real/README.md`; the phone journey shows the Orders and Production run pages 498 px wide at 390 px, which is an open defect, not fixed here) | — |
| UI1 | Orders and Production run scroll sideways at 390 px (found by E2; parity increment 3, "Phone layout fix") | P1; priority proposed, not set by Jason (the item is accepted as parity increment 3 by ADR 0020) | done (web only, layout only: no API, migration, OpenAPI, contract or `web/lib` change; `docs/superpowers/plans/2026-12-02-phone-layout.md`; measured at 390 px before: Orders and Production run 498 px wide because the delivery date picker was 482 px wide, Order detail 423 to 434, Quote detail 411 to 426, and 862 to 1284 px for every list and form with an 80-character name or the largest price, 3123 px for Order detail with a 500-character note; now none of the dashboard pages scrolls sideways; the picker wraps so the native date input has its own line, the detail, delivery report and production run tables sit in a `tableScroll` box and are tightened to fit, and text with no space wraps, all in one `@media screen and (max-width: 899px)` block at the end of `web/app/ui.module.css`; tests are the `phone:` tests in `web/e2e/demo.spec.ts` and a `fitsWidth` assertion at the end of each of the six first steps of `journey-owner-phone.spec.ts`; open for Jason, built to the plan's defaults: whether the lines of an order or quote and the production run should be cards on a phone as UI design section 9 says, which needs new wording, and whether the native date input on its own line is acceptable) | — |
| UI2 | Text with no space widens the dashboard tables at 900 px and up (found while planning UI1) | P1; priority proposed, not set by Jason | open (also, at exactly 900 px every dashboard page was 945 px wide, from the app bar and already so before UI1, gone by 1000 px; PI6, branch `pi6-audit-log`, ends that overflow once merged, since from 900 px the links go under the business name when both do not fit, and its app bar test in `web/e2e/demo.spec.ts` checks 900, 1100 and 1280 px; Orders is 1914 px wide at 1280 px with an 80-character reseller name, and the tables are up to 4111 px wide with 80-character names and a 500-character note; UI1 fixed 390 px only and changed nothing at 900 px and up; fix by letting the same tables wrap or scroll inside their box at every width, starting with a `phone:`-style assertion at 1280 px) | — |
| UI5 | The county logo in the app and on the browser tab: the logo on the sign-in page, its symbol in the app bar and as the tab icon of every page, the reseller's too | P2; priority proposed, not set by Jason (he chose the logo and asked for it on 2026-12-30) | done: merged, county #58 (`docs/superpowers/plans/2026-12-30-logo.md`; one pull request, stacked on `pi12-lots-and-expiry-a`; web only: no API, migration, OpenAPI or dependency change. `web/app/_brand/county-logo.svg`, `web/app/icon.svg`, `favicon.ico` and `apple-icon.png` by Next.js's file conventions, `web/lib/brand.ts`. The drawings are the chosen ones without their white ground and their metadata block, and the symbol keeps its loop at every size. It is 24 px in the app bar, since at 28 it made the bar 4 px taller at 900 px, and is hidden at no width, though for staff it can cost a row: with the name "Nena's Longganisa House" the bar is 101 px high instead of 57 from 980 to 1008 px, the band moves with the length of the name, and with a name of about 35 letters it is every width from 1076 px up (plan, D9; test B3 holds the decision). The UI design is amended in this repository's copy only: sections 3, 4, 6.1 and 7.1 of the canonical one in `county-architecture` need the same sentences. The plan's section 6 lists the decisions made by Claude under Jason's delegation of 2026-12-30, which he can overrule; open for him: how the symbol reads on a dark tab, and the logo on the set-up page) | — |
| UI6 | The anti-slop audit applied to the screens: the navigation in two rows and two groups, control edges at 3:1, hover, pressed and cursor styles, page titles, "Loading" and "Skip to content" for a screen reader and a keyboard, sentence case, green for the main action only, the parcel's tape on an order | P2; priority proposed, not set by Jason (he asked for the skill to be applied to the UI) | done: merged, county #76 (`docs/superpowers/plans/2027-01-01-anti-slop-ui.md`; one pull request; web only: no API, migration, OpenAPI or dependency change. All 11 findings of the audit. The plan's section 6 lists the decisions, none of them Jason's own: a quote's card has no tape, and a title is "Orders, county" and not the business's name, which the server does not know and which Next.js takes away again when the browser sets it. The canonical UI design has the same text, county-architecture #17) | — |
| H1 | Hibernate validates the Flyway-migrated schema at start (`schema-management.strategy=validate`) | P0 | done (no migration, no entity, no OpenAPI change; `docs/superpowers/plans/2026-11-29-hibernate-schema-validation.md`; `SchemaValidationTest` pins the strategy and checks the entities against the run schema; the previous release also validates on a rollback, see `deploy/README.md`) | — |
| H3 | A previous release does not start on a newer schema, so a rollback after a migration never boots | P1; priority proposed, not set by Jason | done: merged, county #43 (`docs/superpowers/plans/2026-12-23-rollback-starts.md`; `quarkus.flyway.ignore-future-migrations=true` in `application.properties`; this row had reserved the choice of Flyway setting for Jason, because it also lets an older release run on a newer schema, so the plan's D1 is proposed by Claude under Jason's delegation of 2026-12-03 and Jason merging the branch is him taking it; with it the previous release starts on a newer schema with one Flyway warning, while a migration missing below the image's newest and a changed checksum still stop the start; `NewerSchemaStartTest`; no migration, entity or OpenAPI change; releases built before it, up to county #42, still refuse a newer schema; `deploy/README.md` Roll back row, which also says to keep an applied migration file unchanged on `main` after a rollback; found while checking PI5 PR B's rollback rows) | — |
| PI1 | Price tier screens (parity increment 1): create, price, assign and retire tiers in the dashboard; web only, the API is county #4 | P0 (ADR 0020) | done (web only: no API, migration, OpenAPI or contract change; `docs/superpowers/plans/2026-12-01-price-tier-screens.md`; `/price-tiers` and `/price-tiers/{id}` screens and a Price tier column and dialog on Resellers, the dashboard's first `DELETE`; logic in `web/lib/dashboard/price-tiers.ts`, `tier-prices.ts` and `reseller-tier.ts`; `price-tiers.spec.ts` on the real stack and a chapter in each owner journey; open for Jason: whether a retired tier can be brought back, whether its prices stay editable, and the editor cannot mute inactive products because the API's `TierProductPriceView` has no `active` flag) | — |
| PI2 | Minimum order and order windows (parity increment 2, ADR 0014 feature 4) | P0 (ADR 0020) | done (merged as county #33 and #34; `docs/superpowers/plans/2026-12-02-moq-and-order-windows.md`; two pull requests. A, branch `pi2-moq-windows`: the minimum order per product with `V10__product_minimum_order.sql`, `MinimumOrder`, `OrderMinimums`, `ResellerCatalog`, `minOrderQuantity` on the product and `orderedQuantity` on the price list, a Minimum column on Products, and `minimum-order.spec.ts` on the real stack; the OpenAPI contract changed. B, branch `pi2-order-windows` stacked on A: the ordering hours and closed days with `V11__order_window.sql`, `OrderWindow`, `OrderWindows`, `PUT /settings/order-window` (`OwnerOrderWindowResource`), `orderingOpen`, `opensAt` and `closesAt` on the price list, an Ordering hours form on Settings, a closed and disabled price list, and `order-window.spec.ts` on the real stack; the OpenAPI contract changed. The plan's section 6 has open questions for Jason, each with the default built: no peso minimum (Jason chose "Not now" on 2026-12-02, so the minimum is a quantity per product only), accepting a quote is not gated by a minimum or the window and its order counts, no "below minimum" mark after a cancel, hours do not cross midnight, all seven days cannot be closed, closed days stop placing orders and not delivery; `county-architecture` #9 recorded the PD9 answer; the functional spec's "new orders only" row is still open) | — (PD9 answered 2026-12-02) |
| PI1-F1 | Reseller mutations answer `lastOrderAt: null`, so Block, Unblock and Reissue link show "No orders yet" until a reload (found in the PI1 final review) | P1; priority proposed, not set by Jason | open (`Resellers.view(reseller, null)` in `api/` is used by create, update, block, unblock and reissue; `web/app/(dashboard)/resellers/page.tsx` `action()` replaces the row with that answer; PI1 fixed the price tier dialog only, with `withAssignedTier` in `web/lib/dashboard/reseller-tier.ts`; fix at the source by having the API return the last order, or by keeping the row in `action()`, starting with a reproducing assertion in `journey-owner.spec.ts`) | — |
| PI2-F1 | Creating a quote wrote back stale order and quote numbers (found beside the PI2 PR B save-path fix); later placements then collided on `UNIQUE (tenant_id, number)` with a 500 | P0; priority proposed, not set by Jason | done (merged as county #36; no migration, no OpenAPI or web change; `docs/superpowers/plans/2026-12-02-quote-create-stale-counters.md`, branch `fix-quote-create-stale-counters` stacked on `pi2-order-windows`; `Quotes.create` resolves the tenant with `Tenants.idOf` and `Business.idOwnedBy`, so the business is first read under its lock; `QuoteCreateLockApiTest` holds the row, commits once the create waits, and checks the number, the counters, the name and the delivery days; open for Jason: nothing is deployed so no counter repair was built, a deployed database would need its counters checked against `max(number)`) | — |
| PI4 | Search and pagination (parity increment 4; W6): keyset paging and search on orders, products, resellers and quotes | P1 (W6); accepted by ADR 0020 | done (merged as county #37 and #38; `docs/superpowers/plans/2026-12-03-search-and-pagination.md`; two pull requests, no migration. A, branch `pi4-search-pagination` (county #37): `limit`, `after`, `q` and `{items, nextCursor}` on `GET /products` and `GET /resellers`, `Paging`, `Cursors`, `PageParams`, `Search`, a search box and "Load more" on Products and Resellers, Order detail and Quote detail finding their reseller by searching its name, and a dashboard that reads an older API's bare arrays; the OpenAPI contract changed; `paging.spec.ts` on the real stack. B, branch `pi4-order-lists` stacked on A: the same on `GET /orders` and `GET /quotes` (orders by status then number, quotes by number, `q` a reseller's name or the number), `OrderLists`, `QuoteLists`, `GET /orders/counts` and `GET /quotes/counts`, and Orders, Quotes, the navigation count, the default delivery date and the Production run footer reading them, with an older API's arrays and 404 counts shown as less, never as wrong; the OpenAPI contract changed; the real-stack `paging.spec.ts` covers 51 orders. The plan's section 6 lists 14 decisions made by Claude under Jason's delegation, which he can overturn. Deploy note: open dashboards must be reloaded after this release. A tab opened before it, on the new API, stops on the error screen on Products, Resellers, Orders (on every date), Quotes, Production run, Order detail and Quote detail, and on Price tiers (once a tier is listed); never finishes loading New quote; and loses the navigation count of orders to confirm. Saves and actions on a page that did load still work. Open for Jason: names now travel in `GET` query strings that edge logs keep, and Order detail and Quote detail send a reseller's full name; a `GET /resellers/{id}` endpoint is the alternative and is not built) | — |
| PI5 | Staff accounts and roles (parity increment 5): invite staff by Google address, roles enforced by the API, actor on every event | P1; priority proposed, not set by Jason (the item is accepted as parity increment 5 by ADR 0020) | PR A merged as county #39 after ADR 0022 (county-architecture #11) was merged; PR B, branch `pi5-staff-invitations`, was built and reviewed on 2026-12-03, kept in a bundle, rebased onto main on 2026-12-13 without conflicts, and merged as county #42 (`docs/superpowers/plans/2026-12-03-staff-accounts-and-roles.md`; two pull requests. A, branch `pi5-staff-roles`: `V12__staff_members.sql`, `Role`, `Access`, `@Requires` on every operation checked by `AccessFilter`, `Tenants.member`, `Accounts` and `AccountResource` split from `Owners` and `OwnerResource`, `role` on `GET /me`, 403 for staff on the 13 owner-only operations, a `409` on `POST /tenants` for a caller who already belongs to a business, and a dashboard that hides what staff are refused; the OpenAPI contract changed. B, branch `pi5-staff-invitations` stacked on A: `V13__report_actors.sql`, `V14__staff_invitations.sql`, the acting user on order events and delivery reports, `actorRole`, `GET /staff`, `POST /staff/invitations`, `DELETE /staff/invitations/{id}`, `DELETE /staff/{id}`, `GET /invitations`, `POST /invitations/{id}/accept`, the Staff screen and invitations on set-up; the OpenAPI contract changes. The plan's section 6 lists 16 decisions made by Claude under Jason's delegation, which he can overturn. Until PR B, no operation adds a `staff_member` row: staff exist only in tests. With PR B, joining does. Deploy note for PR B: a rollback from B to A is not safe while staff exist, because A still honours `staff_member` rows, records the owner's user id on a staff member's confirm, cancel, deliver and mark paid in the append-only `order_event` table, and has no way to remove staff; roll back past A, or delete the `staff_member` rows first; neither rollback starts, before or after H3: those releases were built without H3's setting and refuse a newer schema) | ADR 0022 accepted (county-architecture #11 merged) |
| PI6 | Audit log (parity increment 6): who changed prices, settings, resellers and staff, on an owner-only page | P1; priority proposed, not set by Jason (the item is accepted as parity increment 6 by ADR 0020) | merged: county #44 (`docs/superpowers/plans/2026-12-23-audit-log.md`; one pull request, branch `pi6-audit-log`, stacked on `h3-rollback-starts` and E2E1 (`e2e1-fake-api-quote-clock`, merged into it); the build also found that a tenth link left the business name no room in the app bar with CI's font, so from 900 px the links now go under the name when both do not fit, which also ends the app bar's overflow at 900 px that UI2 notes: `V15__audit_log.sql` with the append-only `audit_entry` and `audit_change`, `Audit`, `AuditChanges`, `AuditLog` writing in the transaction of 21 kinds of change, `BusinessSettings` split from `Owners`, `GET /audit-log` (`OwnerAuditResource`, owner only, keyset paging, `area`), the Audit log screen, and `AuditTable`, which fails the build on a mutation that does not say whether it is recorded; the OpenAPI contract changes. The plan's section 6 lists 18 decisions made by Claude under Jason's delegation, which he can overturn. The screen names every person with their role (`Luz Santos (staff)`), because the display name is the person's own and can change after the fact (plan A17). Accepted residuals for Jason (plan X3, X5): nothing limits the rate of the dashboard API, so a member can bury one entry under many of their own, and a staff member, also after removal, can take a colleague's display name so that every entry they made, and the entry of their own removal, read on the screen as the colleague's, with the same `(staff)`. The branch holds E2E1, merged from `e2e1-fake-api-quote-clock`, so the fake API judges a quote's last day by the pinned clock and the branch's Web check is green; a fixture dated `2099-12-31` (`cdfa68b`), written before the branch held E2E1, is reverted, so the `2026-12-20` quote stays as E2E1 decided. Deploy note: changes made while a previous release runs, in a rollback or for the seconds of a rollout, are not recorded and the log does not show the gap; nothing before this release is recorded; a release built before H3 does not start on this schema; after a rollback `V15__audit_log.sql` stays unchanged on `main`) | — |
| PI7 | Delivery calendar (parity increment 7; W9): days without delivery, a cut-off per weekday, a reseller's delivery days | P2 in W9; accepted as parity increment 7 by ADR 0020; priority not set by Jason | merged: county #45 (`docs/superpowers/plans/2026-12-23-delivery-calendar.md`; one pull request, branch `pi7-delivery-calendar`, stacked on `pi6-audit-log`: `V16__delivery_calendar.sql`, `DeliveryCalendar`, `BlackoutDates`, `DeliverySchedule` taking the dating out of `Orders`, `DeliveryCalendars`, `OwnerDeliveryCalendarResource` with `GET /settings/delivery-calendar`, `PUT /settings/delivery-calendar/cutoffs`, `PUT` and `DELETE /settings/delivery-calendar/blackouts/{date}` and `PUT /resellers/{id}/delivery-days`, all owner only, each of the four saves recorded in the audit log (25 kinds of change in all), `deliveryDays` on the reseller, `cutoff` on the settings preview, a Delivery calendar section on Settings and a Delivery days dialog on Resellers; the OpenAPI contract changes; nothing under `/api/order/{token}` changes shape. The plan's section 6 lists 16 decisions made by Claude under Jason's delegation, which he can overturn; the build added a few words and fallbacks the plan did not name, also decided by Claude under that delegation and listed in its commits. Deploy note: rolled back, the previous release ignores the calendar and can date an order on a closed day, and its Audit log does not list this release's four actions; a release built before H3 does not start on this schema; after a rollback `V16__delivery_calendar.sql` stays unchanged on `main`) | — |
| PI8 | Exports and import (parity increment 8): CSV of orders and of sales by reseller, product and delivery date for a period; a reseller statement; CSV import of products and resellers | P1; priority proposed, not set by Jason (the item is accepted as parity increment 8 by ADR 0020) | merged: PR A county #46, PR B county #47 (`docs/superpowers/plans/2026-12-23-exports-and-import.md`; two pull requests. A, branch `pi8-exports-and-import-a`, stacked on `pi7-delivery-calendar`: `GET /exports/orders`, `/exports/sales-by-reseller`, `/exports/sales-by-product`, `/exports/sales-by-date` and `GET /resellers/{id}/statement`, all owner only, `Csv`, `Period`, `ReportRows`, `Reports`, `Statements`, `OwnerReportResource`, the Reports and Statement screens; no migration; the OpenAPI contract changes. B, stacked on A: `POST /imports/products` and `POST /imports/resellers`, owner only, all or nothing with an idempotency key, each created row in the audit log as a single create is, `V17__import_batches.sql`, a 1 MB limit on request bodies, a CSV reader in `web/lib/csv` and the Import screen; the OpenAPI contract changes. The plan's section 6 lists 18 decisions made by Claude under Jason's delegation, which he can overturn; the builds of A and B added a few words and fallbacks the plan did not name, also decided by Claude under that delegation and listed in their commits) | — |
| SF1 | Small fixes left from the delivery calendar and the exports (found by the final reviews of PI7 and PI8 A) | P2; priority proposed, not set by Jason | merged: county #48 (`docs/superpowers/plans/2026-12-24-phase-1-small-fixes.md`; one pull request, stacked on `pi8-exports-and-import-b`: a day without delivery is shown with its year on Settings and in the audit log; a saved file's URL is revoked 40 seconds after the click, by `web/lib/dashboard/save-file.ts`, so that Safari can finish reading it; `api/README.md` says what a 401 without a valid token is, an empty answer with `WWW-Authenticate: Bearer`; the fake API answers 422, as the real one does, for removing a day whose date is not a date; no change under `api/src`, no migration and no OpenAPI change. The plan's section 6 lists 8 decisions made by Claude under Jason's delegation, which he can overturn. Not checked: a download on Safari, which no test tier runs) | — |
| PI9 | Units and conversions (parity increment 9): a business's own units, and products sold by bigger units of a fixed content | P1; priority proposed, not set by Jason (the item is accepted as parity increment 9 by ADR 0020) | merged: PR A county #50, PR B county #51 (`docs/superpowers/plans/2026-12-24-units-and-conversions.md`; two pull requests. A, stacked on `sf1-phase-1-small-fixes`: `V18__units.sql` (the `unit` table seeded with pack, kg and pc for every business, `product.unit_id`, each line's captured `unit_name` and `fractional`, and triggers that complete the previous release's writes), `GET` and `POST /units` and `PUT /units/{id}`, owner only and in the audit log, `unitId` on a product and an import's row, the fraction rule read from the unit, `Units`, `UnitRules`, `LineCapture`, `OwnerUnitResource`, the Units screen, opened from Products; the OpenAPI contract changes. B, stacked on A: `V19__selling_units.sql` (`product_variant`, one for each product; `selling_unit` with what it contains and its price; `selling_unit_tier_price`; each line's `selling_unit_id`, `contains`, `base_quantity` and `base_unit_name`; triggers that carry the previous releases' writes), `POST` and `PUT /products/{id}/selling-units` and `PUT` and `DELETE` of their tier prices, owner only and in the audit log, `sellingUnitId` on every line, minimums, the production run and sales by product counted in base units, `SellingUnits`, `TierPrices`, `OwnerSellingUnitResource`, the Selling units dialog on Products; the OpenAPI contract changes. The plan's section 6 lists the decisions made by Claude under Jason's delegation of 2026-12-03, which he can overturn; the builds of A and B made a few more, also Claude's, listed in their commits) | — |
| PI10 | Product variants (parity increment 10, W8): labelled variants with their own selling units, prices and tier prices; the label copied to lines; minimum across variants; the tier's list, production run and files by variant; labelled rows on the reseller's page; PI9's one-release forms and shim removed | P1; priority proposed, not set by Jason (accepted as parity increment 10 by ADR 0020) | merged: PR A county #52, PR B county #53 (`docs/superpowers/plans/2026-12-24-variants.md`; two pull requests. A, stacked on `pi9-units-and-conversions-b`: `V20__variants.sql` (`product_variant.label` and `active`, each line's `variant_label`, `audit_entry.variant_id`, the columns only older releases read may be null, PI9's triggers dropped), `POST /products/{id}/variants` and `PUT /products/{id}/variants/{variantId}`, owner only and in the audit log, `variantId` on a new selling unit, `Variants`, `VariantRules`, `ProductionRuns`, `OwnerVariantResource`; the forms PI9 kept for one release are gone from the API and the web; the OpenAPI contract changes. B, stacked on A, web only: the Variants dialog on Products (`product-variants.tsx`, `variant-form.ts`), one group for a product's sizes on the reseller's page, the label on orders, quotes, reports, the production run, tier prices, a new quote and the audit log. After the first deploy, PI9 has to run as its own release before this one, see `deploy/README.md`. The plan's section 6 lists the decisions made by Claude under Jason's delegation of 2026-12-03, which he can overturn; the builds of A and B made a few more, also Claude's, listed in their commits) | PI9 |
| PI11 | Stock on hand (parity increment 11, W7): tracking per product, a count per variant in the base unit, what open orders hold, a ledger of movements, a reorder point; an order above what is available refused | P1; priority proposed, not set by Jason (accepted as parity increment 11 by ADR 0020) | merged: PR A county #54, PR B county #55 (`docs/superpowers/plans/2026-12-24-stock-on-hand.md`; two pull requests. A, stacked on `pi10-variants-b`: `V21__stock_on_hand.sql` (`product.stock_tracked`; `stock_level`, one for each variant, written by a trigger; `stock_movement`, append-only), `GET /stock`, `GET /products/{id}/stock`, `GET /stock/{variantId}/movements` and `/open-orders`, `POST /stock/{variantId}/adjustments` and `/counts` for the owner and staff, `POST /products/{id}/stock-tracking/start` and `/stop` and `PUT /stock/{variantId}/reorder-point` for the owner only and in the audit log (34 kinds of change in all), `StockRules`, `StockLevels`, `Stock`, `StockLists`, `OwnerStockResource`, a delivery that lowers what is on hand, a unit that stays once stock was counted, the Stock screen and a variant's history, opened from Products, and the tracking control there; the OpenAPI contract changes. B, stacked on A: placing an order and accepting a quote above what is available are refused with what is left of each short line (`StockGate`, the last gate of a placement; no migration and no new operation, the contract gains two descriptions), a refused acceptance shows the quote with what is left, and the dashboard says so where a product is tracked and a variant added. ADR 0023 is accepted (merged in `county-architecture`; its own status line says it becomes accepted when merged). Deploy note: after a rollback and a roll forward every tracked variant is counted again, see `deploy/README.md`. The plan's section 6 lists the decisions made by Claude under Jason's delegation of 2026-12-03, which he can overturn; the builds of A and B made a few more, also Claude's, listed in their commits and at the end of the plan) | PI10 |
| PI12 | Lots and expiry (parity increment 12): lot tracking per product, a code or an expiry per lot, first-expiry-first-out at delivery, expired goods not available, the expiring list, a lot's trace | P1; priority proposed, not set by Jason (accepted as parity increment 12 by ADR 0020) | merged: PR A county #57, PR B county #60 (`docs/superpowers/plans/2026-12-30-lots-and-expiry.md`; two pull requests, each its own release, see `deploy/README.md`. A, stacked on `sf2-long-words-on-phones`: `V22__lots_and_expiry.sql` (`product.lots_tracked`; `stock_lot`, under a variant's level; `stock_movement.lot_id`), `POST /products/{id}/lot-tracking/start` and `/stop` for the owner only and in the audit log (36 kinds of change in all), `GET` and `POST /stock/{variantId}/lots`, `POST /lots/{lotId}/removals` and `/counts` for the owner and staff, `LotRules`, `Lots`, `LotTracking`, `LotLists`, `OwnerLotResource`, a delivery that takes the lots that expire first, `StockMoves` and `MovementLists` out of `Stock` and `StockLists`, the lots on a variant's page and their switch on Products; the OpenAPI contract changes. It also fixes a history that held a movement for a reason the release does not know (F1), on which B relies. B, stacked on `sf3-price-list-lines`, with no migration: `POST /stock/{variantId}/sorts`, `GET /lots/expiring`, `GET /lots/{lotId}` and `/movements` and `GET /orders/{id}/lots` for the owner and staff, `PUT /lots/{lotId}` for the owner only and in the audit log (37 kinds of change in all), `OwnerLotTraceResource`, expired goods taken out of what is available on the list and in `StockGate`, a stop of lot tracking that empties the lots, the Expiring tab, a lot's page, "Lots delivered" on an order, and Stock in the app bar with Price tiers opened from Products; the OpenAPI contract changes. ADR 0025 is merged in `county-architecture` (#13; its own status line says it becomes accepted when merged). Deploy note: after a rollback and a roll forward each lot is counted again, and then its variant. The plan's section 6 lists the decisions made by Claude under Jason's delegation of 2026-12-30, which he can overrule; the build made a few more, also Claude's, listed in its commits) | PI11, SF2 |
| PI13 | Recipes (parity increment 13): not-for-sale products, a recipe per variant, the day's ingredients against on hand, and production runs that add the product and take the ingredients | P1; priority proposed, not set by Jason (accepted as parity increment 13 by ADR 0020) | merged: PR A county #61, PR B (production runs) county #62 (`docs/superpowers/plans/2026-12-30-recipes.md`; two pull requests, each its own release, see `deploy/README.md`. A: `V23__recipes.sql` (a price of 0 for a base unit that never had one, under a check that it is retired; `recipe` and `recipe_line`), `POST /products/not-for-sale`, `PUT` and `DELETE /products/{id}/variants/{variantId}/recipe` for the owner only and the two of recipes in the audit log (39 kinds of change in all), `GET` of a recipe for the owner and staff, `RecipeRules`, `Recipes`, `OwnerRecipeResource`, `OwnerProductionResource` and `ProductionDay` (`ProductionRuns` before) with the day's `ingredients`, a unit change refused while a recipe makes or uses the product, a unit without a price that takes one only when it is put on sale and is 404 on a line, "No price" on Products and in the selling units dialog, a recipe's page and "Ingredients" on Production run; the OpenAPI contract changes. It moves no stock. B: `V24__production_runs.sql` (`production_run` and `production_run_line`, append-only; `stock_movement.production_run_id`), `POST` and `GET /production-runs` and `GET /production-runs/{id}` for the owner and staff, `Production`, `ProductionLists`, two reasons of the system alone (`produced`, `used`), goods that enter their lot and ingredients taken from the lots that expire first, what was made of a day and what is left of it, the ingredients of what is left, the stock of each ingredient on a recipe, "Made", "Make something else" and "What was made" on Production run, a run by its address, and the run on the history of a variant and of a lot; the OpenAPI contract changes. The plan's section 6 lists the decisions made by Claude under Jason's delegation of 2026-12-30, which he can overrule; the build made a few more, also Claude's, in section 5 below) | PI12 |
| PI14 | Suppliers and purchase orders (parity increment 14): suppliers, purchase orders drafted, ordered, closed and cancelled, receipts into stock in parts and by lot, "on order" on the stock list | P1; priority proposed, not set by Jason (accepted as parity increment 14 by ADR 0020) | merged: PR A county #63, PR B (receiving) county #64 (`docs/superpowers/plans/2026-12-30-suppliers-and-purchase-orders.md`; two pull requests, each its own release, see `deploy/README.md`. A: `V25__purchasing.sql` (`supplier`, `purchase_order` and `purchase_order_line`, `business.next_purchase_number`, and the two targets of an audit entry), `GET` and `POST /suppliers`, `PUT /suppliers/{id}`, `GET /suppliers/{id}/last-lines`, `GET` and `POST /purchase-orders`, `GET` and `PUT /purchase-orders/{id}` and `POST` of its `/order`, `/close` and `/cancel`, for the owner only and the seven that change something in the audit log under the area `purchasing` (46 kinds of change in all), `PurchaseRules`, `Suppliers`, `PurchaseOrders`, `PurchaseLists`, `OwnerSupplierResource`, `OwnerPurchaseOrderResource`, a product on a purchase order that keeps its unit, and Purchase orders, a tab of Stock for the owner, with Suppliers, the form of a draft and the paper that is printed or copied; the OpenAPI contract changes. It moves no stock. B: `V26__purchase_receipts.sql` (`purchase_receipt`, `purchase_receipt_line`, `stock_movement.purchase_receipt_id`, and the trigger that refuses cancelling what goods came of), `GET /receiving`, `GET /receiving/{id}` and `POST /receiving/{id}/receipts` for every member, `Receiving`, `OrderedLines`, `ReceivedGoods`, `ReceivingReplays`, `ReceivingLists`, `OwnerReceivingResource`, what came and who closed it on the owner's view, `onOrder` on a stock row, the supplier in the history of a variant and of a lot, and Receiving, a tab of Stock for every member; the OpenAPI contract changes. The plan's section 6 lists the decisions made by Claude under Jason's delegation of 2026-12-30, which he can overrule; the build made a few more, also Claude's, in section 5 below) | PI13 |
| PI15 | Branches (parity increment 15): a branch for every business; cut-off, delivery days, days without delivery and stock per branch; a reseller in one branch; transfers | P1; priority proposed, not set by Jason (accepted as parity increment 15 by ADR 0020) | merged: PR A county #65, PR B (a second branch and its screens) county #66, PR C (transfers, and the branch on orders and files) county #67 (`docs/superpowers/plans/2026-12-30-branches.md`; three pull requests, B never goes out in one deploy with A, and C may go out with B or after it, see `deploy/README.md`. A: `V27__branches.sql` (`branch`, `branch_id` on eight tables, and the triggers that complete what the release before writes), `Branch`, `Branches` and `BranchInputs`, the calendar read from the branch, every sum of stock by variant and branch, `branchId` on what is read of stock, lots and runs, and as a choice on the eight writes that move or set stock or write a purchase order, `StockTracking` split from `Stock`, a stock write of the dashboard that sends its row's branch; the OpenAPI contract changes. It has no new operation and no screen. B: `V28__branch_keys.sql` (drops the keys without a branch and the triggers that filled one in, gives a new variant and a new branch their levels under one advisory lock, `audit_entry.branch_id`), `GET /branches` for every member and `POST /branches`, `PUT /branches/{id}`, `POST /branches/{id}/close` and `PUT /resellers/{id}/branch` for the owner (50 kinds of change in the audit log in all), `BranchRules`, `BranchLists`, `BranchEdits`, `BranchClosing`, `ResellerBranches`, `OwnerBranchResource`, `?branchId=` on the settings, the calendar and every list of stock, lots, receiving and production, `branchId` required on a write of stock and asked for by what makes something new once there are two branches, a key of one level, and on the dashboard the branches on Settings, a branch select on Stock and Production run, the branch in every name it belongs to and "Move to another branch"; the OpenAPI contract changes. C: `V29__stock_transfers.sql` (`stock_transfer`, `stock_movement.transfer_id`), `GET` and `POST /stock/transfers` for every member (`TransferRules`, `Transfers`, `TransferGoods`, `TransferLists`, `TransferReplays`, `OwnerTransferResource`), `?branchId=` on the orders, their counts and the four files with a `Branch` column in the orders file, `branchId` on an order the business reads, `alsoAt` on a lot, `transferId` and `otherBranchId` on a movement, and on the dashboard the tab Transfers with "Move stock", the branch select on Orders and Reports and "Also at" on a lot; the OpenAPI contract changes. ADR 0024 is merged in `county-architecture` (#14; its own status line says it becomes accepted when merged), with the edits of section 3.14 of the plan) | PI14, PI5, PI11, ADR 0024 |
| PI16 | Payments ledger and receivables (parity increment 16): payments with a method and a reference, part payments, credit, a balance for each reseller; replaces the `paid` flag | P1; priority proposed, not set by Jason (accepted as parity increment 16 by ADR 0020) | merged: PR A county #69, PR B (the screens) county #70, PR C (using credit) county #71 (`docs/superpowers/plans/2026-12-31-payments.md`; three pull requests: A the ledger in the API with `V30`, B the screens, never released before A, C using credit with `V31`, see `deploy/README.md`. A: `V30__payments.sql` (`payment`, `payment_allocation` and `payment_void`, append-only, and a key on `sales_order`), `POST` and `GET /resellers/{id}/payments` and `GET /resellers/{id}/receivable` for every member and `POST /payments/{id}/void` for the owner, `PaymentRules`, `PaymentRecords`, `Payments`, `PaymentReplays`, `PaymentSplits`, `PaymentLists`, `Receivables`, `OwnerPaymentResource`, `PaymentInputs` and `PaymentViews`, `amountPaid`, `amountDue` and `paymentStatus` on an order the business reads and the payments on an opened one, `owed` and `credit` on the list of resellers, the ledger in the statement and the files, `paid` that now means that nothing is owed, and the mark of before, which still stands; the OpenAPI contract changes. It has no screen. B: "Deliver" and "Deliver and record payment" in place of the question whether an order was paid, "Record payment" in place of "Mark paid", the page `/resellers/{id}/payments` with the balance, the orders that owe, the payments and the owner's void, how each reseller stands in the list, what is paid and left on an order and on the statement, and the statement's payments; no migration and no change of the API. C: `V31__payment_credit.sql` (`payment_allocation.credit_key`), `POST /orders/{id}/credit` for every member, `PaymentCredit`, "Use credit" beside each order that owes on the reseller's payments page, and who used credit and when on the line it wrote (`byName`, `byRole`); the OpenAPI contract changes. ADR 0026 is merged in `county-architecture` (#15; its own status line says it becomes accepted when merged). The plan's section 6 lists the decisions made by Claude under Jason's delegation of 2026-12-30, which he can overrule, and what is open for him; the build made a few more, also Claude's, in section 5 below) | PI15, ADR 0026 |
| PI17 | Online payment links (parity increment 17): the owner connects a PayMongo account; a reseller pays what an order owes by QR Ph from their order's page; the payment is written to the ledger | P1; priority proposed, not set by Jason (accepted as parity increment 17 by ADR 0020) | merged: PR A county #72, PR B county #73, PR C (the screens) county #74 (`docs/superpowers/plans/2027-01-01-online-payment-links.md`; three pull requests: A connecting an account, in the API, with `V32`, B paying and PayMongo's events, in the API, with `V33`, C the screens. A: `V32__online_payment_connections.sql` (`payment_connection`), `GET`, `PUT` and `DELETE /settings/online-payments` for the owner, `Secret`, `OnlineRules`, `OnlineRecords`, the new package `paymongo` with `PayMongoClient`, `SecretBox`, `SecretRotation`, `SecretResealing`, `OnlineConnections`, `OnlineConnectionStore`, `OnlineLog`, two audit actions, and `secrets.payments` in the chart; the OpenAPI contract changes. B: `V33__online_payment_sessions.sql` (`payment_session`), the three operations of a link under `/order/{token}/orders/{id}/online-payment`, `POST /orders/{id}/online-payment/check` for every member, `POST /webhooks/paymongo/{hook}`, `OnlineOffers`, `OnlineCheckout`, `OnlineSessionStore`, `OnlineChecks`, `OnlineCheckStore`, `OnlineEvents`, `OnlineArrivals`, `PublicAddress`, `PayMongoJson`, `PayMongoSignature`, and new fields of the owner's order and of a payment; the OpenAPI contract changes. C: "Online payments" on Settings, the button to pay and the page a payer comes back to, the started payment with "Check now" on an order, what the audit log and the void dialog say of it, `web/e2e-real/paymongo-fake.mjs` and no change to the API. See "Online payments" in `deploy/README.md` for when to give the deployment its key. No call was made to PayMongo; what only an account can show is in 6.3 of the plan. ADR 0027 is merged in `county-architecture` (#16; its own status line says it becomes accepted when merged). The plan's section 6 lists the decisions made by Claude under Jason's delegation of 2026-12-30, which he can overrule, and what is open for him; the build made a few more, also Claude's, in section 5 below) | PI16, ADR 0027 |
| PI19 | Notifications (parity increment 19): what resellers and payers did, in the dashboard; by email to a member who asks; by text to a reseller, on the wholesaler's own Semaphore account | P1; priority proposed, not set by Jason (accepted as parity increment 19 by ADR 0020) | A, B, C and D merged (county #77, #78, #79 and #81); E built and under review (`docs/superpowers/plans/2027-01-01-notifications.md`; five pull requests: A what happened and what was read, in the API, B email, C texts, both in the API, D and E the screens. A: `V34__notifications.sql` (`notification`, `notification_read`) and `V35__notification_quotes.sql` (the key to the quote), `Notices`, which five services call, `NotificationLists`, `NotificationMarks`, and `GET /notifications`, `GET /notifications/count` and `POST /notifications/read` for every member; the two answers of a reseller to a quote moved from `Quotes` to `QuoteAnswers`; the OpenAPI contract changes; no screen and nothing is sent. B: `V36__notification_emails.sql` (`notification_setting`, `email_delivery`), `GET` and `PUT /notifications/settings` for every member, `NotificationLetters`, the new package `mail` with `Mailbox` and `MailServer`, `NotificationSettings`, `EmailFanOut`, `EmailOutbox`, `EmailRound`, `DispatchTimer`, `DispatchLog` (the second class that logs), `secrets.mail` in the chart, and the new dependency `quarkus-mailer` with `vertx-mail-client` held at 4.5.38; the OpenAPI contract changes; no screen and no text. Email goes out only once Jason has an SMTP provider and makes the Secret (`deploy/README.md`, Email to members). C: `V37__sms_connections.sql` (`sms_connection`), `V38__reseller_sms.sql` (`reseller.sms`) and `V39__sms_messages.sql` (`sms_message`), `GET`, `PUT` and `DELETE /settings/sms`, `GET /sms-messages` and `POST /resellers/{id}/sms/start` for the owner and `/stop` for every member, `sms` in `ResellerView`, `SmsRules`, `SmsText`, `SmsDue`, the new packages `semaphore` with `SemaphoreClient` and `outbound` with `BoundedBody`, `SmsConnections`, `SmsConnectionStore`, `SmsResealing`, `ResellerTexts`, `SmsQueue`, `SmsOutbox`, `SmsRound`, `SmsLists`, and a second thread of `DispatchTimer`; the OpenAPI contract changes; no screen. Texts need the sealing key of online payments and an account of each business's own (`deploy/README.md`, Texts to resellers), and nothing was tried with a real one. D: the page `/notifications` and its link, second in the navigation, with the number of unread ones, "Mark all as read", and each member's own email switch; `lib/dashboard/notifications.ts`, `notification-email.ts` and `nav-counts.ts`; the counts of the navigation left the shell; web only, no API change. E: "Text messages" on Settings, where the owner connects the business's Semaphore account, and the list of texts at `/settings/texts`, both the owner's alone; "Texts on" on a reseller's row, which the owner turns on behind a question and every member stops; words for the account and the switch in the audit log; `lib/dashboard/sms.ts`, `sms-messages.ts` and `reseller-texts.ts`; `web/e2e-real/semaphore-fake.mjs`; web only, no API change, and nothing called Semaphore. The plan's section 6 lists the decisions made by Claude under Jason's delegation of 2026-12-30, which he can overrule, and the build made a few more, also Claude's, in section 5 below) | PI17, ADR 0028 |
| PI16-F1 | Remove the mark that came before payments (planned with PI16) | P2; priority proposed, not set by Jason | not started (once no rollback to the release before PI16 PR A is possible and no tab of it is open, after PR B: remove `POST /orders/{id}/mark-paid`, `paid` from the body of a delivery and `paid` and `paidAt` from the wire. The columns `sales_order.paid`, `sales_order.paid_at` and `order_event.paid` stay for good: they are the record of what was marked, and `Receivables` goes on reading the first) | PI16 |
| PI9-F1 | Remove the columns and triggers kept for the release before units (found while planning PI9) | P2; priority proposed, not set by Jason | not started (after PI11, once no rollback to a release that reads them is possible: `product.unit` and the lines' `unit`, `VARCHAR(4)`, `product.price` and `product_tier_price`. PI10 PR A stopped writing them, and its V20 dropped the triggers `business_seed_units`, `product_fill_unit`, `line_fill_item`, `product_has_base`, `product_copy_base` and `tier_price_mirror` with their functions, `county_seed_units` and `county_base_selling_unit` among them. `unit.code` is still written for a new business's three units and no longer read. This item drops the columns and the table, a contract migration under ADR 0009) | PI11 |
| PI15-F1 | Remove what branches keep for the releases around them (planned with PI15) | P2; priority proposed, not set by Jason | not started (once no rollback to the release of PI15 PR A is possible: drop `business.cutoff` and `business.delivery_days`, which are written and no longer read, a contract migration under ADR 0009; and make `branchId` required on `POST /resellers`, `POST /imports/resellers`, `POST /production-runs` and `POST /purchase-orders`) | PI15 |
| PI10-F1 | The reseller's page does not break a long word in a product's name or a variant's label, so a phone scrolls sideways (found in the PI10 PR B final review) | P2; priority proposed, not set by Jason | built as SF2: merged, county #56 (`docs/superpowers/plans/2026-12-30-long-words-on-phones.md`; `web/lib/order-page/styles.ts` had no `overflow-wrap`; a name of 40 W's in a `.row` made a page of 390 px 776 px wide. Names could already do this before PI10; labels, up to 40 characters, are one more way. Words of ordinary length wrap. The page's body now has `overflow-wrap: anywhere`; its tables do not: they break between words, and a name's word wider than its share of the screen or a unit's word wider than its column breaks too, never an amount, which keeps the amounts inside the card at 390 px; one still too wide scrolls inside its card. Web only) | — |
| SF2 | A long word does not make the reseller's page scroll sideways, and small leftovers | P2; priority proposed, not set by Jason | merged: county #56 (`docs/superpowers/plans/2026-12-30-long-words-on-phones.md`; no migration, no OpenAPI change. The reseller's page breaks a word too long for it, in a table only a name's word wider than its share of the screen or a unit's word wider than its column and never an amount, and a table that is still too wide scrolls inside its card (PI10-F1); the dashboard's screens needed no change, its printed production run breaks such a product name too. `web/e2e-real/units.spec.ts` finds the g row by its exact name. The comments of `Quotes` and `StockGate` and both places in `api/README.md` say the same of what an acceptance locks. The rows of W7 and PI11 say that they are merged. The plan's sections 6 and 8 list the decisions made by Claude under Jason's delegation of 2026-12-30, which he can overrule) | — |
| SF3 | A price and what is already ordered are two lines of the price list: a product with one orderable row read "₱120.0010 pack already ordered" (a defect reported on 2026-12-30) | P2; priority proposed, not set by Jason | merged: county #59 (`docs/superpowers/plans/2026-12-30-price-list-lines.md`; one pull request, stacked on `ui5-logo`; web only: no migration and no OpenAPI change. One rule of `web/lib/order-page/styles.ts` gives each small text of a row a line of its own, as a product with several rows already had. The delivery banner had the same defect on a day with ordering hours, "...go to the next delivery day.Order by 5:00 PM today.", and gets the same rule. The plan's section 6 lists the decisions made by Claude under Jason's delegation of 2026-12-30, which he can overrule) | SF2 (the same stylesheet), UI5 (the base) |
| SF4 | Small leftovers found while increments 12 to 15 were built and reviewed | P3; priority proposed, not set by Jason | not started: (1) "Add a branch" pressed again after a lost answer says that the name is taken, although the branch was added; (2) one receipt key used for two purchase orders at the same moment answers the second with the general "A record with those details already exists" instead of "Idempotency key already used"; (3) goods received into a lot by hand on Stock (`POST /stock/{variantId}/lots`), or a sort, sent again after the owner corrected that lot answers 409 instead of what was saved; (4) `lotName` keeps characters that turn the direction of text, which `purchaseText` leaves out; (5) names of products, units, resellers, tiers and suppliers may be made of invisible spaces alone; (6) `unitFailure` and `sellingUnitFailure` compare the API's sentences with copies of them | — |
| SF5 | A migration that takes `reseller` for itself before `sales_order` deadlocks with a confirm in flight (found while V30 was tested) | P3; priority proposed, not set by Jason | noted, nothing to build now: `V27__branches.sql` and `V28__branch_keys.sql` start with such a `LOCK TABLE`, and a confirm, a cancellation or a delivery holds its order and then reads its reseller. A test run once with each file ended in "deadlock detected". The file that loses has changed nothing and runs again when the pod restarts; a request that loses is an error once. The files are never edited: `deploy/README.md` says to roll them out when nobody is working on orders. A later migration that needs `sales_order` for itself takes it first and by itself, as V30 does, and is held against a confirm in a test, as `PaymentMigrationTest` does | — |
| SF6 | An order link that the API answers 400 shows the page for a server that is down, not the one for a link that no longer works (found while Quarkus 3.40.2.1 was taken in) | P3; priority proposed, not set by Jason | not started: since that version Quarkus itself answers 400 to an address with a backslash or a NUL in it, before any code of county's. `web/lib/order-page/handlers.ts` takes only a 404 for a link that is not active, so a link that was mangled so gets the 503 page and "try again", which never helps. No such link was ever issued: tokens hold neither character | — |
| SF7 | The list and the count of notifications, and the daily limit of email, read more rows each year (found while PI19 was built) | P3; priority proposed, not set by Jason | not started: `NotificationLists` keeps 30 days by `at` but walks by id, so for a member who never marks anything as read the two slow down with years of rows, and `EmailDays` walks the same way, once for each event, for the counts of SF8: a reseller's events of one day and the emails of its business. A later migration can add an index on `notification (tenant_id, at)`. The limit of texts has its index, on `sms_message (reseller_id, at)` | PI19 |
| SF8 | A limit of the emails a business can make in a day (found in the last review of PI19 PR B) | P2; priority proposed, not set by Jason | merged: county #80 (`docs/superpowers/plans/2027-01-02-email-limit-per-business.md`; one pull request, API only; no migration, no OpenAPI change, no setting. The events of a business make at most 100 emails in a Manila day and those of one reseller at most 50 of them, beside the 10 events a day of PI19; an event goes to all who want it or to none, and what makes none stays in the list. `NotificationRules.makesEmail` has the rule and `EmailDays` the counts. Not closed: a stranger who signs up many businesses has 100 a day for each, two resellers together can use up a business's day, and so can one where all 51 members want email. The plan's section 6 lists the decisions made by Claude under Jason's delegation of 2026-12-30, which he can overrule) | PI19 |
| SF9 | A member who is signed out and follows the link of an email to `/notifications` lands on Orders after signing in (found while PI19 was built) | P3; priority proposed, not set by Jason | not started: the same holds for every address of the dashboard. `web/proxy.ts` sends a signed-out visitor to `/` without the address that was asked for, and `web/app/page.tsx` signs in with `redirectTo: "/orders"`. Whoever builds it takes only an address of the dashboard's own, never one of another site | PI19 |
| SF10 | A read that started before a press can undo on the screen what the press showed (found in the final review of PI19 PR E) | P3; priority proposed, not set by Jason | not started: what was saved is saved, and the next read shows it. Two places: a row on Resellers after Turn on texts, Stop texts, Block, Unblock or a new link (`replace` in `web/app/(dashboard)/resellers/page.tsx`), and the PayMongo account on Settings after Connect, Replace key or Disconnect (`online-payments-section.tsx`). Both show the answer to the press and do not read again, so a slower answer to a read from before it, such as the one a page opened again starts, puts the old state back. For Turn on texts the row then reads off while texts are on. The account for texts is read again after each press, which drops the earlier read (`saved` in `text-messages-section.tsx`). Whoever builds it does the same here, with a story for each place like "texts: an answer read before ..." | PI19, PI17 |
| SF11 | A refusal that comes after its question was closed, or after its page was left, is not said when it comes (found in the final review of PI19 PR E) | P3; priority proposed, not set by Jason | not started: the same in both sections of Settings, `text-messages-section.tsx` and `online-payments-section.tsx`. Who closes the question of Disconnect with Escape while it is being saved is told nothing if it is then refused: the refusal is set in the closed dialog and cleared when it opens again, and the screen reads "Connected since...", which is true. Who leaves the page while Connect is being saved reads its refusal only on coming back; the comment in `online-payments-section.tsx` says that nothing said of a key stays. The key is gone either way. A toast is one answer to both | PI19, PI17 |
| PI10-F2 | Saving a variant from a stale tab replaces both its fields: a rename sends the `active` that tab last read, and the switch sends its label, so either can undo a change made meanwhile in another tab (found in the PI10 PR B final review) | P2; priority proposed, not set by Jason | open (`variantEdit` in `web/lib/dashboard/variant-form.ts` fills in the field not changed, because `PUT /products/{id}/variants/{variantId}` takes the whole variant and `Variants.update` checks no version; the audit log shows both changes. A product's row is saved the same way, by `productBody` in `web/lib/dashboard/product-form.ts`. Whether to refuse a stale save, or to let a save send only what changed, is not decided; either changes the API's contract) | — |
| PI5-F1 | The order history names who changed an order by display name alone, so a staff member who takes the owner's name in their Google account reads as the owner there (found in the PI6 final review) | P1; priority proposed, not set by Jason | open (`web/lib/dashboard/orders.ts`, the `by` of an order event, shows `actorName` and uses `actorRole` only when there is no name; the API already sends the computed role to the owner. Fix as PI6 did for the Audit log: the role beside every name, with a unit test that a staff member named as the owner, or `Owner`, never reads as the owner, and drop the name's bidi controls (U+061C, U+200E, U+200F, U+202A to U+202E, U+2066 to U+2069) as PI6's `auditActor` does, so a name ending in U+202E cannot reverse the role after it. Web only) | — |
| LOG1 | A rejected SQL statement wrote a reseller's mobile number into the log (found by the final review of county #39) | P0; priority proposed, not set by Jason | done (`docs/superpowers/plans/2026-12-12-sql-error-logging.md`; `application.properties` also silences `org.hibernate.orm.jdbc.error`, the logger name Hibernate 7 raises the rejected statement under — the existing line names the class, and a logger name is not a class location; `PersonalDataLoggingTest` fails if a mobile number reaches any log record; no migration, no entity and no OpenAPI change) | — |
| E2E1 | The fake API judged a quote's last day by the real date, so the fake-API end to end tier has been red on `main` since 2026-12-21 (found by the H3 build) | P0; priority proposed, not set by Jason | done: merged with H3, county #43 (`docs/superpowers/plans/2026-12-23-fake-api-quote-clock.md`; `manilaToday()` in `web/e2e/fake-api.mjs` read `Date.now()`, so a test that pinned the clock with `POST /__now` still had a new quote's `expiresOn` and a sent quote's expiry judged by the real date, and "the other readers see past the first page" got a 422 for its quote that expires on 2026-12-20; it now reads `clockNow()`, as the delivery date and the ordering hours do; tests are the two `quote clock:` tests in `web/e2e/demo.spec.ts`, pinned in 2099 so they do not go stale; web tests only: no API, migration, OpenAPI, page or `web/lib` change; stacked on `h3-rollback-starts` and published with it) | — |

`P0` = breaks the v1 promise or forces a data rewrite. `P1` = next slice. `P2` = explicit ceiling; do not
start without a named customer.

`V<next>` is the next free Flyway version on `main` when your PR is opened; check
`api/src/main/resources/db/migration/` and renumber if another PR merged first. Never reuse or reorder a
merged version.

ADR 0014 in `county-architecture` (accepted 2026-11-26) lifts the v1 scope freeze for five Beyond-v1
features in this order: price tiers, quotes, receive-with-discrepancy, MOQ + order windows, payment links.
W10 is the first of them. The other four are specified in the architecture repository's Beyond-v1 build
plan, not in this queue.

ADR 0020 (accepted 2026-12-01) widens the scope to Itemcount parity for the wholesale back office: 20
increments in phases 0 to 4, in the order of the architecture repository's
`design/2026-12-01-itemcount-parity-roadmap.md`. Phase 5 (POS, HRIS, marketplace and accounting sync,
franchise groups) is not accepted. Each increment gets a `PI<n>` row on this board when it is planned; UI1 is
increment 3, W6 increment 4, W9 increment 7, W8 increment 10, W7 increment 11. An increment that depends on an
open `PD` decision (§5) does not start until it is answered. Since ADR 0021 (2026-12-03) none is open.

Feature 3, receive-with-discrepancy, is built, API and web: a delivered order takes one short-delivery
report from the reseller (on their order link, no JavaScript needed) or the owner (on the order detail),
which the other party approves or declines; the owner's open reports are listed under Delivery reports.
The plan is `docs/superpowers/plans/2026-11-28-short-delivery-reports.md`; the API rules are in
`api/README.md`. A report has no money effect: the order never changes.

---

## 4. Work items

Each item lists **what to change**, **which tests to write first**, and **when it is done**. Use the exact
file names so parallel agents do not collide.

### W1 — Widen quantities and introduce units  *(P0, D2 decided: ADR 0017)*

**Why.** `order_line.quantity INTEGER CHECK (1..9999)` plus `product.unit IN ('pack','kg','pc')` cannot
express `1.5 kg`. A wholesaler of rice, meat or produce takes fractional orders. Itemcount models a
`MeasurementUnit` with conversions and keeps cost/selling units separately (`viewer.items.costMeasurementUnitId`,
`wacCostMeasurementUnitId`) — evidence that the unit is data, not an enum.

**Schema** — new migration `api/src/main/resources/db/migration/V<next>__fractional_quantities.sql`
- `order_line.quantity` → `NUMERIC(12,3)` with `CHECK (quantity > 0 AND quantity <= 9999)`.
- `product.unit` stays a label for compatibility; add `measurement_unit(id, tenant_id, code, label)` seeded
  with `pack`, `kg`, `pc` per tenant, and `product.measurement_unit_id` nullable FK backfilled from `unit`.
- Do **not** drop `product.unit` in this migration; deprecate it in a later one after W8.

**Code**
- `Inputs.Line.quantity`: `BigDecimal` with `@DecimalMin("0.001") @Digits(integer = 8, fraction = 3)`.
- `Money.line(BigDecimal price, BigDecimal quantity)`: multiply, then apply the rounding rule from **D2**;
  keep the `MAXIMUM` guard. Update the class comment — it currently promises exactness that fractions break.
- `Views.OrderLine.quantity`, `Views.ProductionLine.quantity`: `BigDecimal`; production run uses
  `sum(l.quantity)` (already SQL), which now yields numeric.
- `Views.CatalogProduct`, `Views.Product`: expose the unit code as today.

**Tests to write first**
- `domain/MoneyTest`: `120.00 × 1.5 = 180.00`; `120.00 × 0.333` follows D2 exactly; overflow rejected;
  three-decimal quantity accepted; four decimals rejected.
- `api/OrderingApiTest`: an order with `quantity: 1.5` round-trips through place/get/confirm and the
  production run sums to `1.5`.
- `api/IsolationApiTest`: fractional order from tenant A never appears in tenant B's production run.
- `api/ConcurrentOrderingTest`: two fractional orders for the same product still number sequentially.

**Done when** `./gradlew build` passes, `verifyOpenApi` shows only the intended diff, and a manual
`POST /api/order/{token}/orders` with `{"quantity":1.5}` returns `201` and a `line total` of `price × 1.5`.

**Do not** change `order_line.price` or `total` scale, and do not make `quantity` nullable.

**As built.** V7 widened `order_line.quantity` and `quote_line.quantity` to `NUMERIC(7,3)` (four integer
digits is the rule, so the column enforces it) with the 0..9999 check. Only `kg` products take a fraction.
The `measurement_unit` table and `product.measurement_unit_id` above were left out: no endpoint manages
units and ADR 0017 does not ask for them, so `product.unit` stayed the unit. PI9 builds them as the
`unit` table and `product.unit_id` (V18; `docs/superpowers/plans/2026-12-24-units-and-conversions.md`), and the
fraction rule moves from the code `kg` to the unit's own `fractional`.

### W2 — Harden the public order surface  *(P0, D3 decided: ADR 0018; done)*

**Why.** `POST /api/order/{token}/orders` is the only unauthenticated write, and a link forwarded once
worked forever. ADR 0018 gives a link a 90-day life. Rate limiting is not part of this item and not in the
API: it is a Cloudflare rule on `/api/order/*` (Jason, 2026-11-26; `CLAUDE.md`; deployment spec sections 5
and 11), and unknown, blocked and expired tokens are all the same 404, so probing a token learns nothing.
There is no captcha (the reseller's page has no JavaScript, and that needs a product decision) and no
per-token cap on orders.

**As built.** `V9__reseller_link_expiry.sql` adds `reseller.token_expires_at TIMESTAMPTZ NOT NULL DEFAULT
(now() + interval '90 days')`, which backfills existing links to 90 days from the migration and keeps
inserts by the previous release working. The lifetime is the constant `domain/ResellerLink.LIFETIME`, not a
setting. `persistence/ResellerLinks` is the one lookup for every `/api/order/{token}` operation: it refuses
a malformed, unknown, blocked or expired token with the same `404 Not found`, and `Orders`, `OrderActions`,
`Quotes` and `Discrepancies` use nothing else. Creating a reseller and `POST /resellers/{id}/reissue-link`
issue a new token and a new 90 days; using a link, unblocking and editing never change the expiry, and no
request carries it. `ResellerView.linkExpiresAt` shows it. The resellers page shows when each link expires,
marks an expired one and offers "Reissue link". The reseller endpoints moved out of `Owners` and
`OwnerResource` into `Resellers` and `OwnerResellerResource`, one method per action.

**Tests.** `domain/ResellerLinkTest`, `api/ResellerLinkSchemaTest`, `api/ResellerLinkApiTest` (which walks
every operation under `/api/order/{token}` in the contract and expects 404 for an expired link, so a new
reseller endpoint that skips the lookup fails it), `api/IsolationApiTest`, `web/lib/dashboard/resellers.test.ts`
and the link-expiry test in `web/e2e/demo.spec.ts`.

**Do not** add a rate limiter, a captcha or an order cap to the API without a new decision. Owners must
reissue every link every 90 days; the dashboard is the only reminder.

### W3 — `order_event`: actor-level history  *(P0)*

**Why.** Spec §3.4 promises "a history of status changes with timestamps"; the schema stores four
`*_at` columns and no actor. `OrderRules.Actor` already exists and is discarded. Roles (P2) are unsafe
without this.

**Schema** — `V<next>__order_events.sql`
```
order_event(id, tenant_id, order_id, at TIMESTAMPTZ, actor_type TEXT CHECK IN ('owner','reseller'),
            actor_user_id BIGINT NULL, actor_reseller_id BIGINT NULL, from_status TEXT, to_status TEXT,
            reason TEXT NULL)
```
Index `(tenant_id, order_id, at)`. No backfill from timestamps — leave history empty before W3 and say so
in the response.

**Code**
- `Orders.transition(...)` writes exactly one row in the same transaction, including the reseller-cancel path.
- `Views.Order` gains `List<Views.OrderEvent> events`; `GET /api/orders/{id}` and
  `GET /api/order/{token}/orders/{id}` include it (reseller sees their own events only).
- If a transition is rejected, **no** event row is written.

**Tests to write first**
- `api/OrderingApiTest`: confirm/deliver/mark-paid produce three events with the owner's user id.
- `api/ResellerApiTest` (new): reseller cancel records `actor_type=reseller` and their reseller id.
- `api/IsolationApiTest`: tenant B cannot see tenant A's events.
- A rejected transition (e.g. deliver a placed order) writes no row.

**Done when** `order_detail` can render history from the API alone, with actor names.

### W4 — Rename `purchase_order` → `sales_order`  *(P0, D1 decided: ADR 0016)*

**Why.** county's `purchase_order` is the reseller's order **to** the wholesaler — Itemcount's `SalesOrder`.
In accounting, a purchase order is what the business buys from a supplier (Itemcount: `PurchaseOrder`,
`supplier`, `sourcing`). When county adds sourcing, the name will mean the opposite thing.

**Schema** — `V<next>__rename_purchase_order.sql`
`ALTER TABLE purchase_order RENAME TO sales_order;` plus renamed constraints/indexes
(`sales_order_number_key`, `sales_order_delivery_idx`, `sales_order_reseller_recent_idx`) and the FK from
`order_line`. Keep the Java entity name (`PurchaseOrder.java`) **or** rename it in the same PR — either is
fine, but do not leave the two disagreeing; state the choice in the PR.

**Tests.** No behaviour change: the existing suite must pass untouched. Add one migration-level assertion in
`api/OpenApiContractTest` or a new `SchemaNamingTest` that `to_regclass('sales_order')` is present and
`purchase_order` is absent.

**Done when** `grep -ri purchase_order api/src` returns only intentional hits (e.g. an ADR reference).

### W5 — Web UI  *(P0, after W3)*

**Why.** `web/` is a stub; nothing validates the v1 spec end to end. Read `web/AGENTS.md` first — Next 16
differs from older App Router conventions, and the guidance file must not be reverted.

**Screens (from spec §3.1–3.6, §4.1–4.3)**
1. `/signin` — Auth.js Google; forward the **ID token** (not an access token) to the API.
2. `/setup` — business name, cut-off, delivery days.
3. `/orders` — date picker, status chips, summary line, row actions, 30 s refresh, stale-status message.
4. `/orders/[id]` — lines, note, paid, **event history (W3)**.
5. `/products`, `/resellers`, `/production-run`, `/settings`.
6. `/order/[token]` — public, server-rendered, **works with JavaScript disabled**.

**Constraints**
- Reseller page: no client JS required, no third-party scripts, `Referrer-Policy: no-referrer`,
  `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, CSP with `script-src 'self'` at most.
  Itemcount's customer-facing pages load GA4/GTM/PostHog — do not reproduce that on a token-bearing URL.
- Owner pages may be client components, but keep the session in an `HttpOnly` cookie. Do **not** copy
  Itemcount's `localStorage["auth-token"]` + `Authorization: Bearer` pattern.
- Every action must handle the stale-status case with the exact copy from spec §3.4.

**Tests to write first**
- `web/e2e/smoke.spec.ts` extended: reseller flow with `javaScriptEnabled: false` (Playwright context):
  open link → enter quantities → place → see confirmation → cancel a placed order.
- `web/app/order/[token]/route.test.ts`-style unit test asserting the security headers (or a Playwright
  response assertion).
- One owner-flow e2e with a seeded tenant (test-only API token path already used by `LocalOidcServer`).

**Done when** `npm run lint && npm test && npm run build && npm run e2e` pass, and the reseller e2e runs
with JS disabled.

### W6 — Pagination  *(P1)*

**Why.** `Orders.list(subject, date, status)` returns a `List` with no limit; `/products` and `/resellers`
return every row. Fine at 10 resellers, not at 300. Itemcount uses explicit pagination inputs everywhere
(`CommonPaginationInput`, `ItemPaginationInput`) — the lesson is to make it explicit and typed.

**API** — keyset (not offset): `?limit=` (default 50, max 200), `?after=` an opaque cursor and `?q=` a name
search. Response gains `{"items":[…],"nextCursor":null|"…"}`; this changes `Views` — update the contract.
As built in PI4: products are ordered active first, then by id, and the cursor
carries `(active, id)`; resellers by `(lower(name), id)` with the database's own `lower()`; in PI4 PR B orders come
placed, confirmed, delivered, cancelled (the order of `OrderRules.Status`) and then newest number first, so the
cursor carries `(status, number)` rather than `(placed_at, id)`, and quotes come newest number first (cursor
`(number)`). `q` on both is a case-insensitive substring of the reseller's name or the exact number. The status
chips, the summary line, the navigation count, the default delivery date and the Production run footer read
`GET /orders/counts` and `GET /quotes/counts`, not a list. A bad `limit`, `after` or `q` is refused, not clamped, as a `422` with the
problem shape's `errors` map keyed by the parameter name (not a `400`). These choices were decided by Claude
under Jason's delegation (plan `docs/superpowers/plans/2026-12-03-search-and-pagination.md`, section 6), not
answered by Jason; he can overturn them.

**Tests to write first.** Boundary: 0 rows, exactly `limit`, `limit+1`; cursor stability when a row is
inserted between pages; no duplicates; invalid cursor → `422` on `after` with the existing problem shape;
tenant isolation unaffected (a cursor holds no tenant, so a forged one only moves the caller within their
own rows).

**Done when** `verifyOpenApi` diff is intentional and the web lists use the cursor rather than slicing in
memory.

### W7 — Minimal stock  *(P1, after W1)*

**Why.** The price list promises goods; without any stock notion the owner discovers overselling after
printing the run. Full lots/expiry is not needed — a number is.

**Schema** — `product.stock_on_hand NUMERIC(12,3) NULL` (`NULL` = not tracked).
**Code** — decrement inside the existing confirm transaction, under the **existing lock order** (products by
ascending id — already required by `api/README.md`); if any line exceeds available stock, reject the confirm
with the current problem shape and write nothing.
**Tests to write first** — `ProductOrderingConcurrencyTest` extended: two confirms racing for the last unit,
exactly one succeeds; untracked (`NULL`) products are unaffected; cancel does not restore stock (state that
decision in the PR; restoring is a separate item).

**As built.** PI11 follows ADR 0021's PD6 and ADR 0023 instead of this sketch: tracking is switched on per product and the
count is per variant, in `stock_level`, with every change in `stock_movement`; an order commits stock when it is placed, delivery
lowers what is on hand, cancelling releases it and confirming changes nothing. PR B refuses an order, or the
acceptance of a quote, above what is available, naming its short lines.

### W8 — Product variants  *(P1, after W7)*

Only with a named customer. Preferred shape: `product_variant(id, tenant_id, product_id, label, price)`, not
a second product row — Itemcount's `Product→Variant→VariantOption` is the reference. Every list and the
production run must group by variant, and `order_line` must snapshot `variant_label`.

**Accepted since.** ADR 0020 took variants as parity increment 10 without the condition of a named customer, and before stock (W7),
so PI10 follows the ADR. Its plan keeps a price on each selling unit of a variant, not on the variant.

### W9 — Delivery calendar depth  *(P2)*

Current rule is a weekday set plus one cut-off (`DeliveryDates.compute`). Real needs: holiday/blackout dates,
per-reseller delivery day, per-day cut-off. Itemcount reference for shape only: `UpdateRestrictedDayOfWeek`,
`UpdateFrequencyRoutes`, `deliveryStatus`. Do not start without a customer.

**As built (PI7, county #45).** `V16__delivery_calendar.sql` adds `delivery_blackout` (a date and an owner-only note per
business, today to two years ahead), `cutoff_override` (a weekday's own cut-off) and `reseller.delivery_days`. One rule,
`domain/DeliveryCalendar`, read through `persistence/DeliverySchedule`, dates every order, quote and preview: that weekday's
cut-off, else the business's; then the first of the reseller's days that the business delivers on (the business's days when
the reseller has none, or none in common) that is not a day without delivery. Orders already dated keep their date; a day
without delivery stops delivery, not ordering. All five operations are owner only and the four saves are in the audit log.
Not built: a yearly repeat, a holiday list, a cut-off for one date, routes and delivery frequency.

### W10 — Per-reseller pricing  *(P1, accepted by ADR 0014)*

Was deferred by spec §12; ADR 0014 lifts that. Built in county #4: `price_tier`, `product_tier_price` and
`reseller.price_tier_id`, resolved per line at placement and frozen on `order_line` like the base price.
Resellers on a deactivated tier keep its prices until reassigned (owner decision, 2026-11-26). Its
`price_tier` lock is the first entry in the ADR 0015 list in `api/README.md`. Itemcount reference: `itemPricingOption`, cascade pricing, `RistrictedPrice`.

---

## 5. Decision register (a human must answer before the item starts)

| ID | Decision | Answer (Jason, 2026-11-26) | Record |
|---|---|---|---|
| D1 | Rename `purchase_order` to `sales_order`? | Yes: one migration, no data change, Java names follow in the same PR | ADR 0016 |
| D2 | Rounding rule when quantity has three decimals | `HALF_UP` to centavos per line; order total = sum of rounded lines | ADR 0017 |
| D3 | Reseller link lifetime | 90 days; reissue gives a new token and a new 90 days; expired behaves exactly like blocked | ADR 0018 |
| D4 | BIR/receipts stance | No receipts, TIN, series or VAT flag while payment is a flag | ADR 0019 |

Parity decisions (ADR 0020). PD1 and PD9 are Jason's own answers. Jason delegated the rest on 2026-12-03
("use context.dev to help research to decide on your own"); Claude decided them in ADR 0021, with the
evidence in `county-architecture/research/2026-12-03-parity-decisions-research.md`. Jason accepted them the
same day ("merge them, lets not place a paywall for now") and can overturn any of them before its increment
starts. Nothing waits on anyone outside the project; increment 18 is parked by PD2. An answer here unblocks the decision, not the ADR that increments 5, 11,
15, 16, 18, 19 and 20 each still need before their code merges:

| ID | Decision | Answer | Blocks increment |
|---|---|---|---|
| PD1 | How far parity reaches | Phases 0 to 4; phase 5 after phase 3 ships (Jason, 2026-12-01) | — |
| PD2 | Issue BIR invoices; VAT registration; what registration county needs | No (Claude, 2026-12-03, ADR 0021): ADR 0019 stands; county generates no invoice or receipt, and every document that shows money is supplementary and carries "THIS DOCUMENT IS NOT VALID FOR CLAIM OF INPUT TAX"; increment 18 is parked, because issuing invoices needs BIR accreditation of county as an electronic invoicing provider, which only Jason reopens | 18 (parked) |
| PD3 | Payment provider, merchant account, fees | PayMongo (Claude, 2026-12-03, ADR 0021): each wholesaler opens its own PayMongo account and enters its own key and webhook secret in county; county never receives or holds money, adds no charge, and does not use PayMongo's platform product; the wholesaler pays PayMongo's fee; QR Ph is offered first; the stored key is a per-tenant secret | 17 |
| PD4 | Pay before delivery (loosens mark-paid) | Allowed, never required (Claude, 2026-12-03, ADR 0021; no paywall is Jason's, 2026-12-03): a payment can be recorded on any order that is not cancelled, and placing, confirming and delivering never wait on one; a cancelled order's payments stay as the reseller's credit until a refund is recorded. Built in the API by PI16 PR A: a cancellation writes nothing about a payment, whose lines on that order stop counting and are credit. PI16 PR C uses that credit for another order; there is no refund yet | 16 |
| PD5 | Roles; Google-only sign-in for staff | Owner and staff, Google only (Claude, 2026-12-03, ADR 0021): staff do orders, quotes, the production run, delivery reports and reseller links; only the owner changes prices, tiers, settings and staff, and reads the audit log | 5 |
| PD6 | Stock taken at confirm or delivery; oversell; restore on cancel | Committed at placement, on hand lowered at delivery (Claude, 2026-12-03, ADR 0021): tracking is switched on per product; an order line above what is available is refused at placement; cancel releases; confirm changes no stock | 11 |
| PD7 | Per-branch cut-off, delivery days, stock; reseller in one branch | Yes to all (Claude, 2026-12-03, ADR 0021): every business starts with one branch and sees no branch screens until it has two. Built and merged: PI15 PR A has everything per branch behind one branch, PR B the second branch, its screens and the move of a reseller, PR C the transfers of stock between two | 15 |
| PD8 | SMS gateway, who pays, consent | The wholesaler's own Semaphore account, paid by the wholesaler (Claude, 2026-12-03, ADR 0021): no link, token or shortened URL in any text, because Philippine telcos block them; order facts only, never promotion, so no consent is needed; an on/off switch per reseller, off by default, with who changed it and when; 07:00 to 21:00 Manila time only | 19 (SMS part) |
| PD9 | Minimum order per order or per reseller per delivery date | Per reseller per delivery date: a reseller meets a product's minimum with the total of all their non-cancelled orders for that delivery date (Itemcount's `moqTallyTotalOfSameDeliveryDate`), not per single order (Jason, 2026-12-02). No peso minimum per reseller per delivery date for now (Jason, "Not now", 2026-12-02) | — |
| PD10 | Server-sent live updates instead of polling | Yes (Claude, 2026-12-03, ADR 0021): a refresh signal only, dashboard only; the 30 second poll stays as the fallback; a comment line about every 15 seconds; nothing beyond Postgres | 20 |
| PD11 | Keep account-free reseller links (ADR 0003) | Keep them (Claude, 2026-12-03, ADR 0021): increment 5 adds accounts for a wholesaler's staff only | 5 |

PD6 is worked out by ADR 0023, accepted. Its answers of 2026-12-24, given by Claude on Jason's behalf at his
request: a refusal says how much is left; a placed order holds its goods until it is delivered or cancelled; staff may write
goods off; approving a delivery report returns nothing to stock; low is at or under the reorder point. Open for Jason, and not in
the way of the build: whether Stock gets a navigation link of its own. PI12 PR B gives it one in the place of Price tiers, which an owner opens from Products;
that was decided by Claude under Jason's delegation of 2026-12-30, and he can overrule it.

Lots and expiry are worked out by ADR 0025, merged in `county-architecture` (#13; its own status line says it becomes accepted when merged). It changes ADR 0023
where that says that there are no lots, what is available, that a delivery is one movement for each variant, and that stock tracking can
always stop. Its answers of 2026-12-30 are Claude's, under Jason's delegation of that day; what is open for him is in section 6 of the plan.
One thing is left for the next item with a migration, or a later ADR: a receipt or a sort sent again after its lot was corrected is a 409, not the
replay ADR 0025 has for a request sent twice (section 10, 2 of the plan).

Recipes (PI13) have no ADR of their own: ADR 0020 accepts the increment and ADR 0023 has the stock they read. The 36 decisions in section 6 of the plan
(`docs/superpowers/plans/2026-12-30-recipes.md`) are Claude's, under Jason's delegation of 2026-12-30, and so are these three of the build of PR A. He can overrule any of them:

- `RecipeRules` refuses a quantity above 1,000,000,000,000,000,000, so that a number written as `1e400` is never expanded. No order comes near it. Overrule by raising the bound.
- A row of the production run whose lines took fractions where the unit now does not, or the other way round, counts for no recipe and shows no stock, because its quantity
  is in another unit than theirs. The screen names what is not counted. Overrule by counting it in the unit of today.
- A recipe can be saved for a variant that is retired and for one of a product that is inactive, so that it can be written before the goods are on sale again. Overrule by refusing
  either save as a line's ingredient is.

The build of PR B made these, Claude's too, under the same delegation:

- A quantity somebody typed as used stays when the quantity made is typed after it, because a scale said it and the recipe did not. Overrule by filling every line again.
- "Make something else" offers every variant in use, with a recipe or without, because a run needs none. Overrule by listing only what has one.
- A run opens in place of the day at `/production-run?made=<id>`, not in a dialog over it, so that a link to it from a lot needs no day. Overrule by showing it over the day.
- "Made" is under the product's name, the one cell in view on a phone whatever the row holds. Overrule by a column of its own.
- A lot refused where the form shows no fields for one (lots were turned on while it was open) is said under the form. Overrule by reading the form anew.
- The year 0000 is refused in the dates of a request body that go by a day (a lot's expiry, and a run's and its day), because PostgreSQL has none and the run sent again would not be the one stored. No date anybody means is touched.

Open for Jason, and not in the way of the build: whether a count is enough to undo a production run (it mends the stock, and
the day still says "made 96 of 96" with 0 left when 60 were made); whether finished goods on hand come off what is to make; whether the cap of 50
lots gives way for production; what a batch that is a total loss is recorded as; whether a second variant of a product that is not for sale can be made without a price; whether
staff read every recipe; and whether an ingredient that is itself sold, which ADR 0023 does not describe, needs an ADR.

Suppliers and purchase orders (PI14) have no ADR of their own: ADR 0020 accepts the increment. The 32 decisions in section 6 of the plan
(`docs/superpowers/plans/2026-12-30-suppliers-and-purchase-orders.md`) are Claude's, under Jason's delegation of 2026-12-30, and so are these of the build of PR A. He can overrule any of them:

- An empty `mobile` or `email` of a supplier is refused; none is null or left out. Overrule by reading an empty text as none.
- A save of a supplier without `active` keeps its state, as a unit's does. Overrule by requiring it.
- An item never bought of the supplier starts in the product's own unit; another unit it is sold by fills in what it contains, and a change of unit clears the cost, which was of the other
  unit. Overrule by leaving the unit to be chosen.
- A date begun and not finished stops both Save and Order, because the browser reads it as no date. Overrule by saving it as none.
- A draft that is refused for its supplier's retirement says that, not that another window changed it. Overrule by one sentence for every refusal.
- Closing and cancelling are asked first and ordering is not. The form says beside Order that nothing can be changed after it. Overrule by asking there too.
- A new purchase order with nobody to buy of, or with nothing to buy, says what to add first. Overrule by showing the empty form.
- What is copied as text has the number, the dates, from, to, each numbered item with its amount, cost and total, the total and the note, one under the other. Overrule by any other order.
- A purchase order is ordered by the `revision` the screen read, and one that is left out or is no whole number from 1 (1.9, 0) is refused with 422 and "Use the revision that
  was read", because reading 1.9 as 1 would order a draft that nobody was shown. One sentence says all of it, since no person types it. Overrule by a sentence for each reason.
- The Suppliers screen has those in use first and the retired ones after them, each group by name, because an order is written to one in use. The API still lists all by name
  alone, as section 3 of the plan says, so the order is the screen's. Overrule by dropping `sortSuppliers`, or by moving the order into the API.
- A supplier's save that is a conflict says so under the form in the API's own words, a name that is taken included, because only those words tell the two conflicts apart and the
  screen reads no meaning from them. Overrule by having the API name the field, which would put a taken name under Name again.

These are of the build of PR B, also Claude's under the same delegation:

- Receipts are listed the first one first, as goods came in; every other list of the kind has the newest first. Overrule by turning the order in `ReceivingLists`.
- One line of a purchase order comes twice in a receipt only with two lots; the same lot twice is refused on the line. Overrule by adding the two up.
- The form takes one lot for each item, so goods of two lots are two receipts, though the API takes both in one. Overrule by a button that adds a lot to an item.
- Changing the unit in the form keeps the goods and says them in the other unit, and empties the quantity when they are no number of that unit. Overrule by leaving the number as typed.
- More than was ordered is said of all that came of the item, not of this receipt alone. Overrule by saying it of the receipt.
- An item whose stock is not tracked can be received, and the form says that it is not added to stock. Overrule by leaving such items out of the form.
- The history names the supplier and the purchase order as text, with no link, because staff read it too and the purchase order's page is the owner's. Overrule by a link for the owner.
- The owner's page says who closed a purchase order and not who cancelled one, which the Audit log has. Overrule by a line for both.
- The tabs of Stock go on to a second line on a phone, because four do not fit on one, nor five once there are two branches. Overrule by letting them scroll sideways.

Branches (PI15) are worked out by ADR 0024, merged in `county-architecture` (#14). PD7 above is their
decision. The 30 decisions in section 6 of the plan (`docs/superpowers/plans/2026-12-30-branches.md`) are Claude's, under Jason's delegation of 2026-12-30, and so are these of the build, the first six of PR A, the next ten of PR B and the rest of PR C. He can overrule any of them:

- A write that names no branch, or null, is at the first branch, and an empty text is refused, because empty text is a mistake and not a choice. PR B makes the branch required on all but a run and a purchase order. Overrule by requiring it at once.
- Starting to track takes one count for each variant at each branch, not one for each variant, so that a count is always of a place. Overrule by counting the first branch and starting the others at 0.
- The list of open orders that hold a variant has those of every branch, each with its branch, while what is promised of a row is its branch's. Overrule by listing the row's branch alone; PR B adds the filter.
- With two branches open, a day's ingredients and a recipe say that a product is tracked and give no figure. Overrule by adding the branches up.
- A `nextCursor` of `GET /stock` from before the release is refused. The dashboard keeps none between loads, so nobody has to reload: only a load whose pages both releases answer, while the release rolls out, can fail, and the next poll reads the list. Overrule by reading the older form as of the first branch.
- A form on stock acts on the row it was opened on, by variant and branch, already in PR A: its dashboard still runs, in an open tab or after a rollback, once a variant has two rows. Overrule by leaving that to PR B and a reload.
- The sentences about branches, such as "This branch still has resellers: move them to another branch first" and "Choose a branch", are ours: the plan gives the reasons, not the words. Overrule by giving the words.
- A start of tracking takes up to 200 counts, not 20, because 20 variants at 10 branches are 200. Overrule by a lower limit on branches or variants.
- A closed branch starts at 0 when tracking starts, and nobody is asked to count it, because nothing can be there. Overrule by asking for its count too.
- An entry of the audit log for the settings names the branch when it is not the first, because the owner could not tell whose cut-off changed. The plan had it name none. Overrule by leaving the branch out.
- With two branches the business form on Settings is the name alone, without "An order placed now would be delivered on", which would be true of one branch only. Overrule by a preview on each branch's card.
- The delivery calendar on Settings is one form with a select of branches, not one form on each card, because ten of them would make the page very long. Overrule by a calendar for each card.
- The branch is written into the names it belongs to, "Tocino at Cebu" and "Purchase order 12 at Cebu", also in the purchase order list, Expiring and Receiving, and only Stock has a column of its own. Overrule by a column in each list.
- A purchase order on paper does not say which branch the goods go to: a branch has no address, so its name alone may mean nothing to a supplier. Overrule by printing the name.
- With one branch chosen, Production run leaves out the number and the total of the confirmed orders below the table, because the API counted those of every branch until PR C, which shows the chosen branch's.
- After closing down to one open branch, the forms that make something new start on that branch and still show the select. Overrule by always asking.
- An expired lot may be moved, because goods are also gathered in one place to be written off or returned. Overrule by refusing it.
- What open orders hold may be moved: it is promised and not set apart, and the branch is then short, as after goods are written off. Overrule by limiting a transfer to what is available.
- Each refused quantity says what is there and what to do ("Only 12 on hand: count the stock instead", "Only 12 without a lot: move its lots, or count", "Only 3 in this lot: count it instead"), where the plan had one sentence for all three. Overrule by giving the words.
- A lot of another branch than the one the goods leave is refused under its line and is not a 404, because the caller may read that lot. Overrule by a 404.
- The list of transfers is of the whole business and takes no branch, because each one is of two. Overrule by a filter that finds either.
- A lot's page lists the same goods at the other branches also when none is left there and when the branch is closed, because a recall asks where goods went. Overrule by listing only what has stock.
- The orders file has its `Branch` column last, and only while the business has two branches in all, so that a file of a business with one is as it was. Overrule by writing it always.
- The tab Transfers is there with a closed second branch too, for its history, and "Move stock" only while two are open. Overrule by hiding both.

Payments (PI16) are worked out by ADR 0026, merged in `county-architecture`. PD4 above is their
decision. The 27 decisions in section 6 of the plan (`docs/superpowers/plans/2026-12-31-payments.md`) are Claude's, under Jason's delegation of 2026-12-30, and so are these of the build of PR A. He can overrule any of them:

- A payment has no key of its own to the business, only its reseller's, which names the business. With one, V30 and a first sign-in that sets up a business deadlock. Overrule by a later migration that adds it alone.
- A cancelled order reads `unpaid`, and `paid` false, though it owes nothing, because nothing counts as paid for it. Overrule by a fourth state.
- A payment sent again with another note is the same payment, and the first note stands, because the note says nothing about the money. Overrule by comparing it.
- `allocations` must be sent, if only as an empty list, so that a form that forgot it does not turn the whole payment into credit. Overrule by reading none as empty.
- One key sent for two resellers at the same moment answers the second with the general "A record with those details already exists", as SF4 has it for receipts. Overrule with SF4.
- The sentences of the refusals, such as "Order 12 has 300.00 left to pay" where the plan gives them and "This order is of another reseller" where it does not, are ours. Overrule by giving the words.
- A statement lists its payments by day, then as they were recorded, while a reseller's list has the newest first, because the statement's orders go by day too. Overrule by turning the order in `PaymentLists`.

These are of the build of PR B, also Claude's under the same delegation:

- The form asks how it was paid and starts with no answer, because cash as a start would be recorded unread. Overrule by starting it with cash.
- The share of the money follows the amount until a person changes a line, and then stays as typed. Overrule by sharing it again at every change of the amount.
- When a save is refused because an order has moved, the share also follows what is owed now, again until a person changes a line, so that money for an order a colleague has paid goes to the next one that owes and only the rest is credit. Overrule by leaving all of it as credit until a person shares it.
- An order that is paid in full before it goes out is offered "Deliver" alone, because there is nothing to record. Overrule by offering both always.
- "Deliver and record payment" opens no form when the order turns out to be paid by then, for the same reason, and none over a dialog that was opened while the delivery was saved, because what is typed there would be lost: the order's row then offers "Record payment". Overrule by opening it always.
- A payment is voided on the reseller's payments page only, not from an order, because it can be for several. Overrule by a button on the order's page.
- What is behind the form is read again whenever it closes, saved or not, because a save without an answer may have been kept. Overrule by reading only after a save.
- The balance is what is owed less the credit, with both figures under it on the payments page; the list of resellers has the balance alone. Overrule by listing both.
- On the statement what is paid and left stands in two columns in the place of "Paid" or "Unpaid". Overrule by keeping the word beside them.
- The list of resellers kept no last order after a block, an unblock or a new link, because those answers do not have it; it does now, with the balance. This fault was older than PI16.

These are of the build of PR C, also Claude's under the same delegation:

- "Use credit" asks nothing before it acts, because the plan has one button and the money stays for an order of the same reseller. Once used, it comes back only by voiding the payment or cancelling the order. Overrule by a question that names the amount.
- The button says no amount before, because the API works it out when it is pressed; the page shows the credit and what each order owes. Overrule by naming the lower of the two.
- Credit can be used for an order that is not delivered yet, as a payment can. The balance then reads as more owed or less in credit, because it counts what is owed for delivered orders only. Overrule by offering it on delivered orders alone.
- The button is on the reseller's payments page only, where the credit is shown. Overrule by a button on the order's page too.
- The sentences of the refusals, such as "This reseller has no credit" and "Order 12 has nothing left to pay", are ours, because the plan gives none. Overrule by giving the words.
- A line that a use of credit wrote names who used it and when, to the owner and to staff, because it can be somebody else than who recorded the payment it stands under, and the owner has no other way to ask whose act it was (found by the final review). Overrule by naming them to the owner alone.
- After a use the button takes no press until what is owed is read again, because a second press then would be refused and read as if the first had failed. Overrule by enabling it at once.
- A use of credit reads every payment of the reseller with money left and writes a line for each it takes from, with no bound, and a payment lists all its lines, because only a member of the business can make either long, as decision 27 of the plan has it for an order's payments, and a use that stopped at a number would leave an order owing while there is credit. Overrule by a number of payments for each use, with the rest at the next press.
- One key sent for orders of two resellers at the same moment is used for both, once each and with each reseller's own money, because a use can be several lines and no unique key can stand behind it. Overrule by a table of uses with a key.

Online payments (PI17) are worked out by ADR 0027, merged in `county-architecture`. The decisions in section 6 of the plan (`docs/superpowers/plans/2027-01-01-online-payment-links.md`) are Claude's, under Jason's delegation of 2026-12-30, and so are these of the build of PR A. He can overrule any of them:

- The key already stored, sent again, registers a new endpoint when a stored value no longer opens, because "connect again" is what an owner is told then, and they may well have the same key. Overrule by asking for another key.
- A key with a space before or after it is refused, not trimmed, as every other wrong form is. Overrule by trimming it in the form.
- Every failure of PayMongo's but a key it does not accept is one sentence, "PayMongo could not confirm this key. Nothing was changed. Try again.", because the owner can do the same about each. Overrule by a sentence for each.
- The words of the refusals, such as "Online payments are not set up on this server", are ours, because the plan gives only "PayMongo did not accept this key". Overrule by giving the words.
- The deployment is told to get its sealing key only with PR B's release, because the endpoint PR A registers is not answered before. Overrule by releasing A and B as one.

These are of the build of PR B, also Claude's under the same delegation:

- An expiry that PayMongo answers with 200, without saying that the session is expired, is no confirmation: the next press reads the session. It costs a payer one more press, and taking it for one could cost them a second payment. Overrule by taking any 200.
- "This order cannot be paid online" is the refusal of Pay on an order that is not offered, because the plan gives no words. Overrule by giving them.
- `waiting` stays true of an order that can no longer be paid online while its session is open, because only then does the page go on asking for the check that closes it. ADR 0027, Decision 4, says so. Overrule by leaving such a session to "Check now".
- When PayMongo reads a session as still open and then refuses to expire it for a check, the member's check answers 200 with the order as it is: PayMongo did answer, and the next check asks again. Overrule by a 409.
- "Online payments are not connected in this payment's mode" is said before "less than a minute ago" when both hold, because waiting would not help. Overrule by the other order.
- An event that PayMongo signed and that is no JSON is taken with 200 and one log line, as one that names no type is, because sending it again would not mend it. Overrule by 503.
- An address of PayMongo's checkout is refused when it has anything but printable ASCII, on top of the origin and the length. Overrule by dropping that.
- The owner's order shows a test payment (`test_paid`) only while its session is the order's newest, because "nothing was recorded" would otherwise stand for ever beside a real payment made later. Any later session ends it, also one that brought nothing. Overrule by keeping it until a later session brought a payment.
- `payment_session` has an index on the tenant and the order in every state, in `V33` while it is not released, because every opened order reads its newest session and most have none. Overrule by dropping it in a later migration.

These are of the build of PR C, also Claude's under the same delegation:

- "If you have paid, it shows here within a few minutes." is left out on an order that is paid or cancelled, though its session may still be open, because nothing that is paid online would show there as the page then stands. The check is still made, so that the session is closed. This departs from ADR 0027, whose Decision 4 has the page show that a payment is awaited for as long as a session is open. An accepted ADR is not edited, so a later one records this if Jason keeps it. Overrule by showing it always.
- The page a payer comes back to says the same sentence under "To see your order, open the link your supplier sent you.", because an order that is opened at once may not say "Paid" yet. Overrule by dropping it.
- A Pay that fails in a way of its own shows the order with "Online payment is not available right now" and a 503, as when PayMongo is down, because the payer can do the same about each. Overrule by a sentence for each.
- Settings says in our words that there is no account, that this server can keep no key, and that the stored key can no longer be read, because the plan gives words for the modes only. Overrule by giving them.
- "Disconnect" is offered for a key that can no longer be read too, because it would otherwise stay until another is connected. Overrule by offering it only while one is connected.
- A typed key is emptied from its field when the page is left, and stays there after a refusal, so that it can be corrected. What was said of it goes with it. Only a refusal that comes after the page was left is there on return, because nobody has read it yet. Overrule by emptying it always.
- When a check leaves nothing awaited, the order says "No online payment is awaited any more", because the line it was about is gone and the member pressed for an answer. This overrules row C-W3 of the plan, which had such an answer say nothing more, and which was first built and tested so; the plan now says this. Overrule by saying nothing.
- What a check was answered is not said again once its order was left, also when the answer comes after, because the router keeps the page and "just now" would be read hours later. It also goes when the order is read or changed again on the same open page, for example when it is delivered or the form of a payment is closed, because the order may be paid by then. A refusal that comes after such a change is not said either; the button can then be pressed again if a payment is still awaited. The order as it was read last says what is so. Overrule by keeping it with the time of the press.
- In the audit log an account replaced in the same mode reads "Online payments: test mode, connected again", because "test mode → test mode" says nothing and the log does not know whether the key was another. Overrule by giving the words.
- The statement of account lists an online payment as "Other" with PayMongo's reference, because its API answers no more than the method and the plan gives the statement nothing new. Overrule by a field of `StatementPaymentView` in a work item of its own.

Notifications (PI19) are worked out by ADR 0028 in `county-architecture`. The decisions in section 6 of the plan (`docs/superpowers/plans/2027-01-01-notifications.md`) are Claude's, under Jason's delegation of 2026-12-30, and so are these of the build of PR A. He can overrule any of them:

- A declined quote names the branch its reseller orders from at that moment, because a quote has no branch and that one would have delivered it. Overrule by leaving the branch out of it.
- A mark with nothing to read writes nothing and is still 204, because "everything up to now" is true of nothing. Overrule by a 409.
- `upTo` takes any id above 0 and not only one of the business's own, because telling the two apart would say that an id exists elsewhere. Overrule by a 404 for every id that is not in the caller's list.

These are of the build of PR B, also Claude's under the same delegation:

- The email of an accepted quote names the quote and opens its page, not the order it placed, because that is what the member sent and waits for. Overrule by the order's number and page.
- Who was removed and joined again reads that their email is off, although the old "on" is still stored, because no round mails them until they turn it on again. Overrule by deleting the setting with the membership.
- Turning email off works also when the server has no mail server, and the switch of who had it on stays on, because the settings can come back. Overrule by reading it as off.
- A stored address with brackets, a comma, a colon, a semicolon, a quote or a backslash gets no email, as one with a space does, because the mailer reads such a value as a name and an address. Overrule by allowing quoted addresses.
- At shutdown the round in hand gets ten seconds, the deadline of one email, which since PR C is the longer one of the two: a text has eight. An email that is not written down by then is sent again after ten minutes, and a text never is. Overrule by a longer wait, within the pod's 30 seconds.
- Each email has a connection of its own, closed when it was taken or after ten seconds, because a stalled server kept the ten shared ones and delivered what had been given up, also to who was removed since. It costs one TLS handshake for each email. Overrule by one connection for a round, closed in the same way.
- A round sees to 1,000 events and sends 20 emails, because 20 of each let the events of one link that make no email hold up every business's. The emails still go oldest first over all businesses, so one link can put its emails of a day, at most 50 since SF8 or those of one event, before a later email of another business: minutes against the 24 hours an email is tried. All businesses share the quota of the mail provider; SF8 limits each of them. Overrule by the constants, or by taking the businesses in turn, which is the next step.
- The mailer's own logger is off everywhere and not only in the tests, because dev mode prints every email with its address too. Overrule by leaving it on in dev mode.

These are of the build of PR C, also Claude's under the same delegation:

- An answer of Semaphore's that is not 2xx leaves a text "unknown" and not "failed", because Semaphore does not say what a refusal looks like, and only its own word "failed" or "refunded" is sure. So a wrong key or no credit may read "unknown". Overrule by reading 4xx as failed once a real account has shown what it answers.
- The businesses take turns in a round of 20 texts, beginning with the one whose last turn is longest ago, or that never had one, because a long queue of one would otherwise hold up every other's. By what has waited longest, as it was built first, twenty businesses with long queues came first in every round and held up all others for as long as they had any (the review of PR C). When N businesses wait, each has a turn within N / 20 rounds; new ones go before it, once each. A text that is closed unsent is a turn too, and not one of the 20; a round sees to 1,000 of both at most. The plan left all that open. Overrule by going by time alone.
- The 6 texts a day count every text that was made of a reseller's orders that day, sent or not, because that is one count by an index and errs on the side of fewer. Overrule by counting those that were sent.
- A text of the night keeps its time and is looked at again at 07:00, and one that no round saw to before 21:00 waits for the morning as well. Overrule by sending late what was due in the day.
- A key that no longer opens reads as not connected, without a state of its own, because what the owner does is the same: connect again. Overrule by an "unreadable" as online payments have.
- A reseller's texts can be turned on before Semaphore is connected, because the switch is about the reseller's wish and the account about who pays. Nothing is made meanwhile, also not later. Overrule by a 409.
- A business's name keeps the accented letters that an SMS can carry at no extra cost, so "Niño" stays "Niño", and loses "www". Overrule by plain letters alone.
- The line in the log about stored secrets begins with "Sealing key:" and no longer with "Online payments:", because it counts the Semaphore keys too. `deploy/README.md` says the same. Overrule by a line for each.

These are of the build of PR D, also Claude's under the same delegation:

- From 900 px up each link of the navigation has 6 px on each side and no longer 10, because twelve links with two counts need 1138 px and the bar has 1072, and the design says that at 1280 px they fit one row. In a wide font (DejaVu Sans) that holds with one digit on each count. With two digits on one of them what runs the business goes to a second row on three pages (Notifications, Delivery reports and Production run, whose own links are bold and long), and with two digits on both, or "99+" on Notifications, on every page; so a member with such a font who never marks as read has two rows all the time. That is left so, because the links would stand closer for everybody to gain a row in a font that few have. Overrule by 5 px on each side, which then fits one row up to 99 orders, by 10 px and two rows, or by a wider bar.
- After "Mark all as read" the list and the number are read again at once, because a poll under way could bring "New" back. So one that came meanwhile shows at once as new, with the button, under "All marked as read". Overrule by waiting for the next poll.
- After the email switch is saved, the setting is read again, because an earlier read, as after a gateway's 503, could turn the switch back on the screen alone. Keeping it disabled while it is read would not cover a read that starts during the save. Overrule by disabling it.
- After its answer the email switch has the keyboard's focus back, unless the member went to another control meanwhile or the answer leaves the switch disabled, because a disabled switch loses it and a screen reader then says nothing. The answer leaves it disabled when the server sends no email: after turning email off, and after a 503. No control has the focus then, and Tab goes on to the first one after the switch. That is left so, because nothing is to be done on the card then, and a 503 is read out by its alert. Overrule the whole by leaving the focus where the browser puts it, or what is said of a disabled switch by moving the focus to the card's note. The switches of variants and of selling units still lose it.
- The freshness line is not shown while nothing could be read yet, because the sentence in the list's place says the same. Overrule by showing it always.
- A 503 without words, as a gateway gives, reads "Could not save, try again" at the switch, because "HTTP 503" helps nobody. Overrule by the words of the API alone.

These are of the build of PR E, also Claude's under the same delegation:

- The Audit log screen has words for what the API records of texts: "Connected a Semaphore account for texts", "Disconnected the Semaphore account for texts", "Turned on texts for reseller Aling Rosa", "Stopped texts for reseller Aling Rosa" and the field "Sender name". The plan did not ask for them, and each read "Made a change", while ADR 0028 has the audit log say who turned a reseller's texts on. Overrule by other words.
- After a refusal the keyboard goes back to the first field that is wrong, or to the button that was pressed; after Disconnect, whose button is gone, to the heading of the section. Somebody who moved to another control meanwhile stays there, except inside the form of the account, where a refusal always moves the keyboard to the first field that is wrong: who is typing in "Sender name" when Semaphore refuses the key is moved to the key, which was emptied and has to be typed again. Overrule by leaving it where the browser does.
- A text about an order of a kind that a newer API names reads "About the order". Overrule by other words.
- Two small defects wait as SF10 and SF11 and are not part of PR E, because the merged section for PayMongo has both and each is best mended in both places at once. Nothing that was saved is lost by either. Overrule by building them first.
- The link "See the list of texts" shows while the account is loading or cannot be read too, because the list does not need it. Overrule by showing it with the account.

The limit of email for each business (SF8) is asked for by ADR 0028, Decision 11, which gives no number. These are Claude's, under Jason's delegation of 2026-12-30, with more on each in section 6 of the plan (`docs/superpowers/plans/2027-01-02-email-limit-per-business.md`). He can overrule any of them:

- Emails are counted and not events, because up to 51 members can want one event. Overrule by counting events.
- 100 emails for each business in a Manila day, as a constant, because mail providers' free plans give 100 to 300 a day for all businesses together, and a limit for each tenant that starts again the next day is what other products have. A provider's day is not Manila's, so one of its days can hold 200 of one business, or 300 after a day in which the server took nothing (`deploy/README.md`). Overrule by the constant.
- At most 50 of them are of one reseller's events, or those of one event if they are more, because one link could otherwise silence the email about everybody else's orders. Overrule by the constant, or by dropping the rule.
- An event goes to all who want it or to none, and never later, because a part would always go to the same members and the next day's email would be stale. Overrule by mailing in the order of joining.
- What was made counts, sent or not, on the day of its event, so that nothing a member or a failing server does makes room. Overrule by counting what was sent.
- No lock: each other pod can add the emails of one event in the same moment. Overrule by an advisory lock for each business, which makes one round wait for another.
- No migration; the counts cost what the one before did, and SF7 stays open. Overrule by building SF7 first.
- Nothing is said of an event that makes no email, in the log or in an answer, because the list has it. The screens of PI19 say the limit in words. Overrule by a line in the log for a round.

Open for Jason: a limit over all businesses of a deployment, which is what open sign-up would still need against many sign-ups, and whether the numbers go into an ADR.

ADRs are in `county-architecture/adr/`. A new decision goes in this table with "open" in the Answer column
until a human answers it. Do not implement against a guessed answer.

---

## 6. Do-not-copy list (Itemcount patterns that would be regressions here)

| Pattern seen in Itemcount | Why it must not appear in county |
|---|---|
| JWT in `localStorage["auth-token"]`, `Authorization: Bearer` built in JS | XSS/extension exfiltration; no `HttpOnly` path. Keep the session in an `HttpOnly` cookie. |
| App document with no CSP / `X-Frame-Options` / `nosniff`; `access-control-allow-origin: *` | Token theft amplification. county already sends `no-store` + `no-referrer` globally via `PrivateResponses`; finish the header set on the web pages. |
| Entitlements evaluated client-side (`viewer.isAllowedToCancelTransaction`, `showCostColumn`) | Server must enforce; `OrderRules` + `Actor` already do — keep enforcement server-side and treat client flags as UX only. |
| 13 MB SPA before the sign-in form renders (9 scripts) | Defeats the no-JS, low-end-Android reseller requirement. county's HTML-first page is strictly better. |
| Two frontends during a migration (`LEGACY`/`PWA`, `frontend_switch`) | Two clients to patch; browser state cannot migrate. One client, one deploy. |
| GraphQL with no published contract and introspection blocked for anonymous callers | county has OpenAPI + drift tests — keep them green. |
| Polling replaced by socket subscriptions | Not needed yet; when it is, prefer SSE with the same stale-status semantics already specified. |

---

## 7. If you get stuck

- **Contradiction between this file and `county-architecture`** → the architecture repo wins; open an issue
  against it and leave the work item blocked.
- **A test needs a schema you cannot create** → stop, do not weaken the test to `@Disabled`; `api/README.md`
  requires the suite to fail when Postgres is unavailable.
- **A migration would need to rewrite existing rows** → check whether a backfill is enough; do not drop and
  recreate tables. County has no production data yet, but assume it might.
- **You are tempted to add `tenantId` to a request** → re-read §1; derive it from the subject/token instead.
- **The change is bigger than one work item** → split it and update the board; a reviewer must be able to
  read the PR against exactly one item above.

---

## Appendix A — Itemcount facts the work items rely on

Self-contained summary, so no work item depends on an external folder. These are static observations of the
shipped client `app.itemcount.io`, captured 2026-11-25; they describe **product shape only**.

| Fact | Value / shape | Used by |
|---|---|---|
| Product | Philippine multi-tenant inventory + POS + franchise ordering SaaS (warehouse, BIR-compliant receipts, HRIS, payments) | context |
| Client | Next.js static export on Vercel, 132 routes, 13 MB of JS, GraphQL via Apollo | context |
| API | single `viewer`-rooted GraphQL schema: **1 299 operations** (549 queries, 692 mutations, 58 subscriptions), **304 `viewer` root fields**, **74 named types / 1 126 selected fields**, 43 REST paths | W6, W10 |
| Tenancy | tenant implied by the bearer token; no `accountId` argument in most operations | §1 rule |
| Identity | Google OAuth, JWT in `localStorage`, roles `admin`/`mainAdmin`/`cashier`/`superadmin`/`employee`/`finance`, per-user permission matrix | W3, W5, §6 |
| Measurement | `MeasurementUnit` entity with conversions; items carry separate cost and selling units (`costMeasurementUnitId`, `wacCostMeasurementUnitId`) | W1 |
| Catalog | `Product → Variant → VariantOption`; per-channel prices (`priceApp`, `priceFoodpanda`, `priceLazada`); per-item pricing options and cascade pricing | W8, W10 |
| Stock | per-location counts (`locationCountsArray`), reorder points, lots with expiry, transfers, rejects | W7 |
| Orders | `SalesOrder` (out) vs `PurchaseOrder` (in), quotes, fulfilment orders, void requests, discrepancy reports | W4 |
| Buying | `PurchaseOrder` with `purchaseOrderLineItem`, `supplier`, `sourcing` | PI14 |
| Delivery | `deliveryDate` / `expectedShipDate` / `deliveryStatus`, restricted weekdays, frequency routes | W9 |
| History | per-order status events separate from a platform audit trail (`/audit-trails/*`, `audit-logs` page) | W3 |
| Receipts | 11 `/transaction-report/*` endpoints: X-reading, Z-reading, e-journal, BIR sales report, sales adjustment | D4 |
| Scale habits | typed pagination inputs on essentially every list (`CommonPaginationInput`, `ItemPaginationInput`, …) | W6 |
| Integrations | Lazada, TikTok Shop, Xero, QuickBooks, MCP access keys — **out of scope for county** | not planned |

Two rules that follow from the table and are easy to get wrong:

1. Itemcount's `PurchaseOrder` is the **buying** side; county's current `purchase_order` is the **selling**
   side, which is Itemcount's `SalesOrder` (decision D1).
   Since PI14 county has a buying side too, and its `purchase_order` is what the business orders of a supplier, as Itemcount's is; the reseller's order is `sales_order`.
2. Itemcount evaluates entitlements client-side (`viewer.isAllowedToCancelTransaction`, `showCostColumn`) —
   county must keep enforcement server-side (§6).
