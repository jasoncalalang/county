"use client";
// The dialogs about a reseller's order link on Resellers: the link to send, to block it, and to issue it anew.
import type { ResellerView } from "@/lib/api-types";
import { linkStatus } from "@/lib/dashboard/resellers";
import { shareMessage } from "@/lib/dashboard/share";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";
import { useShell } from "./shell";

interface Props {
  /** The one that is open, and the reseller it is for. */
  open: { kind: "reveal" | "block" | "reissue"; reseller: ResellerView } | null;
  now: Date;
  busy: boolean;
  onClose: () => void;
  onAct: (reseller: ResellerView, action: "block" | "reissue-link") => void;
}

export function ResellerLinkDialogs({ open, now, busy, onClose, onAct }: Props) {
  return (
    <>
      <Dialog open={open?.kind === "reveal"} title={open ? `Send this link to ${open.reseller.name}` : ""} onClose={onClose}>
        {open && <SendLink reseller={open.reseller} now={now} onClose={onClose} />}
      </Dialog>

      <Dialog open={open?.kind === "block"} title={open ? `Block ${open.reseller.name}?` : ""} onClose={onClose}>
        {/* GUESS: the spec's copy says "Her link"; the reseller's pronoun is not known. */}
        <p>Their link stops working immediately.</p>
        <DialogActions>
          <button type="button" className={ui.secondary} onClick={onClose}>
            Keep
          </button>
          <button type="button" className={`${ui.primary} ${ui.dangerPrimary}`} disabled={busy} onClick={() => open && onAct(open.reseller, "block")}>
            Block
          </button>
        </DialogActions>
      </Dialog>

      <Dialog open={open?.kind === "reissue"} title={open ? `Reissue the link for ${open.reseller.name}?` : ""} onClose={onClose}>
        <p>The old link stops working.</p>
        <DialogActions>
          <button type="button" className={ui.secondary} onClick={onClose}>
            Keep
          </button>
          <button type="button" className={ui.primary} disabled={busy} onClick={() => open && onAct(open.reseller, "reissue-link")}>
            Reissue
          </button>
        </DialogActions>
      </Dialog>
    </>
  );
}

function SendLink({ reseller, now, onClose }: { reseller: ResellerView; now: Date; onClose: () => void }) {
  const { business, toast } = useShell();

  async function copy(text: string, what: string) {
    try {
      await navigator.clipboard.writeText(text);
      toast(`${what} copied`);
    } catch {
      toast("Could not copy. Select the link and copy it.", "error");
    }
  }

  return (
    <>
      <p className={ui.small}>Paste it into Viber, Messenger or SMS. Anyone with the link can order as {reseller.name}.</p>
      <div className={ui.linkBox}>{reseller.orderLink}</div>
      <p className={ui.small}>{linkStatus(reseller, now).label}.</p>
      <div className={ui.actions} style={{ justifyContent: "flex-start" }}>
        <button type="button" className={ui.secondary} onClick={() => copy(reseller.orderLink, "Link")}>
          Copy link
        </button>
        <button type="button" className={ui.secondary} onClick={() => copy(shareMessage(reseller, business.name), "Message")}>
          Copy message
        </button>
      </div>
      <DialogActions>
        <button type="button" className={ui.primary} onClick={onClose}>
          Done
        </button>
      </DialogActions>
    </>
  );
}
