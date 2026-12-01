# Plan: price tier screens

Date: 2026-12-01. Work item: `PI1` in `docs/agent-playbook.md`, parity increment 1 of
`county-architecture/design/2026-12-01-itemcount-parity-roadmap.md`, accepted by ADR 0020.
The feature is the Beyond-v1 build plan §2 (ADR 0014); its API is county #4 (`W10`). ADRs that
govern it: 0010 (the dashboard calls `/api` from the browser), 0012 (placed orders keep their
prices), 0013 and 0015 (lock order, unchanged here), 0020. Web only: nothing under `api/`
changes, no migration (next free Flyway version stays `V10`), no contract change, no new
package.

## 1. Scope and non-goals

The source, in full. Playbook: "Price tier screens (parity increment 1): create, price, assign
and retire tiers in the dashboard; web only, the API is county #4". Roadmap: "Dashboard for
the existing tier API: create, price, assign, retire". Build plan §2.10 risk 6: "No dashboard
screen exists for tiers yet; the UI design needs a tier editor and a tier picker on the
resellers screen before this is usable by an owner."

In scope, each on an endpoint that exists:

| The owner can | Endpoint | Screen |
|---|---|---|
| See the tiers, create one | `GET`, `POST /price-tiers` | `/price-tiers` |
| Rename a tier | `PUT /price-tiers/{id}` `{name}` | `/price-tiers` |
| Retire a tier | `PUT /price-tiers/{id}` `{name, active:false}` | `/price-tiers` |
| See a tier's prices beside the base prices | `GET /price-tiers/{id}/prices` | `/price-tiers/{id}` |
| Set a product's price on a tier | `PUT /products/{id}/tier-prices/{tierId}` `{price}` | `/price-tiers/{id}` |
| Clear it (back to the base price) | `DELETE /products/{id}/tier-prices/{tierId}` | `/price-tiers/{id}` |
| Put a reseller on a tier, or back on base prices | `PUT /resellers/{id}/price-tier` `{priceTierId}` or `{priceTierId:null}` | `/resellers` |

Retiring follows the owner decision of 2026-11-26 (build plan §2.8): a retired tier cannot be
given to anyone else, its name is free again, and resellers already on it keep its prices
until the owner moves them. The screens say so and do not hide those resellers.

Non-goals (YAGNI):

- No API, migration or OpenAPI change. Gaps in the API are worked around or left (section 3).
- No bringing a retired tier back, no deleting a tier (open question 1).
- No copy-a-tier, bulk price entry, percentage discounts, CSV, search or paging (increments 4
  and 8).
- No tier on the reseller's order page, on quotes or on order screens: they already carry the
  resolved price and do not change. A reseller never sees a tier name.
- No warning when a tier price is above the base price: the API allows it and the dashboard
  computes no rule (UI design, principle 4).
- No new section in the UI design document: that is the architecture repository. The screen
  shapes in section 3 follow its sections 4, 6.6, 6.7, 8 and 9; the words on them are proposed.
- UI1 (Orders and Production run at 390 px) is its own item.

## 2. Threat model

Assets: a tenant's price list per tier (commercially sensitive: what each reseller pays);
which reseller is on which tier; the owner's session and ID token.

Actors: owner; reseller holding a link (never reaches the dashboard, never sends a tier id:
the tier comes from the token's reseller row); anonymous caller; owner of another tenant.

Entry points: the two new pages and the changed Resellers page; the id in the URL of
`/price-tiers/{id}`; the name and price inputs; the tier select; the dashboard's seven calls
to `/api`, one of them the dashboard's first `DELETE`.

The API is the control for tenant scope and bounds, and its tests exist
(`PriceTierIsolationTest`, `PriceTierApiTest`). This item adds no endpoint, so there is no new
`IsolationApiTest` case; the cases below test that the screens do not weaken those controls,
and R3 and R4 run them through the real stack.

| # | Abuse case | Control | Test |
|---|---|---|---|
| P1 | An owner of another tenant opens `/price-tiers/{id}` with tenant A's tier id, or calls any of the six id-carrying operations with A's tier, product or reseller id | Tenant from the verified token; the API answers 404 and the page shows "Price tier not found" with no name, price or product | U14, R3 |
| P2 | A forged id in the URL (`abc`, `-1`, `1e3`, `7/../../resellers`, `7%2Fprices`, 30 digits) steers the dashboard's request to another path | `tierIdFromParam` accepts positive whole numbers only; anything else is "not found" with no request. Paths are built from numbers by `tierPricesPath` and `tierPricePath`, never from text | U10, U11, F3 |
| P3 | A forged value in the tier select assigns a tier the owner was not offered (a retired one, another tenant's, a made-up id) | `readTierChoice` returns only "base prices" or an active tier in the loaded list; the API still answers 404 or 422 and the dialog shows it | U18, U20, R2, R3 |
| P4 | A price the API would refuse or should refuse: 0, negative, three decimals, `1e5`, `120,5`, text, empty, above the money ceiling `9999999999.99` | `readPrice` (the ceiling of `domain/Money`) before any request, as a field error; the API's `Inputs.TierPrice` is the real bound and its 422 message is shown under the field | U12, U13, U15, F3, R4 |
| P5 | A tier name that is blank, only spaces or over 80 characters; a duplicate of an active name | Client check, then the API's 422 `name` and 409, each shown on the name field | U3, U4, U6, U7, F2, R4 |
| P6 | Markup in a tier, product or reseller name runs on the owner's screen | React text only; the structure test already bans inner HTML in every dashboard file | S2, F2 |
| P7 | Signed out, someone opens `/price-tiers` or `/price-tiers/{id}` and gets the dashboard frame | `proxy.ts` lists dashboard paths by hand: both its list and its matcher gain `/price-tiers`. A new scan fails when a dashboard folder is missing from either | S1, F1 |
| P8 | An anonymous caller calls the tier API | `@Authenticated`, 401 (existing `tierEndpointsRequireAuthentication`) | R3 |
| P9 | A reseller on a retired tier is silently moved to base prices, or a retired tier is given to someone new from a stale tab | Retire sends only `active:false` with the tier's name; rename sends only the name, so neither can do the other's job. A stale assignment gets the API's 422 on `priceTierId`, shown in the dialog, and the tier list reloads | U5, U24, U20, U22, F5, R2 |
| P10 | A repeated click or a retried request makes two tiers or flips a price twice | Buttons are disabled while a request runs. Every tier `PUT` and the `DELETE` replace state, so a repeat changes nothing; a repeated create is the API's 409 on the active name. No idempotency key: the API takes none and nothing here can be duplicated | U7, U2 |
| P11 | The new `DELETE` bypasses the 401 retry and sign-out, or leaves the session half signed in | `delete` goes through the same `callApi` as every other verb | U1, U2 |
| P12 | A tier price change rewrites what a placed order cost | ADR 0012: the API captures the price on the line. Unchanged; shown, not re-proved | R1 |
| P13 | A token, an order link or a mobile number is logged or put in a toast by the new code | The new code logs nothing and its messages are fixed strings plus a tier or reseller name. `request` keeps `cache: "no-store"` for `DELETE` | U1, review |

## 3. Design

`api/`: untouched. No class is split or grown there, no lock target is added (the API keeps
its own: the product row for a tier price, reseller then `price_tier` for an assignment, ADR
0015), `api/contract/openapi.yaml` is unchanged.

### What the API lacks, and what the plan does about it

- No count of resellers per tier. The list counts from `GET /resellers`, which returns every
  row today. When increment 4 pages that list, the count needs an API field: a note for that
  plan, nothing here.
- No retire-only request: `PUT /price-tiers/{id}` requires `name`. Retire sends the name the
  page holds. If another tab renamed the tier meanwhile, retire puts the old name back.
  Accepted: one owner per business until increment 5.
- `DELETE` answers 204 with no body, so the page clears the one cell itself. `PUT` returns the
  whole `TierPricesView`, which replaces the page's data.
- `ResellerView.priceTierId` is in the contract but missing from `web/lib/api-types.ts`.

### Oversized files: split, not grown

`resellers/page.tsx` is 338 lines against the 340 limit of `structure.test.ts`, and
`products/page.tsx` owns `InlineEdit`, which two new screens need. Before any feature commit,
one `refactor:` moves `AddReseller` to `_components/add-reseller.tsx` and `InlineEdit` to
`_components/inline-edit.tsx`, markup and behaviour unchanged. `InlineEdit` picks its keypad
from `label.startsWith("Price")`; the move replaces that with a `decimal` prop. The limit in
`structure.test.ts` is not raised.

### `web/lib` (pure, unit tested; no DOM)

`api-types.ts`: `PriceTierView {id, name, active}`, `PriceTierInput {name, active?}`,
`TierProductPriceView {productId, productName, unit, basePrice, tierPrice: number | null}`,
`TierPricesView {id, name, active, products}`, and `priceTierId: number | null` on
`ResellerView`.

`dashboard/api.ts`: `Method` gains `"DELETE"`. The verb object `useApi` builds inline moves to
`apiVerbs(call)`, which returns `get`, `post`, `put` and the new `delete(path)`; `useApi`
only memoises it.

`dashboard/price-tiers.ts` (the list):

| Function | Does |
|---|---|
| `validateTierName(text)` | null, or "Use 1 to 80 characters." (after trimming) |
| `readTierForm(formData)` | `{ok, input: {name}}` or `{ok: false, errors}` |
| `renameBody(text)` | `{name}` trimmed, never `active` |
| `retireBody(tier)` | `{name: tier.name, active: false}` |
| `addTierFailure(error)` | 409: name "An active price tier already has this name."; 422: the API's `name` (or `body` as the form message); else form "Could not save, try again" |
| `saveTierFailure(error)` | toast text: 409 "Another active price tier has that name."; 404 "This price tier no longer exists."; 422 the API's message; 401 null; else "Could not save, try again" |
| `resellersOn(resellers, tierId)` | how many have that `priceTierId` |
| `resellerCount(n)` | "No resellers", "1 reseller", "3 resellers" |
| `retireQuestion(tier, n)` | title "Retire Wholesale?"; body "It can no longer be given to a reseller." and, when `n > 0`, first "2 resellers keep its prices until you move them." (singular for 1) |

`dashboard/tier-prices.ts` (the editor):

| Function | Does |
|---|---|
| `tierIdFromParam(text)` | the number for `^[1-9]\d{0,14}$`, else null |
| `tierPricesPath(tierId)`, `tierPricePath(productId, tierId)` | the two paths; throw unless both are positive safe integers |
| `validateTierPrice(text)` | null, or "Enter a price above ₱0.00, or use Clear." |
| `tierPriceBody(text)` | `{price}` from `readPrice`, else null |
| `withoutTierPrice(view, productId)` | the view with that product's `tierPrice` null |
| `tierLoadFailure(error)` | `"missing"` for 404, else `"retry"` |
| `tierPriceFailure(error)` | 422: the API's `price`; 404 "This product or price tier no longer exists."; 401 null; else "Could not save, try again" |

`dashboard/reseller-tier.ts` (the assignment):

| Function | Does |
|---|---|
| `tierLabel(reseller, tiers)` | "Base prices"; the tier's name; "Wholesale (retired)"; "Price tier" while the tiers are not loaded |
| `tierChoices(reseller, tiers)` | options for the select: Base prices (value `""`), each active tier in the API's order, and the reseller's own retired tier as a disabled option |
| `readTierChoice(value, tiers)` | `{priceTierId: null}` for `""`, `{priceTierId: id}` for an active loaded tier, else null |
| `tierChanged(reseller, body)` | false when the choice is what the reseller already has |
| `assignTierFailure(error)` | 422: field, the API's `priceTierId` message; 404: toast "This reseller or price tier no longer exists."; 401 nothing; else toast "Could not save, try again" |
| `tierAssignedMessage(reseller, tierName)` | "Aling Rosa now pays Wholesale prices" or "Aling Rosa now pays base prices" |

Refactor candidates, only in a `refactor:` commit: the 1-to-80 name rule now exists three
times (product, reseller, tier) and may become one function; the "401 null, else try again"
tail of the failure mappers likewise.

### `web/app` (wire and render only)

- `proxy.ts`: `"/price-tiers"` in `DASHBOARD`, `"/price-tiers/:path*"` in `matcher`.
- `_components/shell.tsx`: nav item **Price tiers** after Products.
- `(dashboard)/price-tiers/page.tsx`. Header with primary **Add price tier**. Loads
  `/price-tiers` and `/resellers`. Table (cards below 900 px): Name; Resellers
  (`resellerCount`); Status as a word, Active or Retired; actions **Prices** (a link),
  and on active rows **Retire** (danger text button). Clicking an active tier's name makes it
  an `InlineEdit`. Retired rows keep only **Prices** and take the muted row style. Add is a
  dialog with one Name field. Retire opens a dialog with `retireQuestion`, buttons Keep and
  Retire. Empty state: "No price tiers yet", "Add a tier to give some resellers their own
  prices.", **Add price tier**. Rows stay in the API's order (active first).
- `(dashboard)/price-tiers/[id]/page.tsx`. `tierIdFromParam`, then `GET` the prices; missing
  shows "Price tier not found" and a link back. Link back to Price tiers, the tier's name as
  the title, and when retired the notice "Retired. Resellers already on it keep these prices
  until you move them." Table (cards below 900 px): Product, Unit, Base price (right), Tier
  price (right). The tier price cell is a button showing the price or the words "Base price";
  clicking it opens `InlineEdit` (decimal keypad); **Clear** shows only where a price is set
  and does not ask. Inactive products keep the muted row style. If the business has no
  products: "No products yet", "Add what you sell and its price.", a link to Products.
- `(dashboard)/resellers/page.tsx`: also loads `/price-tiers`; a **Price tier** column and
  card line from `tierLabel`; a **Price tier** row action that opens
  `_components/reseller-tier-dialog.tsx`: "Price tier for Aling Rosa", a labelled select from
  `tierChoices`, Cancel and Save (disabled until `tierChanged`). With no tier yet, the dialog
  says "No price tiers yet." and links to Price tiers.
- `ui.module.css`: existing classes; a new one only if a card needs it. No new colour or size.

`e2e/fake-api.mjs` gains the seven routes with the API's answers that the screens read (409
for a duplicate active name, 422 `priceTierId` "Price tier is not active", 422 `price`, 404
for unknown ids, 204 for the delete), `priceTierId: null` on a new reseller, and one helper
that picks the tier price over the base price at the three places the fake prices a line for
a reseller (price list, placing, quote lines).

## 4. Test list

"Stub" means the function exists with its signature and throws `not implemented`, so the test
fails on its assertion and the tree still type-checks.

### Unit (Vitest)

| # | Behaviour | File | Fails first because |
|---|---|---|---|
| U1 | `apiVerbs(call).delete(path)` calls `DELETE` with no body; the other three verbs call as before | `lib/dashboard/api.test.ts` | stub |
| U2 | `callApi` with `DELETE`: a 204 with no body resolves; a 401 is retried once with the fresh token, and a second 401 signs out | same | passes at once (the retry does not look at the verb); the commit body says so and shows it failing with the verb check broken |
| U3 | `validateTierName` accepts 1 and 80 characters and trims; refuses empty, spaces only and 81 | `lib/dashboard/price-tiers.test.ts` | stub |
| U4 | `readTierForm` gives `{name}` trimmed, with no `active`; a bad name gives the name message | same | stub |
| U5 | `renameBody` gives the trimmed name and never carries `active` | same | stub |
| U6 | `addTierFailure`: 409 on the name field; a 422 `name` message on the name field; anything else on the form | same | stub |
| U7 | `saveTierFailure`: 409, 404, 422, 401 (null) and a network error each give their text | same | stub |
| U8 | `resellersOn` counts only that tier's resellers, and none for a null `priceTierId`; `resellerCount` reads 0, 1 and 3 | same | stub |
| U9 | `retireQuestion` for 0, 1 and 2 resellers, with the tier's name in the title | same | stub |
| U24 | `retireBody` carries the tier's own name and `active: false`, and nothing else | same | stub |
| U10 | `tierIdFromParam` accepts `7` and `123456789012345`; refuses empty, `0`, `-1`, `07`, `1.5`, `1e3`, `abc`, `7/../../resellers`, `7%2Fprices`, ` 7`, and 16 digits (P2) | `lib/dashboard/tier-prices.test.ts` | stub |
| U11 | `tierPricesPath(7)` and `tierPricePath(3, 7)` give `/price-tiers/7/prices` and `/products/3/tier-prices/7`; each throws for 0, a negative, a fraction and `NaN` (P2) | same | stub |
| U12 | `tierPriceBody` reads `300`, `300.5`, `₱1,200.50` and `9999999999.99`; null for empty, `0`, `-1`, `0.001`, `1e5`, `120,5`, `abc` and `10000000000` (P4) | same | stub |
| U13 | `validateTierPrice` gives its message exactly when `tierPriceBody` is null | same | stub |
| U14 | `tierLoadFailure`: 404 is `"missing"`; 500 and a network error are `"retry"` (P1) | same | stub |
| U15 | `tierPriceFailure`: the API's `price` message for 422; the 404 text; null for 401; try again otherwise | same | stub |
| U16 | `withoutTierPrice` nulls only that product's tier price and returns a new view | same | stub |
| U17 | `tierLabel`: base prices, an active tier's name, a retired tier with "(retired)", tiers not loaded | `lib/dashboard/reseller-tier.test.ts` | stub |
| U18 | `tierChoices`: base first, active tiers in the given order, no retired tier, except the reseller's own, disabled | same | stub |
| U19 | `readTierChoice`: `""` clears; an active loaded id assigns | same | stub |
| U20 | `readTierChoice` is null for a retired tier's id, an id not in the list, `abc`, `1.5`, `-1` and `7 ` (P3, P9) | same | stub |
| U21 | `tierChanged` is false for the tier the reseller has and for base when they have none, true otherwise | same | stub |
| U22 | `assignTierFailure`: the API's `priceTierId` message as the field error for 422; the 404 toast; nothing for 401; try again otherwise | same | stub |
| U23 | `tierAssignedMessage` for a tier and for base prices | same | stub |
| S1 | Every folder of `app/(dashboard)` that holds a page is in `proxy.ts`, in `DASHBOARD` and in `matcher`, and with `/:path*` when it has a nested page (P7) | `lib/dashboard/structure.test.ts` | `price-tiers` is not in `proxy.ts` (the test commit adds the two pages as placeholders that render only their heading) |
| S2 | The existing scans (line limit, no input parsing, no hand-read `ApiError`, no inner HTML) cover the two new pages and three new components; "finds the dashboard pages" expects at least 12 (P6) | same | 10 pages before the placeholders exist |

### End to end, fake API (`web/e2e/demo.spec.ts`, appended)

In this file because the fake API holds one database that this serial file resets; a second
file would run beside it. Each test adds the products and resellers it needs.

| # | Behaviour | Fails first because |
|---|---|---|
| F1 | Signed out, `/price-tiers` and `/price-tiers/1` land on the sign-in screen (P7) | no redirect for the path |
| F2 | Price tiers: the nav item; the empty state; add "Wholesale"; adding "wholesale" again shows the name error and adds nothing; a blank name shows the name error; rename in the row to "Suki"; a tier named `<i>VIP</i>` shows those characters as text (P5, P6) | no page |
| F3 | Tier prices: **Prices** opens the editor with each product's base price and "Base price"; set Tocino to 300 and see ₱300.00; `0` and `10000000000` show the field error and send no request; **Clear** brings back "Base price"; `/price-tiers/abc` and `/price-tiers/99999` show "Price tier not found" (P2, P4) | no page |
| F4 | Assign: the reseller's row reads "Base prices"; the dialog offers Base prices and the active tiers; choose Suki and the row reads "Suki"; on a 390 px page the reseller's price list shows Tocino at ₱300.00 and the other products at base; back to Base prices and the list shows the base price | no column, action or dialog |
| F5 | Retire: the dialog reads "1 reseller keeps its prices until you move them."; Keep changes nothing; Retire and the row reads Retired with no Retire action; the reseller's row reads "Suki (retired)" and their price list still shows ₱300.00; another reseller's dialog does not offer Suki; a new tier may be named "Suki" (P9) | no Retire action |
| F6 | At 390 px, Price tiers, the tier editor and Resellers show cards and no table, and none scrolls sideways (`scrollWidth <= clientWidth`); a tier price is set from its card | no page |

### End to end, real stack (`web/e2e-real/`)

Behaviour that is built when these are written, so they pass at once; the rule of the journey
plan applies (section 5). If the real API answers differently from this table, stop and
report: that is a defect, not something to assert around.

| # | Behaviour | File |
|---|---|---|
| R1 | The owner creates a tier, prices one product and assigns a reseller through the screens; with JavaScript off at 390 px the reseller sees the tier price for that product and base for the other; their order totals at the tier price; the owner then changes the tier price and the placed order still shows the old one (P12) | `price-tiers.spec.ts` |
| R2 | After Retire, the reseller on the tier is still shown and charged its price; a second reseller's dialog does not offer it, and assigning it through the API is 422 on `priceTierId` (P3, P9) | same |
| R3 | A second owner with their own business sees no tier, gets "Price tier not found" on the first owner's `/price-tiers/{id}`, and gets 404 from the API for the first owner's tier rename, tier prices, tier price set and clear (own product with the other's tier, and the reverse) and reseller assignment (own reseller with the other's tier, and the reverse); the first owner's data is unchanged; with no token `GET /price-tiers` is 401 (P1, P8) | same |
| R4 | The API refuses what the screens refuse: a tier price of `0`, `0.001` and `10000000000`, a blank name and an 81-character name are each 422, and the tier is unchanged (P4, P5) | same |
| J1 | The owner's journey gains a chapter before sign-out, "Gives a reseller her own prices", with a picture of the empty Price tiers screen, the tier editor with one price set, and the Resellers row showing the tier | `journey-owner.spec.ts` |
| J3 | The phone journey's "looks through the rest" gains Price tiers as cards within 390 px (`fitsWidth`) | `journey-owner-phone.spec.ts` |

Per endpoint and per field: the seven operations are covered for the other-tenant caller by
R3 (and by the API's `PriceTierIsolationTest`); the validated fields are `name` (U3, U6, F2,
R4), `price` (U12, U15, F3, R4) and `priceTierId` (U20, U22, R2).

## 5. Commit sequence

Tests never change in a `feat:` commit. A `test:` commit holds the tests, the stubs, the
fake API routes and, for cycle B, the placeholder pages; its body lists the failing tests and
their failures. Each `refactor:` may be skipped only if the `feat:` body says there is nothing
to clean.

1. `docs: plan price tier screens` (this file, alone).
2. `refactor: move the inline edit and the add-reseller dialog out of their pages` (section 3;
   no test changes, both e2e tiers pass unchanged).
3. Cycle A, the verb. `test: the dashboard client sends DELETE` (U1, U2) /
   `feat: the dashboard client sends DELETE` (also the `api-types.ts` additions) / `refactor:`.
4. Cycle B, the list. `test: an owner creates and renames price tiers` (U3 to U8, S1, S2, F1,
   F2) / `feat:` (lib, page, add dialog, nav, `proxy.ts`)
   / `refactor:`.
5. Cycle C, the editor. `test: an owner sets and clears a product's tier price` (U10 to U16,
   F3) / `feat:` / `refactor:`.
6. Cycle D, assignment. `test: an owner assigns and unassigns a reseller's price tier` (U17 to
   U23, F4) / `feat:` / `refactor:`.
7. Cycle E, retire. `test: an owner retires a price tier and its resellers keep its prices`
   (U9, U24, F5) / `feat:` / `refactor:`.
8. Cycle F, the phone. `test: the price tier screens fit a 390 px phone` (F6) / `fix:` only if
   it fails; if it passes at once the body says so and shows it failing with one card widened.
9. `refactor: one name-length rule` (and the shared failure tail), if section 3's candidates
   are real after cycle E; otherwise cycle E's `feat:` says so.
10. `test: price tiers on the real stack` (R1 to R4), then
    `test: price tiers in the owner and phone journeys` (J1, J3). Both pass on first run; each
    body says why and, per row, the first line of the failure seen with one expectation of
    that row made wrong (not committed). No assertion is softened to get green.
11. `docs:` playbook rows `PI1` (done, this plan) and `W5`; the price tier line of
    `api/README.md` ("not yet in scope" is no longer true); `web/e2e-real/README.md` (the new
    spec and the two journey rows).

Checks before the last commit: `cd web && npm ci && npm run lint && npm test && npm run build`,
`npm run e2e -- --trace off`, then the real-stack run in `web/e2e-real/README.md`. No `api/`
build is needed for a correct diff, because `git diff --stat main -- api/` must show only the
`api/README.md` line.

## 6. Open questions

Neither stops the build: the plan builds what the item names, on the API as it is. Jason can
overturn either at review.

1. **Can a retired tier be brought back?** The API allows it (`active: true`, 409 if the name
   was reused). The item says "retire", so the screens offer no way back, and the dialog
   says what retiring does. Without it, a tier retired by mistake is rebuilt by hand: a new
   tier, its prices again, each reseller moved.
2. **Can the prices of a retired tier still be edited?** The API allows it, and resellers
   left on the tier pay whatever it says, so the editor stays live for a retired tier. The
   alternative is a read-only editor once a tier is retired.

Proposed, not decided: the words on the screens (Retire and Retired, "Base prices", the nav
item's place after Products). The UI design document in `county-architecture` has no section
for these screens; adding one is a separate change there.
