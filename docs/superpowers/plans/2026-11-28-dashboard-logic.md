# Plan: dashboard page logic into tested `web/lib`

Date: 2026-11-28. Work item: code review fix 7 ("Extract the dashboard pages' loading and
form logic into hooks or `lib/dashboard`, and unit test `readPrice`, `lib/dashboard/api.ts`
(the 401 retry) and the token refresh in `auth.ts`"). Rule: `CLAUDE.md`, "Web logic that can
be tested (validation, mapping, fetch and retry) lives in `web/lib/` with unit tests. Pages
and route files only wire and render", and "Code that reads time takes ... (web: a `now`
argument)". Web only: no API change, no contract change, nothing a user can see changes.

## 1. Scope and non-goals

State today: the dashboard pages are client components of up to 356 lines that fetch, hold
state, validate, map errors and render. `readPrice` is validation inside
`products/page.tsx` with no test. The 401 retry lives inside the `useApi` hook in
`lib/dashboard/api.ts` and the Google token refresh inside the `jwt` callback in `auth.ts`;
neither has a test. Every page repeats the same load-then-toast effect.

In scope:

- `readPrice` moves to `web/lib` with tests for every accepted and rejected shape, bounded by
  the same money ceiling the API enforces.
- The 401 retry becomes a pure function with injected `request`, `getSession` and `signOut`;
  `useApi` only wires it. Tests: success, 401 then fresh token then success, 401 twice signs
  out, a refreshed session with an error signs out, a non-401 error is not retried, the
  request body is sent again unchanged on the retry.
- The token refresh decision becomes a pure function taking `now` and an injected refresh
  call; the `jwt` callback only wires it. Tests: not yet due, due inside the margin, no
  refresh token, Google refuses, Google returns no new refresh token (keep the old one).
- The repeated load effect becomes one hook, with its state transitions (loading, loaded,
  failed, reload, a stale response arriving after a newer request) in a pure reducer that is
  unit tested. Every dashboard page uses it.
- Form logic of the three largest pages (`products`, `resellers`, `quotes/[id]`), and any
  validation or error mapping found in the other pages, moves to `lib/dashboard` as pure
  functions with tests: reading form fields into a request, client-side validation, mapping
  an `ApiError` to field messages.
- A size guard so the pages stay thin.

Non-goals:

- No new dependency: no component-testing library, no DOM test environment. Hooks stay thin
  wrappers over tested pure functions; the existing Playwright tiers cover the wiring.
- No visual or behavioural change: same markup, same messages, same requests. The e2e suites
  pass unchanged.
- No change to the reseller order page (`lib/order-page`, already layered), to `proxy.ts`,
  or to how the session is stored.
- No redesign of the pages, no data-fetching library, no server components migration.

## 2. Threat model

Assets: the owner's Google ID token and refresh token (server side, in the session JWT); the
owner's session; prices and reseller mobile numbers typed into forms.

Actors: owner; reseller holding a link (no access to the dashboard); anonymous caller; owner
of another tenant.

Entry points: the dashboard's calls to `/api`; the Auth.js `jwt` and `session` callbacks; the
forms.

| # | Abuse case | Control | Test |
|---|---|---|---|
| J1 | After a 401 the dashboard keeps retrying, or retries a write more than once | Exactly one retry, only on 401, only with a different fresh token | V2 |
| J2 | A failed refresh leaves the user in a half-signed-in state, still sending an expired token | A second 401, or a refreshed session carrying an error, signs out to `/?reason=expired` and throws | V2 |
| J3 | The refresh token or ID token leaks to the browser, a log or an error message | The refresh token never leaves the server-side token object; the session exposes only what it does today; errors carry a status, not a token; nothing is logged | V3 |
| J4 | The token is refreshed too late (requests fail) or on every request (rate limits, latency) | Refresh only inside the margin before expiry, decided from the `now` argument | V3 |
| J5 | A price the API would reject, or an absurd one, is sent because the client parsed it loosely (`1e5`, a misplaced comma such as `120,5` or `1,2,3`, a misplaced `₱`, negative, more than two decimals, above the ceiling) | `readPrice` accepts only plain decimal text within bounds, with `1,000` accepted as a thousands separator and a comma anywhere else rejected; everything else is a field error before any request | V1 |
| J6 | A slow response from an earlier load overwrites newer data (a list shows stale orders after a reload) | The load reducer ignores a response that is not from the latest request | V4 |
| J7 | Server text reaches the page as HTML | Messages stay text rendered by React; no `dangerouslySetInnerHTML` appears in the dashboard | V6 |
| J8 | An API field error is shown under the wrong field, or dropped | Mapping from `ApiError.fields` to form fields is a tested function | V5 |

## 3. Test list

Vitest, in `web/lib/**`, no DOM. Times are passed in as `now`.

| # | Behaviour | File | Fails first because |
|---|---|---|---|
| V1 | `readPrice`: accepts `120`, `120.5`, `120.50`, surrounding spaces; rejects empty, `abc`, `-1`, `0`, `1e5`, three decimals, above the ceiling, and a comma anywhere but a thousands separator (`120,5`, `1,2,3`, `,5`, `1,00`), a `₱` anywhere but the start (`12₱`, `₱₱5`) and spaces inside the number (`1 2 0`); accepts `1,000`, `12,345.50`, `1,000,000` and a leading `₱`; returns exactly what the page computed for input both accept | `lib/dashboard/price.test.ts` | stub |
| V2 | The 401 retry cases listed in scope | `lib/dashboard/api.test.ts` | stub |
| V3 | The token refresh cases listed in scope; the returned session fields are exactly today's; an error result carries no token text | `lib/auth/refresh.test.ts` | stub |
| V4 | Load reducer: loading, loaded, failed with a message, reload keeps the old data visible if the page does today, a stale response is ignored | `lib/dashboard/load.test.ts` | stub |
| V5 | Form functions for products, resellers and the quote page: form values to request body; client validation messages; `ApiError` to field messages | `lib/dashboard/*-form.test.ts` | stub |
| V6 | Guard: no dashboard page or component uses `dangerouslySetInnerHTML`; no file under `app/(dashboard)` defines a function that parses or validates input (checked by a size and pattern scan: each `page.tsx` under a line limit set just above the largest page after the refactor, and no `Number(`/`parseFloat(` in pages) | `lib/dashboard/structure.test.ts` | pages are over the limit |
| V7 | The fake-API and real-stack Playwright suites pass unchanged | `web/e2e`, `web/e2e-real` | n/a |

## 4. Commit sequence

1. `docs: plan dashboard logic in web/lib` (this file, alone).
2. Cycle 1, price: `test:` V1 → `feat:`/`refactor:` move `readPrice`, page imports it.
3. Cycle 2, retry: `test:` V2 → `refactor:` extract; `useApi` wires it.
4. Cycle 3, token refresh: `test:` V3 → `refactor:` extract; `auth.ts` wires it.
5. Cycle 4, load: `test:` V4 → `feat:` reducer and hook → `refactor:` every page uses it.
6. Cycle 5, forms: `test:` V5 → `refactor:` products, then resellers, then the quote page,
   then anything left in the other pages.
7. `test:` V6 if not already in an earlier test commit; it is green after cycle 5.
8. `docs:` `web/README.md` and playbook status.

Where a step moves existing behaviour without changing it, the tests are written against a
stub first (red), then the code moves (green). Behaviour found to be wrong on the way is not
fixed silently: stop and report it.

## 5. Open questions

None.
