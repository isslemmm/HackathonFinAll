export type TxType = 'REVENU' | 'DEPENSE';
export type Provenance = 'DECLAREE' | 'JUSTIFIEE';

export interface Merchant {
  id: number;
  fullName: string;
  businessId?: number;
  businessName?: string;
  email?: string;
}

export interface RegisterPayload {
  fullName: string;
  email: string;
  password: string;
  businessName: string;
  activityType: string;
  governorate: string;
  delegation: string;
  activityStartYear: number;
}

export interface Transaction {
  id?: number;
  type: TxType;
  amountMillimes: number;
  category: string;
  description: string;
  date: string; // YYYY-MM-DD
  provenance?: Provenance; // absent = DECLAREE
}

/** Ligne proposée par l'IA (POST /api/transactions/parse) – éditable avant confirmation. */
export interface DraftLine {
  uid: number;
  type: TxType;
  amountTnd: number | null; // saisi en TND, converti en millimes à l'envoi
  category: string;
  description: string;
  date: string;
  needsReview: boolean;
  reviewReason?: string;
}

export interface Dashboard {
  totalRevenusMillimes: number;
  totalDepensesMillimes: number;
  fluxNetMillimes: number;
  /** Prévu côté back (dashboard enrichi) – optionnel pour l'instant. */
  depensesParCategorie?: { category: string; totalMillimes: number }[];
  parMois?: { month: string; revenusMillimes: number; depensesMillimes: number }[];
}
