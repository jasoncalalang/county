"use client";
import { useState } from "react";
import type { ResellerView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { startingBranch } from "@/lib/dashboard/branches";
import { addResellerFailure, readResellerForm, type ResellerErrors } from "@/lib/dashboard/reseller-form";
import ui from "../../ui.module.css";
import { BranchField } from "./branch-field";
import { Dialog, DialogActions } from "./dialog";
import { useShell } from "./shell";

export function AddReseller({
  open,
  onClose,
  onAdded,
}: {
  open: boolean;
  onClose: () => void;
  onAdded: (reseller: ResellerView) => void;
}) {
  const api = useApi();
  const { branches } = useShell();
  const [errors, setErrors] = useState<ResellerErrors>({});
  const [busy, setBusy] = useState(false);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const read = readResellerForm(new FormData(event.currentTarget), branches);
    setErrors(read.ok ? {} : read.errors);
    if (!read.ok) return;
    setBusy(true);
    try {
      onAdded(await api.post<ResellerView>("/resellers", read.input));
      setErrors({});
    } catch (error) {
      setErrors(addResellerFailure(error));
    } finally {
      setBusy(false);
    }
  }

  return (
    <Dialog open={open} title="Add reseller" onClose={onClose}>
      <form onSubmit={submit} noValidate style={{ marginTop: 16 }}>
        <div className={ui.field}>
          <label htmlFor="reseller-name" className={ui.label}>
            Name
          </label>
          <input id="reseller-name" name="name" maxLength={80} autoComplete="off" aria-invalid={Boolean(errors.name)} />
          {errors.name && <span className={ui.fieldError}>{errors.name}</span>}
        </div>
        <div className={ui.field}>
          <label htmlFor="reseller-mobile" className={ui.label}>
            Mobile number
          </label>
          <input
            id="reseller-mobile"
            name="mobile"
            type="tel"
            inputMode="tel"
            autoComplete="off"
            aria-invalid={Boolean(errors.mobile)}
            aria-describedby="reseller-mobile-hint"
          />
          <span id="reseller-mobile-hint" className={errors.mobile ? ui.fieldError : ui.small}>
            {errors.mobile ?? "09XX XXX XXXX"}
          </span>
        </div>
        <BranchField defaultValue={startingBranch(branches)} error={errors.branchId} />
        {errors.form && <p className={ui.fieldError}>{errors.form}</p>}
        <DialogActions>
          <button type="button" className={ui.secondary} onClick={onClose}>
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
