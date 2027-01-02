"use client";
// Texts to one reseller on Resellers (plan PI19): the line under their name, the button on their row, and the question
// before texts are turned on. The owner turns them on; every member can stop them.
import { useState } from "react";
import { flushSync } from "react-dom";
import type { ResellerView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { setTexts, textsAction, textsLine, type TextsAction } from "@/lib/dashboard/reseller-texts";
import { formatMobile } from "@/lib/format";
import ui from "../../ui.module.css";
import { Dialog, DialogActions } from "./dialog";
import { useShell } from "./shell";

type Saved = (updated: ResellerView) => void;

export function ResellerTextsLine({ reseller }: { reseller: ResellerView }) {
  const line = textsLine(reseller);
  return line && <div className={ui.small}>{line}</div>;
}

/** The first of a reseller's actions that is on the screen: the row and the card both have them, and the hidden one has no offsetParent. */
function firstAction(id: number) {
  return [...document.querySelectorAll<HTMLElement>(`[data-actions-of="${id}"] :is(button, a)`)].find((each) => each.offsetParent !== null);
}

/** One press of a button that turns texts on or off. */
function useTexts(onSaved: Saved) {
  const api = useApi();
  const { toast } = useShell();
  const [busy, setBusy] = useState(false);

  async function press(reseller: ResellerView, action: TextsAction, button: HTMLElement) {
    setBusy(true);
    const save = await setTexts(api, reseller, action);
    // Disabled, the button lost the keyboard to what it is in, and saved it is gone. Somebody who went elsewhere stays there.
    const lost = document.activeElement?.contains(button);
    flushSync(() => {
      setBusy(false);
      if (save.kind === "saved") onSaved(save.reseller);
    });
    if (save.message) toast(save.message, save.kind === "saved" ? "info" : "error");
    if (lost || document.activeElement === document.body) (button.isConnected ? button : firstAction(reseller.id))?.focus();
  }

  return { busy, press };
}

interface ButtonProps {
  reseller: ResellerView;
  owner: boolean;
  onAsk: () => void;
  onSaved: Saved;
}

export function ResellerTextsButton({ reseller, owner, onAsk, onSaved }: ButtonProps) {
  const { busy, press } = useTexts(onSaved);
  const action = textsAction(reseller, owner);
  return (
    <>
      {action === "start" && (
        <button type="button" className={ui.textButton} onClick={onAsk}>
          Turn on texts
        </button>
      )}
      {action === "stop" && (
        <button type="button" className={ui.textButton} disabled={busy} onClick={(event) => press(reseller, "stop", event.currentTarget)}>
          Stop texts
        </button>
      )}
    </>
  );
}

interface DialogProps {
  reseller: ResellerView | null;
  onClose: () => void;
  onSaved: Saved;
}

export function ResellerTextsDialog({ reseller, onClose, onSaved }: DialogProps) {
  const { busy, press } = useTexts(onSaved);
  return (
    <Dialog open={reseller !== null} title={reseller ? `Turn on texts for ${reseller.name}?` : ""} onClose={onClose}>
      {reseller && (
        <>
          <p>They get a text at {formatMobile(reseller.mobile)} when you confirm or cancel their order.</p>
          <p>Semaphore charges your account for each text. Nothing goes out until a Semaphore account is connected in Settings.</p>
          <p>If they ask you to stop, press “Stop texts” on their row.</p>
          <DialogActions>
            <button type="button" className={ui.secondary} onClick={onClose}>
              Keep off
            </button>
            <button type="button" className={ui.primary} disabled={busy} onClick={(event) => press(reseller, "start", event.currentTarget)}>
              Turn on
            </button>
          </DialogActions>
        </>
      )}
    </Dialog>
  );
}
