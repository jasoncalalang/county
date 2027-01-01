"use client";
// Voids a payment that was recorded by mistake (plan PI16). It says why, and stays on the pages.
import { useState } from "react";
import type { PaymentView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { voidNote, voidPayment, voidReason } from "@/lib/dashboard/payments";
import { formatMoney } from "@/lib/format";
import { Dialog } from "./dialog";
import { useShell } from "./shell";
import { StockField, StockFormEnd } from "./stock-dialog";

interface Props {
  /** The payment to void, or null while the dialog is closed. */
  payment: PaymentView | null;
  /** Voided or not: the dialog goes, and what is behind it is read again. */
  onClose: () => void;
}

export function VoidDialog({ payment, onClose }: Props) {
  return (
    <Dialog open={payment !== null} title={payment ? `Void the payment of ${formatMoney(payment.amount)}?` : ""} onClose={onClose}>
      {payment && <Form payment={payment} onClose={onClose} />}
    </Dialog>
  );
}

function Form({ payment, onClose }: { payment: PaymentView; onClose: () => void }) {
  const api = useApi();
  const { toast } = useShell();
  const [typed, setTyped] = useState("");
  const [errors, setErrors] = useState<Record<string, string | undefined>>({});
  const [busy, setBusy] = useState(false);
  const note = voidNote(payment);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const read = voidReason(typed);
    setErrors(read.ok ? {} : read.errors);
    if (!read.ok) return;
    setBusy(true);
    const save = await voidPayment(api, payment, read.input);
    setBusy(false);
    if (save.kind === "refused") return setErrors(save.errors);
    toast("Payment voided");
    onClose();
  }

  return (
    <form onSubmit={submit} noValidate>
      <p>It stays on this page, struck through, and pays for nothing any more. This cannot be undone.</p>
      {note && <p>{note}</p>}
      <StockField name="reason" label="Reason" error={errors.reason}>
        {(input) => <input {...input} autoComplete="off" value={typed} onChange={(event) => setTyped(event.target.value)} />}
      </StockField>
      <StockFormEnd message={errors.form ?? null} busy={busy} action="Void payment" onClose={onClose} />
    </form>
  );
}
