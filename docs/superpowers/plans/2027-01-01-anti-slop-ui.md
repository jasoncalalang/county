# Plan: the anti-slop audit applied to the web UI

Date: 2027-01-01. Work item `UI6` (not in the playbook yet; section 3, Docs). Source: Jason, "research on the
anti slop skill in github, and apply it in the ui"; the audit `anti-slop/audit-001-2027-01-01.md` (project
files, 11 findings); the prototype `anti-slop/prototype.patch`, whose look Jason's session settled. Skill:
`.claude/skills/antislop*`, release 3.2.28. Governing: ADR 0001 (Next.js web), ADR 0010 (client-rendered
dashboard), UI design sections 3, 4, 5, 9, 10. No ADR is contradicted or needed. One pull request, web and docs.
Written without running the suites. Checked: the prototype applies to `b1b1c356`; the stylesheet of the order
page is 5,218 bytes; `#857c72` is 4.10:1 on `surface` and 3.67:1 on `surface-page` (`border` is 1.53 and 1.37).

## 1. Scope and non-goals

In scope, every finding of the audit ("Jason asked for the skill to be applied, so every finding is fixed"):

1. "Two rows: name and Sign out, then the links. Daily work first; Settings, Staff, Audit log and Reports
   smaller at the end. The current link is scrolled into view."
2. "New token `border-control` #857c72, 3:1 or more on both grounds."
3. "Hover and pressed styles" for secondary, text and danger buttons, chips, arrows and navigation links.
4. "Base cursor rules": no progress cursor on a disabled button; a pointer on selects, checkboxes, file inputs.
5. Dashboard titles: "Orders, <business>" and so on. Built as "Orders, county": decision 2 of section 6.
6. "Visually hidden 'Loading'" in the first-load placeholder.
7. "'Skip to content' link, seen when focused."
8. "Sentence case, 14 px labels" for form labels, table headers, facts; badges sentence case at 13 px.
9. "Green for the main action, links, the current page and 'on'. Other actions are ink, underlined. Pressed chip
   is ink. Checkboxes green."
10. "One motif from the logo: a strip of amber tape on the card that is an order or its delivery, nowhere else."
11. The hint under Pay: 8 px.

Non-goals: no API, migration, OpenAPI, dependency, route or page; no dark theme, motion, icon or screenshot
test; no upgrade of the skill to 4.1.10; no change to the titles of sign-in, set-up
or the reseller's pages; no title from page data ("Order #3"); the nav's name "Dashboard" and every link's
name stay; `county-architecture` is not touched (its copy of the UI design is edited later, not here). Sign-in
and set-up share `ui.module.css`, so they take the new look; their markup does not change.

## 2. Threat model

Assets: the owner's session and business name; the reseller's order link; staff's narrower navigation; the
order page's budget (8 KB of CSS, works without JavaScript). Actors: owner, staff, reseller holding a link,
anonymous caller, owner of another tenant. Entry points: none new. No endpoint, credential check, validation
bound, lock or log line changes, so there is no new isolation or field-rejection test.

| # | Abuse case | Control | Test |
|---|---|---|---|
| A1 | A business name with markup runs or is drawn as markup in the tab title | The title holds no name and nothing that was typed: it is a constant of its section's layout | T1 | Each link of the bar, pressed one after another, titles its page "<label>, county"; so do `/price-tiers` and `/import`, and a page under a section has its section's title, after a reload too; with a business named `Nena's <b>House</b>` no title has the name; the set-up screen, when the business is taken away, is "county" again (A1, A2) | e2e | the title is "county" |
| L1 | While `/me` is held back, `<main>` has the text "Loading", not under `aria-hidden` and at most 1 px in size; it is gone once the page shows | e2e | no such text |
| K1 | The first Tab on `/orders` lands on "Skip to content", which is then in view and was outside it before; Enter then Tab lands inside `<main>`, on no nav link (A5) | e2e | the first Tab lands on Orders |
| C1 | A form label, a column header, a fact's term and a badge on the dashboard, and a label, a header and a badge on the reseller's page, are not capitals and not tracked; labels and headers are 14 px | e2e | `uppercase` |
| C2 | The main button's ground is `accent`; a row's text action and Sign out are `ink` and underlined; a pressed chip's ground is `ink`; the current link is `ink` over an `accent` line; a checkbox's accent colour is `accent` | e2e | the text action is `accent` |
| C3 | On an order's page with Pay, the hint starts 8 px or more under the button | e2e | 0 px |
| P1 | JavaScript off: the facts card of an order, and the reseller's delivery banner and confirmation card, each have the strip (`::before`, 32 by 8 px, `tape`); a card of Orders, Products and Settings, a quote's card on both sides and the reseller's recent orders have none (A4) | e2e | no `::before` content |
| X | Existing, unchanged and green through every commit: the token copies are equal (`tokens.test.ts`); 8 KB of CSS and 50 KB a page (`handlers.test.ts`); the escaping tests; "the app bar keeps the business name whole beside every owner link, from 900 px up"; the staff navigation tests; the titles of sign-in and the reseller's pages; `getByText("Loading")` gone after load | | not new |

## 5. Commit sequence

Ten cycles. Each `test:` body has the failures; each green commit has a `refactor:` or says none is needed.

1. `docs: plan anti-slop ui` (this file, alone).
2. `test: the dashboard's links are two rows in two groups, the current one in view` (N1 to N4) →
   `feat:` the same (`roles.ts`, `dashboard-nav.tsx`, the bar's CSS) → `refactor:` what the move left in `shell.tsx`.
3. `test: the edges of controls are 3:1 on both grounds` (E1 to E3) → `fix:` (tokens, both copies, the edges).
4. `test: a control shows it can be used: hover, pressed and cursor` (S1, S2) → `fix:`.
5. `test: a dashboard page's title names its screen` (T1) → `feat:` (the layouts). The commit before it, `test: a
   dashboard page's title names the screen and the business`, is of the first design and was given up: decision 2.
6. `test: the first load says Loading to a screen reader` (L1) → `fix:`.
7. `test: a keyboard user can skip the links` (K1) → `fix:`.
8. `test: labels, headers, terms and badges are sentence case` (C1) → `fix:`.
9. `test: green is the main action, links, the current page and on` (C2) → `fix:`.
10. `test: the hint under Pay clears the button` (C3) → `fix:`.
11. `test: the parcel's tape marks an order and its delivery, nothing else` (P1) → `feat:`.
12. `docs: the UI design says what the anti-slop audit built` (the spec's sections, the playbook row).

Checks at the end: the two web checks of `CLAUDE.md`; the real-stack tier if the session has it. No API build.

## 6. Decisions on what was open

Decided by the coordinating session on 2027-01-01, under Jason's delegation of 2026-12-30; none is his own answer.

1. If in the wider font (DejaVu Sans, which CI used) the eleven links do not fit one row at 1280 px (N3): first
   8 px of padding beside each link instead of 10, then 13 px for the second group. If that fails too, N3 holds
   the single row for the default font, and in the wider one the second group wraps whole.
2. If Next puts "county" back after a navigation, each section gets a server `layout.tsx` with metadata. It does:
   its `<title>` for the next page lands after the effect has run, so the title that the shell set is lost at the
   first press of a link. The server does not know the business (ADR 0010), so the name after the comma is
   county's, as it is in the bar until the business is read.
3. The tape goes on an order or its delivery only: the delivery banner, the reseller's order card and the
   dashboard order's facts card. A quote's card does not get it, which departs from the prototype: a quote is not
   an order yet. A cancelled order's card keeps it, so that no branch is added for it.
4. What were cycles 6 and 7 are five, one finding each: the rule is one behaviour per cycle.
5. Section 8 of the UI design is updated for "Loading" too.
