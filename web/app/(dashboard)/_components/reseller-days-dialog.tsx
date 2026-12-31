"use client";
import { useState } from "react";
import type { ResellerView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { calendarAt } from "@/lib/dashboard/branches";
import { WEEKDAYS } from "@/lib/dashboard/business-form";
import { daysSavedMessage, readDaysChoice, resellerDaysLabel, saveDaysFailure, withDeliveryDays } from "@/lib/dashboard/reseller-days";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";
import { useShell } from "./shell";

/** The small line under a reseller's name: their own delivery days, or nothing when they follow their branch's. */
export function ResellerDaysLine({ reseller }: { reseller: ResellerView }) {
  const { branches, business } = useShell();
  const label = resellerDaysLabel(reseller, calendarAt(branches, reseller, business));
  return label ? <div className={ui.small}>{label}</div> : null;
}

interface Props {
  reseller: ResellerView | null;
  onClose: () => void;
  onSaved: (updated: ResellerView) => void;
}

/** The owner limits a reseller to some of the days their branch delivers on (plans PI7 and PI15). */
export function ResellerDaysDialog({ reseller, onClose, onSaved }: Props) {
  return (
    <Dialog open={reseller !== null} title={reseller ? `Delivery days for ${reseller.name}` : ""} onClose={onClose}>
      {reseller && <DaysForm reseller={reseller} onClose={onClose} onSaved={onSaved} />}
    </Dialog>
  );
}

function DaysForm({ reseller, onClose, onSaved }: Props & { reseller: ResellerView }) {
  const api = useApi();
  const { branches, business, toast } = useShell();
  const calendar = calendarAt(branches, reseller, business);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const own = reseller.deliveryDays ?? [];

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const choice = readDaysChoice(new FormData(event.currentTarget), calendar);
    setBusy(true);
    try {
      const updated = withDeliveryDays(reseller, await api.put<ResellerView>(`/resellers/${reseller.id}/delivery-days`, choice));
      onSaved(updated);
      toast(daysSavedMessage(updated, updated.deliveryDays ?? []));
    } catch (failure) {
      const refused = saveDaysFailure(failure);
      setError(refused.field ?? null);
      if (refused.toast) toast(refused.toast, "error");
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={submit} noValidate style={{ marginTop: 16 }}>
      <fieldset className={ui.days} aria-describedby="reseller-days-hint">
        <legend className={ui.label}>Delivery days</legend>
        {WEEKDAYS.filter(({ day }) => calendar.deliveryDays.includes(day)).map(({ day, label }) => (
          <label key={day} className={ui.day}>
            <input type="checkbox" name="deliveryDays" value={day} defaultChecked={own.includes(day)} />
            {label}
          </label>
        ))}
        <span id="reseller-days-hint" className={error ? ui.fieldError : ui.small} style={{ flexBasis: "100%" }}>
          {error ?? "Tick none to deliver on every delivery day"}
        </span>
      </fieldset>
      <DialogActions>
        <button type="button" className={ui.secondary} onClick={onClose}>
          Cancel
        </button>
        <button type="submit" className={ui.primary} disabled={busy}>
          Save
        </button>
      </DialogActions>
    </form>
  );
}
