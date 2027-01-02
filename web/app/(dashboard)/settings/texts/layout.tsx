import type { Metadata } from "next";

// Whole: the title of Settings, above, ends the template of the dashboard.
export const metadata: Metadata = { title: { absolute: "Text messages, county" } };

export default function Layout({ children }: { children: React.ReactNode }) {
  return children;
}
