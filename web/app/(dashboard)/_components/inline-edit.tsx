"use client";
import { useState } from "react";
import ui from "../../ui.module.css";

export function InlineEdit({
  label,
  initial,
  decimal,
  validate,
  onSave,
  onCancel,
}: {
  label: string;
  initial: string;
  decimal?: boolean;
  validate: (value: string) => string | null;
  /** Resolves with the message to show under the field when the save was refused. */
  onSave: (value: string) => Promise<string | void>;
  onCancel: () => void;
}) {
  const [value, setValue] = useState(initial);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function commit() {
    if (busy) return;
    const problem = validate(value);
    setError(problem);
    if (problem) return;
    setBusy(true);
    const refused = await onSave(value);
    setBusy(false);
    if (refused) setError(refused);
  }

  return (
    <span>
      <span className={ui.inlineEdit}>
        <input
          aria-label={label}
          value={value}
          autoFocus
          aria-invalid={Boolean(error)}
          inputMode={decimal ? "decimal" : undefined}
          onChange={(e) => setValue(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === "Enter") commit();
            if (e.key === "Escape") {
              // Or the key would also close the dialog the editor is in.
              e.preventDefault();
              onCancel();
            }
          }}
        />
        <button type="button" className={ui.textButton} disabled={busy} onClick={commit}>
          Save
        </button>
        <button type="button" className={ui.textButton} onClick={onCancel}>
          Cancel
        </button>
      </span>
      {error && <span className={ui.fieldError}>{error}</span>}
    </span>
  );
}
