"use client";
// Notifications (plan PI19): what resellers and payers did in the last 30 days, newest first, for every member.
import { useRef, useState } from "react";
import type { NotificationView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { listFailure, markedRead, markRead, markUpTo } from "@/lib/dashboard/notifications";
import { useRows } from "@/lib/dashboard/use-rows";
import { EmailSwitch } from "../_components/email-switch";
import { Freshness } from "../_components/freshness";
import { LoadMore } from "../_components/load-more";
import { NotificationRows } from "../_components/notification-rows";
import { Placeholder, useShell } from "../_components/shell";
import ui from "../../ui.module.css";

const POLL_MS = 30_000;
const EVERY = {};

export default function NotificationsPage() {
  const api = useApi();
  const { refreshUnread, toast } = useShell();
  const title = useRef<HTMLHeadingElement>(null);
  const [marking, setMarking] = useState(false);
  const { rows, error, more, loading, reload, edit, loadMore, loadedAt, failures } = useRows<NotificationView>(api.get, "/notifications", EVERY, { enabled: api.ready, pollMs: POLL_MS });
  const failure = error ? listFailure(error) : null;
  const upTo = markUpTo(rows ?? []);

  async function mark(newest: number) {
    setMarking(true);
    const answer = await markRead(api, newest);
    setMarking(false);
    if (answer.kind === "refused") {
      if (answer.message) toast(answer.message, "error");
      return;
    }
    edit((held) => markedRead(held, newest));
    // Both are read again: a poll under way may answer with what was, and a later one is still unread.
    reload();
    refreshUnread();
    toast("All marked as read");
    title.current?.focus();
  }

  return (
    <>
      <div className={ui.pageHeader}>
        <h1 ref={title} tabIndex={-1} className={ui.title}>
          Notifications
        </h1>
        {upTo !== null && (
          <button type="button" className={`${ui.secondary} ${ui.wideOnPhone}`} disabled={marking} onClick={() => mark(upTo)}>
            Mark all as read
          </button>
        )}
      </div>

      <EmailSwitch />

      {rows === null ? (
        failure ? (
          <p role="status">{failure}</p>
        ) : (
          <Placeholder />
        )
      ) : (
        <>
          {rows.length === 0 ? (
            <div className={ui.empty}>
              <h2 className={ui.heading}>No notifications yet</h2>
              <p>When a reseller places or cancels an order, answers a quote or reports a delivery, or a payment comes in online, it shows here.</p>
            </div>
          ) : (
            <>
              <NotificationRows notifications={rows} />
              <LoadMore more={more} loading={loading} onClick={loadMore} />
              <p className={ui.small}>Notifications stay here for 30 days.</p>
            </>
          )}
          <Freshness updatedAt={loadedAt} failures={failures} />
        </>
      )}
    </>
  );
}
