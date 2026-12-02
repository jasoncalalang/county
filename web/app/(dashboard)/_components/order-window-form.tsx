"use client";
import { useState } from "react";
import type { BusinessView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { WEEKDAYS } from "@/lib/dashboard/business-form";
import { fieldErrors, hasStatus } from "@/lib/dashboard/errors";
import { closedDays, orderWindowSummary, readOrderWindowForm, type OrderWindowErrors } from "@/lib/dashboard/order-window";
import { useShell } from "./shell";
import ui from "../../ui.module.css";

/** Ordering hours and closed days, saved on their own through PUT /settings/order-window. */
export function OrderWindowForm() {
  const api = useApi();
  const { business, setBusiness, toast } = useShell();
  const [errors, setErrors] = useState<OrderWindowErrors>({});
  const [saved, setSaved] = useState(false);
  const [busy, setBusy] = useState(false);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const { input, errors: found } = readOrderWindowForm(new FormData(event.currentTarget));
    setErrors(found);
    setSaved(false);
    if (Object.keys(found).length) return;
    setBusy(true);
    try {
      setBusiness(await api.put<BusinessView>("/settings/order-window", input));
      setSaved(true);
      setTimeout(() => setSaved(false), 4000);
    } catch (error) {
      const fields = fieldErrors(error);
      if (fields) setErrors(fields);
      else if (!hasStatus(error, 401)) toast("Could not save, try again", "error");
    } finally {
      setBusy(false);
    }
  }

  return (
    <section aria-labelledby="order-window-heading" style={{ marginTop: 32 }}>
      <h2 id="order-window-heading" className={ui.heading}>
        Ordering hours
      </h2>
      <p className={ui.small}>{orderWindowSummary(business)}</p>
      <form onSubmit={submit} noValidate>
        <div className={ui.field}>
          <label htmlFor="order-window-start" className={ui.label}>
            Opens at
          </label>
          <input
            id="order-window-start"
            name="start"
            type="time"
            defaultValue={business.orderWindowStart?.slice(0, 5) ?? ""}
            aria-invalid={Boolean(errors.start)}
            aria-describedby={errors.start ? "order-window-start-error" : undefined}
          />
          {errors.start && (
            <span id="order-window-start-error" className={ui.fieldError}>
              {errors.start}
            </span>
          )}
        </div>
        <div className={ui.field}>
          <label htmlFor="order-window-end" className={ui.label}>
            Closes at
          </label>
          <input
            id="order-window-end"
            name="end"
            type="time"
            defaultValue={business.orderWindowEnd?.slice(0, 5) ?? ""}
            aria-invalid={Boolean(errors.end)}
            aria-describedby="order-window-end-hint"
          />
          <span id="order-window-end-hint" className={errors.end ? ui.fieldError : ui.small}>
            {errors.end ?? "Leave both times empty to take orders all day."}
          </span>
        </div>
        <fieldset className={ui.days} aria-describedby={errors.restrictedDays ? "order-window-days-error" : undefined}>
          <legend className={ui.label}>Closed days</legend>
          {WEEKDAYS.map(({ day, label }) => (
            <label key={day} className={ui.day}>
              <input type="checkbox" name="restrictedDays" value={day} defaultChecked={closedDays(business).includes(day)} />
              {label}
            </label>
          ))}
          {errors.restrictedDays && (
            <span id="order-window-days-error" className={ui.fieldError} style={{ flexBasis: "100%" }}>
              {errors.restrictedDays}
            </span>
          )}
        </fieldset>
        <p className={ui.small}>Orders are not taken on a closed day. Delivery days and the cut-off are not affected.</p>
        <div className={ui.controls} style={{ marginTop: 16 }}>
          <button type="submit" className={ui.primary} disabled={busy}>
            Save hours
          </button>
          {saved && (
            <span className={ui.small} role="status">
              Saved
            </span>
          )}
        </div>
      </form>
    </section>
  );
}
