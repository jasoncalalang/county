"use client";
// The branches on Settings (plan PI15): each with its own cut-off and days once there are two. While
// there is one, those are on the business form, and adding a branch is all there is here.
import { showBranches } from "@/lib/dashboard/branches";
import { dayNames } from "@/lib/dashboard/reseller-days";
import type { BranchView } from "@/lib/api-types";
import { formatClock } from "@/lib/format";
import ui from "../../ui.module.css";
import { BranchDialog, type BranchAsk } from "./branch-dialog";
import { useShell } from "./shell";
import { useAsked } from "./use-asked";

const nothing = () => undefined;

export function BranchesSection() {
  const { branches } = useShell();
  const { asked, ask, close } = useAsked<BranchAsk>(nothing);
  // An API release before branches takes no other.
  if (branches.length === 0) return null;
  const several = showBranches(branches);
  return (
    <section aria-labelledby={several ? "branches-heading" : undefined} style={{ marginTop: 32 }}>
      {several && (
        <>
          <h2 id="branches-heading" className={ui.heading}>
            Branches
          </h2>
          <ul className={ui.sellingUnits} aria-labelledby="branches-heading">
            {branches.map((branch) => (
              <Card key={branch.id} branch={branch} onAsk={ask} />
            ))}
          </ul>
        </>
      )}
      <button type="button" className={ui.secondary} onClick={() => ask({ to: "add" })}>
        Add a branch
      </button>
      <BranchDialog asked={asked} onClose={close} />
    </section>
  );
}

function Card({ branch, onAsk }: { branch: BranchView; onAsk: (asked: BranchAsk) => void }) {
  const { name, cutoff, deliveryDays, active, first } = branch;
  return (
    <li>
      <span className={ui.note}>
        <strong>{name}</strong>
        <br />
        <span className={ui.small}>{active ? `Cut-off ${formatClock(cutoff)}, delivers ${dayNames(deliveryDays)}` : "Closed"}</span>
      </span>
      {active && (
        <span className={ui.actions}>
          <button type="button" className={ui.textButton} aria-label={`Change ${name}`} onClick={() => onAsk({ to: "change", branch })}>
            Change
          </button>
          {!first && (
            <button type="button" className={ui.dangerButton} aria-label={`Close ${name}`} onClick={() => onAsk({ to: "close", branch })}>
              Close
            </button>
          )}
        </span>
      )}
    </li>
  );
}
