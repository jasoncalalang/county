"use client";
// The business's PayMongo account on Settings (plan PI17). Its secret key is typed here, sent, and never shown again.
import { useCallback, useEffect, useRef, useState } from "react";
import type { OnlinePaymentsView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { connect, connectionFailure, connectionNotes, connectionText, disconnect, KEY_NOTES, keyProblem, readConnection, type ConnectionSave } from "@/lib/dashboard/online-payments";
import { useLoad } from "@/lib/dashboard/use-load";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";

type Errors = Extract<ConnectionSave, { kind: "refused" }>["errors"];
type Connected = (connection: OnlinePaymentsView) => void;

export function OnlinePaymentsSection() {
  const api = useApi();
  const load = useCallback(() => readConnection(api.get), [api]);
  const { data: connection, error, replace } = useLoad(load, { enabled: api.ready });
  return (
    <section aria-labelledby="online-payments-heading" style={{ marginTop: 32 }}>
      <h2 id="online-payments-heading" className={ui.heading}>
        Online payments
      </h2>
      {connection ? <Account connection={connection} onChanged={replace} /> : <p role="status">{error ? connectionFailure(error) : "Loading…"}</p>}
    </section>
  );
}

function Account({ connection, onChanged }: { connection: OnlinePaymentsView; onChanged: Connected }) {
  const notes = connectionNotes(connection);
  return (
    <>
      <p role="status">{connectionText(connection)}</p>
      {connection.available && (
        <>
          <Notes of={KEY_NOTES} />
          <KeyForm action={notes.length > 0 ? "Replace key" : "Connect"} onSaved={onChanged} />
        </>
      )}
      <Notes of={notes} />
      {connection.state !== "none" && <Disconnect onDone={onChanged} />}
    </>
  );
}

const Notes = ({ of }: { of: string[] }) => of.map((note) => <p key={note} className={ui.small}>{note}</p>);

function KeyForm({ action, onSaved }: { action: string; onSaved: Connected }) {
  const api = useApi();
  const form = useRef<HTMLFormElement>(null);
  const [errors, setErrors] = useState<Errors>({});
  const [busy, setBusy] = useState(false);

  // The router keeps a page it left, hidden and with what was typed: a key does not stay there, nor what was said of it.
  useEffect(() => {
    const typed = form.current;
    return () => {
      typed?.reset();
      setErrors({});
    };
  }, []);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const key = String(new FormData(event.currentTarget).get("secretKey"));
    const problem = keyProblem(key);
    setErrors(problem ? { secretKey: problem } : {});
    if (problem) return;
    setBusy(true);
    const save = await connect(api, key);
    setBusy(false);
    if (save.kind === "refused") return setErrors(save.errors);
    form.current?.reset();
    onSaved(save.connection);
  }

  return (
    <form ref={form} onSubmit={submit} noValidate>
      <div className={ui.field}>
        <label htmlFor="online-payments-key" className={ui.label}>
          PayMongo secret key
        </label>
        <input
          id="online-payments-key"
          name="secretKey"
          type="password"
          autoComplete="new-password"
          spellCheck={false}
          aria-invalid={Boolean(errors.secretKey)}
          aria-describedby={errors.secretKey ? "online-payments-key-error" : undefined}
        />
        {errors.secretKey && (
          <span id="online-payments-key-error" className={ui.fieldError}>
            {errors.secretKey}
          </span>
        )}
      </div>
      <Refused why={errors.form} />
      <div className={ui.controls} style={{ marginTop: 16 }}>
        <button type="submit" className={ui.primary} disabled={busy}>
          {action}
        </button>
      </div>
    </form>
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

function Disconnect({ onDone }: { onDone: Connected }) {
  const api = useApi();
  const [asked, setAsked] = useState(false);
  const [errors, setErrors] = useState<Errors>({});
  const [busy, setBusy] = useState(false);

  function ask(open: boolean) {
    setErrors({});
    setAsked(open);
  }

  async function end() {
    setBusy(true);
    const save = await disconnect(api);
    setBusy(false);
    if (save.kind === "refused") return setErrors(save.errors);
    onDone(save.connection);
  }

  return (
    <>
      <button type="button" className={ui.dangerButton} onClick={() => ask(true)}>
        Disconnect
      </button>
      <Dialog open={asked} title="Disconnect online payments?" onClose={() => ask(false)}>
        <p>Resellers can no longer start to pay an order online. A payment that one has already started can still be made, and then shows on its order.</p>
        <Refused why={errors.form} />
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
