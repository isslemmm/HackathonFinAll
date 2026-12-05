import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Observable, catchError, forkJoin, map, of, throwError } from 'rxjs';
import { API_URL } from './config';
import { Dashboard, DraftLine, Transaction, TxType } from './models';
import { tndToMillimes } from './money';

let uid = 0;
export const newUid = () => ++uid;
export const todayIso = () => new Date().toISOString().slice(0, 10);

type ApiTransaction = Omit<Transaction, 'type' | 'date'> & {
  type: string;
  date?: string;
  transactionDate?: string;
  recorded_by_name?: string;
  recordedByName?: string;
};

export function emptyLine(type: TxType = 'REVENU'): DraftLine {
  return { uid: newUid(), type, amountTnd: null, category: '', description: '', date: todayIso(), needsReview: false };
}

@Injectable({ providedIn: 'root' })
export class ApiService {
  private http = inject(HttpClient);

  getTransactions(recordedBy?: string): Observable<Transaction[]> {
    const params: Record<string, string> = recordedBy ? { recorded_by: recordedBy } : {};
    return this.http.get<ApiTransaction[]>(`${API_URL}/api/transactions`, { params }).pipe(
      map(rows => rows.map(row => ({
        id: row.id,
        type: row.type === 'REVENUE' || row.type === 'REVENU' ? 'REVENU' : 'DEPENSE',
        amountMillimes: row.amountMillimes,
        category: row.category,
        description: row.description ?? '',
        date: row.date ?? row.transactionDate ?? '',
        provenance: row.provenance,
        recorded_by_name: row.recorded_by_name ?? row.recordedByName,
      })))
    );
  }

  getDashboard(): Observable<Dashboard> {
    return this.http.get<Dashboard>(`${API_URL}/api/dashboard`);
  }

  /**
   * POST /api/transactions/parse – l'IA propose, RIEN n'est sauvegardé.
   * `available:false` quand la route n'existe pas encore (404/0) -> saisie manuelle.
   * Hypothèse de format (à confirmer avec isslemmm) :
   *   { lines: [{ type, amountMillimes, category, description, date, needsReview, reviewReason }] }  ou  tableau direct.
   */
  parse(text: string): Observable<{ available: boolean; lines: DraftLine[] }> {
    return this.http.post<any>(`${API_URL}/api/transactions/parse`, { text }).pipe(
      map(res => {
        const raw: any[] = Array.isArray(res) ? res : (res?.lines ?? res?.transactions ?? []);
        return { available: true, lines: raw.map(r => this.toDraft(r)) };
      }),
      catchError((e: HttpErrorResponse) =>
        e.status === 404 || e.status === 0 ? of({ available: false, lines: [] as DraftLine[] }) : throwError(() => e))
    );
  }

  /** Le backend actuel expose l'enregistrement ligne par ligne, pas /confirm. */
  confirm(lines: DraftLine[], allowDuplicates = false): Observable<unknown> {
    const txs: Transaction[] = lines.map(l => ({
      type: l.type, amountMillimes: tndToMillimes(l.amountTnd ?? 0),
      category: this.toBackendCategory(l.type, l.category),
      description: l.description.trim(), date: l.date,
    }));
    return forkJoin(txs.map(t => this.http.post(`${API_URL}/api/transactions`, { ...t, allow_duplicates: allowDuplicates })));
  }

  downloadPassport(): Observable<Blob> {
    return this.http.get(`${API_URL}/api/passport/pdf`, { responseType: 'blob' });
  }

  private toDraft(r: any): DraftLine {
    const millimes = r.amountMillimes ?? (r.amountTnd != null ? tndToMillimes(r.amountTnd) : null);
    return {
      uid: newUid(),
      type: r.type === 'DEPENSE' ? 'DEPENSE' : 'REVENU',
      amountTnd: millimes != null ? millimes / 1000 : null,
      category: r.category ?? '',
      description: r.description ?? '',
      date: r.date ?? todayIso(),
      needsReview: !!(r.needsReview ?? r.aVerifier ?? r.flag),
      reviewReason: r.reviewReason ?? r.reason ?? undefined,
    };
  }

  private toBackendCategory(type: TxType, value: string): string {
    const normalized = value.normalize('NFD').replace(/[\u0300-\u036f]/g, '')
      .trim().toLowerCase().replace(/[^a-z0-9]+/g, '_').replace(/^_+|_+$/g, '');
    const common: Record<string, string> = {
      transport: 'TRANSPORT', rent: 'RENT', utilities: 'UTILITIES', salaries: 'SALARIES',
      equipment: 'EQUIPMENT', taxes_fees: 'TAXES_FEES', stock_purchase: 'STOCK_PURCHASE',
      sales: 'SALES', services: 'SERVICES', other_income: 'OTHER_INCOME', other_expense: 'OTHER_EXPENSE',
    };
    if (common[normalized]) return common[normalized];

    if (type === 'REVENU') {
      const income: Record<string, string> = {
        ventes: 'SALES', service: 'SERVICES', autre: 'OTHER_INCOME', autre_revenu: 'OTHER_INCOME',
      };
      return income[normalized] ?? normalized.toUpperCase();
    }

    const expenses: Record<string, string> = {
      achat_stock: 'STOCK_PURCHASE', loyer: 'RENT', eau_electricite: 'UTILITIES',
      salaires: 'SALARIES', equipement: 'EQUIPMENT', taxes_et_frais: 'TAXES_FEES',
      autre: 'OTHER_EXPENSE', autre_depense: 'OTHER_EXPENSE',
    };
    return expenses[normalized] ?? normalized.toUpperCase();
  }
}

/** Message d'erreur lisible à partir d'une erreur HTTP. */
export function errorMessage(e: unknown, fallback = 'Une erreur est survenue. Réessaie dans un instant.'): string {
  const err = e as HttpErrorResponse;
  if (err?.status === 0) return 'Impossible de joindre le serveur. Assure-toi que le backend tourne sur le port 8081.';
  const body = err?.error;
  if (typeof body === 'string' && body.length < 200) return body;
  if (body?.message && typeof body.message === 'string') return body.message;
  if (err?.status === 401) return 'Email ou mot de passe incorrect.';
  if (err?.status === 403) return 'Tu n’as pas l’autorisation d’effectuer cette action.';
  return fallback;
}
