"use client";
// Transfers (plan PI15): what went from one branch to another, the newest first, and the way to move more.
import { useState } from "react";
import type { TransferView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { showBranches } from "@/lib/dashboard/branches";
import { isOwner } from "@/lib/dashboard/roles";
import { canMove } from "@/lib/dashboard/transfer-form";
import { beforeTransfers, transferSaid } from "@/lib/dashboard/transfers";
import { useRows } from "@/lib/dashboard/use-rows";
import { formatShortMoment } from "@/lib/format";
import { LoadMore } from "../../_components/load-more";
import { StockTabs } from "../../_components/section-tabs";
import { Placeholder, useShell } from "../../_components/shell";
import { TransferDialog } from "../../_components/transfer-dialog";
import ui from "../../../ui.module.css";

export default function TransfersPage() {
  const api = useApi();
  const { role, branches, toast } = useShell();
  const [older, setOlder] = useState(false);
  const [moving, setMoving] = useState(false);
  const { rows, more, loading, loadMore, reload } = useRows<TransferView>(api.get, "/stock/transfers", {}, {
    enabled: api.ready,
    onError: (error) => {
      setOlder(beforeTransfers(error));
      if (!beforeTransfers(error)) toast("Could not load what was moved, try again", "error");
    },
  });

  /** Saved or not, the list is read again: a transfer may be kept whose answer was lost. */
  function close() {
    setMoving(false);
    reload();
  }

  return (
    <>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>Transfers</h1>
        {rows !== null && canMove(branches) && (
          <button type="button" className={ui.primary} onClick={() => setMoving(true)}>
            Move stock
          </button>
        )}
      </div>
      <StockTabs owner={isOwner(role)} />
      {rows === null ? (
        older ? (
          <p>Transfers are not available yet. Try again in a few minutes.</p>
        ) : (
          <Placeholder />
        )
      ) : rows.length === 0 ? (
        <p>{showBranches(branches) ? "Nothing was moved yet." : "There is only one place that keeps stock, so nothing can be moved."}</p>
      ) : (
        <>
          <ul className={ui.sellingUnits} aria-label="What was moved">
            {rows.map((row) => (
              <Transfer key={row.id} transfer={row} />
            ))}
          </ul>
          <LoadMore more={more} loading={loading} onClick={loadMore} />
        </>
      )}
      <TransferDialog open={moving} onClose={close} />
    </>
  );
}

function Transfer({ transfer }: { transfer: TransferView }) {
  const { branches } = useShell();
  const { way, goods, who } = transferSaid(transfer, branches);
  return (
    <li>
      <div>
        <strong>{way}</strong>
        {goods.map((each, i) => (
          <div key={i}>{each}</div>
        ))}
        {transfer.note && <div className={ui.small}>{transfer.note}</div>}
        <div className={ui.small}>
          {formatShortMoment(transfer.at)} by {who}
        </div>
      </div>
    </li>
  );
}
