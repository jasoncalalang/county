# Plan: keep personal data out of SQL error logs

Date: 2026-12-12. Work item: `LOG1` — found by the final review of PI5 PR A
(county #39), which recorded it as "already on `main` and not part of this PR …
gets its own fix PR with a reproducing test". No ADR governs it.

## 1. Scope and non-goals

In scope: stop Hibernate writing the details of a rejected SQL statement — which
include a reseller's mobile number — into the log, and pin that with a test.

Confirmed defect, reproduced on `main` at `16027ba`: posting a duplicate reseller
mobile number emits

```
HHH000247: ErrorCode: 0, SQLState: 23505
ERROR: duplicate key value violates unique constraint "reseller_tenant_id_mobile_key"
  Detail: Key (tenant_id, mobile)=(1, +639171234567) already exists.
```

`api/src/main/resources/application.properties` already silences
`org.hibernate.engine.jdbc.spi.SqlExceptionHelper`, which is where
`HHH000247` lives. The note in county #39 points instead at
`org.hibernate.orm.jdbc.error`. That is not a class in
`hibernate-core-7.4.9.Final.jar` (checked), so reading the jar cannot confirm or
refute it: Hibernate resolves that string as a logger *name*, and a logger name
need not match a class's package. The reproducing test therefore reports the
logger name that actually emits the record, and the fix silences exactly that
one rather than guessing between the two.

Non-goals: no change to any response body, status code or OpenAPI schema; no new
endpoint, migration or dependency; no change to the log framework; the existing
category line stays.

## 2. Threat model

- **Asset:** reseller mobile numbers, which are personal data, plus order-link
  tokens if any statement carrying one is rejected.
- **Actors:** anyone who can read a log — operators, a log shipper, a support
  engineer, a future audit export.
- **Entry point:** any request that violates a unique or foreign-key constraint.
  `POST`/`PUT /resellers` is the one demonstrated.
- **Abuse case:** a constraint violation writes the offending key value into the
  log, so personal data leaves the database into a system with weaker access
  control and a longer retention period.
- **Control:** the emitting logger is silenced, and a test fails the build if a
  mobile number reaches any log record during a rejected request.

This restores the non-negotiable in `docs/agent-playbook.md` §1: "Never log
bearer tokens, order-link tokens or mobile numbers."

## 3. Design

`application.properties` gains the category that the reproducing test reports,
beside the existing `SqlExceptionHelper` line so both spellings stay covered if
Hibernate renames it. Test-only change otherwise: one new `@QuarkusTest` class
that installs a `java.util.logging.Handler` on the root logger, drives a
duplicate-mobile `POST /resellers`, and asserts no captured record mentions the
number. No lock target, no migration, no OpenAPI change.

## 4. Test list

1. `api/PersonalDataLoggingTest.duplicateMobileNumberIsNotWrittenToTheLog` —
   fails first with the offending record's `loggerName` and message in the
   assertion message, which is also how the category is identified.

## 5. Commit sequence

1. `test: a duplicate reseller mobile must not reach the log` — test only, red.
2. `fix: silence the logger that writes rejected SQL details` — properties
   only, green.
3. `refactor:` — expected to be skipped: a single config line with nothing to
   tidy, stated in the green commit's body.

## 6. Open questions

None blocking. For Jason: whether log retention and access for the deployed API
belong in the pre-launch checklist, since this control only stops the leak at
source.
