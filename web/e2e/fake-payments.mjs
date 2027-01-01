// Payments (plan PI16) of the in-memory API in fake-api.mjs: what a reseller paid, what of it is for which order,
// the void of one recorded by mistake, the use of what is left of them, and every figure worked out from them when it is read.

const METHODS = ["cash", "gcash", "maya", "bank_transfer", "cheque", "other"];
const MAX_AMOUNT = 9_999_999_999.99;
const BACK_DAYS = 365;
const MAX_LINES = 50;
const MAX_OPEN = 200;
const MAX_OF_ORDER = 50;
const cents = (pesos) => Math.round(pesos * 100);
const sum = (rows, of) => rows.reduce((all, row) => all + cents(of(row)), 0) / 100;
const less = (a, b) => (cents(a) - cents(b)) / 100;

/** What the API says of an amount, or null when it is one. */
function amountProblem(amount) {
  if (typeof amount !== "number") return "Enter an amount";
  if (amount <= 0) return "Use an amount above 0";
  if (amount > MAX_AMOUNT) return `Use at most ${MAX_AMOUNT}`;
  return Math.abs(amount * 100 - Math.round(amount * 100)) > 1e-6 ? "Use up to 2 decimal places" : null;
}

/** Payments over the fake's records: a business has them in `payments`, each with its lines and its void. */
export function fakePayments(db, { send, problem, field, pageOf, now, today, actor, isDate, body, orderView, ownerName }) {
  const all = () => db().payments;
  const orderOf = (id) => db().orders.find((o) => o.id === id);
  const counted = (payment, line) => payment.voided === null && orderOf(line.orderId).status !== "cancelled";
  const linesOn = (order) => all().flatMap((payment) => payment.lines.filter((line) => line.orderId === order.id && counted(payment, line)));
  const appliedOf = (payment) => sum(payment.lines.filter((line) => counted(payment, line)), (line) => line.amount);
  const unapplied = (payment) => (payment.voided ? 0 : less(payment.amount, appliedOf(payment)));

  /** What an order has paid, still owes, and how it stands. A mark of before counts as all of it. */
  function money(order) {
    const cancelled = order.status === "cancelled";
    const amountPaid = order.paid ? order.total : sum(linesOn(order), (line) => line.amount);
    const amountDue = cancelled ? 0 : less(order.total, amountPaid);
    const paymentStatus = cancelled || amountPaid === 0 ? "unpaid" : amountDue === 0 ? "paid" : "part_paid";
    return { paid: paymentStatus === "paid", amountPaid, amountDue, paymentStatus };
  }
  /** What a reseller's delivered orders owe, and what they paid that is for no order. */
  function account(resellerId) {
    const delivered = db().orders.filter((o) => o.resellerId === resellerId && o.status === "delivered");
    const paid = all().filter((payment) => payment.resellerId === resellerId);
    return { owed: sum(delivered, (o) => money(o).amountDue), credit: sum(paid, unapplied) };
  }

  function view(payment) {
    const { id, resellerId, amount, method, reference, note, paidOn, recordedAt, recordedByName, recordedByRole, voided, lines, online = false, onlineChannel = null } = payment;
    const allocations = lines.map((line) => ({ orderId: line.orderId, orderNumber: orderOf(line.orderId).number, amount: line.amount, counted: counted(payment, line), at: line.at, byName: line.byName ?? null, byRole: line.byRole ?? null }));
    return { id, resellerId, amount, method, reference, note, paidOn, recordedAt, recordedByName, recordedByRole, unapplied: unapplied(payment), allocations, voided, online, onlineChannel };
  }

  /** An opened order lists its newest payments. */
  function ofOrder(order) {
    const on = all().filter((payment) => payment.lines.some((line) => line.orderId === order.id)).reverse();
    return { payments: on.slice(0, MAX_OF_ORDER).map(view), morePayments: on.length > MAX_OF_ORDER };
  }

  /** What the API refuses of the lines as they are sent, and whether it did. */
  function linesRefused(res, { amount, allocations }) {
    if (!Array.isArray(allocations)) return field(res, "allocations", "must not be null"), true;
    if (allocations.length > MAX_LINES) return field(res, "allocations", `Use at most ${MAX_LINES} orders`), true;
    for (const [i, line] of allocations.entries()) {
      if (allocations.findIndex(({ orderId }) => orderId === line.orderId) < i) return field(res, `allocations[${i}].orderId`, "This order is already on another line"), true;
      const bad = amountProblem(line.amount);
      if (bad) return field(res, `allocations[${i}].amount`, bad), true;
    }
    return sum(allocations, (line) => line.amount) > amount && (field(res, "allocations", "The lines come to more than the payment"), true);
  }
  function refused(res, input) {
    const { amount, method, reference = "", note = "", paidOn, idempotencyKey } = input;
    const errors = {};
    if (amountProblem(amount)) errors.amount = amountProblem(amount);
    if (!METHODS.includes(method)) errors.method = "Use cash, gcash, maya, bank_transfer, cheque or other";
    if (reference.trim().length > 60) errors.reference = "Use at most 60 characters";
    if (note.trim().length > 200) errors.note = "Use at most 200 characters";
    if (!isDate(paidOn ?? "")) errors.paidOn = "Enter a day";
    if (!/^[0-9a-f-]{36}$/i.test(idempotencyKey ?? "")) errors.idempotencyKey = "must not be null";
    if (Object.keys(errors).length) return problem(res, 422, "Check the submitted fields", errors), true;
    return linesRefused(res, input);
  }
  /** Whether an order of the split cannot take what it is given. */
  function overtaken(res, resellerId, allocations) {
    for (const [i, { orderId, amount }] of allocations.entries()) {
      const order = orderOf(orderId);
      if (!order) return problem(res, 404, "Not found"), true;
      if (order.resellerId !== resellerId) return field(res, `allocations[${i}].orderId`, "This order is of another reseller"), true;
      if (order.status === "cancelled") return problem(res, 409, `Order ${order.number} is cancelled`), true;
      if (order.paid) return problem(res, 409, `Order ${order.number} is marked paid`), true;
      const { amountDue } = money(order);
      if (amount > amountDue) return problem(res, 409, `Order ${order.number} has ${amountDue.toFixed(2)} left to pay`), true;
    }
    return false;
  }
  function dayRefused(res, paidOn) {
    const earliest = new Date(Date.parse(`${today()}T00:00:00Z`) - BACK_DAYS * 86_400_000).toISOString().slice(0, 10);
    if (paidOn > today()) return field(res, "paidOn", "Use today or an earlier day"), true;
    return paidOn < earliest && (field(res, "paidOn", `Use a day of the last ${BACK_DAYS}`), true);
  }

  function record(res, resellerId, input) {
    if (refused(res, input)) return undefined;
    const { amount, method, reference = "", note = "", paidOn, allocations } = input;
    const split = [...allocations].sort((a, b) => a.orderId - b.orderId).map(({ orderId, amount: part }) => [orderId, part]);
    const asked = JSON.stringify([resellerId, amount, method, reference.trim(), paidOn, split]);
    const spent = all().find((payment) => payment.key === input.idempotencyKey);
    if (spent) return spent.asked === asked ? send(res, 200, view(spent)) : problem(res, 409, "Idempotency key already used");
    if (dayRefused(res, paidOn) || overtaken(res, resellerId, allocations)) return undefined;
    const { actorName: recordedByName, actorRole: recordedByRole } = actor();
    const recordedAt = now();
    const lines = allocations.map(({ orderId, amount: part }) => ({ orderId, amount: part, at: recordedAt }));
    // Its own count, far from the orders' numbers: an id that is shown is seen.
    const payment = { id: 770_001 + all().length, resellerId, amount, method, reference: reference.trim(), note: note.trim(), paidOn, recordedAt, recordedByName, recordedByRole, voided: null, lines, key: input.idempotencyKey, asked };
    all().push(payment);
    return send(res, 201, view(payment));
  }

  /** One that came online is for its order as far as it still owes, and the owner's account of it is the record's. */
  function cameOnline(order, { amount, channel }) {
    const recordedAt = now();
    const part = Math.min(amount, money(order).amountDue);
    const lines = part > 0 ? [{ orderId: order.id, amount: part, at: recordedAt }] : [];
    all().push({ id: 770_001 + all().length, resellerId: order.resellerId, amount, method: "other", reference: "", note: "", paidOn: today(), recordedAt, recordedByName: ownerName, recordedByRole: "owner", voided: null, lines, online: true, onlineChannel: channel });
  }

  function voidIt(res, id, input) {
    const payment = all().find((each) => each.id === id);
    if (!payment) return problem(res, 404, "Not found");
    const reason = typeof input?.reason === "string" ? input.reason.trim() : "";
    if (!reason) return field(res, "reason", "Enter a reason");
    if (reason.length > 200) return field(res, "reason", "Use at most 200 characters");
    // Voided again, it keeps its first reason.
    payment.voided ??= { reason, at: now(), byName: actor().actorName };
    return send(res, 200, view(payment));
  }

  /** Puts what is left of the reseller's payments on an order: the earliest day paid first, a line for each payment. */
  function putCredit(res, orderId, input) {
    const order = orderOf(orderId);
    if (!order) return problem(res, 404, "Not found");
    const key = input?.idempotencyKey ?? "";
    if (!/^[0-9a-f-]{36}$/i.test(key)) return field(res, "idempotencyKey", "must not be null");
    const spent = all().flatMap(({ lines }) => lines.filter((line) => line.creditKey === key));
    if (spent.some((line) => line.orderId === orderId)) return send(res, 200, orderView(order));
    if (spent.length) return problem(res, 409, "Idempotency key already used");
    if (order.status === "cancelled") return problem(res, 409, `Order ${order.number} is cancelled`);
    if (order.paid) return problem(res, 409, `Order ${order.number} is marked paid`);
    let due = money(order).amountDue;
    if (due === 0) return problem(res, 409, `Order ${order.number} has nothing left to pay`);
    const left = all()
      .filter((payment) => payment.resellerId === order.resellerId && unapplied(payment) > 0)
      .sort((a, b) => a.paidOn.localeCompare(b.paidOn) || a.id - b.id);
    if (left.length === 0) return problem(res, 409, "This reseller has no credit");
    const { actorName: byName, actorRole: byRole } = actor();
    for (const payment of left) {
      const amount = Math.min(due, unapplied(payment));
      if (amount > 0) payment.lines.push({ orderId, amount, at: now(), byName, byRole, creditKey: key });
      due = less(due, amount);
    }
    return send(res, 201, orderView(order));
  }

  /** The orders that owe, delivered or not, by delivery date then number. */
  function receivable(resellerId) {
    const owing = db()
      .orders.filter((o) => o.resellerId === resellerId && money(o).amountDue > 0)
      .sort((a, b) => a.deliveryDate.localeCompare(b.deliveryDate) || a.number - b.number);
    const orders = owing.slice(0, MAX_OPEN).map((o) => {
      const { amountPaid, amountDue } = money(o);
      return { id: o.id, number: o.number, deliveryDate: o.deliveryDate, status: o.status, total: o.total, amountPaid, amountDue };
    });
    return { resellerId, ...account(resellerId), orders, moreOrders: owing.length > MAX_OPEN };
  }

  /** What a statement says of them: those of its days, without voided ones, and how the reseller stands now. */
  function onStatement(resellerId, { from, to }) {
    const payments = all()
      .filter((payment) => payment.resellerId === resellerId && !payment.voided && payment.paidOn >= from && payment.paidOn <= to)
      .sort((a, b) => a.paidOn.localeCompare(b.paidOn) || a.id - b.id)
      .map(({ paidOn, method, reference, amount }) => ({ paidOn, method, reference, amount }));
    return { payments, ...account(resellerId) };
  }

  /** The newest first. */
  const PAYMENT_LIST = {
    tag: "y",
    parts: 1,
    key: (payment) => [payment.id],
    fromParts: ([id]) => (Number.isInteger(id) && id >= 1 ? [id] : null),
    compare: (a, b) => b[0] - a[0],
    view,
  };

  const PATHS = /^\/(?:resellers\/(\d+)\/(payments|receivable)|payments\/(\d+)\/void|orders\/(\d+)\/credit)$/;
  return {
    money,
    account,
    ofOrder,
    onStatement,
    cameOnline,
    owns: (path) => PATHS.test(path),
    async answer(req, res, url, path) {
      const [, reseller, what, payment, order] = PATHS.exec(path);
      // An API of before payments has none of these paths.
      if (db().legacy) return problem(res, 404, "Not found");
      if (payment) return voidIt(res, Number(payment), await body(req));
      if (order) return putCredit(res, Number(order), await body(req));
      const resellerId = Number(reseller);
      if (!db().resellers.some((r) => r.id === resellerId)) return problem(res, 404, "Not found");
      if (what === "receivable") return send(res, 200, receivable(resellerId));
      return req.method === "POST" ? record(res, resellerId, await body(req)) : pageOf(res, url, all().filter((each) => each.resellerId === resellerId), PAYMENT_LIST);
    },
  };
}
