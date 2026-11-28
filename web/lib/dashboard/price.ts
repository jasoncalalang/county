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
