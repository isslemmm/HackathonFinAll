
import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import {
  Observable,
  catchError,
  forkJoin,
  map,
  of,
  throwError
} from 'rxjs';

import { API_URL } from './config';
import {
  Dashboard,
  DraftLine,
  Transaction,
  TxType
} from './models';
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
  return {
    uid: newUid(),
    type,
    amountTnd: null,
    category: '',
    description: '',
    date: todayIso(),
    needsReview: false
  };
}

// Convertir les catégories françaises en codes backend
function toBackendCategory(category: string, type: TxType): string {
  const incomeCategories: Record<string, string> = {
    'Ventes': 'SALES',
    'Services': 'SERVICES',
    'Autre': 'OTHER_INCOME'
  };

  const expenseCategories: Record<string, string> = {
    'Achat stock': 'STOCK_PURCHASE',
    'Loyer': 'RENT',
    'Transport': 'TRANSPORT',
    'Salaires': 'SALARIES',
    'Eau / électricité': 'UTILITIES',
    'Équipement': 'EQUIPMENT',
    'Taxes et frais': 'TAXES_FEES',
    'Autre': 'OTHER_EXPENSE'
  };

  const categories =
    type === 'REVENU' ? incomeCategories : expenseCategories;

  return categories[category] ?? category;
}

// Convertir les types backend en types frontend
function toFrontendType(type: string): TxType {
  return type === 'REVENUE' || type === 'REVENU'
    ? 'REVENU'
    : 'DEPENSE';
}

// Convertir les catégories backend en libellés français
function toFrontendCategory(category: string): string {
  const categories: Record<string, string> = {
    SALES: 'Ventes',
    SERVICES: 'Services',
    OTHER_INCOME: 'Autre',
    STOCK_PURCHASE: 'Achat stock',
    RENT: 'Loyer',
    UTILITIES: 'Eau / électricité',
    TRANSPORT: 'Transport',
    SALARIES: 'Salaires',
    EQUIPMENT: 'Équipement',
    TAXES_FEES: 'Taxes et frais',
    OTHER_EXPENSE: 'Autre'
  };

  return categories[category] ?? category;
}

@Injectable({ providedIn: 'root' })
export class ApiService {
  private http = inject(HttpClient);

  // Récupérer les transactions, éventuellement filtrées par utilisateur
  getTransactions(recordedBy?: string): Observable<Transaction[]> {
    const params: Record<string, string> = recordedBy
      ? { recorded_by: recordedBy }
      : {};

    return this.http
      .get<ApiTransaction[]>(`${API_URL}/api/transactions`, { params })
      .pipe(
        map(rows =>
          rows.map(row => ({
            id: row.id,
            type: toFrontendType(row.type),
            amountMillimes: row.amountMillimes,
            category: toFrontendCategory(row.category),
            description: row.description ?? '',
            date: row.transactionDate ?? row.date ?? todayIso(),
            provenance: row.provenance ?? 'DECLAREE',
            recorded_by_name:
              row.recorded_by_name ?? row.recordedByName
          }))
        )
      );
  }

  // Récupérer les données du dashboard
  getDashboard(): Observable<Dashboard> {
    return this.http.get<Dashboard>(`${API_URL}/api/dashboard`);
  }

  // Demander à l'IA de proposer des transactions
  // Rien n'est sauvegardé à cette étape
  parse(text: string): Observable<{
    available: boolean;
    lines: DraftLine[];
  }> {
    return this.http
      .post<any>(`${API_URL}/api/transactions/parse`, { text })
      .pipe(
        map(res => {
          const raw: any[] = Array.isArray(res)
            ? res
            : (res?.lines ?? res?.transactions ?? []);

          return {
            available: true,
            lines: raw.map(r => this.toDraft(r))
          };
        }),
        catchError((e: HttpErrorResponse) =>
          e.status === 404 || e.status === 0
            ? of({ available: false, lines: [] as DraftLine[] })
            : throwError(() => e)
        )
      );
  }

  // Confirmer les transactions
  confirm(
    lines: DraftLine[],
    allowDuplicates = false
  ): Observable<unknown> {
    const txs = lines.map(line => ({
      type: line.type === 'REVENU' ? 'REVENUE' : 'EXPENSE',
      amountMillimes: tndToMillimes(line.amountTnd ?? 0),
      category: toBackendCategory(line.category.trim(), line.type),
      description: line.description.trim(),
      transactionDate: line.date
    }));

    // Essayer d'abord l'endpoint de confirmation groupée
    return this.http
      .post(`${API_URL}/api/transactions/confirm`, { lines: txs })
      .pipe(
        catchError((e: HttpErrorResponse) =>
          e.status === 404 || e.status === 405
            ? forkJoin(
                txs.map(transaction =>
                  this.http.post(`${API_URL}/api/transactions`, {
                    ...transaction,
                    allow_duplicates: allowDuplicates
                  })
                )
              )
            : throwError(() => e)
        )
      );
  }

  // Télécharger le passeport financier
  downloadPassport(): Observable<Blob> {
    return this.http.get(`${API_URL}/api/passport/pdf`, {
      responseType: 'blob'
    });
  }

  // Convertir une réponse IA en ligne modifiable
  private toDraft(r: any): DraftLine {
    const millimes =
      r.amountMillimes ??
      (r.amountTnd != null ? tndToMillimes(r.amountTnd) : null);

    return {
      uid: newUid(),
      type: toFrontendType(r.type),
      amountTnd: millimes != null ? millimes / 1000 : null,
      category: toFrontendCategory(r.category ?? ''),
      description: r.description ?? '',
      date: r.transactionDate ?? r.date ?? todayIso(),
      needsReview: !!(r.needsReview ?? r.aVerifier ?? r.flag),
      reviewReason: r.reviewReason ?? r.reason ?? undefined
    };
  }
}

// Transformer les erreurs HTTP en messages lisibles
export function errorMessage(
  e: unknown,
  fallback = 'Une erreur est survenue. Réessaie dans un instant.'
): string {
  const err = e as HttpErrorResponse;

  if (err?.status === 0) {
    return 'Impossible de joindre le serveur. Vérifie que le backend tourne sur le port 8081.';
  }

  const body = err?.error;

  if (typeof body === 'string' && body.length < 200) {
    return body;
  }

  if (body?.message && typeof body.message === 'string') {
    return body.message;
  }

  if (err?.status === 401) {
    return 'Email ou mot de passe incorrect.';
  }

  if (err?.status === 403) {
    return 'Tu n’as pas l’autorisation d’effectuer cette action.';
  }

  return fallback;
}
