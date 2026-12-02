"use client";
import { useState } from "react";
import type { PriceTierView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { addTierFailure, readTierForm, type TierErrors } from "@/lib/dashboard/price-tiers";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";

export function AddPriceTier({
  open,
  onClose,
  onAdded,
}: {
  open: boolean;
  onClose: () => void;
  onAdded: (tier: PriceTierView) => void;
}) {
  const api = useApi();
  const [errors, setErrors] = useState<TierErrors>({});
  const [busy, setBusy] = useState(false);

  const close = () => {
    setErrors({});
    onClose();
  };

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const read = readTierForm(new FormData(event.currentTarget));
    setErrors(read.ok ? {} : read.errors);
    if (!read.ok) return;
    setBusy(true);
    try {
      onAdded(await api.post<PriceTierView>("/price-tiers", read.input));
      setErrors({});
    } catch (error) {
      setErrors(addTierFailure(error));
    } finally {
      setBusy(false);
    }
  }

  return (
    <Dialog open={open} title="Add price tier" onClose={close}>
      <form onSubmit={submit} noValidate style={{ marginTop: 16 }}>
        <div className={ui.field}>
          <label htmlFor="tier-name" className={ui.label}>
            Name
          </label>
          <input id="tier-name" name="name" maxLength={80} autoComplete="off" aria-invalid={Boolean(errors.name)} />
          {errors.name && <span className={ui.fieldError}>{errors.name}</span>}
        </div>
        {errors.form && <p className={ui.fieldError}>{errors.form}</p>}
        <DialogActions>
          <button type="button" className={ui.secondary} onClick={close}>
            Cancel
          </button>
          <button type="submit" className={ui.primary} disabled={busy}>
            Add
          </button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
