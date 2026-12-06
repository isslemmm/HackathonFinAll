import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { map, throwError } from 'rxjs';
import { API_URL } from './config';
import { validCategory } from './categories';
import { AdvisorConversationState, AdvisorReport, AdvisorTurn, Dashboard, DraftLine, MonitorReport, Transaction, TxType } from './models';
import { tndToMillimes } from './money';

let uid = 0;
export const todayIso = () => new Intl.DateTimeFormat('sv-SE', { timeZone: 'Africa/Tunis' }).format(new Date());

export function emptyLine(type: TxType = 'REVENU'): DraftLine {
  return { uid: ++uid, type, amountTnd: '', category: '', description: '', date: todayIso() };
}

interface TransactionResponse extends Omit<Transaction, 'type' | 'date'> {
  type: 'REVENUE' | 'EXPENSE';
  transactionDate: string;
}

@Injectable({ providedIn: 'root' })
export class ApiService {
  private readonly http = inject(HttpClient);

  getTransactions() {
    return this.http.get<TransactionResponse[]>(`${API_URL}/api/transactions`).pipe(
      map(rows => rows.map(({ type, transactionDate, ...row }): Transaction => ({
        ...row, type: type === 'REVENUE' ? 'REVENU' : 'DEPENSE', date: transactionDate,
      }))),
    );
  }

  getDashboard() {
    return this.http.get<Dashboard>(`${API_URL}/api/dashboard`);
  }

  createTransaction(line: DraftLine) {
    const amountMillimes = tndToMillimes(line.amountTnd);
    if (amountMillimes === null || !validCategory(line.type, line.category) || !line.date) {
      return throwError(() => new Error('Montant, date ou catégorie invalide.'));
    }
    return this.http.post<TransactionResponse>(`${API_URL}/api/transactions`, {
      type: line.type === 'REVENU' ? 'REVENUE' : 'EXPENSE',
      amountMillimes,
      category: line.category,
      description: line.description.trim(),
      transactionDate: line.date,
    }, { timeout: 20_000 });
  }

  analyzeMonitor(month: string) {
    return this.http.post<MonitorReport>(`${API_URL}/api/ai/monitor/analyze`, { month });
  }

  askAdvisor(month: string, question: string, history: AdvisorTurn[], conversationState?: AdvisorConversationState | null) {
    return this.http.post<AdvisorReport>(`${API_URL}/api/ai/advisor/ask`, {
      month, question, history, ...(conversationState ? { conversationState } : {}),
    });
  }
}

export function errorMessage(e: unknown, fallback = 'Une erreur est survenue. Réessaie dans un instant.'): string {
  if (!(e instanceof HttpErrorResponse)) return fallback;
  if (e.status === 0) return 'Impossible de joindre MIZAN. Vérifie la connexion au serveur.';
  if (e.status === 401) return 'Email ou mot de passe incorrect, ou session expirée.';
  if (e.status === 409) return 'Cette adresse email est déjà utilisée.';
  if (e.status === 502 || e.status === 503 || e.status === 504) return 'Le service est temporairement indisponible.';
  if (typeof e.error === 'string' && e.error.length < 200 && !e.error.trimStart().startsWith('<')) return e.error;
  if (e.status === 400 || e.status === 422) return 'Vérifie les informations saisies.';
  return fallback;
}


export function financialError(error: unknown): string {
  if (error instanceof HttpErrorResponse) {
    if (error.status === 401) return 'Ta session a expiré. Reconnecte-toi pour continuer.';
    if (error.status === 403) return 'Tu n’as pas accès à cette analyse.';
    if (error.status === 400 || error.status === 422) return 'Vérifie le mois, la question ou les données demandées.';
    if (error.status === 502 || error.status === 503 || error.status === 504) {
      return 'Le service d’analyse est temporairement indisponible. Réessaie dans un instant.';
    }
    if (error.status === 0) return 'Impossible de joindre MIZAN. Vérifie la connexion au serveur.';
  }
  return 'Impossible de terminer la demande. Réessaie dans un instant.';
}
