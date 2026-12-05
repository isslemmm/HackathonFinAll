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
  id: number;
  type: TxType;
  amountMillimes: number;
  category: string;
  description: string | null;
  date: string; // YYYY-MM-DD
  provenance: Provenance;
}

/** Ligne saisie et modifiable avant confirmation. */
export interface DraftLine {
  uid: number;
  type: TxType;
  amountTnd: string; // saisi en TND, converti en millimes à l'envoi
  category: string;
  description: string;
  date: string;
}

export interface Dashboard {
  totalRevenusMillimes: number;
  totalDepensesMillimes: number;
  fluxNetMillimes: number;
  /** Prévu côté back (dashboard enrichi) – optionnel pour l'instant. */
  depensesParCategorie?: { category: string; totalMillimes: number }[];
  parMois?: { month: string; revenusMillimes: number; depensesMillimes: number }[];
}


export type GenerationSource = 'GROQ' | 'GEMINI' | 'DETERMINISTIC_FALLBACK';

export interface FinancialInsight {
  insight_id: string;
  title: string;
  diagnosis: string;
  generation_source: GenerationSource;
  recommended_actions: { text: string }[];
}

export interface MonitorReport {
  summary: string;
  insights: FinancialInsight[];
  limitations: string[];
}

export interface AdvisorReport {
  answer: string;
  follow_up_question: string | null;
  recommended_actions: { text: string }[];
  generation_source: GenerationSource;
  interpretation_status: 'NOT_REQUESTED' | 'ACCEPTED' | 'FALLBACK';
  scenario: { kind: 'SCENARIO'; calculation_source: 'DETERMINISTIC' } | null;
}

export interface AdvisorTurn {
  role: 'merchant' | 'advisor';
  text: string;
}
