"use client";
// Moves stock from one branch to another (plan PI15): from where, to where, and what goes.
import { useState } from "react";
import { useApi } from "@/lib/dashboard/api";
import { branchChoices, branchLabel, OTHER_BRANCH } from "@/lib/dashboard/branches";
import { saveKey } from "@/lib/dashboard/stock-forms";
import { newTransfer, readTransfer, saveTransfer, withFrom, type TransferErrors } from "@/lib/dashboard/transfer-form";
import { BranchField } from "./branch-field";
import { Dialog } from "./dialog";
import { useShell } from "./shell";
import { StockField, StockFormEnd } from "./stock-dialog";
import { TransferRows } from "./transfer-rows";

interface Props {
  /** Saved or not: the dialog goes. */
  onClose: () => void;
}

export function TransferDialog({ open, onClose }: Props & { open: boolean }) {
  return (
    <Dialog open={open} title="Move stock" onClose={onClose}>
      {open && <TransferForm onClose={onClose} />}
    </Dialog>
  );
}

function TransferForm({ onClose }: Props) {
  const api = useApi();
  const { branches, toast } = useShell();
  const [key] = useState(() => saveKey(() => crypto.randomUUID()));
  const [draft, setDraft] = useState(newTransfer);
  const [errors, setErrors] = useState<TransferErrors>({});
  const [busy, setBusy] = useState(false);
  const { from, to, note } = draft;

  /** What was wrong was of lines that are gone. */
  function leave(place: string) {
    setDraft(withFrom(draft, place, branches));
    setErrors({});
  }

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const read = readTransfer(draft, branches);
    setErrors(read.ok ? {} : read.errors);
    if (!read.ok) return;
    setBusy(true);
    const save = await saveTransfer(api, key, draft, read.input);
    setBusy(false);
    if (save.kind === "refused") return setErrors(save.errors);
    toast(`Stock moved to ${branchLabel(branches, { branchId: save.transfer.toBranchId }) ?? OTHER_BRANCH}`);
    onClose();
  }

  return (
    <form onSubmit={submit} noValidate>
      <BranchField label="From" value={from} error={errors.from} onChange={(event) => leave(event.target.value)} />
      <BranchField
        label="To"
        choices={branchChoices(branches).filter(({ id }) => String(id) !== from)}
        value={to}
        error={errors.to}
        onChange={(event) => setDraft({ ...draft, to: event.target.value })}
      />
      {from && <TransferRows key={from} branchId={Number(from)} draft={draft} errors={errors} onChange={setDraft} />}
      <StockField name="note" label="Note (optional)" error={errors.note}>
        {(input) => <input {...input} autoComplete="off" value={note} onChange={(event) => setDraft({ ...draft, note: event.target.value })} />}
      </StockField>
      <StockFormEnd message={errors.form ?? null} busy={busy} action="Move" onClose={onClose} />
    </form>
  );
}
