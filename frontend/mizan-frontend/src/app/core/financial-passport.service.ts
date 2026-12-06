import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { map, throwError } from 'rxjs';
import { API_URL } from './config';
import { FinancialPassport, FinancialPassportRequest, PassportPdf } from './financial-passport.models';

const ENDPOINT = `${API_URL}/api/financial-passports`;

@Injectable({ providedIn: 'root' })
export class FinancialPassportService {
  private readonly http = inject(HttpClient);

  history() { return this.http.get<FinancialPassport[]>(ENDPOINT); }

  generate(period: FinancialPassportRequest) {
    // Send only the two fields accepted by FinancialPassportGenerationRequest.
    return this.http.post<FinancialPassport>(ENDPOINT, {
      periodStart: period.periodStart, periodEnd: period.periodEnd,
    });
  }

  download(id: number) {
    if (!Number.isSafeInteger(id) || id <= 0) return throwError(() => new Error('Invalid passport identifier'));
    // Construct the known same-origin API route; never follow arbitrary response URLs.
    return this.http.get(`${ENDPOINT}/${id}/pdf`, { responseType: 'blob', observe: 'response' }).pipe(
      map(response => {
        const type = response.headers.get('Content-Type')?.split(';')[0].trim().toLowerCase();
        if (!response.body?.size || type !== 'application/pdf') throw new Error('Invalid PDF response');
        return {
          blob: response.body,
          filename: passportFilename(response.headers.get('Content-Disposition'), id),
        } satisfies PassportPdf;
      }),
    );
  }
}

export function passportFilename(disposition: string | null, id: number): string {
  const fallback = `MIZAN-Financial-Passport-${id}.pdf`;
  if (!disposition) return fallback;
  const encoded = disposition.match(/filename\*\s*=\s*UTF-8''([^;]+)/i)?.[1];
  let candidate: string | undefined;
  if (encoded) {
    try { candidate = decodeURIComponent(encoded.trim()); } catch { /* Fall back to the plain name. */ }
  }
  candidate ??= disposition.match(/filename\s*=\s*(?:"([^"]*)"|([^;]*))/i)?.slice(1).find(Boolean)?.trim();
  if (!candidate || !/\.pdf$/i.test(candidate)) return fallback;
  const basename = candidate.split(/[/\\]/).pop()!.replace(/[\u0000-\u001f\u007f<>:"|?*]/g, '-').replace(/^\.+/, '').trim();
  return basename.length > 4 ? `${basename.slice(0, -4).slice(0, 140)}.pdf` : fallback;
}

export function savePassportPdf(pdf: PassportPdf, document: Document): void {
  const url = URL.createObjectURL(pdf.blob);
  const anchor = document.createElement('a');
  try {
    anchor.href = url;
    anchor.download = pdf.filename;
    anchor.hidden = true;
    document.body.appendChild(anchor);
    anchor.click();
  } finally {
    anchor.remove();
    // Give the browser time to consume the Blob before releasing it, even after navigation.
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }
}

export function passportError(error: unknown, action: 'generate' | 'history' | 'download'): string {
  if (error instanceof HttpErrorResponse) {
    if (error.status === 401) return 'Ta session a expiré. Reconnecte-toi pour continuer.';
    if (error.status === 403) return 'Tu n’as pas accès à ce passeport financier.';
    if (error.status === 404) return action === 'download'
      ? 'Ce passeport n’est pas disponible.'
      : 'Le service de passeports financiers est indisponible pour le moment.';
    if (error.status === 400 || error.status === 422) return 'Vérifie les dates de la période demandée.';
    if (error.status === 503 && action === 'generate') return 'Le service de génération PDF est temporairement indisponible.';
    if ([502, 503, 504].includes(error.status)) return 'Le service est temporairement indisponible. Réessaie dans un instant.';
    if (error.status === 0) return 'Impossible de joindre MIZAN. Vérifie la connexion au serveur.';
  }
  return action === 'generate' ? 'Impossible de générer le passeport. Réessaie dans un instant.'
    : action === 'history' ? 'Impossible de charger l’historique des passeports. Réessaie dans un instant.'
    : 'Impossible de télécharger le PDF. Réessaie dans un instant.';
}
