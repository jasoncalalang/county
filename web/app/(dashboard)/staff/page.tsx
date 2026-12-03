"use client";
// Staff (ADR 0022; the UI design has no section for it): who works in the business, who is invited, and the owner's two ways to take
// someone out. The owner's page: staff see why not, and the page asks the API for nothing.
import { useCallback, useState } from "react";
import type { StaffInvitationView, StaffMemberView, StaffView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { unexpectedFailure } from "@/lib/dashboard/errors";
import { invitationState, memberName, removeWarning } from "@/lib/dashboard/staff";
import { useLoad } from "@/lib/dashboard/use-load";
import { formatShortDate, manilaDate } from "@/lib/format";
import { Dialog, DialogActions } from "../_components/dialog";
import { InviteForm } from "../_components/invite-form";
import { OwnerOnly } from "../_components/owner-only";
import { Placeholder, useShell } from "../_components/shell";
import ui from "../../ui.module.css";

type Modal = { kind: "remove"; member: StaffMemberView } | { kind: "cancel"; invitation: StaffInvitationView } | null;

export default function StaffPage() {
  return (
    <OwnerOnly>
      <Staff />
    </OwnerOnly>
  );
}

const shortDate = (iso: string) => formatShortDate(manilaDate(new Date(iso)));

function Staff() {
  const api = useApi();
  const { toast } = useShell();
  const [modal, setModal] = useState<Modal>(null);
  const [busy, setBusy] = useState(false);
  const [now] = useState(() => new Date());

  const fetchStaff = useCallback(() => api.get<StaffView>("/staff"), [api]);
  const { data, edit, reload } = useLoad(fetchStaff, {
    enabled: api.ready,
    onError: () => toast("Could not load staff, try again", "error"),
  });

  const invited = (invitation: StaffInvitationView) =>
    edit((all) => all && { ...all, invitations: [...all.invitations.filter((i) => i.id !== invitation.id), invitation] });

  // The row goes from the screen once the API says it is gone, and the list is read again: a removal
  // also withdraws the invitations for the person's address, which only the API knows.
  async function take(path: string, gone: (all: StaffView) => StaffView, done: string) {
    setBusy(true);
    try {
      await api.delete(path);
      edit((all) => all && gone(all));
      void reload();
      setModal(null);
      toast(done);
    } catch (error) {
      const message = unexpectedFailure(error);
      if (message) toast(message, "error");
    } finally {
      setBusy(false);
    }
  }

  const remove = (member: StaffMemberView) =>
    take(`/staff/${member.id}`, (all) => ({ ...all, staff: all.staff.filter((m) => m.id !== member.id) }), `${memberName(member)} removed`);
  const cancel = (invitation: StaffInvitationView) =>
    take(`/staff/invitations/${invitation.id}`, (all) => ({ ...all, invitations: all.invitations.filter((i) => i.id !== invitation.id) }), "Invitation cancelled");

  const status = (invitation: StaffInvitationView) =>
    invitationState(invitation, now) === "expired" ? <span className={ui.dangerText}>Expired</span> : <>Expires {shortDate(invitation.expiresAt)}</>;
  const removeButton = (member: StaffMemberView) => (
    <button type="button" className={ui.dangerButton} onClick={() => setModal({ kind: "remove", member })}>
      Remove
    </button>
  );
  const cancelButton = (invitation: StaffInvitationView) => (
    <button type="button" className={ui.dangerButton} onClick={() => setModal({ kind: "cancel", invitation })}>
      Cancel invitation
    </button>
  );

  return (
    <>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>Staff</h1>
      </div>
      <InviteForm onInvited={invited} />

      {data === null ? (
        <Placeholder />
      ) : (
        <>
          <h2 className={ui.heading}>People</h2>
          {data.staff.length === 0 ? (
            <p>No staff yet.</p>
          ) : (
            <>
              <div className={ui.tableWrap}>
                <table className={ui.table}>
                  <thead>
                    <tr>
                      <th scope="col">Name</th>
                      <th scope="col">Email</th>
                      <th scope="col">Joined</th>
                      <th scope="col">
                        <span className="visually-hidden">Actions</span>
                      </th>
                    </tr>
                  </thead>
                  <tbody>
                    {data.staff.map((m) => (
                      <tr key={m.id}>
                        <td>
                          <strong>{memberName(m)}</strong>
                        </td>
                        <td>{m.email ?? ""}</td>
                        <td className={ui.small}>{shortDate(m.joinedAt)}</td>
                        <td>{removeButton(m)}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
              <ul className={ui.cards}>
                {data.staff.map((m) => (
                  <li key={m.id}>
                    <strong>{memberName(m)}</strong>
                    <div className={ui.small}>
                      {m.email ?? ""} · Joined {shortDate(m.joinedAt)}
                    </div>
                    {removeButton(m)}
                  </li>
                ))}
              </ul>
            </>
          )}

          <h2 className={ui.heading}>Open invitations</h2>
          {data.invitations.length === 0 ? (
            <p>No open invitations.</p>
          ) : (
            <>
              <div className={ui.tableWrap}>
                <table className={ui.table}>
                  <thead>
                    <tr>
                      <th scope="col">Email</th>
                      <th scope="col">Status</th>
                      <th scope="col">
                        <span className="visually-hidden">Actions</span>
                      </th>
                    </tr>
                  </thead>
                  <tbody>
                    {data.invitations.map((i) => (
                      <tr key={i.id}>
                        <td>
                          <strong>{i.email}</strong>
                        </td>
                        <td className={ui.small}>{status(i)}</td>
                        <td>{cancelButton(i)}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
              <ul className={ui.cards}>
                {data.invitations.map((i) => (
                  <li key={i.id}>
                    <strong>{i.email}</strong>
                    <div className={ui.small}>{status(i)}</div>
                    {cancelButton(i)}
                  </li>
                ))}
              </ul>
            </>
          )}
        </>
      )}

      <Dialog open={modal?.kind === "remove"} title={modal?.kind === "remove" ? `Remove ${memberName(modal.member)}?` : ""} onClose={() => setModal(null)}>
        <p>{removeWarning}</p>
        <DialogActions>
          <button type="button" className={ui.secondary} onClick={() => setModal(null)}>
            Keep
          </button>
          <button type="button" className={`${ui.primary} ${ui.dangerPrimary}`} disabled={busy} onClick={() => modal?.kind === "remove" && remove(modal.member)}>
            Remove
          </button>
        </DialogActions>
      </Dialog>

      <Dialog open={modal?.kind === "cancel"} title={modal?.kind === "cancel" ? `Cancel the invitation for ${modal.invitation.email}?` : ""} onClose={() => setModal(null)}>
        <p>They can no longer join with it. You can invite them again.</p>
        <DialogActions>
          <button type="button" className={ui.secondary} onClick={() => setModal(null)}>
            Keep
          </button>
          <button type="button" className={`${ui.primary} ${ui.dangerPrimary}`} disabled={busy} onClick={() => modal?.kind === "cancel" && cancel(modal.invitation)}>
            Cancel invitation
          </button>
        </DialogActions>
      </Dialog>
    </>
  );
}
