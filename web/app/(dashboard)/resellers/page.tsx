"use client";
// 6.6 Resellers and their order links (functional spec 3.3).
import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useCallback, useState } from "react";
import type { PriceTierView, ResellerView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { formatMobile, formatShortDate, manilaDate } from "@/lib/format";
import { resellerActionMessage } from "@/lib/dashboard/reseller-form";
import { tierAssignedMessage, tierLabel } from "@/lib/dashboard/reseller-tier";
import { isOwner } from "@/lib/dashboard/roles";
import { afterAction, linkStatus } from "@/lib/dashboard/resellers";
import { useLoad } from "@/lib/dashboard/use-load";
import { useRows } from "@/lib/dashboard/use-rows";
import { AddReseller } from "../_components/add-reseller";
import { ResellerActions } from "../_components/reseller-actions";
import { ResellerBalance } from "../_components/reseller-balance";
import { ResellerBranchDialog, ResellerBranchLine } from "../_components/reseller-branch-dialog";
import { ResellerDaysDialog, ResellerDaysLine } from "../_components/reseller-days-dialog";
import { closing } from "../_components/dialog";
import { LoadMore } from "../_components/load-more";
import { ResellerLinkDialogs } from "../_components/reseller-link-dialogs";
import { ResellerTextsDialog, ResellerTextsLine } from "../_components/reseller-texts";
import { ResellerTierDialog } from "../_components/reseller-tier-dialog";
import { SearchBox } from "../_components/search-box";
import { Placeholder, useShell } from "../_components/shell";
import ui from "../../ui.module.css";

const STATUS = { invited: "Invited", active: "Active", blocked: "Blocked" } as const;

type Modal =
  | { kind: "add" }
  | { kind: "reveal"; reseller: ResellerView }
  | { kind: "block"; reseller: ResellerView }
  | { kind: "reissue"; reseller: ResellerView }
  | { kind: "tier"; reseller: ResellerView }
  | { kind: "days"; reseller: ResellerView }
  | { kind: "branch"; reseller: ResellerView }
  | { kind: "texts"; reseller: ResellerView }
  | null;

export default function ResellersPage() {
  const api = useApi();
  const { role, toast } = useShell();
  const owner = isOwner(role);
  const params = useSearchParams();
  const router = useRouter();
  const pathname = usePathname();
  const [modal, setModal] = useState<Modal>(params.get("add") ? { kind: "add" } : null);
  const [busy, setBusy] = useState(false);
  const [now] = useState(() => new Date());

  const {
    rows: resellers,
    more,
    searchable,
    q,
    search,
    loading,
    edit: editResellers,
    reload,
    loadMore,
  } = useRows<ResellerView>(api.get, "/resellers", {}, {
    enabled: api.ready,
    onError: () => toast("Could not load resellers, try again", "error"),
  });

  const fetchTiers = useCallback(() => api.get<PriceTierView[]>("/price-tiers"), [api]);
  const { data: tiers, reload: reloadTiers } = useLoad(fetchTiers, {
    enabled: api.ready,
    onError: () => toast("Could not load price tiers, try again", "error"),
  });

  const close = () => {
    setModal(null);
    if (params.get("add")) router.replace(pathname);
  };

  const replace = (updated: ResellerView) => editResellers((all) => all.map((r) => (r.id === updated.id ? updated : r)));

  async function action(reseller: ResellerView, name: "block" | "unblock" | "reissue-link") {
    setBusy(true);
    try {
      const updated = afterAction(reseller, await api.post<ResellerView>(`/resellers/${reseller.id}/${name}`));
      replace(updated);
      if (name === "reissue-link") setModal({ kind: "reveal", reseller: updated });
      else {
        setModal(null);
        toast(resellerActionMessage(name, reseller));
      }
    } catch {
      toast("Could not save, try again", "error");
    } finally {
      setBusy(false);
    }
  }

  const rowActions = (r: ResellerView) => (
    <ResellerActions
      reseller={r}
      now={now}
      owner={owner}
      busy={busy}
      tiersLoaded={Boolean(tiers)}
      onOpen={(kind) => setModal({ kind, reseller: r })}
      onUnblock={() => action(r, "unblock")}
      onTexts={replace}
    />
  );

  const badge = (r: ResellerView) => <span className={`${ui.badge} ${ui[r.status]}`}>{STATUS[r.status]}</span>;
  const expiry = (r: ResellerView) => {
    const status = linkStatus(r, now);
    return <span className={status.expired ? ui.dangerText : undefined}>{status.label}</span>;
  };
  const lastOrder = (r: ResellerView) => (r.lastOrderAt ? formatShortDate(manilaDate(new Date(r.lastOrderAt))) : "No orders yet");

  return (
    <>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>Resellers</h1>
        <div className={ui.actions}>
          {owner && (
            <Link href="/import" className={ui.secondary}>
              Import
            </Link>
          )}
          <button type="button" className={ui.primary} onClick={() => setModal({ kind: "add" })}>
            Add reseller
          </button>
        </div>
      </div>

      {searchable && (
        <SearchBox label="Search resellers" onSearch={search} />
      )}

      {resellers === null ? (
        <Placeholder />
      ) : resellers.length === 0 && q !== null ? (
        <div className={ui.empty}>
          <p>No resellers match “{q}”.</p>
        </div>
      ) : resellers.length === 0 ? (
        <div className={ui.empty}>
          <h2 className={ui.heading}>No resellers yet</h2>
          <p>Add the people who order from you.</p>
          <button type="button" className={ui.primary} onClick={() => setModal({ kind: "add" })}>
            Add reseller
          </button>
        </div>
      ) : (
        <>
          <div className={ui.tableWrap}>
            <table className={ui.table}>
              <thead>
                <tr>
                  <th scope="col">Name</th>
                  <th scope="col">Mobile</th>
                  <th scope="col">Status</th>
                  <th scope="col">Price tier</th>
                  <th scope="col">Link</th>
                  <th scope="col">Last order</th>
                  <th scope="col">
                    <span className="visually-hidden">Actions</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                {resellers.map((r) => (
                  <tr key={r.id}>
                    <td>
                      <strong>{r.name}</strong>
                      <ResellerBranchLine reseller={r} />
                      <ResellerDaysLine reseller={r} />
                      <ResellerBalance reseller={r} />
                      <ResellerTextsLine reseller={r} />
                    </td>
                    <td className={ui.num}>{formatMobile(r.mobile)}</td>
                    <td>{badge(r)}</td>
                    <td className={ui.small}>{tierLabel(r, tiers)}</td>
                    <td className={ui.small}>{expiry(r)}</td>
                    <td className={ui.small}>{lastOrder(r)}</td>
                    <td>{rowActions(r)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <ul className={ui.cards}>
            {resellers.map((r) => (
              <li key={r.id}>
                <div className={ui.cardLine}>
                  <strong>{r.name}</strong>
                  {badge(r)}
                </div>
                <div className={ui.small}>
                  {formatMobile(r.mobile)} · {lastOrder(r)}
                </div>
                <ResellerBranchLine reseller={r} />
                <ResellerDaysLine reseller={r} />
                <ResellerBalance reseller={r} />
                <ResellerTextsLine reseller={r} />
                <div className={ui.small}>{tierLabel(r, tiers)}</div>
                <div className={ui.small}>{expiry(r)}</div>
                {rowActions(r)}
              </li>
            ))}
          </ul>
          <LoadMore more={more} loading={loading} onClick={loadMore} />
        </>
      )}

      <AddReseller
        open={modal?.kind === "add"}
        onClose={close}
        onAdded={(r) => {
          reload();
          setModal({ kind: "reveal", reseller: r });
        }}
      />

      <ResellerTierDialog
        reseller={modal?.kind === "tier" ? modal.reseller : null}
        tiers={tiers ?? []}
        onClose={close}
        onStale={reloadTiers}
        onSaved={(updated, tierName) => {
          replace(updated);
          setModal(null);
          toast(tierAssignedMessage(updated, tierName));
        }}
      />

      <ResellerDaysDialog
        reseller={modal?.kind === "days" ? modal.reseller : null}
        onClose={close}
        onSaved={(updated) => (replace(updated), setModal(null))}
      />

      <ResellerBranchDialog
        reseller={modal?.kind === "branch" ? modal.reseller : null}
        onClose={close}
        onSaved={(updated) => (replace(updated), setModal(null))}
      />

      <ResellerTextsDialog
        reseller={modal?.kind === "texts" ? modal.reseller : null}
        onClose={close}
        onSaved={(updated) => (replace(updated), setModal(closing(modal)))}
      />

      <ResellerLinkDialogs
        open={modal?.kind === "reveal" || modal?.kind === "block" || modal?.kind === "reissue" ? modal : null}
        now={now}
        busy={busy}
        onClose={close}
        onAct={action}
      />
    </>
  );
}
