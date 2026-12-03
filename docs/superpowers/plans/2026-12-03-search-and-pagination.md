# Plan: search and pagination

Date: 2026-12-03. Work item: `PI4` in `docs/agent-playbook.md` (row W6), parity increment 4 of
`county-architecture/design/2026-12-01-itemcount-parity-roadmap.md` (ADR 0020). ADRs that govern
it: 0004 (the dashboard polls every 30 seconds), 0009 (the schema works for the previous
release), 0013 (tenant scope in every query; a foreign row is a 404), 0020. No decision `PD`
blocks it.

**Two pull requests, one plan.** Four lists change, four screens gain search and paging, and
eight other places in the dashboard read those lists: about 23 cycles together.

| PR | Branch | Contents | Migration |
|---|---|---|---|
| A | `pi4-search-pagination` (this one; on `main`, which has `fix-quote-create-stale-counters`, #36, merged) | The paging and search machinery; products and resellers, API and screens | none |
| B | `pi4-order-lists`, stacked on A | Orders and quotes, API and screens; the two count endpoints the screens need | none |

Each PR runs the build and review loop on its own. `web.yml` runs the real-stack tier on every
`api/**` change, so each PR changes an endpoint and every reader of it together.

## 1. Scope and non-goals

The source. Roadmap increment 4: "Keyset paging and search on orders, products, resellers,
quotes (playbook W6)". Playbook W6: "keyset (not offset): `?limit=` (default 50, max 200) and
`?after=` opaque cursor [...] Response gains `{"items":[…],"nextCursor":null|"…"}`", done "when
`verifyOpenApi` diff is intentional and the web lists use the cursor rather than slicing in
memory". Roadmap section 6: "Paging cursor forged to read another tenant's rows: cursor carries
no tenant; queries always filter by the credential's tenant".

What returns every row today:

| Endpoint | Read by | In this item |
|---|---|---|
| `GET /products` | Products, New quote | PR A |
| `GET /resellers` | Resellers, New quote, Price tiers (count per tier), Order detail and Quote detail (one reseller's mobile and link), Orders (is there any reseller) | PR A |
| `GET /orders` | Orders (every 30 s), the navigation count (every 30 s, `status=placed`), the default delivery date, the Production run footer | PR B |
| `GET /quotes` | Quotes | PR B |
| `GET /discrepancies`, `GET /price-tiers`, `GET /price-tiers/{id}/prices`, `GET /order/{token}`, `GET /order/{token}/quotes` | Delivery reports, tier screens, the reseller page | no: not named by the roadmap (decision 11) |

In scope:

- The four lists answer one page: `limit`, `after`, and `{items, nextCursor}`. The API orders the
  rows; the dashboard no longer sorts, filters or counts a whole list in memory.
- `q` searches each list (case-insensitive substring; table in section 3).
- `GET /orders/counts` and `GET /quotes/counts` (PR B), because the status chips, the summary
  line, the navigation count, the default delivery date and the Production run footer are
  computed today from whole lists, which a page no longer is.
- Products, Resellers, Orders and Quotes get a search box and "Load more". The other readers
  keep working at any size by following the cursor.
- A dashboard that reads an older API's bare array safely (section 3, version skew).

Where this plan departs from W6, and why:

| W6 | This plan | Why |
|---|---|---|
| Orders, products, resellers | Quotes too, and search | Roadmap increment 4 |
| Cursor `(placed_at, id)` for orders | `(status, number)`: status in list order, then newest | UI design 6.3 fixes that order and the page can no longer sort. The number is unique per business, given in placement order under the business lock, and indexed |
| Cursor `(lower(name), id)` for products | `(active, id)`: today's order | Functional spec 3.2 says active first. The reseller's price list, the tier editor and the production run ("price list order", UI design 6.5) use id order; one screen by name would disagree with them (decision 5) |
| Invalid cursor is a 400 | 422 on `after` | Every refused query parameter is a 422 keyed by its name (`api/README.md`; CR8, 2026-11-29) |

Non-goals (YAGNI):

- No total count in a page, no "page 3 of 9", no offset, no choice of sort order, no infinite
  scroll.
- No full-text or fuzzy search, no `pg_trgm`, no index, no migration: V12 stays free
  (decision 7).
- No search of mobile numbers, order notes or the products on an order.
- No paging of delivery reports, price tiers, the tier price editor or anything under
  `/order/{token}`. The reseller's price list stays one HTML form of every active product.
- No searchable picker on New quote and no `GET /resellers/{id}` (decision 10).
- No signed cursor and no secret (decision 4). No rate limiting in the API.
- PI1-F1 (`lastOrderAt` after a reseller action) is not fixed here.
- The functional spec's section 9 line "No search or paging in v1" and its section 12 row are in
  `county-architecture`; this item does not edit that repository.

## 2. Threat model

Assets: every tenant's products and prices, orders and totals, quotes, and resellers' names,
mobile numbers and order-link tokens (a reseller row carries `token` and `orderLink`).

Actors: owner; reseller holding a link; anonymous caller; owner of another tenant.

Entry points: `GET /api/products`, `/resellers`, `/orders`, `/quotes` (changed: `limit`,
`after`, `q`); `GET /api/orders/counts`, `/api/quotes/counts` (new); the dashboard's search
boxes. Nothing under `/api/order/{token}` changes. No mutation is added, so there is no
idempotency key and no lock.

| # | Abuse case | Control | Test |
|---|---|---|---|
| A1 | Owner of tenant B follows tenant A's `nextCursor`, or forges one from A's ids and names, to read A's rows | A cursor is a position in a list's order and nothing else: no tenant inside. The tenant comes from the verified subject and is in every query | K2, I1, I2, I4, I6 |
| A2 | Owner of B searches for A's names, or reads A's counts | Same: `q` narrows the caller's own rows; counts are grouped inside the caller's tenant | I1, I2, I4 to I7 |
| A3 | A forged, truncated, oversized or other list's cursor reaches a query or causes a 500 | `Cursors` decodes into a typed key with bounds (1 024 characters, exact shape, ids from 1, exact status text, no NUL); anything else is 422 on `after` | K3, K4, V2 |
| A4 | `limit` of a million, 0 or a negative dumps a tenant in one answer or breaks the query | 1 to 200, refused and not clamped | V1, P3 |
| A5 | `q` of 10 kB, or with a NUL (PostgreSQL refuses it: a 500) | 1 to 80 characters after trimming, no NUL; 422 on `q` | V3 |
| A6 | SQL through `q`, `after`, `date` or `status` | Bound parameters only; query text is assembled from constants | P6, R5, O5, Q4, V2 |
| A7 | `%`, `_` or `\` in `q` turns a search into another pattern | `Search.pattern` escapes them; the query names the escape character | P6, R5, O5 |
| A8 | Search text or a cursor (a reseller cursor holds a lower-cased name) ends in a log or an error body; a mobile search would put mobile numbers in request addresses that the edge logs | `src/main` has no logger; refusals never repeat the value; mobile numbers are not searchable; the dashboard keeps the search text out of its own address | S1, V2, V3, R5, E2 |
| A9 | Search text adds a parameter to the dashboard's API call (`rosa&status=cancelled`) or markup to the page | `listPath` builds the query with `URLSearchParams`; the text is rendered as React text | G4, E2 |
| A10 | Anonymous caller lists, searches or counts | `@Authenticated`: 401 | `OwnerAuthApiTest` (walks the contract; B adds the count paths to `NAMED`), I1, I5, S2 |
| A11 | Reseller sends a link token as the bearer token to an owner list, or pages or searches the price list | A link token is not an owner credential: 401. No operation is added under `/order/{token}`, which ignores the three parameters | I3; `ResellerLinkApiTest` walk unchanged |
| A12 | An owner, or a script with an owner's token, pages deep or polls the counts to load the database | Each request is bounded: one keyset query of at most 201 rows, at most two lookups for those rows, no offset, no `count(*)` with a list; each count is one grouped query inside the tenant on an index that exists. Rate limiting stays at the edge | V1, P3 for the bounds; load is not tested |
| A13 | Version skew shows wrong data: an older API ignores `q` and the page presents every row as a match, or a whole list is taken for a first page | `readPage` marks a bare array `paged: false`: no search box, no "Load more". Missing counts show no numbers, never zeros | G2, G6, G7, E5, E11 |
| A14 | Counts include another date's or tenant's orders, or disagree with the rows | One filter (tenant, date) for both; grouped by status from the enum | C1, C4, I5 |

Logs gain nothing. Responses stay `no-store`.

## 3. Design

### Wire rules, all four lists

- `limit`: a whole number from 1 to 200, default 50. `after`: the `nextCursor` of the previous
  answer. `q`: 1 to 80 characters after trimming.
- A parameter that is present but empty is refused like a bad one, as `status=` is (CR8).
  Messages: `limit` "Use a number from 1 to 200"; `after` "Use the nextCursor of the previous
  page"; `q` "Use 1 to 80 characters". All are 422 with the `errors` map.
- The answer is `{"items": [...], "nextCursor": "..." | null}`; null means the end. The row
  shapes do not change.
- A cursor is base64url, without padding, of a JSON array: the list's tag, then the sort key of
  the last row returned. It is a position only, so it works with any filters of the same list.

| List | Order | Cursor | `q` matches | Other filters |
|---|---|---|---|---|
| products | active first, then id | `["p", active, id]` | name | none |
| resellers | `lower(name)`, then id | `["r", lowerName, id]` | name | none |
| orders | status as `OrderRules.Status` declares it (placed, confirmed, delivered, cancelled), then number descending | `["o", status, number]` | reseller name, or the order number exactly (`12`, `#12`) | `date`, `status` as today |
| quotes | number descending | `["q", number]` | reseller name, or the quote number exactly (`7`, `Q7`, `#Q7`) | `status`, `resellerId` as today |

A row whose sort key changes between two pages (an order confirmed, a reseller renamed, a
product deactivated) can appear on both or on neither. A row inserted between pages never
repeats or drops another. The dashboard never keeps pages read at different times: every load
reads from the first row.

### Count endpoints (PR B)

- `GET /orders/counts?date=YYYY-MM-DD` (`date` optional, as on the list): `OrderCountsView` with
  `placed`, `confirmed`, `delivered`, `cancelled`, each a `StatusCountView {count, total}`, and
  `earliestOpenDeliveryDate` (the earliest delivery date among the counted orders that are placed
  or confirmed, or null). Not narrowed by `q` or `status`.
- `GET /quotes/counts`: `QuoteCountsView` with one number per status, expiry applied on read at
  the injected clock, as the list does.

### `domain`

- `Paging` (new, pure): `DEFAULT_LIMIT`, `MAX_LIMIT`, `MAX_SEARCH`; `Request<K>(int limit,
  Optional<K> after, Optional<String> search)`; the keys `ProductKey`, `ResellerKey` (A),
  `OrderKey`, `QuoteKey` and `number(text, prefix)` (B), which reads `#12` or `#Q7` as a number
  or as none.
- `Results.Page<T, K>(List<T> items, K nextCursor)`; B adds `Results.StatusCount`,
  `OrderCounts`, `QuoteCounts`. `PackageDependencyTest` keeps them mirrored by `Views`.

### `persistence`

- `Search` (new, package-private): `pattern(q)` escapes `\`, `%` and `_` and wraps the text in
  `%`. Every search is `lower(x) like lower(:pattern) escape '\'`: the database lower-cases both
  sides.
- `Catalog.products(subject, Paging.Request<ProductKey>)` and `Resellers.list(subject,
  Paging.Request<ResellerKey>)`: one parameterised JPQL query each, `setMaxResults(limit + 1)`;
  the extra row only says there is a next page. The reseller query selects `lower(r.name)` with
  the row and puts that in the key: **never lower-case a name in Java**, because PostgreSQL and
  Java disagree on letters such as `Ñ`, and a key that sorts differently from the column skips
  rows. `Resellers.list` reads the last order of the page's resellers only.
- PR B, split instead of grown: `OrderLists` (new) takes `Orders.list`, `statusValue` and the
  row hydration, and gains `page(subject, date, status, request)` and `counts(subject, date)`;
  `Orders` (263 lines) shrinks. `QuoteLists` (new) takes `Quotes.list` and `statusValue`, and
  gains `page` and `counts`; `Quotes` (363 lines) shrinks and keeps `open(token)`. The status
  rank is a `case` whose values are bound from `OrderRules.Status.values()`
  (`StatusLiteralTest`). `OwnerResource` and `Owners` are not touched.
- The "one row too many" cut is written in each list until the third (orders), then moves to
  `Paging` in that cycle's `refactor:` commit.

### `api`

- `PageParams` (new): `read(UriInfo, Cursors.Codec<K>)` returns a `Paging.Request<K>`. It reads
  the raw query map, so an empty value is seen, and throws `Problem.field`.
- `Cursors` (new): one `Codec<K>` constant per list with `encode`, `decode` and
  `view(Results.Page<R, K>, Function<R, V>)`, which gives the `Views.Page<V>`.
- `Views.Page<T>(List<T> items, @Schema(nullable = true) String nextCursor)`.
- The four list methods take `limit`, `after` and `q` as `String` query parameters (a typed
  `int` makes JAX-RS answer 404 for `limit=abc`), documented in the contract with their bounds.
- PR B: `OwnerOrderResource` gains `GET orders/counts`, `OwnerQuoteResource` gains
  `GET quotes/counts`; views `StatusCount`, `OrderCounts`, `QuoteCounts`.

Locks: none, and `api/README.md`'s lock note does not change. A page and its counts are
separate reads under read committed and can differ until the next poll.

Migrations: none. The by-date order list and the order counts use `sales_order_delivery_idx
(tenant_id, delivery_date, status)`; quotes use `UNIQUE (tenant_id, number)` and their counts
`quote_open (tenant_id, status)`; products and resellers are a tenant's own rows through
`UNIQUE (tenant_id, id)`.

### OpenAPI

`./gradlew updateOpenApi`, diff committed in the `feat:` commit that changes it.

- PR A: `GET /products` and `GET /resellers` gain `limit`, `after`, `q` and answer `PageProduct`
  and `PageReseller`. Those are the names the generator gives a generic record; checked on
  2026-12-03 by generating the contract from a scratch copy with Quarkus 3.40.1.2.
- PR B: `GET /orders` and `GET /quotes` likewise (`PageOrderSummary`, `PageQuoteSummary`); new
  paths `/orders/counts` and `/quotes/counts` with `OrderCountsView`, `StatusCountView`,
  `QuoteCountsView`.

### Web

`lib/dashboard/paging.ts` (new):

- `readPage(body)`: `{items, nextCursor}` is a page with `paged: true`; a bare array is the whole
  list with no cursor and `paged: false`; anything else throws.
- `listPath(path, query)`: the query string, through `URLSearchParams`.
- `loadRows(get, path, query, want)`: asks for `min(200, rows still wanted)`, follows the cursor
  until it has `want` rows, the cursor is null, the answer is a bare array or a page is empty;
  returns `{items, more, paged}`. `want` of `Infinity` reads a whole list.
- `searchText(input)`: trimmed, cut at 80, empty is no search.

`lib/dashboard/use-rows.ts` (new, a thin hook over `useLoad`, as `use-load.ts` is): holds how many
rows the page wants (50, plus 50 for each "Load more") and loads them with `loadRows`. A poll, a
reload after an action and "Load more" are the same load, so the table never mixes rows read at
different times and never collapses under the 30 second poll (ADR 0004; UI design 6.3: "a fetch
never clears the table").

`app/(dashboard)/_components/search-box.tsx` and `load-more.tsx` (new, wiring only): a
`role="search"` form with a labelled input (`maxLength` 80), Search and Clear; it searches on
Enter or the button, not on every key. The text lives in component state, not in the page
address.

PR A:

- Products and Resellers: `useRows`, the search box (only while `paged`), "Load more" (only while
  `more`), "No products match “toc”." After a product is saved or added, and after a reseller
  is added, the page updates the row and reloads, so the order is the API's; a reseller's
  block, unblock, reissue and tier change keep the row as today. `sortProducts` and its tests
  go: P2 covers the order.
- `lib/dashboard/resellers.ts`: `findReseller(get, id, name)` searches `/resellers` by the name
  the order or quote already carries and picks the row with that id; Order detail and Quote
  detail use it instead of reading every reseller. A failed lookup shows the page without the
  mobile, never "not found".
- New quote and Price tiers read every page with `loadRows(..., Infinity)`. Orders asks
  `/resellers` for one row to tell a new business from a quiet day.

PR B:

- `lib/dashboard/orders.ts`: `orderChips(counts)`, `summarize(counts)`,
  `confirmedFooter(counts)` and `defaultDeliveryDate(earliest, deliveryDays, next, now)` read an
  `OrderCountsView`, or null when the counts could not be read. `sortOrders` and `countByStatus`
  go, with their tests replaced by W1 to W3 and O2. `lib/dashboard/quotes.ts`:
  `quoteChips(counts)` replaces `countQuotes`.
- Orders: `useRows` on `/orders` with `date`, the chip's `status` and `q`, and the counts for
  the date, both on the 30 second poll. A chip asks the API; it no longer filters in memory.
  Search is within the chosen delivery date.
- The shell's navigation count and `useDeliveryDate` read `/orders/counts`; Production run
  reads `/orders/counts?date=` for its footer instead of the confirmed orders.
- Quotes: `useRows`, chips from `/quotes/counts`, search, "Load more".

Both PRs: `lib/api-types.ts` (`Page<T>`, the count views), `e2e/fake-api.mjs` (the envelope,
`limit`, `after`, `q`, the order, the counts, and a `/__legacy` test hook that answers bare
arrays and 404 for counts until the next reset), and the real-stack specs that read a list
through `ownerApi` move to `.body.items`.

### Version skew

The chart deploys api and web under one tag with `maxUnavailable: 0` (ADR 0009; deployment
spec, rollout), and a dashboard tab keeps its script until it is reloaded. So both mixes
happen: for seconds during a rollout, and for as long as a tab stays open after a rollout or a
`helm rollback`.

| Mix | What happens | Why it is safe |
|---|---|---|
| New web, older API | Lists come back as bare arrays; `limit`, `after` and `q` are ignored; `/orders/counts` and `/quotes/counts` are 404 | `paged: false`: every row is shown in the older API's order with no search box and no "Load more"; chips have no numbers, there is no summary line, navigation count or Production run footer; the default date falls back to the settings preview, as it does today when the orders call fails. Less is shown, nothing wrong. G2, G6, E5, E11 |
| Older web (an open tab), new API | The tab reads `{items, nextCursor}` where it expects an array. Checked in the code of `main` before this work, for the two lists PR A changes (`/products`, `/resellers`): **Products** and **Resellers** stop on the framework's error screen (`sortProducts` spreads the object, `resellers.map` is not a function); **Order detail** and **Quote detail** stop on it too once the order or quote has loaded (`people?.find` is not a function); **Price tiers** stops on it as soon as a tier is listed (`resellersOn` calls `.filter`); **New quote** never finishes loading: its fetch throws in `quoteChoices`, so the tab shows the placeholder and the toast "Could not load resellers and products, try again"; **Orders** on a date that has orders is fine, but on a date with none it reads `(await get("/resellers")).length > 0` as `undefined > 0` and tells a business that has resellers "No orders yet. Add a reseller and send them their link.", which is wrong, not just broken. Saves and actions on a page that did load still work. PR B's lists, checked in the code of `main` when B was built: **Orders** stops on the error screen on every date (`countByStatus` iterates the object), so the wrong text above is only seen if A is deployed without B; **Quotes** stops on it (`quotes.filter` is not a function); **Production run** stops on it once the run has loaded (`confirmed.reduce` is not a function); the **navigation count** quietly disappears (`orders.length` is undefined); and the **default date** falls back to the settings preview's (spreading the object throws inside the call that is already caught) | A reload fixes every one of them. Most stop loudly, but the Orders text is wrong information on screen, so "nothing wrong is shown" does not hold for an old tab, and the plan's answer is the deploy note: reload open dashboards. Nothing is deployed yet (board row D5), so no such tab exists for this release. Decision 2 |
| Between the two PRs | After A, `/orders` and `/quotes` still answer arrays and their screens are as today | Each PR changes an endpoint and its readers together |

Each PR starts by making the web read both shapes for its lists, before any endpoint changes,
so no commit after it leaves a screen unable to read the API beside it, and the bare-array path
is run by the whole existing suite at that commit.

### Docs, in each PR

`api/README.md`: the endpoint list and one paragraph of list rules. `web/README.md`: the
`lib/dashboard` row. `web/e2e-real/README.md`: `paging.spec.ts`. `docs/agent-playbook.md`: the
PI4 row (section 7) and W6. Deploy note: open dashboards must be reloaded after this release.

## 4. Test list

"Stub" means the smallest signature that throws (`UnsupportedOperationException` in Java). API
tests that depend on the day pin `TestClock` and release it in `@AfterEach`. A `test:` commit
that changes a list's shape also moves the existing readers of that list to `items`. Found by
`grep` on 2026-12-03, and the builder greps again: products in `IsolationApiTest`,
`MinimumOrderApiTest`, `OrderingApiTest`; resellers in `DuplicateRecordsApiTest`,
`IsolationApiTest`, `OrderWindowApiTest`, `PriceTierApiTest`, `QuoteApiTest`,
`ResellerLinkApiTest`, `ReviewRegressionTest`; orders in `ErrorShapeApiTest`,
`MinimumOrderApiTest`, `OrderListApiTest`, `OrderWindowApiTest`, `QuoteApiTest`,
`ReviewRegressionTest`, `StatusFilterApiTest`; quotes in `QuoteApiTest`, `QuoteClockApiTest`,
`QuoteIsolationTest`, `StatusFilterApiTest`. That is a change of address inside each assertion
(`[0].id` to `items[0].id`), never a weaker one; the commit body lists them.

### PR A

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| G1 | `readPage` reads `{items, nextCursor}` as a page, `paged: true` | `web/lib/dashboard/paging.test.ts` (new) | stub |
| G2 | `readPage` reads a bare array as the whole list: no cursor, `paged: false` | same | stub |
| G3 | `readPage` throws when `items` is missing or not an array, or the cursor is not text or null | same | stub |
| G4 | `listPath` keeps `rosa&status=cancelled #1 %` as one `q`, and leaves out empty and undefined values | same | stub |
| G5 | `loadRows` asks for `min(200, rows still wanted)`, sends the last cursor as `after`, stops at `want` rows or a null cursor, and says whether there is `more` | same | stub |
| G6 | `loadRows` on a bare array: one request, every row, `more: false`, `paged: false` | same | stub |
| G7 | `loadRows` stops at a page with no rows, even one with a cursor | same | stub |
| G8 | `searchText` trims, cuts at 80 characters, and reads empty as no search | same | stub |
| L1 | `findReseller` asks `/resellers` with `q` set to the name and returns the row with that id, from a page and from a bare array | `web/lib/dashboard/resellers.test.ts` | stub |
| L2 | `findReseller` gives null when no match has the id, and null, not a throw, when the request fails | same | stub |
| K1 | The product and reseller codecs give back the key they encoded | `api/CursorsTest` (new, plain JUnit) | stub |
| K2 | A decoded cursor is the list's tag and the key only: no tenant id, token or mobile | same | stub |
| K3 | Decoding refuses text that is not base64url, not JSON, not an array, another list's tag, the wrong length, the wrong types, an id under 1, a NUL in a name, and more than 1 024 characters | same | stub |
| P1 | `GET /products` answers `{items, nextCursor}`: none gives `[]` and null, three give three and null | `api/ProductListApiTest` (new) | the body is an array |
| P2 | Active products come before inactive ones, then by id | same | the body is an array (the order itself is today's) |
| P3 | `limit=2` over five: two and a cursor, two and a cursor, one and null, each row once and in order; exactly `limit` rows left gives null; with no `limit`, 51 products give 50 and a cursor; `limit=200` is accepted | same | every row, no cursor |
| P4 | A product added between two pages repeats no row and drops none of the first five | same | no cursor |
| P5 | `q=toc` finds `Tocino` and `Pork TOCINO` and not `Longganisa`; with `limit=1` the cursor walks the matches only | same | every row |
| P6 | `q` of `%`, `_` and `\` each find only the product whose name has that character; `' or '1'='1` and `'; drop table product; --` are 200 with no rows | same | every row |
| V1 | On each list: `limit` of `0`, `-1`, `201`, `abc`, `1.5`, `99999999999999999999` and an empty `limit=` are each 422 on `limit` | `api/PageParamsApiTest` (new; walks `/api/products` and `/api/resellers`) | 200 |
| V2 | On each list: `after` empty, `x`, `!!!`, base64url of `hello`, the other list's cursor, a key changed by hand (id `0`, text for the id, one element more, a NUL in the name) and 2 000 characters are each 422 on `after`, never 500, and the answer does not repeat what was sent | same | 200 or 500 |
| V3 | On each list: `q` empty, blank, 81 characters and a NUL are each 422 on `q`, and the answer does not repeat it; 80 characters is 200 | same | 200 or 500 |
| R1 | `GET /resellers` answers `{items, nextCursor}`, as P1 | `api/ResellerListApiTest` (new) | the body is an array |
| R2 | Resellers come by name ignoring ASCII case, then by id for the same name | same | id order |
| R3 | The `limit` and cursor walk of P3 and P4; `Ñandu` and `ñame` on a page boundary are each returned once | same | every row, no cursor |
| R4 | `lastOrderAt` is right for a reseller on the second page and null for one who has not ordered | same | no second page |
| R5 | `q=rosa` finds `Aling Rosa`; a mobile number in any spelling finds nobody; `%`, `_` and `\` are literal | same | every row |
| I1 | Products: tenant B's list and B's `q` for A's product name show only B's; B following A's `nextCursor`, and a cursor made by hand from A's product id, gets only B's own rows after that position (B has a product on each side of it); no token is 401 | `api/IsolationApiTest` | the body is an array; then the cursor is ignored and B's earlier row comes back |
| I2 | Resellers: the same, with a cursor made from A's reseller name and id; A's names, mobiles, tokens and links never appear in B's answer | same | as I1 |
| I3 | A reseller's link token as the bearer token is 401 on both lists; `GET /order/{token}?limit=1&q=x` still gives every active product | same | guard for A11: passes when written; say so |
| S1 | No file under `src/main` names a logger, `System.out` or `System.err` | `NoLoggingTest` (new, beside `ClockUsageTest`) | guard for A8: passes when written; say so |
| E1 | Fake API: with 51 products the page shows 50 and "Load more", which shows the 51st; an inline save keeps 51 rows | `web/e2e/demo.spec.ts` | no button |
| E2 | Fake API: searching `toc` shows only the matches and the page address does not change; `<img src=x onerror=alert(1)>` shows "No products match" with the text as text; Clear brings the list back | same | no search box |
| E3 | Fake API: Resellers searches by name and loads the 51st; adding a reseller still reveals its link | same | no search box |
| E4 | Fake API: New quote offers the 51st product and the 51st reseller; Order detail and Quote detail show the reseller's mobile; Price tiers counts a reseller beyond the first page | same | the 51st is missing |
| E5 | Fake API in `/__legacy`: Products and Resellers show every row with no search box and no "Load more"; Order detail shows the mobile | same | guard for A13 once G2 and G6 pass; say so |
| E6 | Real stack: 51 products through the API, "Load more", a search; a reseller search; a second owner's search finds nothing of the first's | `web/e2e-real/paging.spec.ts` (new) | no search box |

### PR B

Handed over from PR A's reviews, each needs a failing test first in PR B:

- `hold` in `web/lib/dashboard/rows-held.ts` counts any non-empty query value as a search. That
  is right while the only key is `q`. Orders will pass `date` and `status`, so an empty day would
  read as "no match" and keep a search box: PR B names which keys are the search.
- When an older API answers while a search is active, the box is hidden with `q` still set, and
  if the newer API returns, the box comes back empty over rows that are still filtered until
  Clear. PR B clears or shows the search text in that case.

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| D1 | `Paging.number`: `12` and `#12` are 12 with `#`; `7`, `Q7`, `q7` and `#Q7` are 7 with `#Q`; `12a`, `-1`, `0`, 19 digits and empty are none | `domain/PagingTest` (new) | stub |
| D2 | `OrderRules.Status` declares placed, confirmed, delivered, cancelled, in that order | `domain/DomainRulesTest` | guard: passes when written; say so |
| K4 | The order and quote codecs round-trip; they refuse a status that is not the exact text, a number under 1, and each other's tag | `api/CursorsTest` | stub |
| O1 | `GET /orders` answers `{items, nextCursor}`; rows keep `resellerName` and `items` | `api/OrderListApiTest` | the body is an array |
| O2 | Placed, then confirmed, delivered, cancelled; the highest number first within a status; with `date` and without | same | number order |
| O3 | The `limit` and cursor walk with `date` and `status` sent on every request; rows on the second page have their `items` | same | every row, no cursor |
| O4 | An order placed between two pages repeats no row and drops none | same | no cursor |
| O5 | `q=rosa` finds Aling Rosa's orders; `q=12` and `q=#12` find order 12 and not 112 or 120; both narrow within `date` and `status`; `%` and `_` are literal | same | every row |
| C1 | `GET /orders/counts?date=D`: each status's `count` and `total` for that date only; a date with no orders is all zeros | `api/OrderCountsApiTest` (new) | 404, no path |
| C2 | Without `date`: every date; `earliestOpenDeliveryDate` is the earliest date with a placed or confirmed order, and null when there is none | same | 404 |
| C3 | `date=` and `date=tomorrow` are each 422 on `date` | same | 404 |
| C4 | After confirm, deliver and cancel the counts and totals move with the order and agree with the list | same | 404 |
| Q1 | `GET /quotes` answers `{items, nextCursor}` | `api/QuoteListApiTest` (new) | the body is an array |
| Q2 | Highest number first; the `limit` and cursor walk with `status` and `resellerId` kept; a quote created between pages repeats and drops nothing | same | every row, no cursor |
| Q3 | At a pinned time, a sent quote past its last day is on the `status=expired` pages and not on the `status=sent` ones | same | no cursor |
| Q4 | `q=rosa` finds her quotes; `7`, `Q7` and `#Q7` find quote 7 only | same | every row |
| Q5 | `GET /quotes/counts`: one number per status at a pinned time; a sent quote past its last day counts as expired | `api/QuoteCountsApiTest` (new) | 404 |
| V4 | V1 to V3 walk `/api/orders` and `/api/quotes` too | `api/PageParamsApiTest` | 200 or 500 |
| I4 | Orders: B's list, B's `q` for A's reseller name and A's order number, and A's `nextCursor`, show only B's orders; no token is 401 | `api/IsolationApiTest` | as I1 |
| I5 | Order counts: B's are zero and B's `earliestOpenDeliveryDate` is null while A has open orders; no token is 401; a link token is 401 | same | 404 |
| I6 | Quotes: as I4 | `api/QuoteIsolationTest` | as I1 |
| I7 | Quote counts: as I5 | same | 404 |
| S2 | `GET orders/counts` is declared only by `OwnerOrderResource` and `GET quotes/counts` only by `OwnerQuoteResource`; `OrderLists` and `QuoteLists` exist; `Orders` and `Quotes` have no public `list` | `api/ResourceStructureTest` | classes missing |
| W1 | `orderChips(counts)`: All is the sum, each status its count; null counts give no numbers | `web/lib/dashboard/orders.test.ts` | stub |
| W2 | `summarize(counts)`: "51 orders · ₱…" without cancelled, added in centavos, and "2 need confirmation"; null gives null | same | stub |
| W3 | `defaultDeliveryDate(earliest, deliveryDays, next, now)`: the earliest open date, else `next`, else the next delivery day | same | the function still takes a list of orders |
| W4 | `confirmedFooter(counts)`: "2 confirmed orders · ₱3,080.00"; null when there are no counts | same | stub |
| W5 | `quoteChips(counts)`: All and each status; null gives no numbers | `web/lib/dashboard/quotes.test.ts` | stub |
| E7 | Fake API: 51 orders for a date show 50 rows, "All 51" and "Load more"; after it, 51 rows, and still 51 after a Confirm | `web/e2e/demo.spec.ts` | 51 rows at once |
| E8 | Fake API: the Placed chip sends `status=placed`; a search by reseller name narrows the rows and not the chips; "No orders match" | same | no request, no search box |
| E9 | Fake API: with 51 placed orders, the navigation count, the date Orders opens on and the Production run footer are right, and come from `/orders/counts` and not from a list | same | no request to `/orders/counts` |
| E10 | Fake API: Quotes has chips with counts, a chip that asks the API, a search and "Load more" | same | no search box |
| E11 | Fake API in `/__legacy`: Orders and Quotes show every row; chips have no numbers; no summary line, navigation count or Production run footer; no error screen | same | guard for A13; say so |
| E12 | Real stack: 51 orders for one date placed through a link; the chips say 51 with 50 rows shown; search by reseller and by `#number`; a quote search | `web/e2e-real/paging.spec.ts` | no search box |

`OwnerAuthApiTest` and the expired-link walk in `ResellerLinkApiTest` read the committed
contract, so they cover the new paths once OpenAPI is updated; the builder confirms both ran
against them. Every existing fake-API and real-stack spec, the journeys included, must pass
unchanged apart from the `.body.items` moves.

## 5. Commit sequence

PR A, on `pi4-search-pagination`:

1. `docs: plan search and pagination` (this file, alone).
2. The web reads either shape: `test:` G1 to G8 → `feat:` `paging.ts` → `refactor:` every reader
   of `/products` and `/resellers` goes through `loadRows`; nothing on screen changes.
3. Reseller lookup: `test:` L1, L2 → `feat:` `findReseller`, used by Order detail and Quote
   detail → `refactor:` or reason.
4. Cursors: `test:` K1 to K3 → `feat:` `domain/Paging`, `api/Cursors` → `refactor:` or reason.
5. Product pages: `test:` P1 to P4, I1's list and cursor cases, S1 → `feat:` `Results.Page`,
   `Views.Page`, `PageParams`, `Catalog.products`, OpenAPI → `refactor:` or reason.
6. Refusals: `test:` V1, V2 on `/api/products` → `feat:` → `refactor:` or reason.
7. Product search: `test:` P5, P6, V3, I1's search case → `feat:` `Search`, `q` → `refactor:`
   or reason.
8. Reseller pages: `test:` R1 to R4, I2's list and cursor cases, V1, V2 on `/api/resellers`, I3
   → `feat:` `Resellers.list`, OpenAPI → `refactor:` or reason.
9. Reseller search: `test:` R5, V3, I2's search case → `feat:` → `refactor:` or reason.
10. Products screen: `test:` E1, E2, with the fake API's envelope and the removal of the
    `sortProducts` tests → `feat:` `use-rows.ts`, `search-box.tsx`, `load-more.tsx`, the page →
    `refactor:` or reason.
11. Resellers screen and the other readers: `test:` E3, E4 → `feat:` → `refactor:` or reason.
12. Skew and real stack: `test:` E5, E6 → `feat:` whatever they show missing, else say in the
    `test:` body that they pass as guards.
13. `docs:` both READMEs, the playbook's PI4 and W6 rows.

PR B, on `pi4-order-lists`:

1. `refactor:` every reader of `/orders` and `/quotes` goes through `loadRows`; nothing on
   screen changes and no test changes (G1 to G8 already cover it).
2. Numbers and codecs: `test:` D1, D2, K4 → `feat:` → `refactor:` or reason.
3. Order pages: `test:` O1 to O4, I4's list and cursor cases, V4 on `/api/orders`, S2 for
   orders → `feat:` `OrderLists.page`, which replaces `Orders.list`, OpenAPI → `refactor:` the
   cut moves to `Paging`.
4. Order search: `test:` O5, I4's search case → `feat:` → `refactor:` or reason.
5. Order counts: `test:` C1 to C4, I5 → `feat:` `OrderLists.counts`, the path, OpenAPI →
   `refactor:` or reason.
6. Quote pages: `test:` Q1 to Q3, I6's list and cursor cases, V4 on `/api/quotes`, S2 for
   quotes → `feat:` `QuoteLists.page`, which replaces `Quotes.list`, OpenAPI → `refactor:` or
   reason.
7. Quote search: `test:` Q4, I6's search case → `feat:` → `refactor:` or reason.
8. Quote counts: `test:` Q5, I7 → `feat:` → `refactor:` or reason.
9. Order screen logic: `test:` W1 to W4, replacing the `sortOrders`, `countByStatus`,
   `summarize` and list-based `defaultDeliveryDate` tests → `feat:` → `refactor:` or reason.
10. Orders, the shell and Production run: `test:` E7 to E9, with the fake API → `feat:` →
    `refactor:` or reason.
11. Quotes screen: `test:` W5, E10 → `feat:` → `refactor:` or reason.
12. Skew and real stack: `test:` E11, E12 → `feat:` or guards, as in A.
13. `docs:` both READMEs, the playbook's PI4 row done.

## 6. Decisions

### Decided here, Jason can overturn

These were decided by Claude, the planner, on 2026-12-03, because Jason has delegated decisions
that would otherwise block the work (as relayed to the planner by the session that launched
it). **None of them is Jason's own answer.** The builder builds them and does not stop. A
different answer is a follow-up cycle before the PR merges.

1. **Two pull requests**, split by list: A is products and resellers with the machinery, B is
   orders and quotes with the counts. Why: about 23 cycles; A's lists have no status chips, B's
   need the count endpoints; each PR is a working slice.
2. **The answer becomes `{items, nextCursor}` on the same paths**, as W6 says, not a bare array
   with the cursor in a header. Why: a header cannot tell "last page" from "older API", so an
   ignored `q` would show every row as a match; and an older tab given 50 rows as an array
   would show wrong totals silently, where the envelope stops it loudly (Orders on a date with no orders is the one page that shows wrong text, see the skew table). Cost: an open tab from
   before this release must be reloaded. Alternative if that is not acceptable: new paths and
   the old ones kept for a release.
3. **Page size 50, 1 to 200, refused outside it** rather than clamped. Why: W6's numbers; the
   spec's v1 ceilings (50 products, 200 resellers, 200 orders a date) fit one request; refusing
   is the rule for every validated input.
4. **The cursor is the last row's sort key in base64url JSON: no tenant, no signature, checked
   on the way in.** Why: a forged cursor can only move the caller within their own rows, so a
   signature would protect nothing and would add a secret to manage (ADR 0011).
5. **Order of rows.** Products: active first, then as created, which is today's order and the
   reseller's price list order. Resellers: by name. Orders: by status as UI design 6.3 lists
   them, newest first. Quotes: newest first. Why: only Resellers changes on screen, and a list
   of 300 people is read by name.
6. **`q` matches** a product's name; a reseller's name; for orders and quotes the reseller's
   name or the exact number. Case-insensitive substring. Mobile numbers are not searched. Why:
   a search by mobile would put mobile numbers into request addresses that edge logs keep.
7. **No index, no `pg_trgm`, no migration.** Why: every query is inside one tenant, on indexes
   that exist; a substring scan of a tenant's own names is small; an extension needs rights and
   a measured need. If a pilot's numbers show otherwise it is one expand-first migration and no
   code change.
8. **Two count endpoints**, `/orders/counts` and `/quotes/counts`, not narrowed by the search.
   Why: the chips, the summary line, the navigation count, the default date and the Production
   run footer cannot be computed from one page; counting per keystroke buys little.
9. **"Load more", and a search that runs on Enter or its button**, with the text kept out of
   the page address. Why: no page arithmetic, no timer logic, fewer requests, and names stay
   out of browser history.
10. **The other readers follow the cursor**: New quote and Price tiers read every page; Order
    detail and Quote detail find their reseller with a search. Why: no new endpoint and no new
    screen design. A searchable picker and a per-tier count are follow-ups.
11. **Not paged here**: delivery reports, price tiers, the tier price editor, and everything a
    reseller sees. Why: the roadmap names four lists; tiers are a handful; the reseller's price
    list is one form that must work with no script.
12. **Orders search stays within the chosen delivery date.** Why: the screen is the day's work.
13. **An empty `limit=`, `after=` or `q=` is refused**, as an empty `status=` is (CR8).
14. **Words**: "Search products" (and resellers, orders, quotes), "Search", "Clear", "Load
    more", "No products match “toc”.", and for orders the hint "Reseller or order number".

Follow-ups this plan proposes for the board, not started and not prioritised by Jason: page the
delivery reports list and the tier price editor; a searchable reseller and product picker on
New quote; `resellerCount` on a price tier; finding an order by number across every date.

### Open for Jason

Nothing here blocks the build. Three things only he can settle, none needed to start:

1. `county-architecture`: the functional spec's section 9 line and section 12 row on search and
   paging, and the roadmap's increment 4, need to say this is built. Not part of these PRs; say
   who updates them.
2. Decision 2's cost, before the first deployment that has real users: whether a forced reload
   of open dashboards is acceptable for a release that changes a list's shape.
3. Names now travel in `GET` query strings, which edge logs keep: a product or reseller search
   puts the text in `q`, and `findReseller` sends a reseller's full name on every Order detail and
   Quote detail view. Before, no name was in an address. The alternative is a `GET
   /resellers/{id}` endpoint, which decision 10 left out; it is not built. Jason decides whether a
   name in a logged address is acceptable for the first deployment with real users, or whether
   that endpoint comes first (CLAUDE.md: never log tokens, order links or mobile numbers; names
   are not on that list, and mobile numbers are never searched or sent in `q`).

## 7. Playbook row

For the status board when PR A opens (the builder updates it as each PR lands), and W6 becomes
"planned as PI4":

| ID | Item | Priority | Status | Blocked by |
|---|---|---|---|---|
| PI4 | Search and pagination (parity increment 4; W6): keyset paging and search on orders, products, resellers and quotes | P1 (W6); accepted by ADR 0020 | planned (`docs/superpowers/plans/2026-12-03-search-and-pagination.md`; two pull requests, no migration. A, branch `pi4-search-pagination`: `limit`, `after`, `q` and `{items, nextCursor}` on `GET /products` and `GET /resellers`, `Paging`, `Cursors`, `PageParams`, `Search`, a search box and "Load more" on Products and Resellers, and a dashboard that reads an older API's bare arrays; the OpenAPI contract changes. B, branch `pi4-order-lists` stacked on A: the same on `GET /orders` and `GET /quotes`, `OrderLists`, `QuoteLists`, `GET /orders/counts` and `GET /quotes/counts`, and Orders, Quotes, the navigation count and Production run reading them; the OpenAPI contract changes. The plan's section 6 lists 14 decisions made by Claude under Jason's delegation, which he can overturn; open dashboards must be reloaded after this release) | — |
