"use client";
// One kind's import (plan PI8): choose a file, see how many rows it has and every wrong line, and
// import all of it or none. A new file gets a new key; a second try of the same file keeps its own.
import { useId, useRef, useState } from "react";
import type { ImportView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import {
  errorLabel,
  importBody,
  importedMessage,
  importPath,
  importReader,
  refusedImport,
  rowCount,
  templateCsv,
  templateFilename,
  type ChosenFile,
  type ImportKind,
} from "@/lib/dashboard/import";
import ui from "../../ui.module.css";
import { DownloadButton } from "./download-button";

export function ImportSection({ kind, children }: { kind: ImportKind; children: React.ReactNode }) {
  const api = useApi();
  // Ids of this instance: the page has two, and Next keeps a screen the owner left in the page.
  const id = useId();
  const input = useRef<HTMLInputElement>(null);
  const [reader] = useState(() => importReader(kind, () => crypto.randomUUID()));
  const [chosen, setChosen] = useState<ChosenFile | null>(null);
  const [imported, setImported] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  /** Nothing to import, neither the file on the screen nor one still being read. */
  function drop() {
    reader.forget();
    setChosen(null);
  }

  /** The input holds no file, so that choosing the same one again, corrected, is a change. */
  function clear() {
    drop();
    if (input.current) input.current.value = "";
  }

  async function choose(file: File | undefined) {
    setImported(null);
    drop();
    const read = file && (await reader.read(file));
    if (read) setChosen(read);
  }

  async function send() {
    if (!chosen?.draft) return;
    setBusy(true);
    try {
      const { created } = await api.post<ImportView>(importPath(kind), importBody(chosen.draft));
      setImported(importedMessage(kind, created));
      clear();
    } catch (error) {
      setChosen(refusedImport(chosen, error));
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className={ui.card} style={{ marginBottom: 16 }} aria-labelledby={`${id}-title`}>
      <h2 id={`${id}-title`} className={ui.heading}>
        Import {kind}
      </h2>
      <p className={ui.muted}>{children} The template has one example row: replace it with your own.</p>
      <div className={ui.field}>
        <label htmlFor={`${id}-file`} className={ui.label}>
          Choose a CSV file
        </label>
        <input
          ref={input}
          id={`${id}-file`}
          type="file"
          accept=".csv,text/csv"
          disabled={busy}
          onClick={clear}
          onChange={(e) => choose(e.target.files?.[0])}
        />
      </div>
      <div role="status">
        {chosen && chosen.count > 0 && <p>{rowCount(chosen.count)}</p>}
        {chosen?.message && <p className={ui.dangerText}>{chosen.message}</p>}
        {imported && <p>{imported}</p>}
      </div>
      {chosen && chosen.errors.length > 0 && (
        <ul>
          {chosen.errors.map((error) => (
            <li key={errorLabel(error)} className={ui.dangerText}>
              <strong>{errorLabel(error)}</strong>: {error.message}
            </li>
          ))}
        </ul>
      )}
      <div className={ui.controls}>
        <button type="button" className={ui.primary} disabled={busy || !chosen?.draft} aria-busy={busy} onClick={send}>
          Import
        </button>
        <DownloadButton
          label="Download a template"
          fetchFile={async () => ({ blob: new Blob([templateCsv(kind)], { type: "text/csv" }), filename: templateFilename(kind) })}
        />
      </div>
    </section>
  );
}
