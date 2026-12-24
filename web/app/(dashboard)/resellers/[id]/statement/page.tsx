"use client";
// A reseller's statement of account (plan PI8): the delivered orders of a period of delivery dates
// and their totals, a page the owner prints. The owner's page: staff see why not, and the page asks
// the API for nothing. Its address holds the reseller's id and the two dates only.
import Link from "next/link";
import { useParams } from "next/navigation";
import { useCallback, useState, type FormEvent } from "react";
import type { StatementView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { defaultPeriod, readPeriod, type PeriodErrors } from "@/lib/dashboard/reports";
import { NOT_FOR_INPUT_TAX, STATEMENT_TITLE, statementFailure, statementPath } from "@/lib/dashboard/statement";
import { useLoad } from "@/lib/dashboard/use-load";
import { formatLongDate, formatMobile, formatMoney, manilaClock, manilaDate } from "@/lib/format";
import { OwnerOnly } from "../../../_components/owner-only";
import { PeriodFields } from "../../../_components/period-fields";
import { Placeholder, useShell } from "../../../_components/shell";
import ui from "../../../../ui.module.css";

export default function StatementPage() {
  return (
    <OwnerOnly>
      <Statement />
    </OwnerOnly>
  );
}

function Statement() {
  const { id } = useParams<{ id: string }>();
  const api = useApi();
  const { business, toast } = useShell();
  const [typed, setTyped] = useState(() => defaultPeriod(new Date()));
  const [shown, setShown] = useState(typed);
  const [errors, setErrors] = useState<PeriodErrors>({});

  const fetchStatement = useCallback(() => api.get<StatementView>(statementPath(id, shown)), [api, id, shown]);
  const { data: statement } = useLoad(fetchStatement, {
    enabled: api.ready,
    onError: (error) => {
      const message = statementFailure(error);
      if (message) toast(message, "error");
    },
  });

  const show = (event: FormEvent) => {
    event.preventDefault();
    const read = readPeriod(typed.from, typed.to);
    setErrors(read.errors);
    if (Object.keys(read.errors).length === 0) setShown(read.period);
  };

  return (
    <>
      <Link href="/resellers" className={`${ui.back} ${ui.noPrint}`}>
        ← Resellers
      </Link>
      <div className={ui.pageHeader}>
        <h1 className={ui.title}>{STATEMENT_TITLE}</h1>
        <button type="button" className={`${ui.secondary} ${ui.noPrint}`} onClick={() => window.print()}>
          Print
        </button>
      </div>
      <form className={ui.noPrint} onSubmit={show} noValidate>
        <PeriodFields period={typed} errors={errors} onChange={setTyped}>
          <button type="submit" className={ui.primary} style={{ marginBottom: 16 }}>
            Show
          </button>
        </PeriodFields>
      </form>

      {statement ? <StatementOfAccount business={business.name} statement={statement} /> : <Placeholder />}
    </>
  );
}

const made = (iso: string) => `${formatLongDate(manilaDate(new Date(iso)))}, ${manilaClock(iso)}`;

function StatementOfAccount({ business, statement }: { business: string; statement: StatementView }) {
  return (
    <>
      <dl className={ui.facts} style={{ marginBottom: 16 }}>
        <Fact term="Business">{business}</Fact>
        <Fact term="Reseller">{statement.resellerName}</Fact>
        <Fact term="Mobile">{formatMobile(statement.resellerMobile)}</Fact>
        <Fact term="Period">
          {formatLongDate(statement.from)} to {formatLongDate(statement.to)}
        </Fact>
        <Fact term="Made">{made(statement.generatedAt)}</Fact>
      </dl>

      {statement.orders.length === 0 ? (
        <p className={ui.muted}>No delivered orders in this period.</p>
      ) : (
        <div className={ui.tableScroll}>
          <table className={ui.table}>
            <thead>
              <tr>
                <th scope="col">Delivery date</th>
                <th scope="col">Order</th>
                <th scope="col" className={ui.right}>
                  Total
                </th>
                <th scope="col">Paid</th>
              </tr>
            </thead>
            <tbody>
              {statement.orders.map((order) => (
                <tr key={order.id}>
                  <td>{formatLongDate(order.deliveryDate)}</td>
                  <td>#{order.number}</td>
                  <td className={ui.right}>{formatMoney(order.total)}</td>
                  <td>{order.paid ? "Paid" : "Unpaid"}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      <dl className={ui.facts} style={{ margin: "16px 0" }}>
        <Fact term="Delivered">{formatMoney(statement.delivered)}</Fact>
        <Fact term="Paid">{formatMoney(statement.paid)}</Fact>
        <Fact term="Unpaid">{formatMoney(statement.unpaid)}</Fact>
      </dl>
      <p>
        <strong>{NOT_FOR_INPUT_TAX}</strong>
      </p>
    </>
  );
}

function Fact({ term, children }: { term: string; children: React.ReactNode }) {
  return (
    <div>
      <dt>{term}</dt>
      <dd>{children}</dd>
    </div>
  );
}
