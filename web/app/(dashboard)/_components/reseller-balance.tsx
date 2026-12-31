// The small line under a reseller's name: what they owe or have in credit (plan PI16). An API of before payments says neither.
import type { ResellerView } from "@/lib/api-types";
import { balanceOf } from "@/lib/dashboard/payments";
import { formatMoney } from "@/lib/format";
import ui from "../../ui.module.css";

export function ResellerBalance({ reseller: { owed, credit } }: { reseller: ResellerView }) {
  const balance = balanceOf(owed, credit);
  return balance && <div className={`${ui.small} ${ui.num}`}>{balance.amount > 0 ? `${balance.label} ${formatMoney(balance.amount)}` : balance.label}</div>;
}
