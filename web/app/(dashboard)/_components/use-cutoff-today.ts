"use client";
import { useEffect, useState } from "react";
import type { SettingsPreviewView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { cutoffToday } from "@/lib/dashboard/delivery-calendar";
import { previewQuery } from "@/lib/dashboard/orders";
import { useShell } from "./shell";

/** Today's cut-off: the settings preview knows a weekday's own; the business's until it answers, or when it cannot. */
export function useCutoffToday(): string {
  const api = useApi();
  const { business } = useShell();
  const [preview, setPreview] = useState<SettingsPreviewView | null>(null);

  useEffect(() => {
    if (!api.ready) return;
    let live = true;
    api
      .get<SettingsPreviewView>(`/settings/preview?${previewQuery(business.cutoff, business.deliveryDays)}`)
      .then((answer) => live && setPreview(answer))
      .catch(() => live && setPreview(null));
    return () => {
      live = false;
    };
  }, [api, business.cutoff, business.deliveryDays]);

  return cutoffToday(business, preview);
}
