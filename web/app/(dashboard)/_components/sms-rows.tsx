"use client";
// The texts to resellers as a screen lists them (plan PI19): the order, the reseller, what the text was about, when, and
// what became of it. The word of a state is text, so no colour carries it.
import Link from "next/link";
import type { SmsMessageView } from "@/lib/api-types";
import { smsKindText, smsOutcome } from "@/lib/dashboard/sms-messages";
import { formatShortMoment } from "@/lib/format";
import ui from "../../ui.module.css";

export function SmsRows({ messages }: { messages: SmsMessageView[] }) {
  return (
    <>
      <div className={ui.tableWrap}>
        <table className={ui.table}>
          <thead>
            <tr>
              <th scope="col">Order</th>
              <th scope="col">Reseller</th>
              <th scope="col">Text</th>
              <th scope="col">When</th>
              <th scope="col">What became of it</th>
            </tr>
          </thead>
          <tbody>
            {messages.map((m) => {
              const { word, sentence } = smsOutcome(m);
              return (
                <tr key={m.id}>
                  <td>
                    <OrderLink message={m} />
                  </td>
                  <td className={ui.note}>{m.resellerName}</td>
                  <td>{smsKindText(m.kind)}</td>
                  <td className={ui.small}>{formatShortMoment(m.at)}</td>
                  <td>
                    <strong>{word}</strong>
                    {sentence && <div className={ui.small}>{sentence}</div>}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>

      <ul className={ui.cards}>
        {messages.map((m) => {
          const { word, sentence } = smsOutcome(m);
          return (
            <li key={m.id}>
              <div className={ui.cardLine}>
                <span className={ui.note}>
                  <OrderLink message={m} /> · {m.resellerName}
                </span>
                <strong>{word}</strong>
              </div>
              <div className={ui.small}>
                {smsKindText(m.kind)} · {formatShortMoment(m.at)}
              </div>
              {sentence && <div className={ui.small}>{sentence}</div>}
            </li>
          );
        })}
      </ul>
    </>
  );
}

function OrderLink({ message: { orderId, orderNumber } }: { message: SmsMessageView }) {
  return (
    <Link href={`/orders/${orderId}`} className={ui.inSentence}>
      #{orderNumber}
    </Link>
  );
}
