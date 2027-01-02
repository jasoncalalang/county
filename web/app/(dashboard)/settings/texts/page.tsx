"use client";
// The texts to resellers (plan PI19), newest first: what became of each, for the owner, whose account they are charged to.
import Link from "next/link";
import type { SmsMessageView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { smsFailure } from "@/lib/dashboard/sms";
import { useRows } from "@/lib/dashboard/use-rows";
import { Freshness } from "../../_components/freshness";
import { LoadMore } from "../../_components/load-more";
import { OwnerOnly } from "../../_components/owner-only";
import { Placeholder } from "../../_components/shell";
import { SmsRows } from "../../_components/sms-rows";
import ui from "../../../ui.module.css";

/** A text that waits changes by itself. */
const POLL_MS = 30_000;
const EVERY = {};

export default function TextsPage() {
  return (
    <OwnerOnly>
      <Link href="/settings" className={ui.back}>
        ← Settings
      </Link>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>Text messages</h1>
      </div>
      <p className={ui.small}>Each row is one text to a reseller. “Sent” means that Semaphore took it. county cannot see whether it arrived, and never shows the number or the words.</p>
      <Texts />
    </OwnerOnly>
  );
}

function Texts() {
  const api = useApi();
  const { rows, error, more, loading, loadMore, loadedAt, failures } = useRows<SmsMessageView>(api.get, "/sms-messages", EVERY, { enabled: api.ready, pollMs: POLL_MS });
  const failure = error ? smsFailure(error) : null;
  if (rows === null) return failure ? <p role="status">{failure}</p> : <Placeholder />;
  return (
    <>
      {rows.length === 0 ? (
        <div className={ui.empty}>
          <h2 className={ui.heading}>No texts yet</h2>
          <p>A reseller with texts on gets one when you confirm or cancel their order.</p>
          <Link href="/resellers" className={ui.primary}>
            Go to resellers
          </Link>
        </div>
      ) : (
        <>
          <SmsRows messages={rows} />
          <LoadMore more={more} loading={loading} onClick={loadMore} />
        </>
      )}
      <Freshness updatedAt={loadedAt} failures={failures} />
    </>
  );
}
