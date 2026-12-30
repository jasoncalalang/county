"use client";
// Adds a supplier, or changes one (plan PI14): who the business buys from and how to reach them.
import { useState } from "react";
import type { SupplierView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { readSupplier, supplierFailure, type SupplierErrors } from "@/lib/dashboard/suppliers";
import { Dialog } from "./dialog";
import { StockField, StockFormEnd } from "./stock-dialog";

interface Props {
  /** The one to change, "new" to add one, or null while the dialog is closed. */
  supplier: SupplierView | "new" | null;
  onClose: () => void;
  onSaved: (supplier: SupplierView) => void;
}

export function SupplierDialog({ supplier, ...rest }: Props) {
  return (
    <Dialog open={supplier !== null} title={supplier && supplier !== "new" ? `Change ${supplier.name}` : "Add supplier"} onClose={rest.onClose}>
      <SupplierForm stored={supplier === "new" ? null : supplier} {...rest} />
    </Dialog>
  );
}

function SupplierForm({ stored, onClose, onSaved }: { stored: SupplierView | null } & Pick<Props, "onClose" | "onSaved">) {
  const api = useApi();
  const [errors, setErrors] = useState<SupplierErrors>({});
  const [busy, setBusy] = useState(false);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const read = readSupplier(new FormData(event.currentTarget));
    setErrors(read.ok ? {} : read.errors);
    if (!read.ok) return;
    setBusy(true);
    try {
      onSaved(await (stored ? api.put<SupplierView>(`/suppliers/${stored.id}`, read.input) : api.post<SupplierView>("/suppliers", read.input)));
    } catch (error) {
      setErrors(supplierFailure(error));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={submit} noValidate style={{ marginTop: 16 }}>
      <StockField name="name" label="Name" error={errors.name}>
        {(input) => <input {...input} maxLength={80} autoComplete="off" defaultValue={stored?.name} />}
      </StockField>
      <StockField name="contactName" label="Contact person (optional)" error={errors.contactName}>
        {(input) => <input {...input} maxLength={80} autoComplete="off" defaultValue={stored?.contactName} />}
      </StockField>
      <StockField name="mobile" label="Mobile number (optional)" error={errors.mobile}>
        {(input) => <input {...input} type="tel" autoComplete="off" placeholder="0917 123 4567" defaultValue={stored?.mobile ?? undefined} />}
      </StockField>
      <StockField name="email" label="Email address (optional)" error={errors.email}>
        {(input) => <input {...input} type="email" autoComplete="off" defaultValue={stored?.email ?? undefined} />}
      </StockField>
      <StockField name="address" label="Address (optional)" error={errors.address}>
        {(input) => <textarea {...input} rows={2} maxLength={200} defaultValue={stored?.address} />}
      </StockField>
      <StockField name="note" label="Note (optional)" hint="For you: it is not on a purchase order." error={errors.note}>
        {(input) => <textarea {...input} rows={2} maxLength={200} defaultValue={stored?.note} />}
      </StockField>
      <StockFormEnd message={errors.form ?? null} busy={busy} action={stored ? "Save" : "Add"} onClose={onClose} />
    </form>
  );
}
