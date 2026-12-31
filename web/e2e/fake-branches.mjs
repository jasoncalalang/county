// The branches (plan PI15) of the in-memory API in fake-api.mjs: each has a calendar of its own, and
// the API's rules of what one is called, how many there are and what keeps one from closing.

/** The branch a business has from the start; its cut-off and days are the business's. */
const FIRST = 1;
const MAX_OPEN = 10;
const MAX_ALL = 20;
const NAME_MAX = 40;
const BRANCHES = /^\/branches(?:\/(\d+)(\/close)?)?$/;
const CLOSED = "This branch is closed";

/** What is kept of branches at the start: fake-api.mjs keeps it with the rest and drops it on a reset. */
export const oneBranch = () => [{ id: FIRST, name: "Main", active: true, cutoffs: {}, blackouts: [] }];

/** Branches over the fake's records. `db` reads them now; `held` says whether any goods are at one. */
export function fakeBranches(db, { send, problem, field, audit, held }) {
  const all = () => db().branches;
  const open = () => all().filter(({ active }) => active);
  const byId = (id) => all().find((branch) => branch.id === Number(id));
  /** When a branch delivers: the first one's days are the ones of the business. */
  const calendarOf = (branch) => (branch.id === FIRST ? { ...branch, cutoff: db().tenant.cutoff, deliveryDays: db().tenant.deliveryDays } : branch);
  const view = (branch) => {
    const { id, name, active, cutoff, deliveryDays } = calendarOf(branch);
    return { id, name, cutoff, deliveryDays, active, first: id === FIRST };
  };

  /** The branch the address names, undefined when it names none, and null once it has refused. */
  function named(res, url) {
    const text = url.searchParams.get("branchId");
    if (text === null) return undefined;
    if (!/^[1-9]\d*$/.test(text)) return field(res, "branchId", "Choose a branch"), null;
    return byId(text) ?? (problem(res, 404, "Not found"), null);
  }
  /** Where something new is put: the open branch it names, or the only one there is; null once it has refused. */
  function joined(res, { branchId }) {
    if (branchId === undefined && all().length > 1) return field(res, "branchId", "Choose a branch"), null;
    const branch = branchId === undefined ? all()[0] : byId(branchId);
    if (!branch) return problem(res, 404, "Not found"), null;
    return branch.active ? branch : (field(res, "branchId", CLOSED), null);
  }
  /** Where stock moves: the open branch the body names; null once it has refused. */
  function moving(res, { branchId }) {
    if (branchId === undefined) return field(res, "branchId", "must not be null"), null;
    const branch = byId(branchId);
    if (!branch) return problem(res, 404, "Not found"), null;
    return branch.active ? branch : (problem(res, 409, CLOSED), null);
  }

  /** The name as it is stored, or null once it has refused. */
  function checkedName(res, input, current) {
    const name = typeof input.name === "string" ? input.name.trim() : "";
    if (!name) return field(res, "name", "Enter a name"), null;
    if (name.length > NAME_MAX) return field(res, "name", `Use at most ${NAME_MAX} characters`), null;
    const taken = open().some((branch) => branch !== current && branch.name.toLowerCase() === name.toLowerCase());
    return taken ? (problem(res, 409, "An open branch already has this name"), null) : name;
  }
  function add(res, input) {
    const name = checkedName(res, input);
    if (name === null) return undefined;
    if (all().length >= MAX_ALL) return problem(res, 409, `A business has at most ${MAX_ALL} branches, closed ones included`);
    if (open().length >= MAX_OPEN) return problem(res, 409, `A business has at most ${MAX_OPEN} open branches`);
    const { cutoff, deliveryDays } = calendarOf(all()[0]);
    const branch = { id: all().length + 1, name, active: true, cutoff, deliveryDays, cutoffs: {}, blackouts: [] };
    all().push(branch);
    audit({ action: "branch_created", branchId: branch.id });
    return send(res, 201, view(branch));
  }
  function change(res, branch, input) {
    if (!branch.active) return problem(res, 409, CLOSED);
    const name = checkedName(res, input, branch);
    if (name === null) return undefined;
    branch.name = name;
    Object.assign(branch.id === FIRST ? db().tenant : branch, { cutoff: `${input.cutoff.slice(0, 5)}:00`, deliveryDays: input.deliveryDays });
    audit({ action: "branch_updated", branchId: branch.id });
    return send(res, 200, view(branch));
  }
  function whyOpen({ id }) {
    const at = (each) => each.branchId === id;
    if (id === FIRST) return "The first branch is always open";
    if (db().resellers.some(at)) return "This branch still has resellers: move them to another branch first";
    if (db().orders.some((o) => at(o) && ["placed", "confirmed"].includes(o.status))) return "This branch still has open orders: deliver or cancel them first";
    if (db().purchases.some((p) => at(p) && ["draft", "ordered"].includes(p.status))) return "This branch still has open purchase orders: close or cancel them first";
    return held(id) ? "This branch still has stock: bring every count and every lot to 0 first" : null;
  }
  function close(res, branch) {
    const why = branch.active ? whyOpen(branch) : CLOSED;
    if (why) return problem(res, 409, why);
    branch.active = false;
    audit({ action: "branch_closed", branchId: branch.id });
    return send(res, 200, view(branch));
  }

  return {
    byId,
    calendarOf,
    named,
    joined,
    moving,
    /** The ids a list is kept to: the branch named, or every open one. */
    listed: (branch) => (branch ? [branch.id] : open().map(({ id }) => id)),
    /** The one branch a figure of stock can be of: the one named, or the only open one; null while there are more. */
    one: (branch) => branch?.id ?? (open().length === 1 ? open()[0].id : null),
    first: () => all()[0],
    owns: (path) => BRANCHES.test(path),
    answer(method, res, path, input) {
      // An API from before branches has none of these paths.
      if (db().legacy) return problem(res, 404, "Not found");
      const [, id, closing] = BRANCHES.exec(path);
      if (!id) return method === "POST" ? add(res, input ?? {}) : send(res, 200, all().map(view));
      const branch = byId(id);
      if (!branch) return problem(res, 404, "Not found");
      return closing ? close(res, branch) : change(res, branch, input ?? {});
    },
  };
}
