import type { PurchaseOrderInput, PurchaseOrderView } from "../api-types";
import type { Verbs } from "./api";
import type { PurchaseDraft, PurchaseErrors } from "./purchase-form";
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

/** Saves a new purchase order under the form's one key, which ends once an answer says what was saved. */
export async function createPurchase(api: PurchaseApi, key: SaveKey, draft: PurchaseDraft, input: PurchaseOrderInput): Promise<PurchaseSave> {
  void [api, key, draft, input];
  return { kind: "refused", errors: {} };
}

/** Saves the whole of a draft that is stored. */
export async function editPurchase(api: PurchaseApi, id: number, draft: PurchaseDraft, input: PurchaseOrderInput): Promise<PurchaseSave> {
  void [api, id, draft, input];
  return { kind: "refused", errors: {} };
}

/** Orders the draft as the page shows it. */
export async function orderPurchase(api: PurchaseApi, shown: PurchaseOrderView): Promise<PurchaseMove> {
  void [api, shown];
  return { order: null, message: null, refused: false };
}

export async function closePurchase(api: PurchaseApi, shown: PurchaseOrderView): Promise<PurchaseMove> {
  void [api, shown];
  return { order: null, message: null, refused: false };
}

export async function cancelPurchase(api: PurchaseApi, shown: PurchaseOrderView): Promise<PurchaseMove> {
  void [api, shown];
  return { order: null, message: null, refused: false };
}
