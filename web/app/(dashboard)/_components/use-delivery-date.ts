"use client";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import type { OrderCountsView, SettingsPreviewView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { loadCounts } from "@/lib/dashboard/counts";
import { defaultDeliveryDate } from "@/lib/dashboard/order-counts";
import { previewQuery } from "@/lib/dashboard/orders";
import { useShell } from "./shell";

/** The page's delivery date: `?date=` when given, else the default of functional spec 3.4. */
export function useDeliveryDate(): [string | null, (date: string) => void] {
  const params = useSearchParams();
  const router = useRouter();
  const pathname = usePathname();
  const api = useApi();
  const { business } = useShell();
  const fromUrl = params.get("date");
  const [fallback, setFallback] = useState<string | null>(null);

  useEffect(() => {
    if (fromUrl || fallback || !api.ready) return;
    const next = api
      .get<SettingsPreviewView>(`/settings/preview?${previewQuery(business.cutoff, business.deliveryDays)}`)
      .then((p) => p.deliveryDate)
      .catch(() => undefined);
    // An older API has no counts: null, and the settings preview's date stands in.
    Promise.all([loadCounts<OrderCountsView>(api.get, "/orders/counts"), next])
      .then(([counts, nextDate]) =>
        setFallback(defaultDeliveryDate(counts?.earliestOpenDeliveryDate ?? null, business.deliveryDays, nextDate)),
      )
      .catch(async () => setFallback(defaultDeliveryDate(null, business.deliveryDays, await next)));
  }, [api, business.cutoff, business.deliveryDays, fallback, fromUrl]);

  const setDate = useCallback(
    (date: string) => {
      const next = new URLSearchParams(params.toString());
      next.set("date", date);
      router.replace(`${pathname}?${next.toString()}`, { scroll: false });
    },
    [params, pathname, router],
  );

  return [fromUrl && /^\d{4}-\d{2}-\d{2}$/.test(fromUrl) ? fromUrl : fallback, setDate];
}
