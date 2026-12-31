// The suppliers and what is ordered of them (plan PI14) of the in-memory API in fake-api.mjs, and
// what the API refuses of them. What comes of it is received in fake-receiving.mjs.
import { fakeReceiving } from "./fake-receiving.mjs";

const SUPPLIERS = /^\/suppliers(?:\/(\d+)(\/last-lines)?)?$/;
const ORDERS = /^\/purchase-orders(?:\/(\d+)(?:\/(order|close|cancel))?)?$/;
const STATUSES = ["draft", "ordered", "closed", "cancelled"];
const MAX_LINES = 50;
const MAX_SUPPLIERS = 200;
const MAX_TOTAL = 9_999_999_999.99;
const DETAILS = ["contactName", "address", "note"];
/** From which statuses each action goes, and to which. */
const MOVES = { order: [["draft"], "ordered"], close: [["ordered"], "closed"], cancel: [["draft", "ordered"], "cancelled"] };

/** What the business buys, over the fake's records. `db` reads them now. */
export function fakePurchasing(db, { send, problem, field, pageOf, now, actor, audit, branches, stock, lineTotal, sumTotals }) {
  const supplierOf = (id) => db().suppliers.find((s) => s.id === id);
  /** Until it is ordered, a purchase order names its supplier as that is called now. */
  const supplierName = (order) => order.supplierName ?? supplierOf(order.supplierId).name;
  const without = (order, ...names) => Object.fromEntries(Object.entries(order).filter(([name]) => !names.includes(name)));
  const view = (order) => ({ ...without(order, "key"), supplierName: supplierName(order), ...receiving.ofOrder(order) });
  const rowView = ({ id, number, branchId, status, supplierId, supplierName: then, expectedOn, total, createdAt }) => ({ id, number, branchId, status, supplierName: supplierName({ supplierId, supplierName: then }), expectedOn, total, createdAt });
  /** Takes a purchase order to its end, by whoever does it. */
  function end(order, status) {
    const { actorName, actorRole } = actor();
    Object.assign(order, { status, closedAt: now(), closedByName: actorName, closedByRole: actorRole });
  }
  const receiving = fakeReceiving(db, { send, problem, field, pageOf, now, actor, branches, of: { supplierName, end }, stock });
  const text = (typed) => (typeof typed === "string" ? typed.trim() : "");

  /** The purchase orders, newest first. */
  const LIST = {
    tag: "b",
    parts: 1,
    key: (order) => [order.id],
    fromParts: ([id]) => (Number.isInteger(id) && id >= 1 ? [id] : null),
    compare: (a, b) => b[0] - a[0],
    view: rowView,
  };

  /** By name in lower case, those retired among the others. */
  const sorted = () => [...db().suppliers].sort((a, b) => (a.name.toLowerCase() < b.name.toLowerCase() ? -1 : 1));

  function saveSupplier(res, input, stored) {
    const name = text(input.name);
    if (!name) return field(res, "name", "must not be blank");
    if (!stored && db().suppliers.length >= MAX_SUPPLIERS) return problem(res, 409, `A business has at most ${MAX_SUPPLIERS} suppliers`);
    const active = input.active ?? stored?.active ?? true;
    if (active && db().suppliers.some((s) => s !== stored && s.active && s.name.toLowerCase() === name.toLowerCase()))
      return problem(res, 409, "An active supplier already has this name");
    const supplier = stored ?? { id: db().suppliers.length + 1 };
    Object.assign(supplier, { name, mobile: input.mobile ?? null, email: input.email ?? null, active });
    for (const detail of DETAILS) supplier[detail] = text(input[detail]);
    if (!stored) db().suppliers.push(supplier);
    audit({ action: stored ? "supplier_updated" : "supplier_created", supplierName: name });
    return send(res, stored ? 200 : 201, supplier);
  }

  /** A line as it is stored, or null once the refusal of it is sent. */
  function captured(res, { variantId, unitId, contains, quantity, cost }, index, lines) {
    const refuse = (name, message) => (field(res, `lines[${index}].${name}`, message), null);
    const product = db().products.find((p) => p.variants.some((v) => v.id === variantId));
    const unit = db().units.find((u) => u.id === unitId);
    if (!product || !unit) return problem(res, 404, "Not found"), null;
    const variant = product.variants.find((v) => v.id === variantId);
    if (lines.findIndex((l) => l.variantId === variantId) < index) return refuse("variantId", "This item is already on another line");
    if (!product.active || !variant.active) return refuse("variantId", `${product.name} is no longer available`);
    if (!unit.active && unitId !== product.unitId) return refuse("unitId", "This unit is retired");
    if (!Number.isInteger(contains) || contains < 1 || contains > 1000) return refuse("contains", "Use a whole number from 1 to 1000");
    if (contains !== 1 && unitId === product.unitId) return refuse("contains", "Use 1: this is the product's base unit");
    if (!(quantity >= 0.001)) return refuse("quantity", "Use at least 0.001");
    if (quantity > 9999) return refuse("quantity", "Use at most 9999");
    if (!unit.fractional && !Number.isInteger(quantity)) return refuse("quantity", "Use a whole number");
    if (!(cost >= 0)) return refuse("cost", "Use 0 or more");
    const base = db().units.find((u) => u.id === product.unitId);
    return {
      id: db().nextId++,
      variantId,
      productName: product.name,
      variantLabel: variant.label,
      unitId,
      unitName: unit.name,
      fractional: unit.fractional,
      contains,
      baseUnitName: base.name,
      quantity,
      cost,
      total: lineTotal(cost, quantity),
      baseQuantity: Math.round(quantity * 1000) * contains / 1000,
    };
  }

  /** What a draft says, or null once the refusal of it is sent. */
  function drafted(res, { supplierId, expectedOn = null, note, lines = [] }) {
    const supplier = supplierOf(supplierId);
    if (!supplier) return problem(res, 404, "Not found"), null;
    if (!supplier.active) return field(res, "supplierId", "This supplier is retired"), null;
    if (lines.length < 1 || lines.length > MAX_LINES) return field(res, "lines", `size must be between 1 and ${MAX_LINES}`), null;
    const stored = [];
    for (const [index, line] of lines.entries()) {
      const each = captured(res, line, index, lines);
      if (!each) return null;
      stored.push(each);
    }
    const total = sumTotals(stored);
    if (total > MAX_TOTAL) return field(res, "lines", `The total is above ${MAX_TOTAL}`), null;
    return { supplierId, expectedOn, note: text(note), total, lines: stored };
  }

  const recorded = (res, status, action, order) => {
    audit({ action: `purchase_order_${action}`, purchaseOrderNumber: order.number });
    return send(res, status, view(order));
  };

  function create(res, input) {
    const spent = db().purchases.find((order) => order.key === input.idempotencyKey);
    if (spent) return send(res, 200, view(spent));
    const branch = branches.joined(res, input);
    const draft = branch && drafted(res, input);
    if (!draft) return undefined;
    const number = db().purchases.length + 1;
    const order = { id: number, number, branchId: branch.id, key: input.idempotencyKey, status: "draft", revision: 1, createdAt: now(), orderedAt: null, closedAt: null, closedByName: null, closedByRole: null, receipts: [], ...draft };
    db().purchases.push(order);
    return recorded(res, 201, "created", order);
  }

  function edit(res, order, input) {
    if (order.status !== "draft") return problem(res, 409, `This purchase order is now ${order.status}`);
    const draft = drafted(res, input);
    if (!draft) return undefined;
    Object.assign(order, draft, { revision: order.revision + 1 });
    return recorded(res, 200, "updated", order);
  }

  function move(res, order, action, input) {
    const [from, to] = MOVES[action];
    if (!from.includes(order.status)) return problem(res, 409, `This purchase order is now ${order.status}`);
    if (action === "order") {
      if (input.revision !== order.revision) return problem(res, 409, "This draft was changed: check it before ordering");
      if (!supplierOf(order.supplierId).active) return problem(res, 409, "This supplier is retired");
      Object.assign(order, { status: to, orderedAt: now(), supplierName: supplierName(order) });
    } else {
      if (action === "cancel" && order.receipts.length > 0) return problem(res, 409, "Goods were received: close it instead");
      end(order, to);
    }
    return recorded(res, 200, to, order);
  }

  /** How each variant was last bought of a supplier, on what was ordered or closed. */
  function lastLines(supplierId) {
    const last = new Map();
    for (const order of db().purchases) {
      if (order.supplierId !== supplierId || !["ordered", "closed"].includes(order.status)) continue;
      for (const { variantId, unitId, unitName, contains, cost } of order.lines) last.set(variantId, { variantId, unitId, unitName, contains, cost });
    }
    return [...last.values()];
  }

  function answerSuppliers(method, res, path, input) {
    const [, id, last] = SUPPLIERS.exec(path);
    if (!id) return method === "POST" ? saveSupplier(res, input) : send(res, 200, sorted());
    const supplier = supplierOf(Number(id));
    if (!supplier) return problem(res, 404, "Not found");
    return last ? send(res, 200, lastLines(supplier.id)) : saveSupplier(res, input, supplier);
  }

  function answerOrders(method, res, url, path, input) {
    const [, id, action] = ORDERS.exec(path);
    if (!id) {
      if (method === "POST") return create(res, input);
      const status = url.searchParams.get("status");
      if (status !== null && !STATUSES.includes(status)) return field(res, "status", "Use draft, ordered, closed or cancelled");
      return pageOf(res, url, db().purchases.filter((order) => status === null || order.status === status), LIST);
    }
    const order = db().purchases.find((each) => each.id === Number(id));
    if (!order) return problem(res, 404, "Not found");
    if (action) return move(res, order, action, input);
    return method === "PUT" ? edit(res, order, input) : send(res, 200, view(order));
  }

  return {
    owns: (path) => SUPPLIERS.test(path) || ORDERS.test(path) || receiving.owns(path),
    onOrder: receiving.onOrder,
    /** Whether the product is on a purchase order: its unit then stays. */
    bought: (product) => db().purchases.some(({ lines }) => lines.some(({ variantId }) => product.variants.some((v) => v.id === variantId))),
    answer(method, res, url, path, body) {
      // An API from before purchase orders has none of these paths.
      if (db().legacy) return problem(res, 404, "Not found");
      if (receiving.owns(path)) return receiving.answer(method, res, url, path, body ?? {});
      return SUPPLIERS.test(path) ? answerSuppliers(method, res, path, body ?? {}) : answerOrders(method, res, url, path, body ?? {});
    },
  };
}
