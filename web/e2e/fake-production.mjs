// What was made (plan PI13 B) of the in-memory API in fake-api.mjs: a run adds what it made to the
// stock and takes what went in, and what the API refuses of one.
import { amountProblem } from "./fake-stock.mjs";

const RUNS = /^\/production-runs(?:\/(\d+))?$/;
const MAX_LINES = 30;

/** Runs over the fake's records. `db` reads them now; `recipes` and `stock` are what those know and do. */
export function fakeProduction(db, { send, problem, field, pageOf, now, actor, branches, recipes, stock }) {
  const productOf = (variantId) => db().products.find((p) => p.variants.some((v) => v.id === variantId));
  const labelOf = (variantId) => productOf(variantId).variants.find((v) => v.id === variantId).label;
  const goods = (variantId) => ({ productName: productOf(variantId).name, variantLabel: labelOf(variantId), unitName: productOf(variantId).unit });
  const without = (run, ...names) => Object.fromEntries(Object.entries(run).filter(([name]) => !names.includes(name)));
  const view = (run) => without(run, "key");
  const rowView = (run) => without(run, "key", "yield", "lotCode", "expiresOn", "lines");

  /** The runs, newest first. */
  const RUN_LIST = {
    tag: "r",
    parts: 1,
    key: (run) => [run.id],
    fromParts: ([id]) => (Number.isInteger(id) && id >= 1 ? [id] : null),
    compare: (a, b) => b[0] - a[0],
    view: rowView,
  };

  const taken = (lines) => JSON.stringify(lines.filter(({ used }) => used > 0).map((l) => [l.ingredientVariantId, l.used]).sort((a, b) => a[0] - b[0]));
  const same = (run, asked) =>
    ["variantId", "produced", "forDate", "lotCode", "expiresOn"].every((name) => run[name] === asked[name]) && taken(run.lines) === taken(asked.lines);

  /** What is wrong with the figures, as the field and its message, or null. */
  function figureProblem({ variantId, produced, lines }) {
    const bad = amountProblem(produced, productOf(variantId), 0.001);
    if (bad) return ["produced", bad];
    if (lines.length > MAX_LINES) return ["lines", `Use at most ${MAX_LINES} ingredients`];
    if (new Set(lines.map((l) => l.ingredientVariantId)).size < lines.length) return ["lines", "Name each ingredient once"];
    for (const [i, { ingredientVariantId, used }] of lines.entries()) {
      if (ingredientVariantId === variantId) return [`lines[${i}].ingredientVariantId`, "Nothing is made of itself"];
      const wrong = amountProblem(used, productOf(ingredientVariantId), 0);
      if (wrong) return [`lines[${i}].used`, wrong];
    }
    return null;
  }

  function record(res, { branchId, variantId, produced, forDate = null, lotCode: typed, expiresOn = null, lines = [], idempotencyKey }) {
    if (![variantId, ...lines.map((l) => l.ingredientVariantId)].every(productOf)) return problem(res, 404, "Not found");
    const asked = { variantId, produced, forDate, lotCode: (typed ?? "").trim(), expiresOn, lines };
    const spent = db().runs.find((run) => run.key === idempotencyKey);
    if (spent) return same(spent, asked) ? send(res, 200, view(spent)) : problem(res, 409, "Idempotency key already used");
    const wrong = figureProblem(asked);
    if (wrong) return field(res, ...wrong);
    const branch = branches.joined(res, { branchId });
    if (!branch) return undefined;
    const add = stock.made(res, variantId, branch.id, asked);
    if (!add) return undefined;
    // Every ingredient of the recipe is on the run, sent or not.
    const { yield: makes, planned } = recipes.of(variantId, produced);
    const used = new Map([...[...planned.keys()].map((id) => [id, 0]), ...lines.map((l) => [l.ingredientVariantId, l.used])]);
    const run = {
      key: idempotencyKey,
      id: db().runs.length + 1,
      branchId: branch.id,
      at: now(),
      forDate,
      variantId,
      ...goods(variantId),
      produced,
      ...actor(),
      yield: makes,
      lotCode: asked.lotCode,
      expiresOn,
      lines: [...used].sort(([a], [b]) => a - b).map(([id, quantity]) => ({ ingredientVariantId: id, ...goods(id), planned: planned.get(id) ?? 0, used: quantity })),
    };
    db().runs.push(run);
    add(run);
    for (const [id, quantity] of used) stock.used(id, branch.id, quantity, run);
    return send(res, 201, view(run));
  }

  return {
    owns: (path) => RUNS.test(path),
    answer(method, res, url, path, input) {
      // An API from before runs has none of these paths.
      if (db().legacy) return problem(res, 404, "Not found");
      const [, id] = RUNS.exec(path);
      if (method === "POST") return record(res, input ?? {});
      if (!id) {
        const branch = branches.named(res, url);
        return branch === null ? undefined : pageOf(res, url, db().runs.filter((run) => !branch || run.branchId === branch.id), RUN_LIST);
      }
      const run = db().runs.find((each) => each.id === Number(id));
      return run ? send(res, 200, view(run)) : problem(res, 404, "Not found");
    },
  };
}
