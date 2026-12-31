"use client";
// One kind's import (plan PI8): choose a file, see how many rows it has and every wrong line, and
// import all of it or none. A new file gets a new key; a second try of the same file keeps its own.
import { useCallback, useId, useRef, useState } from "react";
import type { ImportView, UnitView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { CHOOSE_BRANCH, pickBranch, startingBranch } from "@/lib/dashboard/branches";
import {
  errorLabel,
  forAnotherBranch,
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
import { useLoad } from "@/lib/dashboard/use-load";
import ui from "../../ui.module.css";
import { BranchField } from "./branch-field";
import { DownloadButton } from "./download-button";
import { useShell } from "./shell";

export function ImportSection({ kind, children }: { kind: ImportKind; children: React.ReactNode }) {
  const api = useApi();
  // Ids of this instance: the page has two, and Next keeps a screen the owner left in the page.
  const id = useId();
  const input = useRef<HTMLInputElement>(null);
  const [reader] = useState(() => importReader(kind, () => crypto.randomUUID()));
  const [chosen, setChosen] = useState<ChosenFile | null>(null);
  const [imported, setImported] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  // Resellers are put at a branch, products at none.
  const { branches } = useShell();
  const placed = kind === "resellers";
  const [picked, setPicked] = useState<string | null>(null);
  const [branchError, setBranchError] = useState<string>();
  const branch = picked ?? startingBranch(branches);
  // A products file names the business's units, so it is read once they are here.
  const named = kind === "products";
  const fetchUnits = useCallback(() => api.get<UnitView[]>("/units"), [api]);
  const { data: units, error: noUnits } = useLoad(fetchUnits, { enabled: api.ready && named });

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
    const read = file && (await reader.read(file, units ?? []));
    if (read) setChosen(read);
  }

  function pick(text: string) {
    setPicked(text);
    setBranchError(undefined);
    setChosen(chosen && forAnotherBranch(chosen, () => crypto.randomUUID()));
  }

  async function send() {
    if (!chosen?.draft) return;
    const at = placed ? pickBranch(branches, branch) : {};
    setBranchError(at ? undefined : CHOOSE_BRANCH);
    if (!at) return;
    setBusy(true);
    try {
      const { created } = await api.post<ImportView>(importPath(kind), importBody(chosen.draft, at));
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
          disabled={busy || (named && !units)}
          onClick={clear}
          onChange={(e) => choose(e.target.files?.[0])}
        />
      </div>
      {placed && <BranchField value={branch} error={branchError} onChange={(e) => pick(e.target.value)} />}
      <div role="status">
        {!units && Boolean(noUnits) && <p className={ui.dangerText}>Could not load units, try again</p>}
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
