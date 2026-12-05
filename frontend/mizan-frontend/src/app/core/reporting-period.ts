import { todayIso } from './api.service';

export function completedReportingMonth(today = todayIso()): string {
  const [year, month] = today.split('-').map(Number);
  return month === 1 ? `${year - 1}-12` : `${year}-${String(month - 1).padStart(2, '0')}`;
}

export function validReportingMonth(month: string, currentMonth: string): boolean {
  return /^\d{4}-(0[1-9]|1[0-2])$/.test(month) && month >= '1900-01' && month <= currentMonth;
}

export function reportingMonthLabel(month: string): string {
  return new Intl.DateTimeFormat('fr-TN', { month: 'long', year: 'numeric', timeZone: 'UTC' })
    .format(new Date(`${month}-01T00:00:00Z`));
}
