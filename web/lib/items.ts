// What an order, a quote or a report can name: a product by one of the units it is sold by (plan
// PI9).
import type { CatalogSellingUnitView, LineItem } from "./api-types";

export interface Item {
  productId: number;
  sellingUnitId: number;
}

/** What a form calls an item: `s7` is selling unit 7. */
export function itemKey({ sellingUnitId }: LineItem): string {
  return `s${sellingUnitId}`;
}

/** What a product's variant is called: "Longganisa · 500 g", or the name alone for one without a label. */
export function lineName(productName: string, variantLabel?: string | null): string {
  return variantLabel ? `${productName} · ${variantLabel}` : productName;
}

/** What a label calls an item: "Longganisa · 500 g, Case". */
export function itemName({ productName, variantLabel, unit }: { productName: string; variantLabel?: string | null; unit: string }): string {
  return `${lineName(productName, variantLabel)}, ${unit}`;
}

/** A unit a product is sold by, with what it holds: "Case of 24 Pack". */
export function unitText({ unit, contains }: { unit: string; contains: number }, baseUnit: string): string {
  return contains === 1 ? unit : `${unit} of ${contains} ${baseUnit}`;
}

/** A unit a product's variant can be ordered by now, at this price. */
export interface SoldAs extends Item {
  key: string;
  variantId?: number;
  /** Empty or absent for a variant without one. */
  variantLabel?: string;
  name: string;
  unit: string;
  fractional: boolean;
  contains: number;
  price: number;
}

interface Product {
  id: number;
  name: string;
  sellingUnits?: (CatalogSellingUnitView & { active?: boolean })[];
}

/** What a product can be ordered by, its base unit first; nothing for one that comes without selling units. */
export function sellingUnitsOf({ id: productId, name: productName, sellingUnits = [] }: Product): SoldAs[] {
  return sellingUnits
    .filter(({ active }) => active !== false)
    .map(({ id: sellingUnitId, variantId, variantLabel, unit, fractional, contains, price }) => ({
      productId,
      sellingUnitId,
      key: itemKey({ sellingUnitId }),
      variantId,
      variantLabel,
      name: itemName({ productName, variantLabel, unit }),
      unit,
      fractional,
      contains,
      price,
    }));
}

/** What a form's key names, for the line that is sent. */
export function lineItem(key: string): LineItem {
  return { sellingUnitId: Number(key.slice(1)) };
}

/** The item a form's key names. */
export function findItem(items: SoldAs[], key: string): SoldAs | undefined {
  return items.find((item) => item.key === key);
}
