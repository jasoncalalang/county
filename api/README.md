# County backend

Initial backend slice. Java 21 **JDK**, Gradle wrapper and a reachable PostgreSQL 17
are required. No Docker or Quarkus Dev Services are required or started.

## Development

Create a local development database and separate disposable test database, owned by
a local development role. Supply credentials in your shell, never commit them:

```sh
export COUNTY_JDBC_URL=jdbc:postgresql://localhost:5432/county
export COUNTY_DB_USER=county
export COUNTY_DB_PASSWORD=your_local_password
export GOOGLE_CLIENT_ID=your_development_google_client_id
export COUNTY_PUBLIC_URL=http://localhost:3000
./gradlew quarkusDev
```

Online payments are off without a sealing key. To try them, also set `COUNTY_SECRETS_KEY="$(openssl rand -base64 32)"`, and keep it: another key does
not open what this one sealed.

Email to members is off without a sender (PI19). To try the switch, also set `COUNTY_MAIL_FROM`, such as `county@example.test`. Dev mode then takes every email and sends none, and shows none either, because the log names no address.
To have them sent, also set `QUARKUS_MAILER_MOCK=false` and `COUNTY_MAIL_HOST`, `COUNTY_MAIL_PORT`, `COUNTY_MAIL_USERNAME` and `COUNTY_MAIL_PASSWORD` of a server that offers STARTTLS with a certificate this machine trusts.

Google OIDC verifies ID tokens and their audience. Owner calls use `Authorization:
Bearer <Google ID token>`. There is no development authentication bypass in production
code. Tests use Quarkus test-security annotations; this does not verify a live Google
OAuth browser flow. The future Next.js/Auth.js web app owns OAuth sign-in.

## Verification

```sh
export COUNTY_TEST_JDBC_URL=jdbc:postgresql://localhost:5432/county_test
export COUNTY_TEST_DB_USER=county
export COUNTY_TEST_DB_PASSWORD=your_local_test_password
export COUNTY_TEST_SCHEMA=county_test_$(date +%s)
./gradlew test build
```

Choose a unique schema per integration run. Flyway creates and migrates it; tests
never clean a database. Remove disposable schemas afterwards using your local DB
admin tools. The integration suite must fail if PostgreSQL is unavailable; it does
not silently skip. Tests do not use production credentials or an external Google login.

For domain-only tests: `./gradlew test --tests 'ph.com.ridgewell.county.domain.*'`.

### Tests at a fixed time

Every read of the current time in `src/main` goes through the injected `java.time.Clock`
that `Clocks` produces (`Clock.systemUTC()`); persistence code reads it through
`Times.now(clock)`, once per action and after the action's last row lock, so a request that waited
acts at the time it got the lock, not the time it arrived. In `@QuarkusTest` classes the clock is a `TestClock`
(`src/test`, replaces the `Clocks` producer for tests only): it follows the system clock until
a test pins it.

```java
@Inject TestClock clock;

@AfterEach
void releaseClock() {
  clock.release();
}

@Test
void atTheCutoff() {
  clock.pin(TestClock.manila("2026-11-16T16:00:00"));
  // call the API; the application sees 16:00 in Manila
}
```

Rules: release the clock in `@AfterEach`; pin whole microseconds (PostgreSQL stores no
finer); a reseller link created by SQL fixture expires 90 days after the database's own
`now()`, so pin before that or set `token_expires_at`. Nothing in production can move time:
there is no setter, header, parameter or endpoint for it, and `ClockUsageTest` fails if a
static time read or a clock setter appears in `src/main`.

## API

Root `/api`; health `/q/health`, OpenAPI `/q/openapi`. Generated OpenAPI is written
under `build/openapi` during build; the versioned contract is `contract/openapi.yaml`.
`./gradlew verifyOpenApi` checks drift and runs as part of `check`/`build`. After an
intentional API change, run `./gradlew updateOpenApi`, inspect and commit its diff.

Who may call what (PI5, ADR 0022): every operation of a signed-in resource carries `@Requires` with one of three levels
(`Access`: `SIGNED_IN`, `MEMBER`, `OWNER`), and the single `AccessFilter` checks it before the body or any row is read.
An operation with no `@Requires` is treated as owner-only, and `AccessTable` fails the build until it is declared. `GET /me`,
`POST /tenants`, `GET /settings/preview`, `GET /invitations` and `POST /invitations/{id}/accept` are `SIGNED_IN` and need only a
verified token; 61 operations are `MEMBER` (the owner or a staff member of the business); 70 are `OWNER` only (the 11 before staff,
the four staff operations below, `GET /audit-log`, the five of the delivery calendar: `GET /settings/delivery-calendar`,
`PUT /settings/delivery-calendar/cutoffs`, `PUT` and `DELETE /settings/delivery-calendar/blackouts/{date}` and
`PUT /resellers/{id}/delivery-days`, the five reports: `GET /exports/orders`, `GET /exports/sales-by-reseller`,
`GET /exports/sales-by-product`, `GET /exports/sales-by-date` and `GET /resellers/{id}/statement`, the two imports:
`POST /imports/products` and `POST /imports/resellers`, the three of units: `GET /units`, `POST /units` and
`PUT /units/{id}`, the four of selling units: `POST /products/{id}/selling-units`,
`PUT /products/{id}/selling-units/{sellingUnitId}`, and `PUT` and `DELETE` on that path's `/tier-prices/{tierId}`, the two of
variants: `POST /products/{id}/variants` and `PUT /products/{id}/variants/{variantId}`, three of stock:
`POST /products/{id}/stock-tracking/start` and `/stop` and `PUT /stock/{variantId}/reorder-point`, three of lots:
`POST /products/{id}/lot-tracking/start` and `/stop` and `PUT /lots/{lotId}`, three of recipes: `POST /products/not-for-sale`, and `PUT` and
`DELETE /products/{id}/variants/{variantId}/recipe`, and the eleven of purchasing: `GET` and `POST /suppliers`, `PUT /suppliers/{id}`,
`GET /suppliers/{id}/last-lines`, `GET` and `POST /purchase-orders`, `GET` and `PUT /purchase-orders/{id}`, and `POST` on that path's `/order`, `/close` and `/cancel`, the four of branches: `POST /branches`, `PUT /branches/{id}`, `POST /branches/{id}/close` and
`PUT /resellers/{id}/branch`, the void of a payment: `POST /payments/{id}/void`, the three of online payments: `GET`, `PUT` and
`DELETE /settings/online-payments`, and the five of texts: `GET`, `PUT` and `DELETE /settings/sms`, `GET /sms-messages` and `POST /resellers/{id}/sms/start`). A caller
with no business is `404` on a `MEMBER` or `OWNER` operation, a staff member on an `OWNER` operation is `403` ("Only the owner can do this"), and another tenant's rows are `404`. `GET /me`
carries `role` (`owner`, `staff` or null before set-up). `POST /tenants` is `409` for a caller who already belongs to a business,
as owner or as staff. The owner is `business.owner_user_id`; staff are `staff_member` rows (V12, one business per user).

Staff and invitations (PI5 PR B, ADR 0022; V14 `staff_invitation`): the owner invites an address and the invited person joins.
`GET /staff` (`{staff: [{id, displayName, email, joinedAt}], invitations: [{id, email, invitedAt, expiresAt}]}`),
`POST /staff/invitations` (`{email}`: 201 for a new invitation, 200 when the business had already invited the address, which
renews it for 7 days from now), `DELETE /staff/invitations/{id}` and `DELETE /staff/{id}` (204; another business's id, an unknown id
and the owner's own user id are the same 404) are `OWNER` only. `GET /invitations` (the unexpired invitations the caller's token
can claim: `[{id, businessName, invitedAt, expiresAt}]`) and `POST /invitations/{id}/accept` (204) are `SIGNED_IN`.
An address is plain ASCII, trimmed and lower-cased and nothing else: dots and plus tags stay, so `ana@gmail.com` and
`a.na@gmail.com` are different addresses. A bad one is 422 on `email` with one message that never repeats it. A business has at
most 50 staff and open invitations together (409; renewing still works), and an expired invitation counts until it is cancelled.
An invitation can be claimed only by a token whose `email_verified` is the JSON value true and whose address is `@gmail.com` or
whose token names a Workspace domain (`hd`): Google is authoritative for those. Accepting joins the user behind the token's
`sub`, records the token's name and email on the user as `GET /me` does (so the owner's list names them even if they never open
the dashboard), deletes the invitation, and is 409 ("You already belong to a business") for an owner or staff member whatever the id; an
unclaimable token and an unknown, expired, cancelled or another person's invitation are one 404. The address is read from the token
once, to match; no stored email ever decides who someone is or who may join (it is also where a member's own notifications go, if they ask for it), and nothing is logged or answered with an address. Removing a staff member
ends their access at their next call (404), deletes in the same transaction the business's invitations for the address county last
saw for them (`app_user.email`, trimmed and lower-cased; an invitation to another address of theirs stays open), and keeps their
name on the events they caused; links they saw keep working until the owner reissues them. Deploy note: rolling back from this release to the previous one while staff exist is not safe (that release
honours `staff_member` rows, records the owner's user id on a staff member's actions and has no way to remove staff); roll back past
it, or delete the `staff_member` rows first. Neither rollback starts, and H3 does not change that: that release and the ones before it
were built without `quarkus.flyway.ignore-future-migrations`, so they refuse this schema (Flyway refuses the migrations it does not
have) and the chart's `maxUnavailable: 0` keeps the newer pod serving. Do not force one with `QUARKUS_FLYWAY_IGNORE_FUTURE_MIGRATIONS`.

Audit log (PI6, ADR 0022; V15 `audit_entry` and `audit_change`): who changed what in a business, and when. 52 kinds of change
are recorded (`Audit.Action`: a product's or a price tier's creation and edit, a tier price set or cleared, a reseller's tier,
creation, edit, block, unblock, link reissue and delivery days, the settings and the ordering hours, the cut-off by day, a day
without delivery added or removed, a staff invitation, its cancellation, a join and a removal, a quote's creation, send and
cancel, the creation and edit of a unit, a selling unit and a variant, the start and the stop of a product's stock tracking and of its lot
tracking, a variant's reorder point, the saving and the removal of a recipe, the creation and edit of a supplier, the creation, edit, ordering, closing and cancelling of a
purchase order, the creation, edit and closing of a branch and the move of a reseller to another, the connecting and disconnecting of a PayMongo account, whose entry has its mode and nothing else of it, and the correction of a lot, whose entry always has the lot's code and date before and after, equal or not, since it
names only the variant), each with the actor's user id, the time and, where values changed,
one row per field with its value before and after as text (at most 80 characters). A call that changes nothing records nothing.
An import (PI8) records what the same creates one by one would, one entry for each created row and none of its own; a refused or
replayed import records nothing.
Orders and delivery reports are not recorded here: `order_event` and the report's user ids already name their actor. Nor is stock received, removed, counted or sorted into a lot: a
`stock_movement` names its own, and so does a receipt of a purchase order, also when it closes the purchase order. Nor is a payment, its
void or a use of credit: each names its user and its time and cannot be changed. A payment that came online is the same, also when a member's
"Check now" found it: it is of the business's owner. The entry is
written by `persistence/AuditLog`, the only writer, in the change's own transaction (`@Transactional(MANDATORY)`) after the
service's last check, so it commits or rolls back with the change; the service hands it the caller and the one clock read of the
action. The tables are append-only: triggers refuse `UPDATE`, `DELETE` and `TRUNCATE`. The product, price tier, reseller, quote, unit, selling
unit, variant, supplier and purchase order an entry names, and a change's entry, are composite foreign keys inside the entry's business; the actor and a removed staff
member are plain foreign keys to `app_user`, and the invitation id has no key, since an invitation is deleted when it is
cancelled or accepted. `GET /audit-log?limit=&after=&area=` is `OWNER` only: `{items, nextCursor}`, newest first by
entry id, 50 by default and at most 200, `after` the previous page's `nextCursor`; `area` is exactly `catalog`, `resellers`,
`settings`, `staff`, `quotes` or `purchasing`, and anything else, empty included, is 422 on `area`; `q` is ignored. An entry
(`AuditEntryView`) names the actor by display name and computed role (`owner` or `staff`; the screen shows both, since the
name is the person's own and can change after the fact), and the product, tier, reseller, unit, quote
number, supplier (`supplierName`), purchase order (`purchaseOrderNumber`) and removed member it refers to by their names now, with the label now of the variant it is about (`variantLabel`, also for a
price of one of its selling units); it lists only the actions and fields this release knows, so entries a
later release wrote are left out. The rule for new work: every mutation of the contract has a row in `AuditTable` (the test
fails the build without one), either the actions it records, with its `AuditLog` call in the service's transaction and its
sentence in `web/lib/dashboard/audit.ts`, or a reason it records none.
Personal data: the log is kept as long as the business, with no purge. It stores user ids, invitation ids and the business's own
values only: a reseller's name and mobile number, and a supplier's name and how to reach it, are recorded as changed with no value, a purchase order's entry says no cost and no field, and no token, link, email address or
display name is stored; names are joined when the log is read.
Deploy note: changes made while a previous release runs (after a rollback, or on an old pod during a rollout) are not recorded,
and the log does not show the gap; nothing before this release is recorded. The previous release, built from H3 on, starts on
this schema and ignores both tables; a release built before H3 does not start on it. After a rollback, keep
`V15__audit_log.sql` unchanged on `main`.

Operations below are named by the area that carries them: `/me`, `POST /tenants`, `GET/PUT /settings`,
`GET /settings/preview?cutoff=HH:mm&deliveryDays=1&deliveryDays=4` (`{deliveryDate, cutoff, timeZone}`: the date and today's
cut-off with these settings and the caller's delivery calendar), `PUT /settings/order-window`,
`GET /products?limit=&after=&q=`, `POST /products`, `PUT /products/{id}`, `GET /resellers?limit=&after=&q=`,
`POST /resellers`, `PUT /resellers/{id}`,
`POST /resellers/{id}/{block|unblock|reissue-link}`, `GET /orders?limit=&after=&q=&date=&status=`,
`GET /orders/counts?date=`, `GET /orders/{id}`, `POST /orders/{id}/{confirm|cancel|deliver|mark-paid}`,
`GET /production-run?date=YYYY-MM-DD`.

Owner, price tiers (Beyond v1, dashboard screens are web item PI1; see the build plan in
county-architecture): `GET/POST /price-tiers`, `PUT /price-tiers/{id}`,
`GET /price-tiers/{id}/prices`, `PUT/DELETE /products/{id}/selling-units/{sellingUnitId}/tier-prices/{tierId}`,
`PUT /resellers/{id}/price-tier`. A reseller on a tier sees and is charged the
tier price of the selling unit where one is set, else that unit's own price.

Owner, quotes (Beyond v1; build plan §3 in county-architecture):
`GET /quotes?limit=&after=&q=&status=&resellerId=`, `GET /quotes/counts`, `POST /quotes`, `GET /quotes/{id}`,
`POST /quotes/{id}/{send|cancel}`. A quote prices its lines for one reseller as an order
placed now would be (tier price, else base price) and captures them. Only a sent quote
shows on the reseller's link.

Owner, short-delivery reports (Beyond v1; build plan §4 in county-architecture, ADR 0012):
`POST /orders/{id}/discrepancy` (201; 200 when the same key is replayed), `GET /orders/{id}/discrepancy`,
`POST /orders/{id}/discrepancy/{approve|decline}`, `GET /discrepancies?status=open|approved|declined`.
A report filed or resolved by the business's side records the acting user's id (V13 `filed_by_user_id`,
`resolved_by_user_id`; not on the wire); one from before staff, or one a reseller filed, holds none.

Public reseller: `GET /order/{token}`, `POST /order/{token}/orders`,
`GET /order/{token}/orders/{id}`, `POST /order/{token}/orders/{id}/cancel`,
`GET /order/{token}/quotes` (open quotes), `GET /order/{token}/quotes/{id}`,
`POST /order/{token}/quotes/{id}/accept` (body `{idempotencyKey}`; 201 with the new order,
200 with the order an accepted quote already placed), `POST /order/{token}/quotes/{id}/decline`.

Reseller, short-delivery reports: `POST /order/{token}/orders/{id}/discrepancy` (201; 200 replay),
`GET /order/{token}/orders/{id}/discrepancy`, `POST /order/{token}/orders/{id}/discrepancy/{approve|decline}`.

Accepting a quote places an order at the quote's captured prices, even if a product's
price has changed or it has been deactivated since; placing an order directly uses today's
prices and refuses inactive products. Both refuse more than is available of a product whose stock is tracked
(Stock, below): an acceptance is then a 422 that leaves the quote sent, to be accepted once there is enough.
Creating and sending a quote never look at stock. The order gets the delivery date of an order placed
at acceptance, not the estimate shown on the quote. Quotes expire on read: a sent quote
reads as `expired` the day after its `expiresOn`, and can no longer be accepted or
declined. Quote numbers are a per-business sequence separate from order numbers.

Reseller links (W2, ADR 0018): a link works for 90 days after its token was issued. Creating a reseller and
`POST /resellers/{id}/reissue-link` issue a token and set `token_expires_at` 90 days ahead; the old token is
unknown at once. `ResellerView.linkExpiresAt` shows the expiry. Using a link, unblocking and editing a
reseller never change it, and no request body can set it (extra fields are ignored). The lifetime is the
constant `ResellerLink.LIFETIME`, not a setting. An expired link is refused at its expiry, not after it, and
exactly as a blocked, unknown or malformed one is: the same `404` with the same body and content type on every
`/order/{token}/...` operation, so nothing tells a caller which it was. `persistence/ResellerLinks.resolve` is
the single lookup (it also issues tokens) and every reseller service goes through it; the link is resolved
before an idempotency key is looked up, so a replay through an expired link is a 404 too. Reissuing a blocked
reseller's link leaves them blocked, and unblocking does not renew an expired link. V9 gives existing links 90
days from the migration. The owner's reseller operations are one method each in `OwnerResellerResource`
(`GET/POST /resellers`, `PUT /resellers/{id}`, `POST /resellers/{id}/block`, `/unblock`, `/reissue-link`).

Search and paging (PI4; plan `docs/superpowers/plans/2026-12-03-search-and-pagination.md`): `GET /products`,
`GET /resellers`, `GET /orders` and `GET /quotes` answer one page, `{"items": [...], "nextCursor": "..." | null}`, where null is the end of the list;
the rows keep their shape. `limit` is a whole number from 1 to 200 (default 50), `after` is the `nextCursor` of the
previous page, and `q` is 1 to 80 characters after trimming. Each is refused, never clamped, as a 422 keyed by its name
(`Use a number from 1 to 200`, `Use the nextCursor of the previous page`, `Use 1 to 80 characters`), also when it is
present but empty, and the answer never repeats what was sent. Products come active first, then by id; resellers by
name ignoring case, then by id. `q` is a case-insensitive substring of the name, with `%`, `_` and `\` taken literally;
mobile numbers and link tokens are not searched, so a search never puts them in a request address. Paging is by keyset,
not offset: a cursor is unpadded base64url of a JSON array, the list's tag and the sort key of the last row sent
(`["p", true, 12]`, `["r", "aling rosa", 5]`), at most 1 024 characters. It holds no tenant, so a forged one only moves
the caller within their own rows; `api/Cursors` checks its shape, types and bounds, and anything else is a 422 on
`after`. The reseller key is the database's own `lower(name)`, never Java's, so it sorts as the column does. A row whose
sort key changes between two pages (a product switched off, a reseller renamed) can appear on both or on neither; a row
inserted between pages never repeats or drops another. A page costs one query of at most `limit + 1` rows (plus one
grouped query for the page's last orders on resellers), no `count(*)` and no new index. Nothing under `/order/{token}`
takes the three parameters. Deploying this changes the shape of four lists: a dashboard tab opened before the release
must be reloaded, and the new dashboard reads an older API's bare arrays as whole lists with no search and no "Load
more", and a 404 from the two count endpoints as no numbers.

Orders and quotes (PI4 PR B): both take `limit`, `after` and `q` beside their own filters (`date` and `status` on
orders; `status` and `resellerId` on quotes) and are checked the same way. Orders come placed, confirmed, delivered,
cancelled (the declaration order of `OrderRules.Status`, never a string compared in SQL), then newest number first, with
cursors like `["o", "placed", 51]`; quotes come newest number first, `["q", 51]`. `q` is a case-insensitive substring of
the reseller's name, or the exact number: `12` or `#12` on orders, `12`, `Q12` or `#Q12` on quotes (1 to 18 digits,
at least 1; anything else is only a name). A mobile number, a link token and an item name are not searched.
A status only moves an order later in the list, so a status change between two pages can make an order come again but never skips one; the dashboard holds a repeated row once, as its later read.
`GET /orders/counts?date=YYYY-MM-DD` answers `{placed, confirmed, delivered, cancelled, earliestOpenDeliveryDate}`, each
status `{count, total}` with the total in pesos, for one delivery date or, with no `date`, for all; the earliest open date
is the earliest delivery date of a placed or confirmed order, null when there is none. It is one grouped query.
`GET /quotes/counts` answers `{draft, sent, accepted, declined, expired, cancelled}`, a sent quote past its last day
counting as expired at the injected clock's date in Manila, as the quote rows do. Both counts are owner-only, read the
tenant from the credential, and answer an owner with no rows zeros (and a null date). The dashboard
reads its chips, summary line, navigation count, default delivery date and Production run footer from them, not from
a list.

Order history (W3): every successful order action (confirm, cancel by the owner, cancel by the
reseller, deliver, mark paid) writes one `order_event` row in the transaction that changes the
order, after the rule check, so a rejected action leaves nothing. An event has the time, the
status before and after, whether the order was marked paid afterwards (a payment writes no event), and the actor: the acting user's id (the
owner's or a staff member's) or the reseller's id, taken only from the verified subject or the link's
token, never from the request. Delivering as paid is one event; marking paid later is an event from `delivered` to
`delivered`. `OrderView.events` lists them oldest first on `GET /orders/{id}`, on the owner
action responses and on the reseller's order, cancel, placement-replay and quote-acceptance
replay responses; it is empty for an order that has had no action, and for orders changed
before V6, which are not backfilled. Each event carries `actorName` and no id: the owner and staff see
the display name of whoever acted (which may be null) or the reseller's name, and `actorRole`
(`owner` or `staff`, computed from the business's owner, null for a reseller and on a link); a link holder sees the
reseller's own name and the business name for what the owner did, never the owner's name or
email. A database trigger rejects `UPDATE` and `DELETE` of an event (`TRUNCATE` is not
covered). Placement has no event: `placedAt` records it.

Fractional quantities (W1, ADR 0017): a line's `quantity` is a decimal above 0 and at most 9999 with up
to three decimal places, on orders and quotes alike; a fourth decimal, zero, a negative, a non-number
and an out-of-range value are all 422 keyed `lines[i].quantity`, as is a huge exponent such as `1e400`
(one too large for the parser to hold is a 400). A product takes a fraction only when its unit does (Units, below);
a fraction of any other is a 422 on the same key, which names the unit. A line total is the unit price times the quantity, rounded half
up to centavos, and must come to at least 0.01 and fit `numeric(12,2)`; the order total is the sum of the
rounded lines, so the lines shown always add up. Quantities leave the API without trailing zeros (`10`,
`1.5`). An accepted quote copies its lines as captured, never re-rounded. The database holds the quantity
as `numeric(7,3)` with a `quantity > 0 AND quantity <= 9999` check on `order_line` and `quote_line`.
`Pricing` prices submitted lines for both orders and quotes under the existing lock order. Deploy V7 with
the release that reads decimals: the previous release would read a fractional row truncated (1.5 kg as
1), so do not serve it beside this one once fractional orders exist.

Units (PI9 PR A, V18 `unit`): what a business sells its products by. Every business starts with `pack`, `kg` and `pc`, and
the owner adds its own, renames any of them, retires one and restores it. All three operations are `OWNER` only, in
`OwnerUnitResource`; a staff member sees a unit's name on the products and lines they may read. `GET /units` answers
`[{id, name, fractional, active}]`, active first, then by name. `POST /units` takes `{name, fractional}` (both required; a name
is not blank, at most 20 characters as sent, spaces around it counted, and stored trimmed) and is 201; `PUT /units/{id}` takes
`{name, active}` (the same name; `active` left out keeps the stored state) and is 200, or 404 for an unknown id and another business's. A name an active unit of the business has already, in any case, is 409 ("A record with
those details already exists"), also when a restore would make two; past 50 units, retired ones counted, a create is 409 ("A business
has at most 50 units"). `fractional` says whether a quantity may have decimals; it is set when the unit is made and never after,
because it gives every stored quantity its meaning. There is no delete.
A product has one base unit, the one it is counted in. `POST`/`PUT /products` and an import's row name it by `unitId`; a
row without one is a 422 on `unitId` ("Choose a unit"), and a `unit` with one of the codes PI9 still took (`pack`, `kg`, `pc`) is not
read. An unknown id is 404, a retired unit 422 on `unitId` ("This unit is retired") unless
the product is on it already, and a change of unit is 409 ("Unit cannot change after ordering") once an order or a quote has a line of
the product, or ("Unit cannot change once stock has been counted") once any variant's stock was (Stock, below), or ("Unit cannot change while a recipe makes or uses this
product") while one does (Recipes, below), or ("Unit cannot change once the product is on a purchase order") once a line of one, a draft's and a cancelled one's too, is of it (Purchasing, below). `ProductView` has `unit` (the name now), `unitId` and `fractional`.
A line of an order, a quote or a delivery report captures the unit's name and `fractional` when it is written (ADR 0012), and
the views, the received-quantity rule and the orders file read the line, so a rename changes no document and a quote accepted
later is judged as it was made. The production run has one row for each variant, under its product's base unit's name now; lines that took
fractions where the unit now does not, or the other way round, are a second row under the name they kept, so kilos are never added to packs.
Deploy note: V18 is expand-first. `product.unit` and the lines' `unit` (`VARCHAR(4)`, their checks unchanged) stay, and until PI10 they were
written, for the release before V18 only: a unit the business made is written as `kg` if it takes fractions, else `pc`. After a rollback
the release before V18, built from H3 on, starts, shows those codes for such units and keeps the whole-number rule from them; it has no Units screen.
What it writes is completed by triggers, so nothing has to be repaired after the roll forward: a new business gets the three
units when its transaction commits, a product gets the unit of the code it is saved with, and a line the name of its product's unit
and whether it takes fractions. That name is the unit's at that moment: if a unit was renamed before the rollback, a delivery
report it files, or an order it makes from a quote, shows the new name where the order or quote it copies keeps the old one;
quantities and prices are right. While it runs it lets a product change unit when only a quote names it. The triggers did nothing for this
release's own writes, and V20 (PI10) dropped them: a rollback to the release before V18 is no longer possible. After a rollback, keep
`V18__units.sql` unchanged on `main`. During the rollout an open tab of the previous dashboard sends back the unit's name as its code: a product on a
renamed or new unit is a 422 on `unit` there until the tab is reloaded, and nothing is written. The exception is a unit named exactly
`pack`, `kg` or `pc` that is not the one that code began as (the seeded pack renamed, then another unit named `pack`): the tab's
save, of a price for example, is taken for the seeded unit and moves the product to it with a 200, or is the 409 about its unit once
an order or a quote has a line of the product. So reload every open dashboard after the deploy, before renaming or adding units.

Selling units (PI9 PR B, V19 `product_variant`, `selling_unit`, `selling_unit_tier_price`): what one variant of a product is sold by (Variants,
below; a product starts with one). The product's base unit is one, made with the variant at the price sent; the owner adds bigger ones, each
containing a whole number of the base unit, 2 to 1000, with a price of its own (a Case of 24 pack at 2,400). Both operations are `OWNER` only, in `OwnerSellingUnitResource`.
`POST /products/{id}/selling-units` takes `{variantId, unitId, contains, price}` and answers 201 with the selling unit;
`PUT /products/{id}/selling-units/{sellingUnitId}` takes `{price, active}` (`active` left out keeps the stored state) and answers
it. What a selling unit contains and its unit never change; another size is another selling unit, and nothing is deleted. An unknown
product, variant, unit or selling unit, another business's, and another product's variant are 404. A unit is a 422 on `unitId` when it is retired, is the base unit, is
one the variant is sold by now, or takes fractions where the base unit does not (half a case of 25 pieces is 12.5 pieces); restoring one
beside an active one of the same unit is a 422 on `active`. A variant has at most 5 selling units, the base and retired ones counted (409).
`ProductView` lists them as `sellingUnits` (`{id, variantId, variantLabel, unitId, unit, fractional, contains, price, active}`), by variant and the
base first. Its `price` is the base's of a product with one variant, and null for a product with several. A price is changed on its
selling unit only: `PUT /products/{id}` with a `price` is a 422 on `price`. Once any variant has a bigger unit, a retired one included, the product's base unit is 409 to change ("Base
unit cannot change while the product has bigger selling units"). The base can be retired too: the product is then sold by its bigger units
only, and with none active it is off the price list. The base of a product made without a price (Products that are not for sale, below) takes its first
price only together with `active: true`.
A line of an order, a quote or a report names `sellingUnitId`; a line without one, a `productId` or not, is a 422 on
`lines[i].sellingUnitId`, and so is one selling unit on two lines. An order
may hold one product by several units, a line each. The price list and the line views carry `sellingUnitId`; an order's and a quote's lines
capture the unit's name, `fractional`, what it contained and the base unit's name, and the database computes `base_quantity`. A minimum, the
production run and the sales by product count base units: 1 Case of 24 and 2 pack are 26 pack. The orders file says in each row what
the unit contained, the quantity in the base unit and the base unit's name. A tier has a price for each selling unit; the tier's list has a
row for each variant, with its label, its base unit's prices and its bigger units in `sellingUnits`.
Deploy note: V19 is expand-first. `product.price`, `product.unit`, the lines' `unit` and `product_tier_price` were written for the
releases before it until PI10 and never read; nothing writes or reads them now, and PI9-F1 drops them. After a rollback to the release before V19 or V18 that release starts; triggers carry its product, price and tier-price
writes to the base selling unit and give its lines one, so nothing has to be repaired after the roll forward. While it runs it lists and
sells only base units, at the base price, also of a product sold by the case only; shows a line of a bigger unit as, say, "2 pc x
2,400.00" (the money is right, the label is not) and counts it as 2 in minimums and in the production run; answers 409 to a change of the base unit of a
product with bigger ones; can report only the last line of an order that holds one product twice; and turns a sent quote's Case line into a
base-unit line at the quoted price, or refuses the quote with a 409 when it holds one product twice. So before such a rollback run these
three (they name no person), and cancel the quotes, confirm by hand what the open orders hold, and deactivate the products
or restore their base unit:

```sql
-- Quotes not yet accepted that hold a bigger unit.
SELECT q.tenant_id, q.number FROM quote q WHERE q.status IN ('draft', 'sent')
  AND EXISTS (SELECT 1 FROM quote_line l WHERE l.quote_id = q.id AND l.contains > 1) ORDER BY 1, 2;
-- Open orders that hold one product twice.
SELECT o.tenant_id, o.number, l.product_id FROM sales_order o JOIN order_line l ON l.order_id = o.id
  WHERE o.status IN ('placed', 'confirmed') GROUP BY 1, 2, 3 HAVING count(*) > 1 ORDER BY 1, 2;
-- Active products whose base unit is retired.
SELECT p.tenant_id, p.id, p.name FROM product p WHERE p.active AND NOT EXISTS (SELECT 1
  FROM product_variant v JOIN selling_unit s ON s.variant_id = v.id AND s.contains = 1 AND s.active
  WHERE v.product_id = p.id) ORDER BY 1, 2;
```

V20 (PI10) dropped the triggers (`product_has_base`, `product_copy_base`, `tier_price_mirror`, `line_fill_item`), the function
`county_base_selling_unit` and, with V18's triggers, their function `county_seed_units`: what this note says about a rollback to the
releases before V19 holds until V20 has run, and none is possible after it. After a rollback, keep `V19__selling_units.sql` unchanged
on `main`.

Variants (PI10, V20): the sizes or kinds one product comes in. Every product has at least one, made with it (by an import too) without a
label; both operations are `OWNER` only, in `OwnerVariantResource`. `POST /products/{id}/variants` takes `{label, price}` and answers 201
with the variant (`VariantView`: `{id, productId, label, active}`), sold by the product's base unit at that price.
`PUT /products/{id}/variants/{variantId}` takes `{label, active}`, both required, and answers it. A label is at most 40 characters and stored
trimmed; one with nothing to see in it, such as a no-break or a zero-width space, is stored as empty. It may be empty only while the variant is the product's only one, retired ones counted: an empty one beside others is a 422 on
`label`, and a second variant is 409 while the first has none ("Give the existing variant a label first"). A label an active variant of the
product has already, in any case, is 409, also when a restore would make two. A product has at most 20 variants, retired ones counted
(409), and there is no delete. An unknown product or variant, another business's, and another product's variant are 404.
A retired variant is neither listed to a reseller nor ordered nor quoted (a 422 on `lines[i].sellingUnitId`), whatever its selling units
say; a product with no active variant that has an active selling unit is off the price list. What is ordered already stays, and it still
counts toward the minimum, which is the product's: all its variants count together, in the base unit. The base unit is the product's too, so
a change of it moves every variant's base selling unit.
`ProductView` lists them as `variants`, retired ones too. A line of an order, a quote or a report captures the label (`variantLabel`, `""` for
none; ADR 0012), so a rename changes no document, and a refusal of a line names it ("Hamonado 500 g is no longer available"). The production
run, the tier's list and the sales by product have a row for each variant under its label now, so a retired variant and an active one with
one label are two rows; the orders file has the label captured. In both files it is the last column, `Variant`.
PI10 removed the forms PI9 kept for one release: `productId` on a line, a `unit` code on a product and an import's row, `price` on a
product's save, the catalog's product `price`, and `PUT`/`DELETE /products/{id}/tier-prices/{tierId}`, which is 404. An open tab of an older dashboard is refused,
never misread, until it is reloaded. Deploy note: V20 is expand-first for the release before it (V19), which starts on this schema and whose writes take
the defaults, and the contract step for the older ones, which can no longer write. So the V19 release must be the one running before
this rolls out, and before a rollback to it the statement in `deploy/README.md` ("Rolling back from the variants release") must run.
While that release runs it shows a product's variants as rows without labels and sells a retired one unless the statement ran, stores
lines with no label (they stay so), and its older forms act on the first variant.
After a rollback, keep `V20__variants.sql` unchanged on `main`.

Stock on hand (PI11, ADR 0023; V21 `product.stock_tracked`, `stock_level`, `stock_movement`): what the business has of a variant at a branch (Branches, below), counted in the
product's base unit whatever unit it is sold by. All nine operations are in `OwnerStockResource`. Tracking is switched on for each product, by the
owner. The figures are `onHand`; `committed`, what the lines of placed and confirmed orders hold, summed from them on every read and never
stored; `expired`, what is in lots whose last day is over (below), worked out the same way; and `available`, the first less the other two. Placing, confirming and cancelling an order change only `committed`; delivering it
takes its goods off `onHand`, in the transaction that delivers it, one movement for each variant whose product is tracked then, or for each part of it once lots are on (below). A delivery is never refused for stock, so on hand
can go below 0: the goods have left, and a count puts the figure right. A delivery report changes no stock.
Placing an order and accepting a quote are refused whole when the lines of a variant of a tracked product together want more than is available of
it (`persistence/StockGate`): a 422 with `errors` keyed `lines[i].quantity`, one entry for every line of a short variant, `i` being the line as submitted or, for a
quote, its place among the quote's lines. The message is one of four: `Tocino 250 g is out of stock`; `Only 1 Case of Tocino 250 g left`, by the line's
own unit, rounded down; `Only 23 Pack of Tocino 250 g left: not enough for one Case`; and, when several lines name the variant, `These lines need 31 Pack of
Tocino 250 g; only 30 left`, both by the base unit. A quote's refusal uses the names and units the quote captured. Nothing is written by a refusal
and no order number is used. Stock is the last gate of a placement, after the lines, the ordering window and the minimum order, so a figure is shown only
for an order that would otherwise be taken; a line that fits, an untracked product and the price list (`GET /order/{token}`) say nothing of stock. A
replayed key, and a quote accepted again, return the order whatever is left. Confirming, cancelling and delivering are never refused for stock.
`POST /products/{id}/stock-tracking/start` takes `{counts: [{variantId, branchId, counted, expectedCommitted}]}`, one for each variant of the product at each open branch, retired ones
too (at most 200), and writes an `opening` movement for each. What open orders hold is part of a count; `expectedCommitted` is what was shown as
promised, and when that is not so any more it is 409 ("Orders changed while you were counting"), because an order delivered meanwhile took goods the
count may still have; and when a branch was added or closed meanwhile it is 409 ("Branches changed while you were counting"). A closed branch starts at 0. `POST /products/{id}/stock-tracking/stop` keeps the levels and their history; deliveries lower nothing from then on, and the next start
counts again. A variant added to a tracked product starts at 0. Once counted, a product keeps its base unit, also after a stop (409).
`POST /stock/{variantId}/adjustments` takes `{branchId, reason, quantity, note, idempotencyKey}`: `received` and `returned` add, `damaged`, `spoiled`, `lost` and
`own_use` remove, and the quantity is always above 0. Removing more than is on hand is a 422 on `quantity` ("Only 3 on hand: count the stock instead", or "Nothing on hand: ..." at 0 or below).
`POST /stock/{variantId}/counts` takes `{branchId, counted, expectedOnHand, note, idempotencyKey}` and makes on hand the counted total; when on hand is not
`expectedOnHand` any more it is 409 ("Stock on hand is now 7"). A count of what is there already is a movement of 0. Both answer 201 with the
level and the movement, and 200 with the first answer's movement when the key is sent again with the same branch, reason, figure and note, also after tracking stopped;
the key with anything else is 409, for another branch too. A quantity is at most 9,999,999.999, with up to three decimals, and whole unless the base unit takes fractions.
`PUT /stock/{variantId}/reorder-point` takes `{branchId, reorderPoint}`, null for none, and a body that leaves the point out clears it too: a variant on sale is `low` while what is available is at or under it.
`GET /stock?limit=&after=&low=true&branchId=` pages through the variants of tracked products, a row for each open branch or for the one named, `GET /products/{id}/stock` has the variants of one, tracked or not,
`GET /stock/{variantId}/movements` pages through what changed one, newest first, with who did it, and `GET /stock/{variantId}/open-orders` has the number of orders
that hold it and the first 50 by delivery date. On an untracked product, an adjustment, a count, a reorder point and a stop are 409; an unknown id and
another business's are 404. Movements are append-only: triggers refuse `UPDATE`, `DELETE` and `TRUNCATE`, and `StockLevels` is the only writer of one
and of `on_hand`, also for a transfer (Branches, below). Every variant has a level at every branch, which a trigger writes with it: the application never inserts one, and the release before
V21 does not know the table. No log and no answer repeats a note that was refused.
Deploy note: V21 is expand-first. The release before it starts on this schema and ignores the new tables: its deliveries lower nothing, it refuses no order for stock and it lets a counted product change its unit. So count every
tracked variant after a roll forward; what else to do and to avoid is in `deploy/README.md`, "Rolling back from the stock release". After a rollback, keep
`V21__stock_on_hand.sql` unchanged on `main`.

Lots and expiry (PI12, ADR 0025; V22 `product.lots_tracked`, `stock_lot`, `stock_movement.lot_id`): a lot is goods of a variant at one branch with one
code and one expiry date, and either may be missing. Lots are switched on for each product by the owner, on top of its stock being tracked
(`POST /products/{id}/lot-tracking/start`, 409 "Track stock first"); turning them on moves nothing. The operations are in `OwnerLotResource`, and the expiring list, a lot's
movements and an order's lots in `OwnerLotTraceResource`; the switches and the correction are owner only and in the audit log, the rest is for every member. What a variant has in no lot (`withoutLot` on a stock row) is its on
hand less its lots: worked out, never stored, and below 0 once more left than the lots held. A lot itself never goes below 0. `LotRules` has
every rule and needs no database: an expiry date is the last good day in Manila, so a lot is `expired` from the day after it, and `daysLeft`
counts from today. While lots are on:
- goods come in into a lot: `POST /stock/{variantId}/lots` takes `{branchId, reason, quantity, code, expiresOn, note, idempotencyKey}` with `received` or
  `returned`, and makes the lot when the variant has none of that code (whatever its case) and date. It needs one of the two (422 on `code`), a
  code of at most 40 characters, trimmed of every space nobody sees, a no-break or a zero-width one too, and a date written `yyyy-MM-dd`, from 2000 to ten years ahead (422 on `expiresOn`, "Check the year"); one already past is taken. A
  `received` or `returned` adjustment of the variant is 409 ("This product is tracked by lot: receive into a lot");
- `POST /lots/{lotId}/removals` writes off from one lot, an expired one too, and `POST /lots/{lotId}/counts` counts one, with `expectedOnHand` as the
  lot's (409 "This lot now holds 7"). More than the lot holds is a 422 on `quantity`. A removal by the variant takes only what is in no lot ("Only 2
  without a lot: write off from its lot, or count"), and a count of the variant is still of the total: the difference falls on what is in no lot;
- a delivery takes the lots that expire first, the undated ones after them, never an expired one, and what they do not cover falls on what is in no
  lot. It writes one `delivered` movement for each part and is never refused;
- `POST /stock/{variantId}/sorts` takes `{branchId, quantity, code, expiresOn, note, idempotencyKey}` and puts goods already on hand and in no lot into one, with the
  rules of a receipt; more than is in none is a 422 on `quantity` ("Only 4 without a lot"). It writes two `lotted` movements, out of no lot and into
  the lot, and what is on hand stays;
- expired goods are on hand and not `available`, so no order and no quote is taken that only they could fill, a variant can be `low` for them, and the
  refusal says what is left without saying why. Nothing is written when a lot expires, and it stays on the books until a member writes it off;
- a variant has at most 50 lots with stock at a branch, which bounds a delivery: filling a 51st is 409, by a receipt, a sort, a count or a transfer.
The five keyed answers and the key itself work as an adjustment's do; each holds the lot as it is now beside the level and the movement.
A receipt or a sort sent again after its lot was corrected is a 409 ("Idempotency key already used") and not a replay, and nothing is written: its key is compared with
the code and date the lot has now.
`GET /stock/{variantId}/lots` has the lots with stock, soonest to expire first, and a movement of the history names its lot (`lotId`, `lotCode`,
`lotExpiresOn`) and, of a delivery, the reseller (`resellerName`). Turning lots off empties each lot with stock into the goods in no lot, by two `lotted`
movements, so what was expired is available again; the lots stay in the history. Stock tracking stops only once lots are off (409 "Stop lot tracking first").
`PUT /lots/{lotId}` takes `{code, expiresOn}` and corrects what was typed wrong, for any lot of the business, one that is empty or whose product is no
longer tracked too. It moves no stock; the code and date of another lot of the variant is 409 ("Another lot has this code and date").
`GET /lots/expiring?days=` (7, 30, 60 or 90; 30 when absent, anything else 422) has the lots with stock that are expired or will be by then, the first 100 with the
`count` of all, and the first 50 variants tracked by lot with goods in no lot (`withoutLot`, `withoutLotCount`). `GET /lots/{lotId}` has one lot, an empty
one too, and `GET /lots/{lotId}/movements` pages through what changed it, each delivery with its order and reseller: a recall starts there.
`GET /orders/{id}/lots` has what a delivered order was taken from, in parts, with `lotId` null for goods in no lot. It is an operation of its own so that the
reseller's view of an order cannot gain a lot: nothing tells a reseller of lots or expiry (`LotResellerApiTest`).
Deploy note: V22 is expand-only. The release before it starts on this schema and ignores lots, so what it moves falls on what is in no lot and
every sum stays true; it also lets stock tracking stop while lots are on. After a roll forward count each lot and then the variant: a count of a
lot moves the lot and the level by as much, so it never changes what is in no lot, and only a count of the variant clears a shortage there. See
`deploy/README.md`, "Rolling back from the lots release". That release leaves out of a history any movement whose reason it does not know, which
the one after it, the first to write `lotted`, relies on: rolled back to, it hides those lines, offers what is expired and keeps every sum. See "Rolling back from the expiry release" there. Keep `V22__lots_and_expiry.sql` unchanged on `main`.

Products that are not for sale, and recipes (PI13; V23 `selling_unit_price_check`, `recipe`, `recipe_line`): what the business makes, what goes into it,
and what a day of orders takes. Nothing here moves stock.
`POST /products/not-for-sale` takes `{name, unitId}`, is `OWNER` only and answers 201 with the product: an ingredient, such as pork bought by the kilo. Its one variant
has a base selling unit that never had a price, stored and answered as `price` 0 with `active` false; a check in the database keeps the two together. A `price` or a
`minOrderQuantity` is a 422 on that field. Not for sale is a product with no active selling unit on an active variant; no column says so, and it
is not read from a price: a product whose base has none but whose Sack is sold is for sale. Such a product is tracked, counted and kept in lots
as any other.
A unit that never had a price takes one only when it is put on sale: `PUT /products/{id}/selling-units/{sellingUnitId}` with a price and no `active: true` is a 422 on
`active` ("Put it on sale to give it a price"), so an older dashboard's save of a price publishes nothing. From then on it is a unit like any other. A
tier has no price for it (409, "Give this unit a price first"). An order or a quote line that names it is 404, as an id that does not exist, and before the check that a unit is on one line only, so
an order link learns neither its name nor that it is there. A unit that was sold and is retired is still a 422 with its name.
A recipe is of one variant, one each: what a batch makes (`yield`) in its product's base unit, and 1 to 30 lines, each an ingredient and how much of it a batch takes in
that ingredient's base unit. An ingredient is any other variant of the business in use, tracked or not, sold or not, and may have a recipe of its
own, which nothing expands. The three operations are in `OwnerRecipeResource`, on `/products/{id}/variants/{variantId}/recipe`: `GET` for every member, with `yield` null and no line
when there is none; `PUT` `{yield, lines: [{ingredientVariantId, quantity}]}` for the owner, which replaces the whole recipe; and `DELETE` for the owner, 204 also when
there was none. A quantity is above 0, at most 9,999,999.999 with up to three decimals, and whole unless the unit takes fractions. An ingredient named twice is a 422 on `lines`, the made variant itself or
one no longer in use a 422 on `lines[i].ingredientVariantId`, and another business's 404. An ingredient retired later stays in the recipe, with `active`
false. While a recipe makes or uses any variant of a product, its base unit is 409 to change.
`GET /production-run` says for each row whether its variant has a `recipe`, and `onHand` and `expired` when its stock is tracked, null when not. `ingredients` has what all rows with a
recipe take together, one for each ingredient: `needed`, `onHand`, `expired` and `shortBy`, which is `needed` less what is on hand and not expired, never below 0. What several rows take is
added as exact fractions and rounded once (`RecipeRules`): half up to three decimals, or up to the next whole number where the unit is whole. Only confirmed orders count, and finished goods on hand
are not taken off. A row whose lines took fractions where the unit now does not, or the other way round, counts for no recipe and shows no stock.
What was already made for the day is taken off its rows, below.
Deploy note: V23 is expand-only. The release before it starts on this schema, ignores recipes and shows a unit without a price as ₱0.00 and retired. What it can still do to one, and what to clear before
rolling forward, is in `deploy/README.md`, "Rolling back from the recipes release". Keep `V23__recipes.sql` unchanged on `main`.

Production runs (PI13 PR B; V24 `production_run`, `production_run_line`, `stock_movement.production_run_id`): what was made and what went in, append-only. Its three
operations are in `OwnerProductionResource`, with the day's `GET /production-run`, for every member of the business and not in the audit log, as a movement by hand is not: the run
and its movements name who recorded it.
`POST /production-runs` takes `{variantId, produced, forDate, lotCode, expiresOn, lines: [{ingredientVariantId, used}], idempotencyKey}`. `produced` is above 0 in the base unit of what is made, and
on hand may not pass 9,999,999.999 by it (422 on `produced`). `lines` has at most 30 ingredients, each once and never what is made, with `used` from 0 in the base unit of each; one the recipe
lacks is taken too, and one of the recipe that is not sent is kept with `used` 0. A variant with no recipe can be made. It answers 201 with the run: the names, the unit and the `yield` of that day, who and when, and each
ingredient with `planned`, what the recipe asked for, beside `used`. No later change of a product, a recipe or a lot changes it. The key sent again with the same run is 200 with it, whatever became of the stock; a line at 0
and no line are the same; with anything else it is 409 ("Idempotency key already used"), and the key is read before every other refusal,
once the body is valid by itself (422) and each variant it names is one of the business (404).
Where its stock is tracked, what was made is added by a `produced` movement and what went in is taken by `used` ones, whose `productionRunId` leads to the run. Nothing else writes these two reasons: an adjustment
cannot. Being short of an ingredient refuses nothing: on hand goes below 0, as at a delivery. With lots, what was made enters the lot of `lotCode` and `expiresOn`, one of which has to be given
(422 on `lotCode`), under the rules and the cap of 50 lots of a receipt (409); a product without lots refuses either. What went in is taken from the lots that expire first and never from an expired one, the rest
from no lot.
`forDate` is the delivery date it was made for, or absent. `GET /production-run` has for each row `made`, the sum of the runs for that date and variant, and `left`, never below 0; both are null for a row without a variant or whose unit now
is not that of its lines. `ingredients` is what is left takes: an ingredient that nothing left needs is not listed. A recipe says of its product `tracked` and `lotsTracked`, and of each ingredient `tracked`, `onHand` and `expired`.
`GET /production-runs?limit=&after=` has the runs newest first, without their lines, and `GET /production-runs/{id}` one of them; another business's is 404. No run is changed or removed. A count mends the stock after a mistake, and nothing mends the day: a run typed as 96
when 60 were made for a date leaves `made` 96 and `left` 0 there, whatever is counted. One typed too low is made good by a second run of the rest.
Deploy note: V24 is expand-only, and the recipes release starts on it, see `deploy/README.md`, "Rolling back from the production runs release". Keep `V24__production_runs.sql` unchanged on `main`.

Purchasing (PI14 PR A; V25 `supplier`, `purchase_order`, `purchase_order_line`, `business.next_purchase_number`): who the business buys from and what it orders of them. The eleven operations are
`OWNER` only, in `OwnerSupplierResource` and `OwnerPurchaseOrderResource`; staff are 403. None of the eleven moves stock, and county sends nothing to a supplier: the dashboard prints a purchase order or copies it as text.
A supplier is `{name, contactName, mobile, email, address, note}`, of which only the name is needed: a name of at most 80 characters, which no other active supplier has in any case (409 "An active supplier already has this name"), a Philippine
mobile number, a plain email address, and an address and a note of at most 200. What is left out or null is none; an empty `mobile` or `email` is a 422. A business has at most 200, retired ones counted (409). `GET /suppliers` answers all of them
by name, retired ones too; `PUT /suppliers/{id}` takes the whole of one and `active`, which keeps the stored state when it is left out. A retired one takes no new purchase order and keeps those it has. No refusal repeats what was typed, and neither a mobile nor an email is logged.
`POST /purchase-orders` takes `{supplierId, expectedOn, note, lines: [{variantId, unitId, contains, quantity, cost}], idempotencyKey}` and answers 201 with a draft, which has the business's next number from 1. `lines` has 1 to 50 items, each variant once, of a product
for sale or not. A line is bought in an active unit of the business, or in the product's own even when that is retired, and says how much of the product's own unit one contains, 1 to 1000 and 1 for the own unit; a unit that takes fractions cannot contain a product
counted whole. `quantity` is 0.001 to 9999, whole where the unit is, and `cost` is 0 or more, for one of that unit, with up to 2 decimals. A line's total is rounded half up and the order's is their sum, at most 9,999,999,999.99. `expectedOn` is none, or from a year back to two years ahead.
The names, units and figures of the lines are kept as they were when the draft was last saved. The key sent again is **200, not 201**, with the purchase order as it is now, whatever the body says: the client compares them, since later figures under a used key are not saved.
`PUT /purchase-orders/{id}` replaces the whole of a draft and raises its `revision`; the last save wins. `POST .../order` takes `{revision}`, the one the owner was shown, and is 409 when the draft was saved since or its supplier is retired. From then on nothing of it changes. `POST .../close` ends an
ordered one, also when only part of it came, `POST .../cancel` a draft or an ordered one of which nothing came (409 "Goods were received: close it instead"), and its number is not used again; every other move is 409 "This purchase order is now ..." and changes nothing.
`GET /purchase-orders?limit=&after=&status=` has them newest first, without lines. `GET /suppliers/{id}/last-lines` has, for each variant, its unit, content and cost on the newest purchase order of that supplier that is ordered or closed, at most 200, to fill in the next one.
Deploy note: V25 is expand-only, and the production runs release starts on it, see `deploy/README.md`, "Rolling back from the purchase orders release". Keep `V25__purchasing.sql` unchanged on `main`.

Receiving (PI14 PR B; V26 `purchase_receipt`, `purchase_receipt_line`, `stock_movement.purchase_receipt_id`): what came of what was ordered, in parts and by lot, append-only. Its three operations are in
`OwnerReceivingResource`, for every member of the business and not in the audit log: a receipt names who wrote it down. None of them answers a cost, a total, the note of a purchase order or how to reach a supplier, whose name is all they say.
`GET /receiving?limit=&after=` has what is ordered and not closed, by the day it is expected and those with none last, each with its `progress`: `none`, `partly` or `fully`. `GET /receiving/{id}` has one that is ordered or closed, with
`ordered`, `received` and `outstanding` of each line in the product's own unit, whether the product is `tracked` and `lotsTracked`, and its receipts, the first one first. A draft, a cancelled one and another business's are 404. `outstanding` is never below 0.
`POST /receiving/{id}/receipts` takes `{reference, lines: [{lineId, baseQuantity, expectedReceived, lotCode, expiresOn}], idempotencyKey}` and answers 201 with the purchase order as `GET /receiving/{id}` has it. `reference` is the number of the supplier's delivery
receipt, at most 40 characters. `lines` has 1 to 100: a line of the purchase order comes once for each lot, and twice with one lot is a 422 on `lines[i].lineId`; a line of another purchase order is 404. `baseQuantity` is above 0, under the rules of an adjustment, and may be more than was
ordered: it is received as it came. `expectedReceived` is what was shown as received of the line, and when that is not so any more it is 409 ("Goods were received meanwhile"), so what two people unpack together is not counted twice.
Of a product whose stock is tracked, what came is added by a `received` movement for each lot, and of any other it is only written down. With lots, a line needs `lotCode` or `expiresOn` (422 on `lines[i].lotCode`), under the rules and the cap of 50 lots of a receipt by hand (409); a product without
lots refuses either. A refusal of one line refuses all of the receipt, and nothing is written. The receipt after which nothing is outstanding closes the purchase order, and one that is not `ordered` is 409. The key sent again with the same receipt is 200 with the purchase order as it is now, whatever became of it;
with anything else it is 409 ("Idempotency key already used"), and the key is read before every other refusal but a 422 of the body by itself and the 404 of the purchase order. No receipt is changed or removed: a count mends the stock after a mistake.
The owner's `GET /purchase-orders/{id}` says the same with `progress`, `receipts` and each line's `received` and `outstanding`, and who closed it (`closedByName`, `closedByRole`): the owner, or whoever received the last of it.
A movement of a receipt has `purchaseOrderId`, `purchaseOrderNumber` and `supplierName`, in the history of the variant and of the lot, so a recall goes back to the supplier. `onOrder` of a stock row is what is outstanding of the variant on ordered purchase orders of the row's branch, worked out and never stored. It is not `available`, and no order
is taken for it. What is received by hand on Stock lowers nothing of a purchase order.
Deploy note: V26 is expand-only, and the purchase orders release starts on it, see `deploy/README.md`, "Rolling back from the receiving release". Keep `V26__purchase_receipts.sql` unchanged on `main`.

Branches (PI15, ADR 0024; V27 `branch`, and `branch_id` on `reseller`, `sales_order`, `purchase_order`, `stock_level`, `stock_movement`, `production_run`, `cutoff_override` and `delivery_blackout`; V28 `audit_entry.branch_id`):
a place the business delivers from, with a cut-off, delivery days, a calendar and stock of its own. Every business starts with one, named `Main`, which a trigger writes with it. The first branch of a business is the one with the lowest id, for good.
A reseller is at one branch, an order is at its reseller's when it is placed and stays there, a run and a purchase order are at one, and a receipt follows its purchase order. Products, prices, tiers, minimums, recipes, suppliers and ordering hours are the business's.
The five operations on a branch are in `OwnerBranchResource`; what they do is in `Branches`, `BranchLists`, `BranchEdits`, `BranchClosing` and `ResellerBranches`, and the rules in `BranchRules`:
- `GET /branches`, for every member: `[{id, name, cutoff, deliveryDays, active, first}]`, closed ones too, the first branch first;
- `POST /branches` (`{name}`, 201): starts with the first branch's cut-off, days, weekday cut-offs and days without delivery, and with a level of 0 for every variant. A name has at most 40 characters and is one open branch's only, whatever its case (409).
  At most 10 branches are open and 20 are there in all (409);
- `PUT /branches/{id}` (`{name, cutoff, deliveryDays}`): applies to what is ordered from then on. Of the first branch it also writes `business.cutoff` and `business.delivery_days`;
- `POST /branches/{id}/close`: for good, and 409 with the reason for the first branch, and while a reseller, an open order, an open purchase order or any stock is at it, in a level or in a lot of it. The history stays and can be read;
- `PUT /resellers/{id}/branch` (`{branchId}`): what the reseller orders from then on is at that branch; what was placed stays where it is, and so does what it holds. A quote accepted after the move is an order of the new branch, dated and checked for stock there.
A closed branch takes nothing more: whatever would move stock at it or change it is 409 ("This branch is closed"), but the correction of a lot, and whatever would be put at it is 422 on `branchId`, in the same words. An unknown branch and another business's are one 404, everywhere a branch is named.
Cut-off and delivery days are read from the branch, with its weekday cut-offs and its days without delivery: an order, a quote's estimate and a price list go by the reseller's branch. `GET` and `PUT /settings`, `GET /settings/preview` and the operations of
`/settings/delivery-calendar` are of the branch that `?branchId=` names, and of the first without it; `/me` has the first's.
Every figure of stock is of a variant at a branch, so of one level: what open orders hold, what is expired, what is in lots, what is on order, the reorder point and the cap of 50 lots. `branchId` is on a row of stock, a movement, an open order, a lot, a run, a purchase order and a reseller.
No query of `persistence` reads a level or a calendar without its branch or the level's own id (`BranchStructureTest`, which fails for a class that reads one and is not in its table).
**A write of stock names its `branchId`**: each count of a start, an adjustment, a count, a reorder point, a receipt into a lot and a sort; without it the write is a 422 on `branchId` (`counts[i].branchId` in a start). An operation on a lot by its id is at the lot's branch.
**What makes something new may leave it out while the business has one branch in all**: a reseller, an import, a run and a purchase order. With two or more, closed ones counted, it is a 422 on `branchId` ("Choose a branch") (PI15-F1 makes it required).
`?branchId=` narrows a list to one branch, a closed one too: the stock, a product's variants, a variant's movements, lots and open orders, what expires, what is to come, the runs, a day, a recipe, the orders, their counts and the four files. Without it the runs, a day, the orders, their counts and the files are of every branch, and the other lists of every open one.
An order the owner or staff read says where it is (`branchId` of `OwnerOrderView`). The orders file ends in a `Branch` column once the business has two branches in all, a closed one counted, whichever is asked for; the other files have none, and no file's name says a branch.
A day and a recipe that name none give no figure of stock while two or more are open: `onHand`, `expired` and
`shortBy` of an ingredient are null, with `tracked` as it is. What is left to make of a day is each branch's own, added up.
**Transfers** (V29 `stock_transfer`, `stock_movement.transfer_id`): goods go from one branch to another in one step, for every member. Both operations are in `OwnerTransferResource`; what they do is in `Transfers`, `TransferGoods`, `TransferLists` and `TransferReplays`, and the rules in `TransferRules`:
- `POST /stock/transfers` takes `{fromBranchId, toBranchId, note, lines: [{variantId, quantity}], lotLines: [{lotId, quantity}], idempotencyKey}`: `lines` is what goes that is in no lot, `lotLines` what goes of a lot, together 1 to 50, each variant and each lot once (`lotLines` may be left out).
  It answers 201 with the transfer, and 200 with the same one when the key is sent again with the same branches, note and lines in any order, whatever became of the stock since; the key with anything else is 409. All of the lines go or none;
- a quantity follows the rule of an adjustment, and more than is there is a 422 on its line: "Only 12 on hand: count the stock instead", "Only 12 without a lot: move its lots, or count" of a variant tracked by lot, "Only 3 in this lot: count it instead". What open orders hold may go too: they are promised, not set apart, and the branch is then short;
- a lot arrives as a lot of the same code and date, made when that branch has none, and an expired one may go. A 51st lot with stock there is 409. A lot of another branch than the one the goods leave is a 422 on `lotLines[i].lotId`, one branch twice a 422 on `toBranchId`, a closed one, an untracked product and a product without lots 409, and an unknown branch, variant or lot 404;
- `GET /stock/transfers?limit=&after=` lists them newest first, `{items, nextCursor}`, each with who moved it, its note and its lines, under the names of now.
A transfer is its movements: one `transfer_out` and one `transfer_in` for each line, with `transferId` and `otherBranchId` in the history of the variant and of the lot, and no entry in the audit log. It has no price and no state: nothing is ever on the way.
`GET /lots/{lotId}` has `alsoAt`, `[{branchId, lotId, onHand}]`: the lots of the same variant, code and date at the other branches, emptied ones and closed branches too, so that a recall goes on there.
A key of a write of stock is of one level: sent again for another branch it is 409 ("Idempotency key already used"). A purchase order's create keeps its replay, 200 with what is stored, so the client compares the branch.
An entry of the audit log names its branch (`branchId`, `BranchAuditApiTest`) when it is about a branch, a reseller moved to one (the new one), a reorder point, a corrected lot, the creation of a purchase order, or a branch's weekday cut-offs or days without delivery, the first branch's too.
`settings_changed` names it only when it is not the first. Every other entry names none, the later ones of a purchase order included. Nothing a reseller's link answers names a branch (`ResellerLinkApiTest.nothingALinkAnswersNamesABranch`, which pins the fields of what a link answers, and `BranchOrderingApiTest`).
Deploy note: V27 is expand-only, and the receiving release starts on it. **V28 is not**: it drops the triggers that gave what an older release writes a branch, and the keys that allowed a variant one level, so only a release from V27 on works on it. The two never go out in one deploy, see `deploy/README.md`,
"The branches release goes out as two releases". `business.cutoff` and `business.delivery_days` are written and no longer read (PI15-F1 drops them). V29 is expand-only, and the release of V28 starts on it: it leaves the movements of a transfer out of a history, and every figure stays right. Keep `V27__branches.sql`, `V28__branch_keys.sql` and `V29__stock_transfers.sql` unchanged on `main`.
Tests that write rows by SQL take a business's branch from `TestSql.firstBranch`.

Minimum order (PI2 PR A, PD9, V10): a product's `minOrderQuantity` is 0 to 9999 with up to three decimals, and 0, the default,
means none. It is on `POST`/`PUT /products` and `ProductView`; a fraction where the product's unit takes none is a 422 on
`minOrderQuantity`, also when a save changes only the unit of a product whose stored minimum the new unit does not allow. A
create or update that leaves it out, or sends `null`, keeps the stored minimum (0 on create), so an older dashboard's save
never clears one; `0` clears it. A reseller meets a product's minimum with all their non-cancelled orders for the order's
delivery date: placing an order is refused when, for a product on it, what the reseller already has of that product for
that date plus the order's lines of it, all counted in the base unit, is below the minimum, compared exactly with no
rounding. The minimum applies only to the products on
the order being placed, so the first order of a product for a date must reach it and later ones for that date can be any
size. The refusal is `422` with `errors` keyed `lines[i].quantity`, `i` being the line as submitted, one entry for every short
line, such as `Tocino has a minimum of 5 kg per delivery date; this order brings you to 3 kg for 2026-12-05`; it shows only
the caller's own total. Nothing is written by a refusal and no order number is used. The tally counts a reseller's own orders
only, in the token's business, and an order placed after the cut-off is tallied against the later delivery date. Cancel is
never refused by a minimum: an order that a cancel leaves under a minimum stays as placed (ADR 0012) for the owner to confirm
or cancel, the cancelled order leaves the tally, and the next order for that date has to bring the total back up. Changing a
minimum affects new orders only. Accepting a quote is not held to a minimum, as for a deactivated product or a changed price, and the order
it places counts in the tally; creating a quote is not gated either. A replayed key returns the original order whatever
the minimum is now. `GET /order/{token}` gives each product's `minOrderQuantity` and the reseller's `orderedQuantity`
for the delivery date shown, without cancelled orders. V10 is expand-first (a column with a default and an index): the previous
release ignores the minimum and its inserts still work, so a rollback does not break, it only stops enforcing minimums.

Order window (PI2 PR B, V11): the owner sets ordering hours and closed weekdays with `PUT /settings/order-window`, a body of
`start` and `end` (`HH:mm`, hours and minutes only, both or neither, `null` for none) and `restrictedDays` (weekdays 1 Monday to 7 Sunday on which orders
are not taken, `[]` for none). It replaces all three and answers the business, whose `BusinessView` (so `GET /me`,
`POST /tenants` and `GET`/`PUT /settings` too) gains `orderWindowStart`, `orderWindowEnd` and `restrictedDays`; the defaults mean
always open. The rules, in Asia/Manila: the end must be after the start (hours do not cross midnight, so `22:00` to `04:00` is a
422 on `end`); one time without the other is a 422 on the missing field; a time that is not one is a 422 on that field; a day
outside 1 to 7, a missing or null `restrictedDays`, or all seven days is a 422 on `restrictedDays` (at least one day stays
open); the checks on the table back them up. `PUT /settings` and `POST /tenants` take no window from their bodies (window fields in them are ignored): a create
starts always open, and a `PUT /settings` keeps the stored window, so an older dashboard's save never clears it. Ordering is open when today (Manila) is not a
closed day and, with hours, from the start up to but not including the end, as the cut-off is. Placing an order outside it is a
`422` with the detail `Ordering is closed` and an empty `errors` map; the gate runs in `Orders.place` after the lines are priced
(a line error is reported before a closed window) and before the minimums and then the stock on hand, on the one clock read taken after the last row lock,
so a placement that waited for the business lock is judged at the time it got it. Nothing is written by a refusal and no order
number is used; the client sends no time, flag or date that the gate reads. A replayed key returns the original order whatever
the window is now, accepting a quote is not held to the window (the quote is the owner's own offer, and its order counts in the minimum's
tally; the stock on hand does hold it), and cancel is never refused. Closed days are about placing orders only: delivery days and the cut-off are unchanged.
`GET /order/{token}` gives `orderingOpen`, `opensAt` (the next instant ordering is open, UTC, null while open) and `closesAt`
(today's end, null while closed or with no hours), from the same `OrderWindows.state` the gate uses. Changing the window affects new
orders only. V11 is expand-first (nullable and defaulted columns): the previous release ignores the window and its inserts still
work, so a rollback does not break, it only stops enforcing hours.

Delivery calendar (PI7, V16 `delivery_blackout`, `cutoff_override` and `reseller.delivery_days`; since PI15 a branch's: the first one's, or that of `?branchId=`, Branches above): the owner closes dates, gives
a weekday its own cut-off and limits a reseller to some of the business's delivery days. All five operations are `OWNER` only,
reading included. `GET /settings/delivery-calendar` answers `{cutoffs: [{day, cutoff}], blackouts: [{date, label, openOrders}]}`:
the weekdays with their own cut-off by weekday, and the days without delivery from today (Manila) on by date, each with the
count of the business's placed and confirmed orders due on it. `PUT /settings/delivery-calendar/cutoffs` replaces them all
(`{cutoffs: [{day: 1 to 7, cutoff: "HH:mm"}]}`, at most seven, `[]` clears; a weekday given twice is a 422 on `cutoffs`, a bad
time on `cutoffs[i].cutoff`). `PUT /settings/delivery-calendar/blackouts/{date}` closes a date or renames it (an optional
`{label}`, at most 80, trimmed, shown only to the owner; send `Content-Type: application/json` even with no body, else 415);
the date is today to two years ahead, else a 422 on `date`, as is a date that is not one. `DELETE` of the same path opens
it again (204; a date that is not listed, so one not closed or one before today, is 404).
`PUT /resellers/{id}/delivery-days` (`{deliveryDays: [2, 5]}`, `[]` clears) answers the reseller; a day the business does not
deliver on is a 422 on `deliveryDays` (`Choose from the days you deliver`), and another business's reseller is 404.
`ResellerView` gains `deliveryDays`, ascending, which staff see on the list; `POST /resellers` and `PUT /resellers/{id}` take
none from their bodies, and `PUT /settings` keeps the calendar. The rule (`domain/DeliveryCalendar`, read by
`persistence/DeliverySchedule` for placing, creating and accepting a quote, the reseller's price list and the preview): the cut-off
of an order is that weekday's own, else the business's; the earliest date is tomorrow before the cut-off and the day after at
or after it; the date is the first from there that is one of the reseller's days that the business delivers on (the business's
days when the reseller has none, or none in common) and is not a day without delivery. A day without delivery stops delivery,
not ordering. An order already dated on a day closed later keeps its date, and closing is never refused; the count on the
calendar is there to deliver or cancel them. A posted `deliveryDate` is ignored, as before: the server dates every order. The minimum order is tallied against
the date the order gets; a quote's `deliveryDate` is the estimate when it was created and never changes, the order made by
accepting it is dated when it is accepted, and a replayed placement returns the original order with its date. Each
save is recorded in the audit log; a day's note never is, so renaming a day records nothing. Deploy note: V16 is expand-first.
Rolled back, the previous release (built from H3 on) starts on this schema and ignores the two tables and the column: orders are
dated by weekdays and the one cut-off again, so one can land on a closed day or off a reseller's days, and its Audit log does not
list this release's four actions (the entries stay and show again after the roll forward). After a rollback, check Orders for
the days you closed and for resellers with their own days, and keep `V16__delivery_calendar.sql` unchanged on `main`. A release
built before H3 does not start on this schema.

Reports (PI8 PR A; no migration): four CSV files and a reseller's statement of account for a period of delivery dates, all
`OWNER` only, in `OwnerReportResource`. Each takes `?from=&to=`, both required `YYYY-MM-DD` dates and both included; a missing or
malformed one is a 422 on its name ("Enter a date such as 2026-11-05"), a `to` before `from` or a period of more than 366 days a
422 on `to` (`domain/Period`, read by `api/Periods`). `GET /exports/orders` is one row per order line of every order due for delivery in
the period, whatever its status (order, placed at in Manila, delivery date, status, paid, reseller, mobile, product, unit,
quantity, unit price, line total, note, contains, base quantity, base unit, variant, and its branch once there are two), by delivery date, order number and line. `GET /exports/sales-by-reseller`,
`/sales-by-product` and `/sales-by-date` count delivered orders only: by reseller (orders, sales, paid, unpaid; by name, case
ignored, then id), by product (a row for each variant: the product's current name and base unit, quantity in that unit, sales and the variant's current label; by product id, then variant id) and by delivery date. A file is
`text/csv; charset=utf-8`, `Content-Disposition: attachment; filename="county-<name>-<from>-to-<to>.csv"` and `nosniff`, written by
`domain/Csv`: a UTF-8 byte order mark (so Excel reads accents and `₱`), CRLF after every record, a header row, text cells quoted with
quotes doubled, money with two decimals and a quantity as the API sends it, both bare. A text cell whose first character after any
spaces, tabs or line breaks is `=`, `+`, `-` or `@` (or their full-width forms) starts with a `'`, so a spreadsheet shows a name
such as `=HYPERLINK(...)` as text instead of running it; the cell reads back with the `'`. A mobile number is written as the
dashboard shows it, `0917 123 4567` (`PhilippineMobile.display`). A file holds at most 20 000 rows, read with one more: past that
it is a 422 on `to` ("Too many rows for one file: use a shorter period"), never a file cut short. `GET /resellers/{id}/statement`
answers `StatementView` (JSON): the reseller's name and mobile, the period, `generatedAt` (the injected clock, read after the
rows), the delivered orders of the period by delivery date then number with their totals, `amountPaid`, `amountDue` and `paid`, and `delivered`, `paid`
and `unpaid`, which add those up; `payments`, what was paid on a day of the period (`{paidOn, method, reference, amount}`, by day, no voided payment); and `owed` and
`credit` as of now, whatever the period. Another business's reseller and an unknown id are the same 404, and more than 1 000 orders or 500 payments is a 422 on `to`. In the files `Paid` and `Unpaid` add up part
payments, and a line of the orders file says `yes` only for an order that owes nothing; no file holds a reference, a note or a reason of a payment. A
report records nothing, has no number and never says invoice, receipt, official, TIN or VAT (`ReportWordingTest`); the web's
Statement page adds the line ADR 0021 PD2 asks for. A refusal the reports make (a 422, the 403 to staff, a 404, or a 406 for a
type the operation does not answer) is Problem Details as JSON whatever the `Accept`. A 401 to a caller with no token, or with one
that does not verify, is not: it comes from the authentication layer before the reports' code runs, and is an empty answer with
`WWW-Authenticate: Bearer` and no `Content-Type`, on a file as on any other operation. Addresses hold dates and a reseller id
only, so no name or number reaches an access log.

Payments (PI16 PR A and PR C, ADR 0026; V30 `payment`, `payment_allocation` and `payment_void`, V31 `payment_allocation.credit_key`): what a
reseller paid, what of it is for which order, and the void of a payment recorded by mistake, in `OwnerPaymentResource`. The three tables are
append-only: triggers refuse `UPDATE`, `DELETE` and `TRUNCATE`, and `PaymentStructureTest` pins their writers: `Payments`, and `PaymentCredit` for
the lines that use credit. Nothing that can be added up is stored:
`Receivables` works out every figure when it is read. Nothing asks what is owed before an order is placed, confirmed, delivered or cancelled.

- `POST /resellers/{id}/payments`, for the owner and staff: `{amount, method, reference, note, paidOn, idempotencyKey, allocations: [{orderId, amount}]}`.
  `amount` is above 0 and at most the money ceiling, with at most two decimals; `method` is exactly `cash`, `gcash`, `maya`, `bank_transfer`,
  `cheque` or `other`; `reference` takes 60 characters and `note` 200, and both may be empty; `paidOn` is a day in Manila from 365 days back to today.
  `allocations` is required and may be empty, takes 50 orders at most, each once, and comes to no more than the payment. What it leaves over is the
  reseller's credit. An order may be placed, confirmed or delivered. A line for an order of another reseller is a 422 on that line and for an order
  of another business a 404; one for a cancelled order, for an order marked paid or for more than is owed is a 409 that names the order ("Order 12 has
  300.00 left to pay"). It answers 201 with the payment (`PaymentView`). The key is used once in the business: the same request again is 200 with the payment
  as it is now, and the key with another reseller, amount, method, reference, day or split is 409 "Idempotency key already used". The note is not
  compared, and the first one stands. The key sent for two resellers at the same moment answers the second with the general 409, "A record with those details already exists".
- `GET /resellers/{id}/payments?limit=&after=`, for both: `{items, nextCursor}`, the newest first, 50 by default and at most 200. A payment says who recorded
  it and when, as owner or staff, what of it is for no order (`unapplied`), and its lines, each `counted` or not: a line counts while its payment is not voided
  and its order is not cancelled. A line that a use of credit wrote says who used it (`byName`, `byRole`) and when (`at`); for a line written with its payment
  both are null, because it is of whoever recorded that.
- `GET /resellers/{id}/receivable`, for both: `{resellerId, owed, credit, orders, moreOrders}`. `owed` is what is still to be paid of the delivered orders,
  `credit` what was paid that is for no order, and `orders` those that owe, delivered or not, by delivery date then number, the first 200.
- `POST /payments/{id}/void`, for the owner alone: `{reason}`, not blank and 200 characters at most. The payment stays in every list with its reason and
  counts for nothing, and the credit used of it goes with it. Voided again, it answers 200 with its first reason. There is no way to edit, delete or refund a payment.
- `POST /orders/{id}/credit`, for the owner and staff: `{idempotencyKey}`. It puts the reseller's credit on the order, as much as the order owes or all there is
  if that is less, from the payment with the earliest day first, as new lines of those payments; no payment is written. The order may be placed, confirmed or
  delivered. It answers 201 with the order, and the same key for the same order again 200 with the order as it is now, whatever has happened to it since. Under 409 it says
  "This reseller has no credit", "Order 12 has nothing left to pay", "Order 12 is cancelled", "Order 12 is marked paid", or, for a key that was used for another order,
  "Idempotency key already used". An order of another business is a 404. Used credit is taken back only by a void of the payment it came from, or by cancelling the order, which makes it credit again.
  The one key sent at the same moment for orders of two resellers is used for both, each with its own reseller's money and once: a use can be several lines, so no unique key stands behind it.

What `paid` means on the wire: an order owes nothing. `amountPaid`, `amountDue` and `paymentStatus` (`unpaid`, `part_paid` or `paid`) stand beside it
in the order list and on an opened order, which also lists its newest 50 `payments`, voided ones too, with `morePayments` true when it has older ones
(the reseller's list has them all); every action on an order answers the same. `amountPaid` counts the older ones too. A cancelled order owes nothing and reads `unpaid`: what was paid
for it is the reseller's credit from then on. `GET /resellers` gives each row's `owed` and `credit`; every other answer of a reseller has null there. A reseller's link
gets `paid` and none of the rest. **The mark of before stands:** `POST /orders/{id}/mark-paid` and `paid: true` on a delivery still set
`sales_order.paid`, and an order marked so reads as paid in full, owes nothing and takes no payment. If a part was paid before, the mark wins and the part
stays applied: it is not credit. `paidAt` is the time of the mark, and null for an order paid by payments. No payment was made up for the orders marked before V30.
`mark-paid`, and `paid` in the body of a delivery, go with playbook item PI16-F1; the delivery itself stays.
Deploy note: V30 and V31 only add, so the previous release starts on them and ignores what it does not know; see "Rolling back from the payments release" in `deploy/README.md`.

Online payments (PI17, ADR 0027; V32 `payment_connection`, V33 `payment_session`): the owner connects the business's own PayMongo account, and a reseller then pays there
what an order owes. Connecting it: the three operations are `OWNER` only, in `OwnerOnlinePaymentResource`, and each answers `OnlinePaymentsView {available, state, connectedAt}`. No answer has a key or any part of one.
`state` is `none`, `test` (no money moves), `live`, or `unreadable` when a stored value does not open. `available` is false when this deployment has no sealing key.
- `GET /settings/online-payments`.
- `PUT /settings/online-payments` `{secretKey}`: a key that starts with `sk_test_` or `sk_live_`. county registers an endpoint of its own with it
  (`POST /v1/webhooks`, the one event `checkout_session.payment.paid`, at `<public url>/api/webhooks/paymongo/<hook>`, the hook being random), then stores the key and what the endpoint signs with, both sealed.
  The account before ends in the same transaction and its key is erased. The key already stored registers nothing, unless a stored value no longer opens. 422 on `secretKey` for what
  is no secret key, or for one PayMongo does not accept; 503 when PayMongo does not answer as it should, and with no sealing key. Nothing is stored then. If PayMongo registered the endpoint and its answer was lost, the endpoint stays
  there unused (see `deploy/README.md`).
- `DELETE /settings/online-payments`: the account ends and its key is erased; 200 also when there was none. What its endpoint signs with is kept. PayMongo is not called.

`paymongo/PayMongoClient` is the only code that calls PayMongo: 3 seconds to connect, 8 for the whole answer, at most 1 MiB of it, and no redirect is followed. What calls it has no transaction, so no lock
and no connection to the database is held meanwhile. `SecretBox` seals with AES-256-GCM under `COUNTY_SECRETS_KEY`, for one business, one hook and one purpose, so a value copied elsewhere does not open. A start fails when
that key, or `COUNTY_SECRETS_KEY_PREVIOUS`, is not 32 bytes in base64. Otherwise the start seals again under the current key what the one before sealed, the keys of Semaphore accounts (Texts, below) among it, and logs how many. That line is from `persistence/OnlineLog`, one of the two classes that log
(`DispatchLog` is the other, see Notifications): their methods take only numbers and enums, and `NoLoggingTest` keeps every other source without a logger. In the code a key is a `Secret`, which prints as `[secret]`; only `SecretBox`, `PayMongoClient`, `PayMongoSignature` and `SemaphoreClient` read its text.

Paying an order, by the reseller's link, in `ResellerPaymentResource`. An order can be paid online when it is not cancelled and not marked paid, owes 1.00 or more, and the business has an account
whose stored values open. What is paid is all that the order owes, by QR Ph, on a page of PayMongo's.
- `GET /order/{token}/orders/{id}/online-payment`: `OnlineOfferView {offered, amount, test, waiting}`, all a link is ever told of payments. `waiting` says that a session is open, so a payment may be on its way; it stays true when the order
  can no longer be paid online, until the session is closed. `amount` is null and `test` false when nothing is offered.
- `POST /order/{token}/orders/{id}/online-payment`, no body: `CheckoutView {checkoutUrl}`. It makes one PayMongo checkout session for what the order owes, or answers the one there is, so it takes no idempotency key. 409 "This order cannot be paid online",
  "Online payment is not available" (no account, or an open live session and now a test key), "A payment for this order is in progress. Try again in a few minutes." or "This order was just paid"; 503 "Online payment is not available right now".
- `POST /order/{token}/orders/{id}/online-payment/check`, no body: asks PayMongo what became of the open session, and answers the offer, always 200, whatever came of it.
- `POST /orders/{id}/online-payment/check`, no body, for the owner and staff, in `OwnerOnlinePaymentResource`: the same, and answers the order. When PayMongo did not say, it is a 409 or 503 with the reason, such as "PayMongo was asked less than a minute ago. Try again shortly."
  Either check asks only when county last called PayMongo for the session 60 seconds ago or more, not counting an expiry that Pay began.
- `POST /webhooks/paymongo/{hook}`, in `PaymentWebhookResource`: the one operation that nobody signs in for and no link opens. A signature over the raw body decides, by the connection's own secret: an unknown hook and a signature that does not hold are the same 404, and until
  then one row is read and nothing is locked, written or logged, but for one case: when the connection's own secret no longer opens nobody can check the signature, and the answer is 503 with one log line of the connection's id. 200 `{}` for what was taken and for what county has no use for; 503 for an event that should have been understood, so that PayMongo sends it again; 413 over 256 KiB.

A `payment_session` is `creating`, `open`, `paid`, `expired` or `abandoned`, and an order has one that is being made or open at most (a unique index). What Pay does with the one there is:
- Being made: 409 for 30 seconds after the last call, then the same request again under the same `Idempotency-Key`, so an answer that was lost makes no second session; given up after 23 hours, because PayMongo remembers a key for 24. A request that PayMongo refused gets a new key.
- Open, for what the order owes now, made with the key in use: its address again, and no call.
- Open, for another amount or of a key since replaced in the same mode: expired at PayMongo first, and only PayMongo's word that it is expired makes room for another. If it was paid, the payment is recorded: 409 "This order was just paid".
  If PayMongo refuses to expire it and reads it as still open, somebody is paying in it: it stays open, and 409 "A payment for this order is in progress. Try again in a few minutes." A test session of a replaced test key that PayMongo does not know is given up.
  Anything else leaves it open: 503, and for what county does not understand a log line.
  Pay begins an expiry once in 30 seconds at most (`expiry_called_at`).
- Open, of a replaced key of the other mode: given up when it was a test session, and 409 when it was live.
**A live session is never given up**, also when PayMongo does not know it under the key in use, because county cannot tell another account's key from a read that is at fault, and a payer could be charged twice. Such an order is paid another way. A log line
"Online payments: session N, ..." that comes again is a fault in county's reading of PayMongo: N is `payment_session.id`.

Money that came, told by an event or found by a check, is written once by `OnlineArrivals`, as an ordinary payment: for what came, `other`, with PayMongo's id of the payment as its `reference`, recorded by the business's owner, on the Manila day on which county learns of it. So much of it as the
order still owes is for the order, and the rest is credit; all of it is when the order takes no money any more. Money in test mode pays its session and writes no payment. `PaymentView` has `online` and `onlineChannel` (`qrph`, or null), and `OwnerOrderView` has `onlinePayment` `{state, amount, startedAt}` of the order's newest session, while that is `open` or
when it was paid in test mode (`test_paid`); any later session of the order ends a `test_paid`. A void of an online payment refunds nothing at PayMongo. county keeps no name, email address or number of who paid, and logs none.

The tests run against `FakePayMongo`, on this machine, and nothing here has been tried with a real account.
Deploy note: V33 only adds, so the previous release starts on it and ignores it; see "Online payments" in `deploy/README.md` before rolling back.

Notifications (PI19, ADR 0028; V34 `notification` and `notification_read`, V35 its key to the quote, V36 `notification_setting` and `email_delivery`): every member of a business is told of six things, all done by the other side. A reseller placed an order from their link (`order_placed`),
cancelled one (`order_cancelled`), accepted a quote (`quote_accepted`, with the order it placed, and no `order_placed` beside it), declined one (`quote_declined`) or reported a delivery (`discrepancy_reported`), or money came in online for an order, in live mode only (`paid_online`).
Nobody is told of what a member did, of a request that was refused or of one that was sent again. What happened before this release is not made up for. All five operations are `MEMBER`, and a link has none.
- `GET /notifications?limit=&after=` is what happened in the last 30 days, newest first: `{items: [{id, kind, at, orderId, orderNumber, quoteId, quoteNumber, resellerId, resellerName, branchId, unread}], nextCursor}`. The order is null for a declined quote, and the quote but for an answer to one.
  The row holds ids, a kind and a time alone: the numbers and the name are read from the order, the quote and the reseller, so a name is the one the reseller has now. The branch is the order's; of a declined quote it is the one its reseller ordered from at that moment. Nothing is deleted after the 30 days.
- `GET /notifications/count` is `{unread}`: how much of that the caller has not read, counted to 100. 100 means that or more.
- `POST /notifications/read` `{upTo}` is 204: the caller has read everything up to that id. The mark is the caller's own, and the audit log has no entry of it. It never goes back, goes no further than the newest notification of the business, and is safe to send again, so it takes no idempotency key.
  An id of another business is a number like any other, and marks nothing of that business. A missing `upTo`, or one that is no id, is 422 on `upTo`; a whole number too large to be read as one is 400, with no field.
- **A mark can pass one that comes in late.** A row has its id before its transaction commits, so one with a lower id can appear just after a member marked a higher one. It is then in the list as read, although nobody saw it arrive. This is accepted, with no lock for it (decision 23 of the plan).

`Notices` writes the row in the transaction of what it tells of, from what the caller holds, so the two are saved or undone as one. It sends nothing.

Email, to a member who asks for it:
- `GET /notifications/settings` is `{email, emailAvailable}`: whether the caller gets email, and whether this server can send any (`COUNTY_MAIL_FROM` is set). Off until they turn it on.
- `PUT /notifications/settings` `{email}` turns the caller's own on or off, and answers the same. It names no user and no address: the address is the one of their Google account, as the last sign-in gave it. Anything but true or false is 422 on `email`; true is 503 when the server can send none, and false always works.
  The audit log has no entry of it.
- **Who gets one** is asked when it is made and again before every try, and a try that was given up is over and arrives no later: the owner, and each staff member, if their switch was set on since they last joined. Who was removed gets nothing more, and who joined again turns it on again; until then the settings say that it is off.
- **What it says** (`domain/NotificationLetters`): what happened, the number of the order or quote, its delivery date, its page in the dashboard, and where to turn email off. Plain text. No name, note or amount, so nothing that anybody typed can reach a header. The sender is `COUNTY_MAIL_FROM` and nothing else.
  A stored address that is not one address and nothing else gets no email (`NotificationRules.mailable`).
- **How many**: of one reseller's events in a Manila day the first 10 make email, counted by id among those committed when a round looks, so one that commits late can make it one more. Then the emails themselves are limited (SF8; `NotificationRules.makesEmail`, from the counts of `EmailDays`):
  - An event makes email only if the emails already made of its business's events of that day, and one for each member who wants it now, are together at most **100**, and those of its reseller's events at most **50** of them. While a reseller's events made none that day, one may make more than 50.
  - It is all or none: an event that passes either makes no email for anybody, that day or later, and is in every member's list like any other. Each is judged alone, so a later one that fewer want can still go. The log and the API say nothing of it.
  - An email counts once from when it is made, whether it was sent, skipped, is waiting or was tried again. The day is the Manila day of the event's `at`, not the one in which the email is made or sent.
  - No lock is taken for it. Each other pod that sees to an event of the business in that moment can add the emails of that one, so with P pods it is 100 + (P - 1) times the members who want it: 106 with three of each.
- **How long**: an event older than 24 hours makes none, and an email is tried for 24 hours: again after 1, 5 and 25 minutes, then every two hours. Without a mail server what happens is closed as it comes in, so nothing old goes out on the day there is one.
- **It may arrive twice**, when a pod dies between the sending and the writing down: an email whose sending began 10 minutes ago and was not written down is begun again. So it may when the server had all of an email and said so only after the 10 seconds.

Nothing is sent on a request. `DispatchTimer` runs a round 30 seconds after the one before (`county.dispatch.every`; empty in the tests, which run `EmailRound` themselves), on a thread of its own beside the one of the texts. `EmailFanOut` takes the oldest event that has no `notification.dispatched_at`, writes an `email_delivery` for each who gets it and sets the time; `EmailOutbox` takes one that is due and
marks it `sending`; `mail/Mailbox` sends it with no transaction open; `EmailOutbox` writes down what came of it. A round sees to every event that waits, 1,000 at most, so that the many of one link that make no email hold up nobody's, and then sends 20 emails at most, oldest first over all businesses. So the emails of one link can go before a later one of another business: in a day 50 emails, or those of its first event if they are more, which is three rounds, and a whole business 100, or five. Taking the businesses in turn would be the next step. `email_delivery` holds ids, a state and times: no address and no words. What went wrong is dropped at `Mailbox`, because it can name the address, so
the log has one line for a round, such as "Notifications by EMAIL: 2 were not sent in this round" (`persistence/DispatchLog`), and the mailer's own logger is off.

`mail/MailServer` gives each email a connection of its own and the server 10 seconds for all of it. Then it hangs up, wherever the two were, so nothing stays connected or queued: a server that stalls holds up no email after it, and none that was given up goes out later. It is county's own use of the client that `quarkus-mailer` brings, because Quarkus has no setting for it;
the mailer of Quarkus itself only keeps the emails of dev mode and the tests (`quarkus.mailer.mock`).

TLS is not a setting: a server that does not offer STARTTLS, or whose certificate is not its host's, is told neither the login nor the address. `quarkus-mailer` is from the platform, and `vertx-mail-client` is held at 4.5.38 in `build.gradle` until the platform has it (CVE-2026-140858).
Never set an algorithm for the host's name on that client, and never give two clients one configuration: it checks the name only while none is set, and sets one itself (`EmailFailureApiTest` holds both).
The tests use the mailer's mock, and `FakeSmtp` on this machine for a server that takes email over STARTTLS or fails, with certificates made for each run. No real provider has been tried.
Deploy note: V34, V35 and V36 only add, so the previous release starts on them and ignores them; see "Email to members" and "Rolling back from the notifications release" in `deploy/README.md`.

Texts to resellers (PI19, ADR 0028; V37 `sms_connection`, V38 `reseller.sms`, V39 `sms_message`): a business connects its own Semaphore account, which pays for every text, and turns on the resellers it wants texted. A reseller then gets a text when the business confirms or cancels their order, and never of anything else:
what they cancel themselves, a placement, a delivery and a payment make none. The operations are in `OwnerSmsResource`, for the owner but for the one that stops a reseller's texts, and a link has none.
- `GET /settings/sms` is `SmsView {available, connected, senderName, connectedAt}`. `available` is false when the deployment has no sealing key. `connected` is false also when the stored key no longer opens, because nothing can be sent with it: the owner connects again.
- `PUT /settings/sms` `{apiKey, senderName}` asks Semaphore whether it knows the key, every time, and then stores it in the place of the one before, which is erased. 422 on `apiKey` for what is no key (8 to 100 letters and digits) or for one that Semaphore does not accept, 422 on `senderName` for anything but up to 11 letters and digits, and 503 when Semaphore does not say, or without a sealing key; nothing
  is changed then. Left out or null, `senderName` is the one the account has by itself. Whether Semaphore knows the name is not asked: a name that it does not know shows in what becomes of the texts.
- `DELETE /settings/sms` erases the key. What waits is then not sent.
- `POST /resellers/{id}/sms/start` (owner) and `/stop` (every member, because whoever hears that a reseller wants no texts can stop them) answer the `ResellerView`, whose `sms` says how it stands. Off until somebody starts it. One that is so already changes and records nothing. A reseller can be started before the account is connected.
- `GET /sms-messages?limit=&after=` is `{items: [{id, kind, state, reason, at, orderId, orderNumber, resellerId, resellerName}], nextCursor}`, newest first, with no number and no words of any text. `kind` is `confirmed` or `cancelled`. `state` is `waiting`, `sent` (Semaphore took it, which is not yet that it arrived), `failed`, `unknown` or `not_sent`, and only the last has a `reason`:
  `switched_off`, `blocked`, `not_connected`, `overtaken` (confirmed, and since cancelled or delivered), `expired`, `limit`, `no_number` or `refused_text`.
- **What it says** (`domain/SmsText`): "Order 12 from Rosa's Bakery is confirmed for delivery on Tue, Jan 5. Total P1,200.00." or "Order 12 from Rosa's Bakery was cancelled by the supplier." One SMS of at most 160 characters, with no link and nothing that looks like one. Of what anybody typed only the business's name is in it, cut to 30 letters, digits, spaces and `& ' -`.
- **When**: from 07:00 to 21:00 in Manila. What happens later waits for the morning, and what is older than 18 hours is not sent any more. Everything is asked again when the text goes: the switch, whether the reseller is blocked, the account, how the order stands, and the number, which is the one the reseller has then.
- **How many**: the first 6 of a reseller's texts of a Manila day go, counted by id among those committed when a round looks, so one that commits late can make it one more. Every text that was made that day counts, also one that was not sent.
- **Once**: Semaphore cannot tell a text that is sent again from a second one, so none is ever tried again. It is `sent` only when Semaphore answers 2xx with an id and says that it is queued, pending or sent, and `failed` only when it says so. Everything else is `unknown`: another status, as a wrong key may get, no answer in 8 seconds, or a pod that stopped before it wrote the answer down.

`SmsQueue` writes the row in the transaction of the confirm or the cancel, for a reseller whose texts are on in a business that is connected. `SmsRound` runs on `DispatchTimer`'s second thread, so a mail server that answers nobody holds up no text. `SmsOutbox` takes a text and marks it `sending`, `semaphore/SemaphoreClient` sends it with no transaction open, and `SmsOutbox` writes down what came of it.
A round sends 20 texts at most, one of each business in turn. The business whose last turn is longest ago is first, and before it one that never had any, so long queues hold up no other business for long, however many have one: when N businesses wait, each has a turn within N / 20 rounds, rounded up, and those that come new go before it once each.
A turn is a text that a round took, to send or to close it (`sms_message.claimed_at`). One that is closed unsent does not count among the 20; of both together a round sees to 1,000 at most. The row holds ids, a state and times. The log has one line for a round, "Notifications by SMS: 2 were not sent in this round", which counts `failed` and `unknown`.

The tests run against `FakeSemaphore`, on this machine, and nothing here has been tried with a real account.
Deploy note: V37, V38 and V39 only add, so the previous release starts on them and ignores them; see "Texts to resellers" in `deploy/README.md` before rolling back.

Imports (PI8 PR B; V17 `import_batch`): the owner creates products, or resellers, from the rows of a file. The API never sees the
file: the dashboard reads the CSV and sends typed rows. `POST /imports/products` and `POST /imports/resellers`, both `OWNER` only, in
`OwnerImportResource`, take `{idempotencyKey, rows}` with 1 to 500 rows, each row the body of a single create (`Inputs.Product`,
`Inputs.Reseller`) under the same checks, and created by the same code (`Catalog.add`, `Resellers.add`): a product left without
`active` or a minimum is active with none, and a reseller gets its own link for 90 days. All the rows are created or none is: 201
`{created}` (`ImportView`). It creates only; nothing that exists is changed. A refusal is a 422 with every refused row
under its path (`rows[3].price`), no cell repeated: first the form of each row, then its unit (one of the business's that is not
retired, `rows[3].unitId`) and that unit's rule for a minimum, a name or number
that is in the file more than once (on each later row; "This name is in the file more than once"), and one an active product or any
reseller of the business already has ("An active product already has this name", "Another reseller already has this number"). A name
is compared without its case; the database's unique indexes decide, so a row another request commits meanwhile is a 409 and nothing
of the file is kept. The key is a UUID used once in the business: the same key again is 200 with the first answer and creates
nothing, whatever the rows, and the other kind's key is 409 ("Idempotency key already used"). `import_batch` keeps the kind, the
key, the count, who imported and when, and no name or number. Request bodies over 1 MB are 413 with no body, on every operation
(`quarkus.http.limits.max-body-size`; the default was 10 MB, and the largest other body is a 50-line quote). Deploy note: that limit
starts with this release. V17 is expand-first: the previous release, built from H3 on, starts on this schema and ignores
the table; imported products and resellers are ordinary rows and stay, with their audit entries, and after the roll forward a key
still replays. After a rollback, keep `V17__import_batches.sql` unchanged on `main`. A release built before H3 does not start on this
schema.

Short-delivery reports (ADR 0012): a delivered order takes one report, filed by its reseller or by the
owner, listing only the products whose received quantity differs from what was ordered (`lines`, 1 to
50, each `{sellingUnitId, receivedQuantity}`; lines left out arrived as ordered), an optional `note` of
at most 500 characters and an `idempotencyKey`. The report is a separate record: the order's lines,
total, status and `paid` flag never change, and nothing is credited or refunded. It copies each line's
name, unit, ordered quantity and price from the order line, so what the request says about those, about
the shortfall, the filer or the status is ignored. `receivedQuantity` follows the quantity rule above
(0 to 9999, up to three decimals, a fraction only if the order's line took one; 0 means nothing arrived) and may
exceed the ordered quantity: over-delivery is accepted and gives a negative shortfall. A line equal to
what was ordered is a 422. A line's shortfall is `(ordered - received) x price` rounded half up to
centavos with the sign kept, the report's is the sum, and both must fit `numeric(12,2)` (422 on
`lines[i].receivedQuantity`, or on `lines` for the sum); the figure is information only. An item not on
the order is a 422 on `lines[i].sellingUnitId`, "This item is not on the order", whether or not it exists. Filing
on an order that is not delivered is 409 "Order is now <status>"; a second report on an order is 409
"This order already has a report". A key replays (200, the same report) only for the same filer on the
same order; the key of another order or of the other party is 409 "Idempotency key already used" with
no report data. The other party resolves an open report once, as `approved` or `declined`, with an
optional `note` of at most 500 characters (the body may be empty or `{}` but is still sent as JSON, like
every JSON body here): the filer resolving their own report is 409 "Only the other party can resolve
this report", and a resolved report is 409 "This report is now <status>". A report is read as 404 when
there is none; `filedBy` and `resolvedBy` are `owner` or `reseller`, never an id or a name. The owner
list, newest first, gives each report's order number and reseller name; an unknown or empty `status`
filter is a 422 on `status`. A database trigger rejects `UPDATE` and `DELETE` of a line and `DELETE` of
a report, lets an open report change only by being resolved (what was filed stays as it was), and lets a
resolved one change no more (`TRUNCATE` is not covered).

Date filters are delivery dates. Money is decimal PHP, quantity up to three decimals. Status
strings are lowercase, and the `status` filter of the order, quote and report lists takes exactly that
text: another case or an empty `status=` is a 422 on `status`, and no parameter lists everything. The order list includes each order's `resellerName` and its
`items` (product name, unit, quantity) so a dashboard row needs no further calls;
order detail includes `resellerName` too. The settings preview takes unsaved values,
needs a signed-in owner but no business, and returns the delivery date an order placed
now would get.

Every error is `application/problem+json` with `type`, `title`, `status`, `detail` and
`errors`, a map from a field's JSON path (`price`, `lines[0].quantity`) to a message;
it is empty when no single field is at fault. A body that is not a JSON object is 400.
A field of the wrong JSON type and a failed validation are both 422, keyed the same
way. A missing body is reported as `body`; query parameters by their name. The 401
from Google token verification comes from Quarkus OIDC and has no body. Mutation payload shapes are in `Inputs.java` and OpenAPI.
Do not log bearer tokens/order links. API responses are `no-store` with no referrers, except the
401 for a bearer token that does not verify, which is empty and carries neither header.

## Implementation notes / limits

- Packages depend downward only: `api` calls the services in `persistence`, which use
  `domain`. A service takes plain values or `domain/Requests` records and returns
  `domain/Results` records (typed times, dates and status enums, no tenant id); a refusal
  is a `domain/Refusal` with a kind (`UNAUTHENTICATED`, `NOT_FOUND`, `CONFLICT`,
  `INVALID`) and no status code. Only `api` knows HTTP: `Problems` maps a `Refusal`
  to 401, 404, 409 or 422, the `*Views` classes (`BusinessViews`, `CatalogViews`,
  `ResellerViews`, `OrderViews`, `QuoteViews`, `DiscrepancyViews`, `StaffViews`, `AuditViews`) turn `Results`
  into `Views`, and `WireTimes` holds the time formats. A tenant is looked up with the
  injected `persistence/Tenants.of(subject)`, or `Tenants.caller(subject)` (the user, the
  tenant id and the role) when the business must not be loaded yet or the change is recorded in
  the audit log. `PackageDependencyTest` fails the build if
  `persistence` or `domain` import `api`, if `domain` imports a framework, or if
  `Results` stops mirroring `Views`.
- Persistence is Hibernate ORM with Panache entities (`persistence/`), per ADR 0013
  in county-architecture. Each service method is one `@Transactional` unit. Tenant
  numbering, order idempotency and state changes use JPA pessimistic locks, always in
  this order: reseller, business, products by ascending id, order. Keep that order in
  new workflows. A product's variants, their selling units and the tier prices of those are guarded by that product's
  lock: take it before reading or writing one. Flyway owns the schema; Hibernate never generates or
  alters it, and validates it at start: the API does not start if a mapped table or column is
  missing or has a different type family. It does not check precision, length or constraints.
  Flyway refuses a history it does not recognise, with one exception
  (`quarkus.flyway.ignore-future-migrations=true`): applied migrations newer than the newest
  one in the image are ignored with a warning, so the previous release starts after a `helm
  rollback` (ADR 0009). A migration the image lacks below its newest version and a changed
  checksum still stop the start; `NewerSchemaStartTest` pins this. Releases built before the
  setting (up to county #42) never start on a schema newer than their own, whatever a rollback
  note in this file says about them.
  A reseller's `payment`, `payment_allocation` and `payment_void` rows are written only under that reseller's lock, for writing, and are
  not lock targets. Recording a payment then holds the orders of its split, shared, by ascending id; a void holds no order, and using credit holds its one order, shared. None takes
  the business, a product or a stock level (PI16, ADR 0026).
  A business's `payment_connection` rows are written only under the business, for writing, which connecting and disconnecting a PayMongo account and, at a start, sealing again
  take alone, as a save of the settings does; they are not lock targets. A reseller's `payment_session` rows are written only under that reseller, for writing; the order is held as well, shared, where what it owes is read: in the first step of Pay, in a check and when money came. They are not
  lock targets either. Money that came takes the same two and writes as recording a payment does. No lock and no transaction is held during a call to PayMongo (PI17, ADR 0027).
  A business's `sms_connection` rows are the same, under the business alone (PI19, ADR 0028), and starting or stopping a reseller's texts takes the reseller alone, for writing.
  `notification_read` and `notification_setting` are not lock targets (PI19, ADR 0028), and on an order path `notification` is none: telling the members is one insert after the last lock of what it tells of, and nobody but a round (6 below) locks or changes the row. Its keys take only key-share locks, on the order and the quote,
  which `FOR NO KEY UPDATE` and `FOR SHARE` do not conflict with: it waits for no lock of an order path and holds none up, so it can close no circle, also where the order is held shared only, as when money came online. `NotificationLockTest` holds both ways.
  A mark is one statement on the caller's own row, and the only lock of its transaction.
  A text is the same on an order path: a confirm or a cancel of the business reads the reseller's switch and the connection without a lock and adds one row to `sms_message`, after its last lock (`SmsLockTest`).
- Added lock targets (ADR 0015 in county-architecture): a row outside those four is
  locked only after every one of the four the workflow takes, and added targets are
  taken in this order. Add a line here in the PR that adds a target.
  1. `price_tier`: assigning a reseller's tier share-locks it after the reseller, so a
     concurrent deactivation commits first.
  2. `quote`: accepting locks it after the reseller and business, and the stock levels (5) after it (it takes no
     lock on a product itself, since the order copies the quote's captured prices; the lines it inserts key-share lock
     theirs, see 5); the order it inserts is not a
     lock target. Send, cancel and decline lock only the quote. Creating a quote takes no
     quote lock: it share-locks the reseller, locks the business for the quote number,
     then share-locks products by ascending id. It resolves the caller by ids only
     (`Tenants.caller`), so the locked read is the first read of the business: a workflow that
     numbers from the business row never loads it unlocked first, because the lock would then
     return that earlier copy and the flush would write its stale counters back.

  3. `staff_invitation` (PI5, ADR 0022): inviting locks the business for writing, then the address's invitation
     if one exists, so two invites cannot both take the last of the 50 places; cancelling locks only the invitation
     (the `DELETE` that removes it); removing a staff member deletes the staff row, then at most one invitation row (the one for
     the address county last saw for them), and takes no business lock; joining takes the per-identity advisory lock (the one a first sign-in and
     `POST /tenants` take, always a transaction's first lock), then the invitation, and none of the canonical four. A
     cancel that commits while a join waits leaves the join a 404; two joins by one user, or a join and a create,
     run one after the other and the second is a 409. `staff_member` is not a lock target: rows are inserted and
     deleted, and nothing waits on one. A request running when a removal commits finishes; the next is refused.

  4. `purchase_order` (PI14, ADR 0015): creating one takes the business for writing, which gives its number, and then the products of
     its lines for sharing, by ascending id, as creating a quote does; the purchase order it inserts is not a lock target. The products
     are held so that neither the unit nor the name of one changes until the line is stored. Ordering, closing and cancelling lock the
     purchase order alone; saving a draft holds the products of its new lines for sharing, by ascending id, and then the purchase order. Of
     two at once the second reads what the first made of it and is refused. Receiving holds the products of what came for sharing, by ascending id,
     then the purchase order, and then the levels of what is tracked of them, by ascending id: what is tracked and what was received are
     read under those locks. `purchase_receipt` and its lines are not a lock target: they are inserted under those locks and never
     changed. `purchase_order_line` is not a lock target:
     it is written under the lock of its purchase order. The branch of a purchase order is set when it is created and never changes (PI15), so the levels a receipt
     takes are those of that branch, and closing a branch needs no lock of a purchase order. Nor is `supplier`: adding and saving one take the business for writing and
     nothing else, as its units do, so two at once cannot both take the last of the 200 places or one name twice. A supplier may be
     retired while a purchase order that names it is written: a retired supplier keeps its purchase orders.

  5. `stock_level` (PI11, ADR 0023): always the last locks of a transaction, several by ascending id. Every variant has a row at every branch, which
     a trigger writes, so there is always one to lock and the application never inserts one. Every workflow takes the levels of one branch (PI15): of the order's, of the
     reseller's who accepts, of the one a write names or of the lot's. Only turning stock or lots on or off takes the levels of its variants at every branch, by ascending id,
     and a transfer those at its two: it holds the products of its lines for sharing, by ascending id, then the levels of their variants at both branches, by ascending id whichever way the goods go,
     so two transfers the other way round do not deadlock. Its key, whether both branches are open and what there is to take are read after them. `stock_transfer` is not a lock target: it is written once, and never changed.
     `branch` is not a lock target: what is written of one is written under the business, which adding and saving a branch and every save of the settings and of the calendar take
     for writing. Whether a branch is open is read by a query of its own after the levels, by whatever moves stock at it; the correction of a lot moves none and does not ask. Closing a branch takes the business for
     writing and then every level of the branch, by ascending id, and reads what is at it after both: an order, a purchase order or a reseller cannot come to it meanwhile, since each takes the business, and no
     goods can, since they take a level. Adding or importing a reseller takes the business too, and moving one takes the reseller for writing and then the business for sharing. A run holds no business: one that names no
     branch takes the levels of the first and reads after them whether it is still the only one. A start of tracking reads the open branches after its levels. The two triggers that write levels, of a new variant and of a
     new branch, take one advisory lock of the business between them, and nothing else takes it: no workflow takes the business after it wrote a variant. Turning tracking on takes the
     product for writing first; a movement made by hand and a reorder point take it for sharing first. A delivery holds its order and
     then the level of every variant on it, tracked or not, and no product: which of them are tracked is read after those
     locks, which starting and stopping take too. Placing an order takes the levels of the tracked variants on it, after the products
     it holds for sharing; accepting a quote holds no product, so it takes the level of every variant on the quote and reads which are tracked after them, as a
     delivery does. The order lines an acceptance inserts take a key-share lock on their products through the foreign key while it holds the
     levels, and starting and stopping hold a product while they wait for its levels: they do not deadlock because `FOR NO KEY UPDATE`, Hibernate's
     `PESSIMISTIC_WRITE` on PostgreSQL, does not conflict with a key share, as `FOR UPDATE` would (`StockPlacementConcurrencyTest`
     chains a start and an acceptance). Placing and accepting read the clock after these locks. What is on hand is read as the row is locked (never loaded before that), and what open
     orders hold is read in a statement after it. Saving a product takes no level to see whether its stock was ever counted: it holds the
     product for writing, and whoever counts holds the product too. `stock_movement` is not a lock target: a movement is inserted under
     the lock of its level and never changed. Nor is `stock_lot` (PI12, ADR 0025): a lot is read and written only under the lock of its level, and an
     operation on a lot by its id reads only ids before that lock and loads the lot after it. Turning lots on or off takes the product for
     writing and then the levels of its variants, and turning them off empties the lots under those locks. A correction takes the level of its lot, so that it and
     a receipt into the same code and date run one after the other. Nor are `recipe` and `recipe_line` (PI13): they are guarded by the lock of the made variant's
     product, as its selling units are. A save holds that product for writing and the products of its ingredients for sharing, all by ascending id, so
     neither changes its unit while a quantity in that unit is written; a unit change holds its product for writing and then looks for a recipe and for a line of a purchase order.
     Reading a recipe or a production day locks nothing.
     Recording what was made holds the products of what was made and of every ingredient sent for sharing, by ascending id, and then their levels, tracked or
     not: what is tracked, the recipe and the clock are read after them. `production_run` and its lines are not a lock target: they are inserted under
     those levels, as the movements are, and never changed.

  6. `notification`, `email_delivery` and `sms_message` (PI19, ADR 0028): taken by the rounds of `DispatchTimer` alone, one row at a time and as the only lock of
     the transaction, with `FOR UPDATE SKIP LOCKED`: a row that another round has in hand is left to it, so nothing ever waits for one (`EmailConcurrencyTest` and `SmsConcurrencyTest` run a whole round
     before each statement of another). No transaction and no lock is held during a call to the mail server or to Semaphore.

  `discrepancy_report` and its lines are not a lock target: filing and resolving lock the order for
  writing (the reseller first, on a reseller's request) and nothing locks a report on its own; the
  report's key is checked and its row written under that order lock, and `UNIQUE (tenant_id, order_id)`
  backs it up. Lines copy from the order's lines, so no product is locked.

  The minimum-order tally is not a lock target: placement reads it, with no lock, after it holds the reseller and the
  business for writing and each product for sharing, so it sees every committed order of that reseller and no other (the only
  writers of a non-cancelled order, placement and quote acceptance, hold the same two rows until commit). A cancel takes the
  order lock only (and the reseller, for a reseller's cancel) and may commit on either side of a placement; either way the
  result is one the cancel rule allows. A product's minimum is read from the row placement share-locks, and an edit of it
  holds the write lock.

  An owner's save of the business, `PUT /settings` and `PUT /settings/order-window`, takes the business row for writing
  before it reads it (`Tenants.locked`, one `SELECT ... FOR NO KEY UPDATE`, Hibernate's `PESSIMISTIC_WRITE` on PostgreSQL;
  it locks nothing else, so ADR 0013's order holds). It waits for a placement or quote that holds the row and then reads
  what that one committed. Without the lock the save read
  the row first, waited on its `UPDATE`, and wrote back every column as read, undoing the order and quote numbers (the next
  placement then collided on `UNIQUE (tenant_id, number)`), and a window or setting saved in between. Placement reads the window
  from the row it holds for writing, so a window saved during a placement applies to the next one.

  An import (`persistence/Imports`, PI8) takes the business row for writing the same way, before it reads anything of the
  business, and locks nothing else. It waits for a placement that holds the row, and two imports of one business run one after
  the other. Under that lock it looks the idempotency key up before any rule, so the retry of a finished import is answered and
  not refused as duplicates of its own rows; then it checks the rows, reads the clock once and inserts. `UNIQUE (tenant_id,
  idempotency_key)` on `import_batch` backs the key up, and the unique indexes on active product names and
  resellers' numbers decide what is a duplicate: a create that commits meanwhile is a 409 and the whole import rolls back. The
  rows it inserts, `import_batch` and the audit entries included, are not lock targets.

  The delivery calendar's rows (`delivery_blackout`, `cutoff_override`) are not a lock target. Every save takes the business
  row for writing first and locks nothing else; placing, creating a quote and accepting one read the rows after they hold that
  row, on the clock read taken after the last row lock, so they see every committed save and no other. A reseller's delivery
  days are on the reseller row: saving them locks only that row, the first lock of every workflow. The price list reads
  without a lock; the submit dates the order again.

  A business's units (`unit`, PI9) are not a lock target. Adding, renaming, retiring and restoring one take the business row for
  writing first, as a save of the settings does, and lock nothing else, so two at once cannot both take the last of the 50 places
  and an entry's before and after are read one change after the other. Nothing else locks a unit: a placement or a quote that runs beside a
  rename captures the old name or the new one, and a product save beside a retire may still land on the unit, which is what
  a retire allows a product that was there first. Rows that point at a unit take only a key-share lock on it, which a rename does
  not conflict with.

  A product's variant, its selling units and their tier prices (PI9) are not lock targets. Adding, repricing, retiring and restoring
  one, and setting or clearing its tier price, take the product row for writing first and lock nothing else, so two at once cannot
  both take the last of the 5 places, or one unit twice. A placement or a quote reads which product a line names with no lock, since that never
  changes, then share-locks the products and reads their selling units, prices and tier prices after the last of those locks,
  so an edit it waited for is the one it charges.

  `audit_entry` and `audit_change` are not lock targets: the writer inserts them after the change's last lock and nothing
  ever locks, updates or deletes them. Their foreign keys take only key-share locks on the business, the actor's and a removed
  member's `app_user` rows and the product, price tier, reseller, quote, unit or selling unit they name, which the changes' own updates
  (`FOR NO KEY UPDATE`) do not conflict with; `AuditLockApiTest` inserts an entry while a placement holds its business for
  writing and waits for a product.

  `order_event` is not a lock target: an action inserts its event after it has locked the
  order (and the reseller, for a reseller's cancel) and never locks an event. The row's foreign
  keys take only key-share locks on the order, the reseller and the owner's `app_user` row, which
  those updates do not conflict with. The owner's user id is read from the business without a
  lock.
- First sign-in takes a PostgreSQL advisory lock through a native query on the same
  entity manager, so concurrent first calls create one user.
- Reseller token is stored as a bearer secret so an owner can copy its current link, and it
  expires 90 days after issue (ADR 0018). Protect database backups and keep URL credentials out
  of logs and analytics.
- Verified Google subjects resolve through `external_identity(provider, subject)`
  to `app_user`; business ownership uses the user ID. First `/me` provisions the
  user idempotently. Profile fields come only from verified token claims; email is
  never an account-linking key. V2 backfills V1 owners without changing business IDs.
- Public HTTP responses use explicit typed DTOs rather than exposing database maps.
- No web UI, real Google browser acceptance, production deployment or operational
  backup validation is included.
- Rate limiting is not in the API. The deployment spec (sections 5 and 11) puts it at
  the edge: a Cloudflare rule on `/api/order/*`, for example 60 requests a minute per
  IP. Token probing is already blind, since unknown, blocked and expired tokens are all the same 404.
- Local defaults are development credentials only. Set explicit real credentials and
  Google audience before any production use; deployment is a separate authorized task.

### Explicit next backend work

This is a draft foundation, not a complete v1 backend certification:
- Extend concurrency coverage when adding new workflows. Existing tests cover
  same-key replays, distinct-key numbering, and product edit/deactivation interleavings.

Do not treat this branch as production-ready or deploy it before these integration
and contract gaps are addressed and reviewed.
