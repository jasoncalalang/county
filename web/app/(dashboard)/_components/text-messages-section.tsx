"use client";
// The business's Semaphore account on Settings (plan PI19), which texts to its resellers go from. Its API key is typed
// here, sent, and never shown again: it is read from its field at the press, emptied with the answer and kept in no state.
import Link from "next/link";
import { useCallback, useEffect, useRef, useState } from "react";
import { flushSync } from "react-dom";
import type { SmsView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { connectSms, disconnectSms, readSms, readSmsForm, SMS_NOTES, smsFailure, smsText, type SmsErrors } from "@/lib/dashboard/sms";
import { useLoad } from "@/lib/dashboard/use-load";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";

type Changed = (connection: SmsView) => void;

export function TextMessagesSection() {
  const api = useApi();
  const heading = useRef<HTMLHeadingElement>(null);
  const load = useCallback(() => readSms(api.get), [api]);
  const { data: connection, error, replace, reload } = useLoad(load, { enabled: api.ready });

  /** Shows the account as it was saved. A read under way may answer with what was, and the newest read is the one that counts. */
  function saved(now: SmsView) {
    replace(now);
    reload();
  }

  /** The question and the button that asked it are gone with the account: a keyboard that was there goes to the heading. */
  function ended(now: SmsView) {
    flushSync(() => saved(now));
    if (document.activeElement?.contains(heading.current)) heading.current?.focus();
  }

  return (
    <section aria-labelledby="text-messages-heading" style={{ marginTop: 32 }}>
      <h2 ref={heading} tabIndex={-1} id="text-messages-heading" className={ui.heading}>
        Text messages
      </h2>
      {connection ? (
        <>
          <p role="status">{smsText(connection)}</p>
          {connection.available && <Notes />}
          {connection.available && <AccountForm connection={connection} onSaved={saved} />}
          {connection.connected && <Disconnect onDone={ended} />}
        </>
      ) : (
        <p role="status">{(error ? smsFailure(error) : null) ?? "Loading…"}</p>
      )}
      <p>
        <Link href="/settings/texts" className={ui.back}>
          See the list of texts
        </Link>
      </p>
    </section>
  );
}

function Notes() {
  return (
    <>
      {SMS_NOTES.map((note) => (
        <p key={note} className={ui.small}>
          {note}
        </p>
      ))}
      <p className={ui.small}>
        Turn texts on for each reseller on the <Link href="/resellers">Resellers</Link> page.
      </p>
    </>
  );
}

function AccountForm({ connection, onSaved }: { connection: SmsView; onSaved: Changed }) {
  const api = useApi();
  const form = useRef<HTMLFormElement>(null);
  const key = useRef<HTMLInputElement>(null);
  const button = useRef<HTMLButtonElement>(null);
  const [errors, setErrors] = useState<SmsErrors>({});
  const [busy, setBusy] = useState(false);

  // The router keeps a page it left, hidden and with what was typed: a key does not stay there, nor what was said of it by then.
  // A refusal that comes after is there when the page is opened again.
  useEffect(() => {
    const typed = form.current;
    return () => {
      typed?.reset();
      setErrors({});
    };
  }, []);

  /** Shows what came of it, then moves the keyboard to the first field that is wrong, or back to the button. Not when the owner is elsewhere by now. */
  function show(change: () => void) {
    flushSync(change);
    const at = document.activeElement;
    const wrong = form.current?.querySelector<HTMLElement>("[aria-invalid=true]");
    if (wrong && form.current?.contains(at)) wrong.focus();
    else if (at?.contains(form.current)) (wrong ?? button.current)?.focus();
  }

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const { input, errors: found } = readSmsForm(new FormData(event.currentTarget));
    if (!input) return show(() => setErrors(found));
    setErrors({});
    setBusy(true);
    const save = await connectSms(api, input);
    if (key.current) key.current.value = "";
    show(() => {
      setBusy(false);
      if (save.kind === "saved") onSaved(save.connection);
      else setErrors(save.errors);
    });
    // The sender name is now the stored one.
    if (save.kind === "saved") form.current?.reset();
  }

  return (
    <form ref={form} onSubmit={submit} noValidate>
      <Field ref={key} id="texts-key" name="apiKey" label="Semaphore API key" error={errors.apiKey} type="password" autoComplete="new-password" spellCheck={false} />
      <Field
        id="texts-sender"
        name="senderName"
        label="Sender name (optional)"
        hints={["Up to 11 letters and digits. Leave it empty to use the account's own.", ...(connection.connected ? ["To change the sender name, enter the API key again."] : [])]}
        error={errors.senderName}
        maxLength={11}
        autoComplete="off"
        defaultValue={connection.senderName ?? ""}
      />
      <Refused why={errors.form} />
      <div className={ui.controls} style={{ marginTop: 16 }}>
        <button ref={button} type="submit" className={`${ui.primary} ${ui.wideOnPhone}`} disabled={busy}>
          {connection.connected ? "Replace key" : "Connect"}
        </button>
      </div>
    </form>
  );
}

interface FieldProps extends React.ComponentProps<"input"> {
  id: string;
  label: string;
  hints?: string[];
  error?: string;
}

function Field({ label, hints = [], error, ...input }: FieldProps) {
  const notes = [...hints.map((text) => ({ text, className: ui.small })), ...(error ? [{ text: error, className: ui.fieldError }] : [])];
  const idOf = (at: number) => `${input.id}-note-${at}`;
  return (
    <div className={ui.field}>
      <label htmlFor={input.id} className={ui.label}>
        {label}
      </label>
      <input {...input} aria-invalid={Boolean(error)} aria-describedby={notes.map((_, at) => idOf(at)).join(" ") || undefined} />
      {notes.map(({ text, className }, at) => (
        <span key={text} id={idOf(at)} className={className}>
          {text}
        </span>
      ))}
    </div>
  );
}

function Refused({ why }: { why?: string }) {
  return (
    why && (
      <p className={ui.fieldError} role="alert">
        {why}
      </p>
    )
  );
}

function Disconnect({ onDone }: { onDone: Changed }) {
  const api = useApi();
  const [asked, setAsked] = useState(false);
  const [refusal, setRefusal] = useState<string | undefined>();
  const [busy, setBusy] = useState(false);

  function ask(open: boolean) {
    setRefusal(undefined);
    setAsked(open);
  }

  async function end() {
    setBusy(true);
    const save = await disconnectSms(api);
    setBusy(false);
    if (save.kind === "saved") onDone(save.connection);
    else setRefusal(save.errors.form);
  }

  return (
    <>
      <button type="button" className={ui.dangerButton} onClick={() => ask(true)}>
        Disconnect
      </button>
      <Dialog open={asked} title="Disconnect text messages?" onClose={() => ask(false)}>
        <p>No more texts go out, and the ones waiting are dropped. county erases the key. Each reseller keeps their setting, so texts start again when you connect an account.</p>
        <Refused why={refusal} />
        <DialogActions>
          <button type="button" className={ui.secondary} onClick={() => ask(false)}>
            Cancel
          </button>
          <button type="button" className={ui.dangerButton} disabled={busy} onClick={end}>
            Disconnect
          </button>
        </DialogActions>
      </Dialog>
    </>
  );
}
