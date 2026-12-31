// Transfers (plan PI15) of the in-memory API in fake-api.mjs: goods that go from one branch to another in one
// step, under the stock that fake-stock.mjs keeps, and what the API refuses of them.

const MAX_LINES = 50;
const MAX_NOTE = 200;
const three = (n) => Math.round(n * 1000) / 1000;

/** Transfers over the fake's records; `stock` is what fake-stock.mjs does with a level and its lots. */
export function fakeTransfers(db, { send, problem, field, pageOf, now, actor, branches, stock }) {
  const { amountProblem, productOf, levelOf, move, lots } = stock;
  const all = () => db().stock.transfers;

  /** What each line of a request takes, or null once it has refused. */
  function going(res, { fromBranchId, lines, lotLines = [] }) {
    if (lines.length + lotLines.length === 0) return field(res, "lines", "Add at least one line"), null;
    if (lines.length + lotLines.length > MAX_LINES) return field(res, "lines", `Use at most ${MAX_LINES} lines`), null;
    const again = (list, id) => list.findIndex((line, i) => list.findIndex((other) => other[id] === line[id]) < i);
    if (again(lines, "variantId") >= 0) return field(res, `lines[${again(lines, "variantId")}].variantId`, "This item is already on another line"), null;
    if (again(lotLines, "lotId") >= 0) return field(res, `lotLines[${again(lotLines, "lotId")}].lotId`, "This lot is already on another line"), null;
    const all = [...lines.map((line, i) => ({ ...line, at: `lines[${i}]`, lot: null })), ...lotLines.map((line, i) => ({ ...line, at: `lotLines[${i}]`, lot: lots.lotBy(line.lotId) }))];
    for (const each of all) {
      each.variantId ??= each.lot?.variantId;
      if (each.lot === undefined || !productOf(each.variantId)) return problem(res, 404, "Not found"), null;
      if (each.lot && each.lot.branchId !== fromBranchId) return field(res, `${each.at}.lotId`, "This lot is at another branch"), null;
    }
    return all;
  }
  /** What there is to take of a line, and how it is said when that is not enough. */
  function there({ variantId, lot }, branchId) {
    if (lot) return [lot.onHand, "in this lot: count it instead"];
    const { onHand } = levelOf(variantId, branchId);
    return productOf(variantId).lotsTracked ? [three(onHand - lots.inLots(variantId, branchId)), "without a lot: move its lots, or count"] : [onHand, "on hand: count the stock instead"];
  }
  /** Whether every line can go; false once it has refused one. */
  function checked(res, taken, from, to) {
    for (const each of taken) {
      const product = productOf(each.variantId);
      if (!product.stockTracked) return problem(res, 409, "Stock is not tracked for this product"), false;
      const [left, where] = there(each, from.id);
      const bad = amountProblem(each.quantity, product, 0.001) ?? (each.quantity > left ? `${left > 0 ? `Only ${left}` : "Nothing"} ${where}` : null);
      if (bad) return field(res, `${each.at}.quantity`, bad), false;
      if (each.lot && lots.full(res, each.variantId, to.id)) return false;
    }
    return true;
  }

  function make(res, input) {
    const { fromBranchId, toBranchId, note = "", idempotencyKey } = input;
    const [from, to] = [fromBranchId, toBranchId].map(branches.byId);
    if (!from || !to) return problem(res, 404, "Not found");
    if (from === to) return field(res, "toBranchId", "Choose another branch");
    if (note.trim().length > MAX_NOTE) return field(res, "note", `Use at most ${MAX_NOTE} characters`);
    const taken = going(res, input);
    if (!taken) return undefined;
    const asked = JSON.stringify([fromBranchId, toBranchId, note.trim(), taken.map(({ variantId, lot, quantity }) => [variantId, lot?.id ?? null, quantity])]);
    const spent = all().find((transfer) => transfer.key === idempotencyKey);
    if (spent) return spent.asked === asked ? send(res, 200, spent.view) : problem(res, 409, "Idempotency key already used");
    if (!from.active || !to.active) return problem(res, 409, "This branch is closed");
    if (!checked(res, taken, from, to)) return undefined;
    const lines = taken.map(({ variantId, lot, quantity }) => {
      const { name: productName, unit: unitName, variants } = productOf(variantId);
      return { variantId, productName, variantLabel: variants.find(({ id }) => id === variantId).label, unitName, quantity, lotId: lot?.id ?? null, lotCode: lot?.code ?? "", expiresOn: lot?.expiresOn ?? null };
    });
    const view = { id: all().length + 1, fromBranchId, toBranchId, at: now(), note: note.trim(), ...actor(), lines };
    for (const { variantId, lot, quantity } of taken) {
      move(variantId, from.id, { reason: "transfer_out", after: three(levelOf(variantId, from.id).onHand - quantity), transfer: view, lot });
      move(variantId, to.id, { reason: "transfer_in", after: three(levelOf(variantId, to.id).onHand + quantity), transfer: view, lot: lot && lots.enter(variantId, to.id, lot) });
    }
    all().push({ key: idempotencyKey, asked, view });
    return send(res, 201, view);
  }

  /** The newest first. */
  const TRANSFER_LIST = {
    tag: "t",
    parts: 1,
    key: ({ view }) => [view.id],
    fromParts: ([id]) => (Number.isInteger(id) && id >= 1 ? [id] : null),
    compare: (a, b) => b[0] - a[0],
    view: ({ view }) => view,
  };

  return { answer: (req, res, url, input) => (req.method === "POST" ? make(res, input) : pageOf(res, url, all(), TRANSFER_LIST)) };
}
