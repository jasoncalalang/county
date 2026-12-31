"use client";
import { useId } from "react";
import type { BusinessInput } from "@/lib/api-types";
import { WEEKDAYS, type BusinessErrors } from "@/lib/dashboard/business-form";
import ui from "../../ui.module.css";

interface FieldProps<T> {
  initial: T;
  error?: string;
  onChange?: () => void;
}

/** Business name, cut-off and delivery days: shared by set-up and settings. */
export function BusinessFields({
  initial,
  errors,
  onChange,
}: {
  initial: BusinessInput;
  errors: BusinessErrors;
  onChange?: () => void;
}) {
  return (
    <>
      <NameField label="Business name" maxLength={80} initial={initial.name} error={errors.name} onChange={onChange} />
      <CutoffField initial={initial.cutoff} error={errors.cutoff} onChange={onChange} />
      <DaysField initial={initial.deliveryDays} error={errors.deliveryDays} onChange={onChange} />
      <p className={ui.small}>Timezone Asia/Manila · Currency PHP</p>
    </>
  );
}

/** What a business or a branch is called. */
export function NameField({ label, maxLength, initial, error, onChange }: FieldProps<string> & { label: string; maxLength: number }) {
  const id = useId();
  return (
    <div className={ui.field}>
      <label htmlFor={id} className={ui.label}>
        {label}
      </label>
      <input id={id} name="name" defaultValue={initial} maxLength={maxLength} aria-invalid={Boolean(error)} onChange={onChange} />
      {error && <span className={ui.fieldError}>{error}</span>}
    </div>
  );
}

export function CutoffField({ initial, error, onChange }: FieldProps<string>) {
  const id = useId();
  return (
    <div className={ui.field}>
      <label htmlFor={id} className={ui.label}>
        Cut-off time
      </label>
      <input
        id={id}
        name="cutoff"
        type="time"
        defaultValue={initial.slice(0, 5)}
        aria-invalid={Boolean(error)}
        aria-describedby={`${id}-hint`}
        onChange={onChange}
      />
      <span id={`${id}-hint`} className={error ? ui.fieldError : ui.small}>
        {error ?? "Orders placed at or after this time ship a day later."}
      </span>
    </div>
  );
}

export function DaysField({ initial, error, onChange }: FieldProps<number[]>) {
  const id = useId();
  return (
    <fieldset className={ui.days} aria-describedby={error ? id : undefined}>
      <legend className={ui.label}>Delivery days</legend>
      {WEEKDAYS.map(({ day, label }) => (
        <label key={day} className={ui.day}>
          <input type="checkbox" name="deliveryDays" value={day} defaultChecked={initial.includes(day)} onChange={onChange} />
          {label}
        </label>
      ))}
      {error && (
        <span id={id} className={ui.fieldError} style={{ flexBasis: "100%" }}>
          {error}
        </span>
      )}
    </fieldset>
  );
}
