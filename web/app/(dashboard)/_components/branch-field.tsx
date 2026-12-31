"use client";
import { useId } from "react";
import { branchChoices } from "@/lib/dashboard/branches";
import ui from "../../ui.module.css";
import { useShell } from "./shell";

type Select = Pick<React.ComponentProps<"select">, "value" | "defaultValue" | "onChange">;

/** Where something new is put (plan PI15). Nothing while the business has one branch: there is no choice. */
export function BranchField({ error, ...select }: { error?: string } & Select) {
  const { branches } = useShell();
  const id = useId();
  const choices = branchChoices(branches);
  if (choices.length === 0) return null;
  return (
    <div className={ui.field}>
      <label htmlFor={id} className={ui.label}>
        Branch
      </label>
      <select id={id} name="branchId" aria-invalid={Boolean(error)} {...select}>
        <option value="">Choose a branch</option>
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
