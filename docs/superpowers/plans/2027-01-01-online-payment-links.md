# Plan: online payment links

Date: 2027-01-01. Work item: `PI17`, parity increment 17 of
`county-architecture/design/2026-12-01-itemcount-parity-roadmap.md` (ADR 0020), roadmap row 17: "Online
payment links: ADR 0014 feature 5" (M; needs 16; "PD3 decided: each wholesaler's own PayMongo key").
Governing: ADR 0014 feature 5 ("Online payment link"), 0021 PD3 (PayMongo, the wholesaler's own account,
fees on the wholesaler, QR Ph first, "encrypt it, never return or log it") and PD4 (never required),
0026 Decisions 10, 11, 12 and 15, 0003 and 0018 (the link), 0009 (expand-only), 0011 (deployment
secrets), 0013 and 0015 (locks), 0019 and PD2 (no receipt), 0022 (levels), 0024 (the business's, not a
branch's). Evidence, not instructions: `research/2027-01-01-online-payment-links-research.md` in
county-architecture, read on PayMongo's own pages, with what it did not establish.

**Written against `main` at `b9b47e4`** (migrations to V31; 54 `MEMBER` and 62 `OWNER` operations). The
code was read, not built; one thing was run, the time limit of 3.2 on the Java 21 here. **Nothing was
tried against PayMongo and nothing in this plan needs an
account, a key or a call to it**: every test runs on a fake provider of ours. Section 6.3 lists what
stays unproven until someone with an account tries it in test mode.

**This item needs ADR 0027 accepted before PR A merges.** The draft, status proposed, decided by Claude
under Jason's delegation of 2026-12-30, is `adr/0027-online-payment-links.md` on branch `adr-0027` of
county-architecture. It changes one sentence of PD3 and three lines of ADR 0026 openly (section 6.1,
decisions 4, 7, 14 and 17), and lets the API write its first log lines (3.8; 6.1, 28). Where this plan
and the ADR differ, the ADR is right.

**Three pull requests**, each leaving `main` working.

- **PR A, `pi17-payment-links-a`: connecting an account, in the API.** `V32`; sealed secrets; the
  outbound client and its fake; `GET`, `PUT` and `DELETE /settings/online-payments`; the chart's
  optional Secret. No screen. About 11 cycles.
- **PR B, `pi17-payment-links-b`: paying, in the API.** `V33`; the three operations of a reseller's
  link, the webhook, the check, the payment in the ledger. No screen. About 26 cycles.
- **PR C, `pi17-payment-links-c`: the screens.** Settings, the reseller's order page, the owner's
  order and payment rows, both fakes, both browser tiers. No migration. Never released before B.
  About 7 cycles.

## 1. Scope and non-goals

In scope, from the roadmap row, feature 5, PD3 and ADR 0026 Decision 15:

- "each wholesaler ... enters its own API key": the owner connects, replaces and disconnects a PayMongo
  secret key; county registers its own webhook with it and keeps both secrets sealed.
- "county asks PayMongo, with that key, for a payment link for one order": a Checkout Session for what
  an order still owes, started by the reseller on their order's page, which works without JavaScript.
- "records what the signed webhook reports": "one more payment of the order's reseller with one line
  on its order"; "money that arrives for an order that is cancelled, marked or already paid is a
  payment with no line: credit".
- "QR Ph is the method offered first"; "the wholesaler pays the provider's fee ... no surcharge".
- Reading a session's state when the payer's order page is opened again or a member asks, for an event
  that never came.

Non-goals (YAGNI): refunds, disputes and chargebacks; receipts, by county or asked of the provider;
subscriptions; saved cards; cards, GCash, Maya or any method but QR Ph; a second provider or an
abstraction over providers; PayMongo Payment Links; the platform product (PD3); a payment page or token
of its own (`/pay/{payToken}` of feature 5); `manual` provider rows and flipping `paid` (feature 5,
overtaken by ADR 0026); storing events, fees or net amounts; the payer's name, email or phone; a
scheduler or background job; expiring a session at the moment its order is cancelled or paid (a later
check does, 3.5); a stored
state for a key PayMongo stopped accepting; disabling or deleting
an endpoint at PayMongo; staff connecting; a key per branch; a reseller's balance; an egress network
policy; rate limiting in the API; feature flags; any new runtime dependency (the JDK's `java.net.http`,
`javax.crypto` and the Jackson already present do all of it).

## 2. Threat model

**Assets.** A wholesaler's PayMongo secret key, which can act on their whole account (PayMongo has no
restricted key), and the webhook's signing secret; the deployment's sealing key; the ledger of ADR
0026; a reseller's order link; the payer's name, email and phone, which PayMongo sends and county does
not want.

**Actors.** Owner; staff member; removed staff member; reseller holding a link; anonymous caller,
including one who sends events; owner or staff of another tenant, who has a PayMongo account and a
valid signing secret of their own; PayMongo, which delivers late, twice, at once and out of order.

**Entry points.** A: `GET`, `PUT`, `DELETE /settings/online-payments`. B: `GET` and
`POST /order/{token}/orders/{id}/online-payment`, `POST .../online-payment/check`,
`POST /orders/{id}/online-payment/check`, `POST /webhooks/paymongo/{hook}` (public), and county's own
calls out to PayMongo. The deployment's `COUNTY_SECRETS_KEY`.

| # | Abuse case | Control | Tests |
|---|---|---|---|
| T1 | Another tenant's member names this tenant's order on the check, or reads or changes its connection | Tenant from the credential only; the settings operations take no id; 404 for the order | A-I1, B-I1 |
| T2 | A link reads, starts or checks a payment for another reseller's or tenant's order; an unknown, blocked or expired token | `ResellerLinks.resolve`, the order looked up inside that reseller: the same 404 | B-I1 |
| T3 | Staff connect, replace, disconnect or read the connection; a removed staff member, a link's token as bearer, or no credential on an owner or member operation | `@Requires(OWNER)`: 403 before the body is read; 404, 401, 401 | A-Z1, B-Z1 |
| T4 | A forged event: an unknown or malformed hook; no header, a garbled one, a wrong secret, a body changed after signing, a live connection given only `te` (and the reverse), `t` more than 5 minutes ahead | The connection is found by the unguessable hook in the path, never by the body; HMAC-SHA256 of `t.body` over the raw bytes with that connection's secret, compared in constant time with `li` or `te` by the connection's mode; all of these are the same 404, with nothing written, locked or logged | B-W2, B-J1 |
| T5 | Tenant A, with a true signature of its own, sends to B's hook, or sends to its own hook an event that names B's session | 404; a session is looked up inside the connection of the hook: 200 and nothing written | B-W2 |
| T6 | One event delivered again, twice at once, or replayed years later | The reseller's lock; a session that has its payment writes nothing; `payment_session.payment_id` and `payment (tenant_id, idempotency_key)` are unique behind it. An old `t` is therefore accepted (6.1, 11) | B-W3 |
| T7 | A body above 256 KiB; not JSON; an event type county did not ask for; either of the two shapes; a third shape | 413 before any HMAC; 200 and nothing written; both shapes parsed; a signed body that names no type or no session id is 200 and one log line holding the connection's id only | B-W2, B-J1 |
| T8 | A signed event for a session of ours that cannot be understood: no paid payment, a currency other than PHP, an amount that is no whole number of centavos from 1 to the ceiling | 503, nothing written, one log line holding county's session id only: PayMongo sends again and the wholesaler is told | B-W2 |
| T9 | A secret is disclosed: in an answer, a Problem, a log, an audit entry, a `toString`, the contract | `Secret` has no readable form; no view, result or audit change has one; sealed with AES-256-GCM before it is stored; `reveal()` has three callers, and the check of a key's form is `Secret`'s own; the one class that may log, `OnlineLog`, takes numbers and an enum, never text or a `Secret` (3.8) | A-X1, A-X2, A-L1 |
| T10 | A sealed value is copied to another row or tenant, or altered | The tenant, the hook and the purpose are authenticated with it: it does not open, and the connection reads `unreadable` | A-S1 |
| T11 | A bad key: blank, above 200 characters, a public key, another prefix, other characters, one PayMongo rejects | 422 on `secretKey`, which repeats nothing; nothing stored | A-V1 |
| T12 | The deployment has no sealing key, or a malformed one | `available: false`, 503 on `PUT`, nothing offered, 503 on a known hook; a malformed key, current or previous, stops the start, because a startup observer builds the box even with no connection stored; the message names the variable, never the value | A-U1, A-U2 |
| T13 | county is made to call another host, or sends a payer to one | The host is configuration with a constant default, never a request's, a row's or an answer's; no redirect is followed; a `checkout_url` outside the checkout origin is a provider failure | A-C2, B-P2b, B-P2f |
| T14 | PayMongo is slow or down, and county holds a lock, a transaction or a request for it | 3 s to connect and a deadline of 8 s on the whole exchange, body included (`HttpRequest.timeout` ends at the headers); an answer above 1 MiB is a failure; no class that calls out has a transaction; only connecting, Pay and the two checks call out; 503; the order page gives the check 2 s | A-C2, B-P2b, A-X2, C-W2 |
| T15 | A reseller presses Pay or reloads without end | One session per order that is `creating` or `open` (a partial unique index); an open one is handed back without a call; a read at most once in 60 seconds per session; at most 4 passes in one press; an expiry starts a wait of its own, written in the transaction before the call (`expiry_called_at`): Pay then begins no other expiry of that session for 30 seconds, also not for presses at the same moment | B-P1, B-C1, B-P3e |
| T16 | An answer of PayMongo is lost; Pay is pressed twice at once | The call is repeated with the session's own key and its own stored amount; a `creating` session called less than 30 seconds ago answers 409 "in progress"; an answer is written only to a row that is still `creating`, and every change of state goes back through step 1, so the unique index never has to refuse. If it did, `Problems` would answer its generic 409 "A record with those details already exists" (SQLSTATE 23505), not a 500: the rows tell the two apart by the Problem's title and by the state of both rows | B-P2c, B-P2e, B-P3b |
| T17 | Money comes for an order that was meanwhile cancelled, marked, paid another way or part paid, or for another amount than it owes now | A line for what the order still owes, the rest credit; no line when it takes none (ADR 0026, 15). Cancelling and recording wait for nothing; the next check expires an open session whose order can no longer be paid online. The reseller is taken by the session's id, not by the link, so one blocked since is still recorded | B-D1, B-C3 |
| T18 | A reseller reads through the link what is paid, a balance, a reference or a name | The offer has four fields; `OrderView` gains none; the guard of PI16 keeps its list | B-X1 |
| T19 | The payer's name, email or phone is kept or logged | The parser reads six fields and the body is dropped; no column could hold them; `OnlineLog` takes no text, no body and no exception (3.8) | B-N1, A-L1 |
| T20 | A test key writes money that never moved | A session of a test connection becomes `paid` and writes no payment | B-W3 |
| T21 | An owner signs events for their own orders | Accepted: an owner can record a payment anyway (ADR 0026, 7) | — |
| T22 | A flood on the public webhook | The edge's to limit (deploy note). Before a signature holds, the API does one indexed read and one HMAC | B-W2 |
| T23 | PayMongo switches the endpoint off after 3 events fail for good | Every signed event county cannot use is 2xx; the check of T15 reads what no event told; the settings say to switch it on in PayMongo and then press "Check now", and that the same key again registers nothing unless a stored value no longer opens | B-W2, B-C1, B-C4, C-E1 |
| T24 | A key goes on working after Disconnect, or is read back | The sealed key is erased in the transaction that ends the connection (`CHECK`); the signing secret stays, to verify only | A-C3, A-M2, A-K2 |
| T25 | The order link, the reseller's name or mobile reaches PayMongo | A session carries the order's number, the amount and a return address without a token (6.1, 6) | B-P1 |
| T26 | Markup in what PayMongo names: the channel, the payment's id | Kept only when `[a-z0-9_]{1,20}` and `[A-Za-z0-9_]{1,60}`; shown as text. A payment is known as online by its session, not by its channel, so a dropped channel is never shown as a person's entry | B-W1, C-W3, C-E2 |
| T27 | A payment record is passed off as a receipt; PayMongo mails one in county's name | `send_email_receipt: false`; `ReportWordingTest` and its web twin cover the new sources, all but `PayMongoClient`, which has to write that field's name (3.8) | B-X2, B-P1, C-W4 |
| T28 | The release before runs on V33, or comes back after a rollback | Expand-only; an online payment is an ordinary payment to it | A-M1, B-M1 |
| T29 | A key is regenerated or replaced, or the endpoint is off, and an event was missed: the order reads unpaid and the payer is sent to pay again | A session of an ended connection of the same mode is read by the checks, and read or expired by Pay before another is made, with the current key. A live session PayMongo then does not know is never given up: county cannot tell another account's key from a read that is at fault, so it is not understood (T31), and disconnecting and connecting again releases nothing. Only a test session is given up that way | B-P3f, B-C2 |
| T30 | PayMongo refuses every session (QR Ph not on, a key regenerated) and a link holder presses Pay without end | A failed creation leaves the row `creating`: one call in 30 seconds for the order, no new row for 23 hours; 409 and 429 are not refusals | B-P2d |
| T31 | A session is given up on weak evidence, a second one is made, and both are paid: a status county does not know, a paid payment it cannot use, a 404 or another 4xx for a live session, of the current connection or of an ended one | A session is released only on positive evidence: PayMongo confirmed the expiry, or a read whose status is literally `expired` with no paid payment in it. Anything else is 503, the row stays `open`, no session is made, and one log line holds county's session id | B-J1, B-P3d, B-C4 |

## 3. Design

### 3.1 Rules (`domain`, pure)

- `Secret` (new, a final class, not a record): `toString()` is `[secret]`; `reveal()`; equal by
  `MessageDigest.isEqual`; `length()` and `matches(Pattern)`, so that `OnlineRules` judges a key's form
  without reading its text and `reveal()` keeps its three callers (A-X2).
- `OnlineRules` (new): `enum Mode implements Wire { TEST, LIVE }`; `enum SessionState implements Wire
  { CREATING, OPEN, PAID, EXPIRED, ABANDONED }`; `KEY_MAX` 200; `MINIMUM` 1.00; `BODY_MAX` 262,144;
  `AHEAD` 5 minutes; `READ_EVERY` 60 seconds; `CREATING_WAIT` 30 seconds; `EXPIRY_WAIT` 30 seconds;
  `CREATING_LOST` 23 hours; `ANSWER_MAX` 1,048,576; `DEADLINE` 8 seconds; `PASSES` 4. `READ_EVERY` and
  `CREATING_WAIT` count from `called_at`, `EXPIRY_WAIT` from `expiry_called_at`.
  - `mode(Secret)`: `sk_test_` or `sk_live_` and then 8 or more of `[A-Za-z0-9]`; `pk_` says it is the
    public key; anything else is refused.
  - `offered(money, status, marked)`: not cancelled, not marked, owes at least `MINIMUM`.
  - `centavos(amount)` and `pesos(centavos)`: exact; 1 to `Money.MAXIMUM`.
  - `line(came, due, takesMoney)`: `min(came, due)` when the order takes money and owes, else none.
- `OnlineRecords` (new): `Connection(available, state, connectedAt)` with `enum ConnectionState { NONE,
  TEST, LIVE, UNREADABLE }`; `Offer(offered, amount, test, waiting)`; `Checkout(url)`; `Arrival(paymentRef,
  amount, channel)`; `OrderSession(state, amount, startedAt)`; `Reading(kind, arrival)` with `enum Kind
  { ACTIVE, EXPIRED, PAID, NOT_UNDERSTOOD }`.
- `Refusal.unavailable(title)` (new kind, 503).

### 3.2 `paymongo` (new package; imports `domain` only; `PackageDependencyTest` gains its row)

- `PayMongoClient`: one `java.net.http.HttpClient` (`followRedirects(NEVER)`, 3 s to
  connect), Basic authentication with the key, JSON by Jackson. `registerWebhook(key, url)` → id and
  signing secret (`POST /v1/webhooks`, event `checkout_session.payment.paid`);
  `createSession(key, requestKey, orderNumber, centavos, returnUrl)` → id and `checkout_url`
  (`POST /v2/checkout_sessions`, header `Idempotency-Key`; one line item "Order 12", `PHP`, quantity 1;
  `payment_method_types: ["qrph"]`; `reference_number` the order's number; `send_email_receipt: false`;
  no `pass_on_fees`, no billing, no metadata); `readSession(key, id)`; `expireSession(key, id)` →
  expired or refused. Failures are `ProviderFailure` of kind `KEY_REJECTED` (401), `UNKNOWN` (404),
  `REFUSED` (another 4xx but 409 and 429) or `UNAVAILABLE` (the deadline, 409, 429, 5xx, a redirect, an
  answer too large or not understood); it carries no body of PayMongo's.
- Every call is `sendAsync(...).get(DEADLINE)` on the very future `sendAsync` returned, cancelled when
  the time is up, with a body subscriber that fails above `ANSWER_MAX`. `HttpRequest.timeout` alone is
  not enough: on Java 21 it ends when the headers arrive. Run here: a 2 s timeout against a server that
  sent its headers and stalled returned after 6 s, when the server closed; the deadline returned at 2 s.
- `PayMongoSignature.holds(header, body, secret, mode, now)`.
- `PayMongoJson`: `paidSession(body)` → the session's id and its reading, from the envelope
  `data.attributes.type` and `data.attributes.data` or from `data.type` and `data.data`; `reading(body)`
  of a session read, tested in this order and never guessed: a payment whose status is `paid` → `PAID`
  with its id, `amount`, `currency` and `source.type`, when it is PHP and `centavos` takes the amount,
  else `NOT_UNDERSTOOD`; a status that is literally `active` → `ACTIVE`; literally `expired` →
  `EXPIRED`; any other status, or none → `NOT_UNDERSTOOD`. Nothing else is read.
- `county.paymongo.api-url` (default `https://api.paymongo.com`) and `county.paymongo.checkout-origin`
  (default `https://checkout.paymongo.com`): the seam for the fakes. The chart sets neither.

### 3.3 Schema

Two files, each its own transaction, so that neither holds one busy table while it waits for another.
Both are expand-only and write no row. Each header says, as V30's does, what it locks and why.

**PR A, `V32__online_payment_connections.sql`.** `payment_connection (id, tenant_id → business, hook
VARCHAR(22) UNIQUE, live BOOLEAN, key_sealed TEXT NULL, webhook_sealed TEXT NOT NULL, provider_webhook_id
VARCHAR(60), connected_at, ended_at NULL, UNIQUE (tenant_id, id), CHECK ((ended_at IS NULL) = (key_sealed
IS NOT NULL)))`; a unique index on `(tenant_id) WHERE ended_at IS NULL`. Its one foreign key takes
`business` in `SHARE ROW EXCLUSIVE`; it names no user (the audit entry does), so it asks for no second
table.

**PR B, `V33__online_payment_sessions.sql`.** `payment_session (id, tenant_id, reseller_id, order_id,
connection_id, request_key UUID, amount NUMERIC(12,2) CHECK (amount >= 1), state VARCHAR(9) CHECK (one
of the five), provider_id VARCHAR(60) NULL, checkout_url VARCHAR(500) NULL, payment_id BIGINT NULL
UNIQUE, channel VARCHAR(20) NULL, created_at, called_at, expiry_called_at NULL, closed_at NULL)`, `called_at`
being when county last called PayMongo for the session and `expiry_called_at` when Pay last began an expiry of it;
`FOREIGN KEY (tenant_id,
reseller_id, order_id) → sales_order`, `(tenant_id, connection_id) → payment_connection`, `(tenant_id,
reseller_id, payment_id) → payment`; `UNIQUE (connection_id, provider_id)`, `UNIQUE (tenant_id,
request_key)`; a unique index on `(tenant_id, order_id) WHERE state IN ('creating','open')`, and an index on
`(tenant_id, order_id)` in every state, for the newest session of an opened order (6.1, 31). It takes
`sales_order` and `payment` in `SHARE ROW EXCLUSIVE`; no request was found that writes both. Read from
the code, not run: B-M3 holds each file's locks against a placement, a confirm, a recorded payment and a
first sign-in, and the builder changes the file if the test says so.

`payment`, `payment_allocation` and `payment_void` do not change: no column, no method, no nullable
actor. A provider's payment is a row the release before reads as any other.

### 3.4 Sealing (`persistence/SecretBox`, `SecretRotation`)

- AES-256-GCM from `javax.crypto`, a fresh 12-byte nonce for each value, stored as
  `v1.<key id>.<base64 of nonce, ciphertext and tag>`; the key id is the first 8 hex characters of the
  key's SHA-256. Authenticated with it, and not stored: `tenant_id`, the `hook` and the purpose (`key` or
  `webhook`).
- `COUNTY_SECRETS_KEY`: 32 bytes in base64, from a Secret the chart names in `secrets.payments` (ADR
  0011); empty by default, and then the variable is not rendered. `COUNTY_SECRETS_KEY_PREVIOUS`
  (optional key of the same Secret) opens what the key before sealed.
- No key: the API starts; online payments are unavailable (T12). A key, current or previous, that is
  not 32 bytes: the start fails, naming the variable and not its value. An `@ApplicationScoped` bean is
  made on first use and the sources have no startup observer today, so `SecretRotation` observes
  `StartupEvent` and calls the box first, with or without rows. That a throwing observer ends the start
  is Quarkus's own behaviour and is not tested here.
- Changing the key: the new one as `COUNTY_SECRETS_KEY`, the old as `..._PREVIOUS`, restart. At start
  `SecretRotation` seals again, under the business's lock, every value whose key id is not the current
  one; it writes, through `OnlineLog` (3.8), how many it sealed again and how many it could not open, and
  no more. With the chart's
  rolling update the pod before can still seal a connection under the old key after this ran. So the old
  key is removed only after one more restart with both keys whose log, read from the new pod once the
  rollout is done, says 0 were sealed again.

### 3.5 Services (`persistence`)

A class that calls PayMongo has no `@Transactional` method; it asks a `...Store` for each short
transaction (A-X2). "One log line" below is a call to `OnlineLog` (3.8) and nothing else.

- `OnlineConnections` and `OnlineConnectionStore` (A).
  - `status(subject)`.
  - `connect(subject, key)`: `OnlineRules.mode`; unavailable → 503; the stored key equals this one →
    the status, no call (so it registers nothing and mends nothing: 3.9), unless a stored value no
    longer opens: then it goes on as another key does; a new hook (`ResellerLinks`'
    generator, shared, not copied);
    `registerWebhook(key, publicUrl + "/api/webhooks/paymongo/" + hook)`: `KEY_REJECTED` → 422 on
    `secretKey` "PayMongo did not accept this key", else 503; then one transaction: the business for
    writing, the connection before ended (its key erased), the new one stored, the audit entry.
    When the answer to `registerWebhook` is lost, or that transaction fails, PayMongo keeps an endpoint
    whose hook county does not know: its events are 404, PayMongo switches it off after 3 and mails the
    owner. No money is lost, because the connected endpoint still gets every event. county deletes
    nothing at PayMongo (non-goal); 3.9 and 3.10 say what the owner does.
  - `disconnect(subject)`: the business for writing; the connection ended and its key erased; the audit
    entry; nothing when there is none. No call: sessions already open stay payable, and what they bring
    is still verified and recorded.
- `OnlineOffers` (B): `of(token, orderId)` → the offer: offered when the business has a connection that
  opens and `OnlineRules.offered`; `amount` what the order owes; `waiting` when it has an open session.
- `OnlineCheckout` and `OnlineSessionStore` (B): `start(token, orderId)`. "The key" is the current
  connection's. A session's state is written under its reseller, for writing, on the row read again,
  and only from the state named here. A press goes through step 1 at most `PASSES` times, then answers
  409 "in progress"; a pass is one call at most, and two when PayMongo refuses an expiry.
  1. Transaction: the reseller by the link for writing, the order shared. 409 for an order that is not
     offered; 409 "Online payment is not available" with no connection that opens. Then the order's one
     `creating` or `open` session:
     - none → a `creating` row with a new `request_key`, what the order owes and the current connection;
       step 3.
     - `creating`, tested in this order: called less than 30 seconds ago → 409 "in progress"; of an
       ended connection, or made more than 23 hours ago → `abandoned` (nobody holds its address), step 1
       again; else `called_at` is now, step 3.
     - `open`, of the current connection, for what is owed now → its address, no call.
     - `open`, for another amount, or of an ended connection of the same mode: `expiry_called_at` less than
       30 seconds ago → 503 "Online payment is not available right now" and no call; else
       `expiry_called_at` is now, in this transaction, and step 2: presses at the same moment make one
       call. A
       regenerated key is the same PayMongo account, so the session can usually still be read and
       expired.
     - `open`, of an ended connection of the other mode: a test session → `abandoned` (no money can come
       of it), step 1 again; a live one → 409 "Online payment is not available", no call, the row stays.
  2. The session is released only on positive evidence (T31). `expireSession`: confirmed → `expired`,
     step 1. `REFUSED` → `readSession`: `PAID` → the arrival and 409 "This order was just paid";
     `ACTIVE` → 409 "A payment for this order is in progress. Try again in a few minutes."; `EXPIRED`
     (by a lost answer or another press) → `expired`, step 1. `UNKNOWN`, from either call, for a test
     session of an ended connection → `abandoned`, step 1: no money can come of it. Not understood,
     which is `NOT_UNDERSTOOD`, a 4xx from the read, or `UNKNOWN` for any other session → 503 and one
     log line with county's session id and the kind. `KEY_REJECTED` or `UNAVAILABLE` → 503. An outcome
     that leaves the row `open` changes nothing: its wait began in step 1. What stays not understood
     is mended in county's code by a person, whom the log line tells. Disconnecting and connecting
     again mends nothing and releases nothing: county cannot tell another account's key from a read
     that is at fault. After a true change of account a live session that was open stays open; its
     order is paid another way, and money that still comes into it is recorded (6.1, 24).
  3. `createSession` with the row's `request_key` and the row's own stored amount, whatever the order
     owes by now, so a repeat after a lost answer is the same request; the return address is
     `publicUrl + "/order/payment-return"`. Every failure is 503 "Online payment is not available right
     now" and leaves the row `creating`: the next call for the order is 30 seconds away and no new row
     is made for 23 hours (T30). `KEY_REJECTED` and `UNAVAILABLE` keep the `request_key`: a lost answer
     needs it. `REFUSED` means no session exists, so the row, if still `creating`, takes a new
     `request_key` and keeps its `called_at`: a refusal PayMongo may have stored is not answered again
     once the wholesaler has mended the account. `REFUSED` and `KEY_REJECTED` write one log line with
     county's session id and the kind.
  4. Transaction: only a row that is still `creating` gets `provider_id`, `checkout_url` (of the
     checkout origin, at most 500 characters, else 503 and nothing written) and `open`; in any other
     state → 409 "in progress" and no address. Then step 1, which hands the address out, or sends a
     session for another amount or of a connection ended meanwhile to step 2.
- `OnlineArrivals` (B, transactional, no call out): `arrived(sessionId, arrival)`: the session's
  reseller by id, for writing, never through `ResellerLinks`: one blocked, or whose link expired or was
  replaced, after pressing Pay is still recorded. The session read again: one that has its payment, or
  is `paid`, writes nothing; the order shared; a test connection → `paid` and no payment; else
  `Payments.arrived` and the session `paid` with `payment_id` and `channel`, whatever state it had.
- `OnlineChecks` (B): `byLink(token, orderId)` and `byMember(subject, orderId)`, for the order's `open`
  session; with none, nothing is done. It asks when `called_at` is 60 seconds old or more and the
  business has a connection that opens and is the session's own, or is of the same mode when the
  session's has ended. A transaction sets `called_at`; then `readSession` with the key: `PAID` →
  `arrived`; `EXPIRED` → `expired`; `ACTIVE` while the order is no longer offered (cancelled, marked,
  owing under 1.00) → `expireSession`, and `expired` only when PayMongo confirms; `ACTIVE` otherwise
  → nothing. Not understood (`NOT_UNDERSTOOD`, a 4xx from the read, or `UNKNOWN` for the current
  connection's own session) → nothing changes, one log line with county's session id. `UNKNOWN` for a session of an ended connection, `KEY_REJECTED` and `UNAVAILABLE` change nothing.
  - `byLink` answers the offer and says nothing of any of this.
  - `byMember` answers 200 only when PayMongo was asked and its answer was read, or there was no open
    session. Else a `Refusal`, so the button never looks as if it had worked: 409 "PayMongo was asked
    less than a minute ago. Try again shortly." (any call counts, also a link's check that failed);
    409 "Online payments are not connected in this payment's mode, so PayMongo cannot be asked.";
    409 "PayMongo does not know this payment under the key now stored."; 503 "PayMongo did not
    answer. Try again."; 503 "PayMongo no longer accepts the stored key. The owner replaces it in
    Settings."; 503 "PayMongo's answer was not understood. Nothing was changed."
- `OnlineEvents` (B): `received(hook, header, body)`, in the order of T4 to T8; it calls `arrived`. A
  signed body that names no type or no session id is 200 and one log line with the connection's id.
- `Payments.arrived(reseller, order, arrival, line, at)` (the one new writer of the ledger, so
  `PaymentStructureTest` holds): `amount` what came; `method` `other`; `reference` PayMongo's payment
  id; `note` empty; `paid_on` the Manila day of `at`; `actor_user_id` the business's `owner_user_id`;
  `idempotency_key` the session's `request_key`; the line, when there is one, as a payment's own line.
  `PaymentSplits` gains `takes(order)`, and its `takesMoney` uses it.
- `PaymentLists`: `online` (a session has this payment) and `onlineChannel`, by a left join of
  `payment_session` on `payment_id`. `Orders.ownerView`:
  the order's newest session, when it is `open`, or `paid` with no payment (`test_paid`). Any later
  session ends a `test_paid`, so it never stands beside the real payment that followed (6.1, 30).

### 3.6 `api`

`OwnerOnlinePaymentResource`, `ResellerPaymentResource` and `PaymentWebhookResource` (new; `OwnerResource`,
`OwnerPaymentResource` and `ResellerResource` gain nothing), `OnlineViews`, `OnlineInputs` with a
`Secret` deserializer (`Views`, `Inputs` and `Results` gain no record).

| Operation | PR | Who | Body | Answers |
|---|---|---|---|---|
| `GET /settings/online-payments` | A | OWNER | | `OnlinePaymentsView {available, state: none, test, live or unreadable, connectedAt}` |
| `PUT /settings/online-payments` | A | OWNER | `{secretKey}` | 200 the view; 422 on `secretKey`; 503 |
| `DELETE /settings/online-payments` | A | OWNER | | 200 the view, also when there was none |
| `GET /order/{token}/orders/{id}/online-payment` | B | the link | | `OnlineOfferView {offered, amount or null, test, waiting}` |
| `POST /order/{token}/orders/{id}/online-payment` | B | the link | none | 200 `CheckoutView {checkoutUrl}`; 409; 503; 404 |
| `POST /order/{token}/orders/{id}/online-payment/check` | B | the link | none | 200 `OnlineOfferView` |
| `POST /orders/{id}/online-payment/check` | B | MEMBER | none | 200 `OwnerOrderView`; 409; 503 |
| `POST /webhooks/paymongo/{hook}` | B | anyone; the signature decides | PayMongo's, as bytes | 200 `{}`; 404; 413; 503 |

Starting takes no idempotency key of the caller: it answers the same session for the same order and
amount. `OwnerOrderView` gains `onlinePayment: {state: open or test_paid, amount, startedAt} | null`;
`PaymentView` gains `online` (true when a session has this payment, whatever PayMongo named) and
`onlineChannel` (`qrph`; null when it was missing or outside its pattern, or a person recorded the
payment). `OrderView`, which
a link is sent, gains nothing.

### 3.7 Locks (`api/README.md`; ADR 0027, 10)

No new target. "A business's `payment_connection` rows are written only under the business, for writing;
a reseller's `payment_session` rows only under that reseller, for writing; the order is held as well,
shared, where what it owes is read: in the first step of Pay, in a check and by an arrival. An arrival
writes as recording a payment does. No lock and no transaction is held during a call to PayMongo." Connecting takes the business alone, as a settings save does.

### 3.8 OpenAPI, pinned tables and counts

- A: three operations, 54 `MEMBER` and 65 `OWNER`. B: five operations, 55 and 65.
- Rows in the `test:` commit of the operation's cycle: `AccessTable`, `ResourceStructureTest.AREAS`,
  `OwnerAuthApiTest.NAMED`, `StaffAccessApiTest`, `StaffRemovalApiTest`, `IsolationApiTest`.
- **Three guards change, each in a `test:` commit that says so.** `NoLoggingTest` (PI4 A8, and the
  threat models since that rest on "src/main has no logger"), in PR A before `SecretRotation`: exactly
  one file under `src/main/java` names a logger, `persistence/OnlineLog.java`, and every other source
  stays at none. `OnlineLog` is an injected bean over the `org.jboss.logging` already present; each
  method writes one constant line and takes only `long`, `int` or an enum, so county's ids, counts and
  a kind: never a `String`, a `Secret`, a body or an exception. The test pins the file and, by
  reflection, those parameter types. A has `sealedAgain(sealed, notOpened)`; B adds `session(kind, id)`
  and `connection(kind, id)` in the `feat:` commit that first needs each. `ResourceStructureTest` and
  `OwnerAuthApiTest`: one operation outside `order/{token}` is not `@Authenticated`, exactly
  `POST webhooks/paymongo/{hook}` in `PaymentWebhookResource`. `OpenApiContractTest` (A-X1 of PI16): the
  operations under `/api/order/{token}` are those of before and these three; its list of properties no
  link may carry is unchanged.
- `AuditTable`: `PUT` and `DELETE settings/online-payments` → new `Audit.Action`s
  `ONLINE_PAYMENTS_CONNECTED` and `ONLINE_PAYMENTS_DISCONNECTED` (area settings; the change holds the
  mode and nothing else); the member's check and the webhook → `PAYMENT_LEDGER`.
- `ReportWordingTest.SOURCES` gains every new source of `domain`, `persistence`, `api` and `paymongo`
  but `paymongo/PayMongoClient.java`: that file must write PayMongo's field name `send_email_receipt`,
  which the guard's pattern refuses. The pattern is not loosened and the literal is not split; B-P1
  holds that the field is sent false. The comments of `PayMongoClient` say so.

### 3.9 Web (logic in `web/lib`, pages only wire and render)

- `lib/dashboard/online-payments.ts`: `keyProblem(text)` (the rules of `OnlineRules.mode`),
  `connectionText(view)`, `connect`, `disconnect`, `sessionText(order)`, `checkNow`; a 404 of an older
  API says "Reload". `_components/online-payments-section.tsx` on Settings (owner only): the key in a
  password field that is never filled in again; "Connected in test mode" or "in live mode" with the
  date; "Replace key"; "Disconnect" behind a dialog. Its text says: the key is PayMongo's secret key and
  can act on the whole account; county keeps it sealed and never shows it; **an account of the type
  Individual has test keys only, and real payments need a registered business**; with a test key
  resellers see "test mode" and nothing is recorded; and, when connected: if payments stop
  showing, switch the webhook back on in PayMongo and press "Check now" on the order; sending the same
  key again registers nothing, unless a stored value no longer opens: then the settings say to connect
  again, and the same key does that; a key regenerated at PayMongo is replaced here; county uses the webhook
  registered by the last connecting that succeeded, and an older one to county's address that PayMongo
  reports as failing can be deleted there, but after another key failed to connect, connect that key
  first, because until then the older one may be the one in use; if the one in use was deleted,
  Disconnect and connect again, then "Check now" on orders still not confirmed (3.10); after a change to another PayMongo account, an order whose
  online payment was already started is paid another way.
- `lib/order-page/offer.ts`: `payable`, which `showOrder` (`handlers.ts`) calls once it has read the order,
  reads the offer (left out when it cannot be read) and, when it is `waiting`, calls the check with a
  limit of 2 seconds (an abort signal; the limit is an argument), keeping the offer it has when the check
  is late or fails. The order is read before the offer, so when the check answers an offer that is no
  longer `waiting` the order is read once more and that one is rendered: a payment the check itself
  recorded shows as "Paid" at once.
- `lib/order-page/pay-render.ts`: what the order's page says of paying online, and the return page. The
  page says "Paid" when `paid` (the badge is in `render.ts`); offers a form with the button "Pay ₱1,250.00
  online", "(test mode: no money moves)" for a test connection, and one line on QR Ph; says "If you have
  paid, it shows here within a few minutes." while `waiting`, unless the order is paid or cancelled.
- `lib/order-page/pay.ts` and `app/order/[token]/orders/[id]/pay/route.ts`: `payOnline`: 303 to
  `checkoutUrl`; 409 and 503 show the order again with the message; 404 is the inactive page.
  `app/order/payment-return/route.ts`: a page with no data: "To see your order, open the link your
  supplier sent you." and, under it, "If you have paid, it shows there within a few minutes."
- Dashboard: the order's page says "Online payment of ₱1,250.00 started ..., not confirmed" with "Check
  now", or that a test payment came and nothing was recorded; a payment with `online` reads "Paid online (QR
  Ph)", or "Paid online" with no channel, and names nobody as its recorder; its void dialog adds "This
  does not refund the money at PayMongo." "Check now": a 200 whose order still has its open session
  says "PayMongo was asked just now: not paid yet", and one whose order has none "No online payment is
  awaited any more" (6.1, 32); a 409 or a 503 shows its message; so the member reads whether PayMongo
  was asked. What was said is of the order as the page then shows it: it is gone once the page is left,
  and once the order is read or changed again on the same page (delivered, or a payment recorded).
- `lib/dashboard/audit.ts`: `online_payments_connected` reads "Connected online payments",
  `online_payments_disconnected` "Disconnected online payments", and the field `online_payments_mode`
  is "Online payments", with `test` as "test mode" and `live` as "live mode": "Online payments: none →
  test mode". Until then such an entry reads "Made a change" and "online_payments_mode: none → test".
- Fakes: `web/e2e/fake-online-payments.mjs` (with a checkout page of its own and a switch for "PayMongo
  is down"); `web/e2e-real/paymongo-fake.mjs`, which answers the four calls and whose Pay button sends
  the API a signed event; the run makes its sealing key with `randomBytes`.

### 3.10 The chart and the edge (`deploy/`)

- `secrets.payments` (empty by default) → `COUNTY_SECRETS_KEY` and the optional
  `COUNTY_SECRETS_KEY_PREVIOUS` by `secretKeyRef`; no `Secret` rendered; no ConfigMap key added.
- No ingress change: `/api` already routes the webhook. The address PayMongo calls is
  `<publicUrl>/api/webhooks/paymongo/<hook>`; `publicUrl` is already required to be https.
- No egress policy exists today and none is added: a `NetworkPolicy` cannot name a host, and the API
  already reaches Google's keys on 443. The deploy note says so.
- `deploy/README.md`, "Online payments": making the Secret; changing the key and when the old one may go
  (3.4); that a backup opens only
  with it, and that losing it means each wholesaler connects again; a Cloudflare rate limit on
  `/api/webhooks/` with no browser challenge; rolling back (3.11); webhooks left at PayMongo: each
  connecting registers one, and a lost answer or a replaced key leaves one county no longer uses. The
  one in use, at `<publicUrl>/api/webhooks/paymongo/...`, is the one registered by the last connecting
  that succeeded (the key already in use registers none, unless a stored value no longer opens). After a connecting that failed, the one
  registered last may be one that is not in use, so connect again with the new key before deleting any.
  An older one may then be deleted in PayMongo's dashboard, after which a payment into a session
  started under it is recorded by a check and not by an event. When it is not clear which is which, or the one in use was deleted:
  delete them all, Disconnect, connect again, and press "Check now" on orders not confirmed; sessions
  of the same mode are read with the current key. Connecting again never releases a live session: a
  Pay or a check that goes on answering "not understood" is a fault in county, found by its log line
  (`OnlineLog`, county's session id), and is mended there. After a true change of account, orders
  with a session still open are paid another way.

### 3.11 Version skew, rollback and release order

ADR 0027 merged, then A, then B, then C. A and B may be one release. The Secret may be made at any
time: without it nothing fails and nothing is offered.

| Running | On | Result |
|---|---|---|
| The release before A | V32, V33 | Works: it ignores both tables; an online payment reads as "other", recorded by the owner, with PayMongo's id as its reference |
| A's API | V33 | Works; events are 404 until B, and PayMongo sends them again |
| C's web, an API before B | | No offer: nothing shown on the order page; Settings says "Reload" |
| B's API, the web before C | | Nothing is offered; a payment that came shows as "other" |
| Rolled back from B or C | | Sessions stay payable; events are 404, PayMongo retries and after 3 lost events switches the endpoint off. Deploy note: **do not disconnect before a rollback**, which erases the key that reads what was paid meanwhile. After rolling forward, switch the endpoint back on in PayMongo if it is off, then press "Check now" on each order that shows an online payment not confirmed |

## 4. Test list

"Stub" is the smallest signature that throws `UnsupportedOperationException`. A guard passes when
written; its commit body says so and shows the mutation that fails it. API tests pin `TestClock` and run
on `FakePayMongo` (test sources: a `com.sun.net.httpserver.HttpServer` on a free port, a
`QuarkusTestResource` for the whole suite that sets the two addresses and a sealing key made at random
for the run; it records what it was sent, answers as told, stalls, redirects, and signs events with the
secret it issued). **No fixture is a literal that looks like a key**: a key is `"sk_test_" +
"a".repeat(24)` built in code, a signing secret likewise. A refusal test also shows the rightful call
succeeding and that nothing was written. The shop is `PaymentShop`.

### PR A

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| A-R1 | `mode`, through `Secret.length` and `Secret.matches` alone: a test and a live key; blank, 201 characters, `pk_test_...`, `sk_other_...`, a space inside, 7 characters after the prefix are refused, and no message holds the text. `Secret.toString()` and string concatenation give `[secret]` | `domain/OnlineRulesTest` (new) | stub |
| A-S1 | A value sealed and opened; two seals of one value differ; a sealed value opened for another tenant, another hook or the other purpose, or with one character changed, does not open (T10); a value sealed by the previous key opens; no key: unavailable; 31 bytes: refused without the text | `persistence/SecretBoxTest` (new) | stub |
| A-M1 | A scratch schema at V31 with payments migrates; `payment`, its lines and voids are as they were and still refuse change; what the release before writes (a payment, a use of credit, a mark) is accepted; the mapped schema validates (T28) | `api/OnlineMigrationTest` (new), `SchemaValidationTest` | no migration |
| A-M2 | Refused by the database: a second connection of a business that is not ended; an ended one with a key, and one not ended without (T24); a hook twice; a tenant that does not exist | `api/OnlineSchemaTest` (new) | no table |
| A-C1 | The owner sends a test key: 200 `{available: true, state: test, connectedAt}`; the fake got one `POST /v1/webhooks` with Basic authentication, the event `checkout_session.payment.paid` and an address ending in a 22-character hook; the stored values are sealed and neither the key nor the secret is in any column as text; `GET` answers the same; a live key reads `live`. Before it: `state: none` | `api/OnlineConnectionApiTest` (new) | 404 |
| A-V1 | Each bad key of T11 is 422 on `secretKey`, stores nothing, makes no call and repeats nothing; a key the fake answers 401 is 422 "PayMongo did not accept this key"; a missing body and a NUL are 422 | `api/OnlineConnectionInputApiTest` (new), `NulCharacterApiTest` | 200 |
| A-C2 | The fake answers 500, stalls before its headers, sends its headers and stalls in the body, answers more than 1 MiB, or redirects to a second server that counts its calls: 503 within the deadline (shortened for the test), nothing stored, the second server got none (T13); while it stalls, a settings save and a placement of the business finish (T14) | `api/OnlineProviderFailureTest` (new) | the call waits or follows |
| A-C3 | The same key again: 200 and no call. Another key: a new hook, the first connection ended with its key erased and its signing secret kept (T24). `DELETE`: `state: none`, the key erased; again: 200. Each writes its audit entry, which holds the mode and no secret | `OnlineConnectionApiTest`, `AuditSettingsApiTest` | a second call; no entry |
| A-K1 | Two owner's requests connect at once, with two keys, behind a holder of the business: both answer 200; one connection is live, the other ended with its key erased | `api/OnlineConcurrencyTest` (new) | the second answers the generic 409 "A record with those details already exists": nothing ends the connection before. The `feat:` body shows that without the business's lock it does so again |
| A-K2 | A disconnect while a holder of the business replaces the connection: 200 `state: none`, and no connection is left that is not ended, nor any key (T24) | `OnlineConcurrencyTest` | guard; mutation: `OnlineConnectionStore.disconnected` does not lock the business, and the new connection stays in use |
| A-U1 | With no sealing key (a test profile): `available: false`; `PUT` is 503 and calls nothing; the rest of the API works (T12) | `api/OnlineUnavailableApiTest` (new) | 200 |
| A-U2 | The startup observer, run on a configuration whose `COUNTY_SECRETS_KEY` is 31 bytes, and on one whose `COUNTY_SECRETS_KEY_PREVIOUS` is: it throws, and the message holds the variable's name and nothing of the value. In an application started for this class alone (a profile of its own) the box is among the beans already made before any request (Arc's application context lists them), with or without a connection stored (T12) | `persistence/SecretStartTest`, `api/SecretStartApiTest` (new) | stub; the box is made only on first use |
| A-L1 | The one log (T9, T19). `OnlineLog.sealedAgain(2, 1)` writes one INFO line that holds both counts. Under `src/main/java` the files that name a logger or print are exactly `persistence/OnlineLog.java`, and every method of `OnlineLog` takes only `long`, `int` or an enum. This changes `NoLoggingTest`, and the commit says so | `NoLoggingTest`, `persistence/OnlineLogTest` (new) | stub; no file names a logger yet, where the guard now expects the one |
| A-S2 | Values sealed under the previous key are sealed under the current one after `SecretRotation` runs, and open; one that opens with neither is left and counted; it writes one line through `OnlineLog` with both counts, 0 sealed again on a second run, which changes nothing | `api/SecretRotationTest` (new) | stub |
| A-Z1 | Staff on the three: 403 before the body is read, nothing changes; a removed staff member 404; no credential and a link's token 401 (T3). The pinned tables hold the three at `OWNER` | `StaffAccessApiTest`, `StaffRemovalApiTest`, `OwnerAuthApiTest`, `ResourceStructureTest`, `AuditCoverageTest` | 404 |
| A-I1 | Tenant B connects and disconnects: A's connection, its hook and its sealed values are as they were, and A's `GET` says so; B's `GET` shows nothing of A's (T1) | `api/OnlineIsolationTest` (new), `IsolationApiTest` | guard once A-C3 is green; mutation: `OnlineConnectionStore` ends connections without its tenant filter |
| A-X1 | Connecting, a refused key, a provider failure and disconnecting put neither the key nor the signing secret in the log, a Problem, an answer or an audit entry; no schema of the contract has a property that is a secret but the request's `secretKey`, which is write-only (T9) | `PersonalDataLoggingTest`, `OpenApiContractTest` | guard; mutation: `ProviderFailure` carries PayMongo's body |
| A-X2 | `Secret.reveal()` is called only in `SecretBox`, `PayMongoClient` and `PayMongoSignature`, so not in `OnlineRules`; no class that injects `PayMongoClient` has a `@Transactional` method; `paymongo` imports `domain` only (T9, T14) | `api/OnlineStructureTest` (new), `PackageDependencyTest` | guard; mutation: `@Transactional` on `OnlineConnections.connect` |
| A-H1 | The chart: with `secrets.payments` unset the API has neither variable; set, both come by `secretKeyRef`, the previous one optional; no Secret is rendered and no ConfigMap key is added | `deploy/tests/test_chart.py` | no such value |

### PR B

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| B-R1 | `offered`: placed, confirmed and delivered orders that owe 1.00 or more; not a cancelled, a marked, a paid one or one that owes 0.99. `centavos` and `pesos` are exact; 0 and above the ceiling refused. `line`: the smaller of what came and what is owed; none for an order that takes no money | `OnlineRulesTest` | stub |
| B-M1 | A scratch schema at V32 migrates; the ledger is as it was; what the release before writes is accepted; the schema validates (T28) | `OnlineMigrationTest`, `SchemaValidationTest` | no migration |
| B-M2 | Refused by the database: a second `creating` or `open` session of an order (T15); a session of another tenant's order, connection or payment, or of another reseller's order; one payment for two sessions; a `provider_id` twice in a connection; an amount of 0.99; an unknown state. The sessions of an order have an index in every state | `OnlineSchemaTest` | no table |
| B-M3 | A holder takes V32's lock, then V33's, as the files do: a placement, a confirm, a recorded payment and a first sign-in begun before each finish, and begun after wait and then succeed; nothing deadlocks | `OnlineSchemaTest` | guard; mutation: both files' tables in one transaction, `business` first |
| B-J1 | The signature: holds for the bytes signed; fails for a changed byte, another secret, no `t`, a non-hex value, `te` alone for a live connection and `li` alone for a test one, `t` 301 seconds ahead; holds for a `t` a year old (T4, T6). The parser: the paid session from each of the two shapes, with its payment's id, amount, currency and channel; nothing from another event type, from no JSON, from a session with no paid payment; it gives no name, email or phone (T7, T19). `reading`: `ACTIVE` for `active`; `EXPIRED` for `expired` with no paid payment; `PAID` with a paid payment, whatever the status; `NOT_UNDERSTOOD` for another status word, no status, and a paid payment in another currency, of 0, or with no amount (T31) | `paymongo/PayMongoSignatureTest`, `paymongo/PayMongoJsonTest` (new) | stub |
| B-O1 | A connected business: the link reads `{offered: true, amount: what the order owes, test, waiting: false}` for a placed, a confirmed and a delivered order; a part-paid one reads what is left. `offered: false` and `amount: null` with no connection, an unreadable one, a cancelled, a marked or a paid order, and 0.99 owed | `api/OnlineOfferApiTest` (new) | 404 |
| B-P1 | Pay: 200 `{checkoutUrl}` of the checkout origin; the fake got one `POST /v2/checkout_sessions` with an `Idempotency-Key`, one line "Order 12" of the amount in centavos, `qrph` alone, `send_email_receipt` false, a return address with no token, and no name, mobile or link anywhere in it (T25, T27). Again: the same address and no second call (T15). The offer reads `waiting: true` | `api/OnlineCheckoutApiTest` (new) | 404 |
| B-P2a | 409 and no call for an order that is not offered and for a business with no connection or an unreadable one. A press while the order is being marked or cancelled waits for that, then is 409 with no session | `api/OnlineCheckoutFailureTest` (new), `OnlineConcurrencyTest` | 200; the wait is a guard, mutation: step 1 does not hold the order |
| B-P2b | Provider down. The fake answers 500, stalls before or after its headers, or redirects: 503 within the deadline, the row stays `creating`; while it stalls a payment recorded for the reseller and a cancel of the order finish (T14) | `OnlineCheckoutFailureTest` | the call waits; 500 |
| B-P2c | Lost answer. The fake makes the session and its answer is lost: a press within 30 seconds is 409 "in progress" and calls nothing; the press 31 seconds on sends the same key and amount and gets the session; two presses at once make one row and one session; a `creating` row 23 hours old is abandoned and a new row with a new key made (T16) | `OnlineCheckoutFailureTest`, `OnlineConcurrencyTest` | a second call at once; two sessions |
| B-P2d | Refused. The fake refuses (400) and, as told, would repeat that answer for the same key: 503 and one log line; ten presses within 30 seconds make one call and one row; the press after calls once, on the same row, with a new `Idempotency-Key` and the same amount, and gets the session once the fake accepts. After a 409 or a 429 the next call carries the same key (T30) | `OnlineCheckoutFailureTest` | the old key is sent again and the refusal repeated |
| B-P2e | Late writer. The key is replaced while a press is in its call and, 31 seconds on, a second press abandons that row and is held in its own call: the first answers 409 whose title is "in progress", never "A record with those details already exists", with no address; afterwards the first row is `abandoned` with no address and the second is still `creating`. A row already `paid` is not made `open` (T16) | `OnlineCheckoutFailureTest`, `OnlineConcurrencyTest` | the first press writes `open`, the index refuses it and the title is the generic one; the first row is not `abandoned` |
| B-P2f | Foreign address. A `checkout_url` of another origin, or longer than 500 characters, is 503, stored nowhere and handed to nobody (T13) | `OnlineCheckoutFailureTest` | 200 with that address |
| B-W1 | A signed event for the session, in the envelope shape: 200; one payment of the order's reseller for what came, `method` other, `reference` PayMongo's payment id, `paidOn` the Manila day at a clock of 16:30 UTC, recorded as the owner's, `online` true and `onlineChannel` qrph, one counted line; the order reads paid through both views and the link's offer is gone. The other shape does the same. A channel that is missing or outside its pattern, or an id outside its own, is dropped, and the payment is written: with no channel it reads `online: true` and `onlineChannel: null`, and a payment recorded by hand reads `online: false` (T26) | `api/OnlineWebhookApiTest` (new) | 404 |
| B-W2 | 404 with nothing written and nothing logged: each case of T4 and the first of T5. 200 with nothing written: A's hook naming B's session, an unknown session, another event type, no JSON (T5, T7, T23). 200, nothing written and one log line with the connection's id and no content: a signed body with no type, and one of the right type with no session id (T7). 413: 256 KiB and one byte (T7). 503 and one log line with no body in it: each case of T8; and a known hook when the key cannot be opened. Counted by a statement inspector: an unsigned event runs one statement and takes no lock (T22) | `api/OnlineWebhookRefusalApiTest` (new), `BodyLimitApiTest` | 200 |
| B-W3 | The same event again, and an hour later: 200, one payment. Two at once behind a holder of the reseller: one payment (T6). An event for a session of a test connection: the session is paid, no payment exists, and the owner's order reads `test_paid`, until the order has a later session (T20) | `OnlineWebhookApiTest`, `OnlineConcurrencyTest` | a second payment |
| B-D1 | Money for an order cancelled meanwhile, marked meanwhile, or paid in cash meanwhile: a payment with no line, all of it credit. For one part paid meanwhile: a line for what is left, the rest credit. For an `expired` or `abandoned` session: still recorded. For a reseller blocked, or whose link expired or was replaced, after pressing Pay: 200 and recorded. An order with an open session is cancelled, and a payment is recorded on it, with the fake down: both succeed (T17). The owner voids the online payment: the order owes again; the event again writes nothing | `api/OnlineArrivalApiTest` (new) | the line is refused |
| B-P3a | Amount changed. The order owes another amount than its open session: Pay expires that one (`POST /v1/checkout_sessions/{id}/expire`), the row is `expired`, and a new one is handed out. An answer is lost for 1,000.00 and 400.00 is then paid in cash: the press 31 seconds on repeats 1,000.00 under the same key, expires that session and hands out one for 600.00 (T16) | `OnlineCheckoutApiTest` | the old address is handed back |
| B-P3b | Two presses at once after the amount changed: one new session; each answers its address, 409 with the title "in progress" or the wait's 503, none the generic 409; one row `expired`, one `open` (T16) | `OnlineConcurrencyTest` | guard once B-P3a is green; mutation: step 1 makes a row without looking for the `creating` one, and the title is the generic one |
| B-P3c | Expiry refused or lost. The fake refuses to expire and reads `paid`: the payment is written once and Pay is 409; it reads `active`: 409 and the session stays `open`. The expiry's answer is lost (503): the press 31 seconds on is refused the expiry, reads `expired` and hands out a new session | `OnlineCheckoutApiTest` | 503: nothing reads the session |
| B-P3d | No release on weak evidence (T31). After a refused expiry the fake reads another status word; a paid payment in another currency; answers the read 400; or answers 404 to the expiry or the read of the current connection's own live session, once after 400.00 was paid in cash against a session of 1,000.00: each is 503, the row stays `open`, the fake got no `POST /v2/checkout_sessions`, and one log line holds county's session id and nothing of the body | `OnlineCheckoutApiTest`, `PersonalDataLoggingTest` | the row is made `expired` or `abandoned` and a second session made |
| B-P3e | The expiry's wait (T15). After a press that ended in "in progress", not understood, a rejected key or the fake down, ten presses within 30 seconds call nothing and answer 503; the press 31 seconds on calls. A second press while the first is held in its expiry calls nothing and answers 503. A link's check a second before the press does not start or lengthen the wait | `OnlineCheckoutApiTest`, `OnlineConcurrencyTest` | every press calls |
| B-P3f | Key replaced (T29, T24). In the same account (the fake knows the session under the new key): Pay expires the old session with the new key and makes one; with the event missed and the session paid, the payment is written once, Pay is 409 and there is no second session. A live session the fake answers 404 under the current key, once with another account's key and once for a paid session of the same account after Disconnect and connecting again with the same key: 503, the row stays `open`, the fake got no `POST /v2/checkout_sessions`, one log line holds county's session id; the event, when it then comes, writes the payment once. A test session of an ended test connection answered 404: `abandoned` and a new one made. A test session under a live key: `abandoned`; a live session under a test key: 409, no call, the row stays `open`. After Disconnect Pay is 409 and calls nothing; money that still comes for the old session is recorded (T17) | `OnlineCheckoutApiTest`, `PersonalDataLoggingTest` | the old address is handed back, or no session is made for the test one |
| B-C1 | The event never came and the fake reads the session `paid`: the link's check, and a member's, write the payment once; a session it reads `expired` becomes `expired`; one it reads `active` stays, and the member's 200 still shows it. A link's second check within 60 seconds calls nothing (T15) | `api/OnlineCheckApiTest` (new) | 404 |
| B-C2 | Key replaced in the same account and the event missed: both checks read with the new key and the payment is written once (T29). Another account's key (404), the other mode, an unreadable connection and no connection: nothing changes; the link's check says nothing; the member's is 409 with the message of 3.5 for each | `OnlineCheckApiTest` | 200 and no call |
| B-C3 | An open session of an order since cancelled, marked or paid in cash, read `active`: the check expires it, and the row is `expired` only when the fake confirms; one already paid is credit (T17) | `OnlineCheckApiTest` | the session stays `open` |
| B-C4 | What is not understood, and what a member is told (T31, T14, T23). The fake reads another status word, a paid payment that cannot be used, answers 404 for the current connection's own session, is down, or rejects the key: the row stays `open`, nothing is written, a Pay after it makes no session, and the not understood cases leave one log line; the link's check is 200 with the same offer; the member's is 503 with its message. A member's check 10 seconds after a link's check that failed is 409 "asked less than a minute ago" and calls nothing | `OnlineCheckApiTest`, `PersonalDataLoggingTest` | the row is made `expired`; the member's check is 200 |
| B-Z1 | A removed staff member is 404, and no credential and a link's token 401, on the member's check; staff may call it. The webhook is the one unauthenticated operation outside a link, and the pinned tables and `AuditTable` hold all five (T3) | `StaffWorkApiTest`, `StaffRemovalApiTest`, `OwnerAuthApiTest`, `ResourceStructureTest`, `AuditCoverageTest` | 404 |
| B-I1 | Reseller X's link on reseller Y's order, and on another tenant's: 404 on the three, no call, nothing written; a blocked, an expired and an unknown token: the same 404 (T2). Tenant B's member on A's order: 404 on the check (T1) | `OnlineIsolationTest`, `IsolationApiTest`, `ResellerLinkApiTest` | 404 for the wrong reason: the operation is missing |
| B-X1 | `OnlineOfferView` has exactly `offered`, `amount`, `test` and `waiting`; the link's operations are those of before and the three; no link schema has a property of PI16's list; an order read through the link has no new key (T18). Pay names its 200, 409 and 503 in the contract | `OpenApiContractTest`, `OnlineOfferApiTest` | guard; mutation: `amountDue` on the offer |
| B-X2 | Only `Payments` constructs a `Payment` or a line, `arrived` included; no query updates or deletes one; `ReportWordingTest.SOURCES` holds the new sources but `paymongo/PayMongoClient.java` (3.8), and none of them says receipt, invoice or official (T27) | `PaymentStructureTest`, `ReportWordingTest` | guard; mutation: `OnlineArrivals` constructs a `Payment` |
| B-N1 | An event whose body holds a name, an email and a mobile number, accepted and refused: none of the three is in the log or in any column; nor is the hook, the checkout address, a key or a secret (T19, T9) | `PersonalDataLoggingTest` | guard; mutation: the refused body is logged |

### PR C

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| C-W1 | `keyProblem`: each bad key of T11 with its message, and none for a test or a live key; `connectionText` for none, test, live, unreadable and unavailable; `connect` and `disconnect`: the body, the API's message under the field, 503 as "try again", a 404 of an older API as "Reload"; the typed key is in no message | `web/lib/dashboard/online-payments.test.ts` (new) | no module |
| C-W2 | `showOrder` with an offer: the button with the amount, the test wording, the line while waiting, "Paid"; nothing when the offer cannot be read or is not offered; the check is called only while waiting, and one that has not answered in 2 seconds is given up and the page shown with the waiting line (T14); a check that answers not waiting, because it recorded the payment, is followed by a second read of the order and the page says "Paid", with no button and no waiting line; a check that answers still waiting reads the order once. `payOnline`: 303 to the address; 409 and 503 show the order with the message; 404 is the inactive page. The return page holds no token and no data | `web/lib/order-page/pay.test.ts` (new) | no module |
| C-W3 | `sessionText` for an open and a test-paid session; a payment with `online` reads "Paid online (QR Ph)", and with no channel "Paid online", each with no recorder and with the void dialog's extra line; one with `online` false names its recorder (T26); "Check now" for every member: a 200 with the session still open says PayMongo was asked just now and it is not paid yet; a 409's and a 503's message are shown; a 200 with no session says that none is awaited any more (6.1, 32; "says nothing more" before the build of PR C) | `online-payments.test.ts`, `payments.test.ts` | no function |
| C-W4 | No new source says receipt, invoice or official; the new components stay under the page limit and parse no input; Settings stays under it; the two fakes are outside that list, as every file under `web/e2e` and `web/e2e-real` is: `web/e2e-real/paymongo-fake.mjs` has to name PayMongo's field (T27) | `statement.test.ts`, `structure.test.ts` | guard; mutation: "Receipt" on the return page |
| C-W5 | `auditSentence` for the two audit actions of online payments, and `auditChangeLines` for a connection made, replaced by one of the other mode, and ended: the words of 3.9 | `web/lib/dashboard/audit.test.ts` | "Made a change"; "online_payments_mode: none → test" |
| C-E1 | Fake API. The owner connects with a test key: the field is empty afterwards and the page says test mode, what an Individual account cannot do, and how to mend a switched-off webhook and which webhook may be deleted at PayMongo (T23); a public key is refused under the field; replace; disconnect behind its dialog; staff do not see the section. At 390 px nothing scrolls sideways, in both fonts | `web/e2e/demo.spec.ts`, `fake-online-payments.mjs` | no screen |
| C-E2 | Fake API, JavaScript off: the reseller presses "Pay ₱1,200.00 online", pays on the fake's page, lands on the return page, opens the link again and reads "Paid"; the owner's order shows the payment as paid online; with the provider down the order page says so and ordering still works; a channel of `<b>x</b>` shows as text (T26) | `web/e2e/demo.spec.ts` | no button |
| C-E3 | Real stack on `paymongo-fake.mjs`: connect, pay an order through the link, the signed event records it; a second order whose event is withheld is recorded by "Check now", and a press at once after says PayMongo was asked less than a minute ago; another business is 404 to the check and a forged event is 404 | `web/e2e-real/online-payments.spec.ts` (new) | no screen |

## 5. Commit sequence

Each step is `test:` → `feat:` → `refactor:` (or the `feat:` body says there is nothing to clean up).
The full API suite runs after every green commit that touches `api/`. The pinned tables gain an
operation's rows, and A-Z1, B-Z1, A-I1 and B-I1 its cases, in the `test:` commit of its step.
`updateOpenApi` goes in the commit that changes the contract. Each pull request starts from the one
before; this plan is the first commit of PR A's branch, alone.

**PR A.**
1. A-R1 → `Secret`, `OnlineRules.mode`.
2. A-S1 → `SecretBox`.
3. A-M1, A-M2 → `V32`, `PaymentConnection`.
4. A-C1 → `FakePayMongo`, `PayMongoClient.registerWebhook`, `OnlineConnections`, the resource, `GET`
   and `PUT`.
5. A-V1, A-C2.
6. A-C3, A-K1 → replacing, `DELETE`, the two audit actions.
7. A-U1.
8. A-L1 → `OnlineLog`; `NoLoggingTest` changes in this step's `test:` commit.
9. A-S2, A-U2 → `SecretRotation` and its startup observer.
10. A-X1, A-X2.
11. A-H1 → the chart. Then `docs:` `api/README.md`, `deploy/README.md`, the playbook row.

**PR B.** One row, one cycle, but where two rows are named together. A step that writes a new kind of
log line adds its method or enum constant to `OnlineLog` in its `feat:` commit; no other source names a
logger, and `NoLoggingTest` is not touched again.
1. B-R1.
2. B-M1, B-M2, B-M3 → `V33`, `PaymentSession`.
3. B-J1 → `PayMongoSignature`, `PayMongoJson`.
4. B-O1 → `OnlineOffers`, `ResellerPaymentResource`.
5. B-P1 → `OnlineCheckout`, `createSession`.
6. B-P2a, not offered.
7. B-P2b, provider down.
8. B-P2c, lost answer → the 30-second wait, the 23 hours.
9. B-P2d, refused → a new `request_key`.
10. B-P2e, late writer → step 4's "still `creating`", a `creating` row of an ended connection.
11. B-P2f, foreign address.
12. B-W1 → `OnlineEvents`, `OnlineArrivals`, `Payments.arrived`, `PaymentWebhookResource`,
    `online` and `onlineChannel`; the two guards of 3.8 change here.
13. B-W2.
14. B-W3 → the test connection, `onlinePayment` on the owner's order.
15. B-D1.
16. B-P3a, amount changed → `expireSession`; then the guard B-P3b.
17. B-P3c, expiry refused or lost → `readSession`.
18. B-P3d, no release on weak evidence.
19. B-P3e, the expiry's wait → `expiry_called_at`, set in step 1's transaction.
20. B-P3f, key replaced.
21. B-C1 → `OnlineChecks`, both checks.
22. B-C2. 23. B-C3. 24. B-C4.
25. B-X1, B-X2, B-N1.
26. `docs:`.

**PR C.**
1. C-W1, then C-W5. 2. C-W2. 3. C-W3, C-W4. 4. C-E1. 5. C-E2. 6. C-E3. 7. `docs:`.

## 6. Decisions

### 6.1 Decided here by Claude under Jason's delegation of 2026-12-30; Jason can overrule each

"Take over, decide for me from this point moving forward. use context.dev to help decide in case you
need me." None of these is Jason's own answer. ADR 0027 records them; the research note is their
evidence.

1. **A Checkout Session for each order, not a Payment Link.** A session returns the payer, yields at
   most one payment and has the event county asks for; a Payment Link is made for PayMongo's dashboard.
   Overrule by a link the owner makes in PayMongo, which county then cannot match to an order.
2. **The reseller starts the payment, on their order's page; the owner shares nothing new.** The order
   link is what a wholesaler already sends, and a second credential to pay by would be one more to
   leak. Overrule by a "Copy payment link" on the owner's order page.
3. **An online payment is for all that the order still owes, never a part.** A part typed by a
   reseller is a field to validate and a debt to argue over. Overrule by an amount field.
4. **A link shows, for one order, the amount an online payment would pay, and nothing else new** (ADR
   0026, Decision 10, changed this far). Nobody should be sent to pay a sum they were not shown. No
   balance, no payments, no reference, no name. Overrule by a button with no amount.
5. **QR Ph only.** PD3 puts it first, it is the cheapest, and it is paid from GCash, Maya or a bank's
   app. No surcharge; the ledger records what the payer paid, and county keeps neither the fee nor the
   net amount. Overrule by a list of methods in the settings.
6. **The return address holds no link: a plain page that says to open the supplier's link again.**
   The order pages send no referrer, to keep a link from other sites; handing the link to the provider
   as a return address would undo that. The cost is one more tap for the payer. Overrule by returning to
   the order's own page, which tells PayMongo the link of every reseller who pays.
7. **The owner types one secret, the secret key, and county registers the webhook with it** (PD3 said
   two). One secret less to copy wrong. Registering is also the check of the key. Owner only.
8. **A test key is accepted, says "test mode" on both sides, and writes no money.** An Individual
   account has no other key, and a ledger that cannot be changed must not hold money that never moved.
   Overrule by refusing test keys, which leaves no way to try.
9. **Replacing a key ends the connection and makes a new one; disconnecting erases the key at once and
   keeps the signing secret.** So money on its way is still verified and recorded (ADR 0026, 15), and a
   key county should no longer have is gone. county does not expire open sessions or remove the old
   endpoint then: a payment into an old session is recorded, as credit if the order no longer owes. A
   session of an ended connection is read, and expired before another is made, with the current key when
   the mode is the same: a regenerated key is the same account. Overrule by leaving such sessions alone,
   which can charge a payer twice.
10. **Secrets are sealed with AES-256-GCM under a key of the deployment, bound to the business and the
    connection, with one previous key for a change.** Without the key the feature is off, not the API.
11. **An event's `t` is refused when it is more than 5 minutes ahead and accepted however old.** Whether
    PayMongo signs a retry again is not established; refusing an old one could lose money, and a replay
    can write nothing. Overrule, once that is known, by refusing beyond 5 minutes.
12. **An unknown hook and a failed signature are the same 404; every signed event county cannot use is
    200; one it should have understood is 503.** Nothing to probe, nothing that switches the endpoint
    off by itself, and a changed format is noticed: a signed body in neither shape is 200 and one log
    line without its content.
13. **No scheduler.** A session is read when its reseller opens the order again and when a member
    presses "Check now", at most once a minute. A member is told whether PayMongo was asked, and when
    it was not, or did not answer, why; a link is told nothing.
14. **A payment is found again by its session, not by the event's id** (ADR 0026, Decision 15, changed):
    one of PayMongo's two shapes has no event id, and a session yields one payment.
15. **Nothing of an order's life calls PayMongo.** Cancelling and recording wait for nobody (PD4); a
    session left open is closed when Pay is pressed for another amount, or by the next check once its
    order can no longer be paid online, so "Check now" closes one. Overrule by leaving it open.
16. **The payment is the owner's: `actor_user_id` is the business's owner, and the screens say "Paid
    online", by the payment's session and not by its channel.** The column is not null and the release
    before reads it. Overrule by a nullable actor,
    which that release cannot read.
17. **The method is `other`, with the channel beside it** (ADR 0026, Decision 5 said QR Ph is recorded
    as where it came from; PayMongo does not say where). A new method would break the release before.
18. **The owner can void an online payment, and a void refunds nothing.** A refund or a dispute made at
    PayMongo is recorded by hand as a void with its reason, until refunds exist.
19. **The day of an online payment is the day county recorded it.**
20. **Two migrations and three pull requests.**
21. **A key PayMongo stops accepting is learnt only by a call, and no state is stored for it.** Pay is
    503, "Check now" tells the member to have the key replaced, and the settings go on saying connected.
    Overrule by a column that a rejected call sets, and a line in the settings.
22. **A call to PayMongo has 8 seconds in all and an answer of at most 1 MiB; the order page waits 2
    seconds for the check.** PayMongo gives its own callers 10. Overrule by other numbers in
    `OnlineRules` and `offer.ts`.
23. **A creation PayMongo refuses is tried again at most once in 30 seconds for the order, under the
    same row and a new key of county's.** A refusal may be lasting (QR Ph not on), and Pay must not
    grow a table or spend the wholesaler's quota; a refusal means no session exists, so a new key
    cannot make two, and an old one might be answered the stored refusal for a day. Only a lost answer
    keeps its key.
24. **A session is released only on positive evidence: a confirmed expiry, or a read that says
    `expired` with no payment.** What county does not understand is 503 and a log line, never a second
    session: a payer charged twice is worse than a Pay button that waits for a person. This holds for
    every live session, also one of an ended connection that PayMongo does not know: county cannot tell
    another account's key from a read that is at fault, and abandoning it would let an owner who
    connects again charge a payer twice. The cost: after a true change of account, an order with a
    session still open is paid another way. Only a test session is given up unread. Overrule by
    abandoning a session of an ended connection on a 404, or by an owner's "Give up this online
    payment" on the order.
25. **A session's expiry is begun at most once in 30 seconds** (`expiry_called_at`, one column, written
    in the transaction before the call, as `called_at` is). Without it every press, and every one of
    many at the same moment, could hold a worker for 16 seconds. It is a wait on county's own call
    out, as the one on creating, not a rate limit on callers. Overrule by dropping the column and
    leaving this path to the edge.
26. **"Check now" answers 200 only when PayMongo was asked and read; otherwise 409 or 503 with the
    reason.** A button that does nothing and looks done leaves an order taken as unpaid.
27. **county deletes no endpoint at PayMongo; the settings and the deploy note say which one may be
    deleted there** (the one in use is the one registered by the last connecting that succeeded, which
    after one that failed may not be the one registered last) **and what to do when the wrong one
    was.** Overrule by showing the end of the hook in the settings.
28. **The API writes its first log lines, through one class that takes only county's own ids, counts
    and a kind.** A person has to be told when PayMongo's answer is not understood and when the old
    sealing key may go, and county has no other channel to an operator. "src/main names no logger"
    becomes "one file does, and it can be handed no text". Overrule by a state the owner reads in the
    settings instead, which needs a column and a screen.
29. **The audit log says "Connected online payments", "Disconnected online payments" and "Online
    payments: none → test mode"** (3.9). The words are those of the settings section, and the mode is the
    one thing an entry keeps of an account. Overrule by giving the words.
30. **A test payment is shown on the owner's order only while its session is the order's newest.**
    Decided in the first review of PR B. Otherwise "a test payment came and nothing was recorded" stands
    for ever beside a real payment made later. Any later session ends it, also one that brought nothing:
    what is shown is what came of the last try, and the order's own status says that it is not paid.
    Overrule by keeping it until a later session brought a payment.
31. **The sessions of an order have an index in every state, made in `V33`.** Decided in the final review
    of PR B. Every opened order of the business reads its newest session, and the unique index holds only
    sessions being made or open: with 200,000 sessions of 20 businesses, an order with none cost 7,206
    pages, and 3 with the index. `V33` is not released, so it needs no `V34`. The cost is one more index
    to write for each session. Overrule by dropping it in a later migration.
32. **A check that leaves nothing awaited says "No online payment is awaited any more".** Decided in the
    build of PR C, and it overrules what row C-W3 had, "says nothing more". The line that the press was
    about is gone then, and without a word the member cannot tell whether PayMongo was asked (3.9). Of a
    test payment that came, the order itself says it. Overrule by saying nothing.

### 6.2 Only Jason (not delegated; nothing in the build waits for it)

- Open a PayMongo account and accept its terms. Test keys are enough to try 6.3; an Individual account
  has them.
- Make the Secret `county-payments` with a key of his own making, set `secrets.payments`, add the
  Cloudflare rule, and deploy.
- Merge ADR 0027 and the three pull requests.

### 6.3 Unproven until someone with an account tries it in test mode

That a webhook registered with a key signs in `te` for a test key and `li` for a live one; which of the
two event shapes is sent, and the names of a payment's fields inside a session; whether `/v2` honours
`Idempotency-Key`; whether a retry carries a new `t`; whether QR Ph is on for a new account and what a
session answers when it is not; what a read of a session looks like and how soon it shows a payment;
the statuses for a rejected key and a refused expiry; whether PayMongo accepts `send_email_receipt:
false` and a return address that is the same for success and cancel; that Cloudflare lets PayMongo's
calls through; that a regenerated key reads and expires the sessions made under the key before, and that
another account's key is answered 404 for them; that 409 and 429 mean what 3.2 takes them to mean;
what a repeat under the same `Idempotency-Key` is answered after a refusal; **whether `/v1` reads and
expires a session made by `/v2`**; that a read says literally `active` and `expired`, and a payment
`paid`; that PayMongo's dashboard shows when an endpoint was registered. If `/v1` does not know a `/v2`
session, or the words differ, Pay for a changed amount and a member's check answer 503 with a log line
until county's code is mended; a link's check answers the offer as before. No live session is released,
also not when the owner disconnects and connects again, so county makes no second session for an order
and nothing is charged twice. The deployment checks of the
chart are run by the session that publishes.

### 6.4 Open for Jason (does not block)

- Should the payer land on their order again, at the price of decision 6?
- Should GCash, Maya or cards be offered beside QR Ph, at their higher fee (5)?
- Should a reseller be able to pay a part (3), or the owner send a payment link (2)?
- Are refunds wanted before the first wholesaler goes live (18)?

## 7. Playbook row

`PI17 | Online payment links (parity increment 17): the owner connects a PayMongo account; a reseller
pays what an order owes by QR Ph from their order's page; the payment is written to the ledger | P1;
priority proposed, not set by Jason (accepted as parity increment 17 by ADR 0020) | planned; three pull
requests; needs ADR 0027 | PI16, ADR 0027`.
