"use client";
import { useEffect, useState } from "react";
import type { SettingsPreviewView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import type { Calendar } from "@/lib/dashboard/branches";
import { cutoffToday } from "@/lib/dashboard/delivery-calendar";
import { previewQuery } from "@/lib/dashboard/orders";

/**
 * Today's cut-off of the calendar a page goes by: the settings preview knows a weekday's own; the
 * calendar's until it answers, or when it cannot. None when the calendar has none.
 */
export function useCutoffToday({ cutoff, deliveryDays }: Calendar, branchId?: number): string | null {
  const api = useApi();
  const [preview, setPreview] = useState<SettingsPreviewView | null>(null);

  useEffect(() => {
    if (!api.ready || cutoff === null) return;
    let live = true;
    api
      .get<SettingsPreviewView>(`/settings/preview?${previewQuery(cutoff, deliveryDays, branchId)}`)
      .then((answer) => live && setPreview(answer))
      .catch(() => live && setPreview(null));
    return () => {
      live = false;
    };
  }, [api, cutoff, deliveryDays, branchId]);

  return cutoffToday({ cutoff }, preview);
}
