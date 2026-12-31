"use client";
// Lots of any product that are expired or will be soon (plan PI12), the soonest first, as the API sorts them.
import Link from "next/link";
import { useId } from "react";
import type { LotDetailView } from "@/lib/api-types";
import { lotName, lotPage } from "@/lib/dashboard/lots";
import { stockPath, stockTitle } from "@/lib/dashboard/stock";
import ui from "../../ui.module.css";
import { LotMark } from "./lots-table";
import { useShell } from "./shell";

/** The variant a lot is of and the branch that holds it, where its stock is. */
function Of({ lot }: { lot: LotDetailView }) {
  const { branches } = useShell();
  return <Link href={stockPath({ ...lot, id: lot.variantId }, branches)}>{stockTitle(lot, branches)}</Link>;
}

export function ExpiringLots({ title, lots }: { title: string; lots: LotDetailView[] }) {
  const heading = useId();
  return (
    <section aria-labelledby={heading} className={ui.section}>
      <h2 id={heading} className={ui.heading}>
        {title}
      </h2>
      <div className={ui.tableWrap}>
        <table className={ui.table} aria-labelledby={heading}>
          <thead>
            <tr>
              <th scope="col">Lot</th>
              <th scope="col">Product</th>
              <th scope="col" className={ui.right}>
                On hand
              </th>
            </tr>
          </thead>
          <tbody>
            {lots.map((lot) => (
              <tr key={lot.id}>
                <td className={ui.note}>
                  <Link href={lotPage(lot.id)}>{lotName(lot)}</Link>
                  <LotMark lot={lot} />
                </td>
                <td className={ui.note}>
                  <Of lot={lot} />
                </td>
                <td className={ui.right}>
                  {lot.onHand} {lot.unitName}
                </td>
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
                <Link href={lotPage(lot.id)}>{lotName(lot)}</Link>
              </strong>
              <span className={ui.num}>
                {lot.onHand} {lot.unitName}
              </span>
            </div>
            <LotMark lot={lot} />
            <Of lot={lot} />
          </li>
        ))}
      </ul>
    </section>
  );
}
