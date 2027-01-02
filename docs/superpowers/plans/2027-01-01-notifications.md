# Plan: notifications

Date: 2027-01-01. Work item: `PI19`, parity increment 19 of
`county-architecture/design/2026-12-01-itemcount-parity-roadmap.md` (ADR 0020), roadmap row 19:
"In-app and email first; SMS second, without links" (M; "an ADR for SMS (PD8 decided)"). Governing:
ADR 0021 PD8 (accepted), 0022 (levels; the stored email), 0024 Decision 8 (staff are not bound to a
branch), 0027 Decisions 6, 8 and 9 (sealing, outbound calls, no scheduler), 0009 (expand-only), 0011
(deployment secrets), 0013 and 0015 (locks), 0004 (no realtime; live updates are increment 20).
Evidence, not instructions: `research/2027-01-01-notifications-research.md` in county-architecture.

**Written against `main` at `b1b1c35`** (migrations to V33; 55 `MEMBER` and 65 `OWNER` operations). The
code was read, not built. Corrected since for `main` at `09236f1`: Quarkus is 3.40.2.1 there, and online
payments (PI17, ADR 0027) are merged, so V32, V33 and that ADR are frozen. **Nothing was tried against Semaphore or an SMTP server, and nothing in this
plan needs an account, a key, a domain or a call**: every test runs on a fake of ours or on the
mailer's mock. Section 6.3 lists what stays unproven.

**This item needs ADR 0028 accepted before PR A merges.** The draft, status proposed, decided by Claude
under Jason's delegation of 2026-12-30, is `adr/0028-notifications.md` on branch `adr-0028` of
county-architecture. One ADR covers email and texts; its Part C is the ADR for SMS that ADR 0020 and
PD8 ask for. Where this plan and the ADR differ, the ADR is right.

**What the code says that the brief did not.**

- The playbook has no `PI19` row (and none for 18). PR A's docs commit adds it (section 7).
- Placing an order writes no `order_event`: only `OrderActions` does. `order_event` also has no quote,
  no delivery report and no payment, and a trigger makes it append-only. So the dashboard's list cannot
  be read from stored events; it is a table of its own (6.1, 2).
- `AGENTS.md` and ADR 0022 say the stored email is a description, read only to withdraw a removed
  member's invitations. Mailing it is a new use: ADR 0028, Decision 6, changes that sentence, and PR B
  changes the line of `AGENTS.md`.
- `NoLoggingTest` and ADR 0027 allow exactly one class that logs. PR B adds a second (ADR 0028, 24).
- `SecretResealing` reads `payment_connection` only. Without its twin a changed sealing key would
  strand every Semaphore key (3.6).
- The roadmap says "2 PRs". This plan has five, because the screens wait for the restyling.

**Five pull requests**, each leaving `main` working and each safe to release alone, in this order.

| PR | Branch | Scope | Migrations | Cycles |
|---|---|---|---|---|
| A | `pi19-notifications-a` | The events and a member's list, count and read mark, in the API | V34, V35 | about 12 |
| B | `pi19-notifications-b` | Email: the switch, the outbox, the timer, SMTP settings, in the API and the chart | V36 | about 16 |
| C | `pi19-notifications-c` | Texts: the Semaphore connection, a reseller's switch, sending, the owner's list, in the API | V37, V38, V39 | about 20 |
| D | `pi19-notifications-d` | Screens of A and B | none | about 5 |
| E | `pi19-notifications-e` | Screens of C | none | about 5 |

D is never released before B, E never before C. D and E touch the shell, Settings and the reseller's
row, which are being restyled: build them last, on `main` as it then is.

## 1. Scope and non-goals

In scope, from the roadmap row and PD8:

- "In-app": a list in the dashboard of what the other side did, unread until a member marks it, read
  by the existing 30 second poll.
- "email first": a member may have those events mailed to the address of their own Google account.
- "SMS second, without links": "A wholesaler turns it on by connecting their own Semaphore account";
  "Each reseller has an on/off switch, off until the wholesaler turns it on ... county records who
  changed it and when"; "Texts are about that reseller's own orders and nothing else"; "A text never
  contains a link, a token or a shortened URL"; "Texts go out only between 07:00 and 21:00 Manila
  time".
- The PI17 row of `docs/agent-playbook.md` and the Payments row of `docs/gap-analysis-vs-itemcount.md`
  say PR C is under review; it is merged as county #74. Fixed in PR A's docs commit.

Non-goals (YAGNI): live updates, push or a stream (increment 20); a notification for what a member did;
for a quote sent or cancelled, a report resolved, a payment recorded by hand, low stock, an expiring
lot or a purchase order; a switch for each kind; a digest; an email address that is typed; email to
resellers or suppliers; mailing a staff invitation (ADR 0022 allows it; ADR 0028 does not build it);
HTML mail; one-click unsubscribe; a named email provider or its HTTP API; texts to members; texts for a
placement, a delivery or a payment; promotion of any kind; reading a text's status or the account's
credit; retrying a text; a second gateway or an abstraction over gateways; a sender name or key for
each branch; switching texts off when a mobile number is edited; deleting old rows; an operation under
a reseller's link; `quarkus-scheduler`; rate limiting in the API; feature flags.

## 2. Threat model

**Assets.** A member's email address; a reseller's mobile number and order link; the wholesaler's
Semaphore key and the credit it spends; the deployment's SMTP password and sealing key; a business's
events.

**Actors.** Owner; staff member; removed staff member; reseller holding a link; anonymous caller;
owner or staff of another tenant; the SMTP server and Semaphore, which are slow, down or unclear.

**Entry points.** A: `GET /notifications`, `GET /notifications/count`, `POST /notifications/read`, and
the six existing actions that now write a row. B: `GET` and `PUT /notifications/settings`, the timer,
SMTP. C: `GET`, `PUT`, `DELETE /settings/sms`, `POST /resellers/{id}/sms/start` and `/stop`,
`GET /sms-messages`, the timer, county's two calls to Semaphore. The deployment's settings.

| # | Abuse case | Control | Tests |
|---|---|---|---|
| T1 | Another tenant's member reads, counts or marks this tenant's notifications, or uses its cursor or an id of its rows | Tenant from the credential; no operation takes a tenant or a row's id but `upTo`, which is cut to the caller's own newest row; a cursor is an id filtered by tenant | A-I1 |
| T2 | Another tenant reads the connection or the texts, or switches a reseller of this one | The same; 404 for the reseller | C-I1 |
| T3 | An event of tenant B mails or texts someone of tenant A | Recipients are read by the row's `tenant_id`; composite keys keep a row in its tenant | A-S1, B-I1, C-I1 |
| T4 | A reseller makes email without end by placing and cancelling | The first 10 events of a reseller in a Manila day make email, judged from the rows committed when the round looks, so one that commits late can make it one more (decision 23); the rest are in the list only. Requests are the edge's to limit. Seeing to its events holds up nobody else's: a round sees to all that wait, 1,000 at most, and only the sending is bounded by 20 (the review of B found both bounded by 20: 200 events of one link held up the email of every business for ten rounds). Its emails can still go before a later one of another business, because all share the 20 of a round, oldest first. That delay is bounded: in a day, 10 events times the members with email on, so 100 emails or five rounds with ten such members, which is minutes against the 24 hours an email is tried (decision 25). The 10 are for each reseller and not for the business: a business with many links is bounded only by 10 times its links times its members with email on, and all businesses share the quota of the one mail provider. A limit for each business is a work item of its own (SF8), before email is set up where strangers can sign up: `2027-01-02-email-limit-per-business.md` | B-L1, B-L2 |
| T5 | A reseller makes the wholesaler pay for texts | No action of a link queues a text: only a member's confirm and a member's cancel do. The first 6 texts of a reseller in a Manila day go. What one business has waiting, or twenty have, holds up nobody else's for long: a round takes one text of each in turn, and the business whose last turn is longest ago is first (decision 26, the review of C: by what waited longest, twenty sign-ups with long queues delayed every other business by an hour or more). When N businesses wait, each has a turn within N / 20 rounds. What is left: new sign-ups go first, once each, and all businesses share 20 texts a round | C-Q1, C-O5, C-O7 |
| T6 | A reseller's name or note carries CR LF and a header, markup, or an address, into a mail | A mail is built from a kind, numbers, a date and the deployment's own address: no typed text. Plain text only. One recipient, whose stored address must have one `@`, no space and no control character | B-D1, B-N1, B-A1, B-A2 |
| T7 | A business's name reads as a domain or a link in a text, is not GSM 7, starts with "TEST", or makes the text two credits | `SmsText` keeps letters, digits, spaces and `& ' -` of the name, 30 at most; every text begins with "Order"; the finished text is refused unless it is GSM 7, at most 160 long and free of anything shaped like an address | C-D1, C-O3 |
| T8 | A mobile number, a member's address or an order link in a log, an error or an answer | The tables hold ids; no view of a text has the number or the words; the two classes that log take numbers and enums; failures of a call carry a kind only; the mock mailer's own log is silenced | B-G1, C-L1, C-X1 |
| T9 | A removed staff member keeps getting mail; one who joins again gets it unasked | Recipients are read when a message is sent, and again before each try: a member now, whose switch was set after they last joined. A try that was given up is hung up on, so it goes to nobody later | B-F2, B-F3, B-R4 |
| T10 | A staff member connects Semaphore, reads the connection or the texts, or turns a reseller's texts on | `@Requires(OWNER)`: 403 before the body is read. Stop is `MEMBER` by decision (6.1, 17) | C-Z1 |
| T11 | A member sets another member's email switch, or mail goes to a typed address | The switch has no user in its request; the address is the caller's stored one | B-P1, B-I1 |
| T12 | A removed staff member, a link's token as bearer, or no credential, on any new operation | 404, 401, 401 | A-Z1, B-Z1, C-Z1 |
| T13 | The Semaphore key is returned, audited, logged, or read from a failure | `Secret`; sealed before it is stored, for its own row; in no view, result or audit change; `SemaphoreFailure` holds a kind, never an address, a body or a cause. Only the read at connecting has the key in its address | C-S1, C-X1, C-N1 |
| T14 | A sealed key copied to another row or tenant; a sealing key changed | Authenticated with the tenant, the row's `ref` and the purpose; the start seals `sms_connection` again too | C-S1 |
| T15 | A bad key or sender name: blank, too long, other characters, one Semaphore does not accept | 422 on `apiKey` or `senderName`, which repeats nothing; nothing stored | C-V1, C-C1 |
| T16 | A message goes out for an event whose transaction rolled back | The row is written by the event's own transaction, with no commit of its own; only the timer sends | A-T1, A-X1 |
| T17 | A replay of a placement, an acceptance or a report makes a second notification | The replay path returns before the writer | A-E7 |
| T18 | Two replicas, or two rounds at once, send one message twice | A row is claimed with `FOR UPDATE SKIP LOCKED` and marked in a transaction of its own before the call | B-C1, C-O6 |
| T19 | A crash between the call and the record; an answer that is unclear | Email: begun again after 10 minutes, so it may double. Text: never begun again; it reads "not known". Only a 2xx with an id and the status queued, pending or sent is "sent"; failed or refunded is "failed", and any other word reads "not known" | B-R2, C-O4, C-N1 |
| T20 | The provider is slow or down and an order waits or fails | No request calls a provider but connecting. A deadline on the whole exchange, which ends it: the connection is closed and nothing stays queued; no class that calls out has a transaction; a failed round leaves the API serving | B-R1, B-R3, B-R4, B-X1, C-X1, B-K1 |
| T21 | A text at night, very late, or of an order that changed meanwhile; to a reseller switched off or blocked since; after disconnecting | Held until 07:00; dropped 18 hours after its event; every condition is read again as it is claimed | C-O2, C-O3 |
| T22 | county is made to call another host | Both hosts are configuration with a fixed default; no redirect is followed | C-N1 |
| T23 | No SMTP settings; no sealing key | Email: `emailAvailable: false`, the switch refuses 503, nothing is queued. Texts: `available: false`, `PUT` refuses 503 | B-U1, C-U1 |
| T24 | A mail without TLS; an SMTP password in the repository or a value of the chart | `MailServer` requires STARTTLS in code, and a certificate of this host that the machine trusts: else neither the login nor an address is told; the chart names a Secret made outside it | B-R1, B-T1, B-H1 |
| T25 | The release before runs on the new schema, or a migration deadlocks with a request | Expand-only; each file names one busy table | A-M1, B-M1, C-M1 |
| T26 | Old events are mailed when B is first released, or when SMTP is first set | An event older than 24 hours makes no email; without SMTP a row is closed unsent | B-U1, B-R1 |

## 3. Design

### 3.1 Rules (`domain`, pure)

- `NotificationRules` (A): `enum Kind implements Wire { ORDER_PLACED, ORDER_CANCELLED, QUOTE_ACCEPTED,
  QUOTE_DECLINED, DISCREPANCY_REPORTED, PAID_ONLINE }`; `SHOWN` 30 days; `UNREAD_MOST` 100.
  B adds `EMAIL_EVENTS_A_DAY` 10; `EMAIL_WORTH` 24 hours; `EMAIL_STALE` 10 minutes; `MAIL_DEADLINE`
  10 seconds; `ROUND` 20 emails; `EVENTS_A_ROUND` 1,000; `retryAfter(tries)`: 1, 5, 25 minutes, then 2 hours; `enum EmailState
  { PENDING, SENDING, SENT, SKIPPED }`; `mailable(address)`, which besides spaces, control characters
  and a second `@` refuses `<>(),;:"[]\`: the mailer reads "name <address>" as two things.
- `NotificationRecords` (A): `Notification(id, kind, at, orderId, orderNumber, quoteId, quoteNumber,
  resellerId, resellerName, branchId, unread)`; `Unread(count)`; B: `Setting(email, emailAvailable)`.
- `NotificationLetters` (B): `letter(kind, number, deliveryDate, id, publicUrl)` → `Letter(subject,
  text)`. The number and the id are the quote's for the two answers to a quote, and else the order's. Six constant sentences, e.g. subject "New order 12", text "A reseller placed order 12, for
  delivery on 2027-01-05." then the dashboard's address of the order or quote, then "You get this
  because email is on for you in county. Turn it off: <publicUrl>/notifications". Nothing else varies.
- `SmsRules` (C; `ROUND` 20 as well, `SEEN_TO_A_ROUND` 1,000): `enum Kind { CONFIRMED, CANCELLED }`; `enum State { PENDING, SENDING, SENT, FAILED,
  UNKNOWN, SKIPPED }`; `enum Reason { SWITCHED_OFF, BLOCKED, NOT_CONNECTED, OVERTAKEN, EXPIRED, LIMIT,
  NO_NUMBER, REFUSED_TEXT }`; open from 07:00, closed from 21:00, Manila; `dueAt(at)`; `WORTH` 18
  hours; `A_DAY` 6; `KEY` `[A-Za-z0-9]{8,100}`; `SENDER` `[A-Za-z0-9]{1,11}`; `DEADLINE` 8 seconds;
  `ANSWER_MAX` 65,536; `number(stored)`: `+639XXXXXXXXX` → `639XXXXXXXXX`, else none.
- `SmsText` (C): `confirmed(business, orderNumber, deliveryDate, total)` → "Order 12 from Rosa's
  Bakery is confirmed for delivery on Tue, Jan 5. Total P1,200.00."; `cancelled(business, orderNumber)`
  → "Order 12 from Rosa's Bakery was cancelled by the supplier."; `name(business)`: the kept
  characters (letters that GSM 7 has, such as the ñ, digits, spaces and `& ' -`, without "www"), runs of
  space made one, 30 at most, "your supplier" when nothing is left;
  `sendable(text)`: GSM 7 basic set, 160 at most, no `[A-Za-z]\.[A-Za-z]`, no `//`, no `www`, no `@`,
  not starting with "test" in any case.
- `Audit.Action` (C): `SMS_CONNECTED`, `SMS_DISCONNECTED` (settings), `RESELLER_SMS_STARTED`,
  `RESELLER_SMS_STOPPED` (resellers). The changes name the sender name and nothing of the key.

### 3.2 Schema

Six files, each its own transaction and each naming one busy table, so that none holds one while it
waits for another (SF5; V32 and V33 are split for the same reason). All are expand-only and write no
row. Each header says what it locks and why. Read from the code, not run: the `M` tests hold each
file's locks against a placement, an acceptance, a decline, a confirm and a first sign-in, and the
builder changes a file if its test says so.

- **A, `V34__notifications.sql`.** `notification (id, tenant_id, branch_id, reseller_id, kind
  VARCHAR(24) CHECK (one of the six), order_id NULL, quote_id NULL, at, dispatched_at NULL, UNIQUE
  (tenant_id, id), FOREIGN KEY (tenant_id, reseller_id, order_id) → sales_order, CHECK (which of the
  two ids each kind has))`; an index on `(id) WHERE dispatched_at IS NULL`. The unique key is also the
  index the list is read by. `branch_id` has no key to `branch`, unlike on every other table that has
  one: it is copied from the order, or from the reseller of a declined quote, in the same transaction,
  and each of those has its key; a key here would have V34 take one table more.
  `notification_read (tenant_id, user_id, read_to BIGINT, PRIMARY KEY (tenant_id, user_id))`, with no
  key to another table: it is an id and a number. `dispatched_at` is B's mark; A writes it never and
  does not map it. `BranchStructureTest` names every entity at a branch, so it gains `Notification`.
- **A, `V35__notification_quotes.sql`.** `FOREIGN KEY (tenant_id, quote_id) → quote`.
- **B, `V36__notification_emails.sql`.** `notification_setting (tenant_id, user_id, email BOOLEAN,
  changed_at, PRIMARY KEY (tenant_id, user_id))`; `email_delivery (id, tenant_id, notification_id,
  user_id, state VARCHAR(8) CHECK, tries INT, not_before, claimed_at NULL, closed_at NULL, UNIQUE
  (notification_id, user_id), FOREIGN KEY (tenant_id, notification_id) → notification, CHECK (closed
  exactly when sent or skipped))`, with an index on `(not_before, id) WHERE closed_at IS NULL`, which
  is what a round looks through every 30 seconds. Neither holds an address. They name `notification`, which only this item writes.
- **C, `V37__sms_connections.sql`.** `sms_connection (id, tenant_id → business, ref VARCHAR(22) UNIQUE,
  key_sealed TEXT NULL, sender_name VARCHAR(11) NULL, connected_at, ended_at NULL, CHECK ((ended_at IS
  NULL) = (key_sealed IS NOT NULL)))`; a unique index on `(tenant_id) WHERE ended_at IS NULL`. As V32.
- **C, `V38__reseller_sms.sql`.** `ALTER TABLE reseller ADD COLUMN sms BOOLEAN NOT NULL DEFAULT
  false`. Alone in its file: it takes `reseller` for itself. The release before inserts without it.
- **C, `V39__sms_messages.sql`.** `sms_message (id, tenant_id, reseller_id, order_id, kind VARCHAR(9)
  CHECK, state VARCHAR(8) CHECK, reason VARCHAR(13) NULL CHECK, at, not_before, claimed_at NULL,
  provider_ref VARCHAR(40) NULL, UNIQUE (tenant_id, id), FOREIGN KEY (tenant_id, reseller_id,
  order_id) → sales_order, CHECK (a reason exactly when skipped))`; an index on `(tenant_id, not_before,
  id) WHERE state = 'pending'`, by which a round takes the next of a business, on `(tenant_id, claimed_at)
  WHERE claimed_at IS NOT NULL`, by which it finds the last turn of one, and on `(reseller_id, at)`, by
  which the texts of a day are counted. `claimed_at` is also set when a text is closed unsent. The unique key
  is the index the list is read by. It holds no number and no words.

### 3.3 PR A: events and the list (`persistence`, `api`)

- `Notices` (new): one method for each kind, `placed`, `cancelled`, `accepted`, `declined`, `reported`,
  `paidOnline`. Each inserts one row from the entities the caller holds and the time the caller read.
  No `@Transactional`, no lock, no read, no collaborator.
- Call sites, one line and one injected field each: `Orders.place` (not on a replay);
  `OrderActions.cancelByReseller`; `Discrepancies.fileByReseller` (not on a replay);
  `OnlineArrivals.arrived` (live, when it wrote the payment); and the reseller's two answers to a
  quote, accept (not on a replay; one row, `QUOTE_ACCEPTED`, with the order) and decline.
- A declined quote has no order and a quote no branch, so its row names the branch its reseller orders
  from at that moment.
- **Split instead of grown:** `Quotes` (332 lines) loses `accept`, `decline` and `Acceptance` to a new
  `QuoteAnswers`, in a `refactor:` commit before the first cycle that touches them; its tests do not
  change. `Views` (926), `Results` (653) and `Inputs` (556) get nothing: the new records are in
  `NotificationRecords`, `NotificationViews`, `NotificationInputs` and their `Sms` twins.
  `Discrepancies` (333) gains three lines, the field and the call, which a replay of a report skips;
  filing and resolving share its private helpers, and taking them apart is not this item.
- `NotificationLists`: `page(subject, after, limit)`, newest first by id, within `SHOWN` of the clock,
  joined to the order, the quote and the reseller inside the tenant; `unread(subject)`: rows above the
  caller's mark within `SHOWN`, counted to `UNREAD_MOST`. `Paging.NotificationKey(id)`; `Cursors`
  gains its codec.
- `NotificationMarks.read(subject, upTo)`: one parameterised upsert, `read_to = GREATEST(read_to,
  LEAST(upTo, the tenant's newest id))`. Safe to send again, so it takes no idempotency key.
- `OwnerNotificationResource` (new), all `MEMBER`: `GET /notifications?limit=&after=` →
  `NotificationPageView`; `GET /notifications/count` → `{unread}`; `POST /notifications/read {upTo}`
  → 204. `AuditTable`: the mark is not recorded, "a member's own mark".

### 3.4 PR B: email

- `mail` (new package; imports `domain` only; `PackageDependencyTest` gains its row; only
  `persistence` imports it). `Mailbox`: `available()` is whether `county.mail.from` is set; `send(to,
  letter)` builds one plain-text mail for one recipient; any failure is `MailFailure`, which holds
  nothing. It is the only code that names `io.quarkus.mailer`, whose mock takes the emails of dev mode
  and the tests (`quarkus.mailer.mock`).
- `MailServer` (package-private, in `mail`; changed by the review of B, decision 24) sends the email
  over a connection of its own with the client that `quarkus-mailer` brings, and is the only other code
  that names it. The client is made in a verticle, which is undeployed when the server took the email or
  `MAIL_DEADLINE` is over: Vert.x then closes what the verticle opened. Quarkus's own client has no
  setting for a deadline or an idle timeout, and giving up on it ended only the waiting. STARTTLS is
  `REQUIRED`. No algorithm is set for the host's name and no configuration is used for two clients:
  `vertx-mail-client` 4.5.38 checks the name unless one is set, and sets one in what it is given.
- **New runtime dependency: `io.quarkus:quarkus-mailer`**, version from the platform BOM already
  pinned (3.40.2.1). **`io.vertx:vertx-mail-client` is forced to 4.5.38** in the resolution strategy:
  the platform brings 4.5.36, which has CVE-2026-140858 (6.3, 2), and `enforcedPlatform` wins over a
  plain dependency. The line's comment says to drop it once the platform has 4.5.38 or later, and the
  PR shows the resolved version. Why the mailer: the JDK has no SMTP client, a hand-written one would be security code of our
  own, and a provider's HTTP API binds county to a provider that only Jason can choose. The PR's text
  says so and records the advisory check of it and of `vertx-mail-client` (6.3).
- `application.properties`: `county.mail.from=${COUNTY_MAIL_FROM:}`; `quarkus.mailer.from` the same;
  host, port, username and password from `COUNTY_MAIL_*`; `quarkus.mailer.mock` true in dev mode and
  the tests and false elsewhere; the
  logger "quarkus-mailer" off, so that neither the mock nor the mailer prints an address;
  `county.dispatch.every=30S`, and empty in `%test`, which is off.
- `NotificationSettings`: `of(subject)`, `set(subject, email)`; turning on without SMTP is
  `Refusal.unavailable`. `changed_at` is written on every set. It is on for whom a round would mail, by
  the same query (`NotificationSetting`), so who joined again reads that it is off.
- The round, four classes, none growing another:
  - `EmailFanOut.next()` (`@Transactional`): takes the oldest row with `dispatched_at IS NULL` by
    `FOR UPDATE SKIP LOCKED`; when SMTP is set, the event is younger than `EMAIL_WORTH` and fewer than
    `EMAIL_EVENTS_A_DAY` rows of its reseller precede it in its Manila day (by id, among those
    committed when it looks: a row that commits late can make it one more, which the constant says),
    inserts a `pending`
    delivery for each recipient; sets `dispatched_at`. Recipients: the owner, and each `staff_member`,
    whose setting is on and, for staff, `changed_at >= joined_at`.
  - `EmailOutbox` (`@Transactional` each, and each reads the clock): `claim()` takes a delivery that is `pending` and due, or
    `sending` for longer than `EMAIL_STALE`, by `FOR UPDATE SKIP LOCKED`; closes it `skipped` when the
    user is no longer such a recipient, the address is not `mailable` or the event is too old; else
    marks it `sending` and returns the address and the letter's facts. `sent(id)`; `failed(id)`
    sets `pending`, `tries + 1` and `not_before`.
  - `EmailRound.run()`: no transaction. Fan-outs until no event waits, `EVENTS_A_ROUND` at most, then up
    to `ROUND` claims, each sent through `Mailbox` and recorded. Returns how many failed.
  - `DispatchTimer`: observes `StartupEvent`; one daemon thread of a `ScheduledExecutorService` runs
    each round with a fixed delay of `county.dispatch.every`, catches everything, and tells
    `DispatchLog` when a round failed or left messages unsent; stops on `ShutdownEvent`, after ten
    seconds at most for the round in hand (since C the longer of `MAIL_DEADLINE` and `SmsRules.DEADLINE`). It reads no clock. Tests call the rounds themselves.
- `DispatchLog` (new, the second class that logs): `unsent(Channel, int)`, `broke(Channel)`.
  `NoLoggingTest` lists two files and holds both to numbers and enums.
- `OwnerNotificationResource` gains `GET` and `PUT /notifications/settings` (`MEMBER`), answering
  `{email, emailAvailable}`. `AuditTable`: not recorded, "a member's own preference".
- Chart: `secrets.mail` names a Secret with `host`, `port`, `username`, `password`, `from`; empty by
  default, and then no variable is rendered. `deploy/README.md` says what Jason sets up (6.2).

### 3.5 PR C: texts

- `outbound` (new package): `BoundedBody` moves here from `paymongo` and becomes public, in a
  `refactor:` commit; both clients use it. The few lines of the deadline are written a second time
  and are abstracted on a third.
- `semaphore` (new package; imports `domain` and `outbound` only). `SemaphoreClient`, built as
  `PayMongoClient` is: no redirect, 3 s to connect, `DEADLINE` on the whole exchange, `ANSWER_MAX`.
  `account(key)` (`GET /api/v4/account?apikey=`) → accepted, or `SemaphoreFailure` of kind
  `KEY_REFUSED` (401, 403, or a 200 with no numeric `account_id`) or `UNAVAILABLE` (all else).
  `send(key, sender, number, text)` (`POST /api/v4/messages`, a form body; `sendername` only when one
  is stored) → `Outcome(SENT, ref)` for a 2xx whose first object has a `message_id` of digits and a
  status, in any case, of queued, pending or sent; `FAILED` for failed or refunded; `UNKNOWN` for
  everything else, a refused connection and every status that is not 2xx included. Nothing else of the answer is read.
  `county.semaphore.api-url`, default `https://api.semaphore.co`; `%test` a closed port.
- `SmsConnections` (no transaction): the form of the key and the sender name, then `account(key)`,
  then `SmsConnectionStore.connected` under the business, for writing, as `OnlineConnectionStore` does:
  it ends the row in use, erasing its key, and adds one with a new `ref`. `disconnect`. `status(subject)`
  → `Connection(available, connected, senderName, connectedAt)`, not connected also when the stored key
  does not open. Every `PUT` reads the account.
- `SecretBox.Purpose` gains `SMS`; the place is the tenant, the `ref` and that purpose.
  `SmsResealing` (new) does for `sms_connection` what `SecretResealing` does for `payment_connection`,
  and `SecretRotation` adds the two counts.
- `ResellerTexts`: `start(subject, id)`, `stop(subject, id)`: the reseller for writing, the flag, the
  audit entry; one already so changes and records nothing. `Results.Reseller` and `ResellerView` gain
  `sms` (one field each; the lists that build them read it).
- `SmsQueue`: `confirmed(order)`, `cancelled(order)`: when the order's reseller has `sms` and
  the business has a connection, inserts a `pending` row with `not_before = dueAt(at)`, where `at` is
  the order's own time of it. One read by key, no lock. Called by `OrderActions.confirm` and `cancelByOwner`, one line each.
- `SmsOutbox` (`@Transactional` each, and each reads the clock): `waiting()` names the businesses with a
  due text, the one whose last turn is longest ago first, and before it one that never had any; `claim(tenant)` takes a due `pending` row of one by
  `FOR UPDATE SKIP LOCKED`. When the window is closed it takes none and changes nothing. It closes the row
  `skipped` with its reason when: the event is older than `WORTH`; the reseller is off or blocked; no
  connection, or its key does not open; a confirmed order is no longer confirmed; `A_DAY` rows of the
  reseller precede it in its Manila day; the stored number has no form; the text is not `sendable`.
  The reasons are `SmsDue`, a rule of `domain`.
  Else it marks the row `sending` and returns the key, the sender name, the number and the text.
  `record(id, outcome)` writes `sent` with the id, `failed` or `unknown`. Nothing takes a `sending`
  row again.
- `SmsRound.run()`: no transaction; up to `ROUND` texts sent and `SEEN_TO_A_ROUND` seen to, one of each
  business in turn (decision 26).
  `DispatchTimer` runs it on a thread of its own, so a dead SMTP server does not hold a text.
- `SmsLists.page(subject, after, limit)`: newest first; a row `sending` reads as unknown. States on
  the wire: `waiting`, `sent`, `failed`, `unknown`, `not_sent` with its reason.
- `OwnerSmsResource` (new): `GET`, `PUT {apiKey, senderName?}`, `DELETE /settings/sms` and
  `GET /sms-messages?limit=&after=` (`OWNER`); `POST /resellers/{id}/sms/start` (`OWNER`) and
  `/stop` (`MEMBER`). `SmsViews`, `SmsInputs` (`apiKey` through `SecretDeserializer`).

### 3.6 Locks (`api/README.md`; ADR 0028, Consequences)

No canonical lock is added to any order path: an event's transaction gains one insert, and a confirm
or a cancel one read by key and one insert, after its last lock. `ResellerTexts` takes the reseller
alone; `SmsConnectionStore` and `SmsResealing` the business alone. The lock note gains target 6:
`notification`, `email_delivery` and `sms_message` are taken only by the rounds, one row at a time,
as the only lock of their transaction, with `SKIP LOCKED`: nothing waits for one. No lock and no
transaction is held during a call to SMTP or Semaphore.

### 3.7 OpenAPI, pinned tables and counts

`contract/openapi.yaml` changes in A, B and C; B's has the 503 of `PUT /notifications/settings`. `AccessTable`: A adds 3 `MEMBER` (58); B adds 2 (60); C
adds 1 `MEMBER` and 5 `OWNER` (61 and 70). `AuditTable`: two rows with a reason (A, B); four with
their actions (C). `AGENTS.md`: B rewrites the sentence on the stored email and on the one logger.
`ReportWordingTest` covers the new sources: no mail or text says "invoice" or "receipt".

### 3.8 Web (D and E; logic in `web/lib`, pages only wire and render)

- D: `lib/dashboard/notifications.ts`: the sentence and the address for each kind, "99+", the newest
  id to mark, the switch's states. `notifications/page.tsx`: the list by `useLoad` and `load-more`,
  "Mark all as read", and "Email me" with the address from `GET /me` or "Email is not set up on this
  server". The shell gains one link with the count, read in the poll it already has.
  `web/e2e/fake-notifications.mjs`; `web/e2e-real/notifications.spec.ts`, which has no SMTP and so
  sees "not set up".
- E: `lib/dashboard/sms.ts`: the form's checks, what each state and reason says. "Text messages" on
  Settings (owner): connect, replace, disconnect, and the list. A reseller's row: "Texts on" for the
  owner, "Stop texts" for every member. `web/e2e/fake-sms.mjs`; `web/e2e-real/semaphore-fake.mjs` and
  `sms.spec.ts`.
- Names typed by a reseller are rendered as text by React; no `dangerouslySetInnerHTML`.

### 3.9 Version skew, rollback and release order

The ADR, then A, B, C, D, E. After a rollback the release before ignores the new tables and column;
rows written meanwhile wait, and T26 bounds what is then sent. A's pods beside B's:
A's rows have no `dispatched_at` and B's round takes them. SMTP settings may be given to the
deployment at any release from B on, and a Semaphore key typed from C on.

## 4. Test list

`ApiTest` classes are `@QuarkusTest` against Postgres with `TestClock`; `FakeSemaphore` is a server of
ours as `FakePayMongo` is; email uses the mailer's `MockMailbox`. Each entry fails first on its
assertion, against a stub that throws `UnsupportedOperationException` or returns nothing; where it
fails otherwise, the entry says so. An isolation (`I`), access (`Z`) or input (`V`) entry is written
in the `test:` commit of each operation it is about, so it fails with that operation's own test;
section 5 names the cycle in which the last of it lands.

### PR A

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| A-R1 | The six kinds, their wire names, and 30 days back from a clock | `NotificationRulesTest` | the enum has no values |
| A-M1 | V34 and V35 add, change no older row, and the release before still places, accepts and confirms; each file waits for, and does not deadlock with, a placement, an acceptance, a decline and a confirm | `NotificationMigrationTest` | no file |
| A-S1 | The schema refuses an unknown kind, a kind with the wrong ids, and another tenant's order or quote | `NotificationSchemaTest` | no table |
| A-E1 | A placement through a link writes one `order_placed` with the order, reseller and branch | `NotificationEventApiTest` | the list is empty |
| A-E2 | A reseller's cancel writes `order_cancelled` | same | empty |
| A-E3 | An acceptance writes one row, `quote_accepted`, with quote and order | same | empty |
| A-E4 | A decline writes `quote_declined` | same | empty |
| A-E5 | A reseller's report writes `discrepancy_reported` | same | empty |
| A-E6 | A live online payment writes `paid_online` | same | empty |
| A-E7 | Nothing is written by: a member's confirm, cancel, deliver or report; a replay of a placement, an acceptance or a report; a refused placement; a test-mode payment | `NotificationSilenceApiTest` | passes at once against the stubs; it is committed with A-E1 and pins each later cycle |
| A-E8 | Telling waits for none of the locks an order path takes, held by another transaction, and what was told holds none of them up | `NotificationLockTest` | passes at once: a guard, which fails with `FOR UPDATE` in the place of `FOR NO KEY UPDATE` |
| A-T1 | A row written in a transaction that rolls back is gone | `NotificationRollbackTest` | stub |
| A-L1 | The list: newest first, number, reseller's name, branch, `unread`; a second page by cursor; nothing older than 30 days | `NotificationListApiTest` | 404: no operation |
| A-L2 | The count, and 100 for more | same | 404 |
| A-K1 | Marking up to an id makes those read; a lower id afterwards changes nothing; an id above the newest marks only what exists | `NotificationReadApiTest` | 404 |
| A-V1 | `upTo` missing, 0, negative, not a number: 422 on `upTo`; an empty body 422 on `body`; a body that is no object, or an `upTo` too large to be read: 400, no field; `limit` and `after` as every list | `NotificationInputApiTest` | 404 |
| A-I1 | Tenant B lists none of A's, counts 0, and its mark, with A's id or A's cursor, changes nothing of A; a mark B's member made at A reads nothing of B (guard) | `NotificationIsolationTest` | 404 |
| A-Z1 | Staff may call all three; removed staff 404, also once the filter let them in, and no mark stored; a link's token 401; none 401; `AccessTable` and `AuditTable` have the rows | `StaffAccessApiTest`, `AuditCoverageTest` | the tables lack the rows |
| A-X1 | `Notices` has no `@Transactional`, no lock mode and no injected field | `NotificationStructureTest` | passes at once: a guard, which fails once `placed` has the annotation or a field is injected |

### PR B

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| B-D1 | Each kind's subject and text, exactly; no CR or LF in a subject; only the number, date, id and address vary | `NotificationLettersTest` | stub |
| B-M1 | V36 adds; the release before still writes events | `NotificationMigrationTest` | no file |
| B-P1 | Off at first; `PUT` turns it on for the caller only; `GET` says so | `NotificationSettingApiTest` | 404 |
| B-V1 | `email` missing or not a boolean: 422 on `email` | same | 404 |
| B-U1 | Without SMTP: `emailAvailable` false, `PUT true` 503, a round closes the event with no delivery | `EmailUnavailableApiTest` | 404 |
| B-F1 | With the switch on, a round sends the owner and a staff member one mail each, to their stored address, with the letter of B-D1; a member with it off gets none | `EmailRoundApiTest` | the mailbox is empty |
| B-F2 | A removed staff member gets none; one who joined again with the old setting gets none until they set it again | same | a mail is there |
| B-F3 | Removed between the fan-out and the sending: `skipped`, nothing sent | same | a mail is there |
| B-A1 | A stored address that is null, has a space, two `@` or a line break: `skipped`, and never handed to the mailer; `From` is the configured address and nothing else | same, `NotificationRulesTest` | stub |
| B-N1 | A reseller named `Rosa\r\nBcc: x@example.com` with a note of markup: the mail has one recipient, no such header, and neither text | same | passes once B-F1 is green; it is the pin of T6 and is committed with B-F1's test |
| B-L1 | The 11th event of a reseller in a Manila day makes no mail; the first after midnight Manila does | `EmailLimitApiTest` | a mail is there |
| B-R1 | SMTP refuses, says nothing or has no TLS: the delivery stays `pending` with one more try and the wait of `retryAfter`, and a server without TLS is told nothing; an event older than 24 hours is closed unsent | `EmailFailureApiTest` (profile: `FakeSmtp` on a port of ours, no mock), `EmailRoundApiTest` | the mailer's own exception leaves the round |
| B-R3 | After more silent sends than a pool holds, the next email reaches a server that is well again, and no connection is left | `EmailFailureApiTest` | the next email does not go |
| B-R4 | A send that was given up, to a server that answers each time within the deadline and not in all, is never delivered later; its members, one removed and one with email off since, get nothing | same | the email arrives |
| B-T1 | An email goes over STARTTLS, with the login only then; a trusted certificate of another host, and one of this host from nobody trusted, get neither login nor address, the first time and the second | same (key stores made by the JDK's keytool for each run) | passes at once: guards, which fail once every certificate is trusted or an algorithm is set for the host's name |
| B-A2 | The mailbox takes no address with a line break, and tells nobody | same | passes at once: a guard, which fails with the constructor of `MailMessage` that checks nothing |
| B-L2 | Many events of one reseller wait, then one of another business: one round mails the other business; a round sees to 1,000 events and leaves the next | `EmailLimitApiTest`, `EmailUnavailableApiTest` | the other business has no email |
| B-R2 | A delivery left `sending` 11 minutes ago is sent; one left 9 minutes ago is not | `EmailRoundApiTest` | stub |
| B-C1 | Two rounds at once over one event: one mail for each recipient | `EmailConcurrencyTest` | two mails |
| B-I1 | An event of tenant B mails no member of A; the switch has no way to name another user | `NotificationIsolationTest` | passes at once: a guard, which fails once the query drops the tenant of the membership |
| B-Z1 | Staff may call both; removed 404; link 401; none 401; the tables have the rows | `StaffAccessApiTest`, `AuditCoverageTest` | rows missing |
| B-G1 | Two files log, both take numbers and enums only; a round over a failing server writes one line with a count; no record of any logger holds the address or the reseller's name | `NoLoggingTest`, `DispatchLogTest`, `PersonalDataLoggingTest` (the mock), `EmailFailureApiTest` (the mailer) | one file is listed |
| B-K1 | The timer runs a round again after one that threw, and not after shutdown; the application starts it | `DispatchTimerTest`, `DispatchTimerApiTest` (profile: on) | stub |
| B-X1 | No round and no `Mailbox` has `@Transactional`; `mail` imports `domain` only; only `persistence` imports `mail`; only `Mailbox` and `MailServer` name the mailer | `NotificationStructureTest`, `PackageDependencyTest` | passes at once: guards, which fail once a round has the annotation or another class names the mailer |
| B-H1 | `secrets.mail` renders the five variables from the Secret; empty renders none | `deploy/tests/test_chart.py` | not rendered |

### PR C

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| C-D1 | Both texts, exactly; the name cut (`rosa.ph`, `a/b`, `x@y`, an emoji, "₱", 80 letters); 160 at most for the largest number, amount and name; a name "TEST" does not start the text; `sendable` refuses each shape | `SmsTextTest` | stub |
| C-D2 | 06:59 closed, 07:00 open, 20:59 open, 21:00 closed; `dueAt`; the key's and the sender's form; `number` | `SmsRulesTest` | stub |
| C-N1 | `send` posts a form with the key in the body and not the address, `639...`, and a sender only when given; each answer maps as 3.5 says; a redirect is not followed; an answer too large or too slow is unknown; `account` as 3.5; no failure's text has the address or the key | `SemaphoreClientTest` | stub |
| C-M1 | V37 to V39 add; the release before still adds a reseller and confirms; each file against a placement and a confirm | `SmsMigrationTest` | no file |
| C-S1 | The key is stored sealed and opens only for its tenant, `ref` and purpose; a start with a new sealing key seals it again and counts it | `SmsConnectionApiTest`, `SecretRotationTest` | stub |
| C-C1 | Connect: the view, an audit entry without the key; a refused key 422 on `apiKey` and nothing stored; Semaphore down 503; replace ends the old row; disconnect erases the key | `SmsConnectionApiTest` | 404 |
| C-V1 | `apiKey` blank, 101 long, with a space; `senderName` 12 long, with a dot: 422 on the field, which repeats nothing | `SmsInputApiTest` | 404 |
| C-U1 | Without a sealing key: `available` false, `PUT` 503 | `SmsUnavailableApiTest` | 404 |
| C-W1 | A reseller is off at first; the owner starts, a staff member stops; again changes and records nothing; `ResellerView.sms` | `ResellerSmsApiTest` | 404 |
| C-Q1 | A confirm and a business's cancel each queue one text; none for a reseller who is off, a business not connected, a reseller's cancel, a delivery or a placement | `SmsQueueApiTest` | none queued |
| C-O1 | At 10:00 a round sends the words of C-D1 to the reseller's number once, and the row is `sent` with the id | `SmsRoundApiTest` | the fake got nothing |
| C-O2 | Confirmed at 21:30: nothing until 07:00, then sent | same | sent at once |
| C-O3 | Not sent, each with its reason: 18 hours old; confirmed and since cancelled (the cancel's text goes); switched off since; blocked since; disconnected since; a number without form | same | sent |
| C-O4 | An unclear answer, a failed one and a row left `sending`: never sent again; the list says unknown, failed, unknown | same | sent again |
| C-O5 | The 7th text of a reseller in a Manila day is not sent | same | sent |
| C-O6 | Two rounds at once over one text: one call | `SmsConcurrencyTest` | two calls |
| C-O7 | The 25 texts of one business leave another's its turn; a round sends 20. Twenty businesses with texts that wait leave the 21st its turn in the next round; one that is closed unsent is a turn and not one of the 20; a round sees to 1,000 | `SmsRoundApiTest`, `SmsTurnsApiTest` | the one's are all sent first, in one round; the same twenty are first again |
| C-C2 | Two keys connected at once leave one account; a disconnect during a replacement ends the one that replaced; a switch during an edit and a block of the reseller keeps both | `SmsSettingsConcurrencyTest` | passes at once: guards, which fail without the locks of 3.6 |
| C-K1 | The timer runs the texts on a thread of its own: a round that throws does not end it, a slow mail server holds up no text, a stop waits for the round in hand; one line of the log for a round | `DispatchTimerTest`, `DispatchTimerApiTest`, `SmsRoundApiTest` | no round runs |
| C-L1 | The owner's list, paged; its JSON has no mobile number and no words of a text | `SmsListApiTest` | 404 |
| C-X1 | No view, audit change, log record or `toString` has the key; no round and no client has `@Transactional`; `semaphore` imports `domain` and `outbound` only | `SmsStructureTest`, `PackageDependencyTest` | no row |
| C-I1 | Tenant B reads none of A's connection or texts, cannot switch A's reseller (404), and its event texts nobody of A | `SmsIsolationTest` | 404 where the owner of A should get 200: no operation |
| C-Z1 | Staff: 403 on the five owner operations, allowed on stop; removed 404; link 401; none 401; the tables | `StaffAccessApiTest`, `AuditCoverageTest` | rows missing |

### PR D and PR E (`web`)

| # | Behaviour | Class |
|---|---|---|
| D-W1 | Each kind's sentence and address; a name with markup is text; "99+" | `web/lib/dashboard/notifications.test.ts` |
| D-W2 | What "Mark all as read" sends; what the switch shows when email is not set up or the save fails | same |
| D-E1 | A placement shows in the list and the count within a poll; marking clears it; staff see it; another business does not | `web/e2e/demo.spec.ts`, `web/e2e-real/notifications.spec.ts`, `isolation.spec.ts` |
| E-W1 | The form's checks; what each state and reason says | `web/lib/dashboard/sms.test.ts` |
| E-E1 | The owner connects, turns a reseller on, confirms an order; the fake got one text without a link; staff see no "Text messages" and can stop a reseller | `web/e2e-real/sms.spec.ts`, `staff.spec.ts` |

## 5. Commit sequence

Each cycle is `test:` (the failing names and the failure in the body), then `feat:`, then `refactor:`
or a green body that says there is nothing to clean. A PR ends with `docs:`.

- **A.** `refactor: a reseller's answers to a quote move to QuoteAnswers`; A-R1; A-M1 with A-S1; A-E1
  with A-E7 and A-T1; A-E2; A-E3; A-E4; A-E5; A-E6; A-E8 with A-X1; A-L1; A-L2; A-K1 with A-V1, A-I1 and
  A-Z1.
  `docs:` the playbook's new `PI19` row, its PI17 row and the gap analysis (county #74), `api/README.md`.
- **B.** B-D1; B-M1; B-P1 with B-V1; B-U1; B-F1 with B-N1; B-F2; B-F3 with B-A1; B-L1; B-R1; B-R2;
  B-C1; B-G1; B-K1; B-I1; B-Z1 with B-X1; B-H1. Of its review: B-T1; B-R3 with B-R4; B-A2; B-L2.
  `docs:` `AGENTS.md`, `api/README.md`, `deploy/README.md`, the playbook.
- **C.** `refactor: BoundedBody moves to outbound`; C-D1; C-D2; C-N1 (send); C-N1 (account); C-M1;
  C-C1 with C-S1; C-V1; C-U1; C-W1; C-Q1; C-O1; C-O2; C-O3; C-O4; C-O5; C-O6; C-O7; C-L1 with C-I1;
  C-K1; C-Z1 with C-X1. Of its review: C-O7 again, twice; C-C2. `docs:` as B.
- **D.** D-W1; D-W2; the page; the shell's link; D-E1. **E.** E-W1; Settings; the reseller's row; the
  list; E-E1.

## 6. Decisions

### 6.1 Decided here by Claude under Jason's delegation of 2026-12-30; Jason can overrule each

None of these is Jason's own answer. ADR 0028 records them.

1. **Six events, all by the other side.** Nobody is told of their own action. Overrule by adding a
   kind: one enum value, one line of a `CHECK`, one call.
2. **A table of its own, with ids only.** `order_event` lacks four of the six. Overrule: none cheaper.
3. **Read is one mark for each member; 30 days are shown; nothing is deleted.** Overrule by a row for
   each member and notification, if single items must be marked.
4. **Every member sees every branch's events; the row names the branch.** ADR 0024, Decision 8.
5. **Email is each member's own switch, off at first, to their Google address.** Overrule by turning
   it on for owners, which mails people who did not ask.
6. **A mail names no reseller, no note and no amount.** It says what happened and where to look. This
   is what makes T6 a matter of construction. Overrule by adding the name, with its cleaning.
7. **No one-click unsubscribe; a line in every mail says where the switch is.**
8. **The first 10 events of a reseller in a day make email.** Overrule by the constant.
9. **Email is tried for 24 hours and may arrive twice.**
10. **SMTP by `quarkus-mailer`, settings of the deployment, TLS required, no provider in code.**
11. **A timer of the JDK every 30 seconds; nothing is sent on a request.** Overrule by
    `quarkus-scheduler`, a dependency, if the thread gives trouble (6.3, 3).
12. **A second class that logs, under the first one's rule.**
13. **Two texts: confirmed, and cancelled by the business.** Overrule by a third kind for "delivered".
14. **A text is tried once.** Overrule by trying again after a refused connection only.
15. **Outside 07:00 to 21:00 a text waits; after 18 hours it is dropped.**
16. **The first 6 texts of a reseller in a day go.** Overrule by the constant.
17. **Only the owner turns a reseller's texts on; any member turns them off.** PD5 and PD8.
18. **The owner sees each text's state and never its number or words.**
19. **A wrong key or no credit shows as texts that failed or are not known; no state, no balance, no
    second read.** Semaphore does not say what a refusal looks like, so what is not 2xx is not known.
20. **One key for the business, not for a branch; a text names the business.** As ADR 0027.
21. **One ADR for email and texts.** Its Part C is the SMS ADR.
22. **Five pull requests and six migrations.**
23. **A mark can pass a row that commits after it.** An id is given before its transaction commits, so a
    row with a lower id can appear once a member has marked a higher one: it is then read without having
    been seen. It stays in the list, and its email still goes. Overrule by a second column, the time or
    the order of the commit; no lock is added for it. The same holds for the first 10 events and the
    first 6 texts of a day: rows precede one another by id among those committed when the round looks, so
    one more than that can go out.
24. **Each email has a connection of its own, closed when it was taken or given up** (review of B). Ten
    connections kept by a stalled server stopped all email of the pod, and what had been given up went out
    later, also to who was removed since. An idle timeout is not enough: a server that answers every few
    seconds never reaches it. The price is one TLS handshake for each email, 20 a round at most. Overrule
    by one connection for a round, closed in the same way.
25. **A round sees to 1,000 events and sends 20 emails** (review of B). Seeing to an event is one short
    transaction, so the events of one link that make no email no longer hold up every business. Two
    things still go oldest first over all businesses: more than 1,000 events that wait, and the emails.
    So one link can put 10 events times the members with email on, in a day, before a later email of
    another business: with ten such members 100 emails, or five rounds. That is accepted, because it is
    minutes against the 24 hours an email is tried. Overrule by the constants, or by taking the
    businesses in turn, which is the next step if the wait is ever felt. The 10 events are for each
    reseller: a business is bounded only by 10 times its links times its members with email on, and all
    businesses share the quota of the mail provider. A limit for each business is SF8 of the playbook
    (`2027-01-02-email-limit-per-business.md`).
26. **The businesses take turns in a round of texts** (build of C, changed by its review). A round sends
    20, one of each business in turn. The business whose last turn is longest ago is first, and before it
    one that never had any. The plan bounded the round and did not say whose texts are in it. Oldest first
    over all would let a long queue of one business hold up every other's, and beginning with the business
    that has waited longest, as it was built first, let twenty of them do the same: they were first in
    every round until they had nothing left. Now each of N businesses that wait has a turn within N / 20
    rounds. A turn is a text that a round took, also one that it closed unsent, so that a business that
    never sends is not first for ever; only those that are sent count among the 20, and a round sees to
    1,000 of both. Two things stay: businesses that are new go before all others, once each, and all
    share 20 texts a round, 30 seconds apart. Overrule by the constants, or by going by time alone.

### 6.2 Only Jason (not delegated; nothing in the build waits for it)

- Merging ADR 0028 and each pull request; deploying.
- An account with an SMTP provider, SPF or DKIM on a domain of his, and the Secret named in
  `secrets.mail`. Until then email says it is not set up.
- Nothing for Semaphore: each wholesaler opens their own account. county's terms of use still need the
  data processing clause of PD8 before a real wholesaler texts anyone.

### 6.3 Unproven (no account, and no web access while planning)

1. Semaphore: the status and body for a wrong key, no credit or an unknown sender name; what
   `/account` answers to a bad key; the form of a key; whether a sender name may hold a space; whether
   "TEST" is matched in any case; what a character outside GSM 7 costs. The rules above hold whatever
   the answers are: only "sent" needs positive evidence.
2. `quarkus-mailer`, answered by PR B: the mock's logger is "quarkus-mailer"; `await().atMost` ends
   only the waiting for a server that says nothing, and not the sending, which the review of B showed and
   decision 24 answers; the API starts in production mode with no SMTP setting. An email goes
   out over STARTTLS, the login is sent only after it, and a certificate of another name gets neither
   (`EmailFailureApiTest`, B-T1). No provider was tried. The advisories are answered: `vertx-mail-client` 4.5.36, which the
   platform brings, has CVE-2026-140858 (GHSA-hcg4-59wg-g7rw, high, fixed in 4.5.38), a line feed in the
   display name of an address that is written into the SMTP stream. county writes no display name from
   data, and ships 4.5.38 all the same (3.4). CVE-2026-102471 (header values) was fixed before 4.5.36.
3. Answered by PR B: a `@Transactional` bean called from a thread of our own needs no request context
   (`EmailConcurrencyTest`, `DispatchTimerApiTest`).
4. Answered by the `M` tests of A, B and C: the lock arguments of the six migrations hold.
5. The research note's prices and free tiers, read once on 2027-01-01.

### 6.4 Open for Jason (does not block)

- Should the owner's email be on from the start?
- Should a mail name the reseller?
- Should editing a reseller's mobile number switch their texts off?
- Is "delivered" worth a text, at the wholesaler's cost?
- Should email wait for an address that Google says is verified? county stores the address of a sign-in
  without that word. It matters for a Google account on an address of another provider only.

## 7. Playbook row (added by PR A's docs commit, updated by each PR)

`| PI19 | Notifications (parity increment 19): what resellers and payers did, in the dashboard; by
email to a member who asks; by text to a reseller, on the wholesaler's own Semaphore account | P1;
priority proposed, not set by Jason (accepted as parity increment 19 by ADR 0020) | <state>
(`docs/superpowers/plans/2027-01-01-notifications.md`; five pull requests) | PI17, ADR 0028 |`
