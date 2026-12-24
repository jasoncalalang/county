"use client";
// Import (plan PI8): the owner creates products, or resellers, from a CSV file. The owner's page:
// staff see why not, and the page asks the API for nothing.
import { ImportSection } from "../_components/import-section";
import { OwnerOnly } from "../_components/owner-only";
import ui from "../../ui.module.css";

export default function ImportPage() {
  return (
    <OwnerOnly>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>Import</h1>
      </div>
      <p className={ui.muted}>A file has up to 500 rows, and all of them are imported or none. Save it as CSV UTF-8 from your spreadsheet.</p>
      <ImportSection kind="products">One product on each line. A product you already have is refused, not changed.</ImportSection>
      <ImportSection kind="resellers">One reseller on each line. Each gets an order link, which you send from Resellers.</ImportSection>
    </OwnerOnly>
  );
}
