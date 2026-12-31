"use client";
import { useId } from "react";
import { branchChoices, type BranchChoice } from "@/lib/dashboard/branches";
import ui from "../../ui.module.css";
import { useShell } from "./shell";

type Select = Pick<React.ComponentProps<"select">, "value" | "defaultValue" | "onChange">;

interface Props extends Select {
  /** What is chosen from: the open branches when it is left out. */
  choices?: BranchChoice[];
  /** What it says while none is chosen; null when one always is. */
  none?: string | null;
  error?: string;
}

/** Where something new is put, or what a screen is of (plan PI15). Nothing while the business has one branch: there is no choice. */
export function BranchField({ choices: given, none = "Choose a branch", error, ...select }: Props) {
  const { branches } = useShell();
  const id = useId();
  const choices = given ?? branchChoices(branches);
  if (choices.length === 0) return null;
  return (
    <div className={ui.field}>
      <label htmlFor={id} className={ui.label}>
        Branch
      </label>
      <select id={id} name="branchId" aria-invalid={Boolean(error)} {...select}>
        {none !== null && <option value="">{none}</option>}
        {choices.map((choice) => (
          <option key={choice.id} value={choice.id}>
            {choice.label}
          </option>
        ))}
      </select>
      {error && <span className={ui.fieldError}>{error}</span>}
    </div>
  );
}
