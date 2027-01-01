"use client";
// What a reseller started to pay online, on the page of its order (plan PI17). Until it is confirmed any member has PayMongo asked for it.
import { useEffect, useId, useRef, useState } from "react";
import type { OrderView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { checkNow, isAwaited, sessionText } from "@/lib/dashboard/online-payments";
import ui from "../../ui.module.css";

export function OnlinePayment({ order, onChecked }: { order: OrderView; onChecked: (order: OrderView) => void }) {
  const api = useApi();
  const heading = useId();
  // An answer is about the order it came with. Once the page has read or changed the order, it may be true no more.
  const [answer, setAnswer] = useState<{ of: OrderView; message: string | null } | null>(null);
  const said = answer?.of === order ? answer.message : null;
  const [busy, setBusy] = useState(false);
  const started = sessionText(order);

  // The router keeps this page once it is left. An answer is of the moment of its press, so none waits there for the return.
  const left = useRef(false);
  useEffect(() => {
    left.current = false;
    return () => {
      left.current = true;
      setAnswer(null);
    };
  }, []);

  async function check() {
    setBusy(true);
    const asked = await checkNow(api, order);
    setBusy(false);
    if (!left.current) setAnswer({ of: asked.kind === "asked" ? asked.order : order, message: asked.message });
    if (asked.kind === "asked") onChecked(asked.order);
  }

  // What was said of a check stays once nothing is awaited: it is the answer to the press.
  if (!started && !said) return null;
  return (
    <section className={ui.report} aria-labelledby={heading}>
      <h2 id={heading} className={ui.heading}>
        Online payment
      </h2>
      {started && <p>{started}</p>}
      {isAwaited(order) && (
        <button type="button" className={ui.secondary} disabled={busy} onClick={check}>
          Check now
        </button>
      )}
      <p role="status" className={ui.small}>
        {said}
      </p>
    </section>
  );
}
