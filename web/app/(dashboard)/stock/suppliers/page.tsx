"use client";
// Suppliers (plan PI14): who the business buys from. A retired one takes no new purchase order, and
// stays on those it has.
import Link from "next/link";
import { useCallback, useState } from "react";
import type { SupplierView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { beforePurchasing } from "@/lib/dashboard/purchase-orders";
import { sortSuppliers, supplierEdit, supplierFailure } from "@/lib/dashboard/suppliers";
import { useLoad } from "@/lib/dashboard/use-load";
import { formatMobile } from "@/lib/format";
import { OwnerOnly } from "../../_components/owner-only";
import { StockTabs } from "../../_components/section-tabs";
import { Placeholder, useShell } from "../../_components/shell";
import { SupplierDialog } from "../../_components/supplier-dialog";
import ui from "../../../ui.module.css";

export default function SuppliersPage() {
  return (
    <OwnerOnly>
      <Suppliers />
    </OwnerOnly>
  );
}

function Suppliers() {
  const api = useApi();
  const { toast } = useShell();
  const [editing, setEditing] = useState<SupplierView | "new" | null>(null);
  const [busy, setBusy] = useState(false);

  const fetchSuppliers = useCallback(async () => sortSuppliers(await api.get<SupplierView[]>("/suppliers")), [api]);
  const { data: suppliers, error, edit } = useLoad(fetchSuppliers, {
    enabled: api.ready,
    onError: (failure) => {
      if (!beforePurchasing(failure)) toast("Could not load suppliers, try again", "error");
    },
  });

  const show = (saved: SupplierView) => edit((all) => all && sortSuppliers([...all.filter(({ id }) => id !== saved.id), saved]));

  async function setActive(supplier: SupplierView, active: boolean) {
    setBusy(true);
    try {
      show(await api.put<SupplierView>(`/suppliers/${supplier.id}`, supplierEdit(supplier, active)));
    } catch (failure) {
      const [message] = Object.values(supplierFailure(failure));
      if (message) toast(message, "error");
    } finally {
      setBusy(false);
    }
  }

  const nameCell = (supplier: SupplierView) => (
    <button type="button" className={ui.nameButton} onClick={() => setEditing(supplier)}>
      {supplier.name}
    </button>
  );
  const status = ({ active }: SupplierView) => (active ? "Active" : "Retired");
  const action = (supplier: SupplierView) => (
    <button type="button" className={supplier.active ? ui.dangerButton : ui.textButton} disabled={busy} onClick={() => setActive(supplier, !supplier.active)}>
      {supplier.active ? "Retire" : "Restore"}
    </button>
  );
  const add = (
    <button type="button" className={ui.primary} onClick={() => setEditing("new")}>
      Add supplier
    </button>
  );

  return (
    <>
      <StockTabs owner />
      <Link href="/stock/purchase-orders" className={ui.back}>
        ← Purchase orders
      </Link>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>Suppliers</h1>
        {suppliers !== null && suppliers.length > 0 && add}
      </div>

      {suppliers === null ? (
        beforePurchasing(error) ? (
          <p>Suppliers are not available yet. Try again in a few minutes.</p>
        ) : (
          <Placeholder />
        )
      ) : suppliers.length === 0 ? (
        <div className={ui.empty}>
          <h2 className={ui.heading}>No suppliers yet</h2>
          <p>Add who you buy your ingredients and packaging from. Then write them a purchase order.</p>
          {add}
        </div>
      ) : (
        <>
          <div className={ui.tableWrap}>
            <table className={ui.table}>
              <thead>
                <tr>
                  <th scope="col">Name</th>
                  <th scope="col">Contact</th>
                  <th scope="col">Status</th>
                  <th scope="col">
                    <span className="visually-hidden">Actions</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                {suppliers.map((supplier) => (
                  <tr key={supplier.id} className={supplier.active ? undefined : ui.inactiveRow}>
                    <td>{nameCell(supplier)}</td>
                    <td className={ui.note}>
                      <Contact supplier={supplier} />
                    </td>
                    <td>{status(supplier)}</td>
                    <td>{action(supplier)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <ul className={ui.cards}>
            {suppliers.map((supplier) => (
              <li key={supplier.id}>
                <div className={ui.cardLine}>
                  {nameCell(supplier)}
                  <span className={ui.small}>{status(supplier)}</span>
                </div>
                <div className={`${ui.cardLine} ${ui.note}`}>
                  <Contact supplier={supplier} />
                  {action(supplier)}
                </div>
              </li>
            ))}
          </ul>
        </>
      )}

      <SupplierDialog
        supplier={editing}
        onClose={() => setEditing(null)}
        onSaved={(saved) => {
          show(saved);
          toast(`${saved.name} ${editing === "new" ? "added" : "saved"}`);
          setEditing(null);
        }}
      />
    </>
  );
}

/** Who to ask for and how to reach them, as far as it is known. */
function Contact({ supplier: { contactName, mobile, email } }: { supplier: SupplierView }) {
  const known = [contactName, mobile && formatMobile(mobile), email].filter(Boolean);
  return (
    <div className={ui.small}>
      {known.map((each) => (
        <div key={each}>{each}</div>
      ))}
    </div>
  );
}
