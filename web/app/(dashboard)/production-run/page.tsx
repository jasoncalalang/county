"use client";
// 6.5 Production run: what the kitchen makes for one delivery date, from confirmed orders.
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useCallback } from "react";
import type { OrderCountsView, ProductionRecordRowView, ProductionRunView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { loadCounts } from "@/lib/dashboard/counts";
import { confirmedFooter, runRowKey } from "@/lib/dashboard/orders";
import { listPath } from "@/lib/dashboard/paging";
import { beforeRuns, canBeMade, madeText, printedDay } from "@/lib/dashboard/production";
import { chooseFirst, stockText } from "@/lib/dashboard/recipes";
import { useLoad } from "@/lib/dashboard/use-load";
import { useRows } from "@/lib/dashboard/use-rows";
import { formatLongDate, formatShortDate } from "@/lib/format";
import { lineName } from "@/lib/items";
import { DatePicker } from "../_components/date-picker";
import { IngredientsNeeded } from "../_components/ingredients-needed";
import { MadeDialog, MadeOtherDialog, type ToMake } from "../_components/made-dialog";
import { MadeList } from "../_components/made-list";
import { MadeRun } from "../_components/made-run";
import { Placeholder, useShell } from "../_components/shell";
import { useAsked } from "../_components/use-asked";
import { useBranchCalendar } from "../_components/use-branch-calendar";
import { useBranchFilter } from "../_components/use-branch-filter";
import { useDeliveryDate } from "../_components/use-delivery-date";
import ui from "../../ui.module.css";

type DayLine = ProductionRunView["lines"][number];

/** What there is of it already, under what is to be made: it may be promised to another date, so it is not taken off. */
function OnHand({ of }: { of: DayLine }) {
  const text = stockText(of);
  return text && <div className={ui.small}>{text}</div>;
}

/** What was made of it for this day. */
function Made({ of }: { of: DayLine }) {
  const text = madeText(of);
  return text && <div className={ui.small}>{text}</div>;
}

/** Under its name, which is in view on a phone whatever the row holds. */
function RecordMade({ line, date, onAsk }: { line: DayLine; date: string; onAsk: (toMake: ToMake) => void }) {
  const { productId, variantId, productName, variantLabel } = line;
  if (!canBeMade(line) || variantId === undefined) return null;
  const name = lineName(productName, variantLabel);
  return (
    <div className={ui.noPrint}>
      <button type="button" className={ui.textButton} aria-label={`Made, ${name}`} onClick={() => onAsk({ productId, variantId, name, forDate: date })}>
        Made
      </button>
    </div>
  );
}

/** The day, or one run when the address names it. */
export default function ProductionRunPage() {
  const made = useSearchParams().get("made");
  return made === null ? <Day /> : <MadeRun asked={made} />;
}

function Day() {
  const api = useApi();
  const { branches, business, toast } = useShell();
  const { chosen, select } = useBranchFilter();
  const branchId = chosen?.id;
  const calendar = useBranchCalendar(chosen);
  const [date, setDate] = useDeliveryDate(calendar, branchId);

  const fetchRun = useCallback(async () => {
    const [run, counts] = await Promise.all([
      api.get<ProductionRunView>(listPath("/production-run", { date, branchId })),
      // The counts are of every branch's orders: under one branch's day they would say too much.
      branchId === undefined ? loadCounts<OrderCountsView>(api.get, "/orders/counts", { date }) : null,
    ]);
    return { run, counts, branchId };
  }, [api, date, branchId]);
  const { data: loaded, reload } = useLoad(fetchRun, {
    enabled: Boolean(date) && api.ready,
    onError: () => toast("Could not load the production run, try again", "error"),
  });
  const runs = useRows<ProductionRecordRowView>(api.get, "/production-runs", { branchId }, {
    enabled: api.ready,
    onError: (error) => !beforeRuns(error) && toast("Could not load what was made, try again", "error"),
  });
  const readAgain = () => {
    reload();
    runs.reload();
  };
  const row = useAsked<ToMake>(readAgain);
  const other = useAsked<true>(readAgain);
  // The day read before another branch was chosen is not that branch's.
  const run = loaded && loaded.branchId === branchId ? loaded.run : null;
  const askBranch = chooseFirst(branches, chosen);
  const footer = confirmedFooter(loaded?.counts ?? null);
  const unconfirmed = run?.unconfirmedCount ?? 0;

  return (
    <>
      <p className={ui.printHeader}>
        {printedDay(business.name, date && formatLongDate(date), chosen)}
      </p>
      <div className={`${ui.pageHeader} ${ui.noPrint}`}>
        <h1 className={ui.title}>Production run</h1>
        <button type="button" className={ui.secondary} onClick={() => window.print()}>
          Print
        </button>
      </div>
      <div className={`${ui.controls} ${ui.noPrint}`}>
        {select}
        {date && <DatePicker date={date} deliveryDays={calendar.deliveryDays} onChange={setDate} />}
      </div>

      {!run || run.date !== date ? (
        <Placeholder />
      ) : (
        <>
          {unconfirmed > 0 && (
            <p className={`${ui.notice} ${ui.noPrint}`}>
              <Link href={`/orders?date=${date}&status=placed`}>
                {unconfirmed} {unconfirmed === 1 ? "order is" : "orders are"} not yet confirmed and{" "}
                {unconfirmed === 1 ? "is" : "are"} not included.
              </Link>
            </p>
          )}
          {askBranch && run.lines.length > 0 && <p className={`${ui.small} ${ui.noPrint}`}>{askBranch}</p>}
          {run.lines.length === 0 ? (
            <div className={ui.empty}>
              <h2 className={ui.heading}>Nothing to make for {formatShortDate(run.date)}</h2>
              <p>Confirm orders to see them here.</p>
              <Link href={`/orders?date=${run.date}`} className={`${ui.primary} ${ui.noPrint}`}>
                Go to orders
              </Link>
            </div>
          ) : (
            <>
              <div className={ui.tableScroll}>
                <table className={ui.table}>
                  <thead>
                    <tr>
                      <th scope="col">Product</th>
                      <th scope="col">Unit</th>
                      <th scope="col" className={ui.right}>
                        Quantity
                      </th>
                      <th scope="col" className={ui.right}>
                        Orders
                      </th>
                    </tr>
                  </thead>
                  <tbody>
                    {run.lines.map((line, position) => (
                      <tr key={runRowKey(line, position)}>
                        <td>
                          {lineName(line.productName, line.variantLabel)}
                          {chosen?.active !== false && <RecordMade line={line} date={run.date} onAsk={row.ask} />}
                        </td>
                        <td>{line.unit}</td>
                        <td className={ui.right}>
                          {line.quantity} <OnHand of={line} />
                          <Made of={line} />
                        </td>
                        <td className={ui.right}>{line.orderCount}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
              <IngredientsNeeded run={run} everyBranch={askBranch !== null} />
              {footer && <p className={`${ui.small} ${ui.freshness}`}>{footer}</p>}
            </>
          )}
          <MadeList runs={runs} onOther={() => other.ask(true)} />
        </>
      )}
      <MadeDialog on={chosen} toMake={row.asked} onClose={row.done} />
      <MadeOtherDialog on={chosen} open={other.asked !== null} onClose={other.done} />
    </>
  );
}
