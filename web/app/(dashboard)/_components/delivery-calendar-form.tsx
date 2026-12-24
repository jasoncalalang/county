"use client";
import Link from "next/link";
import { useEffect, useState } from "react";
import type { DeliveryCalendarView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { WEEKDAYS } from "@/lib/dashboard/business-form";
import {
  blackoutWarning,
  cutoffMessages,
  loadCalendar,
  readBlackoutForm,
  readCutoffsForm,
  type BlackoutErrors,
} from "@/lib/dashboard/delivery-calendar";
import { fieldErrors, hasStatus, TRY_AGAIN } from "@/lib/dashboard/errors";
import { formatClock, formatShortDate } from "@/lib/format";
import { useShell } from "./shell";
import ui from "../../ui.module.css";

const CUTOFFS = "/settings/delivery-calendar/cutoffs";
const blackoutPath = (date: string) => `/settings/delivery-calendar/blackouts/${encodeURIComponent(date)}`;

/**
 * The delivery calendar on Settings (plan PI7): a cut-off per weekday and days without delivery.
 * Not shown when the API has no calendar (an older release answers 404). `onChanged` runs after
 * each save, so the page can ask again for the date an order placed now gets.
 */
export function DeliveryCalendarForm({ onChanged }: { onChanged: () => void }) {
  const api = useApi();
  const { toast } = useShell();
  const [calendar, setCalendar] = useState<DeliveryCalendarView | null>(null);

  useEffect(() => {
    if (!api.ready) return;
    let live = true;
    loadCalendar(api.get)
      .then((loaded) => live && setCalendar(loaded))
      .catch((error) => live && !hasStatus(error, 401) && toast("Could not load the delivery calendar", "error"));
    return () => {
      live = false;
    };
  }, [api, toast]);

  if (!calendar) return null;
  const saved = (next: DeliveryCalendarView) => {
    setCalendar(next);
    onChanged();
  };
  return (
    <section aria-labelledby="delivery-calendar-heading" style={{ marginTop: 32 }}>
      <h2 id="delivery-calendar-heading" className={ui.heading}>
        Delivery calendar
      </h2>
      <CutoffsForm calendar={calendar} onSaved={saved} />
      <BlackoutsForm calendar={calendar} onSaved={saved} />
    </section>
  );
}

type Saved = (calendar: DeliveryCalendarView) => void;

function CutoffsForm({ calendar, onSaved }: { calendar: DeliveryCalendarView; onSaved: Saved }) {
  const api = useApi();
  const { business, toast } = useShell();
  const [messages, setMessages] = useState<Partial<Record<number, string>>>({});
  const [form, setForm] = useState<string | null>(null);
  const [saved, setSaved] = useState(false);
  const [busy, setBusy] = useState(false);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const { input, errors } = readCutoffsForm(new FormData(event.currentTarget));
    setMessages(cutoffMessages(input, errors));
    setForm(null);
    setSaved(false);
    if (Object.keys(errors).length) return;
    setBusy(true);
    try {
      onSaved(await api.put<DeliveryCalendarView>(CUTOFFS, input));
      setSaved(true);
      setTimeout(() => setSaved(false), 4000);
    } catch (error) {
      const fields = fieldErrors(error);
      if (fields) {
        setMessages(cutoffMessages(input, fields));
        setForm(fields.cutoffs ?? null);
      } else if (!hasStatus(error, 401)) toast(TRY_AGAIN, "error");
    } finally {
      setBusy(false);
    }
  }

  const own = (day: number) => calendar.cutoffs.find((c) => c.day === day)?.cutoff.slice(0, 5) ?? "";
  return (
    <form onSubmit={submit} noValidate>
      <fieldset className={ui.days} style={{ display: "grid", gridTemplateColumns: "repeat(auto-fill, minmax(140px, 1fr))", gap: 12 }}>
        <legend className={ui.label}>Cut-off by day</legend>
        {WEEKDAYS.map(({ day, label }) => (
          <div key={day} className={ui.field} style={{ marginBottom: 0 }}>
            <label htmlFor={`cutoff-${day}`} className={ui.label}>
              {label}
            </label>
            <input
              id={`cutoff-${day}`}
              name={`cutoff-${day}`}
              type="time"
              defaultValue={own(day)}
              aria-invalid={Boolean(messages[day])}
              aria-describedby={messages[day] ? `cutoff-${day}-error` : undefined}
            />
            {messages[day] && (
              <span id={`cutoff-${day}-error`} className={ui.fieldError}>
                {messages[day]}
              </span>
            )}
          </div>
        ))}
      </fieldset>
      <p className={form ? ui.fieldError : ui.small}>
        {form ?? `A day left empty uses your cut-off of ${formatClock(business.cutoff)}.`}
      </p>
      <div className={ui.controls} style={{ marginTop: 16 }}>
        <button type="submit" className={ui.primary} disabled={busy}>
          Save cut-offs
        </button>
        {saved && (
          <span className={ui.small} role="status">
            Saved
          </span>
        )}
      </div>
    </form>
  );
}

function BlackoutsForm({ calendar, onSaved }: { calendar: DeliveryCalendarView; onSaved: Saved }) {
  const api = useApi();
  const { toast } = useShell();
  const [errors, setErrors] = useState<BlackoutErrors>({});
  const [busy, setBusy] = useState(false);

  async function add(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const target = event.currentTarget;
    const { date, input, errors: found } = readBlackoutForm(new FormData(target), new Date());
    setErrors(found);
    if (Object.keys(found).length) return;
    setBusy(true);
    try {
      onSaved(await api.put<DeliveryCalendarView>(blackoutPath(date), input));
      target.reset();
    } catch (error) {
      const fields = fieldErrors(error);
      if (fields) setErrors(fields);
      else if (!hasStatus(error, 401)) toast(TRY_AGAIN, "error");
    } finally {
      setBusy(false);
    }
  }

  async function remove(date: string) {
    try {
      await api.delete(blackoutPath(date));
      onSaved({ ...calendar, blackouts: calendar.blackouts.filter((b) => b.date !== date) });
    } catch (error) {
      if (hasStatus(error, 404)) onSaved({ ...calendar, blackouts: calendar.blackouts.filter((b) => b.date !== date) });
      else if (!hasStatus(error, 401)) toast(TRY_AGAIN, "error");
    }
  }

  return (
    <div style={{ marginTop: 24 }}>
      <h3 id="days-without-delivery-heading" className={ui.label}>
        Days without delivery
      </h3>
      <p className={ui.small}>No order is delivered on these days: the next one is dated after them. Orders already due on a day keep their date.</p>
      <ul aria-labelledby="days-without-delivery-heading" style={{ listStyle: "none", padding: 0, margin: "0 0 16px" }}>
        {calendar.blackouts.map((blackout) => {
          const warning = blackoutWarning(blackout);
          return (
            <li key={blackout.date} className={ui.controls} style={{ justifyContent: "space-between" }}>
              <div style={{ minWidth: 0, overflowWrap: "anywhere" }}>
                <strong>{formatShortDate(blackout.date)}</strong>
                {blackout.label && <div>{blackout.label}</div>}
                {warning && (
                  <div className={ui.warnText}>
                    {warning} <Link href={`/orders?date=${blackout.date}`}>See the orders</Link>
                  </div>
                )}
              </div>
              <button type="button" className={ui.secondary} onClick={() => remove(blackout.date)}>
                Remove
              </button>
            </li>
          );
        })}
      </ul>
      <form onSubmit={add} noValidate>
        <div className={ui.field}>
          <label htmlFor="blackout-date" className={ui.label}>
            Date
          </label>
          <input
            id="blackout-date"
            name="date"
            type="date"
            aria-invalid={Boolean(errors.date)}
            aria-describedby={errors.date ? "blackout-date-error" : undefined}
          />
          {errors.date && (
            <span id="blackout-date-error" className={ui.fieldError}>
              {errors.date}
            </span>
          )}
        </div>
        <div className={ui.field}>
          <label htmlFor="blackout-label" className={ui.label}>
            Note (optional)
          </label>
          <input
            id="blackout-label"
            name="label"
            type="text"
            aria-invalid={Boolean(errors.label)}
            aria-describedby={errors.label ? "blackout-label-error" : undefined}
          />
          {errors.label && (
            <span id="blackout-label-error" className={ui.fieldError}>
              {errors.label}
            </span>
          )}
        </div>
        <button type="submit" className={ui.primary} disabled={busy}>
          Add day
        </button>
      </form>
    </div>
  );
}
