// What the reseller's price list says of each product: one row to type a quantity in for each
// unit each of its variants is sold by.
import type { CatalogProductView } from "../api-types";
import { formatMoney } from "../format";
import { lineName, sellingUnitsOf, unitText, type SoldAs } from "../items";
import { quantityAttrs } from "../quantity";
import { html, raw, type Html } from "./html";

interface Rows {
  /** Quantities as typed, by the item's key. */
  quantities: Record<string, string>;
  /** The keys of the rows that were refused. */
  bad: Set<string>;
  /** Ordering is closed: the rows show and take nothing. */
  closed: boolean;
}

/** How much of the product is ordered already, in its base unit. */
function alreadyOrdered({ orderedQuantity, unit }: CatalogProductView): Html | "" {
  return orderedQuantity > 0 ? html`<span class="small num">${orderedQuantity} ${unit} already ordered</span>` : "";
}

function minimum({ minOrderQuantity, unit }: CatalogProductView): string {
  return minOrderQuantity > 0 ? `${minOrderQuantity} ${unit} per delivery date` : "";
}

function row(item: SoldAs, about: Html, { quantities, bad, closed }: Rows): Html {
  const attrs = quantityAttrs(item.fractional);
  const id = `q${item.key}`;
  return html`<label class="row${bad.has(item.key) ? " bad" : ""}" for="${id}"><span>${about}</span><input type="number" inputmode="${attrs.inputMode}" min="0" max="9999" step="${attrs.step}" id="${id}" name="${id}" value="${quantities[item.key] ?? "0"}" data-price="${item.price}" aria-label="Quantity of ${item.name}"${closed ? raw(" disabled") : ""}></label>`;
}

/**
 * One orderable row is the product and its variant's label. More, or a bigger unit alone, are the
 * product's name over a row for each unit, each led by its label; several variants are one group.
 */
export function productRows(product: CatalogProductView, rows: Rows): Html {
  const items = sellingUnitsOf(product);
  const least = minimum(product);
  const offer = (item: SoldAs) => `${unitText(item, product.unit)} · ${formatMoney(item.price)}`;
  if (items.length === 1 && items[0].contains === 1) {
    const [only] = items;
    const about = html`<b>${lineName(product.name, only.variantLabel)}</b><span class="small num">${offer(only)}${least && ` · minimum ${least}`}</span>${alreadyOrdered(product)}`;
    return row(only, about, rows);
  }
  const heading = html`<b>${product.name}</b>${least && html`<span class="small num">Minimum ${least}</span>`}${alreadyOrdered(product)}`;
  const units = items.map((item) => row(item, html`<span class="num">${item.variantLabel && `${item.variantLabel} · `}${offer(item)}</span>`, rows));
  return new Set(items.map(({ variantId }) => variantId)).size > 1
    ? html`<fieldset><legend class="product">${heading}</legend>${units}</fieldset>`
    : html`<div class="product">${heading}</div>${units}`;
}
