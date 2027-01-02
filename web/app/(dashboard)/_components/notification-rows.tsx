"use client";
// Notifications as a screen lists them (plan PI19): a sentence that leads to its order or quote, when, and at which
// branch once there are two. "New" is text before the sentence, so no colour carries it alone.
import Link from "next/link";
import type { NotificationView } from "@/lib/api-types";
import { branchLabel, showBranches } from "@/lib/dashboard/branches";
import { notificationLine } from "@/lib/dashboard/notifications";
import { formatShortMoment } from "@/lib/format";
import ui from "../../ui.module.css";
import { useShell } from "./shell";

export function NotificationRows({ notifications }: { notifications: NotificationView[] }) {
  const { branches } = useShell();
  return (
    <>
      <div className={ui.tableWrap}>
        <table className={ui.table}>
          <thead>
            <tr>
              <th scope="col">What happened</th>
              <th scope="col">When</th>
              {showBranches(branches) && <th scope="col">Branch</th>}
            </tr>
          </thead>
          <tbody>
            {notifications.map((n) => (
              <tr key={n.id}>
                <td className={ui.note}>
                  <Sentence notification={n} />
                </td>
                <td className={ui.small}>{formatShortMoment(n.at)}</td>
                {showBranches(branches) && <td className={ui.note}>{branchLabel(branches, n)}</td>}
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      <ul className={ui.cards}>
        {notifications.map((n) => (
          <li key={n.id}>
            <div>
              <Sentence notification={n} />
            </div>
            <div className={ui.small}>{[formatShortMoment(n.at), branchLabel(branches, n)].filter(Boolean).join(" · ")}</div>
          </li>
        ))}
      </ul>
    </>
  );
}

function Sentence({ notification }: { notification: NotificationView }) {
  const { before, link, after } = notificationLine(notification);
  return (
    <>
      {notification.unread && (
        <>
          <span className={`${ui.badge} ${ui.placed}`}>
            New<span className="visually-hidden">,</span>
          </span>{" "}
        </>
      )}
      {before}
      {link && (
        <Link href={link.href} className={ui.inSentence}>
          {link.text}
        </Link>
      )}
      {after}
    </>
  );
}
