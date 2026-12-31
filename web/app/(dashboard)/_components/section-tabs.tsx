"use client";
// The screens of Stock, as tabs under its title. Each is a page of its own, so they are links.
import Link from "next/link";
import { usePathname } from "next/navigation";
import { stockTabs } from "@/lib/dashboard/stock";
import ui from "../../ui.module.css";
import { useShell } from "./shell";

/** `owner` is whether who looks is the owner: staff have fewer. */
export function StockTabs({ owner }: { owner: boolean }) {
  const { branches } = useShell();
  return (
    <nav className={ui.tabs} aria-label="Stock">
      {stockTabs(owner, usePathname(), branches).map(({ href, label, current }) => (
        <Link key={href} href={href} className={ui.navLink} aria-current={current ? "page" : undefined}>
          {label}
        </Link>
      ))}
    </nav>
  );
}
