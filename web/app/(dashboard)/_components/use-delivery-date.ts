"use client";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import type { OrderCountsView, SettingsPreviewView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import type { Calendar } from "@/lib/dashboard/branches";
import { loadCounts } from "@/lib/dashboard/counts";
import { defaultDeliveryDate, previewQuery } from "@/lib/dashboard/orders";

/** The page's delivery date: `?date=` when given, else the default of functional spec 3.4, by the calendar the page goes by. */
export function useDeliveryDate({ cutoff, deliveryDays }: Calendar, branchId?: number): [string | null, (date: string) => void] {
  const params = useSearchParams();
  const router = useRouter();
  const pathname = usePathname();
  const api = useApi();
  const fromUrl = params.get("date");
  const [fallback, setFallback] = useState<string | null>(null);

  useEffect(() => {
    if (fromUrl || fallback || !api.ready) return;
    // Without one cut-off there is no one next date to ask for: the next day that some branch delivers stands in.
    const next =
      cutoff === null
        ? undefined
        : api
            .get<SettingsPreviewView>(`/settings/preview?${previewQuery(cutoff, deliveryDays, branchId)}`)
            .then((p) => p.deliveryDate)
            .catch(() => undefined);
    // An older API has no counts: null, and the settings preview's date stands in.
    Promise.all([loadCounts<OrderCountsView>(api.get, "/orders/counts", { branchId }), next])
      .then(([counts, nextDate]) =>
        setFallback(defaultDeliveryDate(counts?.earliestOpenDeliveryDate ?? null, deliveryDays, nextDate)),
      )
      .catch(async () => setFallback(defaultDeliveryDate(null, deliveryDays, await next)));
  }, [api, cutoff, deliveryDays, branchId, fallback, fromUrl]);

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
