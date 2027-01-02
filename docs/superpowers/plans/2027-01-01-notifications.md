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
| D | `pi19-notifications-d` | Screens of A and B | none | 6, and 1 refactor |
| E | `pi19-notifications-e` | Screens of C | none | 5, and 1 refactor |

D is never released before B, E never before C. A, B and C are merged (county #77 to #79), and so are
the daily limit of email (SF8, #80) and the restyling of the web app (#76). **D and E were planned
again on 2027-01-02 against `main` at `dff92c8`**: section 3.8, rows T27 to T40, the tests of D and E
in section 4, their sequences in section 5 and decisions 27 to 44 replace the few lines this plan had
for them. The web code was read, not built. D and E change `web/` and `docs/` only: no migration, no
change to the contract, no API code. E starts from `main` once D is merged.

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

D and E show what A, B and C serve and add nothing to it. Non-goals of the screens: a mark for one
notification, or "unread" again; a filter by kind, branch or reseller; a sound, a toast, a changed tab
title or a browser notification for a new one; a count of how many of the day's 100 emails are used; a
place to type an email address; an email setting of another member; Semaphore's credit, a check of the
sender name, a test text; the number or the words of a text; a text's state on its order's page; a
switch for many resellers at once; a new colour, icon or component library; any change to the order
page of a reseller.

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

**What the screens add (D and E).** New entry points: the page `/notifications`, the count in the
navigation, the section "Text messages" of Settings, the page `/settings/texts`, and two buttons on a
reseller's row. The browser holds, for a moment, the Semaphore key that an owner types. The API
decides every right; a screen that hides a button is a courtesy, never the control.

| # | Abuse case | Control | Tests |
|---|---|---|---|
| T27 | A reseller's name made of markup or script runs in a member's browser: in the list, a dialog's title, a toast | React renders it as text; no file sets inner HTML (`structure.test.ts`, which reads the new files too); the sentence is built as strings, never as HTML | D-W3, D-E2, E-W2, E-E2 |
| T28 | An address in the list is made from data and leads out of the dashboard | An address is `/orders/<id>` or `/quotes/<id>`, and only when the id is a whole number above 0; else the row has no link | D-W3 |
| T29 | The member's email address gets into an address bar, a tab's title, a request's address, a toast or the console | On this screen it is rendered as text in one place, from the shell's own read of `/me` (set-up and Staff show addresses too); no function of `web/lib` takes it but `emailSwitch`, which returns sentences | D-W5, D-E4 |
| T30 | A signed-out visitor opens `/notifications` or `/settings/texts` and sees the dashboard's frame | `proxy.ts` lists both, in `DASHBOARD` and in the matcher | D-W6, D-E6, E-W4 |
| T31 | "Mark all as read" marks what the member never saw | It sends the id of the newest row on the screen, never the count and never a number of its own | D-W4, D-E3 |
| T32 | A double press, or two answers out of order, on the mark, the switch, Connect, Turn on or Stop | Each control is disabled until its answer came; after the mark, after the switch and after Connect, "Replace key" and Disconnect what they changed is read again, so an earlier read is dropped; the mark, start and stop are safe to repeat in the API. Not closed for a reseller's row: after Turn on or Stop, as after Block, a read of the list that started before the press can put the old line back until the next read (playbook SF10) | D-E3, D-E4, E-E1, E-E2 |
| T33 | A removed staff member keeps reading the list, or a member of another business sees a row or the count | The API answers 404 and nothing; the shell sends who has no business to set-up at its next poll; the real stack shows a second business nothing | D-E6, D-R1 |
| T34 | The Semaphore key stays in the page: in React state, a field, an address, storage, a message or the console | An uncontrolled field of type password, read once at the press; emptied after every answer and when the page is left; no function returns or repeats what was typed; it travels only in the body of `PUT /settings/sms` | E-W1, E-E1 |
| T35 | A staff member opens "Text messages", reads the list of texts or turns a reseller's texts on | Settings and `/settings/texts` are inside `OwnerOnly`, which mounts nothing and so asks nothing; "Turn on texts" is not rendered for staff; the API answers 403 whatever a screen shows | E-W2, E-W4, E-E4, E-R1 |
| T36 | Texts are turned on for the wrong person, or an owner does not know that it costs money | The dialog names the reseller and the number the texts go to, and says who pays | E-E2 |
| T37 | An owner reads "Sent" as "arrived", or "Not known" as "failed", and confirms again or blames the reseller | The words of 3.8.3, exact in a test: sent means Semaphore took it; not known says that the reseller may or may not have it and that it is not sent again | E-W3, E-E3 |
| T38 | The list of texts shows a mobile number or the words of a text | The API sends neither; the screen has no column for them; the fake sends the fields of the contract and no other | E-E3, E-R1 |
| T39 | An owner of another business reads these texts or switches this reseller | 404 from the API; the real stack shows the second owner an empty list and a 404 | E-R1 |
| T40 | A key that looks real in the repository, or a test that calls Semaphore | The specs make a key in code for each run; the stand-in listens on 127.0.0.1 and the API of that run is pointed at it | E-R1 |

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

Follows the UI design spec, sections 3 to 5, 9 and 10: green for the one main action, links, the
current page and what is on; every other action ink and underlined; sentence case; control edges
`--border-control`; no tape, no icon, no new colour. Words on a screen are short sentences that name
who acts ("county", "Semaphore", "you"). A name that a reseller typed is rendered as text by React.
Every member means owner and staff alike.

#### 3.8.1 What the API gives, what it lacks, and what the screen does without

| The API lacks | The screen |
|---|---|
| A mark for one notification, or "unread" again (decision 3) | One button marks everything on the screen; opening a row marks nothing |
| A count above 100 | "99+" |
| The address in `GET /notifications/settings` | The shell already reads `GET /me`, whose `user.email` is the same stored address |
| Whether an event made email, and how many of the day's 100 are used (SF8) | The limit is said in words beside the switch |
| The amount or the delivery date of a notification | The row links to the order or quote, which has them |
| A 404 that tells an older API from a removed member | Both read "not available yet"; the shell moves a removed member to set-up at its next poll |
| Never connected, or a stored key that no longer opens: `SmsView.connected` is false for both | One sentence covers both (3.8.3) |
| The connection, for staff (403) | A reseller's row says nothing of the account; the owner's dialog says it in fixed words |
| A text queued while no account is connected: the API makes none | Settings and the dialog say that nothing goes out until an account is connected; such an order has no row in the list |
| When a waiting text will go (`not_before`) | "Waiting" says the rule, not a time |
| Texts by order or by reseller; Semaphore's credit; a check of the sender name | One list, newest first; the notes say what county cannot check |
| A clock that a browser test can set on the real stack | E-R1 asserts by the hour in Manila (decision 43) |

None of these is asked of the API in D or E.

#### 3.8.2 PR D: the list, the count and the email switch

**Where, and why.** "Notifications" is the second link of the navigation, after Orders, in the group
of the day's work, so staff have it. Second, because below 900 px the links are one row that scrolls
and only the first three are in view on the page a member lands on. The count sits on the link as the
count of Orders does. The email switch is on the same page, above the list: every email ends with
"Turn it off: <address>/notifications", which PR B fixed, so the switch has to be in view there on a
phone without scrolling. One page, `/notifications`, no tabs.

**Who sees what.** Every member sees the same link, count, list and button. The switch and the address
are the member's own. Nothing on this screen is for the owner only.

**The navigation.** Link text "Notifications". With unread ones it carries the pill of `ui.count`
("3"; "99+" from 100) and `aria-label` "Notifications, 3 unread" or "Notifications, more than 99
unread". With none it has no pill and no label. The count is read when the dashboard opens, in the
shell's poll every 30 seconds, and after "Mark all as read". A change is not announced: the link is in
no live region, no toast is made, and the tab's title stays "Notifications, county"
(`notifications/layout.tsx`). A read that fails keeps the number it had.

**The page**, top to bottom:

1. `h1` "Notifications"; on the right a secondary button **Mark all as read**, rendered only while
   the newest row is unread. While its answer is awaited it is disabled. Then every "New" goes, the
   count goes, the toast says "All marked as read" and focus moves to the `h1`, because the button
   is gone. A refusal changes nothing and toasts "Could not save, try again".
2. A section with `aria-label` "Email", a card:
   - the switch (`input type="checkbox" role="switch"` in a `label` of `ui.toggle`, as on Products)
     "Email me about new notifications", then "On" or "Off" outside the label and hidden from a
     screen reader, which hears the switch's own state. The two lines below describe it
     (`aria-describedby`).
   - `small`, one of: "Emails go to luz@example.com, the Google account you sign in with." or, with
     no stored address, "county has no email address for you, so no email can reach you. It takes
     the address from Google when you sign in."
   - `small`: "At most 100 emails a day go out for the whole business. Everything always shows in
     this list."
   - Email not set up and the switch off: the switch is disabled and the two lines give way to
     "Email is not set up on this server, so it cannot be turned on." Not set up and still on: the
     switch works, to turn it off, over "Email is not set up on this server, so nothing is sent."
   - The switch shows what the API last said. A press disables it until the answer came, then it
     shows the answer and has the focus back, unless the member went to another control meanwhile
     or the answer leaves the switch disabled (email not set up: after turning it off, or after a
     503). Then no control has the focus, and Tab goes on to the first one after the switch.
     After a press that was saved the setting is read again, so that an earlier read, as after a
     503, does not turn it back (both added by the review of PR D). A refusal leaves it as it was and says below, in `ui.fieldError` with
     `role="alert"`: the API's own sentence for a 503 ("Email is not set up on this server"), after
     which the setting is read again, else "Could not save, try again". A 401 says nothing.
   - Before the first answer: "Loading…" (`role="status"`). If it fails: "Could not load your email
     setting, try again". From an API without it (404): "Email is not available yet. Reload and try
     again."
3. The list, by `useRows` at `/notifications`, polled every 30 seconds, 50 rows and **Load more**.
   From 900 px a table with `th scope="col"`: "What happened", "When", and "Branch" only when the
   business has more than one (`showBranches`). Each row: the badge "New" when unread (the colours
   of `ui.count`; the word carries it), then one sentence with one link:

   | Kind | Sentence (the link in brackets) | Leads to |
   |---|---|---|
   | `order_placed` | Aling Rosa placed [order #12] | `/orders/<orderId>` |
   | `order_cancelled` | Aling Rosa cancelled [order #12] | `/orders/<orderId>` |
   | `quote_accepted` | Aling Rosa accepted quote #Q3, now [order #12] | `/orders/<orderId>` |
   | `quote_declined` | Aling Rosa declined [quote #Q3] | `/quotes/<quoteId>` |
   | `discrepancy_reported` | Aling Rosa reported a problem with the delivery of [order #12] | `/orders/<orderId>` |
   | `paid_online` | An online payment came in for [order #12] of Aling Rosa | `/orders/<orderId>` |
   | any other, from a newer API | Something new happened on [order #12], or on [quote #Q3], or "Something new happened. Reload to see it." | as above, or none |

   "When" is `formatShortMoment` ("Sat, 2 Jan 09:12"): a row can be 30 days old, so a weekday alone
   would mislead. Under the list, `small`: "Notifications stay here for 30 days." Then the freshness
   line of every polled list.
4. Empty: `h2` "No notifications yet", then "When a reseller places or cancels an order, answers a
   quote or reports a delivery, or a payment comes in online, it shows here." No button: nothing is
   to be done.
5. First load: the three grey rows, heard as "Loading". If the first read fails, in their place
   (`role="status"`): "Could not load notifications, try again", or for a 404 "Notifications are not
   available yet. Reload and try again." No toast, or a poll would repeat it every 30 seconds. A
   later poll that fails keeps the rows, and the freshness line turns to "Could not refresh,
   retrying" after two.

**At 390 px.** The link is in view on Orders, with its pill. The button is full width under the title.
The card is the switch's row and two lines, so the first notification is in view under it. The list is
cards: the sentence and "New" on the first line, "Sat, 2 Jan 09:12 · Cebu" in `small` on the second.
A long address wraps (`overflow-wrap: anywhere`); nothing scrolls sideways. The switch's row and every
link are 44 px tall.

**Keyboard and screen reader.** Order of focus: skip link, navigation, the button, the switch, the
links of the rows, Load more. Space turns the switch; it is announced as a switch, on or off, with its
two lines. "New" is text before the sentence, so a row reads "New, Aling Rosa placed order #12". The
link's text names what it opens. Nothing is told by colour alone and nothing moves.

**In front of an older API.** `GET /notifications/count` 404: the link shows without a number.
The page says "not available yet" in the place of the list and in the card. The other screens are as
they were. Nothing toasts.

**Files.**

- `lib/api-types.ts`: `NotificationKind`, `NotificationView`, `NotificationCountView`,
  `NotificationSettingView`, as the contract has them.
- `lib/dashboard/notifications.ts` (new):
  - `notificationLine(n: NotificationView): { before: string; link: { text: string; href: string } | null; after: string }`
  - `unreadShown(unread: number): string` and `unreadSpoken(unread: number): string`
  - `readUnread(get: Get): Promise<number | null>`: null for a 404 and for a body without a number
  - `markUpTo(rows: Pick<NotificationView, "id" | "unread">[]): number | null`: the first row's id
    when it is unread
  - `markedRead<T extends Pick<NotificationView, "id" | "unread">>(rows: T[], upTo: number): T[]`
  - `markRead(api: Pick<Verbs, "post">, upTo: number): Promise<{ kind: "marked" } | { kind: "refused"; message: string | null }>`
  - `listFailure(error: unknown): string | null`: null for a 401
- `lib/dashboard/notification-email.ts` (new):
  - `readEmailSetting(get: Get): Promise<NotificationSettingView>`: throws on a body without both
  - `emailSwitch(setting: NotificationSettingView, address: string | null): { checked: boolean; disabled: boolean; notes: string[] }`
  - `saveEmail(api: Pick<Verbs, "put">, email: boolean): Promise<{ kind: "saved"; setting: NotificationSettingView } | { kind: "refused"; message: string | null; readAgain: boolean }>`
  - `emailFailure(error: unknown): string | null`
- `lib/dashboard/nav-counts.ts` (new): `interface NavCounts { placed: number; unread: number | null }`;
  `navCount(href: string, counts: NavCounts): { shown: string; spoken: string } | null`, which keeps
  "Orders, 3 to confirm" as it is.
- `lib/dashboard/roles.ts`: one line of `NAV`, `{ href: "/notifications", label: "Notifications",
  group: "work" }`, after Orders.
- **Split instead of grown:** `shell.tsx` (191 lines) loses the counts to
  `_components/use-nav-counts.ts` (`useNavCounts(api, { enabled, pollMs }): { counts: NavCounts;
  refreshPlaced: () => void; refreshUnread: () => void }`) in a `refactor:` commit before the first cycle;
  `dashboard-nav.tsx` takes `counts` in the place of `placed` and asks `navCount`. `ShellValue` gains
  `refreshUnread` and `email: string | null`, the address of the `/me` it already reads.
- `app/(dashboard)/notifications/layout.tsx` (title "Notifications"), `page.tsx` (wires the three
  parts), `_components/notification-rows.tsx` (table and cards), `_components/email-switch.tsx`.
- `proxy.ts`: `/notifications` in `DASHBOARD` and in the matcher.
- `web/e2e/fake-notifications.mjs` (new): the five operations over the fake's records, a row written
  by each of the six events of the fake, and the hook `POST /__notifications` (`{ emailAvailable,
  failSettings, failRead }`). Under `/__legacy` all five are 404. `fake-api.mjs` gains its wiring only.

#### 3.8.3 PR E: texts

**Where, and why.** Three places, by who acts there.

- The account is a section of Settings, "Text messages", after "Online payments": it is typed once,
  by the owner, where the other account of the business is.
- The list of texts is a page of its own, `/settings/texts`, reached from that section. Settings is
  480 px wide and a table of five columns needs the whole width. It has no link in the navigation,
  which has twelve; "Settings" stays the current link while it is open.
- A reseller's switch is on the reseller's row of Resellers, where blocking is, because a reseller
  asks whoever they reach and that person is looking at the row.

**Who sees what.**

| | Owner | Staff |
|---|---|---|
| "Text messages" on Settings; `/settings/texts` | yes | "Only the owner can open this page", as every page inside `OwnerOnly` |
| "Texts on" under a reseller's name | yes | yes |
| "Turn on texts" | yes, when they are off | not rendered |
| "Stop texts" | yes, when they are on | yes, when they are on |

**Settings, "Text messages"** (`h2`). One line of `role="status"` says how it stands:

- No sealing key on the server: "Text messages are not set up on this server, so no account can be
  connected." Nothing follows but the link to the list.
- Not connected: "No Semaphore account is connected, so no texts go out. If you connected one
  before, connect it again."
- Connected: "Connected since Sat, 2 Jan 2027. Texts show as from ROSAS." or "… Texts show as from
  the account's own sender name."

Then, in `small`, while an account can be connected:

1. "A reseller with texts on gets a text when you confirm or cancel their order. Nothing else is
   texted, and a text never has a link."
2. "Texts go from your business's own Semaphore account, and Semaphore charges that account for
   each one."
3. "Texts go out between 7:00 AM and 9:00 PM. One made later waits until morning. A reseller gets at
   most 6 a day."
4. "The API key can spend your Semaphore credits. county keeps it sealed and never shows it again."
5. "county cannot check your credits or your sender name. If either is wrong, texts show as failed
   or not known."
6. "Turn texts on for each reseller on the Resellers page." ("Resellers" is the link.)

The form:

- "Semaphore API key": `type="password"`, `autoComplete="new-password"`, `spellCheck={false}`, as
  the PayMongo key. Not held in state. Spaces at its ends are dropped before it is checked or sent.
  It is emptied after every answer, accepted or refused, and when the page is left.
- "Sender name (optional)": text, `maxLength` 11, `autoComplete="off"`, hint "Up to 11 letters and
  digits. Leave it empty to use the account's own." When connected it holds the stored name, which
  is no secret, and a second hint says "To change the sender name, enter the API key again."
- The main button is **Connect**, or **Replace key** when connected. Disabled until its answer came.
- Under a field, in the API's own words: "Enter the API key as Semaphore shows it: letters and
  digits" (checked before sending: 8 to 100 letters and digits), "Semaphore did not accept this key",
  "Enter a sender name registered with Semaphore: up to 11 letters and digits". Under the form
  (`role="alert"`): the API's sentence for a 503 ("Semaphore could not confirm this key. Nothing was
  changed. Try again." or "Text messages are not set up on this server"), "Only the owner can do
  this" for a 403, else "Could not save, try again". No message repeats what was typed.
- **Disconnect** (a danger text button, only when connected) opens "Disconnect text messages?": "No
  more texts go out, and the ones waiting are dropped. county erases the key. Each reseller keeps
  their setting, so texts start again when you connect an account." Buttons "Cancel" and
  "Disconnect", as for online payments.
- A link, always: "See the list of texts" to `/settings/texts`.
- Before the first answer "Loading…"; if it fails "Could not load text messages, try again"; from an
  API without texts "Text messages are not available yet. Reload and try again.", and then no form.

**`/settings/texts`** (inside `OwnerOnly`; tab title "Text messages, county"). "← Settings", `h1`
"Text messages", then `small`: "Each row is one text to a reseller. “Sent” means that Semaphore took
it. county cannot see whether it arrived, and never shows the number or the words." The list is
`useRows` at `/sms-messages`, polled every 30 seconds because a waiting text changes by itself, 50
rows and Load more, with the freshness line. Columns: "Order" (`#12`, a link to the order),
"Reseller", "Text", "When" (`formatShortMoment` of `at`), "What became of it" (the word in
`body-strong`, its sentence under it in `small`, both ink).

| `kind` | Text |
|---|---|
| `confirmed` | Order confirmed |
| `cancelled` | Order cancelled |

| `state`, `reason` | Word | Sentence under it |
|---|---|---|
| `waiting` | Waiting | It goes out within a few minutes, or at 7:00 AM if it is night. |
| `sent` | Sent | none |
| `failed` | Failed | Semaphore did not send it. county does not try again. |
| `unknown` | Not known | Semaphore gave no clear answer. The reseller may or may not have this text. county does not send it again. |
| `not_sent`, `switched_off` | Not sent | Texts were turned off for this reseller before it went out. |
| `not_sent`, `blocked` | Not sent | The reseller was blocked before it went out. |
| `not_sent`, `not_connected` | Not sent | No Semaphore account was connected when it was due. |
| `not_sent`, `overtaken` | Not sent | The order changed again before it went out. |
| `not_sent`, `expired` | Not sent | It waited more than 18 hours, which is too late to be of use. |
| `not_sent`, `limit` | Not sent | The reseller already had 6 texts that day. |
| `not_sent`, `no_number` | Not sent | The reseller's mobile number is not one a text can go to. |
| `not_sent`, `refused_text` | Not sent | county held it back. The text was too long or could be taken for a link, which can come from the business name. |
| `not_sent`, a reason of a newer API | Not sent | none |
| a state of a newer API | Not shown here | Reload to see what became of it. |

Empty: `h2` "No texts yet", "A reseller with texts on gets one when you confirm or cancel their
order.", and the primary link **Go to resellers**. Loading and failing as the list of 3.8.2, with
"Could not load text messages, try again".

**A reseller's row.** Under the name, with the other lines: "Texts on" in `small`, for every member,
when `sms` is true. Among the actions, as ink text buttons:

- **Turn on texts** (owner, `sms` false) opens "Turn on texts for Aling Rosa?": "They get a text at
  0917 123 4567 when you confirm or cancel their order." "Semaphore charges your account for each
  text. Nothing goes out until a Semaphore account is connected in Settings." "If they ask you to
  stop, press “Stop texts” on their row." Buttons "Keep off" and the main one, "Turn on". Then the
  toast "Texts turned on for Aling Rosa".
- **Stop texts** (every member, `sms` true): one press, no question, as Unblock. Then the toast
  "Texts stopped for Aling Rosa".
- A refusal toasts "Only the owner can do this" for a 403 and else "Could not save, try again".
- The answer replaces the row through `afterAction`, which keeps what only the list knows (the last
  order, what is owed).

**At 390 px.** Settings is one column already; the two fields and the button are full width. The
dialogs fill the width with 16 px margins. The list of texts is cards: "#12 · Aling Rosa" and the
word on the first line, "Order confirmed · Sat, 2 Jan 09:12" on the second, the sentence on the
third. A reseller's card gains the line and one button. Nothing scrolls sideways.

**Keyboard and screen reader.** Each field has its `label`; a field's message is tied to it by
`aria-describedby` and `aria-invalid`, and focus moves to the first field that is wrong. The line
that says how the account stands is a status, so "Connected since…" is heard after Connect. Dialogs
trap focus, close on Escape and return focus to the button that opened them. After "Turn on" or
"Stop texts" the pressed button is gone, so focus goes to the first action of that row. The word of a text's state is
text, never a colour.

**In front of an older API.** `GET /settings/sms` 404: the section says "not available yet" and has
no form; the list page says the same. A `ResellerView` without `sms`: no line and no button on any
row.

**Files.**

- `lib/api-types.ts`: `SmsView`, `SmsInput`, `SmsMessageView` with its three enumerations, and
  `sms?: boolean` on `ResellerView`.
- `lib/dashboard/sms.ts` (new):
  - `apiKeyProblem(typed: string): string | null`, `senderNameProblem(typed: string): string | null`
  - `readSmsForm(form: FormData): { input: SmsInput | null; errors: { apiKey?: string; senderName?: string } }`:
    trims both; an empty sender name is left out
  - `SMS_NOTES: string[]`, `smsText(view: SmsView): string`
  - `readSms(get: Get): Promise<SmsView>`, `smsFailure(error: unknown): string | null`
  - `connectSms(api: Pick<Verbs, "put">, input: SmsInput): Promise<SmsSave>`,
    `disconnectSms(api: Pick<Verbs, "delete">): Promise<SmsSave>`, where `SmsSave` is
    `{ kind: "saved"; connection: SmsView } | { kind: "refused"; errors: { apiKey?: string; senderName?: string; form?: string } }`
- `lib/dashboard/sms-messages.ts` (new): `smsKindText(kind: SmsMessageView["kind"]): string`;
  `smsOutcome(message: Pick<SmsMessageView, "state" | "reason">): { word: string; sentence: string | null }`.
  The list says what the section says when it does not load, word for word, so it uses `smsFailure`.
- `lib/dashboard/reseller-texts.ts` (new): `textsLine(reseller: Pick<ResellerView, "sms">): string | null`;
  `textsAction(reseller: Pick<ResellerView, "sms">, owner: boolean): "start" | "stop" | null`;
  `setTexts(api: Pick<Verbs, "post">, reseller: ResellerView, action: "start" | "stop"): Promise<{ kind: "saved"; reseller: ResellerView; message: string } | { kind: "refused"; message: string | null }>`.
- **Split instead of grown:** `resellers/page.tsx` is 328 lines under a limit of 340. Its three
  dialogs of the link (show, block, reissue) move to `_components/reseller-link-dialogs.tsx` in a
  `refactor:` commit before the first cycle. The page then gains the dialog's wiring and no logic.
- `_components/text-messages-section.tsx` (Settings gains one line), `_components/reseller-texts.tsx`
  (the line, the dialog, the two buttons; `reseller-actions.tsx` renders the buttons),
  `settings/texts/layout.tsx` and `page.tsx`, `_components/sms-rows.tsx`.
- `proxy.ts`: the matcher's `/settings` becomes `/settings/:path*`.
- `web/e2e/fake-sms.mjs` (new): the six operations with the API's own refusals; a text queued by a
  member's confirm or cancel for a reseller who is on in a business that is connected; the hook
  `POST /__sms` (`{ available, down, refuse, messages }`) so that a test can show every state and
  reason. It sends the fields of the contract and no other. Under `/__legacy` the six are 404 and a
  reseller has no `sms`.
- `web/e2e-real/semaphore-fake.mjs` (new, port 3296, 127.0.0.1): `GET /api/v4/account` and
  `POST /api/v4/messages`, which keeps what it was sent for the spec to read; `playwright.real.config.ts`
  starts it and gives the API `COUNTY_SEMAPHORE_API_URL` and `COUNTY_DISPATCH_EVERY=2S`; `env.ts`
  has the port.

### 3.9 Version skew, rollback and release order

The ADR, then A, B, C, D, E. After a rollback the release before ignores the new tables and column;
rows written meanwhile wait, and T26 bounds what is then sent. A's pods beside B's:
A's rows have no `dispatched_at` and B's round takes them. SMTP settings may be given to the
deployment at any release from B on, and a Semaphore key typed from C on.

D and E are web only. A web of D or E in front of an API of before A, B or C (a rollback of the API)
says "not available yet" where the operation is missing and is otherwise as it was (3.8.2, 3.8.3).
An API of C behind a web of before D serves what nobody asks for. Rolling back D or E is rolling back
the web image: nothing is stored by either.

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

Unit tests are vitest files beside the code in `web/lib/dashboard`. "demo" is `web/e2e/demo.spec.ts`
on the fake API, where every new story runs at 1280 px and at 390 px and takes its screenshots;
"real" is `web/e2e-real`. A unit test fails first on a stub that throws "not implemented", which type
checks; a browser test fails first on what it looks for. A fake and the types of the contract come in
the `test:` commit that needs them. Where an entry passes when written it is a guard, and its commit
says which change makes it fail.

**PR D**

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| D-W1 | `navCount`: "Orders, 3 to confirm" as before; "Notifications, 3 unread"; "99+" and "more than 99 unread" from 100; nothing for 0 and for null. `readUnread`: the number; null for a 404 and for a body cut off; any other failure is thrown | `nav-counts.test.ts`, `notifications.test.ts` | stub |
| D-W2 | The navigation has Notifications second, for the owner, for staff and for an API that names no role | `roles.test.ts` | the list has no such link |
| D-W6 | `proxy.ts` guards `/notifications`; its page is not inside `OwnerOnly`; the new components are under the line limit and parse no input | `structure.test.ts` | `proxy.ts` has no such path |
| D-E1 | The link is second, for owner and staff. A placement from a link shows "1" on it within a poll (`page.clock.runFor(31_000)`), with the label "Notifications, 1 unread". Nothing is added to the status region and the tab's title does not change. At 390 px the link and its pill are in view on Orders | demo | no link |
| D-W3 | `notificationLine`: each of the six kinds, its words and its address; a name of markup is returned as it is; a kind of a newer API with an order, with a quote and with neither; an id that is no whole number above 0 gives no link (T27, T28) | `notifications.test.ts` | stub |
| D-E2 | One of each kind, made by the fake's own events, reads as 3.8.2 and its link opens the order or the quote. A reseller named `<img src=x onerror=alert(1)>` shows as text and no dialog opens. "New" is on what is unread. "Branch" shows with two branches and not with one. 51 rows: 50 and Load more. Nothing: the empty state. The first read fails: the sentence, and no toast after two polls. At 390 px: cards, no table, no sideways scroll | demo | no page |
| D-W4 | `markUpTo`: the first row's id, null when it is read, null for no rows. `markedRead`. `markRead` posts `{upTo}` and nothing else; a 401 has no message, any other refusal "Could not save, try again". `listFailure` | `notifications.test.ts` | stub |
| D-E3 | "Mark all as read" sends the id of the newest row on the screen: a notification that came after the list was read stays "New" and counted (T31). Then no "New", no pill, the toast, focus on the `h1`, no button. While the answer is held the button is disabled and a second press sends nothing (T32). A refusal changes nothing | demo | no button |
| D-W5 | `emailSwitch`: off, on, not set up and off (disabled), not set up and on (enabled), with an address and with none; the sentences exactly. `readEmailSetting` refuses a body cut off. `saveEmail`: the answer; a 503 with the API's sentence and `readAgain`; a 404; a 401 with no message. `emailFailure`. No function but `emailSwitch` takes the address, and no message of a failure holds it (T29) | `notification-email.test.ts` | stub |
| D-E4 | Off at first, with the address and the limit in words. A press sends `{email: true}` and the switch is on; again, off. Held: disabled, one request (T32); after the answer it has the focus back, unless another control has it or the answer leaves it disabled. An answer read before the press does not turn it back (T32). Not set up: disabled, with its sentence; on and not set up: it turns off. A 503 on saving: the sentence, then disabled. The read fails: its sentence. No address: its sentence. The address is in no address bar, title, request address, toast or console message (T29). Space turns the switch; it is a switch with a name and a description. An address of 60 characters makes no sideways scroll at 390 px | demo | no switch |
| D-E6 | Signed out, `/notifications` leads to the sign-in page (T30). Staff see the link, the list, the button and their own switch. A member removed meanwhile is at set-up within a poll (T33). In front of an older API the link has no number, the page and the card say "not available yet", and nothing toasts | demo | guards where they pass at once: they fail when the page is put inside `OwnerOnly`, and when a 404 of the count is thrown |
| D-R1 | Real stack: a placement from a link is in the owner's list and count, and in those of a staff member who joined; "Mark all as read" clears the owner's and not the staff member's; the switch is disabled under "Email is not set up on this server"; a second business has no row and no number, and its mark with the first one's id leaves the first one's unread (T33) | real `notifications.spec.ts` | a guard of the whole: it fails when `web/lib/dashboard/notifications.ts` reads another path |

**PR E**

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| E-W1 | `apiKeyProblem` and `senderNameProblem`: what the API takes and refuses, in its words; spaces at the ends are dropped; an empty sender name is left out of the input. `smsText` for the three states, with and without a sender name. `connectSms`: the answer; the field's message for a 422 on each field; the API's sentence for a 503; 403; 404. `disconnectSms`. No message of any of them holds what was typed (T34) | `sms.test.ts` | stub |
| E-E1 | The owner reads "No Semaphore account is connected…", the six notes and the form. A key of a wrong form is refused before anything is sent. A refused key shows "Semaphore did not accept this key"; Semaphore down shows the API's sentence; both leave the key field empty. Connect: "Connected since…", "Replace key", the sender name in its field. After each answer the key is in no field, address, storage or text of the page, and was sent only in the body of one `PUT` (T34). Held: the button is disabled (T32). An answer read before Connect, "Replace key" or Disconnect was pressed does not undo it (T32). Disconnect asks, and then reads not connected. Whoever went to a control outside the form, or left the question of Disconnect for another control, before the answer stays there. Not set up: no form. At 390 px nothing scrolls sideways | demo | no section |
| E-W2 | `textsLine` and `textsAction`: owner and staff, on and off, and nothing without `sms`. `setTexts`: the path of each action, the row kept by `afterAction`, the toast's words with the name as it is (T27); 403; any other refusal | `reseller-texts.test.ts` | stub |
| E-E2 | The owner's row has "Turn on texts"; its dialog names the reseller, the number and who pays, and says that nothing goes out until an account is connected (T36). "Keep off" changes nothing. "Turn on": "Texts on", the toast, "Stop texts". Stop: one press, the line goes. Held: the button is disabled (T32), and whoever goes to another control meanwhile stays there. A name of markup is text in the row, the dialog's title and the toast (T27). At 390 px the card has the line and the button | demo | no button |
| E-W3 | `smsKindText`; `smsOutcome` for every state and every reason, the words of 3.8.3 exactly; a reason and a state of a newer API (T37) | `sms-messages.test.ts` | stub |
| E-W4 | `proxy.ts` matches every page under Settings; `settings/texts/page.tsx` is inside `OwnerOnly`; the new components are under the line limit and parse no input (T30, T35) | `structure.test.ts` | the matcher has `/settings` alone |
| E-E3 | With texts on and an account connected, a confirm makes a row "Waiting", and the hook shows every other state and reason with its sentence. The order's number opens the order. The page has no mobile number and no words of a text, and the fake's rows have the fields of `SmsMessageView` and no other (T38). Empty state with "Go to resellers". 51 rows. The first read fails: the sentence. At 390 px: cards | demo | no page |
| E-E4 | Staff: no "Text messages" on any screen they can open, "Only the owner can open this page" at `/settings/texts` with no request for the list, no "Turn on texts", and "Stop texts" works (T35). In front of an older API: "not available yet" in the section and on the page, and no line or button on a reseller's row | demo | guards where they pass at once: they fail when `OwnerOnly` is taken off the page, and when the button ignores the role |
| E-R1 | Real stack, on the stand-in: the owner connects with a key the spec makes, turns a reseller on and confirms an order. Between 07:05 and 20:55 in Manila the stand-in got one text, to `639…`, with no link, and the row reads "Sent"; at any other hour the row reads "Waiting" or "Sent" and the stand-in got at most one (decision 43). The list's JSON has no number and no words (T38). A staff member stops the reseller and is 403 on the five operations of the owner (T35). A second owner lists nothing and is 404 on starting the first one's reseller (T39). No file holds a key (T40) | real `sms.spec.ts`, `staff.spec.ts` | a guard of the whole: it fails when the API of the run is not pointed at the stand-in |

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
- **D.** `refactor: the counts of the navigation leave the shell` (`use-nav-counts.ts`,
  `nav-counts.ts` with the words of Orders; no test changes). Then six cycles:
  1. the link and its count: D-W1, D-W2, D-W6, D-E1;
  2. the list: D-W3, D-E2;
  3. marking as read: D-W4, D-E3;
  4. the email switch: D-W5, D-E4;
  5. staff, a removed member and an older API: D-E6 (`test:` alone where all of it is a guard);
  6. the real stack: D-R1 (`test:` alone).

  `docs:` the playbook (PI19: D built; SF8 merged as county #80), `web/e2e-real/README.md`, and the
  copy of the UI design spec: section 4's Navigation gains Notifications, and its Toggle row reads
  "Products, and a member's own email" (decision 30).
- **E.** `refactor: the dialogs of a reseller's link leave the Resellers page`. Then five cycles:
  1. the account on Settings: E-W1, E-E1;
  2. a reseller's texts: E-W2, E-E2;
  3. the list of texts: E-W3, E-W4, E-E3;
  4. staff and an older API: E-E4 (`test:` alone where all of it is a guard);
     before it, the audit log's words for what the API records of texts, which this plan had not seen
     (`audit.ts`, `audit.test.ts`, one story of demo);
  5. the real stack: E-R1 (`test:` alone), with the stand-in and the settings of the run.

  `docs:` the playbook (PI19 built), `web/e2e-real/README.md` (the fifth process and its port, the
  two specs), the UI design spec's copy (section 6.6: the row's line and its two actions; 6.8: the
  sections of Settings).
- **Checks for D and E**, one at a time, on the last commit: `npm ci`, `npm run lint`, `npm test`,
  `npm run build`; the fake-API browser tier, and again with the wider font; the real-stack tier on
  the jar built for #80. No Gradle run: `api/` does not change.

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

**Of the screens (D and E), decided on 2027-01-02.** Also by Claude under Jason's delegation of
2026-12-30, and none is Jason's own answer. ADR 0028 does not have them: they are of the look and the
words, and the playbook gets them in the `docs:` commits of D and E. Nothing built and merged is
changed by any of them.

27. **"Notifications" is a link of the navigation, second, after Orders, for every member.** The
    orchestrating session's note asks for a group of `navGroups`; the place in it is decided here. On a
    phone the links scroll sideways and only the first few are seen, and a count that is out of view
    tells nobody. Overrule by moving one line of `NAV` in `roles.ts`.
28. **The link is always there, also in front of an API without notifications.** The count of Orders
    does the same: no number. A link that appears late would push every other link aside. Overrule by
    `roleNamed`-like hiding until the first count came.
29. **A new notification is not announced**: no live region, no toast, no sound, no changed title. It
    would be read aloud every 30 seconds to someone who is working an order (ADR 0004: the dashboard
    learns by its poll). Overrule by a polite status that speaks only when the number rises.
30. **The email switch is on the Notifications page, above the list, and it is a switch.** Every email
    already sends its reader to `/notifications` to turn it off, so it must be seen there at once. It
    takes effect when pressed, which is what a switch says and a checkbox does not. The UI design spec
    gives the toggle to "Products and nothing else": D's `docs:` commit widens that row of the copy in
    this repository, and the same line is owed to the design text in county-architecture. Overrule by
    a checkbox with a Save button, or by moving the card under the list.
31. **Two lines beside the switch, and no more**: where the emails go, and "At most 100 emails a day
    go out for the whole business. Everything always shows in this list." Not the 50 of one reseller,
    the 10 events or a limit of the deployment, which stays Jason's to set. Overrule by the text of
    `emailSwitch`.
32. **The address shown is the one `GET /me` gives**, which the shell reads anyway. With none, the
    card says so and the switch still works, because the API takes the setting either way. Overrule by
    disabling the switch without an address.
33. **One sentence and one link for each notification**, with the reseller's name in it. An accepted
    quote leads to its order, which is what has to be confirmed next, though its email leads to the
    quote. An online payment does not say that the reseller paid: anybody with the link can. Overrule
    by the table of 3.8.2.
34. **The time of a row is a date and a 24 hour clock** ("Sat, 2 Jan 09:12"), by the helper the
    audit log uses. The order list's "9:12 AM" or "Tue 3:40 PM" would mislead for a row of three weeks
    ago. Overrule by a helper of its own.
35. **Nothing is marked by looking.** Only "Mark all as read" marks, and it marks what is on the
    screen. A member who opens the page on a phone and is called away has not read it. Overrule by
    marking when the page opens, which is one call in the page.
36. **A kind, a state or a reason that this web does not know is shown in general words**, never as
    the API's own word and never as a blank row. The API is released before the web. Overrule: none
    cheaper.
37. **The account is on Settings, the list of texts on a page of its own under it, a reseller's switch
    on the reseller's row.** The list has five columns and Settings is 480 px wide. It has no link in
    the navigation. Overrule by a section of Settings with cards at every width.
38. **The key field is the PayMongo one again** (password, `new-password`, no spelling check, never in
    state), **and it is emptied after every answer, a refusal included.** The orchestrating session's
    note asks for "cleared after sending"; the PayMongo form empties only on success, and is left as
    it is. A pasted key keeps spaces at its ends often, so those are dropped. Overrule by keeping a
    refused key in the field.
39. **Replacing needs the key again, also to change only the sender name.** `PUT /settings/sms` takes
    both and county never has the key to send back. The stored sender name is put in its field.
40. **Turning texts on asks, stopping does not.** Turning on spends the wholesaler's money and texts a
    person, so the dialog shows the name and the number; stopping is what a reseller asked for and the
    owner can undo it. The UI design spec asks only before a cancel; Block and Reissue ask too.
    Overrule by one press for both.
41. **"Nothing goes out until a Semaphore account is connected" is a fixed sentence** in the dialog and
    on Settings, whether one is connected or not. Staff may not read the connection, and a read of it
    on Resellers would be one more request and one more failure to word for one sentence. Overrule by
    reading `GET /settings/sms` on Resellers for the owner.
42. **The words of each state and reason are those of 3.8.3.** "Sent" carries no sentence on its row
    because the page says once, above the list, what it means. "Not known" says that the reseller may
    or may not have the text and that county does not send it again. Nobody outside the project has
    read them yet: the orchestrating session's note asks for that, and it is Jason's to do or to ask
    for. To try with them: "When" is when the order was confirmed or cancelled, not when the text went,
    so one that waited for the morning reads "Sent" beside a time in the evening. Overrule by the table.
43. **The real-stack test of a text asserts by the hour in Manila.** The API of that tier reads the
    real clock and sends only from 07:00 to 21:00. In the day the test requires one text at the
    stand-in; at night it requires "Waiting" and none. Every state is shown at every hour on the fake
    API, and the sending itself is held by the API's own tests. Overrule by a clock setting of the
    API, which is API code and a work item of its own.
44. **The real stack runs its rounds every 2 seconds** (`COUNTY_DISPATCH_EVERY`), for that tier only.
    At 30 seconds a test would wait for most of its minute. Overrule by the value in
    `playwright.real.config.ts`.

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
6. Of the screens. Answered by PR E: `COUNTY_DISPATCH_EVERY=2S` and `COUNTY_SEMAPHORE_API_URL` reach
   the API of the real-stack run as `COUNTY_PAYMONGO_API_URL` does, and with the second pointed at a
   port where nothing listens the spec fails.
   Answered by PR D: the wider font of the second browser run leaves "Notifications" and its pill in
   view at 390 px beside "Orders" with a count. At 1280 px twelve links with two counts did not fit
   the bar, which this plan had not seen, so each has less room beside it from 900 px up. In the
   wider font they then fit one row with one digit on each count. With two digits on both counts, or
   "99+" on Notifications, they wrap to a second row, and with two digits on one count on three pages.
7. No attribute stops every browser from offering to keep what is typed into a password field. The
   key field is as the PayMongo one, which the reviews of PI17 passed.

### 6.4 Open for Jason (does not block)

- Should the owner's email be on from the start?
- Should a mail name the reseller?
- Should editing a reseller's mobile number switch their texts off?
- Is "delivered" worth a text, at the wholesaler's cost?
- A limit of email for the whole deployment. No screen mentions one.
- Somebody who knows nothing of Semaphore reads the words of 3.8.3, the column "When" among them
  (decision 42).
- Should email wait for an address that Google says is verified? county stores the address of a sign-in
  without that word. It matters for a Google account on an address of another provider only.

## 7. Playbook row (added by PR A's docs commit, updated by each PR)

`| PI19 | Notifications (parity increment 19): what resellers and payers did, in the dashboard; by
email to a member who asks; by text to a reseller, on the wholesaler's own Semaphore account | P1;
priority proposed, not set by Jason (accepted as parity increment 19 by ADR 0020) | <state>
(`docs/superpowers/plans/2027-01-01-notifications.md`; five pull requests) | PI17, ADR 0028 |`
