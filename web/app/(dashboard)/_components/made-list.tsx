"use client";
// What was made, the newest first (plan PI13), and the way to record what the day does not list. Not on the paper.
import Link from "next/link";
import type { ProductionRecordRowView } from "@/lib/api-types";
import { madeLine } from "@/lib/dashboard/production";
import { runPath } from "@/lib/dashboard/stock";
import type { useRows } from "@/lib/dashboard/use-rows";
import { formatShortMoment } from "@/lib/format";
import ui from "../../ui.module.css";
import { LoadMore } from "./load-more";
import { useShell } from "./shell";

/** Nothing until the runs are read: an API release before them has no list, and takes none. */
export function MadeList({ runs, onOther }: { runs: ReturnType<typeof useRows<ProductionRecordRowView>>; onOther: () => void }) {
  const { branches } = useShell();
  if (runs.rows === null) return null;
  return (
    <section className={`${ui.report} ${ui.noPrint}`} aria-labelledby="made-list">
      <div className={ui.cardLine}>
        <h2 id="made-list" className={ui.heading}>
          What was made
        </h2>
        <button type="button" className={ui.secondary} onClick={onOther}>
          Make something else
        </button>
      </div>
      {runs.rows.length === 0 && <p>Nothing was recorded yet.</p>}
      <ul className={ui.sellingUnits}>
        {runs.rows.map((run) => {
          const { what, forDay, who } = madeLine(run, branches);
          return (
            <li key={run.id}>
              <Link href={runPath(run.id)}>{what}</Link>
              <span className={`${ui.small} ${ui.note}`}>{[forDay, who, formatShortMoment(run.at)].filter(Boolean).join(" · ")}</span>
            </li>
          );
        })}
      </ul>
      <LoadMore more={runs.more} loading={runs.loading} onClick={runs.loadMore} />
    </section>
  );
}
