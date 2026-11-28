/** "120", "120.5", "1,200.50" to a number of pesos with at most two decimals, else null. */
export function readPrice(text: string): number | null {
  const clean = text.replace(/[₱,\s]/g, "");
  if (!/^\d{1,10}(\.\d{1,2})?$/.test(clean)) return null;
  const value = Number(clean);
  return value > 0 ? value : null;
}
