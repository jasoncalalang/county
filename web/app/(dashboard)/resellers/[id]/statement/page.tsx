"use client";
// A reseller's statement of account (plan PI8): the delivered orders of a period of delivery dates
// and their totals, with the payments of the same days and what is owed now (plan PI16), a page the owner prints. The owner's page: staff see why not, and the page asks
// the API for nothing. Its address holds the reseller's id and the two dates only.
import Link from "next/link";
import { useParams } from "next/navigation";
import { useCallback, useId, useState, type FormEvent } from "react";
import type { StatementView } from "@/lib/api-types";
import { useApi } from "@/lib/dashboard/api";
import { defaultPeriod, readPeriod, type PeriodErrors } from "@/lib/dashboard/reports";
import { NOT_FOR_INPUT_TAX, STATEMENT_TITLE, statementFailure, statementNow, statementPath, statementPayments, statementRows } from "@/lib/dashboard/statement";
import { useLoad } from "@/lib/dashboard/use-load";
import { formatLongDate, formatLongDateTime, formatMobile, formatMoney } from "@/lib/format";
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
          <button type="submit" className={ui.primary} style={{ marginTop: 20 }}>
            Show
          </button>
        </PeriodFields>
      </form>

      {statement ? <StatementOfAccount business={business.name} statement={statement} /> : <Placeholder />}
    </>
  );
}

function StatementOfAccount({ business, statement }: { business: string; statement: StatementView }) {
  const payments = statementPayments(statement);
  return (
    <>
      <dl className={ui.facts} style={{ marginBottom: 16 }}>
        <Fact term="Business">{business}</Fact>
        <Fact term="Reseller">{statement.resellerName}</Fact>
        <Fact term="Mobile">{formatMobile(statement.resellerMobile)}</Fact>
        <Fact term="Period">
          {formatLongDate(statement.from)} to {formatLongDate(statement.to)}
        </Fact>
        <Fact term="Made">{formatLongDateTime(statement.generatedAt)}</Fact>
      </dl>

      <Section title="Delivered orders" columns={["Delivery date", "Order", "Total", "Paid", "Left"]} amounts={3} none="No delivered orders in this period.">
        {statementRows(statement).map(({ id, number, deliveryDate, total, paid, left }) => (
          <tr key={id}>
            <td>{deliveryDate}</td>
            <td>#{number}</td>
            <td className={ui.right}>{total}</td>
            <td className={ui.right}>{paid}</td>
            <td className={ui.right}>{left}</td>
          </tr>
        ))}
      </Section>
      {payments && (
        <Section title="Payments in this period" columns={["Paid on", "Paid by", "Reference", "Amount"]} amounts={1} none="No payments in this period.">
          {payments.map(({ day, method, reference, amount }, i) => (
            <tr key={i}>
              <td>{day}</td>
              <td>{method}</td>
              <td className={ui.note}>{reference}</td>
              <td className={ui.right}>{amount}</td>
            </tr>
          ))}
        </Section>
      )}

      <dl className={ui.facts} style={{ margin: "16px 0" }}>
        <Fact term="Delivered">{formatMoney(statement.delivered)}</Fact>
        <Fact term="Paid">{formatMoney(statement.paid)}</Fact>
        <Fact term="Unpaid">{formatMoney(statement.unpaid)}</Fact>
        {statementNow(statement).map(({ term, text }) => (
          <Fact key={term} term={term}>
            {text}
          </Fact>
        ))}
      </dl>
      <p>
        <strong>{NOT_FOR_INPUT_TAX}</strong>
      </p>
    </>
  );
}

/** A table of the statement under its name, or what is said when it has no rows. The last `amounts` columns are money. */
function Section({ title, columns, amounts, none, children }: { title: string; columns: string[]; amounts: number; none: string; children: React.ReactNode[] }) {
  const heading = useId();
  return (
    <section style={{ marginTop: 16 }}>
      <h2 id={heading} className={ui.heading}>
        {title}
      </h2>
      {children.length === 0 ? (
        <p className={ui.muted}>{none}</p>
      ) : (
        <div className={ui.tableScroll}>
          <table className={ui.table} aria-labelledby={heading}>
            <thead>
              <tr>
                {columns.map((column, i) => (
                  <th key={column} scope="col" className={i < columns.length - amounts ? undefined : ui.right}>
                    {column}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>{children}</tbody>
          </table>
        </div>
      )}
    </section>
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
