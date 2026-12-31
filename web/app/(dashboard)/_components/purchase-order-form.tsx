"use client";
// The form of a purchase order (plan PI14): a new one, or one that is still a draft.
import Link from "next/link";
import { useCallback, useEffect, useRef, useState } from "react";
import type { ProductView, PurchaseLastLineView, PurchaseOrderView, SupplierView, UnitView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { loadRows } from "@/lib/dashboard/paging";
import { draftTotal, goodsOf, purchaseDraft, readPurchase, supplierChoices, unchanged, withLine, type Goods, type PurchaseErrors } from "@/lib/dashboard/purchase-form";
import { purchaseTitle } from "@/lib/dashboard/purchase-orders";
import { createPurchase, editPurchase } from "@/lib/dashboard/purchase-saves";
import { saveKey } from "@/lib/dashboard/stock-forms";
import { useLoad } from "@/lib/dashboard/use-load";
import { formatMoney } from "@/lib/format";
import ui from "../../ui.module.css";
import { BranchField } from "./branch-field";
import { DialogActions } from "./dialog";
import { PurchaseRows } from "./purchase-rows";
import { Placeholder, useShell } from "./shell";

interface Props {
  /** The draft that is stored, or null for a new one. */
  order: PurchaseOrderView | null;
  /** What is stored by now, and what to say of it; `refused` when that is not what was typed. */
  onStored: (order: PurchaseOrderView, said: string, refused: boolean) => void;
  /** What else is done with a draft that is stored. */
  moves?: DraftMoves;
}

interface DraftMoves {
  onOrder: () => void;
  onCancel: () => void;
  /** Whether one of them is on its way. */
  busy: boolean;
}

/** What the form offers to choose from. */
interface Choices {
  goods: Goods[];
  suppliers: SupplierView[];
  units: UnitView[];
}

export function PurchaseOrderForm(props: Props) {
  const api = useApi();
  const { toast } = useShell();
  const fetchChoices = useCallback(async (): Promise<Choices> => {
    const [products, suppliers, units] = await Promise.all([
      loadRows<ProductView>(api.get, "/products", {}, Infinity),
      api.get<SupplierView[]>("/suppliers"),
      api.get<UnitView[]>("/units"),
    ]);
    return { goods: goodsOf(products.items), suppliers, units };
  }, [api]);
  const { data: choices } = useLoad(fetchChoices, {
    enabled: api.ready,
    onError: () => toast("Could not load suppliers and products, try again", "error"),
  });
  if (!choices) return <Placeholder />;
  if (!props.order && !choices.suppliers.some(({ active }) => active)) return <Missing what="supplier" href="/stock/suppliers" />;
  if (!props.order && !choices.goods.some(({ active }) => active)) return <Missing what="product" href="/products" />;
  return <Form {...choices} {...props} />;
}

function Missing({ what, href }: { what: string; href: string }) {
  return (
    <div className={ui.empty}>
      <h2 className={ui.heading}>Add a {what} first</h2>
      <p>A purchase order is what you buy of one supplier.</p>
      <Link href={href} className={ui.primary}>
        Add {what}
      </Link>
    </div>
  );
}

function Form({ order, onStored, moves, goods, suppliers, units }: Props & Choices) {
  const api = useApi();
  const { branches } = useShell();
  const [draft, setDraft] = useState(() => purchaseDraft(order, goods, branches));
  // The draft was saved, here or in another window: the form is of what is stored now.
  const [revision, setRevision] = useState(order?.revision);
  if (order && order.revision !== revision) {
    setRevision(order.revision);
    setDraft(purchaseDraft(order, goods));
  }
  const [key] = useState(() => saveKey(() => crypto.randomUUID()));
  // An earlier press of a new one, whose answer was lost: the form is of that draft from then on.
  const [earlier, setEarlier] = useState<{ order: PurchaseOrderView; message: string } | null>(null);
  const [errors, setErrors] = useState<PurchaseErrors>({});
  // The router keeps the form once its page is left: what was typed stays, why it was refused may no longer be so.
  useEffect(() => () => setErrors({}), []);
  const [busy, setBusy] = useState(false);
  const stored = order ?? earlier?.order ?? null;
  const last = useLastLines(draft.supplierId);
  const same = stored !== null && unchanged(draft, stored);
  const total = draftTotal(draft, units);
  const longer = withLine(draft);
  const form = useRef<HTMLFormElement>(null);

  /** Reads the form, and shows what does not check. */
  function checked() {
    const day = form.current!.elements.namedItem("expectedOn") as HTMLInputElement;
    const read = readPurchase(draft, units, new Date(), day.validity.badInput, stored ? [] : branches);
    setErrors(read.ok ? {} : read.errors);
    return read;
  }

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const read = checked();
    if (!read.ok) return;
    setBusy(true);
    const save = await (stored ? editPurchase(api, stored.id, draft, read.input) : createPurchase(api, key, draft, read.input, branches));
    setBusy(false);
    switch (save.kind) {
      case "refused":
        return setErrors(save.errors);
      case "earlier":
        return setEarlier(save);
      case "over":
        return onStored(save.order, save.message, true);
      case "saved":
        return onStored(save.order, `${purchaseTitle(save.order.number)} saved${stored ? "" : " as a draft"}`, false);
    }
  }

  return (
    <form ref={form} onSubmit={submit} noValidate className={ui.purchaseForm}>
      {!stored && <BranchField value={draft.branchId ?? ""} error={errors.branchId} onChange={(e) => setDraft({ ...draft, branchId: e.target.value })} />}
      <div className={ui.field}>
        <label htmlFor="purchase-supplier" className={ui.label}>
          Supplier
        </label>
        <select
          id="purchase-supplier"
          value={draft.supplierId}
          aria-invalid={Boolean(errors.supplierId)}
          onChange={(e) => setDraft({ ...draft, supplierId: e.target.value })}
        >
          <option value="">Choose a supplier</option>
          {supplierChoices(suppliers, stored?.supplierId).map(({ id, label }) => (
            <option key={id} value={id}>
              {label}
            </option>
          ))}
        </select>
        {errors.supplierId && <span className={ui.fieldError}>{errors.supplierId}</span>}
      </div>

      <h2 className={ui.heading}>Items</h2>
      <PurchaseRows draft={draft} goods={goods} from={{ last, units }} errors={errors.rows} onChange={setDraft} />
      {errors.lines && <p className={ui.fieldError}>{errors.lines}</p>}
      <div className={ui.cardLine}>
        <button type="button" className={ui.textButton} disabled={longer === draft} onClick={() => setDraft(longer)}>
          Add item
        </button>
        {total !== null && <strong className={ui.num}>Total {formatMoney(total)}</strong>}
      </div>

      <div className={ui.field}>
        <label htmlFor="purchase-expected" className={ui.label}>
          Expected (optional)
        </label>
        <input
          id="purchase-expected"
          name="expectedOn"
          type="date"
          value={draft.expectedOn}
          aria-invalid={Boolean(errors.expectedOn)}
          onChange={(e) => setDraft({ ...draft, expectedOn: e.target.value })}
        />
        {errors.expectedOn && <span className={ui.fieldError}>{errors.expectedOn}</span>}
      </div>
      <div className={ui.field}>
        <label htmlFor="purchase-note" className={ui.label}>
          Note for the supplier (optional)
        </label>
        <textarea id="purchase-note" rows={3} maxLength={200} value={draft.note} aria-invalid={Boolean(errors.note)} onChange={(e) => setDraft({ ...draft, note: e.target.value })} />
        {errors.note && <span className={ui.fieldError}>{errors.note}</span>}
      </div>

      {earlier && (
        <p className={ui.notice} role="status">
          {earlier.message}
        </p>
      )}
      {errors.form && (
        <p className={ui.fieldError} role="alert">
          {errors.form}
        </p>
      )}
      <DialogActions>
        {moves && (
          <button type="button" className={ui.dangerButton} disabled={busy || moves.busy} onClick={moves.onCancel}>
            Cancel purchase order
          </button>
        )}
        <button type="submit" className={moves ? ui.secondary : ui.primary} disabled={busy || moves?.busy}>
          {stored ? "Save" : "Save draft"}
        </button>
        {moves && (
          // A date begun and not finished reads as none: the form then equals what is stored, and says otherwise.
          <button type="button" className={ui.primary} disabled={busy || moves.busy || !same} onClick={() => checked().ok && moves.onOrder()}>
            Order
          </button>
        )}
      </DialogActions>
      {moves && <p className={`${ui.small} ${ui.right}`}>{same ? "Once it is ordered it can no longer be changed." : "Save your changes first"}</p>}
    </form>
  );
}

/** How things were last bought of the supplier that is chosen; nothing until that is read. */
function useLastLines(supplierId: string): PurchaseLastLineView[] {
  const api = useApi();
  const fetchLast = useCallback(async () => ({ supplierId, lines: await api.get<PurchaseLastLineView[]>(`/suppliers/${supplierId}/last-lines`) }), [api, supplierId]);
  const { data } = useLoad(fetchLast, { enabled: api.ready && supplierId !== "" });
  return data?.supplierId === supplierId ? data.lines : [];
}
