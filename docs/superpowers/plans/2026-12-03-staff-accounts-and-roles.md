# Plan: staff accounts and roles

Date: 2026-12-03. Work item: `PI5`, parity increment 5 of
`county-architecture/design/2026-12-01-itemcount-parity-roadmap.md` (ADR 0020). ADRs that govern
it: 0002 (Google sign-in, identity is `(provider, subject)`), 0003 and 0021 PD11 (resellers keep
account-free links), 0009 (the schema works for the previous release), 0013 and 0015 (lock order,
tenant from the credential, a foreign row is a 404), 0021 PD5 (owner and staff), and **0022**
(`county-architecture/adr/0022-staff-accounts-and-roles.md`), which this plan builds line by line.

ADR 0022 is **proposed**: Claude decided it under Jason's delegation of 2026-12-03 and it becomes
accepted when Jason merges it. ADR 0020 requires it before this item's code merges. The build
does not wait for it; Jason's merge of PR A does.

**Two pull requests, one plan.** About 21 cycles together.

| PR | Branch | Contents | Migration |
|---|---|---|---|
| A | `pi5-staff-roles` (this one, on `main` at `16027ba`) | Who may call what: the staff table, the caller's role, one access check on every operation, role tests on all 41 existing operations, `role` on `GET /me`, a dashboard that hides what staff are refused | `V12__staff_members.sql` |
| B | `pi5-staff-invitations`, stacked on A | Who can become staff and who did it: actors on events, invitations, joining, removal, the Staff screen, the set-up screen | `V13__report_actors.sql`, `V14__staff_invitations.sql` |

Each ships alone. After A no staff member can exist (nothing creates a `staff_member` row), so
nothing changes for anyone, and the access check is proven by tests that insert the row. B is the
first release in which a second person reaches a business.

## 1. Scope and non-goals

The source. Roadmap increment 5: "Invite staff by Google account; roles enforced by the API;
actor on every event" (L, 2 PRs). Its security table answers "Staff member changes prices,
settings or staff" with "Role checked by the API on every owner-only endpoint; a test per
endpoint for the staff caller", and "Removed staff member keeps access" with "Membership checked
on every request, not cached in the session". Its section 5: "Permissions enforced by the API;
the dashboard hides only what the API already refuses." ADR 0021 PD5: "Staff do the daily work:
orders, quotes, the production run, delivery reports, adding resellers and sharing their links.
Only the owner changes what costs money or grants access: prices and price tiers, settings, staff
[...] Staff sign in with Google, invited by email address [...] Membership and role are read on
every request."

In scope:

- A staff member of a business, resolved from the verified Google subject on every request.
- One declared access level per operation, checked in one filter (section 3).
- The owner invites an address, cancels an invitation and removes a staff member. The invited
  person joins from the set-up screen.
- `order_event` and `discrepancy_report` record the user who acted.
- The dashboard: a Staff screen for the owner; for staff, no owner-only links or controls.

Non-goals (YAGNI):

- No third role, no role column, no permission matrix, no role or tenant in any request.
- No ownership transfer, no promotion or demotion, no second owner. A staff member cannot leave on
  their own.
- No second business per user. No business switcher.
- No email or SMS: county sends none until increment 19. No invitation link, no token.
- No audit log and no audit table (increment 6). No actor on quotes, resellers, products, prices
  or settings: no row names one today.
- No names on delivery reports or quotes in the dashboard; the user ids are stored only.
- No backfill of any existing row. No clean-up job for expired invitations.
- No change under `/api/order/{token}`, to `auth.ts` or to the Auth.js session.
- No rate limiting in the API. No new runtime dependency.
- The functional spec's section 12 row "Several users per business with roles" is in
  `county-architecture`; this item does not edit that repository beyond ADR 0022.

## 2. Threat model

Assets: a tenant's prices, price tiers and settings; resellers' names, mobile numbers and order
links; orders, quotes and reports; who is staff and their addresses; the record of who acted.

Actors: owner; staff member; removed staff member; invited person who has not joined; someone
else who learns of an invitation or signs in with a look-alike or reassigned address; reseller
holding a link; anonymous caller; owner or staff of another tenant.

Entry points: all 41 operations outside `/api/order/{token}` (staff now reach 25 of them);
`GET /staff`, `POST /staff/invitations`, `DELETE /staff/invitations/{id}`, `DELETE /staff/{id}`;
`GET /invitations` and `POST /invitations/{id}/accept`, the only operations that show anything of
a business to someone outside it; the `email`, `email_verified` and `hd` claims; the set-up and
Staff screens.

| # | Abuse case | Control | Test |
|---|---|---|---|
| A1 | Staff member changes prices, tiers, settings, a reseller's block or tier, or staff | `@Requires` on the operation, checked in `AccessFilter` before the body is read: 403 | R3, R5 to R8, T8 |
| A2 | A new operation ships with no stated access | An undeclared operation is owner only at run time; the structure test fails on one and pins every level against ADR 0022's table | D2, S2, S3, S5 |
| A3 | Removed staff member keeps access through an open tab or an unexpired Google token | Membership read from the database in the filter and again in the service's transaction; nothing in the session; the shell asks `GET /me` on its poll | R11, T6, W4, E2 |
| A4 | Staff or owner of tenant B reads or changes A's orders, quotes, resellers, reports, staff or invitations | Tenant from the caller's own membership; 404 | I1, I2, I3 |
| A5 | Staff of A probes B through an owner-only operation | The 403 is decided before any row is read: same answer for own ids, B's ids and none | I1 |
| A6 | `role`, `tenantId` or an expiry sent in a query, header or body | Never read; unknown body fields are ignored | R4, T3 |
| A7 | A look-alike address claims an invitation: other case, dots, a plus tag, look-alike letters, a longer domain | ASCII only; exact match after trim and lower-case; no provider rules | N1, N2, V2 |
| A8 | An unverified or reassigned address claims one | `email_verified` JSON true and Google authoritative (`@gmail.com` or `hd`) on that request's token; 7 days; single use; the owner sees who joined | N2, N3, V2, V4 |
| A9 | The email is later taken for the identity | Membership bound to the user behind `sub`; the email is not read after joining | V5 |
| A10 | An owner captures a person by inviting their address | Joining is a `POST` the person chooses; set-up stays beside it; only the business's name is shown | V1, V3, E5 |
| A11 | A signed-in user lists or guesses others' invitations, or learns whether an address uses county | Only invitations the caller's token can claim are listed; any other id is the same 404; inviting answers the same for any address | V1, V4, T7 |
| A12 | The owner removes themselves; a business is left with no owner | The owner is not a staff row; no operation writes `owner_user_id` | T6 |
| A13 | One user in two businesses, or owner and staff at once | `UNIQUE (user_id)`; join and create refuse under the identity advisory lock | M1, R12, V4, C2 |
| A14 | Two joins; a join racing a cancel; two invites at the limit | Section 3 locks | C1, C2, C3 |
| A15 | A staff action is recorded as the owner's | Events store the caller's user id | H1, H3 |
| A16 | An invited or staff address leaks into a log, an error, a request address, an event row or a reseller's page | No logger (`NoLoggingTest`); refusals never repeat input; the address travels in a body only; events hold ids; a link shows the business's name and no role | T3, V2, H1, H4 |
| A17 | An oversized or malformed address, a NUL or a line break | Bounds and form at the boundary: 422 on `email` | N1, T3 |
| A18 | Thousands of invitations | 50 staff and open invitations per business; rate limiting stays at the edge | T4, C3 |
| A19 | Markup in a business name or an address on a screen | React text | E5 |
| A20 | No credential, or a reseller's link token as the bearer, on any operation here | `@Authenticated`: 401 | `OwnerAuthApiTest` walk (B adds the six paths to `NAMED`), I3 |
| A21 | Version skew shows staff an owner-only control that works, or hides the owner's | The API refuses whatever the page shows; a missing `role` reads as owner only on an API that has no staff | W1, W2, E3, E6 |
| A22 | A removed staff member rejoins through an invitation still open for them: the owner invites A, A joins, the owner invites A's address again, the owner removes A, and A's token lists and accepts the new invitation, so A is staff again and nothing tells the owner (found in the final review of PR B) | `Staff.remove` deletes, in the same transaction as the staff row, this business's invitations whose address equals the canonical form of the address county last saw for that user (`app_user.email`); another business's invitation, this business's invitation to another address, and a member with no known address are untouched; an address that is not plain ASCII matches nothing; the same 404 as any unknown invitation; remove takes the staff row then at most one invitation row, so it waits for a join that holds the invitation and cannot deadlock with invite, cancel or accept. Residual: X4 | T9 (six cases, `StaffRemovalApiTest`), C4 (`StaffRemovalConcurrencyTest`), E7 (rejoin steps), W11 and E4 (the dialog tells the owner to cancel the rest) |
| A23 | A person joins and the owner cannot tell who: `accept` provisioned the user with no name and no address, and only `GET /me` wrote them (found in the final review of PR B) | `accept` passes the token's name and email to the same `Identities.user` call `GET /me` uses, read by the one `TokenEmails.of`, inside the joining transaction; a refused accept rolls it back | V6 (`InvitationAcceptApiTest`, a subject county had never seen, no `/me` first) |

Residual risks found in review, with their controls:

| # | Residual risk | Control |
|---|---|---|
| X1 | A removed staff member keeps every reseller link they saw: a link is a bearer credential until it expires or is reissued | The owner reissues links after a removal. PR B's Remove dialog says so ("Their access ends now. Links they saw still work until you reissue them. Cancel any invitation still open for them."), pinned by a wording test (W11) |
| X2 | A staff member can reissue every reseller's link, locking resellers out until the links are resent | Accepted: it follows from PD5 (staff keep Reissue link). The audit log of increment 6 will show who |
| X3 | `GET /price-tiers/{id}/prices` is owner only, but staff can read any tier's price by drafting a quote for a reseller on that tier | Accepted: the owner-only rule hides the editor and the tier tables, not the prices. Staff see prices on orders and quotes anyway |
| X4 | An invitation to a second address of the same person that the owner leaves open, or to the address they joined with when county has since seen a different one for them (the account's own address changed, such as a Workspace rename): removal withdraws only the invitations for the address county last saw, and county knows no other address of theirs. That person can claim it with a token verified for that address and be staff again | Accepted: no new column (the address is the one on `app_user`; H4 stays true). The Remove dialog says "Cancel any invitation still open for them", the owner's Staff list shows every open invitation, and the person reappears in the list by name and address (A23), so the owner sees it and can remove them again |

## 3. Design

### Data model

- The owner stays `business.owner_user_id`. Staff are rows of `staff_member`; a row exists exactly
  while the person has access. No role column: the role is which of the two the caller is.
- One business per user, which is what today's code assumes (`business_owner_user_unique`):
  `staff_member.user_id` is unique, joining refuses an owner or a staff member, and
  `POST /tenants` refuses a staff member. If both exist (only a rollback can cause it), ownership
  wins.
- `domain/Role` (`OWNER`, `STAFF`, a `Wire` enum). A user's role in a business never changes.

### Access (PR A)

- `domain/Access` (`SIGNED_IN`, `MEMBER`, `OWNER`) with `verdict(Optional<Role>)` giving
  `ALLOWED`, `NOT_A_MEMBER` or `OWNER_ONLY`. Pure.
- `api/Requires` (annotation, one `Access`), on every resource method of an `@Authenticated`
  class, never on the class.
- `api/AccessFilter` (a JAX-RS request filter reading `ResourceInfo`). It leaves a class that is
  not `@Authenticated` alone (the two reseller resources) and leaves an anonymous identity to
  `@Authenticated` (401). `levelOf(method)` is the declared level, and `OWNER` when there is
  none: deny by default. `SIGNED_IN` passes; otherwise it asks `Tenants.member(subject)` and maps
  `NOT_A_MEMBER` to `Problem(404, "Not found")` and `OWNER_ONLY` to `Problem(403, "Only the
  owner can do this")`. It is the only place that reads `@Requires` and the only 403 in the API.
  It runs before the body is read and blocks on the database, so the builder confirms with R1
  that it runs on a worker thread.
- Services keep taking the subject and resolving the tenant in their own transaction. So a
  removal between the filter and the service is still a 404, and no signature changes.

The levels are ADR 0022's table. Owner only (13): `POST /products`, `PUT /products/{id}`,
`POST /price-tiers`, `PUT /price-tiers/{id}`, `GET /price-tiers/{id}/prices`, `PUT` and `DELETE
/products/{id}/tier-prices/{tierId}`, `PUT /resellers/{id}/price-tier`, `PUT /resellers/{id}`,
`POST /resellers/{id}/block`, `/unblock`, `PUT /settings`, `PUT /settings/order-window`. Signed in
(3): `GET /me`, `POST /tenants`, `GET /settings/preview`. Member: the other 25. PR B adds four
owner-only staff operations and two signed-in invitation operations.

### `persistence`, PR A

- `StaffMember` (entity).
- `Tenants`: `member(subject)` returns `Optional<Results.Caller>` (`userId`, `tenantId`, `role`):
  the business the user owns, else the one they are staff of, read as ids only. `of`, `lockedOf`
  and `idOf` resolve through it and load the business by id, so the locked read stays the first
  read of the business (`api/README.md`, quote lock note). `Business.ownedBy` goes.
- **Split, not grown:** `Owners` loses `user()`, `me` and `create` to a new `Accounts` (who the
  caller is), and keeps settings. `OwnerResource` loses `GET me` and `POST tenants` to a new
  `AccountResource` (tagged "Owner Resource", so the contract's tags do not move) and keeps the
  three settings operations. `Accounts.me` answers the tenant and role of an owner or a staff
  member; `Accounts.create` refuses a staff member with 409 "You already belong to a business",
  under the advisory lock `user()` already takes.

### Invitations (PR B)

- `domain/InvitationRules` (pure): `LIFETIME` (7 days), `MAX_PEOPLE` (50); `canonical(text)`
  trims and lower-cases and refuses anything but: ASCII, at most 254 characters, 1 to 64 before
  one `@`, letters, digits and `._%+-` before it, letters, digits, `-` and `.` after it with at
  least one dot; `claimable(Requests.TokenEmail)` gives the canonical address only when the token's
  `email_verified` is the JSON value true and the address ends in `@gmail.com` or `hd` is set;
  `expired(expiresAt, now)` is true at the instant.
- `api/TokenEmails` reads `email`, `email_verified`, `hd` and `name` from the request's token into
  `Requests.TokenEmail`, each only when it is text (`email_verified` as the JSON value). The stored `app_user.email` never decides who someone is or who may join; `Staff.remove` reads it only to withdraw that person's open invitations (A22).
- `persistence/Staff` (the owner's side), one method per action:
  - `list(subject)`: staff by `joined_at`, invitations by `invited_at`.
  - `invite(subject, email)`: locks the business, then renews the address's invitation (200), or
    checks the limit and inserts one (201). An expired invitation counts toward the limit until
    it is cancelled. No user is created or looked up.
  - `cancel(subject, id)`: deletes one invitation of the caller's tenant, else 404.
  - `remove(subject, id)`: deletes one staff row of the caller's tenant, else 404, and in the same
    transaction this tenant's invitations whose address equals `InvitationRules.canonical` of the
    removed user's `app_user.email` (nothing when it is null or not plain ASCII).
- `persistence/Invitations` (the invited person's side):
  - `open(subject, tokenEmail)`: unexpired invitations whose address equals the claimable one,
    with the business's name.
  - `accept(subject, tokenEmail, id)`: the identity advisory lock; 409 if the user owns or belongs
    to a business; the invitation locked for writing, 404 unless it is claimable and unexpired;
    insert `staff_member`, delete the invitation. The user is provisioned with the token's name
    and email, as `GET /me` does (`TokenEmails.of` is the one reader of both), so the owner sees
    who joined whether or not they open the dashboard.
- `api/OwnerStaffResource`: `GET staff`, `POST staff/invitations`, `DELETE
  staff/invitations/{id}`, `DELETE staff/{id}` (204). `api/InvitationResource`: `GET invitations`,
  `POST invitations/{id}/accept` (204). `api/StaffViews`. `Inputs.Invitation(@NotBlank @Size(max =
  254) @Storable String email)`; a bad form is 422 on `email`, "Enter an email address such as
  maria@gmail.com".
- No idempotency key: an invite is keyed by its address, a join replayed is 409 (the dashboard
  reads that as joined), and a delete replayed is 404. None of them can mint anything twice.

### Actors (PR B)

- `Tenants.caller(subject)`: the `Results.Caller` or 404. `OrderActions` records `caller.userId`,
  not `business.ownerUserId`; `OrderHistory.byOwner` becomes `byMember`.
- `Results.OrderEvent` and `OrderEventView` gain `actorRole` (`owner`, `staff` or null), computed
  in Java from `actor_user_id` and the business's owner, for the owner's and staff's view only.
  `actorType` stays the party. A link still gets the business's name and a null role.
- `Discrepancies` sets `filed_by_user_id` and `resolved_by_user_id` when the business's side
  acts. They are not on the wire.
- What increment 6 gets: `Tenants.caller` inside the mutation's transaction; actors as `app_user`
  ids (never deleted, never an email in an event row); `staff_member.invited_by_user_id` and
  `joined_at`. What it still has to add: entries for invite, cancel, join and remove, and actors
  for quotes, resellers, products, prices and settings.

### Locks (ADR 0015)

`api/README.md`'s list gains, in PR B:

3. `staff_invitation`: inviting locks the business for writing, then the address's invitation if
   one exists; cancelling locks only the invitation; joining takes the identity advisory lock, then
   the invitation, and none of the canonical four.

`staff_member` is not a lock target: rows are inserted and deleted, and nothing waits on one.
Removing deletes the staff row, then at most one invitation row (an address has one invitation per
business): the invitation is the last target and nothing is requested while it is held, and it takes
no business lock. A join holds the invitation first and inserts the staff row of its own user, which
a removal never waits for; the removed person's own join reads their membership first (409 until the
removal commits, 404 after). A request running when a removal commits finishes; the next is refused. The identity advisory lock
is always a transaction's first lock, and no workflow that takes it takes a canonical lock after.

### Migrations

All expand-first (ADR 0009). The previous release ignores them; rolled back, it answers staff 404
and shows them set-up.

- `V12__staff_members.sql` (A): `staff_member(id, tenant_id → business, user_id → app_user,
  invited_by_user_id → app_user, joined_at)`, all not null, `UNIQUE (user_id)`, `UNIQUE
  (tenant_id, id)`.
- `V13__report_actors.sql` (B): `discrepancy_report.filed_by_user_id` and `resolved_by_user_id`,
  nullable, to `app_user`; a check that a user id is only on the `owner` party's act;
  `discrepancy_report_guard()` replaced so that resolving cannot change `filed_by_user_id`.
  Existing rows stay null: with the party `owner`, null means the owner. `order_event` needs no
  migration: its rows already hold the owner's user id, who was the only possible actor.
- `V14__staff_invitations.sql` (B): `staff_invitation(id, tenant_id → business, email
  VARCHAR(254) with CHECK (email = lower(email)), invited_by_user_id → app_user, invited_at,
  expires_at)`, `UNIQUE (tenant_id, email)`, `UNIQUE (tenant_id, id)`, an index on `email`. The
  address is ASCII, so PostgreSQL and Java lower-case it alike.

Renumber if another PR merges first.

Deploy note for PR B: a rollback from B to A is not safe while staff exist. A's release still honours
`staff_member` rows, records the owner's user id on a staff member's confirm, cancel, deliver and
mark paid in the append-only `order_event` table (`OrderActions.java:112`), and has no removal
endpoint. Roll back past A, or delete the staff rows first. A rollback past A fails closed (the
version-skew table). Neither rollback starts (the version-skew table).

### OpenAPI

`./gradlew updateOpenApi`, the diff committed in the `feat:` that causes it.

- A: `MeView.role` (`owner`, `staff`, nullable). No path moves.
- B: `OrderEventView.actorRole` (nullable); `/staff` (`StaffView {staff: [StaffMemberView {id,
  displayName, email, joinedAt}], invitations: [StaffInvitationView {id, email, invitedAt,
  expiresAt}]}`), `/staff/invitations`, `/staff/invitations/{id}`, `/staff/{id}`, `/invitations`
  (`[OpenInvitationView {id, businessName, invitedAt, expiresAt}]`), `/invitations/{id}/accept`.

### Web

PR A:

- `lib/api-types.ts`: `MeView.role?`.
- `lib/dashboard/roles.ts` (new): `roleOf(me)` is the API's role, `owner` when a tenant comes with
  no role (an older API serves only owners), null with no tenant; `navFor(me)` is the navigation
  without Price tiers and Settings for staff.
- `lib/dashboard/errors.ts`: a 403 reads "Only the owner can do this".
- The shell holds `role`, filters the navigation, and asks `GET /me` on its 30 second poll: no
  tenant sends the tab to `/setup`.
- `_components/owner-only.tsx` (new, wiring): Settings, Price tiers and the tier editor show
  "Only the owner can open this page" to staff and call nothing.
- Products: staff see the list with prices, no Add product and no editing. Resellers: staff keep
  Add reseller, Copy link and Reissue link; no Block, Unblock or tier change.
- `e2e/fake-api.mjs`: a `/__role` test hook (`staff`, or `none` for a removed member) that makes
  `/me` answer so and the owner-only operations answer 403, until the next reset.

PR B:

- `app/(dashboard)/staff/page.tsx` (new; `proxy.ts` guards `/staff`): the staff, the open
  invitations, an invite form, Remove and Cancel invitation behind the existing dialog. After an
  invite it shows a line to copy: "Ask them to open {origin} and sign in with Google as {email}.
  The invitation lasts 7 days." `navFor` adds the Staff link only when the API said `role: "owner"`.
  The Remove dialog says that links the member saw still work until the owner reissues them (X1);
  `lib/dashboard/staff.ts` holds the sentence as `removeWarning` so a unit test can pin it.
- `app/(dashboard)/_components/shell.tsx`: PR A stores the defaulted role (an `/me` with a tenant and
  no role reads as `owner`, lines 54 and 55) and, on a poll, never replaces the business it already
  holds. B must keep the raw API role beside it for the Staff link, so an older API (no role) shows
  no Staff link, and must replace the business when `/me` names a different one.
- `lib/dashboard/staff.ts` (new): `readInviteForm` (the bounds above), `invitationState(invitation,
  now)`, `inviteHint(origin, email)`, `removeWarning`.
- `app/setup/page.tsx`: "Signed in as {email}" and Sign out; above the form, one card per
  invitation, "{business} invited you to join as staff" with Join; a 409 from Join goes to Orders.
  `lib/dashboard/invitations.ts` (new): `loadInvitations(get)`, empty on a 404.
- `lib/dashboard/orders.ts`: a history entry with no name reads "Staff" or "Owner" by
  `actorRole`.
- `e2e/fake-api.mjs` (staff, invitations, `actorRole`); `e2e-real/oidc-issuer.mjs` and
  `support.ts` pass `email_verified` and `hd` through; `e2e-real/staff.spec.ts` (new).

### Version skew

| Mix | What happens | Why it is safe |
|---|---|---|
| New web, older API | `/me` has no `role`: read as owner, with no Staff link; `GET /invitations` is 404: no cards | The older API has no staff, so every member is the owner. Less is shown, nothing wrong. W1, W2, W8, E3, E6 |
| Older web (open tab), new API | The owner's tab works as before. A person who joins from a new tab and still has an old one sees every link there; each owner-only call is 403 and the old tab shows its usual failure text. A staff event with no name reads "Owner" in an old tab | The API refuses whatever the page shows. A reload fixes the label |
| Rollback past A while staff exist (to the release before PR A) | Staff get `tenant: null` and the set-up screen from the older API | Fails closed. Deploy note: staff must not create a business then; if one does, ownership wins and the owner removes the stale row. As configured, a rollback past A or from B to A does not start: Flyway refuses a schema with migrations the older release does not have ("Detected applied migration not resolved locally"), and H3 does not change that: its setting ships in images built from H3 on, so this release's pod never becomes ready on this schema. The row says what the release would do if it were forced to start. `deploy/county/templates/api/deployment.yaml` is a `RollingUpdate` with `maxSurge: 1` and `maxUnavailable: 0`, so the running pod of the newer release keeps serving and nobody is locked out unless that pod is lost. This was read from the chart, not run on a cluster. |
| Rollback from B to A while staff exist | PR A's release honours `staff_member` rows, so staff keep working. It records the owner's user id on a staff member's confirm, cancel, deliver and mark paid (`OrderActions.java:112`, `history.byOwner(... owner.ownerUserId ...)`) in the append-only `order_event` table, and has no endpoint to remove staff | Not fail-closed: access stays and the record of who acted is wrong for as long as A runs. Deploy note for PR B: roll back past A, or delete the `staff_member` rows first. As configured, a rollback past A or from B to A does not start: Flyway refuses a schema with migrations the older release does not have ("Detected applied migration not resolved locally"), and H3 does not change that: its setting ships in images built from H3 on, so this release's pod never becomes ready on this schema. The row says what the release would do if it were forced to start. `deploy/county/templates/api/deployment.yaml` is a `RollingUpdate` with `maxSurge: 1` and `maxUnavailable: 0`, so the running pod of the newer release keeps serving and nobody is locked out unless that pod is lost. This was read from the chart, not run on a cluster. |
| Between A and B | `role` is `owner` for everyone with a business; nothing is hidden | No staff row can exist |
| New web (PR B), PR A's API | The Staff link shows, because A sends `role: "owner"` but has no `/staff`; the screen says "Could not load staff, try again" and the set-up screen shows no invitation card (`GET /invitations` is 404) | Nothing is granted and nothing is written: the owner's own calls are refused or absent, and a staff member never sees the link. Reachable only if A is deployed alone and web B is ready before API B, so ship API B first |

### Docs, in each PR

`api/README.md` (endpoint list, an access paragraph, the lock list in B), `web/README.md`,
`web/e2e-real/README.md` (B), `AGENTS.md` (B: "Never link accounts by email" gains "the one use
of a token's email is matching a staff invitation once, ADR 0022"), `docs/agent-playbook.md`
(section 7).

## 4. Test list

"Stub" means the smallest signature that throws. A staff caller is a `@TestSecurity` subject with
a `staff_member` row inserted by a fixture (`TestOwners.addStaff`, new); typed claims use
`@Claim(type = ClaimType.BOOLEAN)`. Tests that depend on the time pin `TestClock`. Existing tests
whose caller has no business and that expect a 400 or 422 from a member operation get a fixture
business in the `test:` commit that brings the filter, with the assertion unchanged (found:
`ErrorShapeApiTest.malformedJsonIsABadRequestProblem`; the builder looks for more and lists them).
A test of something that must be refused also shows the rightful caller succeeding, so that it
cannot pass before the operation exists.

### PR A

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| S1 | `AccountResource` declares exactly `GET me` and `POST tenants`; `OwnerResource` exactly the three settings operations; `Accounts` has `me` and `create` and `Owners` neither | `api/ResourceStructureTest`; `IdentityPersistenceTest` calls `Accounts` | classes missing; stub |
| D1 | `Access.verdict`: `SIGNED_IN` allows nobody, staff and owner; `MEMBER` refuses nobody as `NOT_A_MEMBER`; `OWNER` refuses staff as `OWNER_ONLY` and nobody as `NOT_A_MEMBER`; `Role` is `owner`, `staff` on the wire | `domain/AccessTest` (new) | stub |
| M1 | V12: `staff_member` exists; a second row for a user, a missing business and a missing user are refused | `api/StaffSchemaTest` (new) | no table |
| D2 | `AccessFilter.levelOf`: a method's declared level; `OWNER` for a method with no `@Requires` | `api/AccessFilterTest` (new, plain JUnit) | stub |
| S2 | Every operation of an `@Authenticated` resource declares `@Requires`; none under `order/{token}` does | `api/ResourceStructureTest` | no annotation |
| S3 | Each declared level equals the table pinned in the test from ADR 0022 (41 rows), and every operation has a row | same | no declarations |
| R1 | A signed-in caller with no business gets 404 "Not found" on every member and owner operation of the contract, with an empty and with a valid body; the three signed-in operations still answer | `api/StaffAccessApiTest` (new; walks the contract as `OwnerAuthApiTest` does) | some answer 422 before the tenant is looked up |
| R2 | As the owner, no operation of the walk answers 403; the existing suite is the rest of the proof | same | guard: passes when written; say so |
| R3 | As staff, an operation answers 403 with the problem "Only the owner can do this" exactly when it is in the pinned owner-only set; the three sets cover the contract | same | 404: staff resolve to no business |
| R4 | `?role=owner`, an `X-Role` header and `role` and `tenantId` in the body change nothing for a staff caller | same | 404, not 403 |
| R5 | Staff, valid body, real ids: `POST /products` and `PUT /products/{id}` are 403; no row is added and the price, minimum and `active` are unchanged | same | 404, not 403 |
| R6 | The same for the six price tier operations, including a reseller's tier | same | as R5 |
| R7 | The same for `PUT /resellers/{id}`, block and unblock | same | as R5 |
| R8 | The same for `PUT /settings` and `PUT /settings/order-window` | same | as R5 |
| R9 | `GET /me`: an owner has `role: "owner"`; a caller with no business has null; a staff member has the business they belong to and `role: "staff"` | `api/IdentityApiTest` | no `role`; staff have no tenant |
| R10 | A staff member does the daily work: reads orders, counts, products, resellers, tiers, quotes, reports, the production run and settings; confirms, delivers and marks paid; creates and sends a quote; adds a reseller and reissues a link; files and resolves a report | `api/StaffWorkApiTest` (new) | 404 from the services |
| R11 | Once the staff row is deleted, the same calls are 404 and `/me` has no tenant; a service called directly with that subject throws `NOT_FOUND` | same | first call is 404 |
| R12 | `POST /tenants` by a staff member is 409 "You already belong to a business" and creates nothing; an owner's second create is still 409 | `api/IdentityApiTest` | 201 |
| I1 | Staff of A: B's order, quote, reseller and report by id are 404 on read and on every action; A's lists, counts and production run hold nothing of B; an owner-only operation with B's ids is the same 403 as with A's | `api/IsolationApiTest` | lists are 404 |
| W1 | `roleOf`: the API's role; `owner` for a tenant with no role; null with no tenant | `web/lib/dashboard/roles.test.ts` (new) | stub |
| W2 | `navFor`: staff get no Price tiers and no Settings; an owner gets every link | same | stub |
| W3 | A 403 reads "Only the owner can do this" | `web/lib/dashboard/errors.test.ts` | "Could not save, try again" |
| W4 | `auth.ts`, `lib/auth` and `types/next-auth.d.ts` name no role and no tenant | `web/lib/dashboard/structure.test.ts` | guard for A3: passes when written; say so |
| E1 | Fake API as staff: no Price tiers or Settings link; Products shows prices with no Add and no editing; Resellers has Add, Copy link and Reissue and no Block or tier change; `/settings` and `/price-tiers` show "Only the owner can open this page"; no request of the walk was answered 403 | `web/e2e/demo.spec.ts` | links shown |
| E2 | Fake API: when `/me` loses its tenant, the open tab is on `/setup` within one poll | same | stays |
| E3 | Fake API in `/__legacy` (no `role`): every owner screen is there | same | guard for A21: passes when written; say so |

### PR B

| # | Behaviour | Class | Fails first because |
|---|---|---|---|
| H1 | A staff member's confirm, cancel, deliver and mark paid each write an event with their user id; the owner's and staff's view shows their name and `actorRole: "staff"`, the owner's events `owner`, a reseller's null; the link shows the business's name and a null role | `api/OrderHistoryApiTest` | the owner's id and name |
| H2 | V13: the two columns exist, nullable; a user id on a reseller's filing is refused; resolving cannot change `filed_by_user_id`; a row written without them still inserts and resolves | `api/DiscrepancySchemaTest` | no column |
| H3 | A report filed by staff holds their user id; one a reseller filed and the owner approved holds the owner's as resolver and no filer id | `api/DiscrepancyApiTest` | null |
| H4 | `order_event`, `discrepancy_report` and `staff_member` have no column for an email or a name | `api/StaffSchemaTest` | guard for A16: passes when written; say so |
| N1 | `canonical`: trims and lower-cases; keeps dots and plus tags; refuses empty, 255 characters, 65 before the `@`, no `@`, two `@`, no dot in the domain, a space, a NUL, a line break, a quote, `<`, and a Cyrillic look-alike letter | `domain/InvitationRulesTest` (new) | stub |
| N2 | `claimable`: verified `@gmail.com` and verified with `hd` give the canonical address; not verified, verified without `hd` on another domain, `@gmail.com.evil.test` and `@notgmail.com` give none | same | stub |
| N3 | `LIFETIME` is 7 days; `expired` is true at the instant and false a microsecond before | same | stub |
| M2 | V14: `staff_invitation` exists; a second row for an address in one business and an upper-case address are refused; two businesses may invite one address | `api/StaffSchemaTest` | no table |
| S4 | `OwnerStaffResource` declares exactly its four operations and `InvitationResource` its two | `api/ResourceStructureTest` | classes missing |
| S5 | The pinned tables of S3 and R3 gain the six rows; `OwnerAuthApiTest.NAMED` gains the six paths | `api/ResourceStructureTest`, `api/StaffAccessApiTest`, `api/OwnerAuthApiTest` | no such operations |
| T1 | `POST /staff/invitations` is 201 with the canonical address and `expiresAt` 7 days after the pinned time; `GET /staff` lists it; no `app_user` row is created | `api/StaffApiTest` (new) | 404, no path |
| T2 | The same address again, in another case and padded, is 200 with the same id and an expiry from the later pinned time | same | 404 |
| T3 | `email` missing, empty, 255 characters, with no `@`, a look-alike letter, a NUL, a line break and `<script>` are each 422 on `email` and the answer does not repeat it; `role`, `tenantId` and `expiresAt` in the body are ignored | same | 404 |
| T4 | With 50 staff and invitations together, the next new address is 409 and a renewal is still 200 | same | 201 |
| T5 | `DELETE /staff/invitations/{id}` is 204 and the row is gone; again is 404 | same | 404 on the first |
| T6 | `DELETE /staff/{id}` is 204; that member's next call is 404; again is 404; the owner's own user id and an unknown id are 404 and the business keeps its owner; the member's order events still show their name | same | 404 on the first |
| T7 | An invite answers 201 alike for an unknown address, a county user's, another business's owner's, and this business's own owner's and staff's | same | 404 |
| T8 | As staff, the four staff operations are 403 and nothing is written, while the owner's same call succeeds | `api/StaffAccessApiTest` | the owner's call is 404 |
| V1 | `GET /invitations` lists, for a caller whose token can claim the address, the id, the business's name and the two times, and no other field; an expired, a cancelled and another address's invitation are not listed | `api/InvitationApiTest` (new) | 404, no path |
| V2 | Not listed, and 404 on accept, for a token with `email_verified` false, missing, or the text `"true"`; a verified address that is not `@gmail.com` and has no `hd`; the invited address with other dots, a plus tag, a longer domain; another address. Each case ends with the rightful token joining. No answer repeats an address | same | 404, no path; then the rightful accept is 404 |
| V3 | Accept is 204; `/me` then has the business and `role: "staff"`; the invitation is gone; the owner's `GET /staff` shows the member's name, address and `joinedAt` | same | 404 |
| V4 | Accept at the instant of expiry, of a cancelled, an unknown and another person's invitation is the same 404 body; by a caller who owns or belongs to a business it is 409 "You already belong to a business" and nothing changes; a microsecond before expiry it is 204 | same | the 409 and the 204 are 404 |
| V5 | After joining, the same subject with another email, or with `email_verified` false, is still staff; another subject with the member's address has no business and no invitation to claim | same | 404 |
| C1 | Two accepts at once by one subject make one staff row; an accept racing a cancel ends joined or 404, never both | `api/InvitationConcurrencyTest` (new; `BlockedRequest`) | 404, no path |
| C2 | An accept racing `POST /tenants` by the same subject: exactly one succeeds | same | 404, no path |
| C3 | An invite waits for a held business row; two invites at 49 give one 201 and one 409 | same | 404, no path |
| I2 | Owner of B: `GET /staff` shows nothing of A's; deleting A's invitation id or staff id is 404 and A's rows remain; B inviting an address A invited makes a second row, and joining B's leaves A's unclaimed | `api/IsolationApiTest` | 404, no path |
| I3 | A link token as the bearer is 401 on the six operations; a signed-in user with no business gets 404 on the four staff operations and an empty `GET /invitations` | same | `GET /invitations` is 404 |
| W5 | `readInviteForm`: trims; the bounds and form of N1; the message | `web/lib/dashboard/staff.test.ts` (new) | stub |
| W6 | `invitationState(invitation, now)`: `pending`, and `expired` at the instant | same | stub |
| W7 | `inviteHint(origin, email)` is the sentence to copy | same | stub |
| W8 | `loadInvitations`: the list; empty on a 404; throws on anything else | `web/lib/dashboard/invitations.test.ts` (new) | stub |
| W9 | `orderHistory`: a nameless event reads "Staff" with `actorRole: "staff"`, "Owner" for the owner, and "Owner" when an older API sends no `actorRole` | `web/lib/dashboard/orders.test.ts` | "Owner" for staff |
| W10 | `navFor`: the Staff link only when the API said `role: "owner"`; `proxy.ts` guards `/staff` | `roles.test.ts`, `structure.test.ts` | no link; no folder |
| W11 | `removeWarning` is the sentence that says links the member saw work until the owner reissues them and to cancel any invitation still open for them; the Remove dialog shows it | `web/lib/dashboard/staff.test.ts`, `web/e2e/demo.spec.ts` (E4) | stub |
| E4 | Fake API: the owner invites, sees the line to copy and the pending row, cancels it, and removes a member through the dialog; staff have no Staff link and `/staff` shows the owner-only notice | `web/e2e/demo.spec.ts` | no page |
| E5 | Fake API: a signed-in user with no business and one invitation sees the card, "Signed in as", and the set-up form; a business named `<img src=x onerror=alert(1)>` is text; Join lands on Orders with the staff navigation | same | no card |
| E6 | Fake API in `/__legacy`: no Staff link; set-up shows no card and no error | same | guard for A21: passes when written; say so |
| E7 | Real stack: the owner invites an address; a second user whose token is verified for it joins, confirms an order, and the owner sees their name in the history; the staff member's `PUT /settings` is 403; the owner removes them, their next call is 404 and their tab lands on set-up; a user with the same address unverified sees no card | `web/e2e-real/staff.spec.ts` (new) | no page |
| E8 | The owner journey gains a Staff chapter with its screens | `web/e2e-real/journey-owner.spec.ts` | no page |
| V6 | A subject county has never seen accepts over HTTP with no `/me` first: the owner's `GET /staff` shows their name and address (the token's, as `/me` records them) | `api/InvitationAcceptApiTest` | `displayName` null |
| T9 | Removal withdraws the invitations: the rejoin sequence ends with the invitation gone, the person's list empty and their accept the same 404 as an unknown id; another business's invitation to the address, this business's to another address, and a member with no known address are untouched; the stored address is canonicalised before it is compared and an address that is not plain ASCII (Kelvin sign) matches nothing | `api/StaffRemovalApiTest` | the invitation stays |
| C4 | A removal waits for a join that holds the invitation, finishes with 204, and the join stands | `api/StaffRemovalConcurrencyTest` | the removal never waits |
| E9 | Real stack: after the member joins the owner invites the address again; the removal ends with no invitation (API, the person's list, their accept 404, `/me` without a business) and the owner's screen says "No open invitations." without a reload | `web/e2e-real/staff.spec.ts` | the screen kept the row |

`OwnerAuthApiTest`, R1 and R3 read the committed contract, so they cover a new path as soon as
OpenAPI is updated and S5's rows are in; the builder confirms each ran against the six. Every
existing spec passes unchanged.

## 5. Commit sequence

Each numbered step is `test:` → `feat:` → `refactor:` (or the reason there is none), unless
marked. **No commit lets a staff row reach an owner-only operation:** in PR A the filter (steps
4 and 5) lands before the services resolve staff (step 7).

PR A, on `pi5-staff-roles`:

1. `docs: plan staff accounts and roles` (this file, alone).
2. Identity split: `test:` S1 (red, stubs) → `refactor:` `Accounts`, `AccountResource`; the suite
   and the contract are unchanged.
3. Rule and table: `test:` D1, M1 → `feat:` `Role`, `Access`, V12, `StaffMember`.
4. Declarations and non-members: `test:` D2, S2, S3, R1, R2, and the fixture businesses named
   above → `feat:` `Requires` on all 41, `AccessFilter`, and `Tenants.member` knowing owners only,
   so a staff row is still nobody.
5. Staff are refused: `test:` R3 to R8 → `feat:` `Tenants.member` reads `staff_member`: a staff
   member is 403 on the owner-only operations and still 404 from every service.
6. `GET /me`: `test:` R9 (owner and nobody) → `feat:` `role`, OpenAPI.
7. Staff reach their business: `test:` R9 (staff), R10, R11, I1 → `feat:` `Tenants.of`,
   `lockedOf`, `idOf` through `member`; `Business.ownedBy` removed in the `refactor:`.
8. One business per user: `test:` R12 → `feat:`.
9. Web role: `test:` W1 to W4 → `feat:` `roles.ts`, the 403 text.
10. Staff dashboard: `test:` E1, E2, E3, with the fake API's `/__role` → `feat:` the shell,
    `owner-only.tsx`, Products, Resellers.
11. `docs:` both READMEs, the playbook's PI5 row.

PR B, on `pi5-staff-invitations`. S4, S5 and T8 grow with each step that adds an operation (4 to
8): that step's `test:` adds its rows. A lock is tested in the step that takes it.

1. Order actors: `test:` H1 → `feat:` `Tenants.caller`, `byMember`, `actorRole`, OpenAPI.
2. Report actors: `test:` H2, H3, H4 → `feat:` V13, `Discrepancies`.
3. Rules: `test:` N1 to N3 → `feat:` `InvitationRules`.
4. Invite: `test:` M2, S4, S5, T1 to T4, T7, T8, C3 → `feat:` V14, `StaffInvitation`,
   `Staff.invite` and `list`, `OwnerStaffResource`, OpenAPI.
5. Cancel: `test:` T5, I2's invitation cases → `feat:`.
6. See an invitation: `test:` S4, S5, V1, V2 (listing) → `feat:` `TokenEmails`,
   `Invitations.open`, `InvitationResource`, OpenAPI.
7. Join: `test:` V2 (accept), V3, V4, V5, C1, C2 → `feat:` `Invitations.accept`, the README lock
   list. This is the commit after which a second person can reach a business.
8. Remove: `test:` T6, I2's staff cases, I3 → `feat:` `Staff.remove`.
9. Web logic: `test:` W5 to W10 → `feat:`.
10. Staff screen: `test:` E4 → `feat:` the page, `proxy.ts`.
11. Set-up screen: `test:` E5, E6 → `feat:`.
12. Real stack: `test:` E7, E8, with the issuer's claims → `feat:` or guards.
13. `docs:` READMEs, `AGENTS.md`, the playbook's PI5 row done.
14. Findings of the final review, each `test:` with its failing reproduction, then `fix:`: V6, T9
    and C4 (removal also withdraws the invitations for the address county last saw), W11 and E4
    (the dialog wording), E9 with the Staff screen reading the list again after a removal; then one
    `docs:` for this plan, the READMEs and the playbook.

## 6. Decisions

### Decided here, Jason can overturn

Decided by Claude, the planner, on 2026-12-03, under Jason's delegation of decisions that would
block the work ("use context.dev to research and help decide to resolve blockers on your own", as
relayed by the session that launched the planner). **None of them is Jason's own answer.** ADR
0022 records them as proposed. The builder builds them and does not stop. The research behind 4
to 6 was gathered with context.dev on 2026-12-03 from Google's OpenID Connect reference and the
OWASP Email Validation and Verification cheat sheet.

1. **The owner stays `business.owner_user_id`; staff are a `staff_member` row; no role column.**
   Why: the previous release creates a business with no membership row, so a table holding the
   owner too would lock an owner out in a rollout or rollback; two roles need no column.
2. **One business per user.** Why: today's schema and `Tenants` assume it, and no item asks for
   more.
3. **No ownership transfer, no role change, no leaving.** Why: not in the item; with the owner
   outside the staff table, "the last owner cannot go" holds with no code.
4. **No email and no link: the owner tells the person to sign in with that Google address.** Why:
   county sends no email until increment 19, and the address match is needed anyway, so a link
   would add a secret to leak and remove no attack.
5. **Joining is explicit, from the set-up screen.** Why: joining at first sign-in would let any
   owner capture an address and stop that person setting up their own business.
6. **A token claims an invitation only with `email_verified` true, an address Google is
   authoritative for (`@gmail.com` or `hd`), and an exact match after trim and lower-case; ASCII
   only; dots and plus tags kept.** Why: Google's own rule for when its email can be trusted; a
   wrong provider rule is a takeover, no rule is a failed match the screen explains. Cost: a
   Google account made with another provider's address cannot join.
7. **7 days, single use, renewed by inviting again, 50 staff and invitations per business.** Why:
   long enough to get round to it, short enough to bound a reassigned address; 50 keeps the list
   unpaged.
8. **Rows are deleted, not marked:** an invitation on join and on cancel, a staff member on
   removal. An expired invitation stays listed until the owner cancels or renews it. Why: a row
   means access, and once cancelled county keeps no address of someone who never joined.
   Increment 6 records the history.
9. **403 for staff on an owner-only operation; 404 stays for non-members and other tenants.** Why:
   the operation's existence is no secret to a member, the dashboard can tell "may not" from
   "gone", and a 403 decided before any row is read tells nothing about any tenant.
10. **The table of ADR 0022.** Staff read products, prices and tier names; only the owner writes
    them. **Editing, blocking and unblocking a reseller are owner only**, because PD5 names only
    adding resellers and sharing links. This is the least certain line: widening it later is one
    annotation, one table row and one test, and takes nothing away from anyone.
11. **One annotation per operation and one filter**, with the services still resolving the tenant
    themselves. Why: one place to read, a build that fails on an undeclared operation, and no
    service signature changes.
12. **An actor is a user id, on `order_event` and `discrepancy_report` only; the role is computed,
    not stored; nothing is backfilled.** Why: those are the rows that name an actor today; a role
    cannot change in this increment, so it is exactly "not the owner"; existing rows are already
    right.
13. **No idempotency key** on invite, cancel, join or remove. Why: each is safe to repeat as built.
14. **An invitation shows the inviting business's name only.** Why: the least that lets the person
    choose.
15. **Two pull requests**, split at "who may call" and "who can join".
16. **Words**: "Staff", "Invite", "Remove", "Cancel invitation", "Expired", "Join", "Signed in as",
    "Only the owner can do this", "Only the owner can open this page", "You already belong to a
    business".

Follow-ups this plan proposes for the board, not started and not prioritised by Jason: a staff
member leaving on their own; ownership transfer; staff editing or blocking resellers; names on
delivery reports and quotes.

### Open for Jason

Nothing here blocks the build.

1. Merging ADR 0022 in `county-architecture`. It is his acceptance, and PR A's merge waits for it
   (ADR 0020).
2. `county-architecture`: the functional spec's section 12 row "Several users per business with
   roles" and the roadmap's increment 5 need to say this is built. Not part of these PRs; say who
   updates them.
3. Before the first real wholesaler: staff addresses are personal data the wholesaler controls.
   The data processing clause that ADR 0021 PD8 asks for should cover them. A document, not code.

## 7. Playbook row

For the status board when PR A opens (the builder updates it as each PR lands):

| ID | Item | Priority | Status | Blocked by |
|---|---|---|---|---|
| PI5 | Staff accounts and roles (parity increment 5): invite staff by Google address, roles enforced by the API, actor on every event | P1; priority proposed, not set by Jason (the item is accepted as parity increment 5 by ADR 0020) | planned (`docs/superpowers/plans/2026-12-03-staff-accounts-and-roles.md`; two pull requests. A, branch `pi5-staff-roles`: `V12__staff_members.sql`, `Role`, `Access`, `@Requires` on every operation checked by `AccessFilter`, `Tenants.member`, `Accounts` and `AccountResource` split from `Owners` and `OwnerResource`, `role` on `GET /me`, 403 for staff on the 13 owner-only operations, and a dashboard that hides them; the OpenAPI contract changes. B, branch `pi5-staff-invitations` stacked on A: `V13__report_actors.sql`, `V14__staff_invitations.sql`, the acting user on order events and delivery reports, `actorRole`, `GET /staff`, `POST /staff/invitations`, `DELETE /staff/invitations/{id}`, `DELETE /staff/{id}`, `GET /invitations`, `POST /invitations/{id}/accept`, the Staff screen and invitations on set-up; the OpenAPI contract changes. The plan's section 6 lists 16 decisions made by Claude under Jason's delegation, which he can overturn) | ADR 0022 proposed: Jason's merge of it comes before PR A's |
