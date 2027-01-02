// An in-memory stand-in for the county API, for the end-to-end tests only. It follows
// api/contract/openapi.yaml closely enough to drive every screen; it is not the API's rules.
// Owner calls need any bearer token: the dashboard's Google sign-in cannot run in a test.
import { randomBytes } from "node:crypto";
import { createServer } from "node:http";
import { fakeBranches, oneBranch } from "./fake-branches.mjs";
import { fakeNotifications, noNotifications } from "./fake-notifications.mjs";
import { fakeOnlinePayments, noOnline } from "./fake-online-payments.mjs";
import { fakePayments } from "./fake-payments.mjs";
import { fakeProduction } from "./fake-production.mjs";
import { fakePurchasing } from "./fake-purchasing.mjs";
import { fakeRecipes } from "./fake-recipes.mjs";
import { fakeSms, noSms } from "./fake-sms.mjs";
import { fakeStock, noStock } from "./fake-stock.mjs";

const port = Number(process.env.FAKE_API_PORT ?? 3199);
let db;

function reset() {
  // The three units every business starts with; `code` is what an API from before units names them by.
  const units = [
    { id: 1, code: "kg", name: "kg", fractional: true, active: true },
    { id: 2, code: "pack", name: "pack", fractional: false, active: true },
    { id: 3, code: "pc", name: "pc", fractional: false, active: true },
  ];
  db = { tenant: null, units, products: [], tiers: [], tierPrices: new Map(), resellers: [], orders: [], quotes: [], reports: [], staff: [], invitations: [], open: [], audit: [], branches: oneBranch(), nextId: 1, nextSellingUnit: 1, nextVariant: 1000, nextNumber: 1, nextQuote: 1, keys: new Map(), imports: new Map(), stock: noStock(), recipes: new Map(), runs: [], suppliers: [], purchases: [], payments: [], online: noOnline(), notifications: noNotifications(), sms: noSms() };
}
reset();

const now = () => new Date().toISOString();
const token = () => randomBytes(16).toString("base64url");
// A link works for 90 days after it is issued (ADR 0018).
const linkExpiry = () => new Date(Date.now() + 90 * 86_400_000).toISOString();
// The reseller behind a usable link: a blocked or expired link is the same 404 as an unknown one.
const liveReseller = (t) => db.resellers.find((r) => r.token === t && r.status !== "blocked" && Date.parse(r.linkExpiresAt) > Date.now());

/** The instant the fake reads as now: a test can pin it until the next reset. */
const clockNow = () => db.pinnedNow ?? Date.now();

/**
 * Tomorrow in Manila, then the next delivery day that is not a day without delivery. A reseller's own
 * days limit their branch's; with none in common they follow the branch's (plans PI7 and PI15). No cut-off
 * logic: good enough for a fake. A test can pin the clock it reads.
 */
function deliveryDate(days, blackouts, reseller = null) {
  const own = (reseller?.deliveryDays ?? []).filter((day) => days.includes(day));
  const effective = own.length ? own : days;
  const manila = new Date(clockNow() + 8 * 3600_000);
  for (let i = 1; i <= 7 * (blackouts.length + 1) + 1; i += 1) {
    const d = new Date(Date.UTC(manila.getUTCFullYear(), manila.getUTCMonth(), manila.getUTCDate() + i));
    const iso = d.getUTCDay() === 0 ? 7 : d.getUTCDay();
    const date = d.toISOString().slice(0, 10);
    if (effective.includes(iso) && !blackouts.some((b) => b.date === date)) return date;
  }
}
/** A reseller as an API from before the delivery calendar sends it: with no days, at no branch and with no texts. */
const withoutDays = (r) => Object.fromEntries(Object.entries(r).filter(([key]) => !["deliveryDays", "branchId", "sms"].includes(key)));
/** The delivery date of an order this reseller places now. */
const calendarFor = (reseller) => branches.calendarOf(branches.byId(reseller.branchId));
const dateFor = (reseller) => {
  const { deliveryDays, blackouts } = calendarFor(reseller);
  return deliveryDate(deliveryDays, blackouts, reseller);
};
/** Today's weekday in Manila, 1 Monday to 7 Sunday. */
const manilaWeekday = () => {
  const day = new Date(clockNow() + 8 * 3600_000).getUTCDay();
  return day === 0 ? 7 : day;
};
/** The cut-off that applies today at a branch: the weekday's own, else this one (`16:00` or `16:00:00`). */
const cutoffToday = ({ cutoffs }, cutoff) => cutoffs[manilaWeekday()] ?? `${cutoff.slice(0, 5)}:00`;

function send(res, status, body) {
  res.writeHead(status, { "content-type": status >= 400 ? "application/problem+json" : "application/json" });
  res.end(body === undefined ? "" : JSON.stringify(body));
}
const problem = (res, status, detail, errors = {}) => send(res, status, { type: "about:blank", status, detail, errors });
const field = (res, path, message) => problem(res, 422, "Check the submitted fields", { [path]: message });
const OWNER_NAME = "E2E";
const STAFF_NAME = "Ramon Cruz";
/** The API's form for an invitation's address (InvitationRules): plain ASCII, a dotted domain, 254 in all. */
const ADDRESS = /^[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+$/;
const MAX_PEOPLE = 50;
const INVITATION_DAYS = 7;
const invitationExpiry = () => new Date(Date.now() + INVITATION_DAYS * 86_400_000).toISOString();

/** The operations the API answers a staff member with 403 (ADR 0022). */
const OWNER_ONLY = [
  ["GET", /^\/settings\/online-payments$/],
  ["PUT", /^\/settings\/online-payments$/],
  ["DELETE", /^\/settings\/online-payments$/],
  ["GET", /^\/settings\/sms$/],
  ["PUT", /^\/settings\/sms$/],
  ["DELETE", /^\/settings\/sms$/],
  ["GET", /^\/sms-messages$/],
  ["GET", /^\/units$/],
  ["POST", /^\/units$/],
  ["PUT", /^\/units\/\d+$/],
  ["POST", /^\/products$/],
  ["POST", /^\/products\/not-for-sale$/],
  ["POST", /^\/imports\/(products|resellers)$/],
  ["PUT", /^\/products\/\d+$/],
  ["POST", /^\/products\/\d+\/variants$/],
  ["PUT", /^\/products\/\d+\/variants\/\d+$/],
  ["PUT", /^\/products\/\d+\/variants\/\d+\/recipe$/],
  ["DELETE", /^\/products\/\d+\/variants\/\d+\/recipe$/],
  ["POST", /^\/products\/\d+\/(stock|lot)-tracking\/(start|stop)$/],
  ["PUT", /^\/stock\/\d+\/reorder-point$/],
  ["PUT", /^\/lots\/\d+$/],
  ["POST", /^\/products\/\d+\/selling-units$/],
  ["PUT", /^\/products\/\d+\/selling-units\/\d+$/],
  ["PUT", /^\/products\/\d+\/selling-units\/\d+\/tier-prices\/\d+$/],
  ["DELETE", /^\/products\/\d+\/selling-units\/\d+\/tier-prices\/\d+$/],
  ["POST", /^\/price-tiers$/],
  ["PUT", /^\/price-tiers\/\d+$/],
  ["GET", /^\/price-tiers\/\d+\/prices$/],
  ["PUT", /^\/resellers\/\d+\/price-tier$/],
  ["PUT", /^\/resellers\/\d+$/],
  ["POST", /^\/resellers\/\d+\/(block|unblock)$/],
  ["POST", /^\/resellers\/\d+\/sms\/start$/],
  ["PUT", /^\/settings$/],
  ["PUT", /^\/settings\/order-window$/],
  ["POST", /^\/branches$/],
  ["PUT", /^\/branches\/\d+$/],
  ["POST", /^\/branches\/\d+\/close$/],
  ["PUT", /^\/resellers\/\d+\/branch$/],
  ["GET", /^\/staff$/],
  ["POST", /^\/staff\/invitations$/],
  ["DELETE", /^\/staff\/invitations\/\d+$/],
  ["DELETE", /^\/staff\/\d+$/],
  ["GET", /^\/audit-log$/],
  ["GET", /^\/settings\/delivery-calendar$/],
  ["PUT", /^\/settings\/delivery-calendar\/cutoffs$/],
  ["PUT", /^\/settings\/delivery-calendar\/blackouts\/[^/]+$/],
  ["DELETE", /^\/settings\/delivery-calendar\/blackouts\/[^/]+$/],
  ["PUT", /^\/resellers\/\d+\/delivery-days$/],
  ["GET", /^\/exports\/[^/]+$/],
  ["GET", /^\/resellers\/\d+\/statement$/],
  ["POST", /^\/payments\/\d+\/void$/],
  ["GET", /^\/suppliers$/],
  ["POST", /^\/suppliers$/],
  ["PUT", /^\/suppliers\/\d+$/],
  ["GET", /^\/suppliers\/\d+\/last-lines$/],
  ["GET", /^\/purchase-orders(\/\d+)?$/],
  ["POST", /^\/purchase-orders$/],
  ["PUT", /^\/purchase-orders\/\d+$/],
  ["POST", /^\/purchase-orders\/\d+\/(order|close|cancel)$/],
];

/** Price times quantity in centavos, rounded half up, from integers so floats cannot drift. */
const lineTotal = (price, quantity) => Math.floor((Math.round(price * 100) * Math.round(quantity * 1000) + 500) / 1000) / 100;
const sumTotals = (lines) => lines.reduce((cents, l) => cents + Math.round(l.total * 100), 0) / 100;
/** Up to three decimals, above 0 and at most 9999, whole unless the unit ordered takes fractions. */
function quantityProblem(product, sold, quantity) {
  if (typeof quantity !== "number" || !(quantity > 0) || quantity > 9999) return "Enter a quantity from 0.001 to 9999";
  if (Math.abs(quantity * 1000 - Math.round(quantity * 1000)) > 1e-6) return "Use up to three decimals";
  const unit = unitOf(sold);
  if (!unit.fractional && !Number.isInteger(quantity)) return `${named(product, sold)} is sold by the ${unit.name}, so enter a whole number`;
  if (lineTotal(sold.price, quantity) < 0.01) return "A line must come to at least 0.01";
  return null;
}

// What a product is sold by (plans PI9 and PI10): of each of its variants the base unit first, which
// contains 1, then the bigger ones. Their ids have a counter of their own, so that they are product
// ids too: a client that takes one for the other is caught.
const unitOf = (sold) => db.units.find((u) => u.id === sold.unitId);
const productOf = (sold) => db.products.find((p) => p.sellingUnits.includes(sold));
const variantOf = (sold) => productOf(sold).variants.find((v) => v.id === sold.variantId);
const basesOf = (product) => product.sellingUnits.filter((s) => s.contains === 1);
/** What a refusal calls a variant: "Longganisa 500 g". */
const named = (product, sold) => [product.name, variantOf(sold).label].filter(Boolean).join(" ");
/** A variant and what it is sold by can each be retired. */
const orderable = (sold) => sold.active && variantOf(sold).active;
/** The variant of a selling unit as the views carry it. */
const variantFields = (sold) => ({ variantId: sold.variantId, variantLabel: variantOf(sold).label });
const sellingUnitView = (s) => ({ id: s.id, ...variantFields(s), unitId: s.unitId, unit: unitOf(s).name, fractional: unitOf(s).fractional, contains: s.contains, price: s.price, active: s.active });
/** Adds one to a product, in the API's order: by variant, its base unit first, then as added. */
function sellBy(product, sold) {
  product.sellingUnits.push(sold);
  product.sellingUnits.sort((a, b) => a.variantId - b.variantId || Number(b.contains === 1) - Number(a.contains === 1) || a.id - b.id);
}
const newSellingUnit = (variantId, unitId, contains, price) => ({ id: db.nextSellingUnit++, variantId, unitId, contains, price, active: true });
/** Whether a unit never had a price: it is kept at 0 and off sale until it gets one. */
const unpriced = (sold) => sold.price === 0;
const sellingUnitAt = (productId, id) => db.products.find((p) => p.id === Number(productId))?.sellingUnits.find((s) => s.id === Number(id));

/** The product and the selling unit a line names, or null once its refusal is sent: each item once. */
function itemOf(res, line, i, before) {
  const at = `lines[${i}].sellingUnitId`;
  if (line.sellingUnitId === undefined) return field(res, at, "must not be null"), null;
  const product = db.products.find((p) => p.sellingUnits.some((s) => s.id === line.sellingUnitId));
  if (!product) return problem(res, 404, "Not found"), null;
  const sold = product.sellingUnits.find((s) => s.id === line.sellingUnitId);
  // A unit that never had a price is as unknown as one that is not there (plan PI13).
  if (unpriced(sold)) return problem(res, 404, "Not found"), null;
  if (before.some((l) => l.sellingUnitId === sold.id)) return field(res, at, "This item is already on another line"), null;
  if (!product.active || !orderable(sold)) {
    const what = !product.active ? product.name : variantOf(sold).active ? `${named(product, sold)} by the ${unitOf(sold).name}` : named(product, sold);
    return field(res, at, `${what} is no longer available`), null;
  }
  return { product, sold };
}
/** The lines of an order or a quote, priced for the reseller, or null once a refusal is sent. */
function pricedLines(res, input, reseller) {
  const lines = [];
  for (const [i, line] of input.lines.entries()) {
    const item = itemOf(res, line, i, lines);
    if (!item) return null;
    const { product, sold } = item;
    const bad = quantityProblem(product, sold, line.quantity);
    if (bad) return field(res, `lines[${i}].quantity`, bad), null;
    const { name: unit, fractional } = unitOf(sold);
    const price = priceFor(reseller, sold);
    lines.push({ sellingUnitId: sold.id, productId: product.id, productName: product.name, ...variantFields(sold), unit, fractional, quantity: line.quantity, price, total: lineTotal(price, line.quantity), contains: sold.contains, baseUnit: product.unit });
  }
  return lines;
}
/** A line as the API sends it: its variant, what it contains and the base unit are kept for the counts and the files. */
function lineView(line) {
  const view = { ...line };
  delete view.variantId;
  delete view.contains;
  delete view.baseUnit;
  return view;
}
/** What a line comes to in the product's base unit. */
const baseQuantity = (l) => l.quantity * l.contains;
const threeDecimals = (n) => Math.round(n * 1000) / 1000;
const minutesOf = (clock) => Number(clock.slice(0, 2)) * 60 + Number(clock.slice(3, 5));

/**
 * Whether ordering is open at the fake's now, in Manila time, and when it next opens or closes
 * today: the API's OrderWindow rule. Closed on a restricted weekday; with hours, open from the
 * start up to but not including the end.
 */
function orderWindow() {
  const { orderWindowStart: from, orderWindowEnd: to, restrictedDays } = db.tenant;
  const start = from === null ? null : minutesOf(from);
  const end = to === null ? null : minutesOf(to);
  const manila = new Date(clockNow() + 8 * 3600_000);
  const day = manila.getUTCDay() === 0 ? 7 : manila.getUTCDay();
  const minutes = manila.getUTCHours() * 60 + manila.getUTCMinutes() + manila.getUTCSeconds() / 60;
  const midnight = Date.UTC(manila.getUTCFullYear(), manila.getUTCMonth(), manila.getUTCDate()) - 8 * 3600_000;
  const at = (days, mins) => new Date(midnight + days * 86_400_000 + mins * 60_000).toISOString().replace(".000Z", "Z");
  if (!restrictedDays.includes(day)) {
    if (start === null) return { open: true, opensAt: null, closesAt: null };
    if (minutes < start) return { open: false, opensAt: at(0, start), closesAt: null };
    if (minutes < end) return { open: true, opensAt: null, closesAt: at(0, end) };
  }
  let ahead = 1;
  while (restrictedDays.includes(((day - 1 + ahead) % 7) + 1)) ahead += 1;
  return { open: false, opensAt: at(ahead, start ?? 0), closesAt: null };
}

/** The API's rules for the ordering hours and closed days. Answers the refusal itself and returns null, or returns the checked window. */
function checkedWindow(res, input) {
  const time = /^([01]\d|2[0-3]):[0-5]\d$/;
  for (const key of ["start", "end"]) {
    if (input?.[key] != null && !time.test(input[key])) return field(res, key, "Enter a time such as 08:00"), null;
  }
  if ((input?.start == null) !== (input?.end == null)) {
    return field(res, input.start == null ? "start" : "end", "Enter both a start and an end time, or neither"), null;
  }
  if (input.start != null && input.end.slice(0, 5) <= input.start.slice(0, 5)) return field(res, "end", "Use an end time after the start time"), null;
  const days = input.restrictedDays;
  if (!Array.isArray(days) || days.some((d) => !Number.isInteger(d) || d < 1 || d > 7)) return field(res, "restrictedDays", "Enter days from 1 to 7"), null;
  if (new Set(days).size >= 7) return field(res, "restrictedDays", "Leave at least one day open"), null;
  return {
    orderWindowStart: input.start == null ? null : `${input.start.slice(0, 5)}:00`,
    orderWindowEnd: input.end == null ? null : `${input.end.slice(0, 5)}:00`,
    restrictedDays: [...new Set(days)].sort((a, b) => a - b),
  };
}

/**
 * What a reseller has ordered of a product for a delivery date, without cancelled orders: the
 * tally the API's minimum-order gate and the price list read (PD9), in its base unit.
 */
const orderedFor = (reseller, date, productId) =>
  threeDecimals(
    db.orders
      .filter((o) => o.resellerId === reseller.id && o.deliveryDate === date && o.status !== "cancelled")
      .flatMap((o) => o.lines)
      .filter((l) => l.productId === productId)
      .reduce((sum, l) => sum + baseQuantity(l), 0),
  );
const resellerName = (o) => db.resellers.find((r) => r.id === o.resellerId)?.name;

/**
 * The history as the viewer sees it: the owner sees the owner's display name (the one /me
 * returns); a reseller's link sees the business name instead, as the API does.
 */
function events(o, viewer) {
  return (o.events ?? []).map(({ actor, role, ...event }) => ({
    ...event,
    actorType: actor,
    actorName: actor === "reseller" ? resellerName(o) : viewer !== "owner" ? db.tenant.name : role === "staff" ? STAFF_NAME : OWNER_NAME,
    // An API from before staff sends no role; a link never sees one.
    ...(db.legacy ? {} : { actorRole: viewer === "owner" ? role : null }),
  }));
}
function orderView(o, viewer = "owner") {
  const view = { ...o, resellerName: resellerName(o), lines: o.lines.map(lineView), events: events(o, viewer) };
  // A reseller is told of no branch, and that an order is paid but of no payment.
  if (viewer !== "owner") {
    delete view.branchId;
    return { ...view, paid: payments.money(o).paid };
  }
  return db.legacy ? view : { ...view, ...payments.money(o), ...payments.ofOrder(o), ...onlinePayments.ofOrder(o) };
}
function summary(o) {
  const { id, number, branchId, resellerId, placedAt, deliveryDate, status, total, paid, note } = o;
  const items = o.lines.map(({ productName, variantLabel, unit, quantity }) => ({ productName, variantLabel, unit, quantity }));
  return { id, number, branchId, resellerId, resellerName: resellerName(o), placedAt, deliveryDate, status, total, paid, note, ...(db.legacy ? {} : payments.money(o)), items };
}

function transition(o, target, actor, paid) {
  const allowed = {
    placed: actor === "owner" ? ["confirmed", "cancelled"] : ["cancelled"],
    confirmed: actor === "owner" ? ["delivered", "cancelled"] : [],
  };
  const from = o.status;
  const role = actor === "owner" ? (db.role === "staff" ? "staff" : "owner") : null;
  const record = () => (o.events ??= []).push({ at: now(), fromStatus: from, toStatus: o.status, paid: o.paid, actor, role });
  if (target === "paid") {
    if (o.status !== "delivered" || o.paid) return false;
    o.paid = true;
    o.paidAt = now();
    record();
    return true;
  }
  if (!(allowed[o.status] ?? []).includes(target)) return false;
  o.status = target;
  o[`${target}At`] = now();
  if (target === "delivered") {
    o.paid = paid;
    o.paidAt = paid ? now() : null;
    stock.delivered(o);
  }
  record();
  return true;
}

const manilaToday = () => new Date(clockNow() + 8 * 3600_000).toISOString().slice(0, 10);
/** Expiry is read, not stored: a sent quote past its last day is expired. */
/** Whether the text is a day of the calendar, `YYYY-MM-DD`. */
const isDate = (text) => {
  const at = /^\d{4}-\d{2}-\d{2}$/.test(text) ? Date.parse(`${text}T00:00:00Z`) : NaN;
  return !Number.isNaN(at) && new Date(at).toISOString().slice(0, 10) === text;
};
/** Two years after a date, on the last day of the month when that day does not exist, as the API counts. */
const twoYearsAfter = (date) => {
  const [year, month, day] = date.split("-").map(Number);
  const last = new Date(Date.UTC(year + 2, month, 0)).getUTCDate();
  return new Date(Date.UTC(year + 2, month - 1, Math.min(day, last))).toISOString().slice(0, 10);
};
/** The calendar as the owner reads it: cut-offs by weekday, days without delivery from today on with their open orders. */
const calendarView = ({ id, cutoffs, blackouts }) => ({
  cutoffs: Object.entries(cutoffs)
    .map(([day, cutoff]) => ({ day: Number(day), cutoff }))
    .sort((a, b) => a.day - b.day),
  blackouts: blackouts
    .filter((b) => b.date >= manilaToday())
    .sort((a, b) => (a.date < b.date ? -1 : 1))
    .map((b) => ({ ...b, openOrders: db.orders.filter((o) => o.branchId === id && o.deliveryDate === b.date && (o.status === "placed" || o.status === "confirmed")).length })),
});
const quoteStatus = (q) => (q.status === "sent" && manilaToday() > q.expiresOn ? "expired" : q.status);
function quoteSummary(q) {
  const { id, number, resellerId, createdAt, deliveryDate, expiresOn, total } = q;
  return { id, number, resellerId, resellerName: resellerName(q), createdAt, deliveryDate, expiresOn, status: quoteStatus(q), total };
}
const quoteView = (q) => ({ ...q, ...quoteSummary(q), lines: q.lines.map(lineView) });

/**
 * Short-delivery reports, with the API's rules: delivered orders only, one report per order,
 * only lines that differ, the other party resolves, and a shortfall in centavos rounded half up
 * with its sign kept, from integers so floats cannot drift.
 */
const shortfall = (price, ordered, received) => {
  const diff = Math.round(ordered * 1000) - Math.round(received * 1000);
  const cents = Math.floor((Math.abs(diff) * Math.round(price * 100) + 500) / 1000);
  return (diff < 0 ? -cents : cents) / 100;
};
const reportFor = (o) => db.reports.find((r) => r.orderId === o.id);
function reportView(r) {
  const o = db.orders.find((y) => y.id === r.orderId);
  const rest = { ...r };
  delete rest.key;
  return { ...rest, orderNumber: o.number, lines: r.lines.map(lineView) };
}
function reportSummary(r) {
  const o = db.orders.find((y) => y.id === r.orderId);
  const { id, orderId, filedBy, status, shortfallTotal, filedAt } = r;
  return { id, orderId, orderNumber: o.number, resellerId: o.resellerId, resellerName: resellerName(o), filedBy, status, shortfallTotal, filedAt };
}
function fileReport(res, o, filedBy, input) {
  if (!/^[0-9a-f-]{36}$/i.test(input?.idempotencyKey ?? "")) return field(res, "idempotencyKey", "Enter a valid key");
  if (!Array.isArray(input.lines) || input.lines.length < 1 || input.lines.length > 50) return field(res, "lines", "Report 1 to 50 products");
  if ((input.note ?? "").length > 500) return field(res, "note", "Use 500 characters or fewer");
  const seen = db.reports.find((r) => r.key === input.idempotencyKey);
  if (seen) {
    if (seen.orderId === o.id && seen.filedBy === filedBy) return send(res, 200, reportView(seen));
    return problem(res, 409, "Idempotency key already used");
  }
  if (o.status !== "delivered") return problem(res, 409, `Order is now ${o.status}`);
  if (reportFor(o)) return problem(res, 409, "This order already has a report");
  const lines = [];
  for (const [i, line] of input.lines.entries()) {
    if (line.sellingUnitId === undefined) return field(res, `lines[${i}].sellingUnitId`, "must not be null");
    const ordered = o.lines.find((l) => l.sellingUnitId === line.sellingUnitId);
    if (!ordered) return field(res, `lines[${i}].sellingUnitId`, "This item is not on the order");
    if (lines.some((l) => l.sellingUnitId === ordered.sellingUnitId)) return field(res, `lines[${i}].sellingUnitId`, "This item is already on another line");
    const received = line.receivedQuantity;
    const path = `lines[${i}].receivedQuantity`;
    if (typeof received !== "number" || !(received >= 0) || received > 9999) return field(res, path, "Enter a quantity from 0 to 9999");
    if (Math.abs(received * 1000 - Math.round(received * 1000)) > 1e-6) return field(res, path, "Use up to three decimals");
    if (!ordered.fractional && !Number.isInteger(received)) return field(res, path, `${[ordered.productName, ordered.variantLabel].filter(Boolean).join(" ")} is sold by the ${ordered.unit}, so enter a whole number`);
    if (received === ordered.quantity) return field(res, path, "Received quantity matches what was ordered");
    lines.push({
      sellingUnitId: ordered.sellingUnitId,
      productId: ordered.productId,
      productName: ordered.productName,
      variantLabel: ordered.variantLabel,
      unit: ordered.unit,
      fractional: ordered.fractional,
      orderedQuantity: ordered.quantity,
      receivedQuantity: received,
      price: ordered.price,
      shortfallTotal: shortfall(ordered.price, ordered.quantity, received),
    });
  }
  const report = {
    id: db.nextId++,
    orderId: o.id,
    filedBy,
    filedAt: now(),
    status: "open",
    note: input.note ?? "",
    resolutionNote: "",
    resolvedBy: null,
    resolvedAt: null,
    shortfallTotal: sumTotals(lines.map((l) => ({ total: l.shortfallTotal }))),
    lines,
    key: input.idempotencyKey,
  };
  db.reports.push(report);
  if (filedBy === "reseller") notifications.add("discrepancy_reported", { order: o });
  return send(res, 201, reportView(report));
}
async function resolveReport(req, res, o, viewer, action) {
  // Like the API, a resolve is a JSON request even when it has no note.
  if (!/^application\/json/.test(req.headers["content-type"] ?? "")) return problem(res, 415, "Unsupported Media Type");
  const input = (await body(req)) ?? {};
  const report = reportFor(o);
  if (!report) return problem(res, 404, "Not found");
  if ((input.note ?? "").length > 500) return field(res, "note", "Use 500 characters or fewer");
  if (report.filedBy === viewer) return problem(res, 409, "Only the other party can resolve this report");
  if (report.status !== "open") return problem(res, 409, `This report is now ${report.status}`);
  Object.assign(report, { status: action === "approve" ? "approved" : "declined", resolvedBy: viewer, resolvedAt: now(), resolutionNote: input.note ?? "" });
  return send(res, 200, reportView(report));
}

/**
 * The API's rules for a tier's name: 1 to 80 characters, and one active tier per name, ignoring
 * case. Answers the refusal itself and returns null, or returns the name and whether it is active.
 */
function checkedTier(res, input, current) {
  const name = typeof input?.name === "string" ? input.name.trim() : "";
  if (!name) return field(res, "name", "must not be blank"), null;
  if (name.length > 80) return field(res, "name", "size must be between 0 and 80"), null;
  const active = input.active ?? current?.active ?? true;
  const taken = db.tiers.some((t) => t !== current && t.active && t.name.toLowerCase() === name.toLowerCase());
  if (active && taken) return problem(res, 409, "A record with those details already exists"), null;
  return { name, active };
}
/** Active tiers first, then by id, as the API lists them. */
const tierViews = () => [...db.tiers].sort((a, b) => Number(b.active) - Number(a.active) || a.id - b.id).map(({ id, name, active }) => ({ id, name, active }));

const tierPriceOf = (sold, tierId) => db.tierPrices.get(`${sold.id}:${tierId}`);
/** What a reseller pays for a unit of a product: the price on their tier if it has one, else its own. */
const priceFor = (reseller, sold) => tierPriceOf(sold, reseller.priceTierId) ?? sold.price;
/** The two prices of a unit of a product on a tier. */
const tierPriceView = (s, tier) => ({ ...(db.legacy ? {} : { sellingUnitId: s.id }), unit: unitOf(s).name, basePrice: s.price, tierPrice: tierPriceOf(s, tier.id) ?? null });
/** Sets or clears the price of a unit of a product on a tier. */
async function putTierPrice(req, res, sold, tier) {
  if (!sold || !tier) return problem(res, 404, "Not found");
  const key = `${sold.id}:${tier.id}`;
  if (req.method === "DELETE") return db.tierPrices.delete(key), send(res, 204);
  const { price } = (await body(req)) ?? {};
  const bad = priceProblem(price);
  if (bad) return field(res, "price", bad);
  if (unpriced(sold)) return problem(res, 409, "Give this unit a price first");
  db.tierPrices.set(key, price);
  return send(res, 200, tierPricesView(tier));
}
const priceProblem = (price) =>
  typeof price !== "number" || !(price > 0)
    ? "must be greater than 0"
    : price >= 1e10 || Math.abs(price * 100 - Math.round(price * 100)) > 1e-6
      ? "numeric value out of bounds (<10 digits>.<2 digits> expected)"
      : null;

/** A tier's prices beside the base prices, active products first, a row for each variant, as the API answers. */
const tierPricesView = (tier) => ({
  id: tier.id,
  name: tier.name,
  active: tier.active,
  products: [...db.products]
    .sort((a, b) => Number(b.active) - Number(a.active) || a.id - b.id)
    .flatMap((p) =>
      basesOf(p).map((base) => {
        const bigger = p.sellingUnits.filter((s) => s.variantId === base.variantId && s !== base);
        return {
          productId: p.id,
          productName: p.name,
          ...(db.legacy ? {} : variantFields(base)),
          ...tierPriceView(base, tier),
          ...(db.legacy ? {} : { sellingUnits: bigger.map((s) => ({ ...tierPriceView(s, tier), contains: s.contains })) }),
        };
      }),
    ),
});

// Lists answer one page, {items, nextCursor}, as the API does (plan PI4): ordered by the list's own
// order, narrowed by q (a case-insensitive substring of the name), cut at limit rows after the cursor.
// A cursor is base64url of the JSON array [tag, ...key] and means a position in that order only.
const cursorOf = (tag, key) => Buffer.from(JSON.stringify([tag, ...key])).toString("base64url");
function readCursor(text, list) {
  try {
    const parts = JSON.parse(Buffer.from(text, "base64url").toString("utf8"));
    return Array.isArray(parts) && parts[0] === list.tag && parts.length === list.parts + 1 ? list.fromParts(parts.slice(1)) : null;
  } catch {
    return null;
  }
}
/** Answers the page itself and returns, whether it is a page or a refusal. */
function pageOf(res, url, rows, list) {
  // An API from before paging: the whole list, in its old order, and limit, after and q ignored.
  if (db.legacy) return send(res, 200, [...rows].sort(list.legacy).map(list.legacyView ?? list.view ?? ((r) => r)));
  const limitText = url.searchParams.get("limit");
  const afterText = url.searchParams.get("after");
  const q = url.searchParams.get("q");
  let limit = 50;
  if (limitText !== null) {
    limit = /^\d{1,3}$/.test(limitText) ? Number(limitText) : 0;
    if (limit < 1 || limit > 200) return field(res, "limit", "Use a number from 1 to 200");
  }
  const after = afterText === null ? null : readCursor(afterText, list);
  if (afterText !== null && after === null) return field(res, "after", "Use the nextCursor of the previous page");
  const text = q?.trim();
  if (q !== null && (!text || [...text].length > 80 || q.includes("\0"))) return field(res, "q", "Use 1 to 80 characters");
  const matches = list.matches ?? ((r, t) => r.name.toLowerCase().includes(t));
  let found = rows.filter((r) => !text || matches(r, text.toLowerCase()));
  found = [...found].sort((a, b) => list.compare(list.key(a), list.key(b)));
  if (after) found = found.filter((r) => list.compare(list.key(r), after) > 0);
  const items = found.slice(0, limit);
  const more = found.length > limit;
  const view = list.view ?? ((r) => r);
  return send(res, 200, { items: items.map(view), nextCursor: more ? cursorOf(list.tag, list.key(items.at(-1))) : null });
}
/** A reseller as every answer but the list has it: nothing is said of the last order or of what they owe. */
const ofOne = (r) => ({ ...(db.legacy ? withoutDays(r) : { ...r, owed: null, credit: null }), lastOrderAt: null });
/** Resellers: by lower-cased name, then as created. */
const RESELLER_LIST = {
  tag: "r",
  parts: 2,
  key: (r) => [r.name.toLowerCase(), r.id],
  fromParts: ([name, id]) => (typeof name === "string" && !name.includes("\0") && Number.isInteger(id) && id >= 1 ? [name, id] : null),
  compare: (a, b) => (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : a[1] - b[1]),
  legacy: (a, b) => a.id - b.id,
  view: (r) => ({ ...r, ...payments.account(r.id) }),
  // An API from before the delivery calendar sends no days.
  legacyView: (r) => withoutDays(r),
};
/** Products: active first, then as created. */
const PRODUCT_LIST = {
  tag: "p",
  parts: 2,
  key: (p) => [p.active, p.id],
  fromParts: ([active, id]) => (typeof active === "boolean" && Number.isInteger(id) && id >= 1 ? [active, id] : null),
  compare: (a, b) => Number(b[0]) - Number(a[0]) || a[1] - b[1],
  legacy: (a, b) => Number(b.active) - Number(a.active) || a.id - b.id,
  view: (p) => productView(p),
};

/** The number a search names, as the API reads it: `12`, `#12`, or with the quote prefix `Q12` or `#Q12`. */
const numberIn = (text, prefix) => {
  const lead = [prefix, prefix.slice(1), ""].find((p) => text.startsWith(p.toLowerCase()) && /^\d{1,18}$/.test(text.slice(p.length)));
  return lead === undefined ? null : Number(text.slice(lead.length));
};
const STATUS_RANK = ["placed", "confirmed", "delivered", "cancelled"];
/** Orders: placed, confirmed, delivered, cancelled, then newest number first. q is the reseller's name or the order number. */
const ORDER_LIST = {
  tag: "o",
  parts: 2,
  key: (o) => [o.status, o.number],
  fromParts: ([status, number]) => (STATUS_RANK.includes(status) && Number.isInteger(number) && number >= 1 ? [status, number] : null),
  compare: (a, b) => STATUS_RANK.indexOf(a[0]) - STATUS_RANK.indexOf(b[0]) || b[1] - a[1],
  matches: (o, text) => resellerName(o).toLowerCase().includes(text) || o.number === numberIn(text, "#"),
  view: summary,
  legacy: (a, b) => a.id - b.id,
};
/** Quotes: newest number first. q is the reseller's name or the quote number. */
const QUOTE_LIST = {
  tag: "q",
  parts: 1,
  key: (q) => [q.number],
  fromParts: ([number]) => (Number.isInteger(number) && number >= 1 ? [number] : null),
  compare: (a, b) => b[0] - a[0],
  matches: (q, text) => resellerName(q).toLowerCase().includes(text) || q.number === numberIn(text, "#Q"),
  view: quoteSummary,
  legacy: (a, b) => b.id - a.id,
};
const actor = () => (db.role === "staff" ? { actorName: STAFF_NAME, actorRole: "staff" } : { actorName: OWNER_NAME, actorRole: "owner" });
const audited = (entry) => recordAudit({ actorName: OWNER_NAME, ...entry });
const branches = fakeBranches(() => db, { send, problem, field, audit: audited, held: (id) => stock.held(id) });
const stock = fakeStock(() => db, {
  send,
  problem,
  field,
  pageOf,
  now,
  today: manilaToday,
  actor,
  audit: audited,
  branches,
  resellerName,
  baseQuantity,
  onOrder: (variantId, branchId) => purchasing.onOrder(variantId, branchId),
});
const recipes = fakeRecipes(() => db, { send, problem, field, branches, there: stock.there });
const production = fakeProduction(() => db, { send, problem, field, pageOf, now, actor, branches, recipes, stock });
const purchasing = fakePurchasing(() => db, {
  send,
  problem,
  field,
  pageOf,
  now,
  actor,
  branches,
  stock,
  audit: audited,
  lineTotal,
  sumTotals,
});
const payments = fakePayments(() => db, { send, problem, field, pageOf, now, today: manilaToday, actor, isDate, body, orderView, ownerName: OWNER_NAME });
const notifications = fakeNotifications(() => db, { send, problem, field, body, now: () => new Date(clockNow()).toISOString(), pageOf, resellerName });
const sms = fakeSms(() => db, { send, problem, field, body, now: () => new Date(clockNow()).toISOString(), audit: audited, resellerView: (r) => ofOne(r), resellerName, pageOf });
const pesos = (n) => Math.round(n * 100) / 100;

const onlinePayments = fakeOnlinePayments(() => db, {
  send,
  problem,
  field,
  now,
  audit: audited,
  body,
  payments: {
    ...payments,
    cameOnline(order, paid) {
      payments.cameOnline(order, paid);
      notifications.add("paid_online", { order });
    },
  },
  orderView,
  origin: `http://127.0.0.1:${port}`,
  returnTo: `${process.env.PUBLIC_URL}/order/payment-return`,
});

/** The area of each audit log action, as the API files them (plan PI6, section 3). */
const AUDIT_AREA = [
  [/^(product|variant|price_tier|tier_price|unit|selling_unit|stock_tracking|lot|lot_tracking|reorder_point)_/, "catalog"],
  [/^reseller_/, "resellers"],
  [/^branch_/, "settings"],
  [/^((settings|order_window|day_cutoffs)_changed|delivery_blackout_(set|removed))$/, "settings"],
  [/^(online_payments|sms)_/, "settings"],
  [/^staff_/, "staff"],
  [/^quote_/, "quotes"],
  [/^(supplier|purchase_order)_/, "purchasing"],
];
const auditArea = (action) => AUDIT_AREA.find(([pattern]) => pattern.test(action))?.[1];
/** One entry of the audit log. It names at least its action; who made it is the owner unless it says otherwise. */
const recordAudit = (e) =>
  db.audit.push({
    id: db.nextId++,
    at: e.at ?? now(),
    action: e.action,
    actorName: e.actorName ?? null,
    actorRole: e.actorRole ?? "owner",
    productName: e.productName ?? null,
    tierName: e.tierName ?? null,
    resellerName: e.resellerName ?? null,
    branchId: e.branchId ?? null,
    quoteNumber: e.quoteNumber ?? null,
    staffName: e.staffName ?? null,
    unitName: e.unitName ?? null,
    sellingUnitUnit: e.sellingUnitUnit ?? null,
    variantLabel: e.variantLabel ?? null,
    invitationId: e.invitationId ?? null,
    supplierName: e.supplierName ?? null,
    purchaseOrderNumber: e.purchaseOrderNumber ?? null,
    changes: e.changes ?? [],
  });
/** The audit log: newest entry first. It has no search. */
const AUDIT_LIST = {
  tag: "a",
  parts: 1,
  key: (e) => [e.id],
  fromParts: ([id]) => (Number.isInteger(id) && id >= 1 ? [id] : null),
  compare: (a, b) => b[0] - a[0],
  legacy: (a, b) => b.id - a.id,
};

// Reports (plan PI8): the four files and the statement, written as the API writes them.
const MAX_DAYS = 366;
const ENTER_DATE = "Enter a date such as 2026-11-05";
/** The period of a file or a statement, or null once a 422 on its parameter has been sent. */
function readPeriod(res, url) {
  const from = url.searchParams.get("from") ?? "";
  const to = url.searchParams.get("to") ?? "";
  const errors = {};
  if (!isDate(from)) errors.from = ENTER_DATE;
  if (!isDate(to)) errors.to = ENTER_DATE;
  if (!errors.from && !errors.to) {
    const days = (Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / 86_400_000 + 1;
    if (days < 1) errors.to = "Use a date on or after the start date";
    else if (days > MAX_DAYS) errors.to = `Use a period of at most ${MAX_DAYS} days`;
  }
  if (Object.keys(errors).length) return problem(res, 422, "Check the submitted fields", errors), null;
  return { from, to };
}
/** Whether an order is of the days of a file, and at its branch when it is of one. */
const inPeriod = (o, { from, to, branch }) => o.deliveryDate >= from && o.deliveryDate <= to && (!branch || o.branchId === branch.id);
/** A text cell: quoted, quotes doubled, and a leading ' before what a spreadsheet would evaluate. */
const csvText = (value) => {
  const text = String(value ?? "");
  return `"${(/^[ \t\r\n]*[=+\-@\uFF1D\uFF0B\uFF0D\uFF20]/.test(text) ? `'${text}` : text).replaceAll('"', '""')}"`;
};
const csvMoney = (value) => (Math.round(value * 100) / 100).toFixed(2);
const csvMobile = (stored) => csvText(/^\+639\d{9}$/.test(stored) ? `0${stored.slice(3, 6)} ${stored.slice(6, 9)} ${stored.slice(9)}` : stored);
const manilaWall = (iso) => new Date(Date.parse(iso) + 8 * 3600_000).toISOString().slice(0, 19).replace("T", " ");
function sendCsv(res, name, period, header, rows) {
  res.writeHead(200, {
    "content-type": "text/csv; charset=utf-8",
    "content-disposition": `attachment; filename="county-${name}-${period.from}-to-${period.to}.csv"`,
    "x-content-type-options": "nosniff",
  });
  res.end(`\uFEFF${[header.map(csvText).join(","), ...rows.map((row) => row.join(","))].map((record) => `${record}\r\n`).join("")}`);
}
const byDelivery = (a, b) => (a.deliveryDate < b.deliveryDate ? -1 : a.deliveryDate > b.deliveryDate ? 1 : a.number - b.number);
/** Delivered orders of the period, grouped by a key, with their count, sales and paid part. */
function salesBy(period, key) {
  const groups = new Map();
  for (const o of db.orders.filter((y) => y.status === "delivered" && inPeriod(y, period))) {
    const group = groups.get(key(o)) ?? { key: key(o), orders: 0, sales: 0, paid: 0 };
    group.orders += 1;
    group.sales += o.total;
    group.paid += payments.money(o).amountPaid;
    groups.set(key(o), group);
  }
  return [...groups.values()];
}
function exportFile(res, name, period) {
  const reseller = (id) => db.resellers.find((r) => r.id === id);
  if (name === "orders") {
    const several = db.branches.length > 1;
    const where = (o) => (several ? [csvText(branches.byId(o.branchId).name)] : []);
    const rows = db.orders
      .filter((o) => inPeriod(o, period))
      .sort(byDelivery)
      .flatMap((o) =>
        o.lines.map((l) => [o.number, manilaWall(o.placedAt), o.deliveryDate, o.status, payments.money(o).paid ? "yes" : "no", csvText(reseller(o.resellerId)?.name), csvMobile(reseller(o.resellerId)?.mobile), csvText(l.productName), csvText(l.unit), String(l.quantity), csvMoney(l.price), csvMoney(l.total), csvText(o.note), l.contains, String(threeDecimals(baseQuantity(l))), csvText(l.baseUnit), csvText(l.variantLabel), ...where(o)]),
      );
    return sendCsv(res, name, period, ["Order", "Placed at (Manila)", "Delivery date", "Status", "Paid", "Reseller", "Mobile", "Product", "Unit", "Quantity", "Unit price", "Line total", "Note", "Contains", "Base quantity", "Base unit", "Variant", ...(several ? ["Branch"] : [])], rows);
  }
  if (name === "sales-by-reseller") {
    const rows = salesBy(period, (o) => o.resellerId)
      .map((g) => ({ ...g, reseller: reseller(g.key) }))
      .sort((a, b) => a.reseller.name.toLowerCase().localeCompare(b.reseller.name.toLowerCase()) || a.key - b.key)
      .map((g) => [csvText(g.reseller.name), csvMobile(g.reseller.mobile), g.orders, csvMoney(g.sales), csvMoney(g.paid), csvMoney(g.sales - g.paid)]);
    return sendCsv(res, name, period, ["Reseller", "Mobile", "Orders", "Sales", "Paid", "Unpaid"], rows);
  }
  if (name === "sales-by-product") {
    const products = new Map();
    for (const o of db.orders.filter((y) => y.status === "delivered" && inPeriod(y, period)))
      for (const l of o.lines) {
        const sold = products.get(l.variantId) ?? { productId: l.productId, quantity: 0, sales: 0 };
        sold.quantity += baseQuantity(l);
        sold.sales += l.total;
        products.set(l.variantId, sold);
      }
    const rows = [...products.entries()]
      .sort(([a, one], [b, other]) => one.productId - other.productId || a - b)
      .map(([variantId, sold]) => {
        const p = db.products.find((q) => q.id === sold.productId);
        return [csvText(p.name), csvText(p.unit), String(Math.round(sold.quantity * 1000) / 1000), csvMoney(sold.sales), csvText(p.variants.find((v) => v.id === variantId).label)];
      });
    return sendCsv(res, name, period, ["Product", "Unit", "Quantity", "Sales", "Variant"], rows);
  }
  if (name === "sales-by-date") {
    const rows = salesBy(period, (o) => o.deliveryDate)
      .sort((a, b) => (a.key < b.key ? -1 : 1))
      .map((g) => [g.key, g.orders, csvMoney(g.sales), csvMoney(g.paid), csvMoney(g.sales - g.paid)]);
    return sendCsv(res, name, period, ["Delivery date", "Orders", "Sales", "Paid", "Unpaid"], rows);
  }
  return problem(res, 404, "Not found");
}
function statementOf(reseller, period) {
  const orders = db.orders.filter((o) => o.resellerId === reseller.id && o.status === "delivered" && inPeriod(o, period)).sort(byDelivery);
  const delivered = orders.reduce((sum, o) => sum + Math.round(o.total * 100), 0) / 100;
  const paid = orders.reduce((sum, o) => sum + Math.round(payments.money(o).amountPaid * 100), 0) / 100;
  return {
    resellerId: reseller.id,
    resellerName: reseller.name,
    resellerMobile: reseller.mobile,
    from: period.from,
    to: period.to,
    generatedAt: new Date(clockNow()).toISOString(),
    orders: orders.map((o) => {
      const { paid: isPaid, amountPaid, amountDue } = payments.money(o);
      return { id: o.id, number: o.number, deliveryDate: o.deliveryDate, total: o.total, paid: isPaid, amountPaid, amountDue };
    }),
    delivered,
    paid,
    unpaid: Math.round((delivered - paid) * 100) / 100,
    ...payments.onStatement(reseller.id, period),
  };
}

/** A number in the API's stored form, or null when it is not a Philippine mobile. */
function normalMobile(typed) {
  const digits = String(typed).replace(/[\s-]/g, "").replace(/^\+?63|^0/, "");
  return /^9\d{9}$/.test(digits) ? `+63${digits}` : null;
}
const MAX_UNITS = 50;
/** Active units first, then by name, as the API lists them. */
const unitViews = () =>
  [...db.units]
    .sort((a, b) => Number(b.active) - Number(a.active) || (a.name.toLowerCase() < b.name.toLowerCase() ? -1 : 1))
    .map(({ id, name, fractional, active }) => ({ id, name, fractional, active }));
function checkedUnit(res, input, current) {
  const name = typeof input?.name === "string" ? input.name.trim() : "";
  if (!name) return field(res, "name", "must not be blank"), null;
  if (name.length > 20) return field(res, "name", "size must be between 0 and 20"), null;
  const active = input.active ?? current?.active ?? true;
  if (active && db.units.some((u) => u !== current && u.active && u.name.toLowerCase() === name.toLowerCase())) {
    return problem(res, 409, "A record with those details already exists"), null;
  }
  return { name, active };
}
const unitNamed = (input) => db.units.find((u) => u.id === input.unitId);
/** Puts a product and the base of each variant on a unit: its name now and whether it takes fractions come with it. */
function sell(product, unit) {
  for (const base of basesOf(product)) base.unitId = unit.id;
  return Object.assign(product, { unitId: unit.id, unit: unit.name, fractional: unit.fractional });
}
/** The unit a product's input names; null once its refusal is sent. A retired one only stays where it is. */
function checkedProductUnit(res, input, current) {
  if (input.unitId === undefined) return field(res, "unitId", "Choose a unit"), null;
  const unit = unitNamed(input);
  if (!unit) return problem(res, 404, "Not found"), null;
  if (!unit.active && unit.id !== current?.unitId) return field(res, "unitId", "This unit is retired"), null;
  return unit;
}
const MAX_SELLING_UNITS = 5;
/** Adds a bigger unit to a variant of a product, by the API's rules. */
function addSellingUnit(res, product, { variantId, unitId, contains, price }) {
  if (!Number.isInteger(variantId)) return field(res, "variantId", "must not be null");
  const unit = db.units.find((u) => u.id === unitId);
  const ofVariant = product.sellingUnits.filter((s) => s.variantId === variantId);
  if (!unit || ofVariant.length === 0) return problem(res, 404, "Not found");
  const badPrice = priceProblem(price);
  if (badPrice) return field(res, "price", badPrice);
  if (!Number.isInteger(contains) || contains < 2 || contains > 1000) return field(res, "contains", "Use a whole number from 2 to 1000");
  if (!unit.active) return field(res, "unitId", "This unit is retired");
  if (unit.id === product.unitId) return field(res, "unitId", "This is the product's base unit");
  if (ofVariant.some((s) => s.active && s.unitId === unit.id)) return field(res, "unitId", "This variant is already sold by this unit");
  if (unit.fractional && !product.fractional) return field(res, "unitId", "A unit that takes fractions cannot contain whole units");
  if (ofVariant.length >= MAX_SELLING_UNITS) return problem(res, 409, `A variant has at most ${MAX_SELLING_UNITS} selling units`);
  const added = newSellingUnit(variantId, unit.id, contains, price);
  sellBy(product, added);
  return send(res, 201, sellingUnitView(added));
}
const MAX_VARIANTS = 20;
/** The label a variant's input gives, trimmed; null once its refusal is sent. Only a sole variant may go without. */
function checkedLabel(res, input, variants) {
  if (typeof input.label !== "string") return field(res, "label", "must not be null"), null;
  if (input.label.length > 40) return field(res, "label", "size must be between 0 and 40"), null;
  const label = input.label.trim();
  if (!label && variants > 1) return field(res, "label", "Give this variant a label: the product has more than one"), null;
  return label;
}
/** The first conflict of a variant that is on sale under this label beside the others, or null. */
const labelTaken = (label, others) => (others.some((v) => v.active && v.label.toLowerCase() === label.toLowerCase()) ? "An active variant already has this label" : null);
const variantView = (product, { id, label, active }) => ({ id, productId: product.id, label, active });
/** Adds a variant with its base selling unit at the price sent, by the API's rules. */
function addVariant(res, product, input) {
  const badPrice = priceProblem(input.price);
  if (badPrice) return field(res, "price", badPrice);
  const label = checkedLabel(res, input, product.variants.length + 1);
  if (label === null) return;
  const conflict =
    product.variants.length >= MAX_VARIANTS
      ? `A product has at most ${MAX_VARIANTS} variants`
      : product.variants.some((v) => !v.label)
        ? "Give the existing variant a label first"
        : labelTaken(label, product.variants);
  if (conflict) return problem(res, 409, conflict);
  const variant = { id: db.nextVariant++, label, active: true };
  product.variants.push(variant);
  sellBy(product, newSellingUnit(variant.id, product.unitId, 1, input.price));
  return send(res, 201, variantView(product, variant));
}
/** Renames, retires or restores one. */
function saveVariant(res, product, variant, input) {
  if (typeof input.active !== "boolean") return field(res, "active", "must not be null");
  const label = checkedLabel(res, input, product.variants.length);
  if (label === null) return;
  const conflict = input.active && labelTaken(label, product.variants.filter((v) => v !== variant));
  if (conflict) return problem(res, 409, conflict);
  return send(res, 200, variantView(product, Object.assign(variant, { label, active: input.active })));
}
/** Reprices, retires or restores one. */
function saveSellingUnit(res, product, sold, { price, active = sold.active }) {
  const badPrice = priceProblem(price);
  if (badPrice) return field(res, "price", badPrice);
  if (unpriced(sold) && !active) return field(res, "active", "Put it on sale to give it a price");
  if (active && !sold.active && product.sellingUnits.some((s) => s.active && s.variantId === sold.variantId && s.unitId === sold.unitId)) {
    return field(res, "active", "This variant is already sold by this unit");
  }
  Object.assign(sold, { price, active });
  return send(res, 200, sellingUnitView(sold));
}
/** A product as the API sends it; one from before units names only the code. */
function productView(p) {
  const { unitId, fractional, variants, stockTracked, lotsTracked, ...product } = p;
  const bases = basesOf(p);
  const rest = { ...product, price: bases.length === 1 ? bases[0].price : null, sellingUnits: p.sellingUnits.map(sellingUnitView) };
  if (!db.legacy) return { ...rest, unitId, fractional, stockTracked, lotsTracked, variants: variants.map((v) => variantView(p, v)) };
  return { ...rest, unit: db.units.find((u) => u.id === unitId).code ?? (fractional ? "kg" : "pc") };
}
function addProduct(input, unit) {
  const variant = { id: db.nextVariant++, label: "", active: true };
  const p = { id: db.nextId++, name: input.name, active: input.active ?? true, minOrderQuantity: input.minOrderQuantity ?? 0, stockTracked: false, lotsTracked: false, variants: [variant], sellingUnits: [newSellingUnit(variant.id, unit.id, 1, input.price)] };
  db.products.push(sell(p, unit));
  return p;
}
/** A product the business uses and does not sell: its unit is kept without a price, off sale. */
function addNotForSale(res, input) {
  const name = typeof input.name === "string" ? input.name.trim() : "";
  if (!name) return field(res, "name", "must not be blank");
  if (input.price !== undefined) return field(res, "price", "A product that is not for sale has no price");
  const unit = checkedProductUnit(res, input);
  if (!unit) return;
  if (db.products.some((p) => p.active && p.name.toLowerCase() === name.toLowerCase())) return problem(res, 409, "A record with those details already exists");
  const product = addProduct({ name, price: 0 }, unit);
  product.sellingUnits[0].active = false;
  return send(res, 201, productView(product));
}
function addReseller(name, mobile, branchId) {
  const t = token();
  const r = { id: db.nextId++, name, mobile, status: "invited", token: t, orderLink: `${process.env.PUBLIC_URL}/order/${t}`, linkExpiresAt: linkExpiry(), lastOrderAt: null, priceTierId: null, deliveryDays: [], branchId, sms: false };
  db.resellers.push(r);
  return r;
}

/** What the API refuses in an import's rows, by field path: a name or a number repeated or taken. */
const IMPORT_RULES = {
  products(rows) {
    const errors = {};
    const names = rows.map((row) => row.name.trim().toLowerCase());
    names.forEach((name, i) => {
      if (names.indexOf(name) < i) errors[`rows[${i}].name`] = "This name is in the file more than once";
      else if (db.products.some((p) => p.active && p.name.toLowerCase() === name)) errors[`rows[${i}].name`] = "An active product already has this name";
      const unit = unitNamed(rows[i]);
      if (rows[i].unitId === undefined) errors[`rows[${i}].unitId`] = "Choose a unit";
      else if (!unit) errors[`rows[${i}].unitId`] = "Choose one of your units";
      else if (!unit.active) errors[`rows[${i}].unitId`] = "This unit is retired";
    });
    return errors;
  },
  resellers(rows) {
    const errors = {};
    const mobiles = rows.map((row) => normalMobile(row.mobile));
    mobiles.forEach((mobile, i) => {
      if (!mobile) errors[`rows[${i}].mobile`] = "Enter a Philippine mobile number";
      else if (mobiles.indexOf(mobile) < i) errors[`rows[${i}].mobile`] = "This number is in the file more than once";
      else if (db.resellers.some((r) => r.mobile === mobile)) errors[`rows[${i}].mobile`] = "Another reseller already has this number";
    });
    return errors;
  },
};
/** All the rows or none, once for each key: a key that was used gets its first answer again. */
function importRows(res, kind, { idempotencyKey, rows, branchId }) {
  const seen = db.imports.get(idempotencyKey);
  if (seen) return seen.kind === kind ? send(res, 200, seen.answer) : problem(res, 409, "Idempotency key already used");
  const errors = IMPORT_RULES[kind](rows);
  if (Object.keys(errors).length) return problem(res, 422, "Check the submitted fields", errors);
  const branch = kind === "resellers" ? branches.joined(res, { branchId }) : branches.first();
  if (!branch) return undefined;
  for (const row of rows) {
    if (kind === "products") addProduct(row, unitNamed(row));
    else addReseller(row.name, normalMobile(row.mobile), branch.id);
  }
  const answer = { created: rows.length };
  db.imports.set(idempotencyKey, { kind, answer });
  if (!db.loseImport) return send(res, 201, answer);
  db.loseImport = false;
  return problem(res, 500, "The request could not be completed");
}

async function body(req) {
  let text = "";
  for await (const chunk of req) text += chunk;
  return text ? JSON.parse(text) : undefined;
}

createServer(async (req, res) => {
  const url = new URL(req.url, "http://fake");
  const path = url.pathname.replace(/^\/api/, "");
  const m = (re) => re.exec(path);
  let x;
  try {
    if (req.method === "POST" && path === "/__reset") return reset(), send(res, 204);
    // Test hook: this is the API from before search and paging, until the next reset. Lists answer
    // bare arrays and ignore limit, after and q; the count endpoints do not exist.
    if (req.method === "POST" && path === "/__legacy") return db.legacy = true, send(res, 204);
    // Test hook: the next import is done and its answer is lost, so the page sees a failed request.
    if (req.method === "POST" && path === "/__lose-import") return db.loseImport = true, send(res, 204);
    // Test hook: the deploy finished, and the API pages again.
    if (req.method === "POST" && path === "/__paged") return db.legacy = false, send(res, 204);
    // Test hook: the fake reads this instant as now (clockNow) until the next reset: the delivery date,
    // the ordering hours and a quote's last day follow it.
    if (req.method === "POST" && path === "/__now") {
      const at = Date.parse((await body(req))?.at);
      if (Number.isNaN(at)) return problem(res, 400, "at must be an ISO time");
      db.pinnedNow = at;
      return send(res, 204);
    }
    // Test hook: the caller is staff of the business, or "none" when they have been removed from it,
    // until the next reset. "owner" is the default. Staff are refused the owner-only operations with a
    // 403, as the API refuses them, and a removed member is a signed-in user with no business.
    if (req.method === "POST" && path === "/__role") {
      const role = (await body(req))?.role;
      if (!["owner", "staff", "none"].includes(role)) return problem(res, 400, "role must be owner, staff or none");
      db.role = role;
      return send(res, 204);
    }
    // Test hook: people who joined the business, and invitations it has sent, until the next reset.
    // An invitation may name its own expiry, to show an expired one.
    if (req.method === "POST" && path === "/__staff") {
      const input = await body(req);
      for (const member of input?.members ?? []) db.staff.push({ id: db.nextId++, displayName: member.displayName ?? null, email: member.email ?? null, joinedAt: now() });
      for (const i of input?.invitations ?? []) db.invitations.push({ id: db.nextId++, email: i.email, invitedAt: now(), expiresAt: i.expiresAt ?? invitationExpiry() });
      return send(res, 204);
    }
    // Test hook: entries of the audit log, oldest first, until the next reset.
    if (req.method === "POST" && path === "/__audit") {
      for (const e of (await body(req))?.entries ?? []) recordAudit(e);
      return send(res, 204);
    }
    // Test hook: this owner's API is a release with no audit log, until the next reset.
    if (req.method === "POST" && path === "/__no-audit-log") return db.noAuditLog = true, send(res, 204);
    // Test hook: the signed-in person's address, and the businesses that have invited it, until the
    // next reset.
    if (req.method === "POST" && path === "/__invitations") {
      const input = await body(req);
      db.userEmail = input?.email ?? null;
      for (const i of input?.invitations ?? []) db.open.push({ id: db.nextId++, businessName: i.businessName, invitedAt: now(), expiresAt: invitationExpiry() });
      return send(res, 204);
    }
    // Test hook: PayMongo is down or tells nothing, or the stored key is lost, until the next reset.
    if (req.method === "POST" && path === "/__online") return onlinePayments.change(req, res);
    if (req.method === "POST" && path === "/__notifications") return notifications.change(req, res);
    // Test hook: Semaphore is down or refuses a key, or the server cannot keep one, until the next reset.
    if (req.method === "POST" && path === "/__sms") return sms.change(req, res);
    // The page that stands for PayMongo's, where an order is paid.
    if ((x = m(/^\/__checkout\/(\d+)$/))) return onlinePayments.checkout(req, res, Number(x[1]));
    // Test hook: ninety days have passed for this link.
    if (req.method === "POST" && (x = m(/^\/__expire\/([^/]+)$/))) {
      const r = db.resellers.find((q) => q.token === x[1]);
      if (!r) return problem(res, 404, "Not found");
      r.linkExpiresAt = new Date(Date.now() - 60_000).toISOString();
      return send(res, 204);
    }

    // Reseller (token) quote routes
    if ((x = m(/^\/order\/([^/]+)\/quotes(?:\/(\d+)(?:\/(accept|decline))?)?$/))) {
      const reseller = liveReseller(x[1]);
      if (!reseller) return problem(res, 404, "Not found");
      if (!x[2]) {
        const open = db.quotes.filter((q) => q.resellerId === reseller.id && quoteStatus(q) === "sent");
        return send(res, 200, open.reverse().map(quoteSummary));
      }
      const q = db.quotes.find((y) => y.id === Number(x[2]) && y.resellerId === reseller.id && y.sentAt);
      if (!q) return problem(res, 404, "Not found");
      if (!x[3] && req.method === "GET") return send(res, 200, quoteView(q));
      if (x[3] === "decline") {
        if (quoteStatus(q) !== "sent") return problem(res, 409, `Quote is now ${quoteStatus(q)}`);
        Object.assign(q, { status: "declined", declinedAt: now() });
        notifications.add("quote_declined", { quote: q });
        return send(res, 200, quoteView(q));
      }
      const input = await body(req);
      if (q.acceptedOrderId) return send(res, 200, orderView(db.orders.find((o) => o.id === q.acceptedOrderId), "reseller"));
      if (quoteStatus(q) !== "sent") return problem(res, 409, `Quote is now ${quoteStatus(q)}`);
      const short = stock.short(q.lines, reseller.branchId);
      if (short) return problem(res, 422, "Check the submitted fields", short);
      const order = {
        id: db.nextId++,
        number: db.nextNumber++,
        resellerId: reseller.id,
        branchId: reseller.branchId,
        placedAt: now(),
        deliveryDate: dateFor(reseller),
        status: "placed",
        total: q.total,
        paid: false,
        note: "",
        confirmedAt: null,
        deliveredAt: null,
        cancelledAt: null,
        paidAt: null,
        lines: q.lines.map((l) => ({ ...l })),
      };
      db.orders.push(order);
      db.keys.set(input.idempotencyKey, order);
      Object.assign(q, { status: "accepted", acceptedAt: now(), acceptedOrderId: order.id });
      notifications.add("quote_accepted", { order, quote: q });
      reseller.status = "active";
      reseller.lastOrderAt = order.placedAt;
      return send(res, 201, orderView(order, "reseller"));
    }

    // Reseller (token) short-delivery routes
    if ((x = m(/^\/order\/([^/]+)\/orders\/(\d+)\/discrepancy(?:\/(approve|decline))?$/))) {
      const reseller = liveReseller(x[1]);
      const o = reseller && db.orders.find((y) => y.id === Number(x[2]) && y.resellerId === reseller.id);
      if (!o) return problem(res, 404, "Not found");
      if (x[3]) return resolveReport(req, res, o, "reseller", x[3]);
      if (req.method === "POST") return fileReport(res, o, "reseller", await body(req));
      const report = reportFor(o);
      return report ? send(res, 200, reportView(report)) : problem(res, 404, "Not found");
    }

    // Reseller (token) routes of paying an order online
    if ((x = m(/^\/order\/([^/]+)\/orders\/(\d+)\/online-payment(?:\/(check))?$/))) {
      const reseller = liveReseller(x[1]);
      const order = db.orders.find((o) => o.id === Number(x[2]) && o.resellerId === reseller?.id);
      if (!order) return problem(res, 404, "Not found");
      return onlinePayments.ofLink(req, res, order, x[3]);
    }

    // Reseller (token) routes
    if ((x = m(/^\/order\/([^/]+)(\/orders(?:\/(\d+)(\/cancel)?)?)?$/))) {
      const reseller = liveReseller(x[1]);
      if (!reseller) return problem(res, 404, "Not found");
      if (!x[2] && req.method === "GET") {
        const window = orderWindow();
        return send(res, 200, {
          businessName: db.tenant.name,
          resellerName: reseller.name,
          deliveryDate: dateFor(reseller),
          cutoff: cutoffToday(calendarFor(reseller), calendarFor(reseller).cutoff),
          orderingOpen: window.open,
          opensAt: window.opensAt,
          closesAt: window.closesAt,
          products: db.products
            .filter((p) => p.active && p.sellingUnits.some(orderable))
            .map((p) => ({
              id: p.id,
              name: p.name,
              unit: p.unit,
              fractional: p.fractional,
              minOrderQuantity: p.minOrderQuantity,
              orderedQuantity: orderedFor(reseller, dateFor(reseller), p.id),
              sellingUnits: p.sellingUnits.filter(orderable).map((s) => ({ id: s.id, ...variantFields(s), unit: unitOf(s).name, fractional: unitOf(s).fractional, contains: s.contains, price: priceFor(reseller, s) })),
            })),
          recentOrders: db.orders
            .filter((o) => o.resellerId === reseller.id)
            .reverse()
            .slice(0, 10)
            .map(({ id, number, deliveryDate, total, status, placedAt }) => ({ id, number, deliveryDate, total, status, placedAt })),
        });
      }
      if (x[2] === "/orders" && req.method === "POST") {
        const input = await body(req);
        const seen = db.keys.get(input.idempotencyKey);
        if (seen) return send(res, 200, orderView(seen, "reseller"));
        const lines = pricedLines(res, input, reseller);
        if (!lines) return;
        // After the lines are checked and before the minimums, as the API does; a replay returned above.
        if (!orderWindow().open) return problem(res, 422, "Ordering is closed");
        // Every line under its product's minimum for the date is named at once, as the API does: the
        // minimum counts all of the order's lines of the product, in its base unit.
        const short = {};
        for (const [i, l] of lines.entries()) {
          const p = db.products.find((q) => q.id === l.productId);
          const here = lines.filter((other) => other.productId === p.id).reduce((sum, other) => sum + baseQuantity(other), 0);
          const total = threeDecimals(orderedFor(reseller, dateFor(reseller), p.id) + here);
          if (total < p.minOrderQuantity) {
            short[`lines[${i}].quantity`] = `${p.name} has a minimum of ${p.minOrderQuantity} ${p.unit} per delivery date; this order brings you to ${total} ${p.unit} for ${dateFor(reseller)}`;
          }
        }
        if (Object.keys(short).length) return problem(res, 422, "Check the submitted fields", short);
        const order = {
          id: db.nextId++,
          number: db.nextNumber++,
          resellerId: reseller.id,
          branchId: reseller.branchId,
          placedAt: now(),
          deliveryDate: dateFor(reseller),
          status: "placed",
          total: sumTotals(lines),
          paid: false,
          note: input.note ?? "",
          confirmedAt: null,
          deliveredAt: null,
          cancelledAt: null,
          paidAt: null,
          lines,
        };
        db.orders.push(order);
        db.keys.set(input.idempotencyKey, order);
        notifications.add("order_placed", { order });
        reseller.status = "active";
        reseller.lastOrderAt = order.placedAt;
        return send(res, 201, orderView(order, "reseller"));
      }
      const order = db.orders.find((o) => o.id === Number(x[3]) && o.resellerId === reseller.id);
      if (!order) return problem(res, 404, "Not found");
      if (!x[4] && req.method === "GET") return send(res, 200, orderView(order, "reseller"));
      if (x[4] && req.method === "POST") {
        if (!transition(order, "cancelled", "reseller")) return problem(res, 409, `Order is now ${order.status}`);
        notifications.add("order_cancelled", { order });
        return send(res, 200, orderView(order, "reseller"));
      }
    }

    // Owner routes
    if (!/^Bearer \S+/.test(req.headers.authorization ?? "")) return problem(res, 401, "Sign in required");
    const member = db.role !== "none" && db.tenant;
    // An API from before staff sends no role: every member of a business is its owner.
    const role = db.legacy ? {} : { role: member ? (db.role ?? "owner") : null };
    if (path === "/me") return send(res, 200, { subject: "e2e", user: { id: 1, displayName: "E2E", email: db.userEmail ?? null }, tenant: member ? db.tenant : null, ...role });
    // An API from before staff has neither the staff operations nor invitations.
    if (db.legacy && /^\/(staff|invitations)(\/|$)/.test(path)) return problem(res, 404, "Not found");
    if (path === "/invitations" && req.method === "GET") {
      return send(res, 200, db.open.map(({ id, businessName, invitedAt, expiresAt }) => ({ id, businessName, invitedAt, expiresAt })));
    }
    if ((x = m(/^\/invitations\/(\d+)\/accept$/)) && req.method === "POST") {
      if (member) return problem(res, 409, "You already belong to a business");
      const open = db.open.find((i) => i.id === Number(x[1]));
      if (!open) return problem(res, 404, "Not found");
      db.tenant = { id: 1, name: open.businessName, cutoff: "16:00:00", deliveryDays: [1, 2, 3, 4, 5, 6, 7], orderWindowStart: null, orderWindowEnd: null, restrictedDays: [] };
      db.role = "staff";
      db.open = db.open.filter((i) => i !== open);
      return send(res, 204);
    }
    if (db.role === "none" && path !== "/tenants" && path !== "/settings/preview") return problem(res, 404, "Not found");
    if (db.role === "staff" && OWNER_ONLY.some(([verb, pattern]) => req.method === verb && pattern.test(path))) {
      return problem(res, 403, "Only the owner can do this");
    }
    if (path === "/tenants" && req.method === "POST") {
      if (db.tenant) return problem(res, 409, "A record with those details already exists");
      const input = await body(req);
      db.tenant = { id: 1, name: input.name, cutoff: `${input.cutoff.slice(0, 5)}:00`, deliveryDays: input.deliveryDays, orderWindowStart: null, orderWindowEnd: null, restrictedDays: [] };
      return send(res, 201, db.tenant);
    }
    if (path === "/settings/preview") {
      const cutoff = url.searchParams.get("cutoff") ?? "";
      if (!/^\d{2}:\d{2}/.test(cutoff)) return field(res, "cutoff", "Enter a time such as 16:00");
      const days = url.searchParams.getAll("deliveryDays").map(Number);
      if (!days.length) return field(res, "deliveryDays", "Choose at least one delivery day");
      // An API from before the delivery calendar answers no cut-off.
      const branch = branches.named(res, url);
      if (branch === null) return;
      const calendar = branch ?? branches.first();
      const preview = { deliveryDate: deliveryDate(days, calendar.blackouts), timeZone: "Asia/Manila" };
      return send(res, 200, db.legacy ? preview : { ...preview, cutoff: cutoffToday(calendar, cutoff) });
    }
    if (!db.tenant) return problem(res, 404, "Not found");
    // The delivery calendar (plan PI7); an API from before it has none of these paths.
    if (db.legacy && /^\/(settings\/delivery-calendar(\/|$)|resellers\/\d+\/delivery-days$)/.test(path)) return problem(res, 404, "Not found");
    if (onlinePayments.owns(path)) return onlinePayments.answer(req, res, path);
    if (notifications.owns(path)) return notifications.answer(req, res, url, path);
    if (sms.owns(path)) return sms.answer(req, res, url, path);
    if (payments.owns(path)) return payments.answer(req, res, url, path);
    if (branches.owns(path)) return branches.answer(req.method, res, path, await body(req));
    // What the calendar and the settings are of: the branch named, or the first.
    const ofSettings = path.startsWith("/settings") ? branches.named(res, url) : undefined;
    if (ofSettings === null) return;
    const calendar = ofSettings ?? branches.first();
    if (path === "/settings/delivery-calendar" && req.method === "GET") return send(res, 200, calendarView(calendar));
    if (path === "/settings/delivery-calendar/cutoffs" && req.method === "PUT") {
      const cutoffs = (await body(req))?.cutoffs;
      if (!Array.isArray(cutoffs)) return field(res, "cutoffs", "must not be null");
      if (cutoffs.length > 7) return field(res, "cutoffs", "size must be between 0 and 7");
      const errors = {};
      cutoffs.forEach((c, i) => {
        if (!Number.isInteger(c?.day) || c.day < 1 || c.day > 7) errors[`cutoffs[${i}].day`] = "must be between 1 and 7";
        if (typeof c?.cutoff !== "string" || !/^([01]\d|2[0-3]):[0-5]\d$/.test(c.cutoff)) errors[`cutoffs[${i}].cutoff`] = "Enter a time such as 16:00";
      });
      if (Object.keys(errors).length) return problem(res, 422, "Check the submitted fields", errors);
      if (new Set(cutoffs.map((c) => c.day)).size !== cutoffs.length) return field(res, "cutoffs", "Give each day one cut-off");
      calendar.cutoffs = Object.fromEntries(cutoffs.map((c) => [c.day, `${c.cutoff}:00`]));
      return send(res, 200, calendarView(calendar));
    }
    if ((x = m(/^\/settings\/delivery-calendar\/blackouts\/([^/]+)$/))) {
      const date = decodeURIComponent(x[1]);
      if (req.method === "DELETE") {
        if (!isDate(date)) return field(res, "date", "Enter a date such as 2026-11-05");
        // A day before today is not listed, so it is not found either.
        if (date < manilaToday() || !calendar.blackouts.some((b) => b.date === date)) return problem(res, 404, "Not found");
        calendar.blackouts = calendar.blackouts.filter((b) => b.date !== date);
        return send(res, 204);
      }
      if (req.method === "PUT") {
        const label = (await body(req))?.label ?? "";
        const errors = {};
        if (!isDate(date)) errors.date = "Enter a date such as 2026-11-05";
        else if (date < manilaToday()) errors.date = "Choose today or a later day";
        else if (date > twoYearsAfter(manilaToday())) errors.date = "Choose a day within the next two years";
        if (typeof label !== "string" || label.length > 80) errors.label = "size must be between 0 and 80";
        if (Object.keys(errors).length) return problem(res, 422, "Check the submitted fields", errors);
        const existing = calendar.blackouts.find((b) => b.date === date);
        if (existing) existing.label = label.trim();
        else calendar.blackouts.push({ date, label: label.trim() });
        return send(res, 200, calendarView(calendar));
      }
    }
    if ((x = m(/^\/resellers\/(\d+)\/delivery-days$/)) && req.method === "PUT") {
      const r = db.resellers.find((q) => q.id === Number(x[1]));
      if (!r) return problem(res, 404, "Not found");
      const days = (await body(req))?.deliveryDays;
      if (!Array.isArray(days) || days.some((d) => !Number.isInteger(d) || d < 1 || d > 7)) return field(res, "deliveryDays", "must be between 1 and 7");
      if (days.some((d) => !calendarFor(r).deliveryDays.includes(d))) return field(res, "deliveryDays", "Choose from the days you deliver");
      r.deliveryDays = [...new Set(days)].sort((a, b) => a - b);
      // Like the API, the answer has lastOrderAt: null, whatever the reseller has ordered.
      return send(res, 200, ofOne(r));
    }
    if ((x = m(/^\/resellers\/(\d+)\/branch$/)) && req.method === "PUT") {
      const r = !db.legacy && db.resellers.find((q) => q.id === Number(x[1]));
      if (!r) return problem(res, 404, "Not found");
      const input = (await body(req)) ?? {};
      const branch = input.branchId === undefined ? field(res, "branchId", "must not be null") : branches.joined(res, input);
      if (!branch) return;
      if (branch.id !== r.branchId) {
        audited({ action: "reseller_branch_changed", resellerName: r.name, branchId: branch.id, changes: [{ field: "branch", from: branches.byId(r.branchId).name, to: branch.name }] });
        r.branchId = branch.id;
      }
      // Like the API, the answer has lastOrderAt: null, whatever the reseller has ordered.
      return send(res, 200, ofOne(r));
    }
    if (path === "/settings/order-window" && req.method === "PUT") {
      const window = checkedWindow(res, await body(req));
      if (!window) return;
      Object.assign(db.tenant, window);
      return send(res, 200, db.tenant);
    }
    if (path === "/settings") {
      if (req.method === "PUT") {
        const input = await body(req);
        Object.assign(db.tenant, { name: input.name, cutoff: `${input.cutoff.slice(0, 5)}:00`, deliveryDays: input.deliveryDays });
      }
      return send(res, 200, db.tenant);
    }
    if (path === "/staff" && req.method === "GET") {
      return send(res, 200, { staff: db.staff, invitations: db.invitations });
    }
    if (path === "/staff/invitations" && req.method === "POST") {
      const email = String((await body(req))?.email ?? "").trim();
      if (email.length > 254 || !ADDRESS.test(email)) return field(res, "email", "Enter an email address such as maria@gmail.com");
      const address = email.toLowerCase();
      const existing = db.invitations.find((i) => i.email === address);
      if (existing) {
        Object.assign(existing, { invitedAt: now(), expiresAt: invitationExpiry() });
        return send(res, 200, existing);
      }
      if (db.staff.length + db.invitations.length >= MAX_PEOPLE) return problem(res, 409, `A business can have at most ${MAX_PEOPLE} staff and open invitations`);
      const invitation = { id: db.nextId++, email: address, invitedAt: now(), expiresAt: invitationExpiry() };
      db.invitations.push(invitation);
      return send(res, 201, invitation);
    }
    if ((x = m(/^\/staff\/invitations\/(\d+)$/)) && req.method === "DELETE") {
      if (!db.invitations.some((i) => i.id === Number(x[1]))) return problem(res, 404, "Not found");
      db.invitations = db.invitations.filter((i) => i.id !== Number(x[1]));
      return send(res, 204);
    }
    if ((x = m(/^\/staff\/(\d+)$/)) && req.method === "DELETE") {
      if (!db.staff.some((s) => s.id === Number(x[1]))) return problem(res, 404, "Not found");
      db.staff = db.staff.filter((s) => s.id !== Number(x[1]));
      return send(res, 204);
    }
    if (path === "/audit-log" && req.method === "GET") {
      // An API from before staff, or from before the log, has no such path.
      if (db.legacy || db.noAuditLog) return problem(res, 404, "Not found");
      const area = url.searchParams.get("area");
      if (area !== null && !AUDIT_AREA.some(([, name]) => name === area)) return field(res, "area", "Use catalog, resellers, settings, staff, quotes or purchasing");
      // The log has no search: a q is ignored like any parameter it does not know.
      const paging = new URL(url);
      paging.searchParams.delete("q");
      return pageOf(res, paging, db.audit.filter((e) => area === null || auditArea(e.action) === area), AUDIT_LIST);
    }
    // Reports (plan PI8); an API from before them has none of these paths.
    if ((x = m(/^\/exports\/([^/]+)$/)) && req.method === "GET") {
      if (db.legacy) return problem(res, 404, "Not found");
      const period = readPeriod(res, url);
      const branch = period && branches.named(res, url);
      return branch === null ? undefined : exportFile(res, x[1], { ...period, branch });
    }
    if ((x = m(/^\/resellers\/(\d+)\/statement$/)) && req.method === "GET") {
      if (db.legacy) return problem(res, 404, "Not found");
      const period = readPeriod(res, url);
      if (!period) return;
      const reseller = db.resellers.find((r) => r.id === Number(x[1]));
      if (!reseller) return problem(res, 404, "Not found");
      return send(res, 200, statementOf(reseller, period));
    }
    // Imports (plan PI8); an API from before them has neither path.
    if ((x = m(/^\/imports\/(products|resellers)$/)) && req.method === "POST") {
      if (db.legacy) return problem(res, 404, "Not found");
      return importRows(res, x[1], await body(req));
    }
    if (/^\/units(\/|$)/.test(path)) {
      // An API from before units has none of these paths.
      if (db.legacy) return problem(res, 404, "Not found");
      if (path === "/units" && req.method === "GET") return send(res, 200, unitViews());
      const current = (x = m(/^\/units\/(\d+)$/)) && db.units.find((u) => u.id === Number(x[1]));
      if (x && !current) return problem(res, 404, "Not found");
      const input = await body(req);
      const checked = checkedUnit(res, input, current);
      if (!checked) return;
      if (current) {
        Object.assign(current, checked);
        for (const p of db.products.filter((p) => p.unitId === current.id)) sell(p, current);
        return send(res, 200, unitViews().find((u) => u.id === current.id));
      }
      if (db.units.length >= MAX_UNITS) return problem(res, 409, `A business has at most ${MAX_UNITS} units`);
      const unit = { id: db.units.length + 1, code: null, name: checked.name, fractional: input.fractional === true, active: true };
      db.units.push(unit);
      return send(res, 201, unitViews().find((u) => u.id === unit.id));
    }
    if (stock.owns(path)) return stock.answer(req, res, url, path, await body(req));
    if (production.owns(path)) return production.answer(req.method, res, url, path, await body(req));
    if (purchasing.owns(path)) return purchasing.answer(req.method, res, url, path, await body(req));
    if (recipes.owns(path)) return recipes.answer(req.method, res, url, path, await body(req));
    if (path === "/products") {
      if (req.method === "POST") {
        const input = await body(req);
        const unit = checkedProductUnit(res, input);
        return unit && send(res, 201, productView(addProduct(input, unit)));
      }
      return pageOf(res, url, db.products, PRODUCT_LIST);
    }
    if (path === "/products/not-for-sale" && req.method === "POST") {
      // An API from before recipes reads this as a product's own path, which takes no POST.
      if (db.legacy) return problem(res, 405, "Method Not Allowed");
      return addNotForSale(res, (await body(req)) ?? {});
    }
    if ((x = m(/^\/products\/(\d+)$/)) && req.method === "PUT") {
      const p = db.products.find((q) => q.id === Number(x[1]));
      if (!p) return problem(res, 404, "Not found");
      const input = await body(req);
      if (input.price !== undefined) return field(res, "price", "Change a price on its selling unit");
      // Like the API, a minimum left out keeps the stored one.
      const unit = checkedProductUnit(res, input, p);
      if (!unit) return;
      if (unit.id !== p.unitId && p.sellingUnits.some((s) => s.contains > 1)) return problem(res, 409, "Base unit cannot change while the product has bigger selling units");
      if (unit.id !== p.unitId && stock.counted(p)) return problem(res, 409, "Unit cannot change once stock has been counted");
      if (unit.id !== p.unitId && recipes.use(p)) return problem(res, 409, "Unit cannot change while a recipe makes or uses this product");
      if (unit.id !== p.unitId && purchasing.bought(p)) return problem(res, 409, "Unit cannot change once the product is on a purchase order");
      const { name, active = p.active, minOrderQuantity = p.minOrderQuantity } = input;
      return send(res, 200, productView(sell(Object.assign(p, { name, active, minOrderQuantity }), unit)));
    }
    if ((x = m(/^\/products\/(\d+)\/variants(?:\/(\d+))?$/)) && req.method === (x[2] ? "PUT" : "POST")) {
      // An API from before variants has neither path.
      const product = !db.legacy && db.products.find((p) => p.id === Number(x[1]));
      if (!product) return problem(res, 404, "Not found");
      const input = (await body(req)) ?? {};
      if (!x[2]) return addVariant(res, product, input);
      const variant = product.variants.find((v) => v.id === Number(x[2]));
      return variant ? saveVariant(res, product, variant, input) : problem(res, 404, "Not found");
    }
    if ((x = m(/^\/products\/(\d+)\/selling-units(?:\/(\d+))?$/)) && req.method === (x[2] ? "PUT" : "POST")) {
      // An API from before selling units has neither path.
      const product = !db.legacy && db.products.find((p) => p.id === Number(x[1]));
      if (!product) return problem(res, 404, "Not found");
      const input = (await body(req)) ?? {};
      if (!x[2]) return addSellingUnit(res, product, input);
      const sold = sellingUnitAt(x[1], x[2]);
      return sold ? saveSellingUnit(res, product, sold, input) : problem(res, 404, "Not found");
    }
    if (path === "/resellers") {
      if (req.method === "POST") {
        const input = await body(req);
        const mobile = normalMobile(input.mobile);
        if (!mobile) return field(res, "mobile", "Enter a Philippine mobile number");
        if (db.resellers.some((r) => r.mobile === mobile)) return problem(res, 409, "A record with those details already exists");
        const branch = branches.joined(res, input);
        if (!branch) return;
        const r = addReseller(input.name, mobile, branch.id);
        return send(res, 201, ofOne(r));
      }
      return pageOf(res, url, db.resellers, RESELLER_LIST);
    }
    if (path === "/price-tiers") {
      if (req.method === "POST") {
        const checked = checkedTier(res, await body(req));
        if (!checked) return;
        const tier = { id: db.nextId++, ...checked };
        db.tiers.push(tier);
        return send(res, 201, { id: tier.id, name: tier.name, active: tier.active });
      }
      return send(res, 200, tierViews());
    }
    if ((x = m(/^\/price-tiers\/(\d+)$/)) && req.method === "PUT") {
      const tier = db.tiers.find((t) => t.id === Number(x[1]));
      if (!tier) return problem(res, 404, "Not found");
      const checked = checkedTier(res, await body(req), tier);
      if (!checked) return;
      Object.assign(tier, checked);
      return send(res, 200, { id: tier.id, name: tier.name, active: tier.active });
    }
    if ((x = m(/^\/price-tiers\/(\d+)\/prices$/))) {
      const tier = db.tiers.find((t) => t.id === Number(x[1]));
      return tier ? send(res, 200, tierPricesView(tier)) : problem(res, 404, "Not found");
    }
    if ((x = m(/^\/products\/(\d+)\/selling-units\/(\d+)\/tier-prices\/(\d+)$/)) && ["PUT", "DELETE"].includes(req.method)) {
      if (db.legacy) return problem(res, 404, "Not found");
      return putTierPrice(req, res, sellingUnitAt(x[1], x[2]), db.tiers.find((t) => t.id === Number(x[3])));
    }
    if ((x = m(/^\/resellers\/(\d+)\/price-tier$/)) && req.method === "PUT") {
      const r = db.resellers.find((q) => q.id === Number(x[1]));
      if (!r) return problem(res, 404, "Not found");
      const { priceTierId } = (await body(req)) ?? {};
      if (priceTierId !== null) {
        const tier = db.tiers.find((t) => t.id === priceTierId);
        if (!tier) return problem(res, 404, "Not found");
        if (!tier.active) return field(res, "priceTierId", "Price tier is not active");
      }
      r.priceTierId = priceTierId;
      // Like the API, a tier change answers with lastOrderAt: null, whatever the reseller has ordered.
      return send(res, 200, ofOne(r));
    }
    if ((x = m(/^\/resellers\/(\d+)\/(block|unblock|reissue-link)$/))) {
      const r = db.resellers.find((q) => q.id === Number(x[1]));
      if (!r) return problem(res, 404, "Not found");
      if (x[2] === "block") r.status = "blocked";
      if (x[2] === "unblock") r.status = r.lastOrderAt ? "active" : "invited";
      if (x[2] === "reissue-link") {
        r.token = token();
        r.orderLink = `${process.env.PUBLIC_URL}/order/${r.token}`;
        r.linkExpiresAt = linkExpiry();
      }
      return send(res, 200, ofOne(r));
    }
    if ((x = m(/^\/orders\/(\d+)\/discrepancy(?:\/(approve|decline))?$/))) {
      const o = db.orders.find((y) => y.id === Number(x[1]));
      if (!o) return problem(res, 404, "Not found");
      if (x[2]) return resolveReport(req, res, o, "owner", x[2]);
      if (req.method === "POST") return fileReport(res, o, "owner", await body(req));
      const report = reportFor(o);
      return report ? send(res, 200, reportView(report)) : problem(res, 404, "Not found");
    }
    if (path === "/discrepancies") {
      const status = url.searchParams.get("status");
      if (status !== null && !["open", "approved", "declined"].includes(status)) return field(res, "status", "Use open, approved or declined");
      const found = db.reports.filter((r) => !status || r.status === status);
      return send(res, 200, [...found].reverse().map(reportSummary));
    }
    if (path === "/orders") {
      const date = url.searchParams.get("date");
      const status = url.searchParams.get("status");
      if (status !== null && !["placed", "confirmed", "delivered", "cancelled"].includes(status)) return field(res, "status", "Use placed, confirmed, delivered or cancelled");
      const branch = branches.named(res, url);
      if (branch === null) return;
      return pageOf(res, url, db.orders.filter((o) => (!date || o.deliveryDate === date) && (!status || o.status === status) && (!branch || o.branchId === branch.id)), ORDER_LIST);
    }
    // The orders of one delivery date, or of every date, by status. The API from before paging has no such endpoint.
    if (path === "/orders/counts") {
      if (db.legacy) return problem(res, 404, "Not found");
      const date = url.searchParams.get("date");
      const branch = branches.named(res, url);
      if (branch === null) return;
      const of = db.orders.filter((o) => (!date || o.deliveryDate === date) && (!branch || o.branchId === branch.id));
      const count = (status) => {
        const rows = of.filter((o) => o.status === status);
        return { count: rows.length, total: pesos(rows.reduce((sum, o) => sum + o.total, 0)) };
      };
      const open = of.filter((o) => o.status === "placed" || o.status === "confirmed").map((o) => o.deliveryDate).sort();
      return send(res, 200, { placed: count("placed"), confirmed: count("confirmed"), delivered: count("delivered"), cancelled: count("cancelled"), earliestOpenDeliveryDate: open[0] ?? null });
    }
    if ((x = m(/^\/orders\/(\d+)(?:\/(confirm|cancel|deliver|mark-paid))?$/))) {
      const o = db.orders.find((q) => q.id === Number(x[1]));
      if (!o) return problem(res, 404, "Not found");
      if (!x[2]) return send(res, 200, orderView(o));
      const target = { confirm: "confirmed", cancel: "cancelled", deliver: "delivered", "mark-paid": "paid" }[x[2]];
      const input = x[2] === "deliver" ? await body(req) : undefined;
      if (!transition(o, target, "owner", input?.paid)) return problem(res, 409, `Order is now ${o.status}`);
      if (["confirm", "cancel"].includes(x[2])) sms.changed(o, target);
      return send(res, 200, orderView(o));
    }
    if (path === "/quotes" && req.method === "POST") {
      const input = await body(req);
      const r = db.resellers.find((y) => y.id === input.resellerId);
      if (!r) return problem(res, 404, "Not found");
      if (r.status === "blocked") return field(res, "resellerId", "This reseller is blocked");
      if (!input.expiresOn || input.expiresOn < manilaToday()) return field(res, "expiresOn", "Choose today or a later day");
      const lines = pricedLines(res, input, r);
      if (!lines) return;
      const q = {
        id: db.nextId++,
        number: db.nextQuote++,
        resellerId: r.id,
        createdAt: now(),
        deliveryDate: dateFor(r),
        expiresOn: input.expiresOn,
        status: "draft",
        total: sumTotals(lines),
        note: input.note ?? "",
        acceptedOrderId: null,
        sentAt: null,
        acceptedAt: null,
        declinedAt: null,
        cancelledAt: null,
        lines,
      };
      db.quotes.push(q);
      return send(res, 201, quoteView(q));
    }
    if (path === "/quotes") {
      const status = url.searchParams.get("status");
      if (status !== null && !["draft", "sent", "accepted", "declined", "expired", "cancelled"].includes(status)) return field(res, "status", "Use draft, sent, accepted, declined, expired or cancelled");
      const reseller = url.searchParams.get("resellerId");
      const found = db.quotes.filter((q) => (!status || quoteStatus(q) === status) && (!reseller || q.resellerId === Number(reseller)));
      return pageOf(res, url, found, QUOTE_LIST);
    }
    if (path === "/quotes/counts") {
      if (db.legacy) return problem(res, 404, "Not found");
      const count = (status) => db.quotes.filter((q) => quoteStatus(q) === status).length;
      return send(res, 200, { draft: count("draft"), sent: count("sent"), accepted: count("accepted"), declined: count("declined"), expired: count("expired"), cancelled: count("cancelled") });
    }
    if ((x = m(/^\/quotes\/(\d+)(?:\/(send|cancel))?$/))) {
      const q = db.quotes.find((y) => y.id === Number(x[1]));
      if (!q) return problem(res, 404, "Not found");
      if (!x[2]) return send(res, 200, quoteView(q));
      const current = quoteStatus(q);
      if (x[2] === "send") {
        if (current !== "draft") return problem(res, 409, `Quote is now ${current}`);
        Object.assign(q, { status: "sent", sentAt: now() });
      } else {
        if (current !== "draft" && current !== "sent") return problem(res, 409, `Quote is now ${current}`);
        Object.assign(q, { status: "cancelled", cancelledAt: now() });
      }
      return send(res, 200, quoteView(q));
    }
    if (path === "/production-run") {
      const date = url.searchParams.get("date");
      const branch = branches.named(res, url);
      if (branch === null) return;
      const due = db.orders.filter((o) => o.deliveryDate === date && (!branch || o.branchId === branch.id));
      const confirmed = due.filter((o) => o.status === "confirmed");
      const lines = new Map();
      for (const o of confirmed)
        for (const l of o.lines) {
          const { name: productName, variants } = db.products.find((p) => p.id === l.productId);
          const row = lines.get(l.variantId) ?? { productId: l.productId, productName, variantId: l.variantId, variantLabel: variants.find((v) => v.id === l.variantId).label, unit: l.baseUnit, quantity: 0, orderCount: 0 };
          row.quantity = threeDecimals(row.quantity + baseQuantity(l));
          // An order by the case and by the pack is one order.
          if (l === o.lines.find((other) => other.variantId === l.variantId)) row.orderCount += 1;
          lines.set(l.variantId, row);
        }
      return send(res, 200, {
        date,
        ...recipes.ofDay(date, [...lines.values()].sort((a, b) => a.productId - b.productId || a.variantId - b.variantId), branch),
        unconfirmedCount: due.filter((o) => o.status === "placed").length,
      });
    }
    return problem(res, 404, "Not found");
  } catch (error) {
    console.error(error);
    return problem(res, 500, "The request could not be completed");
  }
}).listen(port, "127.0.0.1", () => console.log(`fake api on ${port}`));
