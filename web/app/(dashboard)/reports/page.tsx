"use client";
// Reports (plan PI8): the four files of a period of delivery dates. The owner's page: staff see why
// not, and the page asks the API for nothing. A file is fetched with the bearer token and saved;
// its address holds the file's name, the two dates and the branch that is chosen only.
import { useState } from "react";
import { useDownload } from "@/lib/dashboard/download";
import { REPORT_FILES, defaultPeriod, downloadFailure, exportFilename, exportPath, readPeriod, type PeriodErrors, type ReportFile } from "@/lib/dashboard/reports";
import { DownloadButton, type Fetched } from "../_components/download-button";
import { OwnerOnly } from "../_components/owner-only";
import { PeriodFields } from "../_components/period-fields";
import { useShell } from "../_components/shell";
import { useBranchFilter } from "../_components/use-branch-filter";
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
  const { chosen, select } = useBranchFilter();
  const [period, setPeriod] = useState(() => defaultPeriod(new Date()));
  const [errors, setErrors] = useState<PeriodErrors>({});

  const fetchFile = async (file: ReportFile): Promise<Fetched> => {
    const read = readPeriod(period.from, period.to);
    setErrors(read.errors);
    if (Object.keys(read.errors).length > 0) return null;
    try {
      return { blob: await download(exportPath(file.name, read.period, chosen)), filename: exportFilename(file.name, read.period) };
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

      {select}
      <PeriodFields period={period} errors={errors} onChange={setPeriod} />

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

