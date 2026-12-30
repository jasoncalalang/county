"use client";
// What changed the stock of a variant, the newest first (plan PI11), with the order it was for and the lot it was of.
import Link from "next/link";
import type { StockMovementView } from "@/lib/api-types";
import { movedLot } from "@/lib/dashboard/lots";
import { historyLine } from "@/lib/dashboard/stock";
import { formatShortDate, manilaClock, manilaDate } from "@/lib/format";
import ui from "../../ui.module.css";

const when = (iso: string) => `${formatShortDate(manilaDate(new Date(iso)))} ${manilaClock(iso)}`;

/** What moved, with the order when it was a delivery. */
function What({ movement }: { movement: StockMovementView }) {
  const { what } = historyLine(movement);
  if (movement.orderId === null) return what;
  return (
    <>
      {what} <Link href={`/orders/${movement.orderId}`}>order #{movement.orderNumber}</Link>
    </>
  );
}

/** The lot a movement was of, under what moved. */
function OfLot({ movement }: { movement: StockMovementView }) {
  const lot = movedLot(movement);
  return lot && <div className={`${ui.small} ${ui.note}`}>{lot}</div>;
}

export function StockHistory({ movements }: { movements: StockMovementView[] }) {
  if (movements.length === 0) return <p>Nothing was counted yet.</p>;
  return (
    <>
      <div className={ui.tableWrap}>
        <table className={ui.table} aria-label="History">
          <thead>
            <tr>
              <th scope="col">What</th>
              <th scope="col" className={ui.right}>
                Change
              </th>
              <th scope="col" className={ui.right}>
                On hand
              </th>
              <th scope="col">When</th>
              <th scope="col">Who</th>
            </tr>
          </thead>
          <tbody>
            {movements.map((movement) => {
              const { change, who } = historyLine(movement);
              return (
                <tr key={movement.id}>
                  <td>
                    <What movement={movement} />
                    <OfLot movement={movement} />
                    {movement.note && <div className={`${ui.small} ${ui.note}`}>{movement.note}</div>}
                  </td>
                  <td className={ui.right}>{change}</td>
                  <td className={ui.right}>{movement.onHandAfter}</td>
                  <td className={ui.small}>{when(movement.at)}</td>
                  <td className={ui.small}>{who}</td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
      <ul className={ui.cards}>
        {movements.map((movement) => {
          const { change, who } = historyLine(movement);
          return (
            <li key={movement.id}>
              <div className={ui.cardLine}>
                <strong>
                  <What movement={movement} />
                </strong>
                <span className={ui.num}>
                  {change}, {movement.onHandAfter} on hand
                </span>
              </div>
              <OfLot movement={movement} />
              {movement.note && <div className={ui.small}>{movement.note}</div>}
              <div className={ui.small}>
                {when(movement.at)} by {who}
              </div>
            </li>
          );
        })}
      </ul>
    </>
  );
}
