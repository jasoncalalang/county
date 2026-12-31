// Lots and expiry (plan PI12) of the in-memory API in fake-api.mjs: goods of a variant at a branch with one code
// and one expiry date, under the stock that fake-stock.mjs keeps, and what the API refuses of them.

const MAX_CODE = 40;
const MAX_WITH_STOCK = 50;
const EXPIRING_DAYS = [7, 30, 60, 90];
const MAX_EXPIRING = 100;
const MAX_WITHOUT_LOT = 50;
const EARLIEST = "2000-01-01";
const YEARS_AHEAD = 10;
const FIRST_ID = 5000;
const three = (n) => Math.round(n * 1000) / 1000;
/** By date, the undated last, and then the older lot. */
const firstToExpire = (a, b) => (a.expiresOn ?? "9999").localeCompare(b.expiresOn ?? "9999") || a.id - b.id;

/** Lots over the fake's records; `today` answers the day in Manila, and `stock` is what fake-stock.mjs does with a level. */
export function fakeLots(db, { send, problem, field, now, today, audit, branches, stock }) {
  const { ADDS, REMOVES, amountProblem, moveByHand, ofBranch, productOf, productView, levelOf, move, rowsOf } = stock;
  const ofVariant = (variantId, ...branchIds) => db().stock.lots.filter((lot) => lot.variantId === variantId && branchIds.includes(lot.branchId) && lot.onHand > 0).sort(firstToExpire);
  const lotBy = (id) => db().stock.lots.find((lot) => lot.id === id);
  const expired = ({ expiresOn }) => expiresOn !== null && expiresOn < today();
  const view = ({ id, variantId, branchId, code, expiresOn, onHand }) => ({ id, variantId, branchId, code, expiresOn, onHand, expired: expired({ expiresOn }), daysLeft: expiresOn && (Date.parse(expiresOn) - Date.parse(today())) / 86_400_000 });
  const sum = (lots) => three(lots.reduce((all, lot) => all + lot.onHand, 0));
  const inLots = (variantId, branchId) => sum(ofVariant(variantId, branchId));

  /** The API's word against the date off a pack, or null. */
  function dateProblem(expiresOn) {
    if (expiresOn === null) return null;
    const latest = `${Number(today().slice(0, 4)) + YEARS_AHEAD}${today().slice(4)}`;
    return expiresOn < EARLIEST || expiresOn > latest ? "Check the year" : null;
  }
  const named = (variantId, branchId, code, expiresOn) => db().stock.lots.find((lot) => lot.variantId === variantId && lot.branchId === branchId && lot.code.toLowerCase() === code.toLowerCase() && lot.expiresOn === expiresOn);
  function made(variantId, branchId, code, expiresOn) {
    const lot = { id: FIRST_ID + db().stock.lots.length, variantId, branchId, code, expiresOn, onHand: 0, createdAt: now() };
    db().stock.lots.push(lot);
    return lot;
  }

  const notByLot = (res, variantId) => !productOf(variantId).lotsTracked && (problem(res, 409, "Lots are not tracked for this product"), true);
  const full = (res, variantId, branchId) => ofVariant(variantId, branchId).length >= MAX_WITH_STOCK && (problem(res, 409, `This variant already has ${MAX_WITH_STOCK} lots with stock`), true);

  /** Whether a lot may have the code and the date; false once it has refused. `names` is what the request calls the two. */
  function wellNamed(res, code, expiresOn, names = { code: "code", expiresOn: "expiresOn" }) {
    if (!code && expiresOn === null) return field(res, names.code, "Give a lot code or an expiry date"), false;
    if (code.length > MAX_CODE) return field(res, names.code, `Use at most ${MAX_CODE} characters`), false;
    const wrong = dateProblem(expiresOn);
    return wrong ? (field(res, names.expiresOn, wrong), false) : true;
  }

  /** How to get the lot that goods go into, there already or new; null once it has refused. */
  function lotFor(res, variantId, branchId, code, expiresOn, names) {
    if (notByLot(res, variantId) || !wellNamed(res, code, expiresOn, names)) return null;
    const there = named(variantId, branchId, code, expiresOn);
    if (!there?.onHand && full(res, variantId, branchId)) return null;
    return () => there ?? made(variantId, branchId, code, expiresOn);
  }

  function receive(res, variantId, branchId, { reason, quantity, code: typed, expiresOn = null, note = "", idempotencyKey }) {
    if (!ADDS.includes(reason)) return field(res, "reason", "Use received or returned");
    const bad = amountProblem(quantity, productOf(variantId), 0.001);
    if (bad) return field(res, "quantity", bad);
    const code = (typed ?? "").trim();
    const same = (m) => m.lotId !== null && m.lotId === named(variantId, branchId, code, expiresOn)?.id && m.change === quantity;
    return moveByHand(res, variantId, branchId, { idempotencyKey, reason, note: note.trim() }, same, (onHand) => {
      const lot = lotFor(res, variantId, branchId, code, expiresOn);
      return lot && { after: three(onHand + quantity), lot: lot() };
    });
  }
  function remove(res, lot, { reason, quantity, note = "", idempotencyKey }) {
    if (!REMOVES.includes(reason)) return field(res, "reason", "Use damaged, spoiled, lost or own_use");
    const bad = amountProblem(quantity, productOf(lot.variantId), 0.001);
    if (bad) return field(res, "quantity", bad);
    const same = (m) => m.lotId === lot.id && m.change === -quantity;
    return moveByHand(res, lot.variantId, lot.branchId, { idempotencyKey, reason, note: note.trim() }, same, (onHand) => {
      if (notByLot(res, lot.variantId)) return null;
      if (quantity > lot.onHand) return field(res, "quantity", `${lot.onHand > 0 ? `Only ${lot.onHand}` : "Nothing"} in this lot: count it instead`), null;
      return { after: three(onHand - quantity), lot };
    });
  }
  function count(res, lot, { counted, expectedOnHand, note = "", idempotencyKey }) {
    const bad = amountProblem(counted, productOf(lot.variantId), 0);
    if (bad) return field(res, "counted", bad);
    const same = (m) => m.lotId === lot.id && m.lotAfter === counted;
    return moveByHand(res, lot.variantId, lot.branchId, { idempotencyKey, reason: "count", note: note.trim() }, same, (onHand) => {
      if (notByLot(res, lot.variantId)) return null;
      if (lot.onHand !== expectedOnHand) return problem(res, 409, `This lot now holds ${lot.onHand}`), null;
      if (lot.onHand === 0 && counted > 0 && full(res, lot.variantId, lot.branchId)) return null;
      return { after: three(onHand + counted - lot.onHand), lot };
    });
  }

  /** Goods in no lot go into one: what is on hand stays, and the two lines say from where to where. */
  function sort(res, variantId, branchId, { quantity, code: typed, expiresOn = null, note = "", idempotencyKey }) {
    const bad = amountProblem(quantity, productOf(variantId), 0.001);
    if (bad) return field(res, "quantity", bad);
    const code = (typed ?? "").trim();
    const same = (m) => m.lotId !== null && m.lotId === named(variantId, branchId, code, expiresOn)?.id && m.change === quantity;
    return moveByHand(res, variantId, branchId, { idempotencyKey, reason: "lotted", note: note.trim() }, same, (onHand) => {
      const lot = lotFor(res, variantId, branchId, code, expiresOn);
      if (!lot) return null;
      const there = three(onHand - inLots(variantId, branchId));
      if (quantity > there) return field(res, "quantity", `${there > 0 ? `Only ${there}` : "Nothing"} without a lot`), null;
      move(variantId, branchId, { reason: "lotted", after: three(onHand - quantity) });
      return { after: onHand, lot: lot() };
    });
  }

  /** A lot with what it is of. */
  function detail(lot) {
    const product = productOf(lot.variantId);
    return { ...view(lot), createdAt: lot.createdAt, productId: product.id, productName: product.name, variantLabel: product.variants.find((v) => v.id === lot.variantId).label, unitName: product.unit };
  }
  /** The lots of the same code and date at the other branches, those with nothing left too. */
  const alsoAt = (lot) =>
    db()
      .stock.lots.filter((each) => each.branchId !== lot.branchId && named(lot.variantId, each.branchId, lot.code, lot.expiresOn) === each)
      .sort((a, b) => a.branchId - b.branchId)
      .map(({ id: lotId, branchId, onHand }) => ({ branchId, lotId, onHand }));
  function expiring(res, url) {
    const days = Number(url.searchParams.get("days") ?? 30);
    if (!EXPIRING_DAYS.includes(days)) return field(res, "days", "Use 7, 30, 60 or 90");
    const branch = branches.named(res, url);
    if (branch === null) return undefined;
    const at = branches.listed(branch);
    const due = db().stock.lots.filter((lot) => at.includes(lot.branchId) && lot.onHand > 0 && lot.expiresOn !== null && view(lot).daysLeft <= days).sort(firstToExpire);
    const loose = db().products.filter((p) => p.stockTracked && p.lotsTracked).flatMap((p) => rowsOf(p, branch)).filter((row) => row.withoutLot !== 0);
    return send(res, 200, { days, count: due.length, items: due.slice(0, MAX_EXPIRING).map(detail), withoutLotCount: loose.length, withoutLot: loose.slice(0, MAX_WITHOUT_LOT) });
  }

  /** Gives a lot the code and the date it should have had: no stock moves, and the audit log has both, before and after. */
  function correct(res, lot, { code: typed, expiresOn = null }) {
    const code = (typed ?? "").trim();
    if (!wellNamed(res, code, expiresOn)) return undefined;
    const there = named(lot.variantId, lot.branchId, code, expiresOn);
    if (there && there !== lot) return problem(res, 409, "Another lot has this code and date");
    if (lot.code !== code || lot.expiresOn !== expiresOn) {
      const product = productOf(lot.variantId);
      audit({
        action: "lot_corrected",
        branchId: lot.branchId,
        productName: product.name,
        variantLabel: product.variants.find((v) => v.id === lot.variantId).label,
        changes: [
          { field: "lot_code", from: lot.code, to: code },
          { field: "lot_expiry", from: lot.expiresOn ?? "", to: expiresOn ?? "" },
        ],
      });
      Object.assign(lot, { code, expiresOn });
    }
    return send(res, 200, view(lot));
  }

  function start(res, product) {
    if (!product.stockTracked) return problem(res, 409, "Track stock first");
    if (product.lotsTracked) return problem(res, 409, "Lots are already tracked");
    product.lotsTracked = true;
    return send(res, 200, productView(product));
  }
  function stop(res, product) {
    if (!product.lotsTracked) return problem(res, 409, "Lots are not tracked for this product");
    for (const lot of product.variants.flatMap(({ id }) => ofVariant(id, ...branches.listed()))) {
      const { onHand } = levelOf(lot.variantId, lot.branchId);
      move(lot.variantId, lot.branchId, { reason: "lotted", after: three(onHand - lot.onHand), lot });
      move(lot.variantId, lot.branchId, { reason: "lotted", after: onHand });
    }
    product.lotsTracked = false;
    return send(res, 200, productView(product));
  }

  return {
    ofVariant: {
      "GET lots": (res, id, url) => {
        const branch = branches.named(res, url);
        return branch === null ? undefined : send(res, 200, { items: ofVariant(id, ...branches.listed(branch)).map(view) });
      },
      "POST lots": ofBranch(receive), "POST sorts": ofBranch(sort),
    },
    ofProduct: { "POST lot-tracking/start": start, "POST lot-tracking/stop": stop },
    ofLot: { "GET lot": (res, lot) => send(res, 200, { ...detail(lot), alsoAt: alsoAt(lot) }), "PUT lot": correct, "POST removals": remove, "POST counts": count },
    expiring,
    enter: (variantId, branchId, { code, expiresOn }) => named(variantId, branchId, code, expiresOn) ?? made(variantId, branchId, code, expiresOn),
    full,
    lotFor,
    lotBy,
    view,
    inLots,
    expiredOf: (variantId, branchId) => sum(ofVariant(variantId, branchId).filter(expired)),
    /** Which lots a delivery takes and how much of each, and the rest, which no lot covers. */
    pick(variantId, branchId, quantity) {
      let withoutLot = quantity;
      const taken = [];
      for (const lot of ofVariant(variantId, branchId).filter((each) => !expired(each))) {
        const part = Math.min(withoutLot, lot.onHand);
        if (part > 0) taken.push({ lot, quantity: part });
        withoutLot = three(withoutLot - part);
      }
      return { taken, withoutLot };
    },
  };
}
