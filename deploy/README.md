# Deploying county

The chart, the images and the pipeline for the v1 demo on the xeon cluster. Design:
[`docs/superpowers/specs/2026-10-31-county-v1-kubernetes-deployment.md`](../docs/superpowers/specs/2026-10-31-county-v1-kubernetes-deployment.md);
decisions: ADR 0006 to 0011 in `county-architecture`; plan:
[`docs/superpowers/plans/2026-11-28-deployment.md`](../docs/superpowers/plans/2026-11-28-deployment.md).

**Nothing here has been deployed.** The chart was rendered and linted, never installed. The `Jenkinsfile` has
never run. See [What is unverified](#what-is-unverified) before the first install. `AGENTS.md`: nobody deploys
without Jason's explicit go-ahead.

| Path | What |
|---|---|
| `county/` | Helm chart: api, web, postgres, Ingress, NetworkPolicies |
| `values/demo.yaml` | the demo environment: `publicUrl` only (placeholder host `county.example.ph`) |
| `tests/` | chart tests, pipeline checks and the image smoke test |
| `../api/Dockerfile`, `../web/Dockerfile`, `../.dockerignore` | images, built from the repository root |
| `../Jenkinsfile` | build, test, push images, deploy `main` |
| `../.github/workflows/deploy.yml` | runs the tests above and builds both images on pull requests |

## Checks

```bash
# chart and pipeline tests: needs helm 3 on PATH and PyYAML
python3 -m unittest discover deploy/tests

# builds both images and runs them hardened (needs a Docker daemon, pushes nothing)
deploy/tests/smoke.sh            # or: deploy/tests/smoke.sh web
```

A restricted build network can pass extra flags through `DOCKER_BUILD_OPTS`, for example `--network host`.

## The chart

`image.tag` and `publicUrl` have no default. A render fails unless `image.tag` is a 40-character lowercase hex
commit SHA and `publicUrl` starts with `https://`.

| Value | Default | Note |
|---|---|---|
| `image.registry` | `ghcr.io/jasoncalalang` | images are `<registry>/county-api:<sha>` and `county-web:<sha>` |
| `image.tag` | unset, required | the pipeline passes `$GIT_COMMIT` |
| `publicUrl` | unset, required | order links and `AUTH_URL`; the Ingress host comes from it |
| `ingress.enabled`, `ingress.className` | `true`, `nginx` | A3 |
| `api.replicas`, `api.resources` | 1, spec section 4 | |
| `web.replicas`, `web.resources` | 1, spec section 4 | |
| `postgres.image` | `postgres:17` pinned by digest | |
| `postgres.storageClass`, `postgres.size` | `longhorn`, `10Gi` | A2 |
| `secrets.google`, `secrets.postgres`, `secrets.web` | `county-google`, `county-postgres`, `county-web` | names of Secrets that already exist |
| `secrets.payments` | empty | the name of the Secret with the sealing key of online payments and of texts; empty: both are off (below) |
| `secrets.mail` | empty | the name of the Secret with the mail server for email to members; empty: nobody can turn email on (below) |
| `networkPolicy.enabled`, `networkPolicy.ingressNamespace` | `true`, `ingress-nginx` | |

Environment variable names follow what the code reads today, not the `QUARKUS_*` and `API_INTERNAL_URL`
names in the spec's tables: api `COUNTY_JDBC_URL`, `COUNTY_DB_USER`, `COUNTY_DB_PASSWORD`, `GOOGLE_CLIENT_ID`,
`COUNTY_PUBLIC_URL`, with `secrets.payments` `COUNTY_SECRETS_KEY` and `COUNTY_SECRETS_KEY_PREVIOUS`, and with `secrets.mail` `COUNTY_MAIL_HOST`, `COUNTY_MAIL_PORT`, `COUNTY_MAIL_USERNAME`,
`COUNTY_MAIL_PASSWORD` and `COUNTY_MAIL_FROM`; web `COUNTY_API_URL`, `AUTH_URL`, `AUTH_TRUST_HOST`, `AUTH_SECRET`, `AUTH_GOOGLE_ID`,
`AUTH_GOOGLE_SECRET`, `PORT`, `HOSTNAME`. The root path, the `/q` path and Flyway are already in
`application.properties`.

## First install

Confirm the cluster assumptions A1 to A6 of the spec first. Then, with the three Secrets created outside the
chart (ADR 0011) and an image tag whose images the pipeline has pushed:

```bash
kubectl create namespace county-demo
kubectl -n county-demo create secret generic county-google \
  --from-literal=GOOGLE_CLIENT_ID=... --from-literal=GOOGLE_CLIENT_SECRET=...
kubectl -n county-demo create secret generic county-postgres \
  --from-literal=POSTGRES_PASSWORD="$(openssl rand -base64 32)"
kubectl -n county-demo create secret generic county-web \
  --from-literal=AUTH_SECRET="$(openssl rand -base64 32)"
helm upgrade --install county deploy/county -n county-demo \
  -f deploy/values/demo.yaml --set-string image.tag=<40-character sha> --atomic --wait --timeout 5m
```

Set the real hostname in `deploy/values/demo.yaml` first. Then, outside the cluster: the Cloudflare tunnel
route and DNS record for that hostname, and the redirect URI `https://<host>/auth/callback/google` on the
Google OAuth client.

A missing Secret leaves a pod in `CreateContainerConfigError`; with `--atomic` the release rolls back and the
event names the Secret. On the first install api can restart while Postgres initialises; the 5 minute
timeout covers it.

## Operations

| Task | Action |
|---|---|
| Release | Merge to `main`. The pipeline builds, tests, pushes the images and deploys. |
| Roll back | `helm rollback county -n county-demo` (`helm history county -n county-demo` lists releases). The previous image starts on the current schema: Flyway ignores the applied migrations newer than its own (`quarkus.flyway.ignore-future-migrations=true`), runs none, and warns at every such start: `Schema "public" has a version (N) that is newer than the latest available migration (M) !`. Nothing is undone: the newer tables, columns and their data stay, and the previous code does not use them (ADR 0009 rules 1 and 2). The previous image validates the current schema when it starts, so a migration that removes, renames or changes the type family of a column it maps blocks the rollback (ADR 0009 rule 2). A start is not proof that the previous release works: a constraint, or a NOT NULL column without a default, added by the newer release is not checked at start, and it can fail the previous release's writes. ADR 0009 rule 2 forbids such a migration. Nothing at start or in CI enforces it; read what the plan of the release being left says about a rollback. A rollback also brings back the previous release's behaviour: read the deploy note of the release being left in `api/README.md` first. Leaving the units release (V18): the previous one shows `kg` or `pc` for a unit the business made and has no Units screen; triggers complete what it writes, so nothing needs repair after the roll forward. Leaving the selling units release (V19): the previous one sells only base units and shows a line of a bigger unit under the wrong label; run the three queries of `api/README.md`'s Selling units note first and act on what they find. Leaving the variants release (V20): the previous one is the selling units release and no older one; run the statement under "Rolling back from the variants release" below first. Leaving the stock release (V21): count every tracked variant after the roll forward, and change no unit meanwhile; see "Rolling back from the stock release" below. Leaving the recipes release (V23): change no unit of a product in a recipe, and look at each unit without a price before rolling forward; see "Rolling back from the recipes release" below. ADR 0009 promises one release back; an older image starts under the same checks, but no rule keeps the schema usable by it. An image built before this setting (up to county #42) never starts on a schema newer than its own; do not set `QUARKUS_FLYWAY_IGNORE_FUTURE_MIGRATIONS` to force one, because the release before county #42 is not safe on the staff tables. A migration in the database that the image lacks below its own newest version, and a changed checksum, still stop the start. So after a rollback, revert the bad release's code on `main` but keep its applied migration files there unchanged. An edited one stops the start of the next release built from `main`, because its checksum no longer matches. A deleted one stops the first later release that adds a migration. |
| Read logs | `kubectl -n county-demo logs deploy/county-api -f` |
| Rotate a secret | Recreate it, then restart what reads it (below). |

Rotate a secret:

```bash
kubectl -n county-demo create secret generic county-web \
  --from-literal=AUTH_SECRET="$(openssl rand -base64 32)" --dry-run=client -o yaml | kubectl apply -f -
kubectl -n county-demo rollout restart deployment/county-api deployment/county-web
```

Rotating `county-postgres` also needs the database role's password changed to match
(`ALTER ROLE county PASSWORD ...` through `kubectl exec` into `county-postgres-0`), and then a restart of
postgres as well. Rotate in that order: change the role, update the Secret, restart.

### Rolling back from the variants release

The variants release (V20) is the contract step of the units and the selling units releases (V18, V19). **Before
it rolls out, the selling units release (V19) must be the one running**, with no pod of an older release left and
no rollback to one intended: on V20's schema an older release cannot create a product or place an order. On an
empty database, as for the first install, there is no older pod and one deploy carries everything.

One release back works: the selling units release starts on this schema and its writes are whole. It does not know
a retired variant, so it would sell one. Before that rollback, run this once and keep the ids it returns:

<!-- variants-rollback:begin -->
```sql
-- Retires the selling units of retired variants, which the previous release would sell.
UPDATE selling_unit s SET active = FALSE FROM product_variant v
  WHERE v.tenant_id = s.tenant_id AND v.id = s.variant_id AND s.active AND NOT v.active
  RETURNING s.id;
```
<!-- variants-rollback:end -->

After rolling forward again, restore exactly those: put the ids kept in place of the `<...>`, separated by commas.
As written the statement does not run. If the first one returned no id, there is nothing to restore. If its output is
lost, do not guess, because a selling unit an owner retired looks the same: leave them retired, and an owner who
restores such a variant restores its selling units too.

<!-- variants-rollforward:begin -->
```sql
-- Restores them. Their variants are still retired, so none of them is sold.
UPDATE selling_unit SET active = TRUE WHERE id IN (<ids kept from the rollback>);
```
<!-- variants-rollforward:end -->

It fails, and changes nothing, if a variant was given the same unit again in between: retire that one first, or
leave its id out.

### Rolling back from the stock release

The stock release (V21) only adds. The previous one, the variants release, starts on its schema and works: it ignores
the stock tables, and a variant it adds gets its stock level from a trigger. Two things it does not do matter later:

- **It lowers no stock when an order is delivered.** What open orders hold is read from the orders and is right
  again by itself after the roll forward. What is on hand is not: count every tracked variant then, on Stock.
- **It does not refuse to change the unit of a product whose stock was counted.** While it runs, change no unit of a
  product that was ever tracked. Its figures would stay as they are under the new unit's name, 12 pack read as 12 kg. If
  one was changed anyway, change it back before rolling forward: the stock release then refuses both ways.

It also refuses no order and no quote for stock, so while it runs a tracked product can be promised past what there is.
Those orders stay; Stock then shows the product as short.

The stock release goes out in two parts on the one schema: the first counts and shows stock, the second refuses an
order or a quote for more than is available.

- **Rolling back from the second part to the first** leaves nothing to repair: deliveries still lower stock, and a
  counted product still keeps its unit. Until the second part is out again, though, nothing is refused for stock, so a
  tracked product can be promised past what there is, as above.
- **The web goes out with the API of the second part or before it, never after.** One `image.tag` deploys both, so
  a normal deploy does this. An older order page shows an acceptance refused for stock as "This quote can no longer
  be accepted" while the quote is still open and can be accepted once there is enough.

Keep `V21__stock_on_hand.sql` unchanged on `main` after a rollback.

### Rolling back from the lots release

Lots and expiry (PI12) goes out in two releases. **The first (V22, lots on the shelf) must be the one running before the
second rolls out, and the two never go out in one deploy.** The second writes a kind of stock movement that the release
before the first cannot read: rolled back past both, that release fails every page of a history that holds one. The
first leaves out what it does not know.

The lots release only adds. The previous one, the stock release, starts on its schema and works: it ignores lots. What it
delivers, receives, removes or counts names no lot, so the lots stay as they were and the difference falls on what is
"without a lot", which can go below 0. The totals stay right. After rolling forward again:

- **Count each lot of every product that is tracked by lot, and then count the variant**, on the page of each of its
  variants under Stock, in that order. The count of a lot changes the lot and the total alike, so it can leave a right
  total wrong and what is "without a lot" as it was: only the count of the variant, "Count" at the top of the page, sets
  the total and what is without a lot. A variant that shows "short without a lot: count each lot, then all of it" had
  goods leave that no lot was lowered for; when it lists no lot with stock, only the count of the variant is left to do.
- **Do not stop and start lot tracking to mend it.** Lots stop only once they are all empty, and from the expiry release on
  stopping puts the goods of every lot in none, so all of them would have to be sorted again.
- The previous release lets an owner stop tracking the stock of a product whose lots are on. Turn its stock tracking on
  again on Products before counting its lots.

**A dashboard opened before this release needs a reload** once lots are turned on for a product. It writes nothing wrong,
but it reads badly: it answers "Received" with "On hand is now N. It changed since you opened this" each time, and "Stop
tracking" with "Could not save, try again".

Keep `V22__lots_and_expiry.sql` unchanged on `main` after a rollback.

### Rolling back from the expiry release

The second release of lots has no migration. The lots release starts on its data and works, and every total stays right.
Until you roll forward again:

- **Expired goods count as available**, so an order can be taken that only they could fill. A delivery still never takes
  them. Write expired lots off before rolling back, or soon after.
- The history leaves out the lines of goods sorted into a lot or taken out of one ("Sorted into a lot", "Taken out of the lot", "Moved
  between lots and no lot").
- Lots stop only once they are all empty.

Nothing has to be counted or mended after rolling forward. **A dashboard opened on the expiry release needs a reload**: until then its
Expiring tab says that the list is not available yet, and a sort or a correction cannot be saved.

**A dashboard opened on the lots release needs a reload once the expiry release is out**, before an owner turns lots off: until then
"Stop lot tracking" still says "Its lots have to be empty first", but it now empties every lot, and does not say how many expired
goods become available again.

### Rolling back from the recipes release

`V23__recipes.sql` adds two tables and lets a retired selling unit have a price of 0, so the expiry release starts on its schema
and every order, stock and total stays right. No statement is needed before the rollback. Until you roll forward again:

- **Recipes and the ingredients of a day are not shown.** They stay as they are.
- A product that is not for sale reads as retired at ₱0.00, not as "No price". It cannot be put on sale without a price, so it
  is on no reseller's price list.
- **Do not change the unit of a product that is in a recipe, or has one.** That release does not refuse it, and the quantities of the
  recipe would then be read in the wrong unit. If one was changed, change it back before rolling forward.
- **Set no tier price on a unit at ₱0.00.** The recipes release does not list it, and it applies the moment the unit gets a price. If
  one was set, clear it before rolling forward.
- **Put no price on a unit at ₱0.00 without putting it on sale.** The price is stored, and from then on the unit counts as one that was sold
  once and retired. If that happened, leave it retired, or restore it to sell it.
- A changed request with a reseller's link that names such a unit's id is answered with the product's name ("Flour is no longer available") where the
  recipes release says that nothing was found. The page never sends one.

Nothing has to be counted or mended after rolling forward. **A dashboard opened on the recipes release needs a reload**: until then a
recipe, and adding a product that is not for sale, say that they are not available yet. A dashboard opened on the expiry release shows an
ingredient at ₱0.00 once the recipes release is out, and its price field is refused with "Put it on sale to give it a price" until it is reloaded.
Keep `V23__recipes.sql` unchanged on `main` after a rollback.

### Rolling back from the production runs release

`V24__production_runs.sql` adds two tables and a column that may be empty, so the recipes release starts on its schema and every
total stays right. No statement is needed before the rollback. Until you roll forward again:

- **What was made cannot be recorded or read.** What was recorded stays as it is.
- The history of a variant leaves out the lines "Made" and "Used to make", so its figures seem to jump. What is on hand is right.
- **The production run counts nothing as made**: it says what the whole day needs, also what was cooked already.
- What is made meanwhile is recorded as "Received", and what goes into it as "Used by the business" or by a count. Do not record it once more after
  rolling forward.

Nothing has to be counted or mended after rolling forward. **A dashboard opened on the production runs release** shows no "Made" and
no list while the recipes release runs, and both after a reload. A dashboard opened on the recipes release still says "Ingredients for
everything above" once the production runs release is out, of what is only left to make, and calls the two new lines "Changed", until it is
reloaded.
Keep `V24__production_runs.sql` unchanged on `main` after a rollback.

### Rolling back from the purchase orders release

`V25__purchasing.sql` adds three tables and columns with a default or that may be empty, so the production runs release starts on its
schema and every order, stock and total stays right. No statement is needed before the rollback. Until you roll forward again:

- **Suppliers and purchase orders cannot be written or read.** What was written stays as it is. What was printed or copied for a supplier still holds.
- **Do not change the unit of a product that is on a purchase order.** That release does not refuse it, and what a unit of the order contains would then be
  read in the wrong unit. If one was changed, change it back before rolling forward.
- A business set up meanwhile starts its purchase orders at number 1, as any other.
- The audit log leaves out what was done to suppliers and purchase orders. It is there again after rolling forward.

A purchase order moves no stock in the purchase orders release: goods are received by hand on Stock, as before, and the purchase order is then closed.
Nothing has to be counted or mended after rolling forward. **A dashboard opened on the purchase orders release** says that purchase orders and suppliers are not
available yet while the production runs release runs. One opened on the production runs release has no such tab until it is reloaded.
Keep `V25__purchasing.sql` unchanged on `main` after a rollback.

### Rolling back from the receiving release

`V26__purchase_receipts.sql` adds two tables, a column that may be empty and a trigger on `purchase_order`, so the purchase orders release
starts on its schema and every order, stock and total stays right. No statement is needed before the rollback. Until you roll forward again:

- **What came of a purchase order cannot be recorded or read.** What was recorded stays as it is, and what it added to the stock too.
- **Close, do not cancel, a purchase order of which goods came.** That release offers Cancel, and the database refuses it: the answer is a 500
  and nothing changes. Close works.
- **Goods received by hand on Stock do not lower what is still to come.** After rolling forward, close such a purchase order when all of it is in. Do not receive
  those goods again.
- The history of a variant says "Received" of what came of a supplier, without the supplier. What is on hand is right.

What was received by hand meanwhile is the only thing to look at after rolling forward, as above; nothing has to be counted. The same holds for goods
that came by hand before the receiving release was first out. **A dashboard opened on the receiving release** says that receiving is not available
yet while the purchase orders release runs, and its purchase orders show no received figure, no receipt and nobody who closed them. One opened on the purchase orders
release has no Receiving tab, and says "Received" of what came, until it is reloaded.
After a rollback further back, to the production runs release, the section before this one holds as well.
Keep `V26__purchase_receipts.sql` unchanged on `main` after a rollback.

### The branches release goes out as two releases

Branches (PI15) comes in three pull requests. **The first (V27, every row has a branch) must be the one running before the second
rolls out, with no pod of an older release left, and the two never go out in one deploy.** V27 keeps what the receiving release needs: triggers
that give a row a branch, and a key that allows a variant one stock level. V28, the second's, takes both away, and an older release then
cannot add a product or a reseller or take an order. On an empty database, as for the first install, there is no older pod and one deploy
carries everything.

- Before V27, `SELECT id FROM business WHERE NOT delivery_days <@ ARRAY[1,2,3,4,5,6,7];` must return no row. The API refuses
  such a day; a row changed by hand could have one. V27's check on a branch's days then refuses it, the migration fails
  having changed nothing, and the new API does not start until the row is put right.
- **Once V28 has run, never roll back past the first release.** The first one itself is built to start on V28.
- V27 takes the tables it changes for itself while it fills them, so requests wait for it. That is short on a small
  database; roll it out when nobody orders if the history of stock is long.
  A request that has read the business and then needs its resellers can meet V27 the other way round, and PostgreSQL ends one of the two
  with "deadlock detected": a V27 that fails so has changed nothing (it is one transaction) and runs again when the pod restarts, and a request that does is an error once.
  The same holds for V28, and for a confirm, a cancellation or a delivery that is running when either file starts: it holds its order and then reads its
  reseller, and the file holds the reseller while it waits for the order. That one was seen in a test (playbook item SF5). Roll both out when nobody is working on orders.

The owner and staff see nothing new in the first release. In the second the owner has "Add a branch" on Settings, and nobody sees more until it is used.

- Before the second is deployed, look that the first is the one that serves and that no older pod is left:
  `kubectl -n county-demo get pods -o jsonpath='{range .items[*]}{.metadata.name}{"\t"}{.spec.containers[*].image}{"\n"}{end}'`.
- V28 takes the same tables for itself as V27, and the audit log, but fills nothing, so it is short.
- A dashboard left open from before the first release sends no branch with a write of stock, which the second refuses (422): reload it. One of the first release needs no reload until there are two branches.

The third (V29, transfers) only adds, so it may go out with the second or after it. Nobody sees more until there are two branches; then Stock has a tab "Transfers", and Orders and Reports a select of branches.

### Rolling back from the branches release

**From the first release to the receiving release.** `V27__branches.sql` adds a table, columns that a trigger fills and keys beside the old ones, so the receiving
release starts on its schema and every order, delivery date, stock and total stays right. No statement is needed before the rollback, and
nothing has to be counted or mended after rolling forward:

- What that release writes is at the business's one branch, and a business set up meanwhile gets one.
- A cut-off or delivery days saved on it reach the branch.

**No open dashboard needs a reload**, either way. The two releases mark the place in the Stock list differently and refuse each other's mark,
but a dashboard keeps none: every poll and every "Load more" reads the list from its first row. While pods of both releases answer, one load
of more than a page can be refused; the rows stay on the screen, and the next poll, within 30 seconds, or the next press reads them.
Keep `V27__branches.sql` unchanged on `main` after a rollback.

**From the second release to the first, and no further.** The first names the branch of every row it writes, so it starts on V28 and every order, date, stock and total stays right, with one branch or with several.
No statement is needed, before the rollback or after rolling forward. With one branch nothing looks different but that "Add a branch" is gone. With two or more, tell the owner and staff:

- Stock lists each product once for each branch and does not say which is which; a form opened on a row acts on that row. The page of one variant has the figures of the first branch and the history of them all. The day and a recipe show no stock.
- A closed branch is not marked and not refused: its rows stand in Stock at 0 like any other. Adjust, count or receive nothing on a row at 0 unless the goods are at an open branch, and answer 0 for it where a tracking start asks a count.
  The rows of one variant are in the order the branches were added. If stock did go on a closed branch's row, count it, or its lot, back to 0 **before rolling forward**: the second release leaves the row out of the list and refuses to change it ("This branch is closed").
- Settings and the delivery calendar are of the first branch. No branch can be added, changed or closed, and no reseller moved.
- A new reseller, an import, a run and a purchase order go to the first branch. After rolling forward move such a reseller; what a run added is put right by a count at each branch.
- What was received by a form is safe, but the same save sent again for another branch is taken for the first one and not refused.

**From the third release to the second.** `V29__stock_transfers.sql` adds a table and a column, so the second release starts on its schema and what is on hand at each branch stays right. No statement is needed, before the rollback or after rolling forward.
Nothing can be moved meanwhile: write goods off at one branch and receive them at the other. The history leaves out what a transfer moved, so its figures seem to jump there; after rolling forward it is whole again.
Orders and the files are of every branch at once. An open dashboard of the third release says "Transfers are not available yet", and its orders and files are then of every branch whatever its select says: reload it. Keep `V29__stock_transfers.sql` unchanged on `main`.

If a dashboard of the second release is still open with the first one's API, its branch screens find nothing and it shows one branch: reload it.
Keep `V28__branch_keys.sql` unchanged on `main` after a rollback.

### Online payments

An owner can connect the business's PayMongo account once the API has a sealing key. Without one it starts as before and says that online payments are not available. The same key seals the keys of Semaphore accounts (Texts to resellers, below).
**Set it with this release or a later one, not with one that has PI17 PR A alone:** that one registers an endpoint at PayMongo that it does not answer, and PayMongo switches off one after 3 events that failed for good. The screens to connect and to pay are in the web app from PI17 PR C on: release it with this API or after it, never before. In front of an older API no order has a button to pay,
and Settings says that online payments are not available yet.

Make the Secret, set `secrets.payments: county-payments` in the values of the deployment, and release:

```bash
kubectl -n county-demo create secret generic county-payments \
  --from-literal=COUNTY_SECRETS_KEY="$(openssl rand -base64 32)"
```

- **Keep a copy of the key outside the cluster.** A backup of the database opens only with it. If it is lost, each business reads "unreadable" and its owner connects again. What resellers pay into sessions started before that cannot be verified as an event any more, so after connecting again press "Check now" on each order that shows an online payment that is not confirmed. A business that texts its resellers reads as not connected to Semaphore, and its owner connects that again too.
- A key that is not 32 bytes in base64 stops the start, and the log names the variable. The pod before goes on serving.
- PayMongo calls `<publicUrl>/api/webhooks/paymongo/...`, which the ingress routes as the rest of `/api`. In Cloudflare, give `/api/webhooks/` a rate limit, and no browser challenge: PayMongo cannot answer one.
- The API calls `api.paymongo.com` on 443. The chart has no egress policy, and a `NetworkPolicy` cannot name a host, so none is added.

**Change the key between 21:00 and 07:00 in Manila, and have the first restart below done before 07:00**, if any business texts its resellers. While the pods change over, the one before still looks for texts every 30 seconds and cannot open the Semaphore key that the new one sealed again. It closes each text that is due for good, and the owner reads "not connected" although the
account is connected. Between those hours no text is taken, so none is lost. In the day, a reseller whose order is confirmed during the restart may never be texted.
**A release that loses `secrets.payments` by mistake, or names a Secret with another key, does the same to every business:** from 07:00 to 21:00 each text that falls due is closed for good as "not connected", until a pod has the right key again, and none of those is sent after that. So look before each release that the values still name the Secret.

Change the key in this order. The old key has to stay until nothing needs it:

```bash
OLD="$(kubectl -n county-demo get secret county-payments -o jsonpath='{.data.COUNTY_SECRETS_KEY}' | base64 -d)"
test -n "$OLD" && kubectl -n county-demo create secret generic county-payments \
  --from-literal=COUNTY_SECRETS_KEY="$(openssl rand -base64 32)" \
  --from-literal=COUNTY_SECRETS_KEY_PREVIOUS="$OLD" --dry-run=client -o yaml | kubectl apply -f -
```

Go on only when that printed "secret/county-payments configured". If the old key could not be read, nothing is changed and that line is missing. Run it once: a second run makes another key, and the first
old one is then in neither variable. Then restart, wait, and read the newest pod's log:

```bash
kubectl -n county-demo rollout restart deployment/county-api &&
  kubectl -n county-demo rollout status deployment/county-api &&
  kubectl -n county-demo logs "$(kubectl -n county-demo get pods -l app.kubernetes.io/component=api \
    --sort-by=.metadata.creationTimestamp -o name | tail -n 1)" | grep "Sealing key:"
```

`rollout restart` does not wait, and the pod before serves until the new one is ready. Its log has a line of its own start, which usually says 0 and says nothing about the new key.

1. Each start seals again under the new key what the old one sealed, and logs "Sealing key: N stored secrets were sealed again under the current key, M did not open".
2. While the pods change over, the old one cannot open what the new one sealed, and can still seal under the old key. So once the first restart is done, restart once more with both keys: the second block again, not the first.
3. Only when the new pod of such a further restart says that 0 were sealed again, make the Secret again without `COUNTY_SECRETS_KEY_PREVIOUS`, with the same `COUNTY_SECRETS_KEY`. What "did not open" was sealed under a key that is in neither variable.
   Not with the first block, which makes a third key, but with this one:

   ```bash
   KEY="$(kubectl -n county-demo get secret county-payments -o jsonpath='{.data.COUNTY_SECRETS_KEY}' | base64 -d)"
   test -n "$KEY" && kubectl -n county-demo create secret generic county-payments \
     --from-literal=COUNTY_SECRETS_KEY="$KEY" --dry-run=client -o yaml | kubectl apply -f -
   ```

   Go on only when that printed "secret/county-payments configured"; without that line nothing is changed. It makes no key, so it can be run again. Then restart with the second block.

**Endpoints left at PayMongo.** Each connecting registers one, and county deletes none: a replaced key, or an answer that was lost, leaves one that county does not use. The one in use, at
`<publicUrl>/api/webhooks/paymongo/...`, is the one registered by the last connecting that succeeded; sending the key already in use succeeds and registers none, unless the connection read "unreadable": then it registers one, which is in use. **After a connecting that failed, the one registered last may be one that is not in use, and
an older one is.** So before deleting any, connect again with the new key until it succeeds: the one registered last is then the one in use, and the older ones may be deleted in PayMongo's dashboard. Or, to stay with the old key, when it is not clear
which is which, or when the one in use was deleted: delete them all, disconnect, and connect again. A payment into a session that was started before then is recorded by "Check now" on the order, not by an event, as long as the key is of the same account and mode.

**What the log says.** `OnlineLog` writes "Online payments: session N, ..." or "connection N, ..." for what a person has to look at, with county's own ids and no more. A session whose line comes again each time it is asked for is a fault in how county reads PayMongo's answers, and is mended in the code:
connecting again releases no session that money can come into. "connection N, an event was UNREADABLE" means that the owner connects again; PayMongo goes on sending the event for a while, and "Check now" finds the payment after that.

**Rolling back to the release before.** `V32__online_payment_connections.sql` adds one table, which that release ignores. No statement is needed, before the rollback or after rolling forward: accounts stay connected, and can be seen and
changed again once this release is back. A change of the key waits until then. V32 takes `business` against whoever writes it until it is done, which is short, but it first waits for every open transaction that wrote the row, and placements and saves queue behind it.
`V33__online_payment_sessions.sql` adds one table as well. Two releases back, an online payment reads as "other", recorded by the owner. **Do not disconnect an account before a rollback:** that erases the key that reads what was paid meanwhile. Sessions can still be paid while the release before serves;
it answers PayMongo's events with 404, and after 3 that failed for good PayMongo switches the endpoint off. After rolling forward, switch the endpoint on again in PayMongo's dashboard if it is off, and press "Check now" on each order that shows an online payment that is not confirmed.
Keep `V32__online_payment_connections.sql` and `V33__online_payment_sessions.sql` unchanged on `main` after a rollback.

### Email to members

A member can have what resellers and payers do mailed to their own Google account once the API has a mail server. Without one everything else works, and the API answers that email is not set up. Any SMTP provider will do: county names none.

Set up first, outside county: an account with a provider, and on the domain of the sender's address the SPF or DKIM record that the provider asks for. Without one of them Gmail may refuse the emails or put them in spam.
Then make the Secret, set `secrets.mail: county-mail` in the values of the deployment, and release:

```bash
read -rs MAIL_PASSWORD && kubectl -n county-demo create secret generic county-mail \
  --from-literal=host=smtp.example.com --from-literal=port=587 --from-literal=username=county \
  --from-literal=password="$MAIL_PASSWORD" --from-literal=from=county@example.com
```

- All five keys are needed: without one of them the new pod does not start ("couldn't find key") and the pod before goes on serving.
- The port is the one that begins without TLS and offers STARTTLS, usually 587, not 465. The certificate has to be valid for `host`. Otherwise nothing is sent, and the server is told neither the login nor an address.
- `from` is an address alone, with no name before it. It is what every email is from.
- To change the login, make the Secret again and restart the deployment. To turn email off for everybody, set `secrets.mail` back to empty: the switches are kept.
- The API reaches the server from the cluster, so a network that lets pods out only to some ports has to let them out to this one. The chart has no egress policy.
- **How many emails that can be.** A business makes at most 100 in a Manila day, and at most 50 of them are of one reseller, whose first 10 events of the day make email. If more than 50 members want it, the first event of a reseller goes to all of them. What is over that is never mailed and is in the dashboard as always; nothing in the log says so. The numbers are in the code (`NotificationRules`), not a setting. Each further pod can add the emails of one event: 106 with 3 pods and 3 members who want them.
  All businesses share the one account and its quota: when it is used up, nobody gets any until the provider counts again, and what is older than 24 hours by then is never sent. The 100 are for the Manila day in which something happened, and the provider counts by a day of its own. So one business can send 200 in one day of the provider: with a day that begins at 08:00 in Manila, the 100 of one Manila day, all after 08:00, and the 100 of the next, all before 08:00.
  It can send 300 after a day in which the server took nothing, as when the quota was used up, because what waited is tried for 24 hours and goes as well. Over many days it is 100 a day. So choose a plan by 200 times the businesses that use email, and by 300 times if it is to catch up after such a day too. One business can use up a plan of 100 emails a day.
  Three things are not closed. Where strangers can sign up, one who makes many businesses gets 100 a day for each: nothing bounds the deployment as a whole. Two resellers together can use up the day of their business. So can one event alone where all 51 members a business can have want email, because a second would pass 100.

**What the log says.** "Notifications by EMAIL: N were not sent in this round" from `DispatchLog`, with nothing about whom or why. They are tried again for 24 hours. A line every few minutes means that the server cannot be reached, has no STARTTLS or a certificate of another name, does not take the login, or takes longer than 10 seconds over an email: try the same five values with a mail client.
It can also mean that a value of the Secret ends in a line break, as one made with `--from-file` can: each has to be exactly the value, so make it with `--from-literal` as above. With such a `from` members can still turn email on, but no email gets as far as the server.
"Notifications by EMAIL: a round broke off" is a fault of county's or of the database, or the pod was stopped in the middle of a round, as at a deploy: what was in hand is taken up again after 10 minutes.
Two more lines are not county's own. "STARTTLS required but not supported by server" is from the library that talks to the server, and says what it says: this port offers no STARTTLS. An "Undeploy failed" with "No CDI container is available" and a stack trace can come as a pod stops in the middle of a send. It harms nothing: that email is taken up again as well.

**Releasing the limit of 100 a day, and rolling it back.** It came after email itself, in a release with no migration, so no statement is needed either way. The release before has no such limit: its pods make email past it while they still serve, and the new pods count those emails too.
**Do not roll back past this release to one that sends email while email is set up where strangers can sign up:** nothing would bound a business's email again, and nothing says so. If you have to, release the older image with `helm upgrade` and `secrets.mail` empty, not with `helm rollback`, which brings back the values of that time as well.

### Texts to resellers

An owner can connect the business's own Semaphore account once the API has the sealing key of online payments: set `secrets.payments` as under "Online payments" above, also where nobody pays online. There is nothing else to set, and no account of the deployment's: each business pays Semaphore for its texts. Without the key the API says that texts are not available.

- The API calls `api.semaphore.co` on 443, as it calls PayMongo.
- Changing the sealing key is the one procedure above. The start seals the Semaphore keys again with the PayMongo ones, and "Sealing key: N stored secrets ..." counts both. Do it between 21:00 and 07:00 in Manila: in the day, a text that is due while the pods change over can be closed for good as "not connected", because the pod before cannot open what the new one sealed.
- A pod sends 20 texts at most in a round, for all businesses together, and a round follows 30 seconds after the one before. The businesses take turns, so many that wait delay one another and none is left out: with 100 of them, each has a turn in about every fifth round.
- **Keep `api.replicas` at 3 or fewer.** The 20 texts are for each pod, about 40 calls a minute, and Semaphore takes 120 a minute of one account. From 4 pods on, one business with a long queue, as at 07:00, can pass that, and a text that Semaphore then refuses reads "unknown" and is not sent again. A deploy in the day adds a pod for a moment, because the new one starts before the old one stops, so with 3 it can be 4: then deploy between 21:00 and 07:00 in Manila, or keep to 2.
- A text goes between 07:00 and 21:00 in Manila and is tried once. A pod that stops in the middle of a round, as at a deploy, can leave one text that says "unknown": it may have arrived, and is not sent again.

**What the log says.** "Notifications by SMS: N were not sent in this round" from `DispatchLog`: Semaphore refused them or said nothing clear. They are not tried again. Which they are is in the owner's list of texts, and why is in the business's Semaphore account: a key that no longer works, no credit, or a sender name that it does not know. Lines from every business at once mean that `api.semaphore.co` cannot be reached.
"Notifications by SMS: a round broke off" is a fault of county's or of the database, or the stop of a pod.

**Rolling back to the release before.** `V37__sms_connections.sql` and `V39__sms_messages.sql` add a table each and `V38__reseller_sms.sql` a column with a default, so the release before starts on their schema and ignores them. No statement is needed, before the rollback or after rolling forward. Accounts stay connected and resellers stay as they were switched, but that release
sends no text and makes none of what it confirms or cancels, also not later. What waited is sent after rolling forward if it is not older than 18 hours and still true. Do not change the sealing key while that release serves: it would not seal the Semaphore keys again, and each such business would have to connect once more after the old key is gone.
V37 takes `business`, and V39 `sales_order`, against whoever writes it until it is done. V38 takes `reseller` against everyone, who reads it too. Each is short, because no row is filled or written again, but each first waits for the open transactions that use the table, and orders and links queue behind it. Keep the three files unchanged on `main` after a rollback.

### Rolling back from the notifications release

`V36__notification_emails.sql` adds two tables that only the email release knows. No statement is needed, before the rollback or after rolling forward: who has email on stays stored. The release before tells the members as it did and sends nothing. After rolling forward, what happened in the last 24 hours is mailed, and nothing older.
V36 takes `notification` against whoever writes it until it is done: that is short, but it first waits for the open transactions that wrote it, and placements, cancellations, answers to quotes, delivery reports and online payments queue behind it. Keep it unchanged on `main` after a rollback.

`V34__notifications.sql` adds two tables and `V35__notification_quotes.sql` a key to `quote`, so the release before starts on their schema and ignores them. No statement is needed, before the rollback or after rolling forward. What resellers and
payers do while that release serves is told to nobody, also not later; what was told and what was read before is kept. V34 takes `sales_order`, and V35 `quote`, against whoever writes it until it is done: that is short, because nothing is filled, but each
first waits for the open transactions that wrote it, and placements, or answers to quotes, queue behind it. Keep both files unchanged on `main` after a rollback.

### Rolling back from the payments release

Payments come in three releases: the first is the ledger in the API, with `V30`, the second is the screens, and the third is using credit, with `V31`. **Never release the second's web before the first's API.**
One release rolls the web and the API out side by side, so deploy the first by itself and look that it is the one that serves, as for the branches release above. Until then the screens
say "Payments are not available yet, or this record no longer exists. Reload and try again." and record nothing.

**From the third release to the second.** `V31__payment_credit.sql` adds one column that may be empty, and its index, so the second release starts on its schema and ignores both. No statement is needed and nothing is
lost: credit that was used stays used, and the second release counts it as it counts any other part of a payment. Who used it stays stored and is not shown until the third is back. Using more waits until the third is back. Keep `V31__payment_credit.sql` unchanged on `main` after a rollback.

- A dashboard of the third that is still open says "Payments are not available yet, or this record no longer exists. Reload and try again." when "Use credit" is pressed, and nothing is used. Reload it. It says the same while the third
  rolls out and its web is ahead of its API.
- **A payment saved without an answer just before the rollback, and whose credit was used since:** saving it again from the form that is still open fails there ("Idempotency key already used", or an error), because the second release
  takes the credit for a part of the request. Nothing is recorded twice: look for the payment in the list before typing it again.

**From the second release to the first.** The second changes no schema and no answer of the API, so nothing is lost, no statement is needed, and a dashboard of the second that is still open goes on working.
The older dashboard cannot record, show or void a payment. An order paid in full by payments shows Paid there, and statements and the sales files count every payment. But:

- **An order paid in part shows Unpaid there, with "Mark paid". Do not press it, also not when the rest comes.** One press marks it paid in full for good: there is no way to take a mark back,
  what was left is no longer owed, and the rest can no longer be recorded as a payment.
- Yes to "Was order #12 paid?" at a delivery marks it in the same way, and that dashboard does not show what was paid before a delivery. Answer No: an order that payments cover shows Paid all the same.
- Money that comes meanwhile: write it down, and record it after rolling forward with the day it came.

A dashboard left open from before the second release shows the same button when the second serves: reload it.

**From any of them to the release before payments.** `V30__payments.sql` adds three tables and a key on `sales_order`, so the branches release starts on its schema and ignores them. No statement is needed, before the rollback or
after rolling forward, and nothing is lost: the payments stay, and count again once this release is back.

- **An order paid by payments shows Unpaid in the release before, with "Mark paid". Do not press it to mend that.** The mark stays for good and wins over the
  payments: an order that was paid in part would then read as paid in full after rolling forward, and there is no way to take a mark back.
- Statements and the sales files made meanwhile count such an order as unpaid. Make them again after rolling forward.
- Money that comes meanwhile cannot be recorded: write it down, and record it afterwards with the day it came.
- What that release marks paid, or delivers as paid, stays paid. An order it cancels leaves what was paid for it as the reseller's credit.
- A dashboard of the second or third release that is still open says "Payments are not available yet, or this record no longer exists. Reload and try again." when a payment is saved or
  the payments page is opened. Write down what was typed, then reload: that brings back the older dashboard, whose "Mark paid" is the one not to press.

V30 takes `sales_order` for itself while it builds the key, so requests about orders wait for it. The work itself is short, and nothing is filled, but V30 first waits,
with no time limit, for every open transaction that has read or written an order, such as a long export or a stuck request, and all requests about orders queue behind it for as long:
roll it out when nobody is working on orders. It takes no other table by hand, and a test holds it against a
placement, a reseller's first order, a confirm and a first sign-in. A dashboard left open from before needs no reload
for the first release: it goes on marking orders paid.
V31 waits in the same way, for every open transaction that has read or written `payment_allocation`. Since the first release almost every request about an order reads that table, and so do the list of resellers, the statements and
the sales files, but for the sales by product: all of them queue behind V31 for as long, so roll the third release out when nobody is working on orders too.
Keep `V30__payments.sql` unchanged on `main` after a rollback.

### Backups and restore

Backups are Longhorn recurring snapshots of the postgres volume, daily at 02:00 Asia/Manila, retain 7
(ADR 0008). The recurring job is a cluster-level object outside the namespace, so the chart does not create
it. Create it once, then label the claim. Longhorn evaluates `cron` in the manager's time zone, normally UTC,
so 02:00 in Manila is 18:00 UTC:

```bash
kubectl apply -f - <<'YAML'
apiVersion: longhorn.io/v1beta2
kind: RecurringJob
metadata: {name: county-daily, namespace: longhorn-system}
spec: {cron: "0 18 * * *", task: snapshot, retain: 7, concurrency: 1, groups: [county-daily]}
YAML
kubectl -n county-demo label pvc data-county-postgres-0 recurring-job-group.longhorn.io/county-daily=enabled
```

Snapshots are crash-consistent; Postgres recovers from one as from a power cut. A lost disk loses up to a
day. There is no `pg_dump` CronJob yet (deferred to the first pilot).

Restore a snapshot. The volume must be detached, so postgres stops as well as api:

```bash
kubectl -n county-demo scale deployment/county-api --replicas=0
kubectl -n county-demo scale statefulset/county-postgres --replicas=0
# Longhorn UI: attach the volume in maintenance mode, revert to the chosen snapshot, detach it.
kubectl -n county-demo scale statefulset/county-postgres --replicas=1
kubectl -n county-demo scale deployment/county-api --replicas=1
```

The next release sets the replica counts from the chart again. Rehearse this once before the first demo.
`helm uninstall` leaves the postgres claim in place (`persistentVolumeClaimRetentionPolicy: Retain`).

## The pipeline

`Jenkinsfile`, one pipeline for every branch, run by Jenkins in the cluster with the Kubernetes plugin. Every
branch tests, builds and pushes images tagged with the commit SHA. Only `main` deploys, with
`helm upgrade --install ... --atomic --wait --timeout 5m`. The deploy stage runs in a pod of its own, as the
`jenkins-deployer` ServiceAccount, so the build and test containers never hold cluster rights. Its smoke stage
reads the public URL (`GET /` is 200, `GET /api/me` is 401), because the NetworkPolicies keep other
namespaces away from api and web; `--wait` has already run their health probes.

Objects the operator creates once, in the namespace where Jenkins runs its agents (written here as `jenkins`):

```bash
# registry push credential, mounted as /kaniko/.docker/config.json in the two Kaniko containers only.
# GHCR_USER and GHCR_TOKEN come from your shell, never from a file in git. The credential goes straight
# into the Secret and is never written to disk.
printf '{"auths":{"ghcr.io":{"auth":"%s"}}}' "$(printf '%s:%s' "$GHCR_USER" "$GHCR_TOKEN" | base64 -w0)" \
  | kubectl -n jenkins create secret generic ghcr-push --from-file=config.json=/dev/stdin

kubectl -n jenkins create serviceaccount jenkins-deployer
```

The deployer's rights, in `county-demo` only. Helm keeps release state in Secrets, hence `secrets`. No
cluster-wide rights:

```yaml
apiVersion: rbac.authorization.k8s.io/v1
kind: Role
metadata: {name: jenkins-deployer, namespace: county-demo}
rules:
  - apiGroups: [""]
    resources: [configmaps, secrets, services, serviceaccounts, pods]
    verbs: [get, list, watch, create, update, patch, delete]
  - apiGroups: [""]
    resources: [persistentvolumeclaims]
    verbs: [get, list, watch]
  - apiGroups: [apps]
    resources: [deployments, statefulsets]
    verbs: [get, list, watch, create, update, patch, delete]
  - apiGroups: [apps]
    resources: [replicasets]
    verbs: [get, list, watch]
  - apiGroups: [networking.k8s.io]
    resources: [ingresses, networkpolicies]
    verbs: [get, list, watch, create, update, patch, delete]
---
apiVersion: rbac.authorization.k8s.io/v1
kind: RoleBinding
metadata: {name: jenkins-deployer, namespace: county-demo}
roleRef: {apiGroup: rbac.authorization.k8s.io, kind: Role, name: jenkins-deployer}
subjects:
  - {kind: ServiceAccount, name: jenkins-deployer, namespace: jenkins}
```

**Scope the registry token to the county packages and nothing else.** Kaniko runs every `RUN` step of the
Dockerfiles (`npm ci` and its install scripts, the Gradle build and its plugins) inside its own container,
and that container mounts the push credential. Code from a dependency can therefore read the token, in a
build of any branch. Use a token that can write only the county packages (`county-api`, `county-web` and their
`-cache` repositories), not one for the whole account or for repositories, and rotate it if a build is ever in
doubt. The `Jenkinsfile` runs the two builds in separate containers, `kaniko-api` and `kaniko-web`, because
Kaniko rewrites its container's filesystem between stages.

Each image stage first runs `deploy/image-exists.sh` in the `helm` container, which asks ghcr.io anonymously
whether `<package>:<sha>` exists and skips the build and the push when it does, since a tag is never pushed
twice (ADR 0007): rebuilding or replaying a commit does not replace its images. This needs public packages
(A5). A package that does not exist yet reads as absent, which is right for the first build; a private
package also reads as absent and would be rebuilt and overwritten, so keep the packages public.

Any build that can edit the `Jenkinsfile` can remove the `main` guard from the deploy stage, so only people
who may deploy should be able to push branches to this repository.

`.github/workflows/deploy.yml` runs the chart and pipeline tests and builds both images with
`deploy/tests/smoke.sh` on pull requests that touch these files. It pushes nothing and reaches no cluster.
Its `images` job prints what the api runtime base image tag resolves to now, so a moved tag is visible when
the pin is updated (see below).

## Rate limiting

Rate limiting lives at the Cloudflare edge, not in the API (ADR 0003, spec section 5). Recommended rule,
not required for the demo: Security, WAF, Rate limiting rules; expression
`starts_with(http.request.uri.path, "/api/order/")`; characteristic IP; 60 requests per 1 minute; action
Block for 1 minute. It makes probing of reseller link tokens expensive; unknown, blocked and expired tokens
already return the same 404.

## What is unverified

Written 2026-11-28, updated 2026-11-29, before any deploy.

- **Never installed.** The chart renders and lints with Helm v3.19.0, and its tests pass. No cluster has
  accepted it. Role verbs, NetworkPolicy behaviour on xeon's CNI, the Longhorn objects above and the
  Ingress class are untested. Cluster assumptions A1 to A6 are unconfirmed.
- **The `Jenkinsfile` has never run.** Its shell steps were checked with `bash -n` and the Helm download
  snippet and the smoke check were run on their own; the Groovy and the Kubernetes plugin behaviour were not.
  The first Jenkins run is the real test.
- **api runtime image.** `api/Dockerfile` runs on `registry.access.redhat.com/ubi9/openjdk-21-runtime:1.23`,
  pinned by digest (`sha256:14e5af87...`, a manifest list read from the `images` job of the `main` run for
  county #24). That registry is unreachable from the cloud sessions, so the pinned line is verified only by
  the `images` job on a pull request, which builds from it and runs it hardened. To update the pin, read what
  `1.23` resolves to in the job's "Print the digest of the api runtime base image" step (it inspects the tag
  without the digest, and does not fail the job), review it, and replace the digest in the `FROM` line.
  `PinsTest` requires every `FROM` image in both Dockerfiles to carry a digest. The build stage, and the
  application started from its output on a Temurin JDK with a read-only root filesystem, were checked.
- **web image.** Built and run hardened with `deploy/tests/smoke.sh web`.
- **Kaniko.** The executor image is the community fork `ghcr.io/osscontainertools/kaniko:debug`, pinned by
  digest; ADR 0007 leaves the fork open. The `.dockerignore` handling and the cache repositories are untested.
- **`deploy/image-exists.sh`.** Tested against a fake registry with GNU wget and busybox wget, and against the
  real ghcr.io with GNU wget. Busybox wget over HTTPS to ghcr.io, as the pipeline runs it, was not tested.
- **Placeholder host.** `deploy/values/demo.yaml` holds `county.example.ph`.

## Left out on purpose

- No Micrometer, `/q/metrics`, ServiceMonitor or JSON log format: each is a new runtime dependency for a
  cluster without Prometheus (A6).
- The api access log stays off. Spec section 12 asks for it, but request paths contain reseller link tokens
  and `CLAUDE.md` forbids logging them.
- No `pg_dump` CronJob, HPA, PodDisruptionBudget, second environment, GitOps, sealed secrets, native image,
  `postgres.enabled=false` switch or `imagePullSecrets` value (spec section 13; add them when an environment
  needs them).
