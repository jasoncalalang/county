"use client";
// A button that saves a file the page fetched (plan PI8): the blob goes to an object URL behind a
// temporary download anchor, and the URL is revoked 40 seconds after the click (plan SF1). One fetch
// at a time.
import { useState } from "react";
import { saveFile, type SaveTools } from "@/lib/dashboard/save-file";
import ui from "../../ui.module.css";

/** A file to save, or null when there is nothing to save (the page has said why). */
export type Fetched = { blob: Blob; filename: string } | null;

export function DownloadButton({ label, fetchFile }: { label: string; fetchFile: () => Promise<Fetched> }) {
  const [busy, setBusy] = useState(false);

  const click = async () => {
    setBusy(true);
    try {
      const file = await fetchFile();
      if (file) saveFile(browser, file.blob, file.filename);
    } finally {
      setBusy(false);
    }
  };

  return (
    <button type="button" className={ui.secondary} disabled={busy} aria-busy={busy} onClick={click}>
      {label}
    </button>
  );
}

const browser: SaveTools = {
  createUrl: (blob) => URL.createObjectURL(blob),
  revokeUrl: (url) => URL.revokeObjectURL(url),
  click(url, filename) {
    const anchor = document.createElement("a");
    anchor.href = url;
    anchor.download = filename;
    document.body.append(anchor);
    anchor.click();
    anchor.remove();
  },
  later: (run, ms) => window.setTimeout(run, ms),
};
