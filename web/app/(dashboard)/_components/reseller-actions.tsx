"use client";
// The actions on a reseller's row of Resellers: the link, block and unblock, a price tier, the
// delivery days, the branch, texts, the payments and the statement. Staff keep what they may do (ADR 0022).
import Link from "next/link";
import type { ResellerView } from "@/lib/api-types";
import { linkStatus } from "@/lib/dashboard/resellers";
import { moveChoices } from "@/lib/dashboard/reseller-branch";
import ui from "../../ui.module.css";
import { ResellerTextsButton } from "./reseller-texts";
import { useShell } from "./shell";

/** The dialogs a row opens, by the reseller they are for. */
export type ResellerDialog = "reveal" | "block" | "reissue" | "tier" | "days" | "branch" | "texts";

interface Props {
  reseller: ResellerView;
  now: Date;
  owner: boolean;
  busy: boolean;
  tiersLoaded: boolean;
  onOpen: (dialog: ResellerDialog) => void;
  onUnblock: () => void;
  onTexts: (updated: ResellerView) => void;
}

export function ResellerActions({ reseller: r, now, owner, busy, tiersLoaded, onOpen, onUnblock, onTexts }: Props) {
  const { branches } = useShell();
  const expired = linkStatus(r, now).expired;
  return (
    <div className={ui.actions} data-actions-of={r.id}>
      {expired ? (
        <button type="button" className={ui.textButton} onClick={() => onOpen("reissue")}>
          Reissue link
        </button>
      ) : (
        <button type="button" className={ui.textButton} onClick={() => onOpen("reveal")}>
          Link
        </button>
      )}
      {owner &&
        (r.status === "blocked" ? (
          <button type="button" className={ui.textButton} disabled={busy} onClick={onUnblock}>
            Unblock
          </button>
        ) : (
          <button type="button" className={ui.dangerButton} onClick={() => onOpen("block")}>
            Block
          </button>
        ))}
      {!expired && (
        <button type="button" className={ui.textButton} onClick={() => onOpen("reissue")}>
          Reissue
        </button>
      )}
      {owner && (
        <button type="button" className={ui.textButton} disabled={!tiersLoaded} onClick={() => onOpen("tier")}>
          Price tier
        </button>
      )}
      {owner && r.deliveryDays && (
        <button type="button" className={ui.textButton} onClick={() => onOpen("days")}>
          Delivery days
        </button>
      )}
      {owner && moveChoices(branches, r).length > 0 && (
        <button type="button" className={ui.textButton} onClick={() => onOpen("branch")}>
          Move to another branch
        </button>
      )}
      <ResellerTextsButton reseller={r} owner={owner} onAsk={() => onOpen("texts")} onSaved={onTexts} />
      {typeof r.owed === "number" && (
        <Link href={`/resellers/${r.id}/payments`} className={ui.textButton} style={{ display: "inline-flex", alignItems: "center" }}>
          Payments
        </Link>
      )}
      {owner && (
        <Link href={`/resellers/${r.id}/statement`} className={ui.textButton} style={{ display: "inline-flex", alignItems: "center" }}>
          Statement
        </Link>
      )}
    </div>
  );
}
