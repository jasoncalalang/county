"use client";
// The two dates of a period of delivery dates, each with the message that refused it, and what
// acts on them beside (plan PI8).
import { useId } from "react";
import type { Period, PeriodErrors } from "@/lib/dashboard/reports";
import ui from "../../ui.module.css";

interface Props {
  period: Period;
  errors: PeriodErrors;
  onChange: (period: Period) => void;
  children?: React.ReactNode;
}

export function PeriodFields({ period, errors, onChange, children }: Props) {
  // Ids of this instance: a screen the owner left stays in the page, hidden, with its own fields.
  const id = useId();
  return (
    <fieldset className={ui.controls} style={{ border: 0, margin: 0, padding: 0, alignItems: "start" }}>
      <legend className={ui.label} style={{ marginBottom: 8 }}>
        Delivery dates
      </legend>
      <DateField id={`${id}-from`} label="From" value={period.from} error={errors.from} onChange={(from) => onChange({ ...period, from })} />
      <DateField id={`${id}-to`} label="To" value={period.to} error={errors.to} onChange={(to) => onChange({ ...period, to })} />
      {children}
    </fieldset>
  );
}

function DateField({ id, label, value, error, onChange }: { id: string; label: string; value: string; error?: string; onChange: (value: string) => void }) {
  return (
    <div className={ui.field}>
      <label htmlFor={id} className={ui.label}>
        {label}
      </label>
      <input id={id} type="date" value={value} onChange={(e) => onChange(e.target.value)} aria-invalid={Boolean(error)} />
      {error && <span className={ui.fieldError}>{error}</span>}
    </div>
  );
}
