// Recipes (plan PI13) of the in-memory API in fake-api.mjs: what a variant is made of, and what the
// API refuses of one.
import { amountProblem } from "./fake-stock.mjs";

const RECIPE = /^\/products\/(\d+)\/variants\/(\d+)\/recipe$/;
const MAX_LINES = 30;

/** Recipes over the fake's records, by the variant each makes. `db` reads them now. */
export function fakeRecipes(db, { send, problem, field, branches, there }) {
  const productOf = (variantId) => db().products.find((p) => p.variants.some((v) => v.id === variantId));
  const variantIn = (product, variantId) => product.variants.find((v) => v.id === variantId);

  function lineView({ ingredientVariantId, quantity }, branchId) {
    const product = productOf(ingredientVariantId);
    const { label, active } = variantIn(product, ingredientVariantId);
    return { ingredientVariantId, productId: product.id, productName: product.name, variantLabel: label, unitName: product.unit, fractional: product.fractional, quantity, active: product.active && active, tracked: product.stockTracked, ...there(ingredientVariantId, branchId) };
  }
  function view(product, variantId, branchId = branches.one()) {
    const recipe = db().recipes.get(variantId) ?? { yield: null, lines: [] };
    const { label } = variantIn(product, variantId);
    return { productId: product.id, variantId, productName: product.name, variantLabel: label, unitName: product.unit, fractional: product.fractional, yield: recipe.yield, tracked: product.stockTracked, lotsTracked: product.lotsTracked, lines: recipe.lines.map((line) => lineView(line, branchId)) };
  }

  /** What is wrong with a line, as the field and its message, or null. */
  function lineProblem({ ingredientVariantId: id, quantity }, made) {
    const product = productOf(id);
    if (id === made) return ["ingredientVariantId", "Nothing is made of itself"];
    if (!product.active || !variantIn(product, id).active) return ["ingredientVariantId", "This ingredient is no longer in use"];
    const bad = amountProblem(quantity, product, 0.001);
    return bad && ["quantity", bad];
  }
  function save(res, product, variantId, { yield: makes, lines }) {
    const bad = amountProblem(makes, product, 0.001);
    if (bad) return field(res, "yield", bad);
    if (!Array.isArray(lines) || lines.length < 1 || lines.length > MAX_LINES) return field(res, "lines", `Use 1 to ${MAX_LINES} ingredients`);
    if (new Set(lines.map((l) => l.ingredientVariantId)).size < lines.length) return field(res, "lines", "Name each ingredient once");
    if (lines.some((l) => !productOf(l.ingredientVariantId))) return problem(res, 404, "Not found");
    for (const [i, line] of lines.entries()) {
      const wrong = lineProblem(line, variantId);
      if (wrong) return field(res, `lines[${i}].${wrong[0]}`, wrong[1]);
    }
    const stored = lines.map(({ ingredientVariantId, quantity }) => ({ ingredientVariantId, quantity }));
    db().recipes.set(variantId, { yield: makes, lines: stored.sort((a, b) => a.ingredientVariantId - b.ingredientVariantId) });
    return send(res, 200, view(product, variantId));
  }

  /** What is taken of an ingredient, rounded once as the API rounds it: a hair under, so that the binary 53.00000000000001 is not 54. */
  const rounded = (exact, { fractional }) => (fractional ? Math.round(exact * 1000) / 1000 : Math.ceil(exact - 1e-9));

  /** What is left to make takes of each ingredient: added up, then rounded once. */
  function ingredientsOf(lines, branchId) {
    const taken = new Map();
    for (const { variantId, left } of lines) {
      const recipe = db().recipes.get(variantId);
      for (const l of recipe?.lines ?? []) taken.set(l.ingredientVariantId, (taken.get(l.ingredientVariantId) ?? 0) + (l.quantity * left) / recipe.yield);
    }
    return [...taken]
      .map(([variantId, exact]) => {
        const product = productOf(variantId);
        const needed = rounded(exact, product);
        const { onHand, expired } = there(variantId, branchId);
        const shortBy = onHand === null ? null : Math.max(0, Math.round((needed - onHand + expired) * 1000) / 1000);
        return { variantId, productId: product.id, productName: product.name, variantLabel: variantIn(product, variantId).label, unit: product.unit, needed, onHand, expired, shortBy };
      })
      .filter(({ needed }) => needed > 0)
      .sort((a, b) => a.productId - b.productId || a.variantId - b.variantId);
  }

  /** What was made of a row for its day, and what is left of it to make. */
  function progress({ variantId, quantity }, date, branch) {
    const made = db().runs.filter((run) => (!branch || run.branchId === branch.id) && run.forDate === date && run.variantId === variantId).reduce((sum, { produced }) => sum + produced, 0);
    return { made: Math.round(made * 1000) / 1000, left: Math.max(0, Math.round((quantity - made) * 1000) / 1000) };
  }
  function ofDay(date, rows, branch) {
    const at = branches.one(branch);
    const lines = rows.map((l) => ({ ...l, ...progress(l, date, branch), recipe: db().recipes.has(l.variantId), ...there(l.variantId, at) }));
    return { lines, ingredients: ingredientsOf(lines, at) };
  }

  return {
    /** What a day's production run says since recipes; an API from before them says none of it. */
    ofDay: (date, lines, branch) => (db().legacy ? { lines } : ofDay(date, lines, branch)),
    /** The recipe of a variant as a run finds it, with what it takes for so much of it. */
    of(variantId, produced) {
      const { yield: makes, lines } = db().recipes.get(variantId) ?? { yield: null, lines: [] };
      return { yield: makes, planned: new Map(lines.map((l) => [l.ingredientVariantId, rounded((l.quantity * produced) / makes, productOf(l.ingredientVariantId))])) };
    },
    owns: (path) => RECIPE.test(path),
    /** Whether a recipe makes a variant of the product, or takes one: then its unit stays. */
    use: ({ variants }) =>
      [...db().recipes].some(([made, { lines }]) => variants.some(({ id }) => id === made || lines.some((l) => l.ingredientVariantId === id))),
    answer(method, res, url, path, input) {
      const [, productId, variantId] = RECIPE.exec(path).map(Number);
      const product = db().products.find((p) => p.id === productId);
      // An API from before recipes has no such path.
      if (db().legacy || !product || !variantIn(product, variantId)) return problem(res, 404, "Not found");
      if (method === "GET") {
        const branch = branches.named(res, url);
        return branch === null ? undefined : send(res, 200, view(product, variantId, branches.one(branch)));
      }
      if (method === "PUT") return save(res, product, variantId, input ?? {});
      db().recipes.delete(variantId);
      return send(res, 204);
    },
  };
}
