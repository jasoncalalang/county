"use client";
import { useEffect, useId, useRef } from "react";
import ui from "../../ui.module.css";

/**
 * What is open once this one ends. A save can answer after its form was closed, and another dialog
 * may be open by then: that one stays.
 */
export const closing =
  <T,>(ended: T) =>
  (now: T): T | null =>
    now === ended ? null : now;

/** A centred modal on the native <dialog>: it traps focus and closes on Escape. */
export function Dialog({
  open,
  title,
  onClose,
  children,
}: {
  open: boolean;
  title: string;
  onClose: () => void;
  children: React.ReactNode;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  const titleId = useId();

  // The router keeps a page it left, hidden and with its state: the clean-up closes the dialog
  // then too, or it would stay modal over the next page.
  useEffect(() => {
    const dialog = ref.current;
    if (!dialog || !open) return;
    dialog.showModal();
    return () => dialog.close();
  }, [open]);

  return (
    <dialog
      ref={ref}
      className={ui.dialog}
      aria-labelledby={titleId}
      // Escape: let the owner's state close it, so a programmatic close never reports back.
      onCancel={(event) => {
        event.preventDefault();
        onClose();
      }}
    >
      {open && (
        <>
          <h2 id={titleId} className={ui.heading}>
            {title}
          </h2>
          {children}
        </>
      )}
    </dialog>
  );
}

export function DialogActions({ children }: { children: React.ReactNode }) {
  return <div className={ui.dialogActions}>{children}</div>;
}

/** A dialog with nothing to fill in: until what its form needs is read, or in the place of the form. */
export function DialogNotice({ text, onClose, children }: { text: string; onClose: () => void; children?: React.ReactNode }) {
  return (
    <>
      <p role="status">{text}</p>
      {children}
      <DialogActions>
        <button type="button" className={ui.secondary} onClick={onClose}>
          Close
        </button>
      </DialogActions>
    </>
  );
}
