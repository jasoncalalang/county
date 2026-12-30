"use client";
// What the supplier is given of a purchase order (plan PI14): the one part of its page that prints.
// It says nothing of stock, of prices, of resellers or of how to reach anyone.
import type { PurchaseOrderLineView, PurchaseOrderView } from "@/lib/api-types";
import { amountText, paperHeading, purchaseDay, purchaseTitle } from "@/lib/dashboard/purchase-orders";
import { formatLongDate, formatMoney } from "@/lib/format";
import { lineName } from "@/lib/items";
import ui from "../../ui.module.css";

const nameOf = ({ productName, variantLabel }: PurchaseOrderLineView) => lineName(productName, variantLabel);

/** `printed` is for a draft, whose form is on the screen. */
export function PurchasePaper({ order, business, printed }: { order: PurchaseOrderView; business: string; printed: boolean }) {
  const heading = paperHeading(order.status);
  return (
    <section aria-label={purchaseTitle(order.number)} className={printed ? ui.printOnly : undefined}>
      <div className={ui.paper}>
        <div className={ui.printOnly}>
          {heading && <p className={ui.paperMark}>{heading}</p>}
          <p>{business}</p>
          <h2 className={ui.heading}>{purchaseTitle(order.number)}</h2>
        </div>
        <dl className={ui.facts}>
          <div>
            <dt>Supplier</dt>
            <dd>{order.supplierName}</dd>
          </div>
          <div>
            <dt>Date</dt>
            <dd>{formatLongDate(purchaseDay(order))}</dd>
          </div>
          {order.expectedOn && (
            <div>
              <dt>Expected</dt>
              <dd>{formatLongDate(order.expectedOn)}</dd>
            </div>
          )}
        </dl>
        <div className={ui.tableWrap}>
          <table className={ui.table}>
            <thead>
              <tr>
                <th scope="col">Item</th>
                <th scope="col">Quantity</th>
                <th scope="col" className={ui.right}>
                  Cost
                </th>
                <th scope="col" className={ui.right}>
                  Total
                </th>
              </tr>
            </thead>
            <tbody>
              {order.lines.map((line) => (
                <tr key={line.id}>
                  <td>{nameOf(line)}</td>
                  <td>{amountText(line)}</td>
                  <td className={ui.right}>{formatMoney(line.cost)}</td>
                  <td className={ui.right}>{formatMoney(line.total)}</td>
                </tr>
              ))}
            </tbody>
            <tfoot>
              <tr>
                <td colSpan={3}>Total</td>
                <td className={ui.right}>{formatMoney(order.total)}</td>
              </tr>
            </tfoot>
          </table>
        </div>
        <ul className={ui.cards}>
          {order.lines.map((line) => (
            <li key={line.id}>
              <strong>{nameOf(line)}</strong>
              <div>{amountText(line)}</div>
              <div className={ui.cardLine}>
                <span className={ui.small}>
                  {formatMoney(line.cost)} for one {line.unitName}
                </span>
                <span className={ui.num}>{formatMoney(line.total)}</span>
              </div>
            </li>
          ))}
          <li>
            <div className={ui.cardLine}>
              <strong>Total</strong>
              <strong className={ui.num}>{formatMoney(order.total)}</strong>
            </div>
          </li>
        </ul>
        {order.note && <blockquote className={ui.quote}>{order.note}</blockquote>}
      </div>
    </section>
  );
}
