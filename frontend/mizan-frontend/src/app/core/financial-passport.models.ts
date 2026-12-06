/** ISO LocalDate bounds, inclusive. The server derives the business from the JWT. */
export interface FinancialPassportRequest {
  periodStart: string;
  periodEnd: string;
}

export interface PassportMetricComparison {
  previousMillimes: number;
  currentMillimes: number;
  absoluteChangeMillimes: number;
  percentageChange: number | null;
  direction: 'INCREASE' | 'DECREASE' | 'UNCHANGED';
}

export interface FinancialSummary {
  businessId: number;
  periodStart: string;
  periodEnd: string;
  totalRevenueMillimes: number;
  totalExpenseMillimes: number;
  netFlowMillimes: number;
  transactionCount: number;
  revenueCount: number;
  expenseCount: number;
  revenueByCategoryMillimes: Record<string, number>;
  expenseByCategoryMillimes: Record<string, number>;
  byProvenance: Record<'DECLAREE' | 'JUSTIFIEE', {
    transactionCount: number; revenueMillimes: number; expenseMillimes: number;
  }>;
  monthlySummaries: {
    year: number; month: number; totalRevenueMillimes: number; totalExpenseMillimes: number;
    netFlowMillimes: number; transactionCount: number; revenueCount: number; expenseCount: number;
  }[];
  periodComparison: {
    previousPeriodStart: string; previousPeriodEnd: string;
    revenues: PassportMetricComparison; expenses: PassportMetricComparison; netFlow: PassportMetricComparison;
  } | null;
}

/** Generation and history DTOs have the same shape. Older stored metrics may be incomplete. */
export interface FinancialPassport {
  id: number;
  periodStart: string;
  periodEnd: string;
  /** ISO LocalDateTime, without an offset; the backend uses Africa/Tunis. */
  generatedAt: string;
  engineVersion: string;
  pdfSha256: string;
  metrics: Partial<FinancialSummary>;
  downloadUrl: string;
}

export interface PassportPdf { blob: Blob; filename: string; }
