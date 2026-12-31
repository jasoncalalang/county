"use client";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import type { BranchView } from "@/lib/api-types";
import { branchFilters, chosenBranch } from "@/lib/dashboard/branches";
import { BranchField } from "./branch-field";
import { useShell } from "./shell";

/** The branch a screen is of, `?branch=` in its address, or null for every one; and the select that says so, once there are two. */
export function useBranchFilter(): { chosen: BranchView | null; select: React.ReactNode } {
  const { branches } = useShell();
  const params = useSearchParams();
  const router = useRouter();
  const pathname = usePathname();
  const chosen = chosenBranch(branches, params.get("branch"));

  function choose(id: string) {
    const next = new URLSearchParams(params.toString());
    if (id) next.set("branch", id);
    else next.delete("branch");
    router.replace(`${pathname}?${next.toString()}`, { scroll: false });
  }

  const select = <BranchField choices={branchFilters(branches)} none="Every branch" value={chosen?.id ?? ""} onChange={(event) => choose(event.target.value)} />;
  return { chosen, select };
}
