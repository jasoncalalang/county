"use client";
// The dashboard frame: app bar, navigation with the placed-order count, toasts, and the
// business and role every page works on. A signed-in user without a business is sent to /setup,
// when they sign in and on every poll, so a removed staff member leaves within 30 seconds.
import Image from "next/image";
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { signOut } from "next-auth/react";
import { createContext, useCallback, useContext, useEffect, useRef, useState } from "react";
import type { BranchView, BusinessView, MeView, OrderCountsView } from "@/lib/api-types";
import { ICON_PATH } from "@/lib/brand";
import { useApi } from "@/lib/dashboard/api";
import { branchesAfter, businessAfter, keepBranch, readBranches } from "@/lib/dashboard/branches";
import { loadCounts } from "@/lib/dashboard/counts";
import { navFor, roleOf, type Role } from "@/lib/dashboard/roles";
import { useLoad } from "@/lib/dashboard/use-load";
import ui from "../../ui.module.css";

const POLL_MS = 30_000;
const NO_BRANCHES: BranchView[] = [];

type ToastKind = "info" | "error";

interface ShellValue {
  business: BusinessView;
  /** What the caller is in this business; the API refuses staff whatever the page shows. */
  role: Role;
  /** Every branch, closed ones too; none when they could not be read, or the API is of a release before them. */
  branches: BranchView[];
  setBusiness: (business: BusinessView) => void;
  /** Holds a branch as it was saved, and the business by it. */
  setBranch: (branch: BranchView) => void;
  refreshPlaced: () => void;
  toast: (message: string, kind?: ToastKind) => void;
}

const ShellContext = createContext<ShellValue | null>(null);

export function useShell(): ShellValue {
  const value = useContext(ShellContext);
  if (!value) throw new Error("useShell outside the dashboard");
  return value;
}

export function Shell({ children }: { children: React.ReactNode }) {
  const api = useApi();
  const router = useRouter();
  const pathname = usePathname();
  const [business, setBusiness] = useState<BusinessView | null>(null);
  const [role, setRole] = useState<Role | null>(null);
  // What the API said, beside the role read from it: an older API names none, and has no staff screen.
  const [apiRole, setApiRole] = useState<MeView["role"]>(null);
  const [placed, setPlaced] = useState(0);
  const [toasts, setToasts] = useState<{ id: number; message: string; kind: ToastKind }[]>([]);
  const nextToast = useRef(0);

  // Membership is read from the API, never kept: no business, or no longer one, is the set-up screen.
  const readMe = useCallback(
    (me: MeView) => {
      const mine = roleOf(me);
      const tenant = me.tenant;
      if (!tenant || !mine) {
        router.replace("/setup");
        return;
      }
      setRole(mine);
      setApiRole(me.role ?? null);
      // The business this person belongs to now: a different one replaces the one held.
      setBusiness((current) => (current?.id === tenant.id ? current : tenant));
    },
    [router],
  );

  useEffect(() => {
    if (!api.ready) return;
    let live = true;
    api
      .get<MeView>("/me")
      .then((me) => live && readMe(me))
      .catch(() => undefined);
    return () => {
      live = false;
    };
  }, [api, readMe]);

  // Read before a page is shown, so that no form appears without the branch it has to ask for.
  const fetchBranches = useCallback(() => readBranches(api.get), [api]);
  const { data: branches, failures, reload: reloadBranches, edit: editBranches } = useLoad(fetchBranches, { enabled: api.ready, pollMs: POLL_MS });

  // Each is what the other says of the first branch. The list is read again too: a poll under way may answer with what was.
  const saveBusiness = useCallback(
    (saved: BusinessView) => {
      setBusiness(saved);
      editBranches((held) => held && branchesAfter(held, saved));
      reloadBranches();
    },
    [editBranches, reloadBranches],
  );
  const saveBranch = useCallback(
    (saved: BranchView) => {
      setBusiness((held) => held && businessAfter(held, saved));
      editBranches((held) => held && keepBranch(held, saved));
      reloadBranches();
    },
    [editBranches, reloadBranches],
  );

  const checkMe = useCallback(() => {
    if (!api.ready) return;
    api
      .get<MeView>("/me")
      .then(readMe)
      .catch(() => undefined);
  }, [api, readMe]);

  const refreshPlaced = useCallback(() => {
    if (!api.ready) return;
    loadCounts<OrderCountsView>(api.get, "/orders/counts")
      .then((counts) => setPlaced(counts?.placed.count ?? 0))
      .catch(() => undefined);
  }, [api]);

  useEffect(() => {
    if (!business) return;
    refreshPlaced();
    const timer = setInterval(() => {
      refreshPlaced();
      checkMe();
    }, POLL_MS);
    return () => clearInterval(timer);
  }, [business, refreshPlaced, checkMe]);

  const toast = useCallback((message: string, kind: ToastKind = "info") => {
    const id = (nextToast.current += 1);
    setToasts((all) => [...all, { id, message, kind }]);
    setTimeout(() => setToasts((all) => all.filter((t) => t.id !== id)), 4000);
  }, []);

  return (
    <>
      <header className={ui.appBar}>
        <div className={ui.appBarInner}>
          <span className={ui.identity}>
            <Image src={ICON_PATH} alt="" width={24} height={24} loading="eager" />
            <span className={ui.business}>{business?.name ?? "county"}</span>
          </span>
          <nav className={ui.nav} aria-label="Dashboard">
            {(business && role ? navFor({ tenant: business, role: apiRole }) : []).map((item) => {
              const current = pathname === item.href || pathname.startsWith(`${item.href}/`);
              const showCount = item.href === "/orders" && placed > 0;
              return (
                <Link
                  key={item.href}
                  href={item.href}
                  className={ui.navLink}
                  aria-current={current ? "page" : undefined}
                  aria-label={showCount ? `Orders, ${placed} to confirm` : undefined}
                >
                  {item.label}
                  {showCount && <span className={ui.count}>{placed}</span>}
                </Link>
              );
            })}
          </nav>
          <button type="button" className={ui.textButton} onClick={() => signOut({ redirectTo: "/" })}>
            Sign out
          </button>
        </div>
      </header>
      <main className={ui.main}>
        {business && role && (branches || failures > 0) ? (
          <ShellContext.Provider
            value={{ business, role, branches: branches ?? NO_BRANCHES, setBusiness: saveBusiness, setBranch: saveBranch, refreshPlaced, toast }}
          >
            {children}
          </ShellContext.Provider>
        ) : (
          <Placeholder />
        )}
      </main>
      <div className={ui.toasts} role="status" aria-live="polite">
        {toasts.map((t) => (
          <div key={t.id} className={`${ui.toast} ${t.kind === "error" ? ui.toastError : ""}`}>
            {t.message}
          </div>
        ))}
      </div>
    </>
  );
}

/** Three grey rows for a first load only (UI design, section 8). */
export function Placeholder() {
  return (
    <div aria-hidden="true">
      <div className={ui.placeholderRow} />
      <div className={ui.placeholderRow} />
      <div className={ui.placeholderRow} />
    </div>
  );
}
