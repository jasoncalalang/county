"use client";
// The counts of the navigation, read again at every poll. A read that fails keeps the number there was.
import { useCallback } from "react";
import type { OrderCountsView } from "@/lib/api-types";
import type { Api } from "@/lib/dashboard/api";
import { loadCounts } from "@/lib/dashboard/counts";
import type { NavCounts } from "@/lib/dashboard/nav-counts";
import { readUnread } from "@/lib/dashboard/notifications";
import { useLoad } from "@/lib/dashboard/use-load";

interface NavCounting {
  counts: NavCounts;
  refreshPlaced: () => void;
  refreshUnread: () => void;
}

export function useNavCounts(api: Api, when: { enabled: boolean; pollMs: number }): NavCounting {
  const fetchPlaced = useCallback(async () => (await loadCounts<OrderCountsView>(api.get, "/orders/counts"))?.placed.count ?? 0, [api]);
  const { data: placed, reload: refreshPlaced } = useLoad(fetchPlaced, when);
  const fetchUnread = useCallback(() => readUnread(api.get), [api]);
  const { data: unread, reload: refreshUnread } = useLoad(fetchUnread, when);
  return { counts: { placed: placed ?? 0, unread }, refreshPlaced, refreshUnread };
}
