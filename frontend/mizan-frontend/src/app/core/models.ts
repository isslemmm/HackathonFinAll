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

export interface FinancialPeriod {
  start: string;
  end: string;
  cadence: 'week' | 'month' | 'custom';
}

export interface FinancialEvidence {
  evidence_id: string;
  metric: string;
  period: FinancialPeriod;
  reference_period: FinancialPeriod | null;
  category: string | null;
  value: number | string;
  unit: 'millimes' | 'percent' | 'count' | 'days' | 'ratio';
}

export interface FinancialStatement {
  kind: 'OBSERVED_FACT' | 'USER_ASSUMPTION' | 'SIMULATED_RESULT' | 'USER_DECLARATION'
    | 'POSSIBLE_HYPOTHESIS' | 'MISSING_INFORMATION' | 'RECOMMENDED_ACTION';
  text: string;
  evidence_refs: string[];
}

export interface FinancialInsight {
  insight_id: string;
  title: string;
  diagnosis: string;
  severity: 'INFO' | 'ATTENTION' | 'WARNING';
  evidence_quality: 'SUFFICIENT' | 'LIMITED' | 'INSUFFICIENT';
  observed_facts: FinancialStatement[];
  hypotheses: FinancialStatement[];
  missing_information: FinancialStatement[];
  recommended_actions: FinancialStatement[];
  clarifying_question: string | null;
  generation_source: GenerationSource;
}

export interface MonitorReport {
  summary: string;
  insights: FinancialInsight[];
  evidence: FinancialEvidence[];
  limitations: string[];
}

export interface AdvisorReport {
  answer: string;
  follow_up_question: string | null;
  observed_facts: FinancialStatement[];
  user_assumptions: FinancialStatement[];
  simulated_results: FinancialStatement[];
  recommended_actions: FinancialStatement[];
  limitations: string[];
  generation_source: GenerationSource;
  interpretation_status: 'NOT_REQUESTED' | 'ACCEPTED' | 'FALLBACK';
  scenario: { kind: 'SCENARIO'; calculation_source: 'DETERMINISTIC' } | null;
  conversation_state?: AdvisorConversationState | null;
}

export type AdvisorFactKey = 'expected_receipts' | 'expected_payments' | 'available_cash' | 'debt_balance'
  | 'monthly_repayment' | 'fixed_charges' | 'stock_purchase' | 'customer_delay_days';

export interface AdvisorConversationState {
  baseline_start: string;
  baseline_end: string;
  topic: 'cashflow' | 'debt' | 'inventory' | 'bank_balance' | 'overview' | 'expenses' | 'revenue' | 'documentation' | 'clarify' | 'general';
  focus: AdvisorFactKey | 'revenue' | 'expenses' | null;
  awaiting: 'expected_flows' | 'available_cash' | 'has_debt' | 'repayment_schedule' | 'stock_cost' | 'horizon' | 'clarify' | null;
  notes: ('supplier_advance' | 'uncertain_receipts' | 'declared_debt_exists')[];
  forecast_horizon?: 'this_week' | 'next_week' | 'monthly' | 'one_time' | 'unspecified';
  facts: {
    key: AdvisorFactKey; value: number | null; provenance: 'USER_ASSUMPTION' | 'UNKNOWN';
    horizon: 'this_week' | 'next_week' | 'monthly' | 'one_time' | 'unspecified';
    timing: 'monday' | 'tuesday' | 'wednesday' | 'thursday' | 'friday' | 'saturday' | 'sunday' | 'unknown';
    source_text: string; declared_on: string;
  }[];
}

export interface AdvisorTurn {
  role: 'merchant' | 'advisor';
  text: string;
}
