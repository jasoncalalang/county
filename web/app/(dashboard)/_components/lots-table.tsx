"use client";
// The lots of a variant that hold stock (plan PI12), the soonest to expire first, as the API sorts them.
import Link from "next/link";
import type { LotView } from "@/lib/api-types";
import { lotMark, lotName } from "@/lib/dashboard/lots";
import ui from "../../ui.module.css";

interface Props {
  lots: LotView[];
  /** What is done to one of them. */
  buttons: (lot: LotView) => React.ReactNode;
  /** The page of one of them, or null when the API has none. */
  pageOf: (lot: LotView) => string | null;
}

export function LotsTable({ lots, buttons, pageOf }: Props) {
  if (lots.length === 0) return <p>No lot has stock.</p>;
  return (
    <>
      <div className={ui.tableWrap}>
        <table className={ui.table} aria-label="Lots">
          <thead>
            <tr>
              <th scope="col">Lot</th>
              <th scope="col" className={ui.right}>
                On hand
              </th>
              <th scope="col">
                <span className="visually-hidden">Actions</span>
              </th>
            </tr>
          </thead>
          <tbody>
            {lots.map((lot) => (
              <tr key={lot.id}>
                <td className={ui.note}>
                  <LotName lot={lot} page={pageOf(lot)} />
                  <LotMark lot={lot} />
                </td>
                <td className={ui.right}>{lot.onHand}</td>
                <td>{buttons(lot)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <ul className={ui.cards}>
        {lots.map((lot) => (
          <li key={lot.id}>
            <div className={ui.cardLine}>
              <strong>
                <LotName lot={lot} page={pageOf(lot)} />
              </strong>
              <span className={ui.num}>{lot.onHand} on hand</span>
            </div>
            <LotMark lot={lot} />
            {buttons(lot)}
          </li>
        ))}
      </ul>
    </>
  );
}

function LotName({ lot, page }: { lot: LotView; page: string | null }) {
  return page ? <Link href={page}>{lotName(lot)}</Link> : lotName(lot);
}

/** Whether a lot is expired, or how long it is good. */
export function LotMark({ lot }: { lot: LotView }) {
  const mark = lotMark(lot);
  return mark && <div className={`${ui.small} ${lot.expired ? ui.warnText : ""}`}>{mark}</div>;
}
