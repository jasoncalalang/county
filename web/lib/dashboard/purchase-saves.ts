import type { BranchView, PurchaseOrderInput, PurchaseOrderView } from "../api-types";
import type { Verbs } from "./api";
import { branchLabel, OTHER_BRANCH } from "./branches";
import { sendSave } from "./conflicts";
import { fieldErrors, hasStatus, unexpectedFailure } from "./errors";
import { underRow } from "./form-rows";
import { otherBranch, sameDraft, type PurchaseDraft, type PurchaseErrors, type RowErrors } from "./purchase-form";
import { purchaseTitle } from "./purchase-orders";
import type { SaveKey } from "./stock-forms";

// What the saves of a purchase order do to the page they are made on (plan PI14).

type PurchaseApi = Pick<Verbs, "get" | "post" | "put">;

/** What a save of the form came to. */
export type PurchaseSave =
  | { kind: "saved"; order: PurchaseOrderView }
  /** An earlier press was saved, and the form has changed since: it is the form of that draft now. */
  | { kind: "earlier"; order: PurchaseOrderView; message: string }
  /** It is no draft any more: there is nothing left to save. */
  | { kind: "over"; order: PurchaseOrderView; message: string }
  | { kind: "refused"; errors: PurchaseErrors };

/** What ordering, closing or cancelling came to: the purchase order now, null when that is not known, and what to say. */
export interface PurchaseMove {
  order: PurchaseOrderView | null;
  message: string | null;
  refused: boolean;
}

const pathOf = (id: number): string => `/purchase-orders/${id}`;

/** A body that was cut off is read as {}: what it did is not known. */
async function answered(answer: Promise<PurchaseOrderView>): Promise<PurchaseOrderView> {
  const order = await answer;
  if (!order.id) throw new Error("The answer does not hold the purchase order");
  return order;
}

const readAgain = (api: PurchaseApi, id: number) => answered(api.get<PurchaseOrderView>(pathOf(id)));

/** Saves a new purchase order under the form's one key, which ends once an answer says what was saved. */
export async function createPurchase(api: PurchaseApi, key: SaveKey, draft: PurchaseDraft, input: PurchaseOrderInput, branches: BranchView[] = []): Promise<PurchaseSave> {
  try {
    const order = await answered(api.post<PurchaseOrderView>("/purchase-orders", { ...input, idempotencyKey: key.current() }));
    key.settled();
    if (sameDraft(input, order)) return { kind: "saved", order };
    const message = otherBranch(input, order)
      ? `This purchase order was already saved for ${branchLabel(branches, order) ?? OTHER_BRANCH}. Its branch cannot be changed: cancel it and write another.`
      : `An earlier press was saved as PO ${order.number}. Your later changes are not in it: check them and press Save`;
    return { kind: "earlier", order, message };
  } catch (error) {
    return { kind: "refused", errors: purchaseFailure(error, draft) };
  }
}

/** Saves the whole of a draft that is stored. */
export async function editPurchase(api: PurchaseApi, id: number, draft: PurchaseDraft, input: PurchaseOrderInput): Promise<PurchaseSave> {
  try {
    return { kind: "saved", order: await answered(api.put<PurchaseOrderView>(pathOf(id), input)) };
  } catch (error) {
    if (!hasStatus(error, 409)) return { kind: "refused", errors: purchaseFailure(error, draft) };
  }
  try {
    const order = await readAgain(api, id);
    return { kind: "over", order, message: `${nowIs(order)}: your changes were not saved` };
  } catch (error) {
    return { kind: "refused", errors: purchaseFailure(error, draft) };
  }
}

const nowIs = ({ status }: PurchaseOrderView): string => `This purchase order is now ${status}`;

/** `lines[2].quantity`: the lines of the request are the rows of the form, in their order. */
const LINE_FIELD = /^lines\[(\d+)\]\.(\w+)$/;
const ROW_FIELDS: Record<string, keyof RowErrors> = { variantId: "goods", unitId: "unit", contains: "contains", quantity: "quantity", cost: "cost" };

/** What a refused save shows; nothing for a 401, already on its way to sign-in. */
function purchaseFailure(error: unknown, draft: PurchaseDraft): PurchaseErrors {
  if (hasStatus(error, 404)) return { form: "The supplier, an item or a unit no longer exists. Reload and try again." };
  const fields = fieldErrors(error);
  if (!fields) {
    const form = unexpectedFailure(error);
    return form ? { form } : {};
  }
  const errors: PurchaseErrors = {};
  for (const [name, message] of Object.entries(fields)) {
    const [, index, of] = LINE_FIELD.exec(name) ?? [];
    const row = draft.rows[Number(index)];
    if (row && Object.hasOwn(ROW_FIELDS, of)) errors.rows = underRow(errors.rows, row.key, ROW_FIELDS[of], message);
    else if (name === "branchId" || name === "supplierId" || name === "expectedOn" || name === "note" || name === "lines") errors[name] = message;
    else errors.form ??= message;
  }
  return errors;
}

/** Orders the draft as the page shows it. */
export function orderPurchase(api: PurchaseApi, shown: PurchaseOrderView): Promise<PurchaseMove> {
  return moved(api, shown, "ordered", () => api.post<PurchaseOrderView>(`${pathOf(shown.id)}/order`, { revision: shown.revision }));
}

export function closePurchase(api: PurchaseApi, shown: PurchaseOrderView): Promise<PurchaseMove> {
  return moved(api, shown, "closed", () => api.post<PurchaseOrderView>(`${pathOf(shown.id)}/close`));
}

export function cancelPurchase(api: PurchaseApi, shown: PurchaseOrderView): Promise<PurchaseMove> {
  return moved(api, shown, "cancelled", () => api.post<PurchaseOrderView>(`${pathOf(shown.id)}/cancel`));
}

/** After a conflict it is read again, and that says why: never the sentence of the refusal, unless nothing moved. */
async function moved(api: PurchaseApi, shown: PurchaseOrderView, done: string, send: () => Promise<PurchaseOrderView>): Promise<PurchaseMove> {
  const outcome = await sendSave(() => answered(send()), { again: () => readAgain(api, shown.id), over: () => null, moved: (now) => whyRefused(shown, now) });
  if (outcome.kind === "saved") return { order: outcome.result, message: `${purchaseTitle(shown.number)} ${done}`, refused: false };
  if (outcome.kind === "failed") return { order: null, message: unexpectedFailure(outcome.error), refused: true };
  return { order: outcome.now, message: outcome.message, refused: true };
}

function whyRefused(shown: PurchaseOrderView, now: PurchaseOrderView): string | null {
  if (now.status !== shown.status) return nowIs(now);
  return now.revision === shown.revision ? null : "This draft was changed in another window: check it before ordering";
}
