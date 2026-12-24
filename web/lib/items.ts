// What an order, a quote or a report can name: a product by one of the units it is sold by (plan
// PI9). Pages, forms and an API from before selling units name the product alone.
import type { CatalogSellingUnitView, LineItem } from "./api-types";
import { takesFractions } from "./quantity";

export interface Item {
  productId: number;
  sellingUnitId?: number;
}

/** What a form calls an item: `s7` is selling unit 7, `3` is product 3, and neither reads as the other. */
export function itemKey({ productId, sellingUnitId }: Partial<Item>): string {
  return sellingUnitId === undefined ? String(productId) : `s${sellingUnitId}`;
}

/** What a label calls an item: "Longganisa, Case". */
export function itemName(item: Item & { productName: string; unit: string }): string {
  return item.sellingUnitId === undefined ? item.productName : `${item.productName}, ${item.unit}`;
}

/** A unit a product is sold by, with what it holds: "Case of 24 Pack". */
export function unitText({ unit, contains }: { unit: string; contains: number }, baseUnit: string): string {
  return contains === 1 ? unit : `${unit} of ${contains} ${baseUnit}`;
}

/** A unit a product can be ordered by now, at this price. */
export interface SoldAs extends Item {
  key: string;
  name: string;
  unit: string;
  fractional: boolean;
  contains: number;
  price: number;
}

interface Product {
  id: number;
  name: string;
  unit: string;
  fractional?: boolean;
  price: number;
  sellingUnits?: (CatalogSellingUnitView & { active?: boolean })[];
}

/** What a product can be ordered by, its base unit first; its own unit from an API before selling units. */
export function sellingUnitsOf({ id: productId, name: productName, sellingUnits, ...own }: Product): SoldAs[] {
  const sold = sellingUnits?.filter(({ active }) => active !== false).map(({ id, ...unit }) => ({ ...unit, sellingUnitId: id }));
  return (sold ?? [{ ...own, sellingUnitId: undefined, fractional: takesFractions(own), contains: 1 }]).map(
    ({ sellingUnitId, unit, fractional, contains, price }) => {
      const item = { productId, sellingUnitId };
      return { ...item, key: itemKey(item), name: itemName({ ...item, productName, unit }), unit, fractional, contains, price };
    },
  );
}

/** What a form's key names, for the line that is sent. */
export function lineItem(key: string): LineItem {
  return key.startsWith("s") ? { sellingUnitId: Number(key.slice(1)) } : { productId: Number(key) };
}

/** The item a form's key names. A product's number is its base unit, as on a page from before selling units. */
export function findItem(items: SoldAs[], key: string): SoldAs | undefined {
  return items.find((item) => item.key === key || (item.contains === 1 && String(item.productId) === key));
}

/** What a form held, each value under the key of the item its own key names now; the rest is dropped. */
export function rekeyed(values: Record<string, string>, find: (key: string) => Item | undefined): Record<string, string> {
  const moved: Record<string, string> = {};
  for (const [key, value] of Object.entries(values)) {
    const item = find(key);
    if (item) moved[itemKey(item)] = value;
  }
  return moved;
}
