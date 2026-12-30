"use client";
// The screens of Stock, as tabs under its title. Each is a page of its own, so they are links.
import Link from "next/link";
import { usePathname } from "next/navigation";
import ui from "../../ui.module.css";

const STOCK = [
  { href: "/stock", label: "On hand" },
  { href: "/stock/expiring", label: "Expiring" },
];

export function StockTabs() {
  const pathname = usePathname();
  return (
    <nav className={ui.tabs} aria-label="Stock">
      {STOCK.map(({ href, label }) => (
        <Link key={href} href={href} className={ui.navLink} aria-current={pathname === href ? "page" : undefined}>
          {label}
        </Link>
      ))}
    </nav>
  );
}
