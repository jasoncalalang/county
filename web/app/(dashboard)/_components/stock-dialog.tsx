"use client";
// What the dialogs on stock and its lots share (plans PI11 and PI12): the stock read when one opens, a save that a
// colleague's change may overtake, and the fields.
import { useCallback, useState } from "react";
import type { ProductStockView, StockRowView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { hasStatus } from "@/lib/dashboard/errors";
import type { LotStock } from "@/lib/dashboard/lot-forms";
import { stockFigures } from "@/lib/dashboard/stock";
import { stockOf, type Read, type REASONS, type StockErrors, type StockSave } from "@/lib/dashboard/stock-forms";
import { useLoad } from "@/lib/dashboard/use-load";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";
import { useShell } from "./shell";

/** What a dialog is given to work with. */
export interface StockFormProps<S = ProductStockView> {
  /** The product's stock when the dialog opened, with the lot in a dialog on one. */
  loaded: S;
  /** The dialog goes: it was cancelled. */
  onClose: () => void;
  /** The dialog goes and what is behind it is read again: it saved, or there is nothing left to save. */
  onDone: () => void;
}

/** The same for a form on one of its variants. */
export interface VariantFormProps extends StockFormProps {
  /** The variant as the page showed it. */
  row: StockRowView;
}

interface Props {
  title: string;
  /** The product to read, or null while the dialog is closed. */
  productId: number | null;
  onClose: () => void;
  children: (loaded: ProductStockView) => React.ReactNode;
}

export function StockDialog({ title, productId, onClose, children }: Props) {
  return (
    <Dialog open={productId !== null} title={title} onClose={onClose}>
      {productId !== null && (
        <Loaded productId={productId} onClose={onClose}>
          {children}
        </Loaded>
      )}
    </Dialog>
  );
}

function Loaded({ productId, onClose, children }: Pick<Props, "onClose" | "children"> & { productId: number }) {
  const api = useApi();
  const fetchStock = useCallback(() => stockOf(api, productId), [api, productId]);
  const { data, error } = useLoad(fetchStock, { enabled: api.ready });
  if (data) return children(data);
  return (
    <>
      <p role="status">{!error ? "Loading…" : hasStatus(error, 404) ? "This product no longer exists." : "Could not load the stock, try again"}</p>
      <DialogActions>
        <button type="button" className={ui.secondary} onClick={onClose}>
          Close
        </button>
      </DialogActions>
    </>
  );
}

/**
 * The state of a form on stock. It keeps the figures the dialog opened with, whatever is read
 * behind it, until a save is refused because they are not the ones now.
 */
export function useStockForm<S extends ProductStockView>({ loaded, onDone }: Pick<StockFormProps<S>, "loaded" | "onDone">) {
  const { toast } = useShell();
  const [stock, setStock] = useState(loaded);
  const [changed, setChanged] = useState<string | null>(null);
  const [errors, setErrors] = useState<StockErrors>({});
  const [busy, setBusy] = useState(false);

  /** Sends what was read, and says `done` of what it saved. */
  async function submit<I, T>(read: Read<I>, save: (input: I) => Promise<StockSave<T, S>>, done: (result: T) => string) {
    setErrors(read.ok ? {} : read.errors);
    if (!read.ok) return;
    setBusy(true);
    const answer = await save(read.input);
    setBusy(false);
    setChanged(answer.kind === "changed" ? answer.message : null);
    switch (answer.kind) {
      case "refused":
        return setErrors(answer.errors);
      case "changed":
        return setStock(answer.stock);
      case "over":
        toast(answer.message, "error");
        return onDone();
      case "saved":
        toast(done(answer.result));
        return onDone();
    }
  }

  return { stock, message: errors.form ?? changed, errors, busy, submit };
}

/** What the form goes by as in stock, promised and available. */
export function Figures({ stock, row }: { stock: ProductStockView; row: StockRowView }) {
  return <p className={ui.small}>{stockFigures(stock.variants.find(({ id }) => id === row.id) ?? row)}</p>;
}

/** What the form goes by as in the lot. */
export function InLot({ stock: { lot, unitName } }: { stock: LotStock }) {
  return (
    <p className={ui.small}>
      {lot.onHand} {unitName} in this lot
    </p>
  );
}

interface FormEndProps {
  message: string | null;
  busy: boolean;
  action: string;
  onClose: () => void;
  /** What stands under the message. */
  children?: React.ReactNode;
}

/** What a refusal says of the whole form, and its buttons. */
export function StockFormEnd({ message, busy, action, onClose, children }: FormEndProps) {
  return (
    <>
      {message && (
        <p className={ui.fieldError} role="alert">
          {message}
        </p>
      )}
      {children}
      <DialogActions>
        <button type="button" className={ui.secondary} onClick={onClose}>
          Cancel
        </button>
        <button type="submit" className={ui.primary} disabled={busy}>
          {action}
        </button>
      </DialogActions>
    </>
  );
}

interface FieldProps {
  name: string;
  label: string;
  error?: string;
  /** What is always said under the field. */
  hint?: string;
}

/** A field with its label, and what is wrong with it. */
export function StockField({ name, label, error, hint, children }: FieldProps & { children: (input: { id: string; name: string; "aria-invalid": boolean }) => React.ReactNode }) {
  const id = `stock-${name}`;
  return (
    <div className={ui.field}>
      <label htmlFor={id} className={ui.label}>
        {label}
      </label>
      {children({ id, name, "aria-invalid": Boolean(error) })}
      {hint && <span className={ui.small}>{hint}</span>}
      {error && <span className={ui.fieldError}>{error}</span>}
    </div>
  );
}

/** Why goods came in or went out. */
export function ReasonField({ groups, error }: { groups: typeof REASONS; error?: string }) {
  return (
    <StockField name="reason" label="Reason" error={error}>
      {(input) => (
        <select {...input} defaultValue="">
          <option value="">Choose a reason</option>
          {groups.map(({ label, reasons }) => (
            <optgroup key={label} label={label}>
              {reasons.map((each) => (
                <option key={each.reason} value={each.reason}>
                  {each.label}
                </option>
              ))}
            </optgroup>
          ))}
        </select>
      )}
    </StockField>
  );
}

/** A quantity in the product's base unit. */
export function AmountField({ initial, onType, ...field }: FieldProps & { initial?: string; onType?: (text: string) => void }) {
  return (
    <StockField {...field}>
      {(input) => <input {...input} inputMode="decimal" autoComplete="off" defaultValue={initial} onChange={onType && ((event) => onType(event.target.value))} />}
    </StockField>
  );
}

export function NoteField({ error }: { error?: string }) {
  return (
    <StockField name="note" label="Note (optional)" error={error}>
      {(input) => <input {...input} autoComplete="off" />}
    </StockField>
  );
}
