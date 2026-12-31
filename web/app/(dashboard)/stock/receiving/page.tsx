"use client";
// Receiving (plan PI14): what is still to come of the suppliers, the soonest expected first. Every
// member receives; what it costs is the owner's to see.
import { useState } from "react";
import type { ReceivingRowView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { beforePurchasing, purchaseAt } from "@/lib/dashboard/purchase-orders";
import { PROGRESS_LABEL, receiveTitle } from "@/lib/dashboard/receiving";
import { isOwner } from "@/lib/dashboard/roles";
import { useRows } from "@/lib/dashboard/use-rows";
import { formatShortDate } from "@/lib/format";
import { LoadMore } from "../../_components/load-more";
import { ReceiveDialog } from "../../_components/receive-dialog";
import { StockTabs } from "../../_components/section-tabs";
import { Placeholder, useShell } from "../../_components/shell";
import { useAsked } from "../../_components/use-asked";
import ui from "../../../ui.module.css";

export default function ReceivingPage() {
  const api = useApi();
  const { role, toast } = useShell();
  const [older, setOlder] = useState(false);
  const { rows, more, loading, loadMore, reload } = useRows<ReceivingRowView>(api.get, "/receiving", {}, {
    enabled: api.ready,
    onError: (error) => {
      setOlder(beforePurchasing(error));
      if (!beforePurchasing(error)) toast("Could not load what is to come, try again", "error");
    },
  });
  // Saved or not, the list is read again: a receipt may be kept whose answer was lost.
  const { asked, ask, done } = useAsked<ReceivingRowView>(reload);

  return (
    <>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>Receiving</h1>
      </div>
      <StockTabs owner={isOwner(role)} />
      {rows === null ? (
        older ? (
          <p>Receiving is not available yet. Try again in a few minutes.</p>
        ) : (
          <Placeholder />
        )
      ) : rows.length === 0 ? (
        <div className={ui.empty}>
          <h2 className={ui.heading}>Nothing is on its way</h2>
          <p>What is ordered of a supplier is listed here until all of it came.</p>
        </div>
      ) : (
        <>
          <ul className={ui.sellingUnits} aria-label="To receive">
            {rows.map((row) => (
              <Row key={row.id} row={row} onReceive={() => ask(row)} />
            ))}
          </ul>
          <LoadMore more={more} loading={loading} onClick={loadMore} />
        </>
      )}
      <ReceiveDialog order={asked} onClose={done} />
    </>
  );
}

function Row({ row, onReceive }: { row: ReceivingRowView; onReceive: () => void }) {
  const { branches } = useShell();
  const { supplierName, expectedOn, progress } = row;
  return (
    <li>
      <span>
        <strong>{purchaseAt(row, branches)}</strong>
        <br />
        {supplierName}
        <br />
        <span className={ui.small}>
          {PROGRESS_LABEL[progress]}
          {expectedOn && `, expected ${formatShortDate(expectedOn)}`}
        </span>
      </span>
      <button type="button" className={ui.secondary} aria-label={receiveTitle(row, branches)} onClick={onReceive}>
        Receive
      </button>
    </li>
  );
}
