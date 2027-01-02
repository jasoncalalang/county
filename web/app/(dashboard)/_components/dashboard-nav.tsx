"use client";
// The dashboard's links: the day's work, then what runs the business, with the counts beside them.
import Link from "next/link";
import { useEffect, useRef } from "react";
import type { MeView } from "@/lib/api-types";
import { navCount, type NavCounts } from "@/lib/dashboard/nav-counts";
import { navGroups, type NavItem } from "@/lib/dashboard/roles";
import ui from "../../ui.module.css";

/** `me` is null until the API has answered: the bar then has no links. */
export function DashboardNav({ pathname, me, counts }: { pathname: string; me: Pick<MeView, "tenant" | "role"> | null; counts: NavCounts }) {
  const nav = useRef<HTMLElement>(null);
  const groups = me ? navGroups(me) : [];
  const known = me !== null;
  const counted = groups.flat().filter(({ href }) => navCount(href, counts)).length;

  // On a phone the links scroll: the one of the open page is brought to their middle. It moves the links alone,
  // never the page, and again when a count appears, which moves what is after it.
  useEffect(() => {
    const links = nav.current;
    const current = links?.querySelector('[aria-current="page"]');
    if (!links || !current) return;
    const [view, link] = [links.getBoundingClientRect(), current.getBoundingClientRect()];
    links.scrollLeft += link.left + link.width / 2 - (view.left + view.width / 2);
  }, [pathname, known, counted]);

  const linkTo = (item: NavItem) => {
    const current = pathname === item.href || pathname.startsWith(`${item.href}/`);
    const count = navCount(item.href, counts);
    return (
      <Link
        key={item.href}
        href={item.href}
        className={ui.navLink}
        aria-current={current ? "page" : undefined}
        aria-label={count?.spoken}
      >
        {item.label}
        {count && <span className={ui.count}>{count.shown}</span>}
      </Link>
    );
  };

  return (
    <nav ref={nav} className={ui.nav} aria-label="Dashboard">
      {groups.map((group) => (
        <div key={group[0].href} className={ui.navGroup}>
          {group.map(linkTo)}
        </div>
      ))}
    </nav>
  );
}
