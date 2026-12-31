"use client";
import { useState } from "react";
import type { ResellerView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { branchLabel, CHOOSE_BRANCH, pickBranch } from "@/lib/dashboard/branches";
import { moveChoices, movedMessage, moveFailure, withBranch } from "@/lib/dashboard/reseller-branch";
import ui from "../../ui.module.css";
import { BranchField } from "./branch-field";
import { Dialog, DialogActions } from "./dialog";
import { useShell } from "./shell";

/** The small line under a reseller's name: the branch that delivers to them, once there are two. */
export function ResellerBranchLine({ reseller }: { reseller: ResellerView }) {
  const { branches } = useShell();
  const label = branchLabel(branches, reseller);
  return label && <div className={ui.small}>{label}</div>;
}

interface Props {
  reseller: ResellerView | null;
  onClose: () => void;
  onSaved: (updated: ResellerView) => void;
}

/** The owner moves a reseller to another branch (plan PI15). */
export function ResellerBranchDialog({ reseller, onClose, onSaved }: Props) {
  return (
    <Dialog open={reseller !== null} title={reseller ? `Move ${reseller.name} to another branch` : ""} onClose={onClose}>
      {reseller && <MoveForm reseller={reseller} onClose={onClose} onSaved={onSaved} />}
    </Dialog>
  );
}

function MoveForm({ reseller, onClose, onSaved }: Props & { reseller: ResellerView }) {
  const api = useApi();
  const { branches, toast } = useShell();
  const [error, setError] = useState<string | undefined>();
  const [busy, setBusy] = useState(false);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const choice = pickBranch(branches, String(new FormData(event.currentTarget).get("branchId")));
    setError(choice ? undefined : CHOOSE_BRANCH);
    if (!choice) return;
    setBusy(true);
    try {
      const updated = withBranch(reseller, await api.put<ResellerView>(`/resellers/${reseller.id}/branch`, choice));
      onSaved(updated);
      toast(movedMessage(updated, branches));
    } catch (failure) {
      const refused = moveFailure(failure);
      setError(refused.field);
      if (refused.toast) toast(refused.toast, "error");
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={submit} noValidate>
      <p>Orders they already placed stay at {branchLabel(branches, reseller)}. New ones are for the branch you choose.</p>
      <BranchField choices={moveChoices(branches, reseller)} error={error} />
      <DialogActions>
        <button type="button" className={ui.secondary} onClick={onClose}>
          Cancel
        </button>
        <button type="submit" className={ui.primary} disabled={busy}>
          Move
        </button>
      </DialogActions>
    </form>
  );
}
