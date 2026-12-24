// What an order, a quote or a report can name: a product by one of the units it is sold by (plan
// PI9). Pages, forms and an API from before selling units name the product alone.
import type { CatalogSellingUnitView, LineItem } from "./api-types";

export interface Item {
  productId: number;
  sellingUnitId?: number;
}

/** What a form calls an item: `s7` is selling unit 7, `3` is product 3, and neither reads as the other. */
export function itemKey({ productId, sellingUnitId }: Item): string {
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

export function sellingUnitsOf(_product: Product): SoldAs[] {
  throw new Error("not built");
}

/** What a form's key names, for the line that is sent. */
export function lineItem(_key: string): LineItem {
  throw new Error("not built");
}
