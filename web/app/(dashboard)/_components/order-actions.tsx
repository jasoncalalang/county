"use client";
// Confirm, deliver, cancel and record a payment, shared by the orders list and the order detail.
// The main action sits at the right edge with Cancel before it (UI design 6.3). Only cancel
// and deliver ask; a 409 shows the order's real status (functional spec 3.4). A delivery asks
// nothing of money: what is paid is recorded as a payment, then or later (plan PI16).
import { useState } from "react";
import type { OrderSummaryView, OrderView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { hasStatus } from "@/lib/dashboard/errors";
import { deliverOrder, rowActions, type OrderAction } from "@/lib/dashboard/orders";
import { forOrder } from "@/lib/dashboard/payment-form";
import { paymentState } from "@/lib/dashboard/payments";
import { Dialog, DialogActions } from "./dialog";
import { PaymentDialog } from "./payment-dialog";
import { useShell } from "./shell";
import ui from "../../ui.module.css";

type Order = Parameters<typeof forOrder>[0] & Pick<OrderSummaryView, "paid" | "paymentStatus">;
type Ask = { kind: "deliver" | "cancel" | "pay"; order: Order } | null;

const LABEL: Record<OrderAction, string> = { cancel: "Cancel", confirm: "Confirm", deliver: "Deliver", pay: "Record payment" };

/** `offers` says what an order offers where it is shown. */
export function useOrderActions(onUpdated: (order: OrderView) => void, offers: (order: Order) => OrderAction[] = rowActions) {
  const api = useApi();
  const { toast, refreshPlaced } = useShell();
  const [busy, setBusy] = useState<number | null>(null);
  const [ask, setAsk] = useState<Ask>(null);

  /** The order as it is now, shown and answered, or null after saying `otherwise`. */
  async function readAgain({ id }: Order, otherwise: string): Promise<OrderView | null> {
    try {
      const now = await api.get<OrderView>(`/orders/${id}`);
      onUpdated(now);
      return now;
    } catch (error) {
      if (!hasStatus(error, 401)) toast(otherwise, "error");
      return null;
    }
  }

  /** Saves a change of its status and answers it, or null after saying why it is not saved. */
  async function run(order: Order, done: string, save: () => Promise<OrderView>): Promise<OrderView | null> {
    setAsk(null);
    setBusy(order.id);
    try {
      const saved = await save();
      onUpdated(saved);
      toast(`Order #${order.number} ${done}`);
      return saved;
    } catch (error) {
      if (hasStatus(error, 409)) {
        const now = await readAgain(order, "Could not save, try again");
        if (now) toast(`This order is now ${now.status}`);
      } else if (!hasStatus(error, 401)) toast("Could not save, try again", "error");
      return null;
    } finally {
      setBusy(null);
      refreshPlaced();
    }
  }

  const post = (order: Order, action: "confirm" | "cancel", done: string) => run(order, done, () => api.post<OrderView>(`/orders/${order.id}/${action}`));
  const deliver = (order: Order) => run(order, "delivered", () => deliverOrder(api, order.id));

  /** Its form opens over no dialog that was opened while it was saved: the order offers "Record payment" too. */
  async function deliverAndPay(order: Order) {
    const delivered = await deliver(order);
    if (delivered && paymentState(delivered) !== "paid") setAsk((now) => now ?? { kind: "pay", order: delivered });
  }

  /** A save can answer after its form was closed, and another dialog may be open by then: that one stays. */
  function endPayment(ended: NonNullable<Ask>) {
    setAsk((now) => (now === ended ? null : now));
    void readAgain(ended.order, "Could not load the order, reload the page");
  }

  function buttons(order: Order) {
    if (busy === order.id) {
      return (
        <span className={ui.small} role="status">
          Saving…
        </span>
      );
    }
    const offered = offers(order);
    if (offered.length === 0) return null;
    return (
      <div className={ui.actions}>
        {offered.map((action) => (
          <button
            key={action}
            type="button"
            className={action === "cancel" ? ui.dangerButton : ui.secondary}
            onClick={() => (action === "confirm" ? post(order, "confirm", "confirmed") : setAsk({ kind: action, order }))}
          >
            {LABEL[action]}
          </button>
        ))}
      </div>
    );
  }

  const dialogs = (
    <>
      <Dialog open={ask?.kind === "deliver"} title={`Deliver order #${ask?.order.number}?`} onClose={() => setAsk(null)}>
        <p>If the reseller will pay later, you can record the payment then.</p>
        <DialogActions>
          {ask && paymentState(ask.order) !== "paid" && (
            <button type="button" className={ui.secondary} onClick={() => deliverAndPay(ask.order)}>
              Deliver and record payment
            </button>
          )}
          <button type="button" className={ui.primary} onClick={() => ask && deliver(ask.order)}>
            Deliver
          </button>
        </DialogActions>
      </Dialog>
      <Dialog open={ask?.kind === "cancel"} title={`Cancel order #${ask?.order.number}?`} onClose={() => setAsk(null)}>
        <p>The reseller will see it as cancelled.</p>
        <DialogActions>
          <button type="button" className={ui.secondary} onClick={() => setAsk(null)}>
            Keep
          </button>
          <button type="button" className={`${ui.primary} ${ui.dangerPrimary}`} onClick={() => ask && post(ask.order, "cancel", "cancelled")}>
            Cancel order
          </button>
        </DialogActions>
      </Dialog>
      <PaymentDialog
        title={`Record payment for order #${ask?.order.number}`}
        target={ask?.kind === "pay" ? forOrder(ask.order) : null}
        onClose={() => ask && endPayment(ask)}
      />
    </>
  );

  return { buttons, dialogs };
}
