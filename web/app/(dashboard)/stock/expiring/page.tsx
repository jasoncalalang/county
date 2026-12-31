"use client";
// What is expired and what will be soon (plan PI12), and the goods whose date no lot says.
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { useCallback } from "react";
import type { ExpiringLotsView, StockRowView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { EXPIRING_DAYS, expiringDays, expiringFailure, expiringGroups, expiringPath, shownOf, withoutLot } from "@/lib/dashboard/lots";
import { isOwner } from "@/lib/dashboard/roles";
import { stockPath, stockRowKey, stockTitle } from "@/lib/dashboard/stock";
import { useLoad } from "@/lib/dashboard/use-load";
import { ExpiringLots } from "../../_components/expiring-lots";
import { Freshness } from "../../_components/freshness";
import { StockTabs } from "../../_components/section-tabs";
import { Placeholder, useShell } from "../../_components/shell";
import ui from "../../../ui.module.css";

const POLL_MS = 30_000;

export default function ExpiringPage() {
  const api = useApi();
  const { role } = useShell();
  const router = useRouter();
  const days = expiringDays(useSearchParams().get("days"));
  const fetchExpiring = useCallback(() => api.get<ExpiringLotsView>(`/lots/expiring?days=${days}`), [api, days]);
  const { data, error, loadedAt, failures } = useLoad(fetchExpiring, { enabled: api.ready, pollMs: POLL_MS });
  const older = expiringFailure(error);

  return (
    <>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>Expiring</h1>
      </div>
      <StockTabs owner={isOwner(role)} />
      <div className={ui.chips} role="group" aria-label="Days ahead">
        {EXPIRING_DAYS.map((each) => (
          <button key={each} type="button" className={ui.chip} aria-pressed={each === days} onClick={() => router.replace(expiringPath(each), { scroll: false })}>
            {each} days
          </button>
        ))}
      </div>
      {data?.days === days ? <Lists expiring={data} /> : older ? <p>{older}</p> : <Placeholder />}
      <Freshness updatedAt={loadedAt} failures={failures} />
    </>
  );
}

function Lists({ expiring: { days, count, items, withoutLotCount, withoutLot: loose } }: { expiring: ExpiringLotsView }) {
  const more = shownOf(items.length, count, "lots");
  return (
    <>
      {items.length === 0 && <p>Nothing expires in the next {days} days.</p>}
      {expiringGroups(items).map(({ title, lots }) => (
        <ExpiringLots key={title} title={title} lots={lots} />
      ))}
      {more && <p className={ui.small}>{more}</p>}
      {loose.length > 0 && <Loose rows={loose} count={withoutLotCount} />}
    </>
  );
}

/** The goods that no lot gives a date. */
function Loose({ rows, count }: { rows: StockRowView[]; count: number }) {
  const { branches } = useShell();
  const more = shownOf(rows.length, count, "products");
  return (
    <section aria-labelledby="without-a-lot" className={ui.card}>
      <h2 id="without-a-lot" className={ui.heading}>
        Without a lot
      </h2>
      <p className={ui.small}>No lot says when these expire. Sort them into lots by the date on the pack.</p>
      <ul className={ui.sellingUnits}>
        {rows.map((row) => (
          <li key={stockRowKey(row)}>
            <span>
              <Link href={stockPath(row, branches)}>{stockTitle(row, branches)}</Link>
              <br />
              <span className={ui.small}>{withoutLot(row)}</span>
            </span>
          </li>
        ))}
      </ul>
      {more && <p className={ui.small}>{more}</p>}
    </section>
  );
}
