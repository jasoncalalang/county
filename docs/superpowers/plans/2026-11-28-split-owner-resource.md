# Plan: split `OwnerResource` and `Owners` by area

Date: 2026-11-28. Work item: code review fix 4 ("Split `OwnerResource` and `Owners` by area:
identity and settings, catalog, resellers, price tiers"). Rules: `CLAUDE.md`, single
responsibility ("One resource class per area ... `OwnerResource` and `Owners` are already too
big: do not add to them, split the part you touch") and open/closed ("no methods that branch
on a string, a null id or which argument is null"). No migration. The wire contract does not
change: same paths, methods, status codes, bodies and validation.

## 1. Scope and non-goals

State today: resellers (`Resellers`, `OwnerResellerResource`), orders (`OwnerOrderResource`),
reports and the settings preview are already split out. `OwnerResource` still holds identity,
settings, products, the production run, price tiers and quotes. `Owners` still holds identity,
settings, products and price tiers, and three methods branch on a null argument:
`settings(subject, input)` (null input means read), `product(subject, id, input)` and
`priceTier(subject, id, input)` (null id means create).

In scope:

- Resources, one per area, each `@Authenticated`, each taking the tenant from the verified
  subject through `Subjects`:
  - `OwnerResource`: `me`, `tenants`, `settings`, `settings/preview` (identity and settings).
  - `OwnerCatalogResource` (new): `products`, `production-run`.
  - `OwnerPriceTierResource` (new): `price-tiers`, `price-tiers/{id}/prices`,
    `products/{id}/tier-prices/{tierId}`, `resellers/{id}/price-tier`.
  - `OwnerQuoteResource` (new): the five quote operations.
- Services: `Owners` keeps identity and settings; `Catalog` (new) takes products;
  `PriceTiers` (new) takes tiers, tier prices and the reseller's tier assignment.
- One method per action: `settings(subject)` and `saveSettings(subject, input)`;
  `createProduct` and `updateProduct`; `createPriceTier` and `updatePriceTier`.
- `Owners.me(String)` exists only for a test (review, YAGNI): the test calls the three
  argument method and the one-argument method is removed, if nothing in main uses it.
- A structure test so the classes do not grow back.

Non-goals:

- The static `Owners.tenant(subject)` lookup that other services call stays: replacing
  statics with injected collaborators and moving `Views`/`Problem` out of the services is
  fix 6. `Orders`, `Quotes`, `Discrepancies` are not touched beyond imports.
- No behaviour change, no new endpoint, no renamed path, no change to `web/`.
- No change to `api/contract/openapi.yaml` other than what moving operations between classes
  forces (key order, generated operation ids or summaries). Paths, parameters, schemas,
  responses and tags must be identical. If a tag would change, keep it with an explicit
  `@Tag` rather than accept the change.

## 2. Threat model

Assets: tenant data behind every owner endpoint. Actors: owner; reseller holding a link;
anonymous caller; owner of another tenant. Entry points: the 19 operations that move.

| # | Abuse case | Control | Test |
|---|---|---|---|
| G1 | A moved endpoint loses authentication (the class-level `@Authenticated` is forgotten) | Every owner resource class is `@Authenticated`; anonymous calls are 401 | S1, S2 |
| G2 | A moved endpoint takes the tenant from somewhere other than the verified subject, or loses its tenant filter | Services resolve the tenant from the subject only; cross-tenant ids are 404 | S3 |
| G3 | Validation is dropped in the move (`@Valid`, `@NotNull`, field bounds) | Annotations move with the methods; the existing rejection tests pass unchanged | S4 |
| G4 | The contract changes silently (path, status, schema) | `verifyOpenApi` and a contract comparison limited to ordering and operation naming | S5 |
| G5 | Locking is lost in the move (product edit lock, tier retirement) | Lock modes and order unchanged; concurrency tests pass unchanged | S4 |
| G6 | The classes grow back into one | Structure test: no owner resource class has operations of more than one area; no service method branches on a null id or null input | S6 |

## 3. Test list

Existing API tests are the safety net and must pass unchanged, with one exception: the
`IdentityPersistenceTest` call to `Owners.me(String)`.

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| S1 | Every class in `api` whose name starts with `Owner` and ends with `Resource` carries `@Authenticated` at class level, and no JAX-RS resource class other than the reseller-token ones lacks it | `ResourceStructureTest` (new) | guard; passes when written, say so |
| S2 | Each of the 19 moved operations answers 401 without a token (walk the owner operations in `/q/openapi`, as `ResellerLinkApiTest` walks the token ones) | `api/OwnerAuthApiTest` (new) | guard; passes when written, say so |
| S3 | Existing `IsolationApiTest` cases for products, price tiers, tier prices, quotes and settings pass unchanged; add any moved operation that has no cross-tenant case | `IsolationApiTest` | guard, or a real gap: say which |
| S4 | The full existing suite passes unchanged after each refactor commit | all | n/a |
| S5 | `verifyOpenApi` green; the diff of `api/contract/openapi.yaml` holds no path, parameter, schema, response or tag change | build | n/a |
| S6 | Structure: `OwnerResource` declares only `me`, `tenants`, `settings*` paths; products and production run only in `OwnerCatalogResource`; price tiers only in `OwnerPriceTierResource`; quotes only in `OwnerQuoteResource`; `Owners` has no method named for products or tiers; `Owners`, `Catalog` and `PriceTiers` have no public method with a nullable id or input parameter standing for "create" or "read" (checked as: no `Long id` parameter and no `settings(String, Inputs.Business)` overload used for reading) | `ResourceStructureTest` | the split has not happened |

## 4. Commit sequence

This item is a refactor under test, so most commits are `refactor:`.

1. `docs: plan the OwnerResource and Owners split` (this file, alone).
2. `test:` S1, S2, S3 additions (guards; say which pass when written) and S6 (red).
3. `refactor:` quotes move to `OwnerQuoteResource`.
4. `refactor:` products and the production run move to `OwnerCatalogResource` and `Catalog`,
   with `createProduct` / `updateProduct`.
5. `refactor:` price tiers move to `OwnerPriceTierResource` and `PriceTiers`, with
   `createPriceTier` / `updatePriceTier`.
6. `refactor:` `settings` / `saveSettings`; remove `Owners.me(String)`.
   The existing suite stays green after every refactor commit. The S6 cases turn green commit by
   commit (quotes, then catalog, then price tiers, then settings and `me`) and all are green after
   the last of these; until then the full build fails only on the S6 cases not yet satisfied.
7. `docs:` playbook status and any README mention of the class names.

## 5. Open questions

None.
