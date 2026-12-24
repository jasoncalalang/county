"use client";
// Reports (plan PI8): the four files of a period of delivery dates. The owner's page: staff see why
// not, and the page asks the API for nothing. A file is fetched with the bearer token and saved;
// its address holds the file's name and the two dates only.
import { useState } from "react";
import { useDownload } from "@/lib/dashboard/download";
import { REPORT_FILES, defaultPeriod, downloadFailure, exportFilename, exportPath, readPeriod, type PeriodErrors, type ReportFile } from "@/lib/dashboard/reports";
import { DownloadButton, type Fetched } from "../_components/download-button";
import { OwnerOnly } from "../_components/owner-only";
import { useShell } from "../_components/shell";
import ui from "../../ui.module.css";

export default function ReportsPage() {
  return (
    <OwnerOnly>
      <Reports />
    </OwnerOnly>
  );
}

function Reports() {
  const download = useDownload();
  const { toast } = useShell();
  const [period, setPeriod] = useState(() => defaultPeriod(new Date()));
  const [errors, setErrors] = useState<PeriodErrors>({});

  const fetchFile = async (file: ReportFile): Promise<Fetched> => {
    const read = readPeriod(period.from, period.to);
    setErrors(read.errors);
    if (Object.keys(read.errors).length > 0) return null;
    try {
      return { blob: await download(exportPath(file.name, read.period)), filename: exportFilename(file.name, read.period) };
    } catch (error) {
      const message = downloadFailure(error);
      if (message) toast(message, "error");
      return null;
    }
  };

  return (
    <>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>Reports</h1>
      </div>
      <p className={ui.notice}>These files hold your resellers&apos; names and mobile numbers. Keep them safe.</p>

      <fieldset className={ui.controls} style={{ border: 0, margin: 0, padding: 0, alignItems: "start" }}>
        <legend className={ui.label} style={{ marginBottom: 8 }}>
          Delivery dates
        </legend>
        <DateField id="report-from" label="From" value={period.from} error={errors.from} onChange={(from) => setPeriod((p) => ({ ...p, from }))} />
        <DateField id="report-to" label="To" value={period.to} error={errors.to} onChange={(to) => setPeriod((p) => ({ ...p, to }))} />
      </fieldset>

      <h2 className={ui.heading}>Download a file</h2>
      <p className={ui.muted}>Each file opens in a spreadsheet. Sales count delivered orders only.</p>
      <div className={ui.controls}>
        {REPORT_FILES.map((file) => (
          <DownloadButton key={file.name} label={file.label} fetchFile={() => fetchFile(file)} />
        ))}
      </div>
    </>
  );
}

function DateField({ id, label, value, error, onChange }: { id: string; label: string; value: string; error?: string; onChange: (value: string) => void }) {
  return (
    <div className={ui.field}>
      <label htmlFor={id} className={ui.label}>
        {label}
      </label>
      <input id={id} type="date" value={value} onChange={(e) => onChange(e.target.value)} aria-invalid={Boolean(error)} />
      {error && <span className={ui.fieldError}>{error}</span>}
    </div>
  );
}
