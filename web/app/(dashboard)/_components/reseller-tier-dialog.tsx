"use client";
import Link from "next/link";
import { useState } from "react";
import type { PriceTierView, ResellerView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { assignTierFailure, nothingToChoose, readTierChoice, tierChanged, tierChoices, withAssignedTier } from "@/lib/dashboard/reseller-tier";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";
import { useShell } from "./shell";

interface Props {
  tiers: PriceTierView[];
  onClose: () => void;
  onSaved: (updated: ResellerView, tierName: string | null) => void;
  /** The API refused the tier the owner chose: the list the dialog was built from is out of date. */
  onStale: () => void;
}

export function ResellerTierDialog({
  reseller,
  tiers,
  onClose,
  onSaved,
  onStale,
}: Props & { reseller: ResellerView | null }) {
  return (
    <Dialog open={reseller !== null} title={reseller ? `Price tier for ${reseller.name}` : ""} onClose={onClose}>
      {reseller && <TierForm reseller={reseller} tiers={tiers} onClose={onClose} onSaved={onSaved} onStale={onStale} />}
    </Dialog>
  );
}

function TierForm({
  reseller,
  tiers,
  onClose,
  onSaved,
  onStale,
}: Props & { reseller: ResellerView }) {
  const api = useApi();
  const { toast } = useShell();
  const [value, setValue] = useState(String(reseller.priceTierId ?? ""));
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const choices = tierChoices(reseller, tiers);
  const choice = readTierChoice(value, tiers);
  const nothing = nothingToChoose(reseller, tiers);

  if (nothing) {
    return (
      <>
        <p>{nothing}</p>
        <Link href="/price-tiers">Price tiers</Link>
        <DialogActions>
          <button type="button" className={ui.secondary} onClick={onClose}>
            Cancel
          </button>
        </DialogActions>
      </>
    );
  }

  async function submit(event: React.FormEvent) {
    event.preventDefault();
    if (!choice) return;
    setBusy(true);
    try {
      const updated = await api.put<ResellerView>(`/resellers/${reseller.id}/price-tier`, choice);
      onSaved(withAssignedTier(reseller, updated), tiers.find((t) => t.id === choice.priceTierId)?.name ?? null);
    } catch (failure) {
      const refused = assignTierFailure(failure);
      setError(refused.field ?? null);
      if (refused.field) {
        // The tier was refused, so the list is out of date: reload it and go back to what the reseller has.
        setValue(String(reseller.priceTierId ?? ""));
        onStale();
      }
      if (refused.toast) toast(refused.toast, "error");
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={submit} noValidate style={{ marginTop: 16 }}>
      <div className={ui.field}>
        <label htmlFor="reseller-tier" className={ui.label}>
          Price tier
        </label>
        <select id="reseller-tier" value={value} aria-invalid={Boolean(error)} onChange={(e) => setValue(e.target.value)}>
          {choices.map((c) => (
            <option key={c.value} value={c.value} disabled={c.disabled}>
              {c.label}
            </option>
          ))}
        </select>
        {error && <span className={ui.fieldError}>{error}</span>}
      </div>
      <DialogActions>
        <button type="button" className={ui.secondary} onClick={onClose}>
          Cancel
        </button>
        <button type="submit" className={ui.primary} disabled={busy || !choice || !tierChanged(reseller, choice)}>
          Save
        </button>
      </DialogActions>
    </form>
  );
}
