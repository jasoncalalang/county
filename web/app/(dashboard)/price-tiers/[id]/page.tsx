"use client";
// One price tier: every product's base price beside its price on this tier.
import Link from "next/link";
import { useParams } from "next/navigation";
import { useCallback, useState } from "react";
import type { TierPricesView, TierProductPriceView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import {
  tierIdFromParam,
  tierLoadFailure,
  tierPriceBody,
  tierPriceFailure,
  tierPricePath,
  tierPricesPath,
  validateTierPrice,
  withoutTierPrice,
} from "@/lib/dashboard/tier-prices";
import { useLoad } from "@/lib/dashboard/use-load";
import { formatMoney } from "@/lib/format";
import { InlineEdit } from "../../_components/inline-edit";
import { OwnerOnly } from "../../_components/owner-only";
import { Placeholder, useShell } from "../../_components/shell";
import ui from "../../../ui.module.css";

export default function PriceTierPage() {
  const { id } = useParams<{ id: string }>();
  const tierId = tierIdFromParam(id);
  return <OwnerOnly>{tierId === null ? <NotFound /> : <TierEditor tierId={tierId} />}</OwnerOnly>;
}

function NotFound() {
  return (
    <div className={ui.empty}>
      <h1 className={ui.heading}>Price tier not found</h1>
      <Link href="/price-tiers" className={ui.primary}>
        Go to price tiers
      </Link>
    </div>
  );
}

function TierEditor({ tierId }: { tierId: number }) {
  const api = useApi();
  const { toast } = useShell();
  const [editing, setEditing] = useState<number | null>(null);
  const [busy, setBusy] = useState(false);

  const fetchPrices = useCallback(() => api.get<TierPricesView>(tierPricesPath(tierId)), [api, tierId]);
  const {
    data: view,
    error,
    edit,
    replace,
  } = useLoad(fetchPrices, {
    enabled: api.ready,
    onError: (failure) => {
      if (tierLoadFailure(failure) === "retry") toast("Could not load the price tier, try again", "error");
    },
  });

  const report = ({ toast: message }: ReturnType<typeof tierPriceFailure>) => {
    if (message) toast(message, "error");
  };

  /** Saves the price; resolves with the API's message for the field when it refused the price. */
  async function save(product: TierProductPriceView, text: string): Promise<string | void> {
    const body = tierPriceBody(text);
    if (!body) return;
    try {
      replace(await api.put<TierPricesView>(tierPricePath(product.productId, tierId), body));
      setEditing(null);
    } catch (failure) {
      const refused = tierPriceFailure(failure);
      if (refused.field) return refused.field;
      report(refused);
    }
  }

  async function clear(product: TierProductPriceView) {
    setBusy(true);
    try {
      await api.delete(tierPricePath(product.productId, tierId));
      edit((current) => current && withoutTierPrice(current, product.productId));
    } catch (failure) {
      report(tierPriceFailure(failure));
    } finally {
      setBusy(false);
    }
  }

  if (error && tierLoadFailure(error) === "missing") return <NotFound />;
  if (!view) return <Placeholder />;

  const tierPrice = (p: TierProductPriceView) =>
    editing === p.productId ? (
      <InlineEdit
        label={`Tier price of ${p.productName}`}
        initial={p.tierPrice?.toFixed(2) ?? ""}
        decimal
        validate={validateTierPrice}
        onCancel={() => setEditing(null)}
        onSave={(text) => save(p, text)}
      />
    ) : (
      <div className={ui.actions}>
        <button type="button" className={ui.cellButton} onClick={() => setEditing(p.productId)}>
          {p.tierPrice === null ? "Base price" : formatMoney(p.tierPrice)}
        </button>
        {p.tierPrice !== null && (
          <button type="button" className={ui.textButton} disabled={busy} onClick={() => clear(p)}>
            Clear
          </button>
        )}
      </div>
    );

  return (
    <>
      <Link href="/price-tiers" className={ui.back}>
        ← Price tiers
      </Link>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>{view.name}</h1>
      </div>
      {!view.active && <p className={ui.notice}>Retired. Resellers already on it keep these prices until you move them.</p>}

      {view.products.length === 0 ? (
        <div className={ui.empty}>
          <h2 className={ui.heading}>No products yet</h2>
          <p>Add what you sell and its price.</p>
          <Link href="/products" className={ui.primary}>
            Go to products
          </Link>
        </div>
      ) : (
        <>
          <div className={ui.tableWrap}>
            <table className={ui.table}>
              <thead>
                <tr>
                  <th scope="col">Product</th>
                  <th scope="col">Unit</th>
                  <th scope="col" className={ui.right}>
                    Base price
                  </th>
                  <th scope="col" className={ui.right}>
                    Tier price
                  </th>
                </tr>
              </thead>
              <tbody>
                {view.products.map((p) => (
                  <tr key={p.productId}>
                    <td>{p.productName}</td>
                    <td>{p.unit}</td>
                    <td className={ui.right}>{formatMoney(p.basePrice)}</td>
                    <td className={ui.right}>{tierPrice(p)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <ul className={ui.cards}>
            {view.products.map((p) => (
              <li key={p.productId}>
                <div className={ui.cardLine}>
                  <strong>{p.productName}</strong>
                  <span className={ui.small}>per {p.unit}</span>
                </div>
                <div className={ui.cardLine}>
                  <span className={ui.small}>Base price</span>
                  <span className={ui.num}>{formatMoney(p.basePrice)}</span>
                </div>
                <div className={ui.cardLine}>
                  <span className={ui.small}>Tier price</span>
                  {tierPrice(p)}
                </div>
              </li>
            ))}
          </ul>
        </>
      )}
    </>
  );
}
