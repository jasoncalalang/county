"use client";
// Shows a page to the owner only. Staff see why not, and the page never mounts, so it asks the API
// for nothing. The API refuses staff these operations whatever the page shows (ADR 0022).
import { isOwner } from "@/lib/dashboard/roles";
import ui from "../../ui.module.css";
import { useShell } from "./shell";

export function OwnerOnly({ children }: { children: React.ReactNode }) {
  const { role } = useShell();
  if (isOwner(role)) return <>{children}</>;
  return (
    <div className={ui.empty}>
      <h1 className={ui.heading}>Only the owner can open this page</h1>
    </div>
  );
}
