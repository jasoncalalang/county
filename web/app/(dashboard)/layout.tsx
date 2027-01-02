import type { Metadata } from "next";
import { Suspense } from "react";
import { Shell } from "./_components/shell";

// Each section's layout has its title. The business is not in it: only the browser knows that, and a title that it
// sets is lost when Next brings its own for the next page.
export const metadata: Metadata = { title: { default: "county", template: "%s, county" } };

// The dashboard is client-rendered (ADR 0010): the browser calls /api with the Google ID token.
export default function DashboardLayout({ children }: { children: React.ReactNode }) {
  return (
    <Suspense>
      <Shell>{children}</Shell>
    </Suspense>
  );
}
