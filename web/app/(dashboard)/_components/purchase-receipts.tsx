// What came for a purchase order, the first first (plan PI14): how much, into which lot, by whom and when.
import type { PurchaseReceiptView, ReceivingLineView } from "@/lib/api-types";
import { auditActor } from "@/lib/dashboard/audit";
import { receiptGoods } from "@/lib/dashboard/receiving";
import { formatShortMoment } from "@/lib/format";
import ui from "../../ui.module.css";

interface Props {
  receipts: PurchaseReceiptView[];
  /** What the goods are called. */
  lines: Pick<ReceivingLineView, "id" | "productName" | "variantLabel" | "baseUnitName">[];
}

export function PurchaseReceipts({ receipts, lines }: Props) {
  if (receipts.length === 0) return null;
  return (
    <>
      <h3 className={ui.label}>Receipts</h3>
      <ul className={ui.sellingUnits} aria-label="Receipts">
        {receipts.map((receipt) => (
          <li key={receipt.id}>
            <div>
              {receiptGoods(receipt, lines).map((goods, i) => (
                <div key={i}>{goods}</div>
              ))}
              <div className={ui.small}>
                {formatShortMoment(receipt.at)} by {auditActor(receipt)}
                {receipt.reference && `, delivery receipt ${receipt.reference}`}
              </div>
            </div>
          </li>
        ))}
      </ul>
    </>
  );
}
