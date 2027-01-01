"use client";
// Puts the credit of a reseller on one of their orders that owes (plan PI16). It asks nothing first: how much is the
// API's to say, and the money stays for an order of the same reseller.
import { useState } from "react";
import type { OpenReceivableView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { applyCredit } from "@/lib/dashboard/payments";
import { saveKey } from "@/lib/dashboard/stock-forms";
import ui from "../../ui.module.css";
import { useShell } from "./shell";

interface Props {
  order: OpenReceivableView;
  /** Used or not: what is behind it is read again. Until that settles the figures are those of before, and it takes no press. */
  onDone: () => Promise<void>;
}

export function CreditButton({ order, onDone }: Props) {
  const api = useApi();
  const { toast } = useShell();
  const [key] = useState(() => saveKey(() => crypto.randomUUID()));
  const [busy, setBusy] = useState(false);

  async function press() {
    setBusy(true);
    const { kind, message } = await applyCredit(api, key, order);
    if (message) toast(message, kind === "used" ? "info" : "error");
    await onDone();
    setBusy(false);
  }

  return (
    <button type="button" className={ui.secondary} aria-label={`Use credit on order #${order.number}`} disabled={busy} onClick={press}>
      Use credit
    </button>
  );
}
