# county web

Next.js (App Router, TypeScript): the wholesaler dashboard and the reseller
order page.

```bash
npm ci
npm run dev      # http://localhost:3000
npm run lint
npm test         # Vitest
npm run build    # type-checks and writes the standalone server to .next/standalone
npm run start    # runs that standalone server, as the image does
npm run e2e      # Playwright against the production build of this checkout
```

Run `npm run build` before any push: Vitest does not type-check.

Logic that can be tested (validation, mapping, fetch and retry) lives in `lib/` with Vitest unit
tests that need no DOM; hooks are thin wrappers over those functions, and the Playwright suites
cover the wiring. Code that reads time takes a `now` argument.

## Layout

| Path | What |
|---|---|
| `app/order/[token]/**/route.ts` | The reseller's order page: plain HTML from route handlers, no React runtime, works with JavaScript off. Rendering in `lib/order-page/`. |
| `auth.ts`, `app/auth/`, `proxy.ts` | Google sign-in with Auth.js at `/auth` (ADR 0002, ADR 0010). The session carries the Google ID token and refreshes it. |
| `app/(dashboard)/` | The wholesaler dashboard, client-rendered, calling `/api` with the ID token. Pages only wire and render. |
| `lib/dashboard/` | The dashboard's testable logic: the API call and its 401 retry (`api.ts`), the load state (`load.ts`, wired by the `useLoad` hook in `use-load.ts`), form reading and validation (`price.ts`, `product-form.ts`, `reseller-form.ts`, `business-form.ts`, `quotes.ts`), mapping an API refusal to field messages and toasts (`errors.ts`), and paged lists (`paging.ts`: reading a page or an older API's bare array, the query string, `loadRows`, the search text; `use-rows.ts`: the hook that holds how many rows a screen wants and reloads them from the first row, and owns the search text, which it drops when the API answers a bare array; `rows-wanted.ts`: the rule for how many, one page of 50, 50 more for each Load more, and one page again when the query changes; `rows-held.ts`: rows are kept with the query they were read under, so a screen describes them only under that query, and only `q` makes a query a search; `counts.ts`: `loadCounts`, which reads `GET /orders/counts` and `GET /quotes/counts` and answers null on a 404, an older API, so a screen shows no numbers rather than zeros (`orders.ts` and `quotes.ts` turn the counts into the status chips, the summary line, the Production run footer and the default delivery date); `resellers.ts`: `findReseller`, which Order detail and Quote detail use to show a reseller's mobile without reading every reseller). `structure.test.ts` keeps the pages under a line limit and free of input parsing. |
| `lib/dashboard/roles.ts`, `app/(dashboard)/_components/owner-only.tsx` | What the API refuses staff (PI5, ADR 0022): `roleOf` reads `role` from `GET /me`, `navFor` drops Price tiers and Settings for staff and shows the Staff link only when the API itself said `role: "owner"` (an older API sends no role and has no staff), and `OwnerOnly` shows a staff member who opens an owner-only screen a plain message. The shell re-reads `/me` with its 30 second poll, so a business taken away sends the tab to set-up. On Products, staff see the list as plain text: no Add product, no editing of a name, unit or price, and no active switch. On Resellers, staff keep Add reseller, Link and Reissue and see no Block, Unblock or Price tier. The API stays the authority: where a product, a reseller's price tier, or a price tier or its prices is saved, a 403 reads "Only the owner can do this" (`unexpectedFailure` in `errors.ts`); other failures keep their usual text. |
| `app/(dashboard)/staff/page.tsx`, `app/(dashboard)/_components/invite-form.tsx`, `lib/dashboard/staff.ts` | The Staff screen (PI5, ADR 0022), owner only: who joined, the open invitations (Expires {date}, or Expired, kept until the owner cancels), an invite form, and Remove and Cancel invitation each behind the dialog. Inviting shows the line to send, "Ask them to open {origin} and sign in with Google as {email}. The invitation lasts 7 days.", because nothing is emailed. `readInviteForm` mirrors the API's address form (ASCII, 1 to 64 before one `@`, 254 in all) and shows one message that never repeats the input; `invitationState`, `inviteHint`, `inviteFailure` and `memberName` are the rest of its logic, and `removeWarning` ("Their access ends now. Links they saw still work until you reissue them. Cancel any invitation still open for them.") is pinned by a test because a removed member keeps every link they saw and an invitation to another address of theirs stays open. The page reads the list again after a removal or a cancel, because a removal also withdraws invitations only the API knows. The order history labels a nameless event "Staff" or "Owner" by `actorRole` (`orders.ts`). |
| `app/(dashboard)/audit-log/page.tsx`, `lib/dashboard/audit.ts` | The Audit log screen (PI6), owner only, linked last in the navigation and only when the API said `role: "owner"`: who changed what and when, newest first, from `GET /audit-log`, 50 at a time with Load more, and chips (All, Products and prices, Resellers, Settings, Staff, Quotes) that send `area`, kept in the address. `auditSentence` gives one sentence per action with the names the entry refers to (a missing name reads as its kind, "a product"; an action it does not know is "Made a change"), `auditChangeLines` one line per changed field (a price in pesos, nothing as "none", a reseller's name or mobile as "changed", a field it does not know by its text) and `auditActor` the person's name with their role beside it ("Luz Santos (staff)"), since the name is their own and can change after the fact, else Owner or Staff alone. Names render as text. An empty log says "No changes recorded yet."; an API with no log fails the load: "Could not load the audit log, try again". From 900 px the app bar puts the links under the business name when the two do not fit side by side. |
| `app/(dashboard)/_components/delivery-calendar-form.tsx`, `reseller-days-dialog.tsx`, `use-cutoff-today.ts`, `lib/dashboard/delivery-calendar.ts`, `lib/dashboard/reseller-days.ts` | The delivery calendar (PI7), owner only. Settings gains a Delivery calendar section under Ordering hours: "Cut-off by day" (a time per weekday; empty uses the business's cut-off; "Save cut-offs") and "Days without delivery" (date and "Note (optional)", "Add day"; each day with its note as text, "Remove", and, when placed or confirmed orders are still due on it, the warning from `blackoutWarning` with a link to Orders on that date). `loadCalendar` answers null on a 404 (an older API), and the section is not shown. `readCutoffsForm` and `readBlackoutForm` mirror the API's checks and words (`HH:mm`; a date from today in Manila to two years ahead, counted as the API counts from 29 February; a note of at most 80, trimmed), and `cutoffMessages` reads the API's `cutoffs[i].cutoff` keys back to the weekday. On Resellers, the owner's "Delivery days" dialog ticks some of the business's days ("Tick none to deliver on every delivery day"); the line "Delivered Tue and Fri" or "Follows your delivery days" (`resellerDaysLabel`) sits under the name for owner and staff, and `withDeliveryDays` keeps the row's last order. An API that sends no `deliveryDays` gets no action and no line. Orders' empty state names today's cut-off (`useCutoffToday`: the settings preview's `cutoff`, else the business's). |
| `app/(dashboard)/reports/page.tsx`, `app/(dashboard)/resellers/[id]/statement/page.tsx`, `_components/download-button.tsx`, `_components/period-fields.tsx`, `_components/reseller-actions.tsx`, `lib/dashboard/download.ts`, `lib/dashboard/save-file.ts`, `lib/dashboard/reports.ts`, `lib/dashboard/statement.ts` | Reports and the statement of account (PI8), owner only. Reports is the eleventh link, last, shown only when the API said `role: "owner"`: "From" and "To" delivery dates (this Manila month to date to start), the line "These files hold your resellers' names and mobile numbers. Keep them safe.", and one button per file (Orders, Sales by reseller, Sales by product, Sales by delivery date). `readPeriod` mirrors the API's rules and words (a real `YYYY-MM-DD`, `to` not before `from`, at most 366 days), so a refused period shows under its field and asks nothing. A download is a `fetch` with the bearer token and `accept: text/csv` (`downloadFile`, over `sendApi`, which holds the 401 retry `callApi` uses too), never a link, so no address carries a token; the address is `exportPath`, the file's name and two dates. `DownloadButton` saves the blob through an object URL and a temporary `download` anchor, named by `exportFilename`, and revokes the URL 40 seconds after the click, since Safari may still be reading it before that (`saveFile`, SF1; the button passes in the browser's part); it is disabled while its file is fetched. `downloadFailure` words a refusal: the field's message on a 422 (the row limit), the owner-only line on a 403, "Could not download, try again" otherwise (an API from before the reports is 404). On Resellers, the owner's row actions (now `ResellerActions`) gain a Statement link to `/resellers/{id}/statement`: "Statement of account", the two dates with Show, Print, then the business, the reseller and mobile, the period, when it was made, the delivered orders, Delivered, Paid and Unpaid, and "THIS DOCUMENT IS NOT VALID FOR CLAIM OF INPUT TAX" (ADR 0021 PD2); the controls do not print. A test keeps `statement.ts`, `reports.ts` and both pages free of the words invoice and receipt. `statementFailure`: the field's message on a 422, else "Could not load the statement, try again". `proxy.ts` guards `/reports` and `/resellers/:path*`. |
| `app/(dashboard)/import/page.tsx`, `_components/import-section.tsx`, `lib/dashboard/import.ts`, `lib/csv/` | Import (PI8), owner only, opened by a link on Products and on Resellers: one section per kind with "Choose a CSV file", "Import" and "Download a template". Each section says to replace the template's one example row, which would import as it stands. `lib/csv/decode.ts` takes UTF-8 only, at most 1 000 000 bytes ("Save the file as CSV UTF-8 (Comma delimited) and try again"), and `lib/csv/read.ts` reads RFC 4180 with bounds (500 rows, 20 columns, 1 000 characters a cell), each record with its line in the file. The first line names the columns in any order and case: `name, unit, price, minimum` (minimum may be left out) or `name, mobile`; an unknown, missing or repeated one is refused. `readProductRows` and `readResellerRows` use the same checks as the forms and name every wrong cell ("Line 3, Price: Enter a price above ₱0.00."); a line with more cells than the first is refused, which catches `1,200.50` without quotes; a mobile goes as typed, for the API to judge. Import is disabled while a line is wrong. `newDraft` gives the chosen file one idempotency key, which every try sends, so a second click after a lost answer creates nothing twice. `refusedImport` turns the API's `rows[3].price` back into the file's line; a refusal that names no line keeps the file and its key for another try: "Could not import, try again" (an API from before imports is 404), or the reason on a 403, 409 or 413. Opening the chooser drops the file before it, because a browser reports no change when the same file, corrected, is chosen again. `importReader` answers only for the file chosen last: choosing or dropping a file also drops a read still under way, so a slow one never replaces a later choice. `proxy.ts` guards `/import`. |
| `lib/dashboard/invitations.ts`, `app/setup/` | Set-up for someone who was invited: "Signed in as {email}" and Sign out, then one card per open invitation ("{business} invited you to join as staff", the name as text) with Join, above the set-up form. `loadInvitations` reads `GET /invitations` and answers none on a 404 (an older API), so no card and no error show. `joinFailure`: a 409 goes to Orders, a 404 says "This invitation is no longer open" and drops the card, anything else says "Could not join, try again". |
| `lib/auth/` | The token refresh decision (`refresh.ts`), from a `now` argument and an injected refresh call; `auth.ts` only wires it. |
| `app/setup/`, `app/page.tsx` | Set-up after the first sign-in, and the sign-in page. |
| `app/tokens.css` | Design tokens (UI design, section 3). The order page repeats them; a test keeps them equal. |

## Local development

Copy `.env.example` to `.env.local` and fill it in. The Google OAuth client needs the redirect
URI `http://localhost:3000/auth/callback/google`. Run the API on port 8080 (see
`api/README.md`) with the same `GOOGLE_CLIENT_ID`. Without an Ingress, `COUNTY_DEV_API_ORIGIN`
makes Next.js forward the browser's `/api` calls to the API; leave it unset in the cluster.

## End-to-end tests

`npm run e2e` starts `e2e/fake-api.mjs`, an in-memory stand-in for the API, and the production
build of this checkout, then runs the demo script of the functional spec (section 10). Google
sign-in cannot run in a test, so the tests mint an Auth.js session cookie with a test-only
secret. The fake API answers as an owner unless a test posts `staff` to its `/__role` hook, and then it refuses the
owner-only operations with 403 as the real API does. It also holds staff and invitations: `POST /__staff` seeds members and
invitations (one may carry its own expiry) and `POST /__invitations` seeds the signed-in person's address and the invitations their
address can accept; `/__legacy` makes both 404, as an API from before staff does. `POST /__audit` seeds audit log entries,
oldest first, which `GET /audit-log` pages newest first and filters by `area` (403 for staff, 404 under `/__legacy`), and
`POST /__no-audit-log` makes it 404 for the owner, as an API from before the log does. The four `GET /exports/...` files and
`GET /resellers/{id}/statement` are computed from its orders with the API's period rules and messages and its CSV cells (403 for
staff, 404 under `/__legacy`). `POST /imports/products` and `/imports/resellers` apply the key and the rules on repeated and taken
names and numbers (403 for staff, 404 under `/__legacy`), and `POST /__lose-import` does the next import and answers it with a 500,
as when an answer is lost. Set `E2E_SCREENSHOTS=<dir>` to save a screenshot of each screen.

To run the end-to-end tests against a deployed environment instead of a
local build:

```bash
E2E_BASE_URL=https://county.example.ph npm run e2e
```

`@playwright/test` is pinned to an exact version so that it matches the
Chromium build already installed in Claude Code cloud sessions. On another
machine, install the matching browser once with
`npx playwright install chromium`.
