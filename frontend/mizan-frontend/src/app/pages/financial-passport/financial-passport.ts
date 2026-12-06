import { DOCUMENT } from '@angular/common';
import { Component, DestroyRef, computed, effect, inject, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { finalize, Subscription } from 'rxjs';
import { AuthService } from '../../core/auth.service';
import { FinancialPassport } from '../../core/financial-passport.models';
import { FinancialPassportService, passportError, savePassportPdf } from '../../core/financial-passport.service';
import { TndPipe } from '../../shared/tnd.pipe';

export function validPassportDate(value: string): boolean {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const [year, month, day] = value.split('-').map(Number);
  const date = new Date(0);
  date.setUTCFullYear(year, month - 1, day);
  return year > 0 && date.getUTCFullYear() === year && date.getUTCMonth() === month - 1 && date.getUTCDate() === day;
}

@Component({
  selector: 'app-financial-passport',
  imports: [FormsModule, RouterLink, TndPipe],
  templateUrl: './financial-passport.html',
  styleUrl: './financial-passport.css',
})
export class FinancialPassportPage {
  private readonly api = inject(FinancialPassportService);
  private readonly auth = inject(AuthService);
  private readonly destroy = inject(DestroyRef);
  private readonly document = inject(DOCUMENT);
  private requests = new Subscription();
  private historyRequest?: Subscription;

  protected readonly periodStart = signal('');
  protected readonly periodEnd = signal('');
  protected readonly submitted = signal(false);
  protected readonly generating = signal(false);
  protected readonly generated = signal<FinancialPassport | null>(null);
  protected readonly generationError = signal('');
  protected readonly history = signal<FinancialPassport[]>([]);
  protected readonly historyLoading = signal(true);
  protected readonly historyError = signal('');
  protected readonly downloadingId = signal<number | null>(null);
  protected readonly downloadError = signal('');
  protected readonly downloadNotice = signal('');
  protected readonly startValid = computed(() => validPassportDate(this.periodStart()));
  protected readonly endValid = computed(() => validPassportDate(this.periodEnd()));
  protected readonly reversed = computed(() => this.startValid() && this.endValid() && this.periodStart() > this.periodEnd());

  constructor() {
    effect(() => {
      const merchant = this.auth.merchant();
      untracked(() => {
        this.requests.unsubscribe();
        this.requests = new Subscription();
        this.history.set([]);
        this.generated.set(null);
        this.periodStart.set('');
        this.periodEnd.set('');
        this.submitted.set(false);
        this.generationError.set('');
        this.historyError.set('');
        this.downloadError.set('');
        this.downloadNotice.set('');
        this.historyLoading.set(false);
        if (merchant) this.refreshHistory();
      });
    });
    this.destroy.onDestroy(() => this.requests.unsubscribe());
  }

  protected generate() {
    const merchant = this.auth.merchant();
    if (!merchant || this.generating()) return;
    this.submitted.set(true);
    this.generationError.set('');
    if (!this.startValid() || !this.endValid() || this.reversed()) return;
    this.generated.set(null);
    this.generating.set(true);
    this.requests.add(this.api.generate({ periodStart: this.periodStart(), periodEnd: this.periodEnd() }).pipe(
      takeUntilDestroyed(this.destroy), finalize(() => this.generating.set(false)),
    ).subscribe({
      next: passport => {
        if (this.auth.merchant() !== merchant) return;
        this.generated.set(passport);
        this.mergeHistory([passport, ...this.history()]);
        this.refreshHistory();
      },
      error: error => {
        if (this.auth.merchant() === merchant) this.generationError.set(passportError(error, 'generate'));
      },
    }));
  }

  protected refreshHistory() {
    const merchant = this.auth.merchant();
    if (!merchant) return;
    this.historyRequest?.unsubscribe();
    this.historyError.set('');
    this.historyLoading.set(true);
    this.historyRequest = this.api.history().pipe(
      takeUntilDestroyed(this.destroy), finalize(() => this.historyLoading.set(false)),
    ).subscribe({
      next: passports => {
        if (this.auth.merchant() !== merchant) return;
        const recent = this.generated();
        this.mergeHistory(recent ? [recent, ...passports] : passports);
      },
      error: error => {
        if (this.auth.merchant() === merchant) this.historyError.set(passportError(error, 'history'));
      },
    });
    this.requests.add(this.historyRequest);
  }

  protected download(passport: FinancialPassport) {
    const merchant = this.auth.merchant();
    if (!merchant || this.downloadingId() !== null) return;
    this.downloadingId.set(passport.id);
    this.downloadError.set('');
    this.downloadNotice.set('');
    this.requests.add(this.api.download(passport.id).pipe(
      takeUntilDestroyed(this.destroy), finalize(() => this.downloadingId.set(null)),
    ).subscribe({
      next: pdf => {
        if (this.auth.merchant() !== merchant) return;
        try {
          savePassportPdf(pdf, this.document);
          this.downloadNotice.set(`Le téléchargement du passeport n° ${passport.id} a démarré.`);
        } catch {
          this.downloadError.set(passportError(null, 'download'));
        }
      },
      error: error => {
        if (this.auth.merchant() === merchant) this.downloadError.set(passportError(error, 'download'));
      },
    }));
  }

  protected amount(value: number | undefined): number | null {
    return Number.isSafeInteger(value) ? value! : null;
  }

  protected count(value: number | undefined): number | string {
    return Number.isSafeInteger(value) && value! >= 0 ? value! : '—';
  }

  protected date(value: string, withTime = false): string {
    if (!validPassportDate(value.slice(0, 10))) return '—';
    // LocalDateTime has no offset. Display its wall-clock date/time as recorded in Tunis.
    const date = new Intl.DateTimeFormat('fr-TN', { day: '2-digit', month: 'short', year: 'numeric', timeZone: 'UTC' })
      .format(new Date(`${value.slice(0, 10)}T00:00:00Z`));
    return withTime && /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}/.test(value) ? `${date} · ${value.slice(11, 16)}` : date;
  }

  protected focusPeriod() {
    this.document.getElementById('passportStart')?.focus();
  }

  private mergeHistory(passports: FinancialPassport[]) {
    this.history.set([...new Map(passports.map(passport => [passport.id, passport])).values()]
      .sort((a, b) => b.generatedAt.localeCompare(a.generatedAt) || b.id - a.id));
  }
}
