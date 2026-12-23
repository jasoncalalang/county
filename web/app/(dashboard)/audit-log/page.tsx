"use client";
// Audit log (plan PI6): who changed prices, settings, resellers, staff and quotes, and when, newest
// first and by area. The owner's page: staff see why not, and the page asks the API for nothing.
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import type { AuditArea, AuditEntryView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { AUDIT_AREAS, auditActor, auditArea, auditChangeLines, auditSentence } from "@/lib/dashboard/audit";
import { useRows } from "@/lib/dashboard/use-rows";
import { formatShortDate, manilaClock, manilaDate } from "@/lib/format";
import { LoadMore } from "../_components/load-more";
import { OwnerOnly } from "../_components/owner-only";
import { Placeholder, useShell } from "../_components/shell";
import ui from "../../ui.module.css";

export default function AuditLogPage() {
  return (
    <OwnerOnly>
      <AuditLog />
    </OwnerOnly>
  );
}

const when = (iso: string) => `${formatShortDate(manilaDate(new Date(iso)))} ${manilaClock(iso)}`;

function AuditLog() {
  const api = useApi();
  const { toast } = useShell();
  const router = useRouter();
  const pathname = usePathname();
  const params = useSearchParams();
  const area = auditArea(params.get("area"));
  const { rows, more, loading, loadMore } = useRows<AuditEntryView>(api.get, "/audit-log", { area }, {
    enabled: api.ready,
    onError: () => toast("Could not load the audit log, try again", "error"),
  });

  const setArea = (wanted: AuditArea | null) => {
    const next = new URLSearchParams(params.toString());
    if (wanted === null) next.delete("area");
    else next.set("area", wanted);
    const query = next.toString();
    router.replace(query ? `${pathname}?${query}` : pathname, { scroll: false });
  };

  return (
    <>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>Audit log</h1>
      </div>

      <div className={ui.chips} role="group" aria-label="Filter by area">
        {AUDIT_AREAS.map((chip) => (
          <button key={chip.label} type="button" className={ui.chip} aria-pressed={area === chip.area} onClick={() => setArea(chip.area)}>
            {chip.label}
          </button>
        ))}
      </div>

      {rows === null ? (
        <Placeholder />
      ) : rows.length === 0 ? (
        <div className={ui.empty}>
          <p>No changes recorded yet.</p>
        </div>
      ) : (
        <>
          <div className={ui.tableScroll}>
            <table className={ui.table}>
              <thead>
                <tr>
                  <th scope="col">When</th>
                  <th scope="col">Who</th>
                  <th scope="col">What</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((entry) => (
                  <tr key={entry.id}>
                    <td className={ui.small}>{when(entry.at)}</td>
                    <td>{auditActor(entry)}</td>
                    <td>
                      {auditSentence(entry)}
                      {auditChangeLines(entry).map((line, index) => (
                        <div key={index} className={ui.small}>
                          {line}
                        </div>
                      ))}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <LoadMore more={more} loading={loading} onClick={loadMore} />
        </>
      )}
    </>
  );
}
