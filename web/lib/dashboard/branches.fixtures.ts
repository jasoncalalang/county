import type { BranchView } from "../api-types";

// The branches the unit tests of the dashboard share (plan PI15 B).

export const MAIN: BranchView = { id: 3, name: "Main", cutoff: "16:00:00", deliveryDays: [1, 2, 3, 4, 5], active: true, first: true };
export const CEBU: BranchView = { id: 4, name: "Cebu", cutoff: "10:00:00", deliveryDays: [6, 7], active: true, first: false };
export const CLOSED: BranchView = { ...CEBU, id: 5, name: "Davao", active: false };
