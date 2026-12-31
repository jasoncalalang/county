"use client";
// Payments as a screen lists them (plan PI16): how much, how and when, what of each is for which order and who
// recorded it. One that was voided stays, struck through, with the reason.
import Link from "next/link";
import { useId } from "react";
import type { OrderView, PaymentView } from "@/lib/api-types";
import { canVoid, paymentSaid } from "@/lib/dashboard/payments";
import ui from "../../ui.module.css";
import { useShell } from "./shell";

interface Props {
  payments: PaymentView[];
  /** Asks to void one. Left out where none is voided. */
  onVoid?: (payment: PaymentView) => void;
}

export function PaymentRows({ payments, onVoid }: Props) {
  const { role } = useShell();
  return (
    <ul className={ui.sellingUnits} aria-label="Payments">
      {payments.map((payment) => (
        <li key={payment.id}>
          <Payment payment={payment} />
          {onVoid && canVoid(role, payment) && (
            <button type="button" className={ui.dangerButton} onClick={() => onVoid(payment)}>
              Void
            </button>
          )}
        </li>
      ))}
    </ul>
  );
}

/** The payments that are for an order, on its page. Nothing for an order without one, or of an API of before payments. */
export function OrderPayments({ order: { payments = [], morePayments, resellerId, resellerName } }: { order: OrderView }) {
  const heading = useId();
  if (payments.length === 0) return null;
  return (
    <section className={ui.report} aria-labelledby={heading}>
      <h2 id={heading} className={ui.heading}>
        Payments
      </h2>
      <PaymentRows payments={payments} />
      {morePayments && (
        <p className={ui.small}>
          Older payments are on <Link href={`/resellers/${resellerId}/payments`}>the payments page of {resellerName}</Link>.
        </p>
      )}
    </section>
  );
}

function Payment({ payment }: { payment: PaymentView }) {
  const { amount, method, day, split, who, voided } = paymentSaid(payment);
  const said = (
    <>
      <strong className={ui.num}>{amount}</strong> · {method} · {day}
      {split.map((line, i) => (
        <div key={i} className={ui.small}>
          {line}
        </div>
      ))}
      {payment.reference && <div className={ui.small}>Reference: {payment.reference}</div>}
      {payment.note && <div className={ui.small}>Note: {payment.note}</div>}
    </>
  );
  return (
    <div>
      {voided ? <del>{said}</del> : said}
      <div className={ui.small}>{who}</div>
      {voided && (
        <div className={ui.small}>
          {voided}: {payment.voided?.reason}
        </div>
      )}
    </div>
  );
}
