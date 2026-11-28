# Plan: no raw status strings in the services

Date: 2026-11-28. Work item: code review fix 5 ("Replace `Orders.transition(subject, token,
id, "paid", true)` with explicit methods per action and an actor type, and use the status
enums in entities"). Rule: `CLAUDE.md` open/closed, "Statuses and actions are enums, never
raw strings." No migration. No OpenAPI change. No behaviour change.

## 1. Scope and non-goals

State today: the first half is done. `OrderActions` has one method per action with
`OrderRules.Actor` (county #14), and reseller status is `ResellerStatus` (county #18). What
is left is raw status text in the persistence package:

- JPQL with status literals: `Quotes` (`status = 'sent'`, `status = 'expired'`, twice),
  `Orders` (`o.status = 'confirmed'`, `status = 'placed'`).
- Entity defaults written as text: `SalesOrder.status = "placed"`, `Quote.status = "draft"`,
  `DiscrepancyReport.status = "open"`.
- Two ways to turn an enum into its stored text: `Stored.of(enum)` and a `wire()` method on
  some enums; `Orders.list` converts a third way (`name().toLowerCase`), which the `Stored`
  javadoc itself calls out.

In scope:

- Every status and actor value in `persistence` comes from its enum: query parameters
  instead of literals, entity defaults from the enum.
- One conversion between an enum and its stored text, used everywhere in `persistence`.
  Choose the smaller change: either every status and actor enum has `wire()` and `Stored`
  goes, or `Stored.of` is the only one and the `wire()` methods that only duplicate it go.
  Messages that print a status keep their exact text.
- A source guard so literals do not come back.

Non-goals:

- Columns stay `VARCHAR` with their `CHECK` constraints; no JPA `AttributeConverter`, no
  enum-typed entity fields (that changes every read and write site for no behaviour gain;
  do it with the layering fix if it earns its place there).
- `Views` keep `String` fields and their `@Schema(enumeration = ...)`; the wire contract and
  `api/contract/openapi.yaml` are untouched.
- `unit` (`pack`, `kg`, `pc`) already goes through `domain/Unit`; not part of this item
  unless the guard finds a raw literal.
- No change to which transitions are allowed, to list filters' accepted values, or to error
  messages.

## 2. Threat model

Assets: order, quote and report state. Actors: owner; reseller holding a link; anonymous
caller; owner of another tenant. Entry points: the list endpoints with a `status` filter
(`GET /api/orders`, `GET /api/quotes`, `GET /api/discrepancies`), the production run, the
reseller's open quotes, every endpoint that writes a status.

| # | Abuse case | Control | Test |
|---|---|---|---|
| H1 | A status filter value reaches SQL as text (injection) | Filters parse to an enum and bind as a parameter; unknown values are 422 as today; no query is built from request text | E1, E4 |
| H2 | A refactored query matches a different set of rows (a quote past its last day shown as open, a cancelled order in the production run) | Behaviour pinned by tests on each rewritten query before it is rewritten | E2, E3 |
| H3 | A new row gets a wrong initial status | Defaults come from the enum; schema defaults and `CHECK` constraints unchanged | E3 |
| H4 | A status literal comes back in a later change | Source guard over `persistence` | E5 |
| H5 | Cross-tenant rows appear because a rewritten query lost its tenant filter | Every rewritten query keeps `tenantId`; isolation tests on those lists | E4 |

## 3. Test list

Check first what the existing suite already pins; add only what is missing, and say in the
commit body which cases already existed.

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| E1 | Each list filter accepts exactly its documented lowercase values and answers 422 for anything else, including `SENT`, `sent ` and `sent' or '1'='1` | `OrderApiTest` / `QuoteApiTest` / discrepancy tests, where missing | guard; passes when written, say so |
| E2 | Quote lists at a pinned time: `status=sent` excludes a sent quote past its last day and `status=expired` includes it; the reseller's open quotes exclude it (uses the test clock) | `QuoteClockApiTest` or `QuoteApiTest`, where missing | guard; passes when written |
| E3 | Production run counts only confirmed orders for the date and reports placed ones as pending, with a cancelled and a delivered order present; a new order, quote and report start as `placed`, `draft`, `open` | existing order and report tests, where missing | guard; passes when written |
| E4 | The filtered lists and the production run never return another tenant's rows | `IsolationApiTest`, where missing | guard, or a real gap: say which |
| E5 | Source scan of `persistence/*.java`: no quoted status or actor literal (`placed`, `confirmed`, `delivered`, `cancelled`, `draft`, `sent`, `accepted`, `declined`, `expired`, `open`, `approved`, `invited`, `active` as a status, `blocked`, `owner`, `reseller`) in single or double quotes, allowing JPQL property names such as `Sort.descending("active")`; and only one enum-to-text conversion is defined | `StatusLiteralTest` (new) | the literals and the second conversion exist |

## 4. Commit sequence

1. `docs: plan removing raw status strings` (this file, alone).
2. `test:` E1 to E4 additions (guards; say which pass when written) and E5 (red).
3. `refactor:` queries bind status parameters from the enums (`Quotes`, `Orders`).
4. `refactor:` entity defaults from the enums.
5. `refactor:` one enum-to-text conversion. E5 is green after this.
   The existing suite stays green after every commit; only E5 cases stay red until the
   commit that satisfies them, and each body says which.
6. `docs:` playbook status.

## 5. Open questions

None.
