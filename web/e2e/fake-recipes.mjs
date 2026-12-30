// Recipes (plan PI13 A) of the in-memory API in fake-api.mjs: what a variant is made of, and what the
// API refuses of one.
import { amountProblem } from "./fake-stock.mjs";

const RECIPE = /^\/products\/(\d+)\/variants\/(\d+)\/recipe$/;
const MAX_LINES = 30;

/** Recipes over the fake's records, by the variant each makes. `db` reads them now. */
export function fakeRecipes(db, { send, problem, field }) {
  const productOf = (variantId) => db().products.find((p) => p.variants.some((v) => v.id === variantId));
  const variantIn = (product, variantId) => product.variants.find((v) => v.id === variantId);

  function lineView({ ingredientVariantId, quantity }) {
    const product = productOf(ingredientVariantId);
    const { label, active } = variantIn(product, ingredientVariantId);
    return { ingredientVariantId, productId: product.id, productName: product.name, variantLabel: label, unitName: product.unit, fractional: product.fractional, quantity, active: product.active && active };
  }
  function view(product, variantId) {
    const recipe = db().recipes.get(variantId) ?? { yield: null, lines: [] };
    const { label } = variantIn(product, variantId);
    return { productId: product.id, variantId, productName: product.name, variantLabel: label, unitName: product.unit, fractional: product.fractional, yield: recipe.yield, lines: recipe.lines.map(lineView) };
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

  return {
    owns: (path) => RECIPE.test(path),
    /** Whether a recipe makes a variant of the product, or takes one: then its unit stays. */
    use: ({ variants }) =>
      [...db().recipes].some(([made, { lines }]) => variants.some(({ id }) => id === made || lines.some((l) => l.ingredientVariantId === id))),
    answer(method, res, path, input) {
      const [, productId, variantId] = RECIPE.exec(path).map(Number);
      const product = db().products.find((p) => p.id === productId);
      // An API from before recipes has no such path.
      if (db().legacy || !product || !variantIn(product, variantId)) return problem(res, 404, "Not found");
      if (method === "GET") return send(res, 200, view(product, variantId));
      if (method === "PUT") return save(res, product, variantId, input ?? {});
      db().recipes.delete(variantId);
      return send(res, 204);
    },
  };
}
