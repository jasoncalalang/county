// What came of a purchase order, on the owner's page of it (plan PI14). The supplier is not given it: it does not print.
import type { PurchaseOrderView } from "@/lib/api-types";
import { closedBy, receivedLines } from "@/lib/dashboard/receiving";
import ui from "../../ui.module.css";
import { PurchaseReceipts } from "./purchase-receipts";

/** Nothing for one of which nothing comes, and of an API release before receiving. */
export function PurchaseReceived({ order }: { order: PurchaseOrderView }) {
  const lines = receivedLines(order);
  if (lines.length === 0) return null;
  const closed = closedBy(order);
  return (
    <section aria-labelledby="what-came" className={`${ui.report} ${ui.noPrint}`}>
      <h2 id="what-came" className={ui.heading}>
        What came
      </h2>
      {closed && <p>{closed}</p>}
      <ul className={ui.sellingUnits} aria-label="Received of each item">
        {lines.map(({ id, name, progress }) => (
          <li key={id}>
            <span>
              {name}
              <br />
              <span className={ui.small}>{progress}</span>
            </span>
          </li>
        ))}
      </ul>
      <PurchaseReceipts receipts={order.receipts ?? []} lines={order.lines} />
    </section>
  );
}
