# Plan: exports and import

Date: 2026-12-23. Work item: `PI8`, parity increment 8 of
`county-architecture/design/2026-12-01-itemcount-parity-roadmap.md` (ADR 0020). ADRs that govern
it: 0009 (the schema works for the previous release), 0012 (an order's lines never change, so a
file reads them as captured), 0013 and 0015 (tenant from the credential, a foreign row is a 404,
the idempotency key is checked under the business lock, lock order), 0017 (an order total is the
sum of its rounded lines), 0019 and 0021 PD2 (no receipt, no invoice; a money document is
supplementary and says so), 0021 PD5 and 0022 (who may call what; deny by default). No `PD`
decision blocks it and it needs no new ADR (section 6).

Planned against `main` at `972e0ef`. Refreshed 2026-12-24 on branch `pi8-exports-and-import-a`,
cut from `pi7-delivery-calendar` at `c31ed92` (H3, E2E1, PI6 and PI7), just before the build:
section 8 lists what was checked and what changed. The counts below are that base's.

**Two pull requests, one plan.** About 25 cycles together.

| PR | Branch | Contents | Migration |
|---|---|---|---|
| A | `pi8-exports-and-import-a`, on `pi7-delivery-calendar` | Four CSV files for a period, the reseller statement, the Reports screen | none |
| B | the run's branch for B, stacked on A | Import of products and of resellers from a CSV file, the Import screen | `V17__import_batches.sql`, the table `import_batch` |

Each ships alone. A only reads. B adds the two writes and changes nothing A built.

## 1. Scope and non-goals

The source. Roadmap increment 8: "CSV of orders and sales by reseller, product and period;
reseller statement; CSV import of products and resellers" (M, 2 PRs, needs 4). Roadmap section 6:
"CSV upload carries formulas or oversized files: Size and row limits; cells validated like the
JSON inputs; exports prefix cells that start with `=`, `+`, `-`, `@` (8)". ADR 0019: "No screen,
export or message may call a county order or payment record a receipt or invoice." ADR 0021 PD2:
"Every county document that shows money (an order, a statement of account in increment 8 [...])
is a supplementary document. It is never called an invoice or a receipt and carries the line
'THIS DOCUMENT IS NOT VALID FOR CLAIM OF INPUT TAX'." ADR 0021 PD5: "Only the owner changes what
costs money or grants access". Gap analysis 4.8: "orders CSV and a per-reseller statement".

In scope:

- PR A: four files the owner downloads for a period of delivery dates: the orders, and sales by
  reseller, by product and by delivery date. A statement of account for one reseller and a period,
  as a page the owner prints. A Reports screen.
- PR B: the owner creates products, or resellers, from a CSV file. An Import screen.

Non-goals (YAGNI):

- No PDF, no XLSX, no emailed or scheduled report, no file kept on the server: a file is built
  for one request and forgotten.
- No report table or chart on screen, no export of the product list, the reseller list, quotes,
  delivery reports or staff, no statement on the reseller's link. Nothing under
  `/api/order/{token}` changes.
- No update, delete or price change by import: it only creates. No import of orders, tiers, tier
  prices or staff. No dry-run endpoint.
- No CSV parser in the API, no multipart upload, no new runtime dependency in `api/` or `web/`.
- No TIN, VAT, serial number, receivable or payment record (ADR 0019; increment 16).
- No audit entry for a download, and no new audit action, area or sentence: an import is
  recorded as the creates it makes (decision 17). No rate limiting in the API.
- The functional spec's "nothing is deleted or exported in v1" and its section 12 row are in
  `county-architecture`; this item does not edit that repository.

## 2. Threat model

Assets: resellers' names and mobile numbers, in bulk; a business's sales figures, prices and
orders; reseller order links (must never leave in a file); the product and reseller lists an
import writes to; the claim a printed statement makes.

Actors: owner; staff member; removed staff member; reseller holding a link (writes the order note
a file later carries); anonymous caller; owner or staff of another tenant.

Entry points: `GET /api/exports/orders`, `/exports/sales-by-reseller`, `/exports/sales-by-product`,
`/exports/sales-by-date`, `GET /api/resellers/{id}/statement` (A); `POST /api/imports/products`,
`POST /api/imports/resellers` (B); every text a file carries (reseller name, product name, order
note); the file the owner picks on the Import screen; the Reports, Statement and Import screens.

| # | Abuse case | Control | Test |
|---|---|---|---|
| A1 | Staff member downloads every reseller's mobile number and the sales, or imports products (prices) or resellers in bulk | All seven operations are `OWNER`: 403 from `AccessFilter` before a parameter, a body or a row is read | R1, R2, E2, E7 |
| A2 | A new operation ships with no stated access, or a new mutation without saying whether it is recorded | Undeclared is owner only at run time; `AccessTable` pins the seven rows and `AuditTable` the two imports | S1, S2 |
| A3 | Removed staff member, or a signed-in user with no business, calls them from an open tab | Membership read on every request: 404 | R1, R2 |
| A4 | Anonymous caller, or a link token sent as the bearer | `@Authenticated`: 401 | `OwnerAuthApiTest` walk (`NAMED` gains the seven), I1, I3 |
| A5 | Owner or staff of tenant B reads A's orders, sales or a statement of A's reseller | Tenant from the verified subject in every query; A's reseller id is the same 404 as an unknown one | I1, I2, E5 |
| A6 | Tenant B imports into A, learns from a duplicate error that A has a name or a number, or replays A's idempotency key to read A's result | Rows are created in the caller's tenant; duplicates and keys are looked up inside it | I3 |
| A7 | A tenant, reseller, token, link expiry or status named in a query or a row | Never read: exports take two dates; a row is an `Inputs.Product` or `Inputs.Reseller`, extra fields ignored; the server issues the link | I1, B6, B9 |
| A8 | Formula injection into the owner's spreadsheet: a reseller's note `@SUM(...)`, a reseller named `=HYPERLINK(...)`, a product named `-2+3` | `Csv.text` puts `'` before a cell whose first character after leading white space is `=`, `+`, `-`, `@` or a full-width form of one. One rule for every text cell, no exception | D2, X4, E5 |
| A9 | A cell breaks out of its cell or its row with `"`, `,`, a tab or a line break | Every text cell is inside double quotes with `"` doubled; numbers and dates are written from typed values | D1, X4 |
| A10 | A formula arrives by import | Stored as the text it is, validated as the JSON inputs are, shown as React text, neutralised when a file is written | B7, E8, X4 |
| A11 | A period of ten years, or a busy month, exhausts memory, or a file is cut short without saying so | At most 366 days; at most 20 000 rows a file and 1 000 orders a statement, read with `limit + 1`; more is refused on `to`, never truncated | V2, V3, T2 |
| A12 | An oversized or malformed upload | Request bodies over 1 MB are 413; 1 to 500 rows; every field bounded. In the browser: 1 MB before reading, and a reader bounded in rows, columns and cell length | Z1, B2, B9, CS2, CS3 |
| A13 | Names or mobile numbers end in a request address, a file name, a log, a cache or an error | Export addresses hold two dates, the statement's a reseller id and two dates, import data travels in the body; the file name is constants and validated dates; `no-store`, no referrer; no logger in `src/main`; no answer repeats a cell | X1, W4, E1, B3, L1 |
| A14 | An order link leaves in a file | No file has a token or link column; no row record has such a component | G1, X1 |
| A15 | A statement is passed off as a BIR invoice or receipt | Titled "Statement of account"; carries "THIS DOCUMENT IS NOT VALID FOR CLAIM OF INPUT TAX"; no serial number, TIN or VAT; the words invoice and receipt appear nowhere | T3, W7, E3 |
| A16 | A retried or double-clicked import creates everything twice | An idempotency key, checked under the business lock before any rule; `UNIQUE (tenant_id, idempotency_key)`; the screen keeps one key per chosen file | B5, B11, C1, IM4, E7 |
| A17 | A key reused for the other kind of import | 409 "Idempotency key already used", nothing shown | B5 |
| A18 | Duplicate rows in one file or against existing rows | Each is an error on its row and nothing is written; the unique indexes stay the authority (409, rolled back) | B4, B10, C2 |
| A19 | Half an import is written | One transaction; any refused row refuses the file | B3, C2 |
| A20 | Import bypasses what a single create enforces: the money ceiling, the unit rule for a minimum, the mobile form, the server-issued 90-day link | The same input records and the same creation code as `POST /products` and `POST /resellers` | B2, B8, B9 |
| A21 | SQL through a date or a cell | Bound parameters; dates are typed after an exact-form check | V1, B7 |
| A22 | A header injected through the file name | Constants and two validated ISO dates; never a business or reseller name | X1 |
| A23 | A browser renders a file as a page | `Content-Disposition: attachment`, `X-Content-Type-Options: nosniff`, `text/csv` | X1 |
| A24 | A file in another encoding imports garbled names | UTF-8 only, decoded strictly; anything else is refused with what to do | CS3 |
| A25 | Version skew shows staff a control that works, or wrong figures | The API refuses whatever a page shows; an older API's 404 reads as "Could not download, try again" | E2, E7 |
| A26 | An import sets up to 500 prices or issues up to 500 links and the audit log (PI6) does not say who did it | Each created row writes the entry a single create writes, in the import's transaction, with the importing owner as actor: `product_created` with its five values, `reseller_created` with no field | AU1, S2 |
| A27 | A refused or replayed import leaves entries for rows that were not created, or an import puts a reseller's name or number in the log's tables | The entries commit or roll back with the rows; a replay answers before any create; `reseller_created` carries no value (PI6) | AU2, AU1 |

Residual risks, accepted:

| # | Residual risk | Control |
|---|---|---|
| X1 | A downloaded file is outside county: names and mobile numbers on the owner's device | Owner only; the Reports screen says "These files hold your resellers' names and mobile numbers. Keep them safe." |
| X2 | Staff still read the same rows a page at a time through the `MEMBER` lists | As today (ADR 0022); only the bulk file and the money document are owner only |
| X3 | A guarded cell shows its leading `'` in a spreadsheet | Documented in `api/README.md`; mobile numbers are written as `0917 123 4567`, so they need none |
| X4 | The same key sent again with other rows answers the first import and creates nothing | As a replayed order does (ADR 0013); the screen mints a key per chosen file |
| X5 | An owner's script exports in a loop | Each request is bounded (A11); rate limiting stays at the edge. Load is not tested |
| X6 | One import puts up to 500 entries on the Audit log, ten pages of fifty, above an older change | PI6's X3, which already accepts it for single creates: nothing is lost, each entry names the owner, the area chips narrow the list, and only the owner can import |

Logs gain nothing. Responses stay `no-store` with no referrer.

## 3. Design

### The four files (PR A)

`GET`, `OWNER`, query `from` and `to`: both required, exactly `YYYY-MM-DD`, delivery dates,
inclusive at both ends, `to` not before `from`, at most 366 days counting both. Refusals are 422
`application/problem+json` keyed by the parameter: "Enter a date such as 2026-11-05" (missing,
empty, not a date); on `to` "Use a date on or after the start date", "Use a period of at most 366
days", "Too many rows for one file: use a shorter period".

The answer is `200 text/csv; charset=utf-8` with `Content-Disposition: attachment;
filename="county-<name>-<from>-to-<to>.csv"` and `X-Content-Type-Options: nosniff`. A period with
no rows is the header alone.

| Path and `<name>` | Columns, in order | One row per | Order |
|---|---|---|---|
| `exports/orders` | Order, Placed at (Manila), Delivery date, Status, Paid, Reseller, Mobile, Product, Unit, Quantity, Unit price, Line total, Note | order line, of every order in the period whatever its status | delivery date, order number, line id |
| `exports/sales-by-reseller` | Reseller, Mobile, Orders, Sales, Paid, Unpaid | reseller with a delivered order | `lower(name)` by the database, then id |
| `exports/sales-by-product` | Product, Unit, Quantity, Sales | product on a delivered order | product id (price list order) |
| `exports/sales-by-date` | Delivery date, Orders, Sales, Paid, Unpaid | delivery date with a delivered order | date |

Sales are delivered orders only. `Sales` is the sum of order totals (of line totals, by product),
`Paid` the part whose order is marked paid, `Unpaid` the rest. Because an order total is the sum
of its lines (ADR 0017), the three sales files add up to the same figure, and to the delivered
`Line total`s of the orders file. The orders file has the line's captured product name, unit and
price (ADR 0012) and the reseller's current name; sales by product has the product's current name,
as the production run does. Each file is one query, so two files read a minute apart can differ.

### How a file is written

- UTF-8 starting with the byte order mark, so Excel on Windows reads `Ñ` right. Comma between
  cells. Every record, the last included, ends CRLF. No `sep=` line, no totals row.
- Text cells (the header, names, mobile, unit, note): always in double quotes, `"` doubled, line
  breaks kept inside the quotes, and the guard of A8.
- Money: plain decimal with two places and a point, no sign, no separator (`1234.50`).
  Quantity: as the API writes it, without trailing zeros (`10`, `1.5`, `0.333`). Both from
  `toPlainString()`, never an exponent. Counts and order numbers: whole numbers.
- Dates `2026-12-23`. Placed at: Manila wall time, `2026-12-23 14:05:09`. Status: the enum's wire
  text. Paid: `yes` or `no`.
- Mobile: `0917 123 4567`, the form the dashboard shows and the import reads back; Excel keeps it
  as text with its zero.

### Statement (PR A)

`GET /resellers/{id}/statement?from=&to=`, `OWNER`, the same period rules. `StatementView
{resellerId, resellerName, resellerMobile, from, to, generatedAt, orders: [StatementOrderView {id,
number, deliveryDate, total, paid}], delivered, paid, unpaid}`: the reseller's delivered orders in
the period by delivery date then number, and their totals. `generatedAt` is the injected clock's
time, read after the rows. Another tenant's or an unknown id is 404; more than 1 000 orders is a
422 on `to`. It records nothing and has no number.

### Import (PR B)

The browser reads the file; the API takes typed JSON (decision 11).

- `POST /imports/products` with `{idempotencyKey, rows: [Inputs.Product]}` and `POST
  /imports/resellers` with `{idempotencyKey, rows: [Inputs.Reseller]}`, both `OWNER`. `rows` is 1
  to 500 ("Send 1 to 500 rows"); `idempotencyKey` a UUID. A row is exactly the body of `POST
  /products` or `POST /resellers`, validated by the same constraints.
- 201 `ImportView {created}`. The same key again for the same kind is 200 with the first answer and
  creates nothing; for the other kind it is 409 "Idempotency key already used".
- All or nothing. Every refused row is in one 422, keyed `rows[i].<field>`, and nothing is written.
  Boundary errors (bean validation) come first; then, in the service, one message per row, the
  first that applies:

| Kind | Key | Message |
|---|---|---|
| products | `rows[i].minOrderQuantity` | the existing unit message of `Catalog` |
| products | `rows[i].name` | "This name is in the file more than once" (an earlier row that is created active has it, ignoring case and outer spaces) |
| products | `rows[i].name` | "An active product already has this name" (`lower(name) = lower(:name)`, compared by the database) |
| resellers | `rows[i].mobile` | "Enter a Philippine mobile number" |
| resellers | `rows[i].mobile` | "This number is in the file more than once" (the normalised number) |
| resellers | `rows[i].mobile` | "Another reseller already has this number" |

- The Java name comparison makes the message specific. It is slightly wider than the index: names
  in one file that differ only by a rare form of a letter, such as a long s for an s, are refused
  as repeated, though the database would accept both. Past it, `unique_active_product` and `UNIQUE
  (tenant_id, mobile)` decide: a pair only the database sees as equal, or a create that commits
  during the import, is the existing 409 "A record with those details already exists" and the
  import rolls back.
- Order inside the transaction: the caller, by ids only (`Tenants.caller`); the business row
  locked for writing (`Tenants.locked(caller)`); the key looked up (a replay answers here, before
  any rule, or every retry of a finished import would be refused as duplicates); the rules; the
  creates, each followed by its audit entry; the `import_batch` row. The clock is read once, after
  the lock: that instant is every link's start, every entry's `at` and the batch's `created_at`.
- An imported reseller is `invited` with a new link for 90 days, as from `POST /resellers`, and
  has no delivery days of its own (PI7): the business's days apply until the owner sets them.
- Audit (PI6): a row created by an import is recorded exactly as a single create is, by the same
  code: `PRODUCT_CREATED` on the product with `AuditChanges.created`, `RESELLER_CREATED` on the
  reseller with no field, actor the importing owner. A refusal and a replay record nothing.

### Classes

`domain` (pure):

- `Csv` (new): `text`, `money`, `quantity`, `date`, `timestamp`, `file(header, rows)` (the byte
  order mark and CRLF).
- `Period(from, to)` (new) with `MAX_DAYS`; `ReportRows` (new): the records `OrderLine`,
  `ResellerSales`, `ProductSales`, `DateSales`, and `MAX_ROWS` (20 000), `MAX_STATEMENT_ORDERS`
  (1 000). They are not `Results`: a file has no `Views` to mirror, so the exact-header tests and
  G1 pin what leaves.
- `PhilippineMobile.display(stored)`. `Results.Statement`, `Results.StatementOrder` (A),
  `Results.ImportSummary` (B), each mirrored in `Views` (`PackageDependencyTest` requires the
  pair). `ImportKind` (`PRODUCTS`, `RESELLERS`, a `Wire` enum) (B). `Requests.Reseller(name,
  mobile)` (B): a reseller row as the service takes it; `Requests.Product` already exists.

`persistence`:

- `Reports` (new): `orderLines`, `salesByReseller`, `salesByProduct`, `salesByDate`, each `(subject,
  Period)`, one parameterised JPQL projection with `setMaxResults(MAX_ROWS + 1)`; the status is
  bound from `OrderRules.Status.DELIVERED` (`StatusLiteralTest`).
- `Statements` (new): `statement(subject, resellerId, Period)`, with the clock.
- `Imports` (new, B): `products(subject, List<Requests.Product>, key)` and `resellers(subject,
  List<Requests.Reseller>, key)`, one method per action; `ImportBatch` (entity). It injects
  `Tenants`, `Catalog`, `Resellers` and the clock, and never `AuditLog`: `AuditStructureTest`
  keeps one writer, and the entry is written where the row is.
- **Split instead of grown:** the import copies neither the create rules nor the audit call.
  `Catalog.createProduct` gives up everything after its caller lookup to a package-private
  `add(Caller, Instant, Requests.Product)`, and `Resellers.create` to `add(Caller, Instant, name,
  normalised mobile)`: each persists the row and writes its entry, and the import calls them with
  its own caller and its one instant. The unit rule of `Catalog.minimum` becomes a package-private
  check that answers its message, which `minimum` throws and the import collects by row; the
  mobile rule is already `PhilippineMobile.normalize`. Both extractions are the `refactor:` of
  their import cycle. `Catalog` is 119 lines and `Resellers` 205; `Orders`, `OrderLists`, `Owners`
  and `OwnerResource` are not touched.

`api`:

- `Periods` (new): reads `from` and `to` from the raw query, as `PageParams` does, so an empty
  value is seen; throws `Problem.field`. The parameters are `String` (a typed date makes JAX-RS
  answer 404).
- `ReportCsv` (new): one method per file, rows to bytes through `Csv`. `ReportViews` (new): the
  statement's wire form, as `AuditViews` and `DeliveryCalendarViews` are for theirs.
- `OwnerReportResource` (new): the four exports and the statement. `OwnerImportResource` (new, B):
  the two imports. Both are `@Authenticated` with `@Requires(Access.OWNER)` on each method, as
  `OwnerAuditResource` is. `OwnerResource`, `OwnerResellerResource` and `OwnerCatalogResource` do
  not grow.
- `Inputs.ProductImport`, `Inputs.ResellerImport` (B); `Views.Statement`, `StatementOrder`,
  `ImportSummary`.

### Locks (ADR 0013, ADR 0015)

PR A takes none. An import locks the business row for writing, before it first reads it
(`Tenants.caller`, then `Tenants.locked(caller)`, as `BusinessSettings.save` and the calendar
saves do), and nothing else: it waits for a placement that holds the row, and two imports of one
business run one after the other. The rows it inserts, `import_batch` and the audit entries
included, are not lock targets. `api/README.md`'s lock note gains this as a paragraph, beside the
one on the owner's saves, not as a numbered target.

### Migration (PR B)

`V17__import_batches.sql` (V15 is PI6's audit log, V16 PI7's delivery calendar). Expand-first
(ADR 0009): one new table that no earlier release reads or writes.

`import_batch(id, tenant_id → business, kind VARCHAR(9) CHECK IN ('products','resellers'),
idempotency_key UUID, created_count INTEGER CHECK 1 to 500, created_by_user_id → app_user,
created_at TIMESTAMPTZ)`, all not null, `UNIQUE (tenant_id, idempotency_key)`, `UNIQUE (tenant_id,
id)`, each unique and check constraint named as V16 names its own. It holds no name and no
number, and the audit tables do not refer to it.

`application.properties` (B): `quarkus.http.limits.max-body-size=1M`, for every request body
(decision 12).

### OpenAPI

`./gradlew updateOpenApi`, the diff committed in the `feat:` that causes it.

- A: the four `exports/*` paths (`from`, `to` required, `format: date`; `200` as `text/csv`, a
  string) and `/resellers/{id}/statement` with `StatementView` and `StatementOrderView`.
- B: `/imports/products` and `/imports/resellers` with their request schemas and `ImportView`.

### Web

PR A:

- `lib/dashboard/api.ts`: the 401 retry moves out of `callApi` into `sendApi`, which answers the
  `Response`; `request` takes an `accept`. `lib/dashboard/download.ts` (new): `downloadFile`
  fetches with the bearer token and `accept: text/csv` and answers the blob, or throws `ApiError`.
  A download is a `fetch`, never a link: no address carries a token.
- `lib/dashboard/reports.ts` (new): the four files' names and labels, `readPeriod(from, to)`
  (the API's rules and messages), `defaultPeriod(now)` (the first of the Manila month to the Manila
  today), `exportPath`, `exportFilename`, `downloadFailure`.
- `lib/dashboard/statement.ts` (new): `STATEMENT_TITLE`, `NOT_FOR_INPUT_TAX`, `statementPath`,
  `statementFailure`.
- `app/(dashboard)/reports/page.tsx` (new, inside `OwnerOnly`): two date inputs, a button per
  file, the line of X1. `_components/download-button.tsx` (wiring: object URL, a temporary
  `download` anchor, revoke). Since SF1, 2026-12-24, the save step is `lib/dashboard/save-file.ts`,
  which revokes the URL 40 s after the click, and the button passes it the browser's part.
- `app/(dashboard)/resellers/[id]/statement/page.tsx` (new, inside `OwnerOnly`): the period, the
  print header and Print button of Production run, the table in a `tableScroll` box, the totals,
  the line. Resellers gains a Statement link per row for the owner. That page is 336 lines of the
  340 `structure.test.ts` allows, since PI7's Delivery days button, so the row's actions move to
  `_components/reseller-actions.tsx` in the `feat:` that adds the link: the limit test stays green.
- `roles.ts`: `Reports`, `ownerOnly` and `roleNamed`, the eleventh link, after Audit log.
  `proxy.ts`: `DASHBOARD` gains `/reports`; the matcher gains `/reports`, and its `/resellers`
  becomes `/resellers/:path*`, which `structure.test.ts` requires once a page nests under it.
- `lib/api-types.ts`: `StatementView`, `StatementOrderView` (and `ImportView` in B), by hand.
- `e2e/fake-api.mjs`: the five operations, in `OWNER_ONLY`, 404 under `/__legacy`.

PR B:

- `lib/csv/read.ts` (new): `readCsv(text)`, an RFC 4180 reader of about sixty lines: quoted cells,
  doubled quotes, line breaks inside quotes, CRLF, LF or CR, a leading byte order mark dropped,
  blank lines skipped; refuses an unterminated quote, text after a closing quote, a NUL, more than
  501 records, 20 columns or 1 000 characters a cell. `lib/csv/decode.ts` (new): `decodeCsv(bytes)`
  refuses more than 1 000 000 bytes, then decodes UTF-8 strictly, else "Save the file as CSV UTF-8
  (Comma delimited) and try again".
- `lib/dashboard/import.ts` (new): the columns (`name, unit, price, minimum`, the last optional;
  `name, mobile`), matched on the first line in any order and case, an unknown, missing or repeated
  column refused; `readProductRows` and `readResellerRows` (typed rows, or errors with the file's
  line and column, using `validateProductName`, `readPrice` and `parseQuantity`; the unit in any
  case; the mobile as typed, for the API to judge); `importBody`, `importErrors` (`rows[3].price`
  is line 5, Price), `importFailure`, `templateCsv(kind)`, `newDraft(rows, newKey)`.
- `app/(dashboard)/import/page.tsx` (new, inside `OwnerOnly`): a section per kind: choose a file,
  see how many rows and every error by line, Import (disabled while a row is wrong), "Imported 3
  products", and a template to download, with a line that says to replace its example row
  (decision 18). Products and Resellers each gain one link for the owner.
- `proxy.ts`: `/import`. `e2e/fake-api.mjs`: the two operations with the key and the row rules,
  in `OWNER_ONLY`, 404 under `/__legacy`, and a test hook that fails the next import once.

### Hooks into the items built before this one

Read from the code on the base (`c31ed92`), not from the earlier plans.

- **H3.** `quarkus.flyway.ignore-future-migrations=true` is in `application.properties`, so a
  release built from H3 on starts on V17 and the rollback rows below are live. H3 added no
  operation and no table this item touches. `NewerSchemaStartTest` needs no change for V17.
- **PI6 (audit log).** `AGENTS.md` now carries the rule: every mutation is written to the audit
  log in its transaction, or says why not, in a row of `AuditTable`, and `AuditCoverageTest`
  fails the build the moment the contract has a mutation without one. So the row, the operation
  and the writing land in one cycle, never in a later one. Both imports are recorded and take no
  reason: `AuditTable.RECORDED` gains `POST imports/products` with `PRODUCT_CREATED` and `POST
  imports/resellers` with `RESELLER_CREATED`. No `Audit.Action`, `Area`, `Field` or `Kind` is
  added, so `AuditTest`, the enumerations `Views.AuditEntry` lists by hand, `audit.ts` and the
  README's "25 kinds of change" stand. PI6's plan left "one entry or one per row" to this item:
  one per created row (decision 17). `import_batch.created_by_user_id` names who imported; the log
  has no entry for the batch itself. PR A adds only `GET`s, which `AuditTable` does not list.
- **PI7 (delivery calendar).** A file reads the delivery date stored on the order, so days
  without delivery and weekday cut-offs change nothing here. `Inputs.Reseller` and
  `Inputs.Product` are as they were, so the columns stand. `Results.Reseller` gained
  `deliveryDays`: an imported reseller answers an empty list (B8). `Resellers.create` still takes
  a name and a mobile.
- **E2E1.** The fake API dates by its pinned clock (`POST /__now`), never the real date, and
  E2E1 was a test that went red when the real date moved. E1 and E3 type both dates of the period,
  so no file name or row they assert depends on the day the test runs.

### Pinned tables and counts this item changes

The numbers are the base's; in brackets, what PR A and then PR B leave. Each row goes in with the
`test:` commit of the cycle that adds its operation, so the counts move one operation at a time.

- `AccessTable.LEVELS`: 53 rows (5 `SIGNED_IN`, 25 `MEMBER`, 23 `OWNER`) gain five `OWNER` rows
  in A and two in B (58, 60 rows; 28, 30 `OWNER`). `validQuery` answers
  `?from=2026-12-01&to=2026-12-31` for the five reads. `validBody` answers, for each import, a
  new UUID and one row whose name and number no other walk body uses.
- `OwnerAuthApiTest.NAMED` gains the five paths, then the two.
- `ResourceStructureTest`: `AREAS` gains `resellers/{id}/statement` beside the reseller's
  `delivery-days` entry, `exports`, and in B `imports`; a test per new resource that it is
  `@Authenticated` and declares exactly its operations, all `OWNER`, as `theAuditLogIsOnlyRead...`
  does; `beforePi5()` gains a fourth `removeIf`, for `exports`, `resellers/{id}/statement` and
  `imports`, so its 41, 3, 25 and 13 stand.
- `AuditTable.RECORDED`: 25 rows gain two in B (27). `AuditCoverageTest`'s count, whose method
  name spells its numbers, goes from 33 mutations and 25 recorded to 34 and 26 with the product
  import, then 35 and 27 with the reseller import. A changes neither.
- `StaffAccessApiTest` reads the table and the committed contract, so its walks cover the seven
  once both are updated; `urlIn` already puts the world's reseller in `resellers/{id}/...`. PI6's
  walk `theStaffWalk...LeavesNoAuditEntry` then covers both imports with their valid bodies. One
  helper changes in B: `everythingOf` also reads `import_batch`.
- `api/README.md`: "23 are `OWNER` only" becomes 28 and names the five, then 30 and names the
  two. The Audit log paragraph gains one sentence on imports.
- Web: `roles.test.ts` (the owner's eleven links; the test of an API with no roles names Reports
  with Staff and Audit log), `structure.test.ts` (guarded paths), the fake API's `OWNER_ONLY`.
  PI6's app bar test walks every owner link at 900, 1100 and 1280 px, so it covers Reports once
  the link exists and must hold with CI's wider font too.

### Version skew and rollback

| Mix | What happens | Why it is safe |
|---|---|---|
| New web, older API | Reports shows (the API said `owner`); a download, a statement or an import is 404. An API from before staff sends no role, so no Reports link | "Could not download, try again", "Could not load the statement, try again", "Could not import, try again". Nothing is written. E2, E7, W6 |
| Older web (open tab), new API | No existing response changes shape in A or B; no existing request is near 1 MB (the largest valid body is a 50-line quote) | The tab only lacks the new screens |
| Between A and B | No Import screen and no import operation | A is read only |
| New web (B), A's API | The Import page is reachable; the request is 404 | Nothing is written |
| Rollback from B to A's release, or to PI7's or PI6's (built from H3 on) | It starts: Flyway ignores V17 and warns at each start, and Hibernate validates because nothing that release maps changed. It never reads or writes `import_batch`, so no constraint of V17 can refuse what it does (H3's R8). Imported products and resellers are ordinary rows and stay, with their audit entries; the body limit returns to the default | Expand-first. After a roll forward a key still replays |
| Rollback to a release built before H3 (up to county #42) | It never starts on V15 or later, and the chart's `maxUnavailable: 0` keeps this release serving | H3's plan. Do not force it with `QUARKUS_FLYWAY_IGNORE_FUTURE_MIGRATIONS` |
| After a rollback, B is reverted on `main` | `V17__import_batches.sql` stays on `main`, unchanged | H3's R7 and the Roll back row of `deploy/README.md` |
| Rollback from A | Nothing was stored | A is read only |
| Mixed pods in a rollout | A retried import may reach the old pod (404), then the new one with the same key | The key makes the second attempt the only create |

### Not verified here

Context7 was not available to the planner, at the first writing or at the refresh. One of the
three library behaviours is now read from the build's own jar: `quarkus-vertx-http` 3.40.1.2 in
the Gradle cache documents `quarkus.http.limits.max-body-size`, a run-time `MemorySize` whose
default is `10240K`. Two are still stated from memory, and the builder's first failing test of
each decides: that a body over the limit is a 413 (Z1), and from which layer; that a refusal from
a `text/csv` operation still leaves as `application/problem+json` when the caller sent `Accept:
text/csv` (V1). So are the schema names the generator gives the import bodies. If Z1 shows the
413 leaving through `Problems`, `Problem.title` gains 413, which it lacks today and would title
"Internal Server Error".

### Docs, in each PR

`api/README.md` (the operations, a paragraph on files and one on import, the access counts and
the audit sentence of the section above, the lock paragraph in B), `web/README.md` (the layout
rows), `web/e2e-real/README.md` (the specs), `docs/agent-playbook.md` (the status board of its
section 3 gains this plan's section 7 row, after PI7). Deploy note for B: request bodies over
1 MB are refused.

## 4. Test list

"Stub" means the smallest signature that throws (`UnsupportedOperationException` in Java). A test
of a refusal also shows the rightful caller succeeding, so it cannot pass before the operation
exists. Tests that depend on the time pin `TestClock` and release it. CSV fixtures are strings or
byte arrays in the test source with their line endings written out, never files: a checkout on
Windows would rewrite a file's line endings (county #41). No test assumes byte-order collation:
names that must sort are plain ASCII in one case. A guard that passes when written says so in its
commit body with the local mutation that makes it fail.

### PR A

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| D1 | `Csv.text` quotes every cell, doubles `"`, and keeps a comma, a tab, CR, LF and CRLF inside the one cell | `domain/CsvTest` (new) | stub |
| D2 | `Csv.text` puts `'` first when the cell starts with `=`, `+`, `-`, `@`, or `＝`, `＋`, `－`, `＠`, also behind a leading space, tab, CR or LF; `Aling =Rosa`, `a-b`, `0917 123 4567` and an empty cell get none | same | stub |
| D3 | `Csv.money` writes `1234.50`, `0.00` and `9999999999.99`; `Csv.quantity` writes `10`, `1.5` and `0.333`; neither writes an exponent | same | stub |
| D4 | `Csv.file` starts with the byte order mark, ends every record CRLF, puts the header first, gives the header alone for no rows, and keeps `Ñ` as UTF-8 | same | stub |
| D5 | `PhilippineMobile.display("+639171234567")` is `0917 123 4567`, and `normalize` reads it back | `domain/DomainRulesTest` | stub |
| D6 | `Period`: one day is valid; 366 days is within the limit and 367 is not; `to` before `from` is not ordered | `domain/PeriodTest` (new) | stub |
| G1 | No record of `ReportRows` has a component named for a tenant, a token or a link | `PackageDependencyTest` | `ReportRows` is missing |
| S1 | `OwnerReportResource` is `@Authenticated` and declares exactly the five operations, all `OWNER`; `AREAS`, `AccessTable` (with `validQuery`) and `NAMED` have their rows; `beforePi5()` leaves them out, so its 41, 3, 25 and 13 stand | `api/ResourceStructureTest`, `AccessTable`, `OwnerAuthApiTest` | class missing |
| X1 | `GET /exports/orders`: `text/csv; charset=utf-8`, the attachment name `county-orders-2026-12-01-to-2026-12-31.csv`, `nosniff`, `no-store`, no referrer; the exact header; for a placed order and a delivered, paid one (a 1.5 kg line at 99.99) the exact records in order; no token and no `/order/` in the bytes | `api/OrderExportApiTest` (new) | 404, no path |
| X2 | Orders on `from` and on `to` are in, the days beside them are out; a period with none is the header alone | same | 404 |
| X3 | A cancelled order is in as `cancelled`; an order placed at 16:30 UTC shows 00:30 the next day | same | 404 |
| X4 | A reseller named `=HYPERLINK("http://evil.test","x")`, a note of `@SUM(1+1)`, a line break and `+cmd`, and a product named `-2+3,"x"` each leave as one quoted cell starting `'`, and the record count is unchanged | same | 404 |
| V1 | On each of the five: `from` and `to` each missing, empty, `tomorrow`, `2026-13-01`, `2026-2-1`, `+12026-01-01` and with a NUL are 422 on that name as `application/problem+json`, also with `Accept: text/csv`, and the answer does not repeat the value | `api/PeriodParamsApiTest` (new; walks the five) | 404 |
| V2 | On each: `to` before `from` is 422 on `to`; 366 days is 200; 367 is 422 on `to` | same | 404 |
| V3 | `MAX_ROWS` lines in a period is 200; one more is 422 on `to` with no CSV in the body | `api/ExportLimitApiTest` (new; rows from `generate_series`) | 200 with every row |
| X5 | Sales by reseller: the header; delivered orders only; orders, sales, paid and unpaid per reseller; two resellers of one name are two rows with their own mobiles; a reseller with only placed or cancelled orders is absent | `api/SalesExportApiTest` (new) | 404 |
| X6 | Sales by product: quantity and sales per product; a renamed product is one row under its current name; kg quantities keep three decimals | same | 404 |
| X7 | Sales by date: one row per delivery date that has a delivered order | same | 404 |
| X8 | The `Sales` of the three files are equal, and equal the delivered `Line total`s of the orders file | same | 404 |
| T1 | The statement: the reseller's name and mobile, the period, `generatedAt` at the pinned time, the delivered orders by date then number with total and paid, and `delivered`, `paid`, `unpaid`; a placed order, a cancelled one and another reseller's are absent | `api/StatementApiTest` (new) | 404 |
| T2 | An unknown id is 404; no orders is an empty list and zeros; more than `MAX_STATEMENT_ORDERS` is 422 on `to` | same | 404 on the rightful call |
| T3 | No header of the four files, no component of the statement records and no source of the report classes says invoice, receipt, official, TIN or VAT | `ReportWordingTest` (new, plain JUnit) | guard: passes when written; say so |
| I1 | Tenant B's four files hold only B's rows, the header alone when B has none, and none of A's names, mobiles or products; `tenantId` and `resellerId` in the query change nothing; no token is 401 and a link token is 401 | `api/IsolationApiTest` | 404 |
| I2 | B's owner asking for the statement of A's reseller gets the 404 of an unknown id; B's staff get the same 403 for A's id, B's and none | same | B's own statement is 404 |
| R1 | Staff are 403 "Only the owner can do this" on the five with a valid request while the owner's is 200; once the staff row is deleted, and for a user with no business, they are 404 | `api/StaffAccessApiTest` | the owner's call is 404 |
| W1 | `downloadFile` sends the bearer token and `accept: text/csv`, retries once with a fresh token after a 401, answers the blob, and throws an `ApiError` with the fields on a 422 | `web/lib/dashboard/download.test.ts` (new) | stub |
| W2 | `readPeriod`: both dates, `to` not before `from`, at most 366 days, with the API's messages | `web/lib/dashboard/reports.test.ts` (new) | stub |
| W3 | `defaultPeriod(now)` at 2026-12-31T16:30Z is 2027-01-01 to 2027-01-01 | same | stub |
| W4 | `exportPath` holds the file's name and the two dates and nothing else; `exportFilename` is `county-<name>-<from>-to-<to>.csv` | same | stub |
| W5 | `downloadFailure`: the field's message on a 422, "Only the owner can do this" on a 403, nothing on a 401, else "Could not download, try again" | same | stub |
| W6 | `navFor`: Reports, the eleventh link, only when the API said `owner`, and not for an owner of an API with no roles; `proxy.ts` guards `/reports` and `/resellers/:path*` | `roles.test.ts`, `structure.test.ts` | no link, no entry |
| W7 | `STATEMENT_TITLE` is "Statement of account" and `NOT_FOR_INPUT_TAX` the exact line; `statementPath`; `statement.ts`, `reports.ts` and the two pages never say invoice or receipt | `web/lib/dashboard/statement.test.ts` (new) | stub |
| E1 | Fake API: on Reports, with both dates typed, each button saves a file named as W4 that starts with the byte order mark; the page address does not change and no request address holds a name or a number; a `to` before `from` shows its message and requests nothing | `web/e2e/demo.spec.ts` | no page |
| E2 | Fake API as staff: no Reports link, `/reports` and a statement show the owner-only notice, Resellers has no Statement link; in `/__legacy` a download says "Could not download, try again" | same | no page |
| E3 | Fake API: Statement from a reseller's row, for a typed period, shows the title, the business, the reseller, the period, the rows, the totals and the line; a reseller named `<img src=x onerror=alert(1)>` is text; nothing says invoice or receipt | same | no page |
| E4 | `phone:` Reports and Statement fit 390 px, and Resellers still does with the Statement link beside PI7's Delivery days; PI6's app bar test names Reports and keeps the business name whole beside eleven links at 900, 1100 and 1280 px, with the local font and with CI's | same | no page; no Reports link on the bar |
| E5 | Real stack: a reseller named `=HYPERLINK(...)` orders with a note starting `@`, the owner delivers; for a period read from the order's own delivery date (the calendar of PI7 dates it), the orders file has the byte order mark, CRLF and both cells guarded; the three sales files agree; the statement shows the order and the line; a second owner's files are headers alone and the first's statement address shows no data | `web/e2e-real/reports.spec.ts` (new) | no page |
| E6 | The owner journey gains a Reports and statement chapter with its screens, J1.14, after the delivery calendar (J1.13); signing out becomes J1.15 | `web/e2e-real/journey-owner.spec.ts` | no page |

### PR B

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| Z1 | `POST /products` with a body over 1 MB is 413 and creates nothing; a body just under it with an 81-character name is still a 422; the limit is set in `application.properties` | `api/BodyLimitApiTest` (new) | 422 |
| M1 | `import_batch` exists; a second row with one key in a tenant, a kind outside the two, and a count of 0 or 501 are refused; two tenants may use one key | `api/ImportSchemaTest` (new) | no table |
| D7 | `ImportKind` is `products`, `resellers` on the wire | `domain/WireTest` | stub |
| S2 | `OwnerImportResource` is `@Authenticated` and declares exactly the two operations, both `OWNER`; `AREAS`, `AccessTable` (with `validBody`) and `NAMED` have their rows; `beforePi5()` leaves them out; `AuditTable.RECORDED` names `PRODUCT_CREATED` and `RESELLER_CREATED` for them, and the contract has 34 mutations of which 26 are recorded after the first, 35 and 27 after the second | `api/ResourceStructureTest`, `AccessTable`, `OwnerAuthApiTest`, `AuditTable`, `AuditCoverageTest` | class missing |
| B1 | Three product rows are 201 `{created: 3}`; `GET /products` shows them active, names trimmed, prices at two decimals, a minimum of 0 where none was sent | `api/ProductImportApiTest` (new) | 404 |
| B2 | Each is 422 on the key shown and creates nothing: `idempotencyKey` missing, not a UUID; `rows` missing, empty, 501 long; `rows[1]` null; `rows[1].name` blank, 81 characters, with a NUL; `.unit` missing, `box`; `.price` missing, 0, negative, `1.005`, eleven digits, text; `.active` text; `.minOrderQuantity` negative, 10000, four decimals, `0.5` of a `pack` | same | 404 |
| B3 | Two bad rows are in one answer (`rows[0].price`, `rows[2].name`), the answer repeats no cell, and the good row between them is not created | same | 404 |
| B4 | A name repeated in the file in another case and padded is 422 on the later row; a name an active product has is 422 on its row; an inactive product of that name blocks nothing | same | 409 with no row named |
| B5 | The same key again is 200 with the same `created` and no new row; the same key with other rows is 200 with the first answer and creates nothing; the key of a reseller import is 409 "Idempotency key already used" | same | 422, every row a duplicate |
| B6 | `tenantId`, `id` and `createdBy` in a row or beside `rows` are ignored | same | 404 |
| B7 | Rows named `=1+1` and `'; drop table product; --` are stored exactly | same | 404 |
| B8 | Two reseller rows are 201; each is `invited` with its own token, a link expiring 90 days after the pinned time and no delivery days of its own; `0917 123 4567`, `9171234567` and `639171234567` are stored as `+63...` | `api/ResellerImportApiTest` (new) | 404 |
| B9 | Each is 422 on the key shown and creates nothing: `rows[i].name` blank, 81 characters, with a NUL; `rows[i].mobile` blank, `12345`, `6.39171E+11`, with a NUL; `token`, `status`, `tokenExpiresAt` and `priceTierId` in a row are ignored | same | 404 |
| B10 | Two spellings of one number in the file are 422 on the later row; a number a reseller already has is 422 on its row; nothing is created | same | 409 with no row named |
| B11 | The replay cases of B5, for resellers | same | 404 |
| C1 | Two imports with one key, started while the business row is held, end as one 201 and one 200 with the rows created once | `api/ImportConcurrencyTest` (new; `BlockedRequest`) | the import never waits for the row |
| C2 | A reseller with a row's number, inserted by a transaction that commits while the import waits on it, makes the import 409 "A record with those details already exists", and none of its rows exist | same | 404 |
| L1 | That refused import puts no mobile number in any log record | `api/PersonalDataLoggingTest` | 404: the import it needs does not exist |
| I3 | B's import creates only in B; a name and a number that A has are accepted in B; A's key sent by B is B's own first import (201); no token is 401 and a link token is 401 | `api/IsolationApiTest` | 404 |
| R2 | Staff are 403 on both with a valid body, nothing is created and no batch row or audit entry is written (`everythingOf` reads `import_batch`; PI6's staff walk covers the two), while the owner's is 201; a removed staff member and a user with no business are 404 | `api/StaffAccessApiTest` | the owner's call is 404 |
| AU1 | An import of three products writes three `product_created` entries, each on its own product, by the importing owner, at the pinned time, with the five values from nothing (`name`, `unit`, `price`, `active`, `min_order_quantity`); an import of two resellers writes two `reseller_created` entries with no change row, and no name or number in either audit table; an actor, a time or a tenant named in the body changes nothing | `api/ImportAuditApiTest` (new; `AuditRows`) | 404, no path |
| AU2 | A refused import (a 422 on a later row, and the 409 of C2) leaves no entry; the same key again is 200 and adds no entry; staff's refused import leaves none | same | 404 for products; for the replay, 422 where 200 is expected |
| CS1 | `readCsv`: plain rows; quoted cells with a comma, a doubled quote and a line break; CRLF, LF and CR; a byte order mark dropped; blank lines and a last line break skipped | `web/lib/csv/read.test.ts` (new) | stub |
| CS2 | `readCsv` refuses an unterminated quote, text after a closing quote, a NUL, 502 records, 21 columns and a cell of 1 001 characters | same | stub |
| CS3 | `decodeCsv`: UTF-8 with and without the mark; a Windows-1252 `ñ` is refused with the "CSV UTF-8" message; 1 000 001 bytes are refused before decoding | `web/lib/csv/decode.test.ts` (new) | stub |
| IM1 | The first line: `name,unit,price,minimum` in any order and case, `minimum` optional; an unknown, missing or repeated column is refused with the columns to use | `web/lib/dashboard/import.test.ts` (new) | stub |
| IM2 | Product rows: the name's bounds; `KG` read as `kg` and `box` refused; `₱1,200.50` read, `0` and `1.005` refused; the minimum read for the row's unit; each error with its file line and column; no rows and 501 rows refused | same | stub |
| IM3 | Reseller rows: `name,mobile`; the name's bounds; an empty mobile refused; the mobile sent as typed | same | stub |
| IM4 | `newDraft` mints one key for a file and `importBody` sends it on every attempt; `importErrors` reads `rows[3].price` as line 5, Price, and anything else as the form's message; `importFailure`: 403, 409, 413 "The file is larger than 1 MB", else "Could not import, try again" | same | stub |
| IM5 | `templateCsv(kind)` is the header and one example row, which the readers accept | same | stub |
| IM6 | `proxy.ts` guards `/import` | `structure.test.ts` | no entry |
| E7 | Fake API: the owner picks a products file, sees "3 rows", imports, reads "Imported 3 products" and finds them on Products; a file with a bad price lists "Line 3, Price" and Import is disabled; a row the API refuses is listed by its line; after a failed request a second click creates the rows once. As staff: no Import link and the owner-only notice; in `/__legacy`: "Could not import, try again" | `web/e2e/demo.spec.ts` | no page |
| E8 | Real stack: products and resellers imported through the screen appear in the lists, a reseller's link opens the price list, a product named `=1+1` shows as text; the Audit log names the owner beside each imported product and reseller; the same file again lists every row as already there and adds nothing, to the lists or to the log; a second owner sees none of it | `web/e2e-real/import.spec.ts` (new) | no page |
| E9 | The owner journey gains an Import chapter with its screens, J1.15, after Reports; signing out becomes J1.16 | `web/e2e-real/journey-owner.spec.ts` | no page |

`OwnerAuthApiTest` and the walks of `StaffAccessApiTest` read the committed contract, so they
cover a new path once OpenAPI is updated and its table rows are in; the builder confirms each ran
against the seven. `AuditCoverageTest` reads it too: from the commit that puts an import in the
contract, the build is red without its `AuditTable` row, so S2's rows are in the `test:` commit
of that cycle and AU1 is in the same cycle. `ResellerLinkApiTest`'s walk is unchanged. Every
existing spec passes unchanged, apart from the pinned rows and counts section 3 lists, which
change in `test:` commits only.

## 5. Commit sequence

Each numbered step is `test:` → `feat:` → `refactor:` (or the reason there is none), unless
marked. The full API suite runs after every green commit that touches `api/`.

PR A, on `pi8-exports-and-import-a`. S1, V1, V2, I1 and R1 grow with each step that adds an
operation, and so do the table rows of section 3.

1. `docs: plan exports and import` (this file, alone).
2. The writer: D1 to D4 → `domain/Csv`.
3. Mobile and period: D5, D6 → `PhilippineMobile.display`, `Period`.
4. The orders file: G1, S1, X1 to X4, V1 and V2 on `exports/orders`, I1 and R1 for it →
   `ReportRows`, `Reports.orderLines`, `Periods`, `ReportCsv`, `OwnerReportResource`, the table
   rows, OpenAPI.
5. The row limit: V3 → the refusal.
6. Sales by reseller: X5, with S1, V1, V2, I1 and R1 for it → the query and the operation.
7. Sales by product: X6, likewise.
8. Sales by date: X7, X8, likewise → `refactor:` the query-to-file steps the three now repeat
   become one (third repetition).
9. The statement: T1, T2, T3, I2, with S1, V1, V2 and R1 for it → `Statements`,
   `Results.Statement`, `Views`, OpenAPI.
10. Download: W1 → `sendApi`, `download.ts` → `refactor:` `callApi` over `sendApi`.
11. Reports logic: W2 to W6 → `reports.ts`, `roles.ts`, `proxy.ts`.
12. Reports screen: E1, E2, E4 with the fake API → the page and the button.
13. Statement screen: W7, E3 → `statement.ts`, the page, the link on Resellers with the row's
    actions moved to their component.
14. Real stack: E5, E6 → `feat:` what they show missing, else guards, said in the `test:` body.
15. `docs:` both READMEs, the e2e README, the playbook's PI8 row.

PR B, on the run's branch for B. S2, R2, I3, AU1 and AU2 grow with each step that adds an
operation.

1. Body limit: Z1 → the property.
2. The batch: M1, D7 → `V17__import_batches.sql`, `ImportBatch`, `ImportKind`.
3. Product import: S2, B1, B2, B3, B6, B7, R2, I3, AU1 → `Inputs.ProductImport`,
   `Imports.products`, `OwnerImportResource`, `ImportSummary`, OpenAPI → `refactor:` `Catalog.add`
   with its audit entry, shared with `createProduct`, and the unit check the import collects.
4. Product duplicates: B4 → the two rules.
5. Product replay: B5, C1, AU2 → the business lock, the key, the batch row, the README lock
   paragraph.
6. Reseller import: B8, B9, B11, C2, L1, with S2, R2, I3, AU1 and AU2 → `Requests.Reseller`,
   `Inputs.ResellerImport`, `Imports.resellers` under the same lock and key → `refactor:`
   `Resellers.add` with its audit entry, shared with `create`.
7. Reseller duplicates: B10 → the two rules.
8. The reader: CS1 to CS3 → `lib/csv`.
9. Import logic: IM1 to IM6 → `import.ts`, `proxy.ts`.
10. Import screen: E7 with the fake API → the page, the links on Products and Resellers.
11. Real stack: E8, E9 → `feat:` or guards.
12. `docs:` both READMEs, the e2e README, the playbook's PI8 row done.

There is no audit step of its own: `AuditCoverageTest` reads the contract, so an import and its
entries land in one cycle (steps 3 and 6).

Checks at the end of each PR, one at a time: the full API suite on the ICU cluster, then on the
second collation (A orders by `lower(name)`, B compares names by it); web lint, unit tests and
build; the fake-API end to end tier with the local font and with CI's; the real stack on a fresh
API build.

## 6. Decisions

### Decided here, Jason can overturn

Decided by Claude, the planner, on 2026-12-23, under Jason's delegation of 2026-12-03 of decisions
that would otherwise block the work (as relayed by the session that launched the planner). **None
of them is Jason's own answer.** The builder builds them and does not stop. A different answer is
a follow-up cycle before the PR merges.

1. **Two pull requests**: A the files and the statement, B the import. Why: A only reads and has
   no migration; B is the first bulk write and brings the table, the key and the body limit.
2. **Four files; the orders file is one row per order line, every status.** Why: the line is the
   lossless form, and a spreadsheet makes every other view from it. It has no order total column,
   because a total repeated on each line is summed twice.
3. **"By period" is both the filter of every file and a file of sales per delivery date.** Why:
   the roadmap's words allow either reading and the second costs one grouped query.
4. **Sales are delivered orders, dated by delivery date; paid and unpaid come from the paid
   flag.** Why: a delivered order is the only one that is owed, and every date filter in the API
   is a delivery date.
5. **The period is required, inclusive, at most 366 days; a file is at most 20 000 rows and a
   statement 1 000 orders; more is refused, not truncated.** Why: a file cut short without saying
   so is wrong figures; 20 000 rows are built in memory in a pod limited to 768 Mi; refusing is the
   rule for every bounded input.
6. **The format**: UTF-8 with a byte order mark, commas, CRLF, every text cell quoted; money as
   `1234.50`; quantity as the API writes it; ISO dates; Manila time for "Placed at"; mobile as
   `0917 123 4567`. Why: Excel on Windows opens it by double click with `Ñ` intact and figures as
   numbers; a `sep=` line would break the mark; the mobile keeps its zero and needs no guard.
7. **The injection guard**: a leading `'` for a text cell whose first character after white space
   is `=`, `+`, `-`, `@` or a full-width form, with no exception, and the import stores such text
   untouched. Why: the roadmap's control, widened to the cases a spreadsheet also evaluates;
   neutralising on the way out keeps stored data exact and covers text from every source.
8. **Owner only, all seven.** Why: PD5 gives staff the daily work and names none of these; a file
   is every reseller's number at once, the statement is a money document, a product import sets
   prices and a reseller import issues up to 500 links. Staff keep adding resellers one at a time.
   Widening one is an annotation, a table row and a test.
9. **A download is a `fetch` with the bearer token, saved from memory.** Why: a link cannot carry
   the header, and a token or a name in an address would be logged. The server adds `attachment`
   and `nosniff`; the name is constants and dates.
10. **The statement is JSON and a printable page**: delivered orders, no number, "Statement of
    account", the PD2 line, the time it was made. Why: Production run already prints from the
    browser; a serial number or the word invoice is what ADR 0019 forbids.
11. **The browser reads the CSV and the API takes typed rows.** Why: "cells validated like the
    JSON inputs" becomes literal, the same `Inputs` records and the same `errors` map; the owner
    sees every error before anything is sent; the API gains no parser, no second content type and
    no temporary file. Itemcount's importer has the same shape. The reader is sixty tested lines
    because the browser has none and a library would be a runtime dependency for one screen.
12. **1 MB**: the file in the browser, and every request body at the API. Why: 500 rows are about
    50 kB; Quarkus has one limit for all bodies, today the unstated 10 MB default, and the largest
    valid body elsewhere is a few kB.
13. **Import only creates; 500 rows a file; columns `name, unit, price, minimum` and `name,
    mobile`, named on the first line; UTF-8 only.** Why: an update by import is a bulk price
    change, which needs its own review; an unknown column is refused so nothing the owner expected
    is dropped; guessing an encoding garbles names.
14. **All or nothing, with every row's error in one answer.** Why: after a partial import nobody
    knows what went in, and a retry would meet its own rows.
15. **The idempotency key is in the body and stored in `import_batch`**, checked under the
    business lock before any rule. Why: ADR 0013's pattern for a retried create; without the
    order, a retry of a finished import would be refused as duplicates.
16. **A duplicate, in the file or against a stored row, is an error on its row, never skipped;
    the unique indexes stay the authority.** Why: a skipped row whose price differs reads as
    imported. The database, not Java, decides whether two names are the same, but for the few
    pairs in one file that only Java sees as equal (the note under "Import (PR B)"): they stay
    refused, decided by Claude under Jason's delegation of 2026-12-03 after PI8 B's first review,
    because such names are very unlikely in a Philippine price list.
17. **No audit entry for a download; an import is one entry per created row, with no entry and
    no action of its own.** Why: PI6 records changes, and only the owner, who reads the log, can
    download. PI6's plan left the import's shape to this item. One entry per row is what a single
    create writes, so the log answers "who set this price" the same way however the product
    arrived, with no new action, sentence or enumeration; a batch entry would hide the 500 prices
    behind one line. The second half was settled in the refresh of 2026-12-24, under the same
    delegation, once PI6 was in the base; the first writing already said "as PI6 records a single
    create".
18. **Words**: "Reports", "Download", "Statement", "Statement of account", "Print", "Import",
    "Import products", "Import resellers", "Choose a CSV file", "Download a template", "Imported 3
    products", "Line 3, Price", and the messages of section 3.
    Added after PI8 B's final review of 2026-12-24, decided by Claude under Jason's delegation of
    2026-12-03: "The template has one example row: replace it with your own." in both sections.
    Why: the row is well formed, so a template imported unchanged creates it, and for resellers
    that is a reseller with a live link. The row stays, because it shows how a line is written.

Follow-ups this plan proposes for the board, not started and not prioritised by Jason: files of
the product and reseller lists; updating prices by import; a file beyond 20 000 rows, streamed; a
statement on the reseller's link; recording downloads in the audit log if staff are ever allowed
them.

### Open for Jason

Nothing here blocks the build.

1. `county-architecture`: the functional spec's "nothing is deleted or exported in v1", its
   section 12 row on reports and CSV, and the roadmap's increment 8 need to say this is built. Not
   part of these PRs; say who updates them.
2. Whether staff should print a statement or import resellers (decision 8).
3. Whether "sales" should count confirmed orders too, or go by the day an order was delivered
   rather than its delivery date (decision 4).
4. Before the first real wholesaler: a downloaded file carries resellers' names and numbers out of
   county. The data processing clause ADR 0021 PD8 asks for should cover exports. A document, not
   code.
5. Whether a wholesaler's spreadsheet saves CSV with semicolons or in Windows-1252. Both are
   refused with what to do instead; reading them is a small follow-up if a pilot needs it.

## 7. Playbook row

For the status board when PR A opens (the builder updates it as each PR lands):

| ID | Item | Priority | Status | Blocked by |
|---|---|---|---|---|
| PI8 | Exports and import (parity increment 8): CSV of orders and of sales by reseller, product and delivery date for a period; a reseller statement; CSV import of products and resellers | P1; priority proposed, not set by Jason (the item is accepted as parity increment 8 by ADR 0020) | planned (`docs/superpowers/plans/2026-12-23-exports-and-import.md`; two pull requests. A, branch `pi8-exports-and-import-a`, stacked on `pi7-delivery-calendar`: `GET /exports/orders`, `/exports/sales-by-reseller`, `/exports/sales-by-product`, `/exports/sales-by-date` and `GET /resellers/{id}/statement`, all owner only, `Csv`, `Period`, `ReportRows`, `Reports`, `Statements`, `OwnerReportResource`, the Reports and Statement screens; no migration; the OpenAPI contract changes. B, stacked on A: `POST /imports/products` and `POST /imports/resellers`, owner only, all or nothing with an idempotency key, each created row in the audit log as a single create is, `V17__import_batches.sql`, a 1 MB limit on request bodies, a CSV reader in `web/lib/csv` and the Import screen; the OpenAPI contract changes. The plan's section 6 lists 18 decisions made by Claude under Jason's delegation, which he can overturn) | — |

## 8. Refresh record

Refreshed 2026-12-24 on `pi8-exports-and-import-a`, cut from `pi7-delivery-calendar` at
`c31ed92`. That base is `972e0ef`, which this plan was written against, plus H3 (one Flyway
property, `NewerSchemaStartTest`, docs), E2E1 (the fake API's clock), PI6 (the audit log, V15)
and PI7 (the delivery calendar, V16). Read, not run: planning runs no build and no test.
`county-architecture` is unchanged: ADR 0022 is still the newest.

No decision of section 6 changed, and the code makes none impossible. Decision 17 gained its
second half, which settles what PI6's plan had left to this item.

Checked against the base, and still as sections 3 and 4 say: `Catalog.createProduct` and
`Resellers.create`, their inputs (`Inputs.Product`, `Inputs.Reseller`, `Requests.Product`) and
`PhilippineMobile`; `Refusal.fields`, `Problem.field` and `Problems`; `PageParams` reading the raw
query; `PrivateResponses`; `SalesOrder`, `OrderLine` and the production run's query;
`OrderRules.Status`, `Wire` and `StatusLiteralTest`; `PackageDependencyTest`'s one-for-one rule
for `Results` and `Views`; `BlockedRequest`, `TestClock`, `PersonalDataLoggingTest`,
`IsolationApiTest`, `ContractOperations`; `callApi` in `web/lib/dashboard/api.ts`; `OwnerOnly`;
the Production run page's print header; `validateProductName`, `readPrice` and `parseQuantity`;
`structure.test.ts` (340 lines); the lines quoted from the roadmap and the ADRs.

Changed in this refresh:

1. Branches: A is `pi8-exports-and-import-a`; B is the run's branch stacked on it. The plan had
   said `pi8-exports` and `pi8-import`.
2. The migration is `V17__import_batches.sql` (PI6 took V15, PI7 V16).
3. The pinned rows and counts are the real ones, in a section of their own: `AccessTable` 53 to
   58 to 60 and `OWNER` 23 to 28 to 30; `AuditTable` 25 to 27 of 33 to 35 mutations;
   `beforePi5()` gains a fourth filter beside PI6's and PI7's; a structure test per new resource;
   the README's "23 are `OWNER` only".
4. The audit hook is written against the code, not PI6's plan. Both imports get a row in
   `AuditTable.RECORDED`; each created row is recorded by the code a single create uses, so the
   extracted `add` methods take the caller and the instant and keep the `AuditLog` call; no
   action, area, field or sentence is added. Threat rows A26 and A27, residual X6, and tests AU1
   (rewritten, in `ImportAuditApiTest`) and AU2 (new) replace the one conditional AU1.
5. PR B's step 8, "Audit", is gone, because the code makes a late audit step impossible:
   `AuditCoverageTest` fails the build as soon as the contract has an import without its row, and
   a row in `RECORDED` has to be true. AU1 is in the import cycles (steps 3 and 6), AU2 in 5 and 6.
6. The import's lock is `Tenants.caller` then `Tenants.locked(caller)`, which the base now has
   and which gives the entries their actor. The plan had pointed at `Quotes.create`.
7. `Requests.Reseller` is new in B: `Resellers.create` takes two strings and the import needs a
   row type the service can take. `ReportViews` maps the statement, as the base's `AuditViews`
   and `DeliveryCalendarViews` do. How the import collects the unit rule by row is stated.
8. PI7: nothing in the files or the columns changes. An imported reseller has no delivery days
   (B8). `resellers/page.tsx` is 336 lines of 340, not 321, so the row's actions move out in the
   `feat:` that adds the Statement link. E5 reads its period from the order's delivery date.
9. Web: Reports is the eleventh link, so PI6's app bar test and CI's font are named in W6 and
   E4; the journey chapters are J1.14 and J1.15; `api-types.ts` is listed; E1 and E3 type their
   dates (E2E1); E8 reads the Audit log.
10. `StaffAccessApiTest`: `everythingOf` reads `import_batch`; PI6's staff walk covers the
    imports through `validBody`.
11. The rollback rows are live and split as PI6's and PI7's are: a release built from H3 on
    starts on V17 and never touches `import_batch` (H3's R8); a release before H3 never starts;
    V17 stays unchanged on `main` after a rollback (H3's R7).
12. "Not verified here": the body-limit property's name and default are now read from the
    Quarkus jar the build uses. The 413 and the `text/csv` refusal still wait for their tests.
13. The second collation joins the checks at the end of each PR; section 5 lists them.

Hooks into earlier items: PI6 as above. PI7: the Resellers page and B8; no code of the calendar
is called. H3: the rollback rows; no code. E2E1: typed dates in the fake-API tests.
