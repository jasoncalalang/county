# Real-stack end-to-end tests

The second tier of web tests. `e2e/` runs the web build against `fake-api.mjs` and is fast.
This tier runs the production web build, the real Quarkus API and PostgreSQL together, so
it catches drift between the fake API and the real one, and exercises the API's token
verification and subject-to-tenant resolution.

| Process | Port | What |
|---|---|---|
| `semaphore-fake.mjs` | 3296 | Local stand-in for Semaphore: the account of an API key, and a text, which it keeps for the spec to read and sends to nobody. Nothing calls Semaphore itself. |
| `paymongo-fake.mjs` | 3297 | Local stand-in for PayMongo: the four calls of the API, a page where an order is paid, and the signed event. Nothing calls PayMongo itself. |
| `oidc-issuer.mjs` | 3298 | Local OpenID Connect issuer standing in for Google. Fresh RSA key per run. |
| `api/build/quarkus-app/quarkus-run.jar` | 3299 | The real API, pointed at the issuer and at a fresh schema. |
| `npm run start` | 3200 | The production web build, calling the API. |

What these tests write of stock through the API names a branch, as it must since PI15 PR B: `firstBranchApi` in `support.ts` has the one a business starts with.

## Run it

```bash
pg_ctlcluster 16 main start                    # cloud sessions; PostgreSQL must be reachable
(cd ../api && ./gradlew quarkusBuild -x test)  # builds build/quarkus-app
npm run e2e:real -- --trace off
```

The `psql` command-line client must be on the PATH: `link-expiry.spec.ts` uses it (see below). It is on the
GitHub runner image and in the cloud environment; elsewhere install the PostgreSQL client package.

The database defaults to `county_e2e` on `localhost:5432`, user `county`, password
`test-only`. Override with `E2E_DB_HOST`, `E2E_DB_PORT`, `E2E_DB_NAME`, `E2E_DB_USER` and
`E2E_DB_PASSWORD` (read once, in `env.ts`); `E2E_API_JAR` points at a jar elsewhere. The web build runs again under this tier's
API origin, because `next.config.ts` bakes `COUNTY_DEV_API_ORIGIN` into the build. Every run creates a schema named
`county_e2e_<timestamp>` and never drops it, as the API tests do.

## Sign-in

Google cannot run headless. The tests mint an Auth.js session cookie whose ID token the
local issuer signed (`support.ts`), and the API verifies it against the issuer's discovery
document and JWKS: signature, issuer, audience and expiry are checked for real, and the
subject resolves to an owner through `external_identity`. **Not covered: Google itself**, the
OAuth redirect, consent, and the refresh-token exchange in `auth.ts`.

## Specs

Each file is a story on its own owner, so tenants never share data.

- `demo.spec.ts`: the functional spec section 10 demo script, the settings preview, and the
  no-JavaScript order page with cancel.
- `quotes.spec.ts`: draft, send, accept, decline, and the owner seeing the order.
- `discrepancy.spec.ts`: short-delivery reports: the reseller reports with JavaScript off and the
  owner approves it, then the owner reports on a second order and the reseller declines.
- `isolation.spec.ts`: two owners, one UI each, and guessed ids.
- `history.spec.ts`: order history on the owner's order page: placed by the reseller, then confirmed
  and delivered by the owner, whose payment adds no line to it, and a reseller's cancel from the link.
- `payments.spec.ts`: payments (PI16 B and C). The owner delivers an order of ₱1,200.00 and records ₱400.00 of it at once, then the rest from its page, and voids the first as a mistake.
  The reseller's payments page, the list of resellers and the statement say what is owed again. Another business is 404 to voiding the payment and finds nothing on that page.
  Then credit: a paid order is cancelled, its money shows as credit, "Use credit" puts it on another order, whose line names who used it, and the button goes when none is left. Another business is 404 to using it.
- `online-payments.spec.ts`: online payments (PI17 C), on `paymongo-fake.mjs`. The owner connects an account on Settings with a key the spec makes; a reseller (JavaScript off) pays ₱1,200.00 from the link and reads "Paid" once the signed event came; an event
  with another signature is 404 and leaves its order awaited. A second payment is told to nobody: "Check now" says that PayMongo was asked less than a minute ago, because making the session was a call too, and finds it a minute later, so this test takes over a minute. Another business is 404 to the check.
  The run makes the API's sealing key.
- `notifications.spec.ts`: notifications (PI19 D). An order from a reseller's link is in the list and the count of the owner and of a staff member; the owner marks all as read and the staff member's is still new.
  The switch of email is off under "Email is not set up on this server", because this stack sends none. A second business has no row and no number, and marking with the first one's id marks nothing of the first.
- `sms.spec.ts`: texts to resellers (PI19 E), on `semaphore-fake.mjs`. The owner connects an account on Settings with a key the spec makes, turns a reseller's texts on and confirms an order. The API reads the real clock and
  sends from 7:00 to 21:00 in Manila, so the spec asserts by the hour: from 07:05 to 20:55 the stand-in got one text, to `639…` and without a link, and the list says "Sent"; at any other hour "Waiting" or "Sent", and one text at most.
  The list has no number and no words of a text. Another business lists nothing and is 404 to switching the reseller. The run asks for a round of sending every 2 seconds (`COUNTY_DISPATCH_EVERY`).
- `fractions.spec.ts`: a kg product takes 1.5 and 0.333, the total rounds half up, a half pack is refused
  with 422 by the order page and by the API (and makes no order), and the owner's order page and production run show the same quantities.
- `price-tiers.spec.ts`: price tiers end to end. The owner creates a tier, prices a product and assigns a reseller through
  the screens, the reseller sees and is charged the tier price, and a later price change does not touch the placed order;
  after Retire the reseller keeps its price and nobody new can be given the tier; a second owner gets "Price tier not
  found" and 404 from the API for every operation; and the API's own 422 for a bad price or name.
- `recipes.spec.ts`: products that are not for sale, and recipes. The owner adds Pork and Flour without a price and writes what 48 pack of
  Tocino take; a reseller's page has no ingredient on it, and an order of 96 pack makes the production run say what the kitchen needs and what is
  short; Flour gets its first price after a confirm and only then is on the page; and another business gets a 404 for the recipe.
- `production.spec.ts`: what was made. The owner records the day's Tocino into a lot, short of Pork, and the day says that nothing is left to make; a tray made on a
  day with no orders takes of that lot, and the lot's page leads to both runs; another business gets a 404 and an empty list, and the reseller's page says nothing of it.
- `purchasing.spec.ts`: suppliers and purchase orders (PI14 A). The owner adds a supplier, writes a draft of 10 Sack of 25 kg, saves 12 and orders it, which the product's unit then outlives (409); the next
  form is filled in by what was ordered; the purchase order is cancelled, and the Audit log names the supplier and "purchase order 1" and shows no number, address or cost. Another business is 404 to all of it and lists nothing.
- `receiving.spec.ts`: receiving against a purchase order (PI14 B). Of 12 Sack of 25 kg, 4 come into a lot with the supplier's receipt number, after which the purchase order is not cancelled; then 8.5, which is more than was ordered
  and closes it. The stock, the history of the variant and of the lot, and the owner's page say what came, of whom and who closed it. Another business is 404 to reading and receiving it and lists nothing.
- `branches.spec.ts`: a second branch (PI15 B). The owner adds Cebu on Settings, sets Main's cut-off to 00:00 and Cebu's to 23:59, and adds a reseller at each: their orders of the same minute are a day apart,
  and their pages say nothing of a branch. The product is counted at both, 40 and 5; the reseller at Cebu is refused 10 with "Only 3 pack left" while the one at Main has 10, and is served once 7 more are received at Cebu.
  Then the one at Cebu is refused 6 of what is all promised there, the owner moves 10 from Main, and the same order is placed (PI15 C); the note of the transfer shows as text. A run in the last minute before midnight in Manila may fail.
- `minimum-order.spec.ts`: the minimum order per product. The owner sets minimums from the Add product dialog and from a row
  on Products, the reseller's price list (JavaScript off) shows them, an order under one is refused with the reasons and makes
  no order, an order at it is placed, and a small top-up for the same delivery date is placed too. It places orders in real
  time, so its first test sets the cut-off 12 hours from the current Manila time, which keeps a run from crossing the
  cut-off between two orders.
- `order-window.spec.ts`: ordering hours. The owner sets hours on Settings, the reseller's price list (JavaScript off) says
  ordering is closed and when it opens with the form disabled, a direct post to the API is 422 "Ordering is closed" and makes no
  order, and once the owner reopens ordering the same page places the order. It runs in real time, so it sets hours from the
  current Manila hour that stay closed for the whole run (20:00 to 21:00 from the morning, 01:00 to 02:00 from the afternoon).
- `paging.spec.ts`: search and paging on Products and Resellers, then Orders and Quotes. An owner with 51 products sees 50 and "Load more", searches
  products and resellers by name (a mobile number finds nobody), and a second owner's searches find nothing of the first's,
  in the screens and through the API, where the first owner's `nextCursor` only moves the second within their own rows.
  A second story places 51 orders through two resellers' links: Orders shows "All 51" and "Placed 51" over 50 rows with
  the summary line and the navigation count, searches by reseller name and by `#7` narrow the rows and not the chips, and
  Quotes finds by name and by `#Q3`.
- `staff.spec.ts`: staff (PI5, ADR 0022). The owner invites an address through the Staff screen; a user with the same address and
  `email_verified` false sees no invitation and cannot accept (404); the verified person joins from the set-up screen, confirms an
  order, and the owner's order page names them; the staff member's `PUT /settings` and `GET /staff` are 403; they stop a reseller's texts and are 403 to the account, the list and turning texts on (PI19 E); the owner removes them
  behind the dialog, their next call is 404, `/me` has no business, their tab lands on set-up, and the order's history still names
  them; an address nobody invited lists nothing. The token's claims come from the issuer: `POST /mint` signs `email_verified` and `hd`
  as given (`TokenClaims` in `support.ts`), so a spec can mint what Google would and what it would not.
- `audit-log.spec.ts`: the audit log (PI6). The owner changes a price, blocks a reseller and moves the cut-off, and a staff member
  who joined reissues a link; the owner's Audit log lists every entry newest first with each person's name and role (`Luz Santos
  (staff)`, `E2E Owner (owner)`) and each change, shows no address, mobile number or link, and narrows to Staff; the staff member's
  `GET /audit-log` is 403 and they have no link or page; when the staff member takes the owner's name through `GET /me`, their
  entries read `E2E Owner (staff)` and never as the owner's (plan A17); a second owner's log is empty, on the page and through the
  API.
- `delivery-calendar.spec.ts`: the delivery calendar (PI7). The reseller's page (JavaScript off) shows a date; the owner closes
  it on Settings and the page moves to a later one; a direct `POST` naming the closed date makes an order for the later date, and
  its confirmation shows it; the owner limits the reseller to one weekday and the page's date is that weekday; the owner opens the
  day again; the Audit log names the owner beside each of the three changes and never shows the day's note. The run is in real
  time, so every date is read from the API.
- `reports.spec.ts`: Reports and the statement of account (PI8). A reseller named `=HYPERLINK("https://example.test","Rosa")`
  orders with the note `@SUM(1,2)` and the owner delivers. For the order's own delivery date, read from the API's answer since
  the run is in real time, the orders file saved from the Reports screen starts with the byte order mark, ends every record with
  CRLF and starts both cells with a `'`; the three sales files agree on the sale; the statement shows the order with nothing paid and all of it left, and the
  line on input tax. A second owner's four files are headers alone, and the first owner's statement address says "Could not load
  the statement, try again" and shows nothing of theirs (the API's 404).
- `import.spec.ts`: Import (PI8). The owner imports three products and two resellers from two files on the Import screen; they are
  in the lists with their prices, unit and minimum, an imported reseller's link opens the price list, and a product named `=1+1`
  shows as text; the Audit log names the owner beside each of the five and shows no number or link; the same files again name every
  line as already there and add nothing, to the lists or to the log; a second owner starts with none of it and imports the same names
  and numbers as their own.
- `units.spec.ts`: the business's own units (PI9 A). The owner adds Tray and `g`, which takes fractions, on the Units screen and puts a
  product on each; a reseller (JavaScript off) orders 2 Tray and 0.5 g, and half a Tray posted to the page is 422; after Tray is
  renamed Flat the order still says 2 Tray and the price list says Flat; the Audit log names both units; a second owner has the
  three every business starts with and neither of these, and the first owner's unit id is 404 to them, to rename and to sell by.
- `selling-units.spec.ts`: a product by the pack and by a Case of 24 (PI9 B). The owner adds the Case at ₱2,400 in the dialog and prices
  it at ₱2,200 for a tier; a reseller on the tier (JavaScript off) is refused 2 pack against a minimum of 20 and orders 2 pack and 1
  Case at the tier's price; the production run says 26 pack; the order and the owner's report each show two lines; the orders file
  ends with what the unit contains, the quantity in packs, the base unit and the variant's label; another business is 404 to the unit, the product
  and the selling unit.
- `variants.spec.ts`: a product in two sizes (PI10). The owner labels it 250 g and adds 500 g at ₱210 in the dialog, after a label already
  taken is refused, and prices 500 g at ₱190 for a tier; a reseller on the tier (JavaScript off) sees one group and orders both; the
  confirmation, the production run and the owner's report name each size; the Audit log names both variants and the tier price's; a
  retired size leaves her page and stays on the order; another business is 404 to both operations, with its own product too.
- `stock.spec.ts`: stock on hand (PI11). A product sold by the pack and by a Case of 24 is tracked from a count of 40 pack while a reseller's
  order holds 6 pack and 1 Case; the dialog says 30 promised, so 10 available; the order is delivered from its page and 10 are on hand,
  with the order named in the history; more than there is cannot be removed, 5 are received with a note that is markup and shows as text;
  a reorder point marks the row low; a count overtaken by an adjustment says 13 on hand now and is then saved; the Audit log
  names the start and the reorder point; a reseller (JavaScript off, 390 px) is refused a Case and then 13 pack of the 12 left, with what is
  left, and the same form is placed once 3 more are received; a quote for more than is left stays open and is accepted after the next
  receipt; a product counted once keeps its unit after tracking stops; another business is 404 to eight
  of the operations, lists nothing and finds no history page.
- `lots.spec.ts`: lots and expiry (PI12). The owner turns the lots of a tracked product on and receives two, B2 expiring 60 days from today
  and then A1 in 30; the list has A1 first; an order for 8 is placed (JavaScript off, and the reseller's page says nothing of lots) and delivered:
  A1 is empty and gone from the list, B2 holds 7, and the history has a line for each; another business is 404 to eleven operations and its expiring list is empty.
  A second business has 4 pack in no lot and 6 a week expired: a reseller (JavaScript off, 390 px) who wants 5 is told "Only 4 pack of Tocino left." and nothing of
  why; the owner finds the expired lot on the Expiring tab, writes it off, sorts the 4 into a lot, delivers an order for 3, and goes from its "Lots delivered" to the
  lot's page, which names the reseller; then corrects the lot's date, which the Audit log has before and after.
- `link-expiry.spec.ts`: a new link expires in 90 days, an expired link reads as expired and answers 404 (to the
  page, to an order posted to it and to the API), and reissuing gives a fresh link.

## Journeys, with pictures

Three specs walk the app as whole user journeys, screen to screen on one tenant, and leave a picture of
every step. The feature specs above prove one feature each; the journeys prove the screens hand state to
each other (a renamed business on the reseller's page, a switched-off product missing from it, a cancelled
order missing from the production run) and cover screens nothing else walks (product inline edit, Settings
save, Sign out, the status chips, the Cancel order and Cancel quote dialogs, the whole dashboard on a phone).

| Spec | Who and what | Viewport | Pictures |
|---|---|---|---|
| `journey-owner.spec.ts` | A new owner from sign-in to a delivered, paid order and a delivery report, gives a reseller her own prices with a price tier, invites a staff member who joins and is removed (J1.11), reads who changed what in the Audit log (J1.12), keeps a delivery calendar: a Saturday cut-off, a closed day with a note and a reseller delivered on Tue and Fri only (J1.13), saves Sales by reseller for order 1's delivery date and shows Aling Rosa's statement of account for it (J1.14), imports two products and a reseller from files after a wrong price is named by its line (J1.15), then signs out (J1.16); another owner gets 404 for that order and quote | 1280 x 900 | `owner/` |
| `journey-reseller.spec.ts` | A reseller with a link, JavaScript off: orders, cancels, is too late to cancel, accepts a quote, reports a short delivery and sees it answered; another reseller's order and a blocked link answer 404 | 390 x 844 | `reseller/` |
| `journey-owner-phone.spec.ts` | The owner at the market: confirms, delivers and records the payment from the cards of a 390 px screen, and looks through Resellers, Products, Price tiers and Settings, and none of the ten screens scrolls sideways | 390 x 900 | `owner-phone/` |

```bash
npm run e2e:real -- --trace off journey     # the journeys alone
```

- **Where the pictures are.** `web/journey-screens/<journey>/NN-<step>.png`, numbered in the order of the
  steps. The folder is git-ignored, and each journey empties its own folder when it takes its first picture.
  In CI the same folder is uploaded as the `journey-screens` artifact (success or failure, kept 14 days).
  Each picture is also attached to the Playwright report, in whichever reporter you run.
- **How a step is written.** `journey.ts`: `createJourney(name).step(title, page, body)` runs `body` as a
  named `test.step`, then takes a full-page picture of `page`. `expectScreens()` at the end of a journey checks
  the folder holds exactly the pictures that run took, with no gap in the numbers. File names come from
  `shotFile` in `journey-names.ts` (digits, `a-z` and `-` only; it is unit-tested by `journey-names.test.ts`,
  which `npm test` runs).
- **Order links are masked.** An order link or quote link is a credential, and the repository is public, so
  the helper paints over every element whose text looks like one (`ORDER_LINK`) on every picture, with no way
  to opt out. A journey asserts the link is on screen where the mask is needed (the link dialog, the quote
  share dialog), so a change that moved the link out of reach of the mask fails the journey and not the
  privacy of the picture. The artifact holds PNG files only: tracing stays off, and no video, HAR or HTML
  report is made.
  The masking covers the pictures only. When a run fails, an order link can still appear in the job log
  (a failed `goto` or `toMatch`) and in the `playwright-report` failure artifact, as it can for the other
  specs; those links die with the run's database.
- **No visual baselines.** The pictures are for people to look at, not to compare. Dates and times differ on
  every run (this tier has no injectable clock), and fonts differ between a laptop and the runner, so a pixel
  comparison would fail daily. Date text is asserted by its shape, as in the other specs, and nothing asserts
  on a toast.
- **What a journey may not do.** It adds no endpoint, flag or clock to the API or the web app. If a journey
  shows a defect, the defect is its own work item and the journey does not change app code to hide it. A run that
  crosses midnight in Manila between two steps may fail, as with the other specs.

## Moving time for the expiry spec

The API has no clock and no test endpoint, so `link-expiry.spec.ts` cannot wait 90 days. It calls
`expireResellerLink` (`support.ts`), which sets one reseller's `token_expires_at` into the past with `psql`:
`execFileSync` with an argument array and no shell, the password only in the child's `PGPASSWORD`, the
schema and the token passed as `psql` variables and used as `:"schema"` and `:'token'` in fixed SQL, and
`search_path` limited to the run's schema. It refuses a schema that does not start with `county_e2e_`, and fails unless exactly one reseller row changed. If
`psql` is missing it fails and says so.
