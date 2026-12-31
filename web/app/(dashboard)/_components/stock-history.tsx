"use client";
// What changed the stock of a variant, the newest first (plan PI11), with the order it was for and the lot it was of.
import Link from "next/link";
import type { StockMovementView } from "@/lib/api-types";
import { movedLot } from "@/lib/dashboard/lots";
import { historyLine } from "@/lib/dashboard/stock";
import { formatShortMoment } from "@/lib/format";
import ui from "../../ui.module.css";
import { useShell } from "./shell";

/** What moved, with the other branch when it was a transfer, the order when it was a delivery and the run when it was made or used to make something. */
function What({ movement }: { movement: StockMovementView }) {
  const { branches } = useShell();
  const { what, to, run } = historyLine(movement, branches);
  if (run) {
    return (
      <>
        {what} · <Link href={run}>the run</Link>
      </>
    );
  }
  if (movement.orderId === null) return what;
  return (
    <>
      {what} <Link href={`/orders/${movement.orderId}`}>order #{movement.orderNumber}</Link> {to}
    </>
  );
}

/** The lot a movement was of, under what moved. */
function OfLot({ movement, pageOf }: { movement: StockMovementView; pageOf: (lotId: number) => string | null }) {
  const lot = movedLot(movement);
  const page = movement.lotId ? pageOf(movement.lotId) : null;
  return lot && <div className={`${ui.small} ${ui.note}`}>{page ? <Link href={page}>{lot}</Link> : lot}</div>;
}

/** The history of a variant, with what each change left on hand of all of it. */
export function StockHistory({ movements, pageOf }: { movements: StockMovementView[]; pageOf: (lotId: number) => string | null }) {
  return <Movements movements={movements} left={(movement) => movement.onHandAfter} under={(movement) => <OfLot movement={movement} pageOf={pageOf} />} />;
}

/** The history of one lot. What a change left on hand is of the whole variant, so it is not said here. */
export function LotHistory({ movements }: { movements: StockMovementView[] }) {
  return <Movements movements={movements} />;
}

interface Props {
  movements: StockMovementView[];
  left?: (movement: StockMovementView) => number;
  under?: (movement: StockMovementView) => React.ReactNode;
}

function Movements({ movements, left, under }: Props) {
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
              {left && (
                <th scope="col" className={ui.right}>
                  On hand
                </th>
              )}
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
                    {under?.(movement)}
                    {movement.note && <div className={`${ui.small} ${ui.note}`}>{movement.note}</div>}
                  </td>
                  <td className={ui.right}>{change}</td>
                  {left && <td className={ui.right}>{left(movement)}</td>}
                  <td className={ui.small}>{formatShortMoment(movement.at)}</td>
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
                  {change}
                  {left && `, ${left(movement)} on hand`}
                </span>
              </div>
              {under?.(movement)}
              {movement.note && <div className={ui.small}>{movement.note}</div>}
              <div className={ui.small}>
                {formatShortMoment(movement.at)} by {who}
              </div>
            </li>
          );
        })}
      </ul>
    </>
  );
}
