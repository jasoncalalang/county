"use client";
// One lot (plan PI12): what it holds, where it came from, and each reseller who received of it. A recall starts here.
import Link from "next/link";
import { useParams } from "next/navigation";
import { useCallback } from "react";
import type { StockMovementView, TracedLotView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { hasStatus } from "@/lib/dashboard/errors";
import { alsoAt, lotName, lotPage } from "@/lib/dashboard/lots";
import { isOwner } from "@/lib/dashboard/roles";
import { idIn, stockPath, stockTitle } from "@/lib/dashboard/stock";
import { useLoad } from "@/lib/dashboard/use-load";
import { useRows } from "@/lib/dashboard/use-rows";
import { formatDate, manilaDate } from "@/lib/format";
import { Freshness } from "../../../_components/freshness";
import { LoadMore } from "../../../_components/load-more";
import { useLotCorrection } from "../../../_components/lot-correct-dialog";
import { LotMark } from "../../../_components/lots-table";
import { Placeholder, useShell } from "../../../_components/shell";
import { LotHistory } from "../../../_components/stock-history";
import ui from "../../../../ui.module.css";

const POLL_MS = 30_000;

export default function LotPage() {
  const lotId = idIn(useParams<{ lotId: string }>().lotId);
  return lotId === null ? <NotFound /> : <Lot key={lotId} lotId={lotId} />;
}

function NotFound() {
  return (
    <div className={ui.empty}>
      <h1 className={ui.heading}>Lot not found</h1>
      <Link href="/stock" className={ui.primary}>
        Go to stock
      </Link>
    </div>
  );
}

function Lot({ lotId }: { lotId: number }) {
  const api = useApi();
  const options = { enabled: api.ready, pollMs: POLL_MS };
  const fetchLot = useCallback(() => api.get<TracedLotView>(`/lots/${lotId}`), [api, lotId]);
  const { role, branches } = useShell();
  const { data: lot, error, reload, loadedAt, failures } = useLoad(fetchLot, options);
  const history = useRows<StockMovementView>(api.get, `/lots/${lotId}/movements`, {}, options);
  const { ask, dialog } = useLotCorrection(reload);

  if (hasStatus(error, 404)) return <NotFound />;
  if (!lot) return <Placeholder />;

  return (
    <>
      <Link href="/stock" className={ui.back}>
        ← Stock
      </Link>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>{lotName(lot)}</h1>
        {isOwner(role) && (
          <button type="button" className={ui.secondary} onClick={() => ask(lot)}>
            Correct
          </button>
        )}
      </div>
      <p className={ui.note}>
        <Link href={stockPath({ ...lot, id: lot.variantId }, branches)}>{stockTitle(lot, branches)}</Link>
      </p>
      <p>
        <span className={ui.num}>
          {lot.onHand} {lot.unitName} in this lot
        </span>
      </p>
      <LotMark lot={lot} />
      <p className={ui.small}>First recorded {formatDate(manilaDate(new Date(lot.createdAt)))}</p>
      <AlsoAt lot={lot} />
      <section aria-labelledby="lot-history">
        <h2 id="lot-history" className={ui.heading}>
          History
        </h2>
        {history.rows === null ? <Placeholder /> : <LotHistory movements={history.rows} />}
        <LoadMore more={history.more} loading={history.loading} onClick={history.loadMore} />
      </section>
      <Freshness updatedAt={loadedAt} failures={failures} />
      {dialog}
    </>
  );
}

/** Where a transfer took the rest of the goods, or brought these from: a recall goes on there. */
function AlsoAt({ lot }: { lot: TracedLotView }) {
  const { branches } = useShell();
  const places = alsoAt(lot, branches);
  if (places.length === 0) return null;
  return (
    <section aria-labelledby="also-at">
      <h2 id="also-at" className={ui.heading}>
        Also at
      </h2>
      <ul className={ui.sellingUnits}>
        {places.map(({ lotId, text }) => (
          <li key={lotId}>
            <Link href={lotPage(lotId)}>{text}</Link>
          </li>
        ))}
      </ul>
    </section>
  );
}
