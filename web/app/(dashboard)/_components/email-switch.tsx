"use client";
// The member's own email about notifications (plan PI19): whether it is on, to which address it goes, and its limit.
import { useCallback, useId, useRef, useState } from "react";
import { flushSync } from "react-dom";
import { useApi } from "@/lib/dashboard/api";
import { emailFailure, emailSwitch, readEmailSetting, saveEmail } from "@/lib/dashboard/notification-email";
import { useLoad } from "@/lib/dashboard/use-load";
import ui from "../../ui.module.css";
import { useShell } from "./shell";

export function EmailSwitch() {
  const api = useApi();
  const { email: address } = useShell();
  const notesId = useId();
  const control = useRef<HTMLInputElement>(null);
  const [saving, setSaving] = useState(false);
  const [refusal, setRefusal] = useState<string | null>(null);
  const fetchSetting = useCallback(() => readEmailSetting(api.get), [api]);
  const { data: setting, error, reload, replace } = useLoad(fetchSetting, { enabled: api.ready });

  async function save(email: boolean) {
    setSaving(true);
    setRefusal(null);
    const answer = await saveEmail(api, email);
    flushSync(() => {
      setSaving(false);
      if (answer.kind === "saved") replace(answer.setting);
      else setRefusal(answer.message);
    });
    // Disabled, the switch lost the focus to what is around it. It has it back, unless the member went on meanwhile.
    if (document.activeElement?.contains(control.current)) control.current?.focus({ preventScroll: true });
    // A read under way may answer with what was, and the newest read is the one that counts.
    if (answer.kind === "saved" || answer.readAgain) reload();
  }

  const shown = setting && emailSwitch(setting, address);
  return (
    <section aria-label="Email" className={`${ui.card} ${ui.emailCard}`}>
      {shown ? (
        <>
          <div className={ui.switchRow}>
            <label className={ui.toggle}>
              <input ref={control} type="checkbox" role="switch" aria-describedby={notesId} checked={shown.checked} disabled={shown.disabled || saving} onChange={() => save(!shown.checked)} />
              Email me about new notifications
            </label>
            <span aria-hidden="true" className={ui.muted}>
              {shown.checked ? "On" : "Off"}
            </span>
          </div>
          <div id={notesId}>
            {shown.notes.map((note) => (
              <p key={note} className={`${ui.small} ${ui.note}`}>
                {note}
              </p>
            ))}
          </div>
          {refusal && (
            <p role="alert" className={ui.fieldError}>
              {refusal}
            </p>
          )}
        </>
      ) : (
        <p role="status">{(error ? emailFailure(error) : null) ?? "Loading…"}</p>
      )}
    </section>
  );
}
