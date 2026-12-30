import type { SellingUnitView } from "../api-types";
import { formatMoney } from "../format";

/** An optional leading ₱, then digits with commas only as thousands separators, then up to two decimals. */
const PRICE = /^(?:₱\s*)?([1-9]\d{0,2}(?:,\d{3})+|\d+)(\.\d{1,2})?$/;

/** "120", "120.5", "₱1,200.50" to a number of pesos with at most two decimals, else null. */
export function readPrice(text: string): number | null {
  const match = PRICE.exec(text.trim());
  if (!match) return null;
  const whole = match[1].replace(/,/g, "");
  // Ten digits is the money ceiling: 9999999999.99.
  if (whole.length > 10) return null;
  const value = Number(whole + (match[2] ?? ""));
  return value > 0 ? value : null;
}

/** Whether a selling unit never had a price: the API stores 0.00 for it, and takes no other price of 0. */
export const unpriced = ({ price }: Pick<SellingUnitView, "price">): boolean => price === 0;

/** What a screen shows for the price of a selling unit. */
export function priceText(sellingUnit: Pick<SellingUnitView, "price">): string {
  return unpriced(sellingUnit) ? "No price" : formatMoney(sellingUnit.price);
}

/** Where an edit of a selling unit's price starts. */
export function priceInitial(sellingUnit: Pick<SellingUnitView, "price">): string {
  return unpriced(sellingUnit) ? "" : sellingUnit.price.toFixed(2);
}
