"use client";
import { useMemo } from "react";
import type { BranchView } from "@/lib/api-types";
import { calendarOf, type Calendar } from "@/lib/dashboard/branches";
import { useShell } from "./shell";

/** The days and the cut-off a screen goes by: the chosen branch's, or every open branch's days with none chosen. */
export function useBranchCalendar(chosen: BranchView | null = null): Calendar {
  const { branches, business } = useShell();
  return useMemo(() => calendarOf(branches, chosen, business), [branches, chosen, business]);
}
