"use client";
// 6.2 Set up your business, after the first sign-in (functional spec 3.1).
import { useRouter } from "next/navigation";
import { signOut } from "next-auth/react";
import { useEffect, useState } from "react";
import type { MeView, OpenInvitationView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { readBusinessForm, type BusinessErrors } from "@/lib/dashboard/business-form";
import { fieldErrors, hasStatus } from "@/lib/dashboard/errors";
import { joinFailure, loadInvitations } from "@/lib/dashboard/invitations";
import { BusinessFields } from "../(dashboard)/_components/business-fields";
import ui from "../ui.module.css";

const DEFAULTS = { name: "", cutoff: "16:00", deliveryDays: [1, 2, 3, 4, 5, 6] };

export default function SetupPage() {
  const api = useApi();
  const router = useRouter();
  const [errors, setErrors] = useState<BusinessErrors>({});
  const [failed, setFailed] = useState(false);
  const [busy, setBusy] = useState(false);
  const [email, setEmail] = useState<string | null>(null);
  const [invitations, setInvitations] = useState<OpenInvitationView[]>([]);
  const [joining, setJoining] = useState(false);
  const [joinMessage, setJoinMessage] = useState<string | null>(null);

  // Signing in again with a business goes straight to Orders. Without one, the person sees who they
  // are signed in as and the invitations their verified address can accept.
  useEffect(() => {
    if (!api.ready) return;
    api
      .get<MeView>("/me")
      .then(async (me) => {
        if (me.tenant) return router.replace("/orders");
        setEmail(me.user.email);
        setInvitations(await loadInvitations(api.get));
      })
      .catch(() => undefined);
  }, [api, router]);

  async function join(invitation: OpenInvitationView) {
    setJoining(true);
    setJoinMessage(null);
    try {
      await api.post(`/invitations/${invitation.id}/accept`);
      router.replace("/orders");
    } catch (error) {
      const failure = joinFailure(error);
      if (failure.goToOrders) return router.replace("/orders");
      setJoinMessage(failure.message);
      if (failure.gone) setInvitations((all) => all.filter((i) => i.id !== invitation.id));
      setJoining(false);
    }
  }

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const { input, errors: found } = readBusinessForm(new FormData(event.currentTarget));
    setErrors(found);
    setFailed(false);
    if (Object.keys(found).length) return;
    setBusy(true);
    try {
      await api.post("/tenants", input);
      router.replace("/orders");
    } catch (error) {
      const fields = fieldErrors(error);
      // A second tab may have created the business first.
      if (hasStatus(error, 409)) router.replace("/orders");
      else if (fields) setErrors(fields);
      else setFailed(true);
      setBusy(false);
    }
  }

  return (
    <main className={ui.main}>
      <div className={ui.narrow}>
        <div className={ui.cardLine}>
          <span className={ui.small}>{email && `Signed in as ${email}`}</span>
          <button type="button" className={ui.textButton} onClick={() => signOut({ redirectTo: "/" })}>
            Sign out
          </button>
        </div>
        {invitations.map((invitation) => (
          <div key={invitation.id} className={ui.card} style={{ marginBottom: 16 }}>
            <p>{invitation.businessName} invited you to join as staff</p>
            <button type="button" className={ui.primary} disabled={joining} onClick={() => join(invitation)}>
              Join
            </button>
          </div>
        ))}
        {joinMessage && <p className={ui.fieldError}>{joinMessage}</p>}
        <h1 className={ui.title}>Set up your business</h1>
        <form onSubmit={submit} noValidate className={ui.card}>
          <BusinessFields initial={DEFAULTS} errors={errors} />
          {failed && <p className={ui.fieldError}>Could not save, try again</p>}
          <button type="submit" className={`${ui.primary} ${ui.wide}`} disabled={busy} style={{ marginTop: 16 }}>
            Create business
          </button>
        </form>
      </div>
    </main>
  );
}
