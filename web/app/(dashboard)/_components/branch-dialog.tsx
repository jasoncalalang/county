"use client";
// The owner adds, changes or closes a branch (plan PI15). A refusal keeps the dialog open and says why.
import { useState } from "react";
import type { BranchView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { addBranch, changeBranch, closeBranch, readBranchForm, readNewBranchForm, type BranchErrors, type BranchSave } from "@/lib/dashboard/branch-form";
import ui from "../../ui.module.css";
import { CutoffField, DaysField, NameField } from "./business-fields";
import { Dialog } from "./dialog";
import { useShell } from "./shell";
import { StockFormEnd } from "./stock-dialog";

/** What was asked for. */
export type BranchAsk = { to: "add" } | { to: "change" | "close"; branch: BranchView };

const MAX_NAME = 40;

export function BranchDialog({ asked, onClose }: { asked: BranchAsk | null; onClose: () => void }) {
  return (
    <Dialog open={asked !== null} title={asked ? titleOf(asked) : ""} onClose={onClose}>
      {asked?.to === "add" && <AddForm onClose={onClose} />}
      {asked?.to === "change" && <ChangeForm branch={asked.branch} onClose={onClose} />}
      {asked?.to === "close" && <CloseForm branch={asked.branch} onClose={onClose} />}
    </Dialog>
  );
}

function titleOf(asked: BranchAsk): string {
  if (asked.to === "add") return "Add a branch";
  return asked.to === "change" ? `Change ${asked.branch.name}` : `Close ${asked.branch.name}?`;
}

function AddForm({ onClose }: { onClose: () => void }) {
  const api = useApi();
  const { branches } = useShell();
  const first = branches.find((branch) => branch.first);
  return (
    <BranchForm action="Add" read={readNewBranchForm} save={(input) => addBranch(api, input)} said="added" onClose={onClose}>
      {(errors) => (
        <>
          <NameField label="Branch name" maxLength={MAX_NAME} initial="" error={errors.name} />
          <p className={ui.small}>It starts with the cut-off, the delivery days and the calendar of {first?.name}. Change them once it is added.</p>
        </>
      )}
    </BranchForm>
  );
}

function ChangeForm({ branch, onClose }: { branch: BranchView; onClose: () => void }) {
  const api = useApi();
  return (
    <BranchForm action="Save" read={readBranchForm} save={(input) => changeBranch(api, branch.id, input)} said="saved" onClose={onClose}>
      {(errors) => (
        <>
          <NameField label="Branch name" maxLength={MAX_NAME} initial={branch.name} error={errors.name} />
          <CutoffField initial={branch.cutoff} error={errors.cutoff} />
          <DaysField initial={branch.deliveryDays} error={errors.deliveryDays} />
          <p className={ui.small}>Changes apply to orders placed after you save. Existing orders keep their delivery date.</p>
        </>
      )}
    </BranchForm>
  );
}

function CloseForm({ branch, onClose }: { branch: BranchView; onClose: () => void }) {
  const api = useApi();
  return (
    <BranchForm action="Close" read={() => ({ ok: true, input: undefined })} save={() => closeBranch(api, branch.id)} said="closed" onClose={onClose}>
      {() => <p>It takes no more orders and no more stock, and it cannot be opened again. Its history stays.</p>}
    </BranchForm>
  );
}

interface FormProps<T> {
  action: string;
  read: (data: FormData) => { ok: true; input: T } | { ok: false; errors: BranchErrors };
  save: (input: T) => Promise<BranchSave>;
  /** What the branch then is: "added". */
  said: string;
  onClose: () => void;
  children: (errors: BranchErrors) => React.ReactNode;
}

function BranchForm<T>({ action, read, save, said, onClose, children }: FormProps<T>) {
  const { setBranch, toast } = useShell();
  const [errors, setErrors] = useState<BranchErrors>({});
  const [busy, setBusy] = useState(false);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const typed = read(new FormData(event.currentTarget));
    setErrors(typed.ok ? {} : typed.errors);
    if (!typed.ok) return;
    setBusy(true);
    const answer = await save(typed.input);
    setBusy(false);
    if (!answer.ok) return setErrors(answer.errors);
    setBranch(answer.branch);
    toast(`${answer.branch.name} is ${said}`);
    onClose();
  }

  return (
    <form onSubmit={submit} noValidate>
      {children(errors)}
      <StockFormEnd message={errors.form ?? null} busy={busy} action={action} onClose={onClose} />
    </form>
  );
}
