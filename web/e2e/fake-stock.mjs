// Stock on hand (plan PI11) of the in-memory API in fake-api.mjs: a level for each variant, the
// movements that changed it, and what the API refuses. Everything is in the product's base unit.
// The lots a level is made up of are in fake-lots.mjs.
import { fakeLots } from "./fake-lots.mjs";

/** The one branch the fake's business has: every level, movement, order and run is at it. */
export const BRANCH = 1;

const MAX = 9_999_999.999;
const ORDER_LOTS = /^\/orders\/(\d+)\/lots$/;
const ADDS = ["received", "returned"];
const REMOVES = ["damaged", "spoiled", "lost", "own_use"];
const three = (n) => Math.round(n * 1000) / 1000;

/** What the API says of a number typed for a product, or null. */
export function amountProblem(value, { fractional }, least) {
  if (typeof value !== "number") return "must not be null";
  if (value < least) return least === 0 ? "Use 0 or more" : `Use at least ${least}`;
  if (value > MAX) return `Use at most ${MAX}`;
  if (Math.abs(value * 1000 - Math.round(value * 1000)) > 1e-6) return "Use up to 3 decimal places";
  return fractional || Number.isInteger(value) ? null : "Use a whole number";
}

/** What is kept of stock, empty: fake-api.mjs keeps it with the rest and drops it on a reset. */
export const noStock = () => ({ levels: new Map(), movements: [], lots: [] });

/** Stock over the fake's records. `db` reads them now, `about` is what the rest of the fake knows. */
export function fakeStock(db, { send, problem, field, pageOf, now, today, actor, audit, resellerName, baseQuantity, onOrder }) {
  const levelOf = (variantId) => {
    const { levels } = db().stock;
    if (!levels.has(variantId)) levels.set(variantId, { onHand: 0, reorderPoint: null });
    return levels.get(variantId);
  };
  const productOf = (variantId) => db().products.find((p) => p.variants.some((v) => v.id === variantId));
  const holds = (order, variantId) => three(order.lines.filter((l) => l.variantId === variantId).reduce((sum, l) => sum + baseQuantity(l), 0));
  const openOrders = (variantId) =>
    db()
      .orders.filter((o) => ["placed", "confirmed"].includes(o.status) && holds(o, variantId) > 0)
      .sort((a, b) => (a.deliveryDate < b.deliveryDate ? -1 : a.deliveryDate > b.deliveryDate ? 1 : a.number - b.number));
  const committed = (variantId) => three(openOrders(variantId).reduce((sum, o) => sum + holds(o, variantId), 0));

  function rowOf(product, variant) {
    const { onHand, reorderPoint } = levelOf(variant.id);
    const promised = committed(variant.id);
    const expired = lots.expiredOf(variant.id);
    const available = three(onHand - expired - promised);
    const active = product.active && variant.active;
    const low = product.stockTracked && active && reorderPoint !== null && available <= reorderPoint;
    return { id: variant.id, branchId: BRANCH, productId: product.id, productName: product.name, variantLabel: variant.label, unitName: product.unit, active, onHand, expired, committed: promised, available, onOrder: onOrder(variant.id), reorderPoint, low, lotsTracked: product.lotsTracked, withoutLot: three(onHand - lots.inLots(variant.id)) };
  }
  const productView = (p) => ({ productId: p.id, productName: p.name, tracked: p.stockTracked, lotsTracked: p.lotsTracked, unitName: p.unit, fractional: p.fractional, variants: p.variants.map((v) => rowOf(p, v)) });

  /** Makes a level hold `after`; a lot that the movement is of changes by the same. */
  function move(variantId, { reason, after, note = "", order = null, run = null, purchase = null, key = null, lot = null }) {
    const level = levelOf(variantId);
    const { movements } = db().stock;
    const movement = { id: movements.length + 1, branchId: BRANCH, variantId, key, at: now(), reason, change: three(after - level.onHand), onHandAfter: after, note, orderId: order?.id ?? null, orderNumber: order?.number ?? null, resellerName: order && resellerName(order), ...actor(), lotId: lot?.id ?? null, productionRunId: run?.id ?? null, purchaseOrderId: purchase?.id ?? null, purchaseOrderNumber: purchase?.number ?? null, supplierName: purchase?.supplierName ?? null };
    level.onHand = after;
    if (lot) lot.onHand = movement.lotAfter = three(lot.onHand + movement.change);
    movements.push(movement);
    return movement;
  }
  /** The code and the date a movement's lot has by now: it may have been corrected since. */
  const lotOf = ({ lotId }) => ({ code: null, expiresOn: null, ...lots.lotBy(lotId) });
  const shown = (movement) => Object.fromEntries(Object.entries(movement).filter(([name]) => !["variantId", "key", "lotAfter"].includes(name)));
  const movementView = (movement) => ({ ...shown(movement), lotCode: lotOf(movement).code, lotExpiresOn: lotOf(movement).expiresOn });

  /** A write that names a level by its variant says which branch it is at, as the row it was shown does. */
  const ofBranch = (write) => (res, variantId, url, input) => (input.branchId === BRANCH ? write(res, variantId, input) : field(res, "branchId", "must not be null"));

  /** Makes a movement by hand once for each key; `make` answers what is on hand `after` and the `lot` it is of, if any, or null once it has refused. */
  function moveByHand(res, variantId, { idempotencyKey, reason, note }, same, make) {
    const product = productOf(variantId);
    const variant = product.variants.find((v) => v.id === variantId);
    const answer = (status, movement) => send(res, status, { level: rowOf(product, variant), movement: movementView(movement), ...(movement.lotId && { lot: lots.view(lots.lotBy(movement.lotId)) }) });
    const spent = db().stock.movements.find((m) => m.key === idempotencyKey);
    if (spent) {
      const itself = spent.variantId === variantId && spent.reason === reason && spent.note === note && same(spent);
      return itself ? answer(200, spent) : problem(res, 409, "Idempotency key already used");
    }
    if (!product.stockTracked) return problem(res, 409, "Stock is not tracked for this product");
    const made = make(levelOf(variantId).onHand);
    return made ? answer(201, move(variantId, { ...made, reason, note, key: idempotencyKey })) : undefined;
  }

  function adjust(res, variantId, { reason, quantity, note = "", idempotencyKey }) {
    if (![...ADDS, ...REMOVES].includes(reason)) return field(res, "reason", "Use received, returned, damaged, spoiled, lost or own_use");
    const bad = amountProblem(quantity, productOf(variantId), 0.001);
    if (bad) return field(res, "quantity", bad);
    const change = ADDS.includes(reason) ? quantity : -quantity;
    return moveByHand(res, variantId, { idempotencyKey, reason, note: note.trim() }, (m) => m.lotId === null && m.change === change, (onHand) => {
      if (productOf(variantId).lotsTracked) return adjustByLot(res, variantId, onHand, change);
      if (change < 0 && onHand + change < 0) return field(res, "quantity", `${onHand > 0 ? `Only ${onHand}` : "Nothing"} on hand: count the stock instead`), null;
      return { after: three(onHand + change) };
    });
  }
  /** Of a product tracked by lot only goods in no lot are adjusted, and none are added to them. */
  function adjustByLot(res, variantId, onHand, change) {
    if (change > 0) return problem(res, 409, "This product is tracked by lot: receive into a lot"), null;
    const there = three(onHand - lots.inLots(variantId));
    if (-change > there) return field(res, "quantity", `${there > 0 ? `Only ${there}` : "Nothing"} without a lot: write off from its lot, or count`), null;
    return { after: three(onHand + change) };
  }
  function count(res, variantId, { counted, expectedOnHand, note = "", idempotencyKey }) {
    const bad = amountProblem(counted, productOf(variantId), 0);
    if (bad) return field(res, "counted", bad);
    return moveByHand(res, variantId, { idempotencyKey, reason: "count", note: note.trim() }, (m) => m.lotId === null && m.onHandAfter === counted, (onHand) =>
      onHand === expectedOnHand ? { after: counted } : (problem(res, 409, `Stock on hand is now ${onHand}`), null),
    );
  }
  function setReorderPoint(res, variantId, { reorderPoint = null }) {
    const product = productOf(variantId);
    const bad = reorderPoint !== null && amountProblem(reorderPoint, product, 0);
    if (bad) return field(res, "reorderPoint", bad);
    if (!product.stockTracked) return problem(res, 409, "Stock is not tracked for this product");
    levelOf(variantId).reorderPoint = reorderPoint;
    return send(res, 200, rowOf(product, product.variants.find((v) => v.id === variantId)));
  }

  function start(res, product, { counts = [] }) {
    const errors = {};
    counts.forEach((c, i) => {
      if (!product.variants.some((v) => v.id === c.variantId)) errors[`counts[${i}].variantId`] = "This is not a variant of this product";
      if (c.branchId !== BRANCH) errors[`counts[${i}].branchId`] = "must not be null";
      const bad = amountProblem(c.counted, product, 0);
      if (bad) errors[`counts[${i}].counted`] = bad;
    });
    if (Object.keys(errors).length) return problem(res, 422, "Check the submitted fields", errors);
    if (counts.length !== product.variants.length || new Set(counts.map((c) => c.variantId)).size !== counts.length) return field(res, "counts", "Count every variant of this product");
    if (product.stockTracked) return problem(res, 409, "Stock is already tracked");
    if (counts.some((c) => committed(c.variantId) !== c.expectedCommitted)) return problem(res, 409, "Orders changed while you were counting");
    product.stockTracked = true;
    for (const { variantId, counted } of counts) move(variantId, { reason: "opening", after: counted });
    return send(res, 200, productView(product));
  }
  function stop(res, product) {
    if (!product.stockTracked) return problem(res, 409, "Stock is not tracked for this product");
    if (product.lotsTracked) return problem(res, 409, "Stop lot tracking first");
    product.stockTracked = false;
    return send(res, 200, productView(product));
  }

  /** The variants of tracked products, by product, then variant, then branch. */
  const STOCK_LIST = {
    tag: "s",
    parts: 3,
    key: (row) => [row.productId, row.id, row.branchId],
    fromParts: (parts) => (parts.every((id) => Number.isInteger(id) && id >= 1) ? parts : null),
    compare: (a, b) => a[0] - b[0] || a[1] - b[1] || a[2] - b[2],
  };
  /** What changed a variant's stock, newest first. */
  const MOVEMENT_LIST = {
    tag: "m",
    parts: 1,
    key: (m) => [m.id],
    fromParts: ([id]) => (Number.isInteger(id) && id >= 1 ? [id] : null),
    compare: (a, b) => b[0] - a[0],
    view: movementView,
  };
  function list(res, url) {
    const low = url.searchParams.get("low");
    if (low !== null && low !== "true") return field(res, "low", "Use true, or leave it out");
    const rows = db().products.filter((p) => p.stockTracked).flatMap((p) => p.variants.map((v) => rowOf(p, v)));
    return pageOf(res, url, low ? rows.filter((row) => row.low) : rows, STOCK_LIST);
  }
  function openOrdersOf(res, variantId) {
    const orders = openOrders(variantId);
    const items = orders.slice(0, 50).map((o) => ({ orderId: o.id, number: o.number, branchId: BRANCH, resellerName: resellerName(o), deliveryDate: o.deliveryDate, status: o.status, baseQuantity: holds(o, variantId) }));
    return send(res, 200, { count: orders.length, items });
  }

  /** What an order was delivered from: each lot, and what was in none. */
  function orderLots(res, order) {
    if (!order) return problem(res, 404, "Not found");
    const items = db()
      .stock.movements.filter((m) => m.orderId === order.id)
      .map((movement) => {
        const { variantId, change, lotId } = movement;
        const { productName, variantLabel, unitName } = rowOf(productOf(variantId), productOf(variantId).variants.find((v) => v.id === variantId));
        return { variantId, productName, variantLabel, unitName, lotId, code: lotOf(movement).code, expiresOn: lotOf(movement).expiresOn, quantity: -change };
      });
    return send(res, 200, { items });
  }

  const lots = fakeLots(db, { send, problem, field, now, today, audit, stock: { ADDS, BRANCH, REMOVES, amountProblem, moveByHand, ofBranch, productOf, productView, levelOf, move, rowOf } });
  const OF_VARIANT = {
    ...lots.ofVariant,
    "GET movements": (res, id, url) => pageOf(res, url, db().stock.movements.filter((m) => m.variantId === id), MOVEMENT_LIST),
    "GET open-orders": openOrdersOf,
    "POST adjustments": ofBranch(adjust),
    "POST counts": ofBranch(count),
    "PUT reorder-point": ofBranch(setReorderPoint),
  };
  const OF_PRODUCT = {
    ...lots.ofProduct,
    "GET stock": (res, product) => send(res, 200, productView(product)),
    "POST stock-tracking/start": start,
    "POST stock-tracking/stop": stop,
  };

  const OF_LOT = {
    ...lots.ofLot,
    "GET movements": (res, lot, input, url) => pageOf(res, url, db().stock.movements.filter((m) => m.lotId === lot.id), MOVEMENT_LIST),
  };

  /** Takes goods of a tracked product off what is on hand, which may go below 0: first out of the lots that expire first. */
  function takeFirst(variantId, quantity, why) {
    if (!productOf(variantId).stockTracked || quantity === 0) return;
    const take = (part, lot) => move(variantId, { ...why, after: three(levelOf(variantId).onHand - part), lot });
    const { taken, withoutLot } = lots.pick(variantId, quantity);
    for (const { lot, quantity: part } of taken) take(part, lot);
    if (withoutLot > 0) take(withoutLot, null);
  }

  /** How to add goods that a member did not enter by hand, to their lot when their product has lots; null once it has refused. */
  function entering(res, variantId, { quantity, lotCode, expiresOn, at = "" }, why) {
    const { stockTracked, lotsTracked } = productOf(variantId);
    if (!stockTracked) return () => {};
    const lot = lotsTracked ? lots.lotFor(res, variantId, lotCode, expiresOn, { code: `${at}lotCode`, expiresOn: `${at}expiresOn` }) : () => null;
    return lot && ((more) => move(variantId, { ...why, ...more, after: three(levelOf(variantId).onHand + quantity), lot: lot() }));
  }

  return {
    /** Whether the path is one of stock's. */
    owns: (path) => /^\/(stock|lots)(\/|$)/.test(path) || ORDER_LOTS.test(path) || /^\/products\/\d+\/(stock(-tracking\/|$)|lot-tracking\/)/.test(path),
    /** Answers a request to one of them. */
    answer(req, res, url, path, input) {
      // An API from before stock on hand has none of these paths.
      if (db().legacy) return problem(res, 404, "Not found");
      if (req.method === "GET" && path === "/stock") return list(res, url);
      if (req.method === "GET" && path === "/lots/expiring") return lots.expiring(res, url);
      const [, orderId] = ORDER_LOTS.exec(path) ?? [];
      if (orderId) return orderLots(res, db().orders.find((o) => o.id === Number(orderId)));
      const [, area, id, rest = "lot"] = /^\/(stock|products|lots)\/(\d+)(?:\/(.+))?$/.exec(path) ?? [];
      if (area === "lots") {
        const lot = lots.lotBy(Number(id));
        const operation = OF_LOT[`${req.method} ${rest}`];
        return lot && operation ? operation(res, lot, input ?? {}, url) : problem(res, 404, "Not found");
      }
      const variant = area === "stock";
      const known = variant ? productOf(Number(id)) : db().products.find((p) => p.id === Number(id));
      const operation = (variant ? OF_VARIANT : OF_PRODUCT)[`${req.method} ${rest}`];
      if (!known || !operation) return problem(res, 404, "Not found");
      return variant ? operation(res, Number(id), url, input ?? {}) : operation(res, known, input ?? {});
    },
    /** Takes what a delivered order held off what is on hand. */
    delivered(order) {
      for (const variantId of new Set(order.lines.map((l) => l.variantId))) takeFirst(variantId, holds(order, variantId), { reason: "delivered", order });
    },
    /** How to add what a run made, of the run once there is one. */
    made(res, variantId, { produced: quantity, lotCode, expiresOn }) {
      const enter = entering(res, variantId, { quantity, lotCode, expiresOn }, { reason: "produced" });
      return enter && ((run) => enter({ run }));
    },
    /** How to add what came for a purchase order. */
    received: (res, variantId, goods, purchase) => entering(res, variantId, goods, { reason: "received", purchase }),
    used: (variantId, quantity, run) => takeFirst(variantId, quantity, { reason: "used", run }),
    /** The lines that want more of a tracked variant than is available, as the API names them; null when none does. */
    short(lines) {
      const errors = {};
      for (const [i, { variantId }] of lines.entries()) {
        const p = productOf(variantId);
        const { variantLabel, available } = rowOf(p, p.variants.find((v) => v.id === variantId));
        if (!p.stockTracked || holds({ lines }, variantId) <= available) continue;
        const what = [p.name, variantLabel].filter(Boolean).join(" ");
        errors[`lines[${i}].quantity`] = available > 0 ? `Only ${available} ${p.unit} of ${what} left` : `${what} is out of stock`;
      }
      return Object.keys(errors).length ? errors : null;
    },
    /** What there is of a variant and how much of it is expired; null for both when its product is not tracked. */
    there(variantId) {
      const tracked = productOf(variantId).stockTracked;
      return { onHand: tracked ? levelOf(variantId).onHand : null, expired: tracked ? lots.expiredOf(variantId) : null };
    },
    /** Whether a variant of the product was ever counted: its unit stays then. */
    counted: (product) => db().stock.movements.some((m) => product.variants.some((v) => v.id === m.variantId)),
  };
}
