# Plan: a daily ceiling of email for each business

Date: 2027-01-02. Work item: `SF8` of `docs/agent-playbook.md`: "A limit of the emails a business can
make in a day ... to be built before email is set up on a deployment where strangers can sign up: the
10 events a day that make email are for each reseller, so a business is bounded only by 10 times its
links times its members with email on, and all businesses share the quota of the one mail provider. A
ceiling for each business and day closes it". Governing: ADR 0028, Decision 11 ("A ceiling for each
business is to be built before email is set up on a deployment that is open to sign-up"), Decisions 10,
12 and 23, and its Security row "A business with many links uses up the mail provider's quota ... Open".
Plan of PI19 (`2027-01-01-notifications.md`): T4, decisions 8, 23 and 25.

**Written against `main` at `545cdd8`** (migrations to V39). The code was read, not built. One pull
request, branch `sf8-email-limit`, `api/` and docs only. No ADR: the accepted one asks for this, and
nothing here weakens a rule. ADR 0028 is not edited.

## 1. Scope and non-goals

In scope: `EmailFanOut` makes no email of an event that would take its business past a ceiling of the
day, and no reseller's events can take more than half of it.

Out (not traceable to SF8 or ADR 0028):

- No migration, no index: SF7 stays a work item of its own (section 4).
- No endpoint, no field of an answer, no OpenAPI change, no screen (PI19 D says the limit in words).
- No setting of the deployment: the numbers are constants. No log line for a dropped email.
- No ceiling over all businesses of a deployment, and nothing for texts (their limit is ADR 0028, 16).
- No lock, and no taking the businesses in turn within the 20 emails of a round (decision 25 of PI19).
- `NotificationLists` is not touched.

## 2. Threat model

**Assets.** The quota of the one mail provider, which all businesses share, and which it counts by a day
of its own and not Manila's (decision 2); a member's mailbox; the email a business gets about its other
resellers. **Entry points.** None is new: an event is written by
an act of a link or a payer (six kinds), and a member's switch decides who gets it. The fan-out runs on
a timer and takes no request. **Actors.** A reseller holding a link; an owner, who may be a stranger
that signed up; the owner of another tenant; an anonymous caller, who reaches none of this.

| # | Abuse case | Control | Test |
|---|---|---|---|
| A1 | An owner with many links and members makes email without bound and uses up the provider's quota | 100 emails a business and Manila day; the rest are never made | 2, 3 |
| A2 | One link, in a business where many have email on, uses up the day and so silences the email about everybody else's orders | One reseller's events make at most 50 of the 100, or the emails of its first event if those are more (51 at most) | 8, 9 |
| A3 | Another business's emails count against mine, or its full day stops mine | The count is by `tenant_id` and reseller of the event's own row; nothing of it comes from a request | 7 |
| A4 | A member turns email off and on, or an email is tried again, to free room or to count twice | One row of `email_delivery` counts once, whatever its state and however often it was tried; an event is seen to once | 4 |
| A5 | Two pods see to events of one business in the same moment | No lock. Each other pod can add the emails of one event (section 3, rule 6) | 6, 10 |
| A6 | What is dropped is told to somebody: a log line for each, a failing round, an answer | Nothing is told: the event is closed as seen to, the round counts it as nothing unsent, `DispatchLog` gets no method | 2, `NoLoggingTest` as it is |
| A7 | A link times its events around midnight for a second day's worth | The day is the Manila day of the event's own `at`, which the server's clock wrote | 5 |

**Not closed, and said in `deploy/README.md`.** (a) A stranger who signs up many businesses gets 100 a
day of each: nothing here bounds the deployment. (b) Two resellers together can use up a business's day.
(c) A5's surplus. (d) Found in the build: where all 51 members a business can have want email, one
event makes 51, a second would pass 100, and so one link still uses up that day (rules 3 to 5 as they
are, accepted under decision 3). With 50 members or fewer another reseller's event fits beside one
link's with one pod; two that meet can give one link two events' worth (A5), and then it may not.

## 3. Design

### The rule, in exact words

1. **What is counted.** Rows of `email_delivery`: one email to one member of one event. A row counts
   once from when it is made, whether it was then sent, skipped, is waiting or is being sent, and
   however often it was tried. An email that arrives twice (ADR 0028, 12) is one row.
2. **Over what day.** The Manila day of the event's `at`, from 00:00 to the next 00:00, as for the 10
   events of a reseller. An email belongs to the day of its event, not to the day it is made or sent.
3. **The ceiling.** An event makes email only if the emails already made of its business's events of
   that day, and one for each member who wants it now, are together at most **100**.
4. **A reseller's half.** It also makes email only if the emails already made of that reseller's
   events of that day, and its own, are together at most **50**, or none was made of that reseller's
   that day. (A business has at most 51 members, so a first event always fits.)
5. **All or none.** An event that passes either makes no email for anybody. It is closed as seen to
   (`dispatched_at`), stays in every member's list, and is never mailed later, the next day either.
   Each event is judged alone: a later one that fits, because fewer want it, still goes. The 10 events
   of a reseller (ADR 0028, 11) hold as before.
6. **Two replicas.** A round counts what is committed when it looks, after it took its event, and
   takes no lock for it. Pods see to different events, so with P pods a business can have
   100 + (P - 1) x (the members who want it) in a day, and a reseller likewise over its 50: with 3 pods
   and 3 such members, 106.

### Classes (`api` → services → `domain` unchanged; no resource class touched)

- `domain/NotificationRules`: `EMAILS_A_DAY = 100`, `EMAILS_OF_A_RESELLER_A_DAY = 50`, a record
  `EmailDay(long earlierOfReseller, long madeOfBusiness, long madeOfReseller)` and
  `static boolean makesEmail(EmailDay day, int wanting)`, which holds rules 3 to 5 and the 10 events.
- `persistence/EmailDays` (new, package-private): the count alone. One parameterised statement over
  `notification` of one business and day, left-joined to `email_delivery`, answers the three numbers.
  The existing `EARLIER_THAT_DAY` count moves into it, so an event still costs one walk.
- `persistence/EmailFanOut`: `seeTo` asks `EmailDays` and `NotificationRules.makesEmail` in place of
  `withinTheDaysLimit`. It takes the event, then reads who wants it, then counts, then inserts.
- No oversized class is touched (`EmailFanOut` has 73 lines); the query is split off, not grown in.

### Migrations: none

The count needs no column: the day is the event's, and `email_delivery_once (notification_id, user_id)`
joins the emails to it. It walks a business's notifications by `(tenant_id, id)` as the count of
today does, once for each event, so it adds no walk. That walk grows with the years: it is SF7, which
stays P3, and whose index would take a lock on `notification` against every placement. So no lock
argument is needed. **Version skew:** nothing stored changes. While pods of both releases run, an old
one makes email without the ceiling; the new ones count those rows too. A rollback needs no statement,
but it takes the ceiling away, which `deploy/README.md` says.

### Lock targets and OpenAPI

None is new. The fan-out still holds one row of `notification` as its only lock (`api/README.md`, lock
order 6). The contract does not change; `verifyOpenApi` stays green, and so do `AccessTable`,
`StaffAccessApiTest` and `OwnerAuthApiTest`.

## 4. Test list

No endpoint changes and no field is validated, so there is no isolation test of an endpoint and no
rejection test: test 7 is the isolation case. Fixtures: `EmailFixtures.made(...)` (new, test code)
writes events that were seen to and their emails in a given state. Tests run at a pinned clock.

| # | Test | Behaviour | Fails first because |
|---|---|---|---|
| 1 | `NotificationRulesTest.anEventMakesEmailWhileItsBusinessStaysWithinAHundred` | 99 made and 1 wanting: yes. 100 and 1: no. 98 and 3: no | `makesEmail` throws `UnsupportedOperationException` |
| 2 | `EmailCeilingApiTest.theHundredAndFirstEmailOfADayIsNotMade` | 99 made; two events: one email goes, the second event has no row of `email_delivery`, is seen to, is in the list, and the round answers 0 | 2 emails are sent |
| 3 | `EmailCeilingApiTest.anEventGoesToEveryoneWhoWantsItOrToNobody` | 99 made, owner and one staff want it: nobody gets one | 2 emails are sent |
| 4 | `EmailCeilingApiTest.anEmailCountsOnceWhateverBecameOfIt` | 100 made, as sent, skipped, being sent, and waiting after 3 tries: the next event makes none | 1 email is sent |
| 5 | `EmailCeilingApiTest.theDayIsManilasAndTheNextOneBeginsAgain` | 100 made of events up to 23:59:59: an event at 00:00:00 makes email, and one at 23:59:59 that is seen to after midnight makes none | the late one makes email |
| 6 | `EmailConcurrencyTest.anotherRoundAddsAtMostTheEmailsOfOneEvent` | 98 made, two want it, three events wait; a whole round runs before each statement of another: never more than 102 rows, every event has 2 or none, no round throws | 104 rows |
| 7 | `EmailCeilingApiTest.aBusinessAtItsCeilingLeavesAnothersEmailGoing` | One business has 100; another's event makes email | Guard: passes when written. Mutation for the commit body: count without `tenant_id`, then 0 emails |
| 8 | `NotificationRulesTest.oneResellersEventsMakeAtMostHalf` | Of the reseller 40 made and 10 wanting: yes. 41 and 10: no. None made and 51 wanting: yes. 51 and 51: no | `makesEmail` answers yes (assertion) |
| 9 | `EmailCeilingApiTest.oneLinkCannotUseUpTheDayOfItsBusiness` | Ten members want it; one link places and cancels six times, then another reseller's order is placed: 60 emails, 10 of them of the other's | 100 emails, none of the other's |
| 10 | `EmailConcurrencyTest.anotherRoundAddsAtMostTheEmailsOfOneEventToAResellersHalf` | As 6, of a reseller who made 48 of the 50: never more than 52 | Guard, added after the final review. Mutation for the commit body: no reseller's half, then 54 |

The suite as it is (`EmailLimitApiTest`, `EmailRoundApiTest`, `EmailConcurrencyTest`) is the
regression test of the 10 events, and no test of it changes.

## 5. Commit sequence

1. `test: a business's emails of a day have a ceiling` (1 to 6; the signature that throws).
2. `feat: a business's emails of a day have a ceiling`. Then the full API suite.
3. `refactor: the counts of a day are one statement of their own` (`EmailDays`).
   In the build: a correction of test 2 before commit 2, and a `fix:` of this commit before commit 6, which
   named a parameter as `StatusLiteralTest` forbids.
4. `test: a full day of one business leaves another's email going` (7, guard, with its mutation).
5. `test: one reseller's events make at most half of a day's email` (8, 9).
6. `feat: one reseller's events make at most half of a day's email`. Then the full API suite.
7. `refactor:` only if something is left; else the body of 6 says there is nothing to clean up.
8. `docs: the ceiling of email for each business` (below).

Checks on the last commit: the full API build on a fresh schema. `web/` is not touched.

### Docs to change (commit 8)

- `api/README.md`, Notifications, "How many" and the paragraph on a round: rules 1 to 6.
- `deploy/README.md`, Email to members, "How many emails that can be": the ceiling, and what is not
  closed (section 2). "Keep `api.replicas` at 3 or fewer": a deploy in the day adds a pod for a moment.
- `docs/agent-playbook.md`: row SF8 built and under review; row SF7 says that the counts of
  `EmailDays` walk the same way; row PI19 reads "A, B and C merged, D and E (screens) not started;
  the restyling they waited for (#76) is merged"; the decisions of section 6 join the register, as Claude's.
- `docs/superpowers/plans/2027-01-01-notifications.md`, T4 and decision 25: one sentence that SF8 is
  this plan.
- Javadoc of `PaymentConnection.sealed`: drop ", and for no value" (left over from PI19 C).

## 6. Decisions

All are **decided by Claude under Jason's delegation of 2026-12-30** ("take over, decide for me from
this point moving forward"), not by Jason. He can overrule each.

1. **Emails are counted, not events.** Up to 51 members can want one event, so a number of events
   bounds no number of emails. Overrule by counting events, which multiplies by the members.
2. **100 a business and day, a constant.** Free plans of mail providers give 100 to 300 a day, and a
   per-tenant daily cap that stops and starts again the next day is what other products do (read on
   2027-01-02: Jira Cloud Free, 100 a day for a site). With two members wanting it that is 50 events a
   day. The limit is for the Manila day of the event, while a provider counts by its own day and an
   email is tried for 24 hours. So one business can send 200 in one day of the provider, and 300 after
   a day in which the server took nothing; `deploy/README.md` says to choose a plan by that. Overrule
   by the constant.
3. **One reseller at most 50, or its first event.** Without it the ceiling would hand one link, in a
   business where ten want email, the power to silence a whole day. Two links together still can.
   Overrule by the constant, or by dropping rule 4.
4. **All or none, and never later.** A part would go to whoever has the lowest id, every day. Mailing
   it the next day would be stale and would eat that day. Overrule by mailing in the order of joining.
5. **What was made counts, sent or not.** So nothing a member or a failing server does frees room,
   and the count needs no state. Overrule by counting `sent` only, which lets a failing day pile up.
6. **The day of the event.** It is the day the 10 events use, and the only time the rows have.
7. **No lock; a surplus of one event for each other pod.** The fan-out stays the only lock of its
   transaction (lock order 6), as decision 23 of PI19 has it for the 10 events. Overrule by an advisory
   lock for each business in `EmailFanOut`, which is exact and makes one round wait for another.
8. **No migration; SF7 stays open.** The count costs what today's does. Overrule by building SF7 first.
9. **Nothing is said of a dropped email**, in the log or in an answer. The list has the event. PI19 D
   says the limit in words.

**Left for Jason; nothing in the build waits for it.** A ceiling over all businesses of a deployment
(section 2, a), which is what open sign-up would still need against many sign-ups; and whether the
numbers go into an ADR.
