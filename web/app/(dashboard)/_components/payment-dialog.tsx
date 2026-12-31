"use client";
// Records what a reseller paid (plan PI16): how much, how, when, and which orders it is for.
import { useState } from "react";
import { useApi } from "@/lib/dashboard/api";
import { leftAsCredit, newPayment, recordPayment, validate, withAmount, withLine, withTarget, type PaymentErrors, type PaymentForm, type PaymentTarget } from "@/lib/dashboard/payment-form";
import { METHODS } from "@/lib/dashboard/payments";
import { saveKey } from "@/lib/dashboard/stock-forms";
import { formatMoney, formatShortDate } from "@/lib/format";
import ui from "../../ui.module.css";
import { Dialog } from "./dialog";
import { useShell } from "./shell";
import { StockField, StockFormEnd } from "./stock-dialog";

interface Props {
  title: string;
  /** What it can be for, or null while the dialog is closed. */
  target: PaymentTarget | null;
  /** Saved or not: the dialog goes, and what is behind it is read again. A save without an answer may have gone through. */
  onClose: () => void;
}

export function PaymentDialog({ title, target, onClose }: Props) {
  return (
    <Dialog open={target !== null} title={title} onClose={onClose}>
      {target && <Form target={target} onClose={onClose} />}
    </Dialog>
  );
}

function Form({ target, onClose }: { target: PaymentTarget; onClose: () => void }) {
  const api = useApi();
  const { toast } = useShell();
  const [key] = useState(() => saveKey(() => crypto.randomUUID()));
  const [form, setForm] = useState(() => newPayment(target, new Date()));
  const [errors, setErrors] = useState<PaymentErrors>({});
  const [busy, setBusy] = useState(false);
  const type = (typed: Partial<PaymentForm>) => setForm({ ...form, ...typed });

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const read = validate(form, new Date());
    setErrors(read.ok ? {} : read.errors);
    if (!read.ok) return;
    setBusy(true);
    const save = await recordPayment(api, key, form.target, read.input);
    setBusy(false);
    switch (save.kind) {
      case "refused":
        return setErrors(save.errors);
      case "changed":
        setErrors({ form: save.message });
        return setForm((now) => withTarget(now, save.target));
      case "over":
        toast(save.message, "error");
        return onClose();
      case "saved":
        toast(`Payment of ${formatMoney(save.payment.amount)} recorded`);
        return onClose();
    }
  }

  return (
    <form onSubmit={submit} noValidate>
      <StockField name="amount" label="Amount" error={errors.amount}>
        {(input) => <input {...input} inputMode="decimal" autoComplete="off" value={form.amount} onChange={(event) => setForm(withAmount(form, event.target.value))} />}
      </StockField>
      <StockField name="method" label="Paid by" error={errors.method}>
        {(input) => (
          <select {...input} value={form.method} onChange={(event) => type({ method: event.target.value as PaymentForm["method"] })}>
            <option value="">Choose how</option>
            {METHODS.map(({ method, label }) => (
              <option key={method} value={method}>
                {label}
              </option>
            ))}
          </select>
        )}
      </StockField>
      <StockField name="paid-on" label="Paid on" error={errors.paidOn}>
        {(input) => <input {...input} type="date" value={form.paidOn} onChange={(event) => type({ paidOn: event.target.value })} />}
      </StockField>
      <StockField name="reference" label="Reference (optional)" error={errors.reference}>
        {(input) => <input {...input} autoComplete="off" value={form.reference} onChange={(event) => type({ reference: event.target.value })} />}
      </StockField>
      <StockField name="note" label="Note (optional)" error={errors.note}>
        {(input) => <input {...input} autoComplete="off" value={form.note} onChange={(event) => type({ note: event.target.value })} />}
      </StockField>
      <Split form={form} errors={errors} onChange={setForm} />
      <StockFormEnd message={errors.form ?? null} busy={busy} action="Record payment" onClose={onClose} />
    </form>
  );
}

/** What of the money is for which order. */
function Split({ form, errors, onChange }: { form: PaymentForm; errors: PaymentErrors; onChange: (form: PaymentForm) => void }) {
  const credit = leftAsCredit(form);
  return (
    <>
      {form.target.orders.map(({ id, number, deliveryDate, status, amountDue }) => (
        <StockField
          key={id}
          name={`order-${id}`}
          label={`Order #${number}`}
          hint={`${formatMoney(amountDue)} left to pay · ${formatShortDate(deliveryDate)}${status === "delivered" ? "" : " · not delivered yet"}`}
          error={errors.lines?.[id]}
        >
          {(input) => <input {...input} inputMode="decimal" autoComplete="off" value={form.split[id] ?? ""} onChange={(event) => onChange(withLine(form, id, event.target.value))} />}
        </StockField>
      ))}
      {errors.allocations && <p className={ui.fieldError}>{errors.allocations}</p>}
      <p className={ui.small} aria-live="polite">
        {credit > 0 && `${formatMoney(credit)} is left as credit`}
      </p>
    </>
  );
}
