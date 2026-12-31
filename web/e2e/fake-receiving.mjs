// Receiving what was ordered (plan PI14) of the in-memory API in fake-api.mjs: what is still to
// come of the purchase orders that fake-purchasing.mjs keeps, and what the API refuses of what came.
import { amountProblem } from "./fake-stock.mjs";

const RECEIVING = /^\/receiving(?:\/(\d+)(\/receipts)?)?$/;
const MAX_REFERENCE = 40;
const three = (n) => Math.round(n * 1000) / 1000;

/** `of` answers a purchase order's supplier by name and closes it, `stock` is what fake-stock.mjs does with what came. */
export function fakeReceiving(db, { send, problem, field, pageOf, now, actor, branches, of, stock }) {
  const received = (order, lineId) => three(order.receipts.flatMap(({ lines }) => lines).filter((line) => line.lineId === lineId).reduce((sum, line) => sum + line.baseQuantity, 0));
  const outstanding = (order, line) => three(Math.max(0, line.baseQuantity - received(order, line.id)));
  function progress(order) {
    if (order.receipts.length === 0) return "none";
    return order.lines.every((line) => outstanding(order, line) === 0) ? "fully" : "partly";
  }
  const receipts = (order) => order.receipts.map((receipt) => Object.fromEntries(Object.entries(receipt).filter(([name]) => name !== "key")));
  const productOf = (variantId) => db().products.find((p) => p.variants.some((v) => v.id === variantId));
  const rowView = (order) => ({ id: order.id, number: order.number, branchId: order.branchId, supplierName: of.supplierName(order), expectedOn: order.expectedOn, progress: progress(order) });
  function lineView(order, { id, variantId, productName, variantLabel, unitName, contains, baseUnitName, baseQuantity }) {
    const product = productOf(variantId);
    const line = { id, variantId, productId: product.id, productName, variantLabel, unitName, contains, baseUnitName, baseFractional: product.fractional, ordered: baseQuantity };
    return { ...line, received: received(order, id), outstanding: outstanding(order, { id, baseQuantity }), tracked: product.stockTracked, lotsTracked: product.lotsTracked };
  }
  const view = (order) => ({ ...rowView(order), status: order.status, lines: order.lines.map((line) => lineView(order, line)), receipts: receipts(order) });

  /** What is to come, the soonest expected first and those with no date last. */
  const LIST = {
    tag: "rcv",
    parts: 2,
    key: (order) => [order.expectedOn ?? "9999-12-31", order.id],
    fromParts: ([day, id]) => (typeof day === "string" && Number.isInteger(id) && id >= 1 ? [day, id] : null),
    compare: (a, b) => (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : a[1] - b[1]),
    view: rowView,
  };

  const content = (reference, lines) => JSON.stringify([reference, lines.map(({ lineId, baseQuantity, lotCode, expiresOn }) => [lineId, baseQuantity, lotCode.toLowerCase(), expiresOn]).sort()]);

  /** How to put what came of a line where it goes; null once it has refused. */
  function arriving(res, order, line, index) {
    const at = `lines[${index}].`;
    const ordered = order.lines.find(({ id }) => id === line.lineId);
    const bad = amountProblem(line.baseQuantity, productOf(ordered.variantId), 0.001);
    if (bad) return field(res, `${at}baseQuantity`, bad), null;
    const purchase = { id: order.id, number: order.number, supplierName: of.supplierName(order) };
    return stock.received(res, ordered.variantId, order.branchId, { quantity: line.baseQuantity, lotCode: line.lotCode, expiresOn: line.expiresOn, at }, purchase);
  }

  function receive(res, order, { reference: typed = "", lines: sent = [], idempotencyKey }) {
    const reference = typed.trim();
    if (reference.length > MAX_REFERENCE) return field(res, "reference", `size must be between 0 and ${MAX_REFERENCE}`);
    if (sent.length === 0) return field(res, "lines", "must not be empty");
    const lines = sent.map((line) => ({ ...line, lotCode: (line.lotCode ?? "").trim(), expiresOn: line.expiresOn ?? null }));
    const spent = order.receipts.find(({ key }) => key === idempotencyKey);
    if (spent) return content(spent.reference, spent.lines) === content(reference, lines) ? send(res, 200, view(order)) : problem(res, 409, "Idempotency key already used");
    if (order.status !== "ordered") return problem(res, 409, `This purchase order is now ${order.status}`);
    if (!lines.every(({ lineId }) => order.lines.some(({ id }) => id === lineId))) return problem(res, 404, "Not found");
    if (lines.some((line) => received(order, line.lineId) !== line.expectedReceived)) return problem(res, 409, "Goods were received meanwhile");
    const moves = [];
    for (const [index, line] of lines.entries()) {
      const move = arriving(res, order, line, index);
      if (!move) return undefined;
      moves.push(move);
    }
    for (const move of moves) move();
    const kept = lines.map(({ lineId, baseQuantity, lotCode, expiresOn }) => ({ lineId, baseQuantity, lotCode, expiresOn }));
    order.receipts.push({ id: db().nextId++, key: idempotencyKey, at: now(), reference, ...actor(), lines: kept });
    if (progress(order) === "fully") of.end(order, "closed");
    return send(res, 201, view(order));
  }

  return {
    owns: (path) => RECEIVING.test(path),
    /** What the owner's view of a purchase order has of what came. */
    ofOrder: (order) => ({ progress: progress(order), receipts: receipts(order), lines: order.lines.map((line) => ({ ...line, received: received(order, line.id), outstanding: outstanding(order, line) })) }),
    /** What is still to come of a variant. */
    onOrder: (variantId, branchId) =>
      three(db().purchases.filter((order) => order.branchId === branchId && order.status === "ordered").flatMap((order) => order.lines.filter((line) => line.variantId === variantId).map((line) => outstanding(order, line))).reduce((sum, each) => sum + each, 0)),
    answer(method, res, url, path, input) {
      const [, id, receiptsOf] = RECEIVING.exec(path);
      if (!id) {
        const branch = branches.named(res, url);
        const at = branch !== null && branches.listed(branch);
        return at && pageOf(res, url, db().purchases.filter((order) => at.includes(order.branchId) && order.status === "ordered"), LIST);
      }
      const order = db().purchases.find((each) => each.id === Number(id));
      if (receiptsOf && order) return receive(res, order, input);
      return ["ordered", "closed"].includes(order?.status) ? send(res, 200, view(order)) : problem(res, 404, "Not found");
    },
  };
}
