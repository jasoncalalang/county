"use client";
// What a lot is told by, in every form that names one: the code and the date off the pack.
import { useState } from "react";
import { expiryHint } from "@/lib/dashboard/lot-forms";
import type { StockErrors } from "@/lib/dashboard/stock-forms";
import { StockField } from "./stock-dialog";

/** Whether the date was begun and not finished: the form then has none, as if it was left empty. */
export const unfinishedDate = (form: HTMLFormElement): boolean => (form.elements.namedItem("expiresOn") as HTMLInputElement).validity.badInput;

export function LotFields({ errors }: { errors: StockErrors }) {
  const [date, setDate] = useState("");
  return (
    <>
      <StockField name="code" label="Lot code" hint="Off the pack: its lot code, its expiry date or both." error={errors.code}>
        {(input) => <input {...input} autoComplete="off" />}
      </StockField>
      <StockField name="expiresOn" label="Expiry date" hint={expiryHint(date, new Date()) ?? undefined} error={errors.expiresOn}>
        {(input) => <input {...input} type="date" onChange={(event) => setDate(event.target.value)} />}
      </StockField>
    </>
  );
}
