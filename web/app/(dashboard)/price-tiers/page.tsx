"use client";
// Price tiers: the named price lists an owner can give to resellers (build plan 2, ADR 0014).
import Link from "next/link";
import { useCallback, useState } from "react";
import type { PriceTierView, ResellerView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import {
  renameBody,
  resellerCount,
  resellersOn,
  retireBody,
  retireQuestion,
  saveTierFailure,
  validateTierName,
} from "@/lib/dashboard/price-tiers";
import { loadRows } from "@/lib/dashboard/paging";
import { useLoad } from "@/lib/dashboard/use-load";
import { AddPriceTier } from "../_components/add-price-tier";
import { Dialog, DialogActions } from "../_components/dialog";
import { InlineEdit } from "../_components/inline-edit";
import { OwnerOnly } from "../_components/owner-only";
import { Placeholder, useShell } from "../_components/shell";
import ui from "../../ui.module.css";

export default function PriceTiersPage() {
  return (
    <OwnerOnly>
      <PriceTiers />
    </OwnerOnly>
  );
}

function PriceTiers() {
  const api = useApi();
  const { toast } = useShell();
  const [editing, setEditing] = useState<number | null>(null);
  const [adding, setAdding] = useState(false);
  const [retiring, setRetiring] = useState<PriceTierView | null>(null);
  const [busy, setBusy] = useState(false);

  const fetchTiers = useCallback(() => api.get<PriceTierView[]>("/price-tiers"), [api]);
  const { data: tiers, edit: setTiers, reload } = useLoad(fetchTiers, {
    enabled: api.ready,
    onError: () => toast("Could not load price tiers, try again", "error"),
  });
  const fetchResellers = useCallback(async () => (await loadRows<ResellerView>(api.get, "/resellers", {}, Infinity)).items, [api]);
  const { data: resellers } = useLoad(fetchResellers, {
    enabled: api.ready,
    onError: () => toast("Could not load resellers, try again", "error"),
  });

  const report = (error: unknown) => {
    const message = saveTierFailure(error);
    if (message) toast(message, "error");
  };

  async function rename(tier: PriceTierView, text: string): Promise<boolean> {
    try {
      const updated = await api.put<PriceTierView>(`/price-tiers/${tier.id}`, renameBody(text));
      setTiers((all) => all?.map((t) => (t.id === updated.id ? updated : t)) ?? all);
      return true;
    } catch (error) {
      report(error);
      return false;
    }
  }

  async function retire(tier: PriceTierView) {
    setBusy(true);
    try {
      await api.put<PriceTierView>(`/price-tiers/${tier.id}`, retireBody(tier));
      setRetiring(null);
      reload();
      toast(`${tier.name} retired`);
    } catch (error) {
      report(error);
    } finally {
      setBusy(false);
    }
  }

  const nameCell = (tier: PriceTierView) =>
    !tier.active ? (
      tier.name
    ) : editing === tier.id ? (
      <InlineEdit
        label={`Name of ${tier.name}`}
        initial={tier.name}
        validate={validateTierName}
        onCancel={() => setEditing(null)}
        onSave={async (text) => {
          if (await rename(tier, text)) setEditing(null);
        }}
      />
    ) : (
      <button type="button" className={ui.cellButton} onClick={() => setEditing(tier.id)}>
        {tier.name}
      </button>
    );

  const count = (tier: PriceTierView) => (resellers ? resellerCount(resellersOn(resellers, tier.id)) : "");
  const status = (tier: PriceTierView) => (tier.active ? "Active" : "Retired");

  const question = retiring && resellers ? retireQuestion(retiring, resellersOn(resellers, retiring.id)) : null;

  const actions = (tier: PriceTierView) => (
    <div className={ui.actions}>
      <Link href={`/price-tiers/${tier.id}`} className={ui.textButton}>
        Prices
      </Link>
      {tier.active && (
        <button type="button" className={ui.dangerButton} disabled={!resellers} onClick={() => setRetiring(tier)}>
          Retire
        </button>
      )}
    </div>
  );

  return (
    <>
      <Link href="/products" className={ui.back}>
        ← Products
      </Link>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>Price tiers</h1>
        <button type="button" className={ui.primary} onClick={() => setAdding(true)}>
          Add price tier
        </button>
      </div>

      {tiers === null ? (
        <Placeholder />
      ) : tiers.length === 0 ? (
        <div className={ui.empty}>
          <h2 className={ui.heading}>No price tiers yet</h2>
          <p>Add a tier to give some resellers their own prices.</p>
          <button type="button" className={ui.primary} onClick={() => setAdding(true)}>
            Add price tier
          </button>
        </div>
      ) : (
        <>
          <div className={ui.tableWrap}>
            <table className={ui.table}>
              <thead>
                <tr>
                  <th scope="col">Name</th>
                  <th scope="col">Resellers</th>
                  <th scope="col">Status</th>
                  <th scope="col">
                    <span className="visually-hidden">Actions</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                {tiers.map((t) => (
                  <tr key={t.id} className={t.active ? undefined : ui.inactiveRow}>
                    <td>{nameCell(t)}</td>
                    <td className={ui.small}>{count(t)}</td>
                    <td>{status(t)}</td>
                    <td>{actions(t)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <ul className={ui.cards}>
            {tiers.map((t) => (
              <li key={t.id}>
                <div className={ui.cardLine}>
                  <strong className={t.active ? undefined : ui.inactiveName}>{nameCell(t)}</strong>
                  <span className={ui.small}>{status(t)}</span>
                </div>
                <div className={ui.small}>{count(t)}</div>
                {actions(t)}
              </li>
            ))}
          </ul>
        </>
      )}

      <Dialog open={question !== null} title={question?.title ?? ""} onClose={() => setRetiring(null)}>
        {question?.body.map((line) => <p key={line}>{line}</p>)}
        <DialogActions>
          <button type="button" className={ui.secondary} onClick={() => setRetiring(null)}>
            Keep
          </button>
          <button
            type="button"
            className={`${ui.primary} ${ui.dangerPrimary}`}
            disabled={busy}
            onClick={() => retiring && retire(retiring)}
          >
            Retire
          </button>
        </DialogActions>
      </Dialog>

      <AddPriceTier
        open={adding}
        onClose={() => setAdding(false)}
        onAdded={(tier) => {
          setAdding(false);
          reload();
          toast(`${tier.name} added`);
        }}
      />
    </>
  );
}
