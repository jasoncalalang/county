"use client";
// Notifications (plan PI19): what resellers and payers did in the last 30 days, newest first, for every member.
import type { NotificationView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { listFailure } from "@/lib/dashboard/notifications";
import { useRows } from "@/lib/dashboard/use-rows";
import { Freshness } from "../_components/freshness";
import { LoadMore } from "../_components/load-more";
import { NotificationRows } from "../_components/notification-rows";
import { Placeholder } from "../_components/shell";
import ui from "../../ui.module.css";

const POLL_MS = 30_000;
const EVERY = {};

export default function NotificationsPage() {
  const api = useApi();
  const { rows, error, more, loading, loadMore, loadedAt, failures } = useRows<NotificationView>(api.get, "/notifications", EVERY, { enabled: api.ready, pollMs: POLL_MS });
  const failure = error ? listFailure(error) : null;

  return (
    <>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>Notifications</h1>
      </div>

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
