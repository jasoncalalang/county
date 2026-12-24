"use client";
// Units: what the business sells its products by (plan PI9). The owner names them; whether one
// takes fractions is set when it is made. A retired unit stays on the products that have it.
import Link from "next/link";
import { useCallback, useState } from "react";
import type { UnitEditInput, UnitView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { sortUnits, unitEdit, unitFailure, validateUnitName } from "@/lib/dashboard/units";
import { useLoad } from "@/lib/dashboard/use-load";
import { AddUnit } from "../../_components/add-unit";
import { InlineEdit } from "../../_components/inline-edit";
import { OwnerOnly } from "../../_components/owner-only";
import { Placeholder, useShell } from "../../_components/shell";
import ui from "../../../ui.module.css";

export default function UnitsPage() {
  return (
    <OwnerOnly>
      <Units />
    </OwnerOnly>
  );
}

function Units() {
  const api = useApi();
  const { toast } = useShell();
  const [editing, setEditing] = useState<number | null>(null);
  const [adding, setAdding] = useState(false);
  const [busy, setBusy] = useState(false);

  const fetchUnits = useCallback(() => api.get<UnitView[]>("/units"), [api]);
  const { data: units, edit: setUnits } = useLoad(fetchUnits, {
    enabled: api.ready,
    onError: () => toast("Could not load units, try again", "error"),
  });

  async function save(unit: UnitView, change: Partial<UnitEditInput>): Promise<boolean> {
    setBusy(true);
    try {
      const updated = await api.put<UnitView>(`/units/${unit.id}`, unitEdit(unit, change));
      setUnits((all) => all && sortUnits(all.map((u) => (u.id === updated.id ? updated : u))));
      return true;
    } catch (error) {
      const message = unitFailure(error);
      if (message) toast(message, "error");
      return false;
    } finally {
      setBusy(false);
    }
  }

  const nameCell = (unit: UnitView) =>
    editing === unit.id ? (
      <InlineEdit
        label={`Name of ${unit.name}`}
        initial={unit.name}
        validate={validateUnitName}
        onCancel={() => setEditing(null)}
        onSave={async (name) => {
          if (await save(unit, { name })) setEditing(null);
        }}
      />
    ) : (
      <button type="button" className={ui.cellButton} onClick={() => setEditing(unit.id)}>
        {unit.name}
      </button>
    );

  const takes = (unit: UnitView) => (unit.fractional ? "Takes fractions" : "Whole numbers only");
  const status = (unit: UnitView) => (unit.active ? "Active" : "Retired");
  const action = (unit: UnitView) => (
    <button
      type="button"
      className={unit.active ? ui.dangerButton : ui.textButton}
      disabled={busy}
      onClick={() => save(unit, { active: !unit.active })}
    >
      {unit.active ? "Retire" : "Restore"}
    </button>
  );

  return (
    <>
      <Link href="/products" className={ui.back}>
        ← Products
      </Link>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>Units</h1>
        <button type="button" className={ui.primary} onClick={() => setAdding(true)}>
          Add unit
        </button>
      </div>
      <p className={ui.muted}>
        What you sell your products by. Orders keep the name a unit had when they were placed. A product stays on a unit
        you retire; other products can no longer be put on it.
      </p>

      {units === null ? (
        <Placeholder />
      ) : (
        <>
          <div className={ui.tableWrap}>
            <table className={ui.table}>
              <thead>
                <tr>
                  <th scope="col">Name</th>
                  <th scope="col">Quantities</th>
                  <th scope="col">Status</th>
                  <th scope="col">
                    <span className="visually-hidden">Actions</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                {units.map((u) => (
                  <tr key={u.id} className={u.active ? undefined : ui.inactiveRow}>
                    <td>{nameCell(u)}</td>
                    <td className={ui.small}>{takes(u)}</td>
                    <td>{status(u)}</td>
                    <td>{action(u)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <ul className={ui.cards}>
            {units.map((u) => (
              <li key={u.id}>
                <div className={ui.cardLine}>
                  <strong className={u.active ? undefined : ui.inactiveName}>{nameCell(u)}</strong>
                  <span className={ui.small}>{status(u)}</span>
                </div>
                <div className={ui.cardLine}>
                  <span className={ui.small}>{takes(u)}</span>
                  {action(u)}
                </div>
              </li>
            ))}
          </ul>
        </>
      )}

      <AddUnit
        open={adding}
        onClose={() => setAdding(false)}
        onAdded={(unit) => {
          setAdding(false);
          setUnits((all) => all && sortUnits([...all, unit]));
          toast(`${unit.name} added`);
        }}
      />
    </>
  );
}
