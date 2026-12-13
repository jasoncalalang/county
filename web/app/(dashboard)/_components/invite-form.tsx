"use client";
// Invites one address. After it, the line to send the person: the API does not email anyone.
import { useRef, useState } from "react";
import type { StaffInvitationView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { inviteFailure, inviteHint, readInviteForm, type InviteErrors } from "@/lib/dashboard/staff";
import ui from "../../ui.module.css";
import { useShell } from "./shell";

export function InviteForm({ onInvited }: { onInvited: (invitation: StaffInvitationView) => void }) {
  const api = useApi();
  const { toast } = useShell();
  const form = useRef<HTMLFormElement>(null);
  const [errors, setErrors] = useState<InviteErrors>({});
  const [busy, setBusy] = useState(false);
  const [hint, setHint] = useState<string | null>(null);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const read = readInviteForm(new FormData(event.currentTarget));
    setErrors(read.ok ? {} : read.errors);
    if (!read.ok) return;
    setBusy(true);
    try {
      const invitation = await api.post<StaffInvitationView>("/staff/invitations", read.input);
      setHint(inviteHint(window.location.origin, invitation.email));
      form.current?.reset();
      onInvited(invitation);
    } catch (error) {
      setErrors(inviteFailure(error));
    } finally {
      setBusy(false);
    }
  }

  async function copy(text: string) {
    try {
      await navigator.clipboard.writeText(text);
      toast("Message copied");
    } catch {
      toast("Could not copy. Select the message and copy it.", "error");
    }
  }

  return (
    <>
      <form ref={form} onSubmit={submit} noValidate>
        <div className={ui.field}>
          <label htmlFor="invite-email" className={ui.label}>
            Email address
          </label>
          <input id="invite-email" name="email" type="email" inputMode="email" autoComplete="off" aria-invalid={Boolean(errors.email)} />
          {errors.email && <span className={ui.fieldError}>{errors.email}</span>}
        </div>
        {errors.form && <p className={ui.fieldError}>{errors.form}</p>}
        <button type="submit" className={ui.primary} disabled={busy}>
          Invite
        </button>
      </form>
      {hint && (
        <div role="status">
          <p className={ui.linkBox}>{hint}</p>
          <button type="button" className={ui.secondary} onClick={() => copy(hint)}>
            Copy
          </button>
        </div>
      )}
    </>
  );
}
