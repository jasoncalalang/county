"use client";
// The dashboard's links: the day's work, then what runs the business, with the count of orders to confirm.
import Link from "next/link";
import { usePathname } from "next/navigation";
import { useEffect, useRef } from "react";
import type { MeView } from "@/lib/api-types";
import { navGroups, type NavItem } from "@/lib/dashboard/roles";
import ui from "../../ui.module.css";

/** `me` is null until the API has answered: the bar then has no links. */
export function DashboardNav({ me, placed }: { me: Pick<MeView, "tenant" | "role"> | null; placed: number }) {
  const pathname = usePathname();
  const nav = useRef<HTMLElement>(null);
  const known = me !== null;
  const counted = placed > 0;

  // On a phone the links scroll: the one of the open page is brought to their middle. It moves the links alone,
  // never the page, and again when the count appears, which moves what is after it.
  useEffect(() => {
    const links = nav.current;
    const current = links?.querySelector('[aria-current="page"]');
    if (!links || !current) return;
    const [view, link] = [links.getBoundingClientRect(), current.getBoundingClientRect()];
    links.scrollLeft += link.left + link.width / 2 - (view.left + view.width / 2);
  }, [pathname, known, counted]);

  const linkTo = (item: NavItem) => {
    const current = pathname === item.href || pathname.startsWith(`${item.href}/`);
    const showCount = item.href === "/orders" && counted;
    return (
      <Link
        key={item.href}
        href={item.href}
        className={ui.navLink}
        aria-current={current ? "page" : undefined}
        aria-label={showCount ? `Orders, ${placed} to confirm` : undefined}
      >
        {item.label}
        {showCount && <span className={ui.count}>{placed}</span>}
      </Link>
    );
  };

  return (
    <nav ref={nav} className={ui.nav} aria-label="Dashboard">
      {(me ? navGroups(me) : []).map((group) => (
        <div key={group[0].href} className={ui.navGroup}>
          {group.map(linkTo)}
        </div>
      ))}
    </nav>
  );
}
