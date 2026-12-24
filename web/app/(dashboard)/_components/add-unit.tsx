"use client";
import { useState } from "react";
import type { UnitView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { unitFailure, unitInput, type UnitErrors } from "@/lib/dashboard/units";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";

export function AddUnit({
  open,
  onClose,
  onAdded,
}: {
  open: boolean;
  onClose: () => void;
  onAdded: (unit: UnitView) => void;
}) {
  const api = useApi();
  const [errors, setErrors] = useState<UnitErrors>({});
  const [busy, setBusy] = useState(false);

  const close = () => {
    setErrors({});
    onClose();
  };

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const read = unitInput(new FormData(event.currentTarget));
    setErrors(read.ok ? {} : read.errors);
    if (!read.ok) return;
    setBusy(true);
    try {
      onAdded(await api.post<UnitView>("/units", read.input));
    } catch (error) {
      setErrors({ form: unitFailure(error) ?? undefined });
    } finally {
      setBusy(false);
    }
  }

  return (
    <Dialog open={open} title="Add unit" onClose={close}>
      <form onSubmit={submit} noValidate style={{ marginTop: 16 }}>
        <div className={ui.field}>
          <label htmlFor="unit-name" className={ui.label}>
            Name
          </label>
          <input id="unit-name" name="name" maxLength={20} autoComplete="off" aria-invalid={Boolean(errors.name)} />
          {errors.name && <span className={ui.fieldError}>{errors.name}</span>}
        </div>
        <label className={ui.toggle} style={{ marginBottom: 16 }}>
          <input type="checkbox" role="switch" name="fractional" />
          Takes fractions, such as 1.5: weighed or measured goods. This cannot be changed later
        </label>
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
