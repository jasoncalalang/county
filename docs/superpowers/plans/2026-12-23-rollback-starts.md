# Plan: a previous release starts on a newer schema (H3)

Date: 2026-12-23. Work item: playbook row H3. Governing decisions: ADR 0009 (Flyway migrates at
API start; migrations stay compatible with the previous release; "`helm rollback` is safe"),
ADR 0013 (Flyway owns the schema), ADR 0005 (tests run on a real PostgreSQL). One pull request,
branch `h3-rollback-starts`. No endpoint, no migration, no entity, no contract change, no web
change. Nothing is deployed.

Refreshed 2026-12-23 against the branch's base (`972e0ef`: main at county #42 plus one docs
commit), just before the build. Section 8 lists what was checked and the six corrections.

## 1. Scope and non-goals

The item, from `docs/agent-playbook.md` row H3: "A previous release does not start on a newer
schema, so a rollback after a migration never boots ... fails at boot with Flyway 'Detected
applied migration not resolved locally: 13, 14' ... this contradicts ADR 0009's '`helm rollback`
is safe' and the roll back row of `deploy/README.md` ... the fix needs a reproducing test (the
previous release's API started against a schema with a newer migration) and a decision on which
Flyway setting to use, for example `ignore-migration-patterns`/`ignoreMigrationPatterns=*:future`,
which is Jason's to take because it also lets an older release run on a newer schema".

The row reserved that choice for Jason (commit `46ee221`, written on 2026-12-03, the day of the
delegation). This plan does not take it for him: D1 is proposed, the build implements it so the
pull request can be reviewed whole, and Jason merging the pull request is him taking the
decision. Declining it means not merging (section 6).

In scope:

- `api/src/main/resources/application.properties`: one new line,
  `quarkus.flyway.ignore-future-migrations=true`, unprofiled, under `migrate-at-start`.
- One new test class, `api/NewerSchemaStartTest`.
- Docs that say what a rollback now does (section 3, Docs).

Non-goals:

- No ADR. The change makes the code do what ADR 0009 already says; it weakens no rule of
  `CLAUDE.md` (decision D5).
- "Missing" migrations and changed checksums stay errors. No `ignore-missing-migrations`, no
  `ignore-migration-patterns`, no `validate-on-migrate=false`, no `out-of-order`, no undo scripts.
- No chart, `Jenkinsfile` or workflow change: the setting ships in the image, not the chart (D3).
- No test that boots a second application, no test profile, no new dependency (D4).
- Releases already built are not changed: they still refuse a newer schema (section 3, Version
  skew). No rule for rolling back more than one release (Open for Jason 1).
- `docs/superpowers/specs/` and the ADRs are not edited.

### What was measured (planner, 2026-12-23; nothing committed)

Read with `javap` from the Gradle cache: `quarkus-flyway-3.40.1.2.jar`, `flyway-core-12.0.0.jar`.
Run: a scratch program on the same `flyway-core` and `flyway-database-postgresql` 12.0.0 jars,
PostgreSQL 16, main's V1..V14 in a throwaway schema, dropped afterwards.

| Question | Result |
|---|---|
| Why does it fail today? | `FlywayCreator` always calls `ignoreMigrationPatterns(...)`: with the explicit list when `quarkus.flyway.ignore-migration-patterns` is set, else with `*:Missing` and `*:Future` for the two boolean flags, both default `false`. So Quarkus passes an empty list and replaces Flyway's own default, which is `*:future` (`FlywayModel`). |
| Does the explicit list replace the flags? | Yes. When it is present the two flags are not read. |
| What does the start run? | `FlywayRecorder` calls `Flyway.migrate()` on the container's `Flyway`, which is also the injectable `@Default` bean (unremovable). `validate-on-migrate` defaults `true`. |
| Applied `9999`, no pattern | `FlywayValidateException`: `Detected applied migration not resolved locally: 9999.` |
| Applied `9999`, `*:Future` | `migrate()` returns, `migrationsExecuted` 0, one `WARNING` from `org.flywaydb.core.internal.command.DbMigrate`: `Schema "<schema>" has a version (9999) that is newer than the latest available migration (14) !`. The row's description, script and `installed_by` are not in it. The scratch program logged through `java.util.logging`; the application logs Flyway through SLF4J and the JBoss log manager, where the same record's level is `org.jboss.logmanager.Level.WARN` (name `WARN`, the same value 900). |
| Can the setting be changed without a rebuild? | Yes. `ignoreFutureMigrations()` is in `FlywayDataSourceRuntimeConfig`, so `QUARKUS_FLYWAY_IGNORE_FUTURE_MIGRATIONS` overrides the image's value at start. |
| Applied `0.5` (below the newest file) with or without `9999`, `*:Future` | Refused: `Detected applied migration not resolved locally: 0.5.` The message does not name 9999. |
| `9999` plus a changed checksum on V1, `*:Future` | Refused: `Migration checksum mismatch for migration version 1`. |
| A failed `9999` row (`success = false`), `*:Future` | Starts, with a second warning `contains a failed future migration to version 9999 !`. PostgreSQL runs each migration in one transaction and V1..V14 hold no non-transactional statement, so no such row can exist here; ADR 0009 already accepts the previous release on a partly migrated schema. |

Not measured: a Quarkus start with the property. T1 and the measured start in section 5 do that.

## 2. Threat model

No request path, credential, tenant boundary or stored row changes. Owner, staff member, removed
staff member, reseller holding a link, anonymous caller and owner or staff of another tenant gain
and lose nothing: no request reaches Flyway, no request field reaches `flyway_schema_history`,
and only the database role writes that table. No isolation test and no field rejection test
applies, because no endpoint and no validated field changes.

Assets: the availability of the API across a release and a rollback; the schema history as the
check that an image and a schema belong together; what an older release writes to append-only
tables while it runs on a newer schema; the log. Actors: an operator who rolls back; a
contributor (or agent) who changes a migration or this configuration. Entry points:
`application.properties`, `db/migration/`, pod start, the pod log.

| # | Abuse case | Control | Test |
|---|---|---|---|
| R1 | A release with a migration is bad and the operator rolls back: the previous release never becomes ready, so there is no way back; after an `--atomic` rollback the surviving old pod cannot restart either | Flyway ignores applied migrations newer than the image's own; Hibernate's validation passes on a schema that only expanded | T1 |
| R2 | A migration recorded in the database is absent from the image below its newest version (a deleted or renumbered file, an image built from a branch without it) and the API starts on a schema it does not describe | Only the future state is ignored; missing stays a refusal, also while a future row is present; so does a changed checksum | T2, T4 |
| R3 | The fix is made, now or later, with a wider setting: `validate-on-migrate=false`, `ignore-missing-migrations`, or an `ignore-migration-patterns` list (which silently replaces both flags) | T1, T2 and T4 run the application's own `Flyway` bean, so they pin the behaviour whatever key produces it; `ignore-missing-migrations` turns T2 red, `validate-on-migrate=false` turns T2 and T4 red | T1, T2, T4 |
| R4 | A newer migration removes, renames or retypes a column the older release maps, and the older release starts and reads it wrongly | Hibernate validates at start (H1); unchanged | existing `SchemaValidationTest.aColumnMissingFromTheRunSchemaIsRefused`; T1 shows the expand shapes still pass |
| R5 | The new warning puts something of the history row (description, script name, database role) or of a tenant into the log | Flyway's warning holds the schema name and two version numbers only; no log category is added or re-enabled | T3 |
| R6 | A pod runs behind its schema and nobody notices | One warning at every such start; `deploy/README.md` quotes it | T3 |
| R7 | After a rollback the bad release is reverted on `main`, which deletes or edits its applied migration file (say V15). An edited V15 stops the start of the next release built from `main`: its checksum no longer matches. A deleted V15 lets the reverted image start, because V15 is future to it, but the next item that adds a migration is refused at start: a new V15 with other content is a checksum mismatch, a V16 leaves V15 missing below the newest. CI cannot see either, because CI migrates a fresh schema | Fails closed: the pod never becomes ready and `--atomic` keeps the old one. The operator rule is in the Roll back row of `deploy/README.md`: revert the code, keep the applied migration file unchanged on `main` (added after final review pass 1; the edited case corrected after the final review) | T2, T4 pin the refusal; the rule itself is documentation, not testable in the suite |
| R8 | The previous release starts on the newer schema and the operator takes the start as proof that the rollback works. Hibernate's validation does not check constraints and ignores columns no entity maps, so a constraint, or a NOT NULL column without a default, added by the newer release passes the start and can fail the previous release's writes | ADR 0009 rule 2 (expand first: nullable columns, defaults) and what each later plan says about a rollback, which is a convention: no rule requires it and nothing at start or in CI enforces it. The Roll back row of `deploy/README.md` says a start is not proof (added after the final review) | None: it is a property of each later migration, not of this change |

Not an abuse case this change opens, stated for the reviewer: PI5's rollback from PR B to PR A
is not safe while staff exist (`api/README.md`). It stays closed, because PR A's image and
every image before H3 lack the setting. See Version skew and D3.

## 3. Design

No class in `api`, services or `domain` changes; package direction is untouched. No oversized
class is touched, so none is split. No lock target.

- `application.properties`, after `quarkus.flyway.migrate-at-start=true`:
  ```
  # ADR 0009: the previous release must start on a newer schema (helm rollback). Future only:
  # a migration this image lacks below its own newest version still stops the start.
  quarkus.flyway.ignore-future-migrations=true
  ```
  Unprofiled, so prod, dev and test read the same value. Nothing else in the file changes.
- `api/src/test/java/ph/com/ridgewell/county/api/NewerSchemaStartTest.java`, a `@QuarkusTest`
  in the style of `SchemaValidationTest`: `@Inject org.flywaydb.core.Flyway`, `@Inject
  AgroalDataSource`, `@Inject org.hibernate.SessionFactory`, `TestSql`. It changes the run
  schema, then runs the two checks the start runs, in the start's order: `flyway.migrate()`,
  then `sessions.getSchemaManager().validateMappedObjects()`.
- The fixture, as private helpers in the test class:
  - a newer release: one row in `flyway_schema_history` (`installed_rank` = max + 1, `version`
    `'9999'`, `description` `'h3 marker description'`, `type` `'SQL'`, `script`
    `'V9999__h3_marker_script.sql'`, `checksum` 0, `installed_by` `'h3_marker_role'`,
    `execution_time` 0, `success` true), plus what rule 2 lets it add: `ALTER TABLE app_user ADD
    COLUMN h3_newer_column text` and `CREATE TABLE h3_newer_table (id bigint PRIMARY KEY)`;
  - a missing migration: the same row shape with `version` `'0.5'` and the next free
    `installed_rank` (the column is the table's primary key).
  Every test undoes its changes in `finally` (drop the table, drop the column, `DELETE FROM
  flyway_schema_history WHERE version IN ('9999', '0.5')`). The seeding connection is in
  autocommit and holds no transaction when `migrate()` runs. Versions `9999` and `0.5` do not
  depend on how many migrations main has. SQL goes through `TestSql.execute` with `?`
  parameters for the values.
- The log capture for T3 is the root-logger `Handler` of `PersonalDataLoggingTest`
  (`Logger.getLogger("")`; second use, no shared helper until a third), with one difference:
  it keeps the `LogRecord`s, not formatted lines, because T3 reads each record's level value
  and logger name.

### Migrations, OpenAPI, web, pinned counts

- Migrations: none. `db/migration/` holds V1 to V14 on the base, so the next free version
  stays V15 for the item after this one.
- OpenAPI: none; `verifyOpenApi` stays green with no diff.
- Web: none; nothing in `web/lib` or `web/app`.
- `AccessTable`, `StaffAccessApiTest`, `OwnerAuthApiTest`, the contract walk and
  `ResourceStructureTest`: unchanged. The suite gains one class with four tests (T1 to T4;
  585 tests in all on the branch's head, 584 before the T4 guard).

### Version skew and rollback

| Mix | What happens | Why |
|---|---|---|
| Newer release on an older schema (every release) | Unchanged: Flyway migrates at start | ADR 0009 |
| A release from H3 on, on a newer schema (a `helm rollback`, or an old pod that restarts during or after a rollout) | Starts. Flyway runs nothing and warns once; Hibernate validates; the newer tables and columns and their data stay and the older code does not use them. Rolling forward again finds the migrations applied; rows the older release wrote hold the new columns' defaults or null | Rule 2 keeps the schema usable by the previous release. Each later item's plan says what its own previous release does |
| The same, when a newer migration broke rule 2 for a mapped column | The older release does not start (Hibernate) | H1, unchanged |
| The release that carries H3, rolled back to today's main | Starts as it always did: H3 has no migration, so the schema is not newer | |
| A release built before H3 (today's main, county #42, and everything older) on a newer schema | Still never starts: `Detected applied migration not resolved locally`. With `maxUnavailable: 0` the newer pod keeps serving | The setting is in the image. This keeps PI5's unsafe rollback from B to A, and the one past A, closed. Forcing it with `QUARKUS_FLYWAY_IGNORE_FUTURE_MIGRATIONS` is the one way to open it; the docs say not to |
| Two or more releases back (from H3 on) | Starts under the same two checks | ADR 0009 promises one release back only; the docs say so (Open for Jason 1) |
| Web and API mixes | Unchanged; no wire change | |

### Docs the build updates

- `deploy/README.md`, Roll back row, replaced by: "`helm rollback county -n county-demo`
  (`helm history county -n county-demo` lists releases). The previous image starts on the
  current schema: Flyway ignores the applied migrations newer than its own
  (`quarkus.flyway.ignore-future-migrations=true`), runs none, and warns at every such start:
  `Schema "public" has a version (N) that is newer than the latest available migration (M) !`.
  Nothing is undone: the newer tables, columns and their data stay, and the previous code does
  not use them (ADR 0009 rules 1 and 2). The previous image validates the current schema when
  it starts, so a migration that removes, renames or changes the type family of a column it
  maps blocks the rollback (ADR 0009 rule 2). A rollback also brings back the previous
  release's behaviour: read the deploy note of the release being left in `api/README.md`
  first. ADR 0009 promises one release back; an older image starts under the same checks, but
  no rule keeps the schema usable by it. An image built before this setting (up to county #42)
  never starts on a schema newer than its own; do not set
  `QUARKUS_FLYWAY_IGNORE_FUTURE_MIGRATIONS` to force one, because the release before county
  #42 is not safe on the staff tables. A migration in the database that the image lacks below
  its own newest version, and a changed checksum, still stop the start." Added after final
  review pass 1 (R7), and corrected after the final review: "So after a rollback, revert the
  bad release's code on `main` but keep its applied migration files there unchanged. An edited
  one stops the start of the next release built from `main`, because its checksum no longer
  matches. A deleted one stops the first later release that adds a migration." Added after
  the final review (R8), after "blocks the rollback (ADR 0009 rule 2).": "A start is not
  proof that the previous release works: a constraint, or a NOT NULL column without a
  default, added by the newer release is not checked at start, and it can fail the previous
  release's writes. ADR 0009 rule 2 forbids such a migration. Nothing at start or in CI
  enforces it; read what the plan of the release being left says about a rollback."
- `api/README.md`, Persistence bullet, after "It does not check precision, length or
  constraints.": "Flyway refuses a history it does not recognise, with one exception
  (`quarkus.flyway.ignore-future-migrations=true`): applied migrations newer than the newest
  one in the image are ignored with a warning, so the previous release starts after a `helm
  rollback` (ADR 0009). A migration the image lacks below its newest version and a changed
  checksum still stop the start; `NewerSchemaStartTest` pins this. Releases built before the
  setting (up to county #42) never start on a schema newer than their own, whatever a rollback
  note in this file says about them."
- `api/README.md`, PI5 deploy note: the sentence from "Neither rollback starts as
  configured" to "serving meanwhile." becomes "Neither rollback starts, and H3 does not change
  that: that release and the ones before it were built without
  `quarkus.flyway.ignore-future-migrations`, so they refuse this schema (Flyway refuses the
  migrations it does not have) and the chart's `maxUnavailable: 0` keeps the newer pod
  serving. Do not force one with `QUARKUS_FLYWAY_IGNORE_FUTURE_MIGRATIONS`."
- `docs/agent-playbook.md`: row H3 becomes "done once branch `h3-rollback-starts` is merged",
  worded so it stays true after the merge (this plan; the property; the row had reserved the
  choice for Jason, D1 is proposed under Jason's delegation of 2026-12-03 and merging is him
  taking it; `NewerSchemaStartTest`; no migration, entity or OpenAPI change; releases built
  before it still refuse a newer schema; `deploy/README.md`).
  Row PI5: "as configured neither rollback starts ... so both wait for H3" becomes "neither
  rollback starts, before or after H3: those releases were built without H3's setting and
  refuse a newer schema".
- `docs/superpowers/plans/2026-12-03-staff-accounts-and-roles.md`, the two version-skew rows
  "Rollback past A" and "Rollback from B to A": "so these rows hold only once the playbook's
  H3 row is fixed; until then the older release's pod never becomes ready" becomes "and H3
  does not change that: its setting ships in images built from H3 on, so this release's pod
  never becomes ready on this schema. The row says what the release would do if it were
  forced to start". The "Deploy note for PR B" paragraph gains "Neither rollback starts (the
  version-skew table)."

Not updated, and why: ADR 0009 and the specs copy (the code now matches them); the V10 and
V11 rollback sentences in `api/README.md` and the MOQ plan (they state schema compatibility,
and the new Persistence sentence covers that those releases do not start); the H1 plan and the
search-and-pagination plan (still true).

## 4. Test list

All in `api/NewerSchemaStartTest`. One class, on a new `COUNTY_TEST_SCHEMA`:
`./gradlew test --tests 'ph.com.ridgewell.county.api.NewerSchemaStartTest'`.

| # | Behaviour | Test method | Fails first because |
|---|---|---|---|
| T1 | An older release's start passes on a newer schema: with the newer release seeded (row `9999`, the added column, the added table), `flyway.migrate()` does not throw and reports `migrationsExecuted` 0, and `validateMappedObjects()` does not throw (R1, R3, R4) | `anOlderReleaseStartsOnASchemaWithANewerMigration` | assertion: `Unexpected exception thrown: FlywayValidateException ... Detected applied migration not resolved locally: 9999` |
| T2 | A missing migration still stops the start: with rows `9999` and `0.5` seeded, `flyway.migrate()` throws `FlywayValidateException` whose message contains `Detected applied migration not resolved locally: 0.5` (R2, R3) | `aMigrationMissingBelowTheNewestStillStopsTheStart` | guard, green in the `test:` commit because today every unresolved migration is refused; say so. Local mutation that turns it red, shown in the commit body: `quarkus.flyway.ignore-missing-migrations=true` (or `validate-on-migrate=false`) |
| T3 | The start on a newer schema says so once and tells nothing else: with row `9999` seeded and the root logger captured around `flyway.migrate()`, the call does not throw; exactly one captured record contains `newer than the latest available migration`, its level value equals `java.util.logging.Level.WARNING.intValue()` (900), its logger name starts with `org.flywaydb.`, and it contains `(9999)`; no captured record at any level contains `h3 marker` or `h3_marker` (R5, R6) | `theStartWarnsWithTheSchemaAndVersionsOnly` | assertion: the same refusal as T1, so no warning is written |
| T4 | A changed checksum still stops the start: with the newer release seeded and V1's checksum in `flyway_schema_history` set to a wrong value, `flyway.migrate()` throws `FlywayValidateException` whose message contains `checksum mismatch for migration version 1`; the checksum is restored in `finally` (R2, R3) | `aChangedChecksumStillStopsTheStart` | guard, added after review round 1, green when written. Local mutation that turns it red, shown in the commit body: `quarkus.flyway.validate-on-migrate=false` |

Notes for the builder:

- Do not assert the newest version on the classpath (14 today): later items add migrations.
- T3 compares the level by value, not by name or identity: the test JVM runs the JBoss log
  manager (`api/build.gradle`), which names the level `WARN`.
- T2 leaves a row that would stop every later start in the run (`OidcVerificationTest` has
  its own `@TestProfile`, so the application restarts for it); its `finally` must run before
  anything can throw past it.
- The whole suite is the regression test for the green commit: 0 failures on a fresh schema.
- Hibernate's refusal of a contracted column is not tested again; `SchemaValidationTest` has it.

## 5. Commit sequence

One pull request, "H3: a previous release starts on a newer schema"; all sections and T1 to T4
belong to it.

1. `docs: plan rollback starts` (this file, alone).
2. `test: an older release starts on a schema that holds a newer migration` adds
   `NewerSchemaStartTest` only. Body: T1 and T3 fail with the assertion above; T2 is a guard
   and passes, with the reason and the mutation.
3. `fix: Flyway ignores applied migrations newer than the release's own` adds the property and
   its comment. No test changes. Then the full API suite on a fresh schema (`./gradlew build
   --rerun-tasks`), before commit 4. Body: nothing to clean up (one line of configuration), so
   there is no `refactor:` commit; and the measured start below.
4. `docs: what a rollback does now` (the five edits of section 3).

Added by review, after commit 4:

5. `test: a changed checksum still stops the start on a newer schema` adds T4, a guard that
   passes when written; its body shows the mutation (`validate-on-migrate=false`) that turns it
   red (review round 1).
6. `docs: the plan lists the checksum guard T4` (review round 1).
7. `docs:` the final review pass 1 findings: D1 and the playbook row say the row reserved the
   choice for Jason; this section, the test count and R3 list T4; R7 and its Roll back
   sentence; the playbook row is worded to stay true after the merge.

Checks: the full API suite once more at the end. The change touches no SQL ordering, search
or text comparison, so one collation is enough; nothing under `web/` changes.

Measured start, quoted in the body of commit 3; not a test and nothing is committed for it.
With no Gradle or Playwright run active, on the PostgreSQL the API suite uses, start
`web/e2e-real/oidc-issuer.mjs` and the built `api/build/quarkus-app/quarkus-run.jar` with the
environment `web/playwright.real.config.ts` gives them (ports 3298 and 3299), on a new
schema: (a) first start migrates and `/q/health/ready` is 200; stop it;
(b) insert the `9999` row with `psql`; start again: ready is 200 and the log holds the one
warning; (c) the same start with `QUARKUS_FLYWAY_IGNORE_FUTURE_MIGRATIONS=false` exits with
`Detected applied migration not resolved locally: 9999`, which is main's behaviour. Drop the
schema. If this cannot be run here, the body says so and claims nothing.

## 6. Decisions

Decided by Claude under Jason's delegation of 2026-12-03. None is Jason's own answer; he can
overturn any of them.

- D1 (proposed). The playbook row reserved this choice for Jason ("which is Jason's to take
  because it also lets an older release run on a newer schema"; section 1). It is proposed
  here under the delegation so the pull request can be built and reviewed whole; Jason
  merging the pull request is him taking it, and not merging it is him declining it. The
  setting is `quarkus.flyway.ignore-future-migrations=true`, unprofiled. Why: it is the
  narrowest switch that makes the start pass, it restores Flyway's own default (`*:future`)
  that Quarkus replaces with an empty list, and ADR 0009 already assumes it. Not
  `ignore-migration-patterns=*:future`: same effect today, but the list replaces both flags,
  so a later edit of the list can drop or widen it in one token. Not
  `validate-on-migrate=false`: it also drops the missing and checksum checks.
- D2. Missing migrations and changed checksums stay refusals. Why: a future migration is the
  expected state after a rollback; a missing one means the image and the database have
  different histories, which no ADR allows to run.
- D3. The setting lives in the image's `application.properties`, not in the chart. Why: `helm
  rollback` restores the previous chart too, so a chart value would not reach the previous
  release; and an image built before H3 then keeps refusing a newer schema, which is what
  keeps PI5's unsafe rollback from B to A closed.
- D4. The reproducing test runs the start's two checks (`Flyway.migrate()` on the
  application's own bean, then Hibernate's validator) on the run schema, as
  `SchemaValidationTest` does, and does not boot a second application. Why: a second boot
  needs a test profile, a second schema and a programmatic migration before the boot, and its
  red commit would fail by a boot error, not an assertion. The real start is measured once
  (section 5).
- D5. No ADR. Why: the fix makes the code conform to ADR 0009 ("`helm rollback` is safe");
  it touches no tenant isolation, authentication, input validation or secret; the Flyway
  check it relaxes is one Flyway itself relaxes by default.
- D6. The docs call a rollback of more than one release unpromised and do not block it. Why:
  ADR 0009 rule 2 speaks of the previous release only; blocking would be a new rule.
- D7. The PI5 plan's two rollback rows are corrected in place. Why: they point forward to H3
  and would read as "safe to try now"; the same rows were already amended by `46ee221`.

## 7. Open for Jason (none blocks the build)

1. Rolling back more than one release: forbid it, or add a rule that keeps a schema usable
   for N releases? Either is an ADR.
2. Should D1 be recorded as a line in a `county-architecture` ADR, since ADR 0009 names only
   `migrate-at-start`?
3. A chart test that the chart never sets a `QUARKUS_FLYWAY_*` variable (D3) was left out:
   Helm is not on this machine, so it could not be run before commit. Today the chart sets
   none (`deploy/county/templates/api/configmap.yaml`), and `deploy/tests/test_chart.py` pins
   the values of the keys it names, not the set of keys. Wanted?
4. The first deploy (D5 on the board) should be of a release that carries H3; a release
   deployed before it can never be a rollback target.
5. H3's priority on the board stays "P1; priority proposed, not set by Jason".

## 8. Refresh record, and notes for the items stacked on this one

Refreshed 2026-12-23 on `h3-rollback-starts`, cut from `972e0ef`. H3 is the first item of
the run, so no earlier item's code is in the base and no decision of this plan changed.

Checked against the base, and still true: `application.properties` (line 9 is
`migrate-at-start`; no Flyway line but that and the test schema); V1 to V14, none with a
non-transactional statement; `SchemaValidationTest`, `PersonalDataLoggingTest` and `TestSql`
as section 3 uses them; no API test reads `flyway_schema_history` (`deploy/tests/smoke.sh`
only counts its rows); `OidcVerificationTest` is the one other profile; every sentence the
docs edits quote, in `deploy/README.md`, `api/README.md`, the playbook rows H3 and PI5 and
the PI5 plan; commit `46ee221`; ADR 0009's wording; the chart's `maxUnavailable: 0` and its
environment; Quarkus 3.40.1.2 and `flyway-core` 12.0.0, read again with `javap` (the two
flags, the pattern list, `migrate()` at start, the warning's text, the unremovable
`@Default` bean, SLF4J first in Flyway's choice of logger).

Corrected:

1. T3 named the level `WARNING`. In the application Flyway logs through SLF4J and the JBoss
   log manager, where the level is `WARN`; T3 now compares the value (900) and the capture
   keeps `LogRecord`s. Read from `slf4j-jboss-logmanager` 2.0.2.Final; not run.
2. The PI5 deploy note in `api/README.md` is one sentence, not two; open question 5 quotes
   the board's priority cell exactly.
3. Commit 1 is `docs: plan rollback starts`; test commands are the repository's own Gradle
   invocations; the measured start names its database and ports.
4. Review round 1: section 3 and the `api/README.md` sentence say `NewerSchemaStartTest`
   pins that a changed checksum still stops the start, but T1 to T3 pinned only the missing
   case; the checksum refusal was measured with a scratch program only. T4 is added as a
   guard so the sentence holds; no decision changes.
5. Final review pass 1: section 1 quoted the H3 row only up to the clause that reserved the
   Flyway setting for Jason, and D1 read as taken; D1 is now marked proposed, with merging as
   Jason taking it, and the playbook row says so. Section 3's test count, section 5's commit
   list and R3 were not updated for T4; they are. R7 (a revert on `main` that deletes an
   applied migration) and its Roll back sentence are added. No other decision changes.
6. Final review pass 2 and the reviews of E2E1, which is stacked on this branch: R7 and its
   sentence now tell an edited file (stops the start of the next release built from `main`)
   from a deleted one (stops the first later release that adds a migration). R8 and "a start
   is not proof" are added; R8 is an accepted risk with no test, and nothing enforces ADR
   0009 rule 2 at start or in CI. No decision changes.

Hooks into earlier items: none. There is no audit log in the base, and H3 adds no mutation,
endpoint or `@Requires` operation, so it writes no audit entry and joins no access table.
It takes no Flyway version and changes no pinned count or table.

For PI6, PI7 and PI8: from H3 on, the rollback row of each plan is live, because the
previous release really starts on the new schema; each plan says what that release does with
the new tables and columns (for PI6: its mutations write no audit entry while it runs). The
`NewerSchemaStartTest` fixture needs no change when a migration is added.
