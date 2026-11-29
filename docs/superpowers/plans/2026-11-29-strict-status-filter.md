# Plan: one rule for the `status` filter of every list

Date: 2026-11-29. Work item: follow-up to code review fix 5. Jason decided on 2026-11-29 that the
order and quote lists read the `status` query parameter as the report list does. Rules:
`CLAUDE.md`, input validation ("Validate at the boundary with typed inputs ... Reject what does
not validate with the Problem Details `errors` map. Every validated field gets a rejection
test"). No migration.

## 1. Scope and non-goals

State today (pinned by `StatusFilterApiTest`, `ReviewRegressionTest` and `DiscrepancyApiTest`):

| | no `status` parameter | `status=` (empty) | `status=PLACED` (upper case) | unknown text |
|---|---|---|---|---|
| `GET /api/orders` | all | all | filters as `placed` | 422 on `status` |
| `GET /api/quotes` | all | all | filters as `sent` etc. | 422 on `status` |
| `GET /api/discrepancies` | (see its tests) | 422 | 422 | 422 |

In scope:

- `GET /api/orders` and `GET /api/quotes`: an empty `status=` and any spelling other than the
  exact lowercase wire text answer 422 with the field `status` and the message each list already
  uses ("Use placed, confirmed, delivered or cancelled"; "Use draft, sent, accepted, declined,
  expired or cancelled"). A request with no `status` parameter still lists everything.
- The comparison is exact: the value must equal `wire()` of a constant. `Wire.parse` keeps its
  case-insensitive reading for stored text; the filters stop relying on it for user input. If
  the report list already has an exact-match reader, the three lists share it; if not, give the
  three one reader in the place the plan-6 layering allows (the filter text is parsed where it is
  parsed today, so the order of errors does not move).
- The quote list's `expired` pseudo-status keeps working (`status=expired`).
- OpenAPI: if the contract describes the parameter, its description or enumeration may say
  lowercase only; no other contract change.
- Web: the dashboard only sends lowercase values and never an empty one
  (`use-delivery-date.ts`, `shell.tsx`, `production-run/page.tsx`, `discrepancies/page.tsx`).
  Confirm that and the fake API in `web/e2e/fake-api.mjs`; change web only if a caller breaks.

Non-goals:

- No change to the report list's behaviour, to the `date` parameter, or to any other endpoint.
- No change to what a missing parameter means.
- No new status, no renamed message.

## 2. Threat model

Assets: the owner's order and quote lists. Actors: owner; reseller holding a link; anonymous
caller; owner of another tenant. Entry points: the `status` query parameter of two list
operations.

| # | Abuse case | Control | Test |
|---|---|---|---|
| F1 | Filter text reaches a query (SQL text, wildcards, padding) | The value is matched against the enum's wire text and bound as a parameter; anything else is 422 | T1 (existing cases stay), T2 |
| F2 | An empty or oddly cased filter silently returns everything, so a client that mistypes a filter shows the owner the wrong list | 422 with the field message | T2, T3 |
| F3 | The stricter check leaks across tenants or changes who may call | Tenant lookup and `@Authenticated` untouched; the isolation case of `StatusFilterApiTest` and `OwnerAuthApiTest` pass unchanged | T5 |
| F4 | The error exposes internals (enum class name, stack trace) | The message is the fixed text above, in the Problem `errors` map | T2, T3 |
| F5 | The dashboard breaks because it sent a value the API now refuses | Callers checked; both Playwright tiers pass unchanged | T6 |

## 3. Test list

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| T1 | Every lowercase status of each list still answers 200, and no parameter still lists everything | `StatusFilterApiTest` | guard, passes when written |
| T2 | `GET /api/orders?status=` and each of `PLACED`, `Placed`, `pLaCeD` answer 422, `application/problem+json`, `errors.status` = the order message | `StatusFilterApiTest` | today 200 |
| T3 | The same for `GET /api/quotes` with `status=`, `SENT`, `Expired` and the quote message | `StatusFilterApiTest` | today 200 |
| T4 | The report list refuses the same inputs with its own message (one table-driven case over the three lists, so the rule is visibly one rule) | `StatusFilterApiTest` | guard for reports |
| T5 | Isolation and authentication cases pass unchanged | existing | n/a |
| T6 | `web`: lint, unit, build, fake-API e2e and real-stack e2e pass unchanged | existing | n/a |

Existing assertions that pin the old behaviour change in the `test:` commit, and its body names
each: `ReviewRegressionTest.acceptedUppercaseStatusFiltersTheSameAsLowercase` (becomes the
refusal of upper case), the two `status.toUpperCase()` lines and the class comment of
`StatusFilterApiTest`. `NOT_A_STATUS` gains the empty string.

## 4. Commit sequence

1. `docs: plan one rule for the status filter` (this file, alone).
2. `test:` T1 to T4 (red: T2, T3).
3. `fix:` the order and quote lists refuse an empty or wrongly cased status.
4. `refactor:` one reader for the three lists, if step 3 left two or three copies; else say in
   the body of 3 that there is nothing to clean up.
5. `docs:` contract description if it changed, `api/README.md` or the playbook if they describe
   the filter.

## 5. Open questions

None.
