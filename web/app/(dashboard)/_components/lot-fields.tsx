"use client";
// What a lot is told by, in every form that names one: the code and the date off the pack.
import { useState } from "react";
import type { LotView } from "@/lib/api-types";
import { expiryHint } from "@/lib/dashboard/lot-forms";
import type { StockErrors } from "@/lib/dashboard/stock-forms";
import { StockField } from "./stock-dialog";

/** Whether the date was begun and not finished: the form then has none, as if it was left empty. */
export const unfinishedDate = (form: HTMLFormElement): boolean => (form.elements.namedItem("expiresOn") as HTMLInputElement).validity.badInput;

/** `lot` is what the fields start with, when there is one to correct. */
export function LotFields({ errors, lot }: { errors: StockErrors; lot?: Pick<LotView, "code" | "expiresOn"> }) {
  const [date, setDate] = useState(lot?.expiresOn ?? "");
  return (
    <>
      <StockField name="code" label="Lot code" hint="Off the pack: its lot code, its expiry date or both." error={errors.code}>
        {(input) => <input {...input} autoComplete="off" defaultValue={lot?.code} />}
      </StockField>
      <StockField name="expiresOn" label="Expiry date" hint={expiryHint(date, new Date()) ?? undefined} error={errors.expiresOn}>
        {(input) => <input {...input} type="date" defaultValue={lot?.expiresOn ?? undefined} onChange={(event) => setDate(event.target.value)} />}
      </StockField>
    </>
  );
}
