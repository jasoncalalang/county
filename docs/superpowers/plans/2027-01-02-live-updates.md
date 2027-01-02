# Plan: live updates of the dashboard (parity increment 20)

Date: 2027-01-02. Work item: row 20 of the parity roadmap (`county-architecture`,
`design/2026-12-01-itemcount-parity-roadmap.md`): "Live updates | Server-sent refresh signal, not a
second data channel | M | ADR superseding 0004 (PD10 decided)". `docs/agent-playbook.md` has the
decision (PD10) and no row for the item yet; the docs commit of pull request A adds it.
Governing: ADR 0021 PD10 (accepted, binding): "The dashboard opens one event stream. An event says only
that something changed; the data still comes from the existing endpoints. The 30 second poll stays as
the fallback when the stream is down. The reseller's page gets no stream ... The stream sends a comment
line about every 15 seconds, and the route is served unbuffered and uncompressed. It adds no
infrastructure beyond Postgres." ADR 0029 (proposed, branch `adr-0029` of `county-architecture`)
supersedes ADR 0004 and says how a second replica signals. ADR 0013 and 0015 (lock order), ADR 0022
(roles), ADR 0010 (the bearer token), ADR 0009 (an older release starts on a newer schema).

**Written against `main` at `417b2da`** (migrations to V39, Quarkus 3.40.2.1). The code was read, not
built, and nothing was run. Two pull requests: **A** `pi20-live-api` (`api/`, docs), then **B**
`pi20-live-web` (`web/`, docs). A is released before B.

## 1. Scope and non-goals

In scope:

- A. The database tells every pod which business was written to. `GET /api/changes` is an event
  stream for a member of a business: a frame that says "changed", and a comment line every 15 seconds.
- B. The dashboard holds one stream for each visible tab. On "changed" it runs again the loads that
  the 30 second poll already runs, and nothing else.

Out (not traceable to row 20, PD10 or ADR 0029):

- No data, no kind of change, no id and no count in a frame. No `Last-Event-ID`, no replay of what was missed.
- Nothing for a reseller's page, the set-up screen or the sign-in screen.
- The poll is not stopped, slowed or changed. `Freshness` is not changed.
- Screens that load once stay so: an order's page, quotes, resellers, products, price tiers,
  production, purchasing, receiving, reports, settings, staff, the audit log. (Section 6, decision 9.)
- No ticket, no cookie, no token in an address. No `EventSource`.
- No new runtime dependency, no Helm value, no annotation, no NetworkPolicy change, no setting of a
  deployment. The numbers are constants.
- No rate limit. No metric, no admin screen of open streams.
- No sharing of one stream between tabs (Web Locks, `BroadcastChannel`).

## 2. Threat model

**Assets.** The moment at which a business is written to (the only thing a frame tells); a pod's
sockets, memory and its one listening connection; the API's capacity for reads, which every frame
turns into requests; what a person is typing. **Entry points.** `GET /api/changes` (new);
the Postgres channel `county_changed`, which whoever holds the database role can write to; every
existing write, which now makes a signal. **Actors.** Owner; staff; a member who was removed; a
reseller holding a link; an anonymous caller; the owner of another tenant, who may be a stranger that
signed up.

| # | Abuse case | Control | Test |
|---|---|---|---|
| T1 | An anonymous caller opens the stream | `@Authenticated`: 401, as every dashboard operation | 14 |
| T2 | A signed-in person without a business opens it | `@Requires(Access.MEMBER)`: the same 404 | 15 |
| T3 | A reseller uses their link to listen | No operation under `/api/order/{token}` streams; the link is no bearer token: 401 | 16, 17 |
| T4 | The owner of another tenant hears my business | The business comes from the verified subject; a frame goes only to streams of the business the database named | 18 |
| T5 | A frame carries data, or tells staff what kind of thing changed | Two constant frames and nothing else: `data: changed` and a comment. No field is read from a request or a row | 13, 19 |
| T6 | Staff learn that something only the owner reads was changed | Tables only the owner reads do not signal (`LiveTable.SILENT`). What is left is said in section 3.2 | 2, 20 |
| T7 | A removed member goes on listening | Every 15 seconds each pod reads again who the people of its streams are, in one statement, and ends the streams of those who are no longer that member of that business | 10 |
| T8 | A stream outlives its token | The stream ends 30 seconds before the token's `exp`; a token without `exp` opens none | 9, 21 |
| T9 | One person opens streams without end (anyone can sign up a business) | 4 for a person and 500 for a pod; the next is refused, 429 and 503, and holds nothing | 7, 8, 22 |
| T10 | A client that reads slowly or not at all fills memory | At most 16 frames wait for one stream; the 17th ends it. A closed connection takes its stream away | 11, 23 |
| T11 | A stream holds a database connection or a worker thread | The method returns and the frames are written by the server's own threads; the beat uses a connection for one statement every 15 seconds | 24 |
| T12 | A link that places and cancels in a loop multiplies the reads of every open tab | A pod sends a business at most one frame a second; a tab reloads at most once in 5 seconds | 6, 33 |
| T13 | A read that writes makes a loop: signal, reload, write, signal | Guard: none of the reads a signal runs makes a signal | 3 |
| T14 | Somebody with the database role, or another schema in the same database, sends a payload | The payload names the schema; the listener takes only `<its schema>:<a number>` and only for streams it holds | 5 |
| T15 | A token, a subject or an id reaches a log or an address | `LiveLog` takes numbers and enums only; the browser sends the token in a header, to `/api/changes` without a query | `NoLoggingTest`, 36 |
| T16 | What changed rolled back, and a signal went out all the same | Postgres sends a notification only at commit | 4 |
| T17 | Many tabs wake at one signal, or at a restart, and ask together | Jitter of up to 1 second before a reload and of up to 3 seconds before the first reconnect; then a growing wait | 32, 34 |
| T18 | A reload overwrites what someone types, moves the focus, moves rows under a finger or is read aloud | Only loads the poll already runs; a reload waits while a pointer is down and for 2 seconds after the last key, pointer or scroll; no toast, no live region, no call to `focus` | 33, 41, 42 |
| T19 | The stream signs somebody out, or loops on an API that refuses it | A refusal is quiet: the tab waits 5 minutes and the poll goes on. Only the poll's own 401 signs out | 35, 43 |
| T20 | A hidden tab, or six tabs under HTTP/1.1, use up the browser's six connections | A hidden tab closes its stream; a person has at most 4 on a pod | 37 |

**Not closed, and said in `deploy/README.md`.** (a) A removed member can get frames for up to 15
seconds more: moments, no data. (b) The caps are for each pod, so a person can hold 4 times the pods.
(c) T6's rest (3.2). (d) All commits that signal run one after another (3.1).

## 3. Design

### 3.1 How a pod learns of a change: triggers and `LISTEN`, one mechanism

Compared (evidence in ADR 0029 and its research note):

| | What it misses | Cost idle, and with pods | Adds to writers, migrations, locks |
|---|---|---|---|
| After the commit in the pod, and `NOTIFY` for the others | Every writer that forgets to say so; the rounds of the timer | None; two paths to test | A call in about 60 service methods; or a rule for each new one |
| Each pod asks `audit_entry` and `notification` every second | Whatever writes neither: an order's status (`order_event`), stock movements, production runs, receipts, payments, delivery reports, transfers (`AuditTable.NOT_RECORDED`, "recorded elsewhere"), and a round. An id that commits after a higher one was seen | One statement a second for each pod, also with nobody connected | Nothing if two tables were enough; they are not. Ten tables, or a new table written by triggers, which then needs pruning and an answer for ids out of order |
| **Triggers that `NOTIFY`; each pod `LISTEN`s** (chosen) | Nothing that commits: a rollback sends nothing, the order is the order of commits, a round and another pod are the same as a request. What is sent while a pod's connection is down is lost: on return every stream gets a frame | Nothing at idle. One connection for each pod | V40. Nothing in the Java writers. No row lock. Commits that notify take one lock of the whole database in turn |

The pod hears its own changes the same way, so there is no second path in process.

### 3.2 Which tables signal (V40)

`V40__change_signal.sql`: a function `county_changed()` that does
`pg_notify('county_changed', TG_TABLE_SCHEMA || ':' || tenant_id)` (with `IF TG_OP = 'DELETE'` for
`OLD`), one for `business` that uses `id`, and `AFTER INSERT OR UPDATE OR DELETE ... FOR EACH ROW`
triggers. Postgres folds equal notifications of one transaction into one. One transaction, with
`SET LOCAL lock_timeout = '5s'`: creating a trigger waits for the writers of its table, and a pod
that cannot get the locks fails its start and tries again.

- **Signal:** `business` and every table with `tenant_id` that is not silent.
- **Silent**, each with its reason in `LiveTable.SILENT` (test code, as `AuditTable`): `audit_entry`,
  `audit_change`, `staff_invitation`, `import_batch`, `payment_connection`, `sms_connection`,
  `sms_message` (only the owner reads them; the change they describe signals by its own table);
  `email_delivery` (nobody reads it); `notification_read`, `notification_setting` (a member's own).
- `notification` signals on `INSERT` only: a round's mark on it shows on no screen.
- `app_user` and `external_identity` have no business and no trigger.
- **What is left of T6:** a write to a row staff read in part (a purchase order's cost, a tier price)
  signals, so staff can learn the moment of it, not what it was.
- Rollback to the release before: V40 stays (ADR 0009), the triggers notify and nobody listens.

### 3.3 Classes (`api` → `persistence` → `domain`)

No oversized class is touched: the operation is a new resource class, not a method of
`OwnerResource`; `Views`, `Inputs` and `Results` gain nothing.

- `domain/LiveRules` (plain Java): `BEAT = 1 s`, `ALIVE_EVERY = 15 s`, `ENDS_BEFORE_EXPIRY = 30 s`,
  `STREAMS_OF_A_PERSON = 4`, `STREAMS_OF_A_POD = 500`, `FRAMES_WAITING = 16`;
  `enum Frame { CHANGED, ALIVE }`; `enum Admission { ADMITTED, PERSON_FULL, POD_FULL }`;
  `record Listener(long userId, long tenantId, Role role, Instant until)`;
  `static Admission admits(int ofPerson, int ofPod)`;
  `static boolean over(Listener l, Instant now)` (`until` less `ENDS_BEFORE_EXPIRY` is not after `now`);
  `static Optional<Long> tenantOf(String payload, String schema)`.
- `persistence/LiveStreams` (`@ApplicationScoped`, no Mutiny, no SQL):
  `Optional<Runnable> open(Listener who, Consumer<Frame> send, Runnable end)` (empty: full; the
  `Runnable` takes the stream away), `Admission admission(long userId)`, `void changed(long tenantId)`
  (marks it), `void changedAll()`, `void beat()` (sends `CHANGED` to the marked; every 15 seconds by the
  `Clock` sends `ALIVE`, ends what is `over`, asks `LiveMembers` and ends who is gone), `void endAll()`,
  `int open()`. Only `beat` and `open` send, so two threads never write one stream.
- `persistence/LiveMembers`: `Map<Long, Caller> of(Set<Long> userIds)`, one parameterised statement
  over `business.owner_user_id` and `staff_member`, in a transaction of its own, no lock.
- `persistence/ChangeListener`: holds one connection of the pool for the pod's life, unwrapped to
  `org.postgresql.PGConnection`; `void open()` (`LISTEN county_changed`, reads `current_schema()`),
  `int hear(Duration atMost)` (`getNotifications(int)`; hands each distinct business of its schema to
  `LiveStreams.changed`; answers how many), `void close()`. On an `SQLException` it closes, and the
  next `open` that succeeds calls `changedAll()`.
- `persistence/LiveTimer`: as `DispatchTimer`. `county.live.every=1S`, `%test.county.live.every=`
  (nothing runs in the tests, which call `hear` and `beat` themselves). Two daemon threads: one loops
  `hear(5 s)` and opens again after 1, 2, 4 up to 30 seconds; one runs `beat()` every second. At
  `ShutdownEvent`: `endAll()`, stop both, `close()`. Nothing thrown leaves a round.
- `persistence/LiveLog`: `lost()`, `back()`, `broke()`: constant lines, no argument. `NoLoggingTest`
  names it as the third class that logs.
- `api/OwnerLiveResource` (`@Path("/")`, `@Authenticated`, tag `Owner Resource`):

  ```java
  @Requires(Access.MEMBER) @GET @Path("changes") @Produces(MediaType.SERVER_SENT_EVENTS) @Blocking
  public Multi<OutboundSseEvent> changes(@Context Sse sse)
  ```

  It resolves the `Caller` (`Tenants.caller`), reads `exp` from the `JsonWebToken` (none: 401), throws
  `Problem` 429 "Too many open connections" or 503 by `admission`, and returns
  `RestMulti.fromMultiData(Multi.createFrom().emitter(e -> ..., LiveRules.FRAMES_WAITING))` with the
  headers below. The emitter sends `ALIVE` at once (so the answer's head goes out), registers with
  `LiveStreams.open`, and on termination runs the `Runnable`. `CHANGED` is
  `sse.newEventBuilder().data("changed")`, `ALIVE` is `.comment("")`. If `open` answers empty (a race
  with another request), the stream completes at once.
- Headers of the 200: `Content-Type: text/event-stream`, `Cache-Control: no-store, no-transform`,
  `X-Accel-Buffering: no`, `Referrer-Policy: no-referrer`. No compression (the API has none on).

**Quarkus classes relied on**, found in the jars of 3.40.2.1 under `~/.gradle`, not run:
`org.jboss.resteasy.reactive.RestMulti` (`fromMultiData(..).header(..)`); `SseUtil.serialiseEvent`
writes `getComment()` as a field without a name; `PublisherResponseHandler` cancels the `Multi` from
the response's close handler; `MultiCreate.emitter(Consumer, int)` (Mutiny 3.3.0);
`PGConnection.getNotifications(int)` (pgjdbc 42.7.14).

### 3.4 Who may open it, and what ends it

| Caller | Answer |
|---|---|
| Owner or staff of a business | 200, the stream of that business |
| Signed in, no business | 404 "Not found" |
| No token, a bad one, a reseller's link | 401 |
| A fifth stream of one person on a pod | 429, Problem Details |
| A 501st stream of a pod | 503, Problem Details |

There is no 403: nothing here is owner only. A stream ends: 30 seconds before its token expires
(Google's lasts an hour); within 15 seconds of the person's removal or of any change of their
business or role; when 16 frames wait; when the connection closes; when the pod stops.

### 3.5 Web (pull request B)

Logic in `web/lib/dashboard/`, each with unit tests; the hook and the shell only wire.

- `live-frames.ts`: `readFrames(rest: string, chunk: string): { rest: string; changed: boolean }`.
  A frame with a `data` line is a change; anything else only proves life.
- `live-pace.ts`: `retryIn(kind: "refused" | "lost", attempt: number, random: number): number`
  (refused: 4 to 6 minutes; lost: up to 3 seconds at first, then 2, 4 ... 60 seconds, each times
  `random`); `reloadAt(s: { now; asked; lastReload; lastInput; pointerDown; hidden; jitter }): number | null`
  (not while hidden or a pointer is down; no sooner than 5 seconds after the last reload, 2 seconds
  after the last input, and `jitter` of up to 1 second after the signal).
- `live-connection.ts`: `runLive(deps: { open(token, signal): Promise<Response>; token(): Promise<string | undefined>; sleep; now; random; hidden(): boolean; onChange(): void }, stop: AbortSignal): Promise<void>`.
  One `fetch` of `/api/changes` with `accept: text/event-stream`, `cache: "no-store"` and the bearer
  token; reads `response.body` with a reader. A 401 asks the session once for another token; any
  other answer but 200 is `refused`. No byte for 45 seconds aborts and is `lost`. A stream that
  opens after one was lost calls `onChange` once. It never calls `signOut`.
- `live-signal.ts`: `createSignal(): { subscribe(run: () => void): () => void; emit(): void }` and the
  React context that carries it (default: a signal nobody emits).
- `use-load.ts`: where `pollMs` is set, the load also subscribes to the signal. Nothing else changes,
  so every load that polls, and only those, follows the signal: the shell (`/me`, branches, the two
  counts), Orders and its counts, Notifications, Stock, a variant's stock, expiring lots, a lot.
- `_components/use-live.ts` (new) and `shell.tsx` (the provider, and `checkMe` subscribes): opens
  when the business is known and the tab is visible, closes on `visibilitychange` to hidden and on
  unmount, records the last input with passive listeners on the document.
- `web/lib/order-page` and `app/order` import none of it (`structure.test.ts`).
- `e2e/fake-live.mjs` (not grown into `fake-api.mjs`): `GET /api/changes` as the API answers it;
  `POST /test/changed` sends a frame to the open streams; `POST /test/live` sets a status to answer.
  The fake's own writes send no frame, so the existing suite runs as before (decision 12).

### 3.6 Lock targets, migrations, OpenAPI

- Lock order (ADR 0013, 0015): no row lock is new. V40 takes a table lock on each table for its moment.
- OpenAPI: `GET /changes`, `text/event-stream` as a string, with 401, 404, 429 and 503. It joins
  `AccessTable` as `MEMBER`. `StaffAccessApiTest`, `OwnerAuthApiTest` and `ContractOperations` call
  every operation and wait for its body: they get a way to call a stream that reads the head and
  closes (`LiveApi`, test code).
- `web/lib/api-types.ts`: nothing; a frame has no type.

### 3.7 Version skew, rollback, deploy

- API before web (the order of release): the old web never asks. Web before API, or an API rolled
  back: 404, the tab waits 5 minutes and asks again, the poll goes on, nothing is shown.
- Old and new pods together: the triggers are in the database, so an old pod's writes signal too.
- Proxies: the comment every 15 seconds is under ingress-nginx's 60 second read timeout and
  Cloudflare's 100; `X-Accel-Buffering: no` and `no-transform` ask for no buffering and no
  compression. No Helm value changes. The chart's tests do not change.
- A rolling deploy ends the old pod's streams; tabs come back within 3 seconds, spread out.

## 4. Test list

API tests run with the timer off and a pinned `TestClock`. Nothing sleeps for a fixed time: a test
blocks in `hear(5 s)` until the notification is there, then calls `beat()`, then reads a frame with a
deadline. That nothing came is shown by order: the silent act first, a signalling one after it, and
exactly one frame before the next `ALIVE`. Streams are read with the JDK's `HttpClient` (`LiveApi`).

### Pull request A

| # | Test | Behaviour | Fails first because |
|---|---|---|---|
| 1 | `LiveSignalTest.aWriteNotifiesWithItsSchemaAndBusiness` | A placed order, a confirmed order, a stock adjustment, a changed business: each brings `<schema>:<tenant>` | nothing arrives |
| 2 | `LiveSchemaTest.everyTableOfABusinessSignalsOrSaysWhyNot` | Each table with `tenant_id`, and `business`, has the trigger or a row in `LiveTable.SILENT`; `notification` on insert only | no trigger exists |
| 3 | `LiveSignalTest.noReadASignalRunsMakesASignal` | `GET me`, `orders`, `orders/counts`, `notifications`, `notifications/count`, `branches`, `stock`, `stock/{id}/movements`, `stock/{id}/lots`, `lots/expiring`, `lots/{id}`: none notifies | Guard after 1 is green. Mutation: a write to `branch` in `GET branches` |
| 4 | `LiveSignalTest.aChangeThatRollsBackNotifiesNothing` | A placement refused after its first insert: nothing | Guard. Mutation: `pg_notify` from a second connection |
| 5 | `ChangeListenerTest.itTakesOnlyItsOwnSchemasBusinesses` | `x`, `other:1`, `<schema>:`, `<schema>:1x`, a tenant with no stream: `hear` marks nothing; `<schema>:<tenant>` marks one | `hear` throws `UnsupportedOperationException` |
| 6 | `LiveStreamsTest.aBusinessGetsOneFrameABeat` | Five `changed` of one business, one `beat`: one `CHANGED` to each of its streams, none to another's | `beat` throws |
| 7 | `LiveRulesTest.aPersonHasFourAndAPodFiveHundred` | `admits(3, 10)` admitted; `(4, 10)` person full; `(0, 500)` pod full | `admits` throws |
| 8 | `LiveStreamsTest.theOneTooManyIsNotOpened` | The fifth `open` of a person answers empty and holds nothing; after one is taken away the next opens | `open` throws |
| 9 | `LiveStreamsTest.aStreamEndsThirtySecondsBeforeItsTokenDoes` | Clock at `until` less 31 s: stays. Less 30 s: `end` runs once and it is gone | stays open |
| 10 | `LiveMembersApiTest.aRemovedMemberIsEndedAtTheNextFifteenSeconds` | Staff removed; `beat` at 14 s: open; at 15 s: ended. The owner's stays. A user who is now of another business is ended | stays open |
| 11 | `LiveStreamsTest.aliveGoesEveryFifteenSeconds` | `beat` at 14 s sends nothing, at 15 s one `ALIVE` to each | nothing is sent |
| 12 | `ChangeListenerTest.afterItsConnectionWasLostEveryStreamGetsAFrame` | The connection is closed under it (`pg_terminate_backend`); the next `open` and `beat`: `CHANGED` to every stream | no frame |
| 13 | `LiveApiTest.aMemberGetsACommentAtOnceAndChangedAfterAWrite` | 200, the four headers, `:` first; after a write, `hear`, `beat`: exactly `data: changed` and a blank line | 404: no such operation |
| 14 | `LiveApiTest.nobodySignedInGets401` | 401 | Guard. Mutation: drop `@Authenticated` |
| 15 | `LiveApiTest.aPersonWithoutABusinessGets404` | 404 "Not found" | Guard. Mutation: `@Requires(SIGNED_IN)` |
| 16 | `LiveApiTest.aResellersLinkIsNoWayIn` | The link's token as bearer: 401 | Guard |
| 17 | `LiveContractTest.onlyChangesIsAStream` | One operation of the contract answers `text/event-stream`, and none under `order/{token}` | Guard |
| 18 | `LiveIsolationTest.anotherBusinessesWriteIsNotHeard` | B writes, then A writes: A's stream has one frame, B's has one | Guard. Mutation: `changed` sends to every stream |
| 19 | `LiveApiTest.noFrameSaysAnythingElse` | Over writes of six kinds, every byte of the stream is one of the two frames | Guard |
| 20 | `LiveApiTest.whatOnlyTheOwnerReadsIsNotHeardByStaff` | The owner invites somebody and saves an online payment key, then a product's name: staff's stream has one frame | Guard. Mutation: a trigger on `staff_invitation` |
| 21 | `LiveApiTest.aTokenWithoutAnExpiryOpensNothing` | 401 | 200 |
| 22 | `LiveApiTest.theFifthStreamIs429AndHoldsNothing` | 429 with Problem Details; `open()` is 4 | 200 |
| 23 | `LiveApiTest.aClosedConnectionTakesItsStreamAway` | The client closes; `open()` is 0 (waited for with a deadline) | Guard |
| 24 | `LiveApiTest.moreStreamsThanThePoolHasConnectionsAndAReadStillAnswers` | 13 streams of four people (the pool has 12); `GET orders` is 200 | Guard |
| 25 | `AccessTable`, `StaffAccessApiTest`, `OwnerAuthApiTest` | `GET changes` is `MEMBER`; staff and owner get 200, a stranger 404 | the table has no row |
| 26 | `LiveTimerApiTest.aWriteReachesAStreamWithNobodyAsking` | Timer on (`0.05S`): a write brings `data: changed`, and a comment comes by itself after the pinned clock moves 15 s | no frame |
| 27 | `LiveTimerApiTest.atAStopEveryStreamEnds` | `endAll()`: each stream ends cleanly | stays open |
| 28 | `NoLoggingTest` | `LiveLog` is the third class that logs, with no argument | it is not in the list |
| 29 | `LiveMigrationTest.v40AddsTheTriggersAndAnOlderReleaseStillWrites` | From V39 with rows: V40 applies, and a write without a listener commits | Guard |

### Pull request B

| # | Test | Behaviour | Fails first because |
|---|---|---|---|
| 30 | `live-frames.test.ts` a data frame is a change | `data: changed\n\n`, split over two chunks, with `\r\n`: one change | `readFrames` answers no change |
| 31 | `live-frames.test.ts` a comment is no change | `:\n\n` and unknown fields: none | Guard |
| 32 | `live-pace.test.ts` the wait grows and is spread | lost: at most 3 s, then 2, 4 ... 60 s times `random`; refused: 4 to 6 minutes | `retryIn` answers 0 |
| 33 | `live-pace.test.ts` a reload waits for quiet and for 5 seconds | Hidden or pointer down: null. Input 1 s ago: in 1 s. Reloaded 2 s ago: in 3 s. Else `jitter` | `reloadAt` answers `now` |
| 34 | `live-connection.test.ts` a stream that comes back reloads once | First open: no `onChange`. Lost, open again: one | none |
| 35 | `live-connection.test.ts` a refusal is quiet | 404, 429, 503 and a second 401: no `onChange`, no sign-out, next try after `refused` | it tries again at once |
| 36 | `live-connection.test.ts` the token goes in the header only | The address is `/api/changes`, no query; `authorization` is the bearer | Guard |
| 37 | `live-connection.test.ts` a hidden tab holds no stream | `hidden()` true: the fetch is aborted; visible again: open and one `onChange` | stays open |
| 38 | `live-connection.test.ts` 45 seconds of silence is a loss | No byte for 45 s by `now`: aborted, `lost` | stays open |
| 39 | `structure.test.ts` the reseller's page has none of it | No file under `lib/order-page` or `app/order` imports a `live-` module | Guard |
| 40 | e2e, fake: a signal brings a new order without the poll | Orders open, clock installed and not run to 30 s; an order is added, `POST /test/changed`: the row and the count show | the row is not there |
| 41 | e2e, fake: typing and focus stay | Text in the search box of Orders and in a stock dialog; a signal: the text, the focus and the open dialog are as before, the status region is empty | Guard |
| 42 | e2e, fake: a pointer held down holds the reload | Mouse down on a row; a signal; no request until it is up | Guard after 33 |
| 43 | e2e, fake: an API without the stream | `/test/live` 404: no toast, no error in the console, the poll still brings the row at 30 s | Guard |
| 44 | e2e, fake: screens that load once do not reload | An order's page open; a signal: no request for the order | Guard |
| 45 | `e2e-real/live.spec.ts` a reseller's order shows within 10 seconds | Owner on Orders; the reseller places one from the link in another context: the row shows in under 10 s (the poll is 30 s) | times out |
| 46 | `e2e-real/live.spec.ts` a removed member's tab leaves | Staff on Orders; the owner removes them: the tab is on `/setup` in under 10 s | times out |

No field is validated: the operation takes no input, so there is no rejection test. 18 is the isolation test.

## 5. Commit sequence

Pull request A. The full API suite runs after every `feat:`.

1. `test:` / `feat:` / `refactor:` a write to a business notifies its pods (1, 2; V40, `LiveTable`). Then `test:` guards 3, 4, 29.
2. `test:` / `feat:` / `refactor:` the listener takes only its own schema's businesses (5, 12).
3. `test:` / `feat:` / `refactor:` open streams: one frame a beat, the caps, the ends (6 to 11; `LiveRules`, `LiveStreams`, `LiveMembers`).
4. `test:` / `feat:` / `refactor:` `GET /changes` (13, 21, 22, 25; OpenAPI; `LiveApi`). Then `test:` guards 14 to 20, 23, 24.
5. `test:` / `feat:` / `refactor:` the timer listens and beats, and stops cleanly (26 to 28).
6. `docs:` `api/README.md` (Live updates; the lock order says none is new), `deploy/README.md`
   (section 7 below), `AGENTS.md` (one sentence), the playbook (row PI20, decisions of section 6).

Pull request B. Lint, unit tests and build after every `feat:`; both browser tiers at the end, the
fake one with the wider font too.

7. `test:` / `feat:` frames (30, 31).
8. `test:` / `feat:` the pace (32, 33).
9. `test:` / `feat:` / `refactor:` the connection (34 to 38).
10. `test:` / `feat:` / `refactor:` the dashboard follows the signal (40; `fake-live.mjs`, `live-signal.ts`, `use-load.ts`, `use-live.ts`, the shell). Then `test:` guards 39, 41 to 44.
11. `test:` the real stack (45, 46), with a `fix:` cycle for whatever they find.
12. `docs:` `web/README.md`, `e2e-real/README.md`, the playbook row.

## 6. Decisions

All are **decided by Claude under Jason's delegation of 2026-12-30** ("take over, decide for me from
this point moving forward"), not by Jason. He can overrule each.

1. **Triggers and `LISTEN`, nothing in process.** Reason: 3.1. PD10 says "One API replica signals in
   process"; here one replica hears itself through Postgres, which ADR 0029 states as a change of
   that sentence. Overrule by a call after commit in the writers, which misses the rounds.
2. **The listening connection is one of the pool's.** It has the pool's schema and credentials with
   no second copy; a pod has 19 for requests. Overrule by a connection of its own from the same settings.
3. **A frame says "changed" and nothing else.** A kind would tell staff that something they cannot
   read changed, and needs a table of kinds. Overrule by a kind for each screen.
4. **Silent tables.** Reason: T6. Overrule by letting every table signal, which is simpler and tells more.
5. **One frame a second for a business; one reload in 5 seconds for a tab.** Together "within a few
   seconds", and a storm costs a tab 12 rounds of reads a minute, not 60. Overrule by the constants.
6. **4 streams for a person, 500 for a pod, refused and not queued.** A cap on what is held at one
   time is a bound on a resource, as the 1 MB body and the pool are; it counts nothing over time, and
   the edge cannot see what is still open. A stream never ends by itself, so without it one sign-up
   holds sockets without end. Ending the oldest instead would make five tabs take turns for ever.
   Overrule by the constants.
7. **429 for the person's cap, 503 for the pod's.** Overrule by one status for both.
8. **15 seconds to end a removed member's stream**, with the comment line, in one statement for a
   pod. Overrule by asking at every frame, which costs a statement for each write.
9. **Only the loads that poll follow the signal.** They already reload in place under someone's
   hands every 30 seconds, so nothing new can overwrite a form. An order's page, quotes and the rest
   have forms open in the page and no rule yet for a reload under them. Overrule by a work item for
   each screen.
10. **The poll stays on while the stream is open.** A stream that a proxy buffers looks open and
    brings nothing; the poll makes that harmless. Overrule by slowing the poll once live is proven.
11. **A hidden tab closes its stream; tabs do not share one.** Overrule by Web Locks and a
    `BroadcastChannel`, if six visible windows under HTTP/1.1 ever matter.
12. **The fake API signals only when a test asks.** The 11 000 lines of `demo.spec.ts` count
    requests; the real-stack tier runs with real signals. Overrule by signalling from the fake's writes.
13. **Two pull requests, API first.** Overrule by one.

**Left for Jason; nothing in the build waits for it.** Deploying either pull request. Whether the
Cloudflare plan in use changes anything for long-lived requests (none is known to). Accepting ADR 0029.
Nothing here costs money or opens an account.

## 7. What an operator checks on a real deployment (for `deploy/README.md`)

Not tried here: there is no cluster and no Cloudflare in front of this machine.

- In the browser's network panel, `changes` stays pending for 5 minutes and shows a line every 15
  seconds. If lines come in bursts, something buffers: look for `proxy-buffering` in the ingress
  controller's ConfigMap and for compression rules in Cloudflare.
- An order placed from a link shows on Orders within a few seconds.
- `helm upgrade` with a tab open: the tab goes on updating after the old pod is gone.
- The database is reached directly, not through a pooler in transaction mode: `LISTEN` does not pass one.
- `select pg_notification_queue_usage()` stays near 0. A pod that hangs with its connection open
  holds the queue; at 8 GB every write would fail. The log says "lost" and "back" for the connection.
- V40 is best applied at a quiet hour: it waits at most 5 seconds for writers and then fails the start.

## 8. What the builder tries first

1. `@Blocking` with a returned `Multi`: the filter may read the database, and the worker thread is
   free once the method returns. A comment-only event is written as a comment line, with no `data`.
   The headers of `RestMulti` reach the wire, and `PrivateResponses` does not undo `no-transform`.
2. A pooled connection, unwrapped, blocks in `getNotifications(int)` and is never taken back by Agroal.
3. `@TestSecurity` with an `exp` claim of type long, and a stream read by `HttpClient` in a `@QuarkusTest`.
4. The Next.js rewrite of `npm run start` passes the stream through unbuffered and uncompressed
   (both browser tiers reach the API through it).
5. The real-stack tier as it is, with real signals, before any new spec: which specs change.
6. V40 on PostgreSQL 16 and 17, and the time of the whole suite with a trigger on every write.
