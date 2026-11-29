# Plan: Hibernate validates the Flyway-migrated schema at start

Date: 2026-11-29. Work item: approved by Jason on 2026-11-29; it is not a numbered playbook
item. Governing decisions: ADR 0009 (Flyway migrates at API start, migrations stay compatible
with the previous release), ADR 0013 ("Hibernate never generates or alters the schema"),
ADR 0005 (tests run against a real PostgreSQL). No endpoint, no migration, no contract change.
Nothing is deployed.

## 1. Scope and non-goals

The item: "switch Hibernate ORM schema management from `none` to `validate`
(`quarkus.hibernate-orm.schema-management.strategy` in
`api/src/main/resources/application.properties`), so the API refuses to start when the JPA
entities and the Flyway-migrated schema drift apart."

In scope:

- `application.properties` line 8: `none` becomes `validate`. The key stays unprofiled, so it
  holds in prod, dev and test alike.
- One new test class, `api/SchemaValidationTest`.
- Docs: `api/README.md`, `docs/agent-playbook.md` (the non-negotiables row that cites
  `schema-management.strategy=none`), `deploy/README.md` (roll back row).

Non-goals:

- Hibernate still never generates or alters the schema: `validate` only reads the catalog.
  `update`, `create` and `drop-and-create` stay forbidden (ADR 0013).
- No migration. V9 stays the latest; V10 is not used by this item.
- No entity change. Measured below: every mapping already validates.
- No `default-schema`, no `%test.` or `%prod.` override of the strategy, no new dependency, no
  test profile, no extra Flyway location, no test that boots a second application.
- No tightening of entity annotations (`precision`, `scale`, `length`) to make validation
  stricter. Validation does not compare them (below), so they would be unchecked decoration.
- No ADR. `validate` strengthens ADR 0009 and 0013 and weakens no security rule.

### What was measured (experiment on this branch, not committed)

Quarkus 3.40.1.2, Hibernate ORM 7.4.9.Final, PostgreSQL 16, fresh `COUNTY_TEST_SCHEMA` per run.

| Question | Result |
|---|---|
| Does `validate` pass today? | Yes. `./gradlew build` with `validate`: 280 tests, 0 failures, `verifyOpenApi` green. All 14 entities match V1..V9 with no change. |
| Does Flyway migrate before Hibernate validates? | Yes. The run starts on a schema that does not exist; Flyway creates and migrates it, then validation passes. Had validation run first it would have found no tables. |
| Is the per-run schema the one validated? | Yes, with the existing `currentSchema` JDBC property and no `default-schema`. Drifting only the run schema fails the boot. |
| Column removed or renamed (`app_user.email`) | Boot fails: `Schema validation: missing column [email] in table [app_user]`. |
| Type family changed (`order_line.quantity` to `integer`) | Boot fails: `wrong column type encountered in column [quantity] in table [order_line]; found [int4 (Types#INTEGER)], but expecting [numeric(38,2) (Types#NUMERIC)]`. |
| Precision or scale changed (`quantity` to `numeric(9,2)`) | Not detected. Boot passes. |
| `varchar(22)` changed to `text` (`reseller.token`) | Not detected. Boot passes. |
| Extra column or extra unmapped table | Not detected, by design. This is what keeps the expand step of ADR 0009 working. |

So `validate` catches a mapped table or column that is missing and a column whose type family is
wrong. It does not check precision, scale, length, nullability, defaults, constraints, indexes or
triggers. `FractionalQuantitySchemaTest`, `DiscrepancySchemaTest`, `OrderHistorySchemaTest`,
`ResellerLinkSchemaTest` and `SchemaNamingTest` keep that job; none of them changes.

## 2. Threat model

Config hardening. No request path, tenant boundary, credential or stored data changes, so the
four request actors (owner, reseller holding a link, anonymous caller, owner of another tenant)
gain and lose nothing: no endpoint is added or changed, and no isolation or validation test
applies.

Assets: the schema as the source of truth for orders, money and tenant scope; the availability
of the API across a release. Actors: a contributor (or agent) changing an entity or a migration;
an operator rolling a release forward or back. Entry points: `application.properties`, the
entities in `persistence/`, `db/migration/`, pod start.

| # | Abuse case | Control | Test |
|---|---|---|---|
| S1 | An entity field is added, renamed or retyped without a migration; today this surfaces as a 500 on the first request that touches it, possibly in production | Strategy is `validate`: the pod never becomes ready, `--atomic` rolls the release back (ADR 0009) | T1, T2 |
| S2 | A migration drops, renames or retypes a column an entity still maps | Same, and CI fails on the fresh schema before any deploy | T2, T3 |
| S3 | The strategy is later set back to `none`, or to a mode that writes DDL (`update`, `drop-and-create`) | The test pins the value to exactly `validate` | T1 |
| S4 | Validation looks at a different schema than the one Flyway migrated (wrong search path, a stale schema in the shared test database) and passes vacuously | The test drifts only the run schema and expects a refusal | T3 |
| S5 | The validation failure leaks personal data or a secret into logs | The message holds table, column and type names only; no row values. No log category is re-enabled; `SqlExceptionHelper` stays `OFF` | review of the message asserted in T3 |

Availability note, not an abuse case: `validate` adds one catalog read at start, well inside the
60-second startup probe window of ADR 0009.

## 3. Design

No class in `api`, services or `domain` changes; package direction is untouched. No oversized
class is touched, so none is split. No migration (next free version stays V10), no lock target,
no OpenAPI change (`verifyOpenApi` must stay green with no diff).

- `api/src/main/resources/application.properties`:
  `quarkus.hibernate-orm.schema-management.strategy=validate`. Nothing else in the file changes.
- Ordering is the platform's: with `quarkus.flyway.migrate-at-start=true` Quarkus migrates the
  datasource before Hibernate ORM starts and validates. No configuration is needed and none is
  added; T2 on a fresh schema is the standing proof.
- `api/src/test/java/ph/com/ridgewell/county/api/SchemaValidationTest.java`, a `@QuarkusTest`
  using what the suite already has: `@Inject AgroalDataSource`, `@Inject
  org.hibernate.SessionFactory`, `@ConfigProperty`, `TestSql`. It calls
  `sessions.getSchemaManager().validateMappedObjects()`, the same validator the boot runs, which
  throws `org.hibernate.tool.schema.spi.SchemaManagementException` on drift.
- A boot-failure test (start the API on a drifted schema and assert it refuses) is not built: it
  needs either `quarkus-junit5-internal` (a new dependency meant for extension authors) or a
  second profile, schema and Flyway location. The config pin (T1) plus the same validator on a
  drifted schema (T3) cover it; the boot failure itself was observed in the experiment above.

Consequence for releases, to state in the docs: from the first release that carries this change,
the previous release also validates when it starts on the newer schema (a rollback, or an old
pod restarting). An added column or table passes. A migration that drops, renames or changes the
type family of a column the previous release maps stops that release from starting. ADR 0009
rule 2 already forbids such a migration; the breach now shows as a pod that is not ready instead
of a wrong read. V7 (integer to numeric quantity) is the kind of migration that would have
blocked a rollback under this rule. The release before this change runs with `none` and is not
affected.

## 4. Test list

All in `api/SchemaValidationTest`. Run:
`cd api && COUNTY_TEST_SCHEMA=county_test_$(date +%s) ./gradlew build`.

| # | Behaviour | Test method | Fails first because |
|---|---|---|---|
| T1 | The API is configured to validate the schema at start: the effective `quarkus.hibernate-orm.schema-management.strategy` is exactly `validate` (S1, S3) | `theApiValidatesTheSchemaWhenItStarts` | assertion: expected `validate`, was `none` (measured: `AssertionFailedError`, 1 of 3 failed) |
| T2 | Every entity matches the schema Flyway migrated from empty: `validateMappedObjects()` does not throw (S1, S2) | `theMigratedSchemaMatchesEveryEntity` | guard, green in the `test:` commit because the mappings already match; say so in the commit body. It goes red when an entity and the migrations part |
| T3 | Drift in the run schema is refused: after `ALTER TABLE app_user RENAME COLUMN display_name TO display_name_drift`, `validateMappedObjects()` throws `SchemaManagementException` whose message names `display_name`; the column is renamed back in `finally`, and validation passes again afterwards (S2, S4, S5) | `aColumnMissingFromTheRunSchemaIsRefused` | guard, green in the `test:` commit because the validator works under any strategy; say so. It goes red if validation stops looking at the run schema |

Notes for the builder:

- T3 is the only test that changes the shared run schema. The rename is unqualified (it follows
  `currentSchema`), is undone in `finally` on the same connection, and the suite runs classes one
  at a time (`maxParallelForks = 1`). Do not drop or retype a column: a rename loses no data.
- No test is added for precision, scale or length: validation does not check them (section 1)
  and the existing `*SchemaTest` classes do.
- The whole suite is the regression test for the green commit: it must stay at 0 failures on a
  fresh schema on PostgreSQL 16 here and 17 in CI.
- No isolation test and no field rejection test: no endpoint and no validated field changes.

## 5. Commit sequence

1. `docs: plan Hibernate schema validation` (this file, alone).
2. `test: the API validates the schema against the entities at start` adds
   `SchemaValidationTest` only. Body: T1 fails with the assertion (`expected: <validate> but
   was: <none>`); T2 and T3 are guards and pass, with the reason.
3. `feat: Hibernate validates the Flyway-migrated schema at start` changes the one property. No
   test changes. Body says there is nothing to clean up: one line of configuration, no
   duplication, so there is no `refactor:` commit.
4. `docs: schema validation in the API README, playbook and deploy README`:
   - `api/README.md` (Persistence bullet): "Flyway owns the schema; Hibernate never generates or
     alters it, and validates it at start: the API does not start if a mapped table or column is
     missing or has the wrong type. It does not check precision, length or constraints."
   - `docs/agent-playbook.md` non-negotiables row: `schema-management.strategy=validate`, and
     the "how you fail it" cell gains "the API then fails to start".
   - `deploy/README.md` roll back row: one sentence that the previous image validates the
     current schema when it starts, so a migration that removes or retypes a column it maps
     blocks the rollback (ADR 0009 rule 2).

## 6. Open questions

None that block the build. For Jason to note, no answer needed to proceed: the rollback
consequence in section 3 is a direct result of the approved change and of ADR 0009 rule 2; if
it should be recorded as a decision, that is a new ADR in `county-architecture`, which only
Jason can accept.
