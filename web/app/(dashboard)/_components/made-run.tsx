"use client";
// One run by its address (plan PI13): what was made, the lot it entered, and what was planned beside what was used.
import Link from "next/link";
import { useCallback } from "react";
import type { ProductionRecordView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { hasStatus } from "@/lib/dashboard/errors";
import { madeLine, madeLot, usedText } from "@/lib/dashboard/production";
import { idIn } from "@/lib/dashboard/stock";
import { useLoad } from "@/lib/dashboard/use-load";
import { formatShortMoment } from "@/lib/format";
import { lineName } from "@/lib/items";
import ui from "../../ui.module.css";
import { Placeholder, useShell } from "./shell";

/** `asked` is what the address says after `made=`. */
export function MadeRun({ asked }: { asked: string }) {
  const id = idIn(asked);
  return id === null ? <NotFound /> : <Run key={id} id={id} />;
}

function NotFound() {
  return (
    <div className={ui.empty}>
      <h1 className={ui.heading}>Nothing was made under this address</h1>
      <Link href="/production-run" className={ui.primary}>
        Go to the production run
      </Link>
    </div>
  );
}

function Run({ id }: { id: number }) {
  const api = useApi();
  const fetchRun = useCallback(() => api.get<ProductionRecordView>(`/production-runs/${id}`), [api, id]);
  const { data: run, error, reload } = useLoad(fetchRun, { enabled: api.ready });

  if (hasStatus(error, 404)) return <NotFound />;
  if (run) return <Made run={run} />;
  if (!error) return <Placeholder />;
  return (
    <>
      <p className={ui.fieldError} role="alert">
        What was made could not be loaded.
      </p>
      <button type="button" className={ui.secondary} onClick={reload}>
        Try again
      </button>
    </>
  );
}

function Made({ run }: { run: ProductionRecordView }) {
  const { branches } = useShell();
  const { what, forDay, who } = madeLine(run, branches);
  const lot = madeLot(run);
  return (
    <div className={ui.narrow}>
      <Link href={run.forDate ? `/production-run?date=${run.forDate}` : "/production-run"} className={ui.back}>
        ← Production run
      </Link>
      <h1 className={`${ui.title} ${ui.note}`}>{what}</h1>
      <p className={ui.note}>{[forDay, who, formatShortMoment(run.at)].filter(Boolean).join(" · ")}</p>
      {lot && <p className={ui.note}>Lot: {lot}</p>}
      <h2 id="went-in" className={ui.heading}>
        What went in
      </h2>
      {run.lines.length === 0 && <p>Nothing was recorded.</p>}
      <ul className={ui.sellingUnits} aria-labelledby="went-in">
        {run.lines.map((line) => (
          <li key={line.ingredientVariantId}>
            <span>{lineName(line.productName, line.variantLabel)}</span>
            <span className={`${ui.num} ${ui.note}`}>{usedText(line, run)}</span>
          </li>
        ))}
      </ul>
    </div>
  );
}
