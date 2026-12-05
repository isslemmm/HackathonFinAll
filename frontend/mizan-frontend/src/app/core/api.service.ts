import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Observable, catchError, forkJoin, map, of, throwError } from 'rxjs';
import { API_URL } from './config';
import { Dashboard, DraftLine, Transaction, TxType } from './models';
import { tndToMillimes } from './money';

let uid = 0;
export const newUid = () => ++uid;
export const todayIso = () => new Date().toISOString().slice(0, 10);

export function emptyLine(type: TxType = 'REVENU'): DraftLine {
  return { uid: newUid(), type, amountTnd: null, category: '', description: '', date: todayIso(), needsReview: false };
}

@Injectable({ providedIn: 'root' })
export class ApiService {
  private http = inject(HttpClient);

  getTransactions(): Observable<Transaction[]> {
    return this.http.get<Transaction[]>(`${API_URL}/api/transactions`);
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

  /**
   * POST /api/transactions/confirm. Tant que la route n'existe pas : repli sur POST /api/transactions ligne par ligne.
   */
  confirm(lines: DraftLine[]): Observable<unknown> {
    const txs: Transaction[] = lines.map(l => ({
      type: l.type, amountMillimes: tndToMillimes(l.amountTnd ?? 0),
      category: l.category.trim(), description: l.description.trim(), date: l.date,
    }));
    return this.http.post(`${API_URL}/api/transactions/confirm`, { lines: txs }).pipe(
      catchError((e: HttpErrorResponse) =>
        e.status === 404 || e.status === 405
          ? forkJoin(txs.map(t => this.http.post(`${API_URL}/api/transactions`, t)))
          : throwError(() => e))
    );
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
}

/** Message d'erreur lisible à partir d'une erreur HTTP. */
export function errorMessage(e: unknown, fallback = 'Une erreur est survenue. Réessaie dans un instant.'): string {
  const err = e as HttpErrorResponse;
  if (err?.status === 0) return 'Impossible de joindre le serveur. Vérifie que le backend tourne sur le port 8081.';
  const body = err?.error;
  if (typeof body === 'string' && body.length < 200) return body;
  if (body?.message && typeof body.message === 'string') return body.message;
  if (err?.status === 401) return 'Email ou mot de passe incorrect.';
  return fallback;
}
