import { TxType } from './models';

export const CATEGORIES = {
  REVENU: [
    { code: 'SALES', label: 'Ventes' },
    { code: 'SERVICES', label: 'Services' },
    { code: 'OTHER_INCOME', label: 'Autre revenu' },
  ],
  DEPENSE: [
    { code: 'STOCK_PURCHASE', label: 'Achats de stock' },
    { code: 'RENT', label: 'Loyer' },
    { code: 'UTILITIES', label: 'Eau / électricité' },
    { code: 'TRANSPORT', label: 'Transport' },
    { code: 'SALARIES', label: 'Salaires' },
    { code: 'EQUIPMENT', label: 'Équipement' },
    { code: 'TAXES_FEES', label: 'Taxes et frais' },
    { code: 'OTHER_EXPENSE', label: 'Autre dépense' },
  ],
} as const;

export function categoryLabel(code: string): string {
  return (Object.values(CATEGORIES).flat()).find(category => category.code === code)?.label ?? code;
}

export function validCategory(type: TxType, code: string): boolean {
  return CATEGORIES[type].some(category => category.code === code);
}
