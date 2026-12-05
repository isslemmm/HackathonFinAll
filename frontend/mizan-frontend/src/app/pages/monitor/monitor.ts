import { Component, DestroyRef, computed, effect, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { finalize, Subscription } from 'rxjs';
import { ApiService, financialError, todayIso } from '../../core/api.service';
import { AuthService } from '../../core/auth.service';
import { FinancialEvidence, GenerationSource, MonitorReport } from '../../core/models';
import { completedReportingMonth, reportingMonthLabel, validReportingMonth } from '../../core/reporting-period';
import { ReportingPeriod } from '../../shared/reporting-period';
import { TndPipe } from '../../shared/tnd.pipe';

const METRICS = [
  { code: 'revenue', label: 'Recettes enregistrées', accent: 'green' },
  { code: 'expenses', label: 'Dépenses enregistrées', accent: 'burgundy' },
  { code: 'net_flow', label: 'Flux net enregistré', accent: 'gold' },
] as const;

@Component({
  selector: 'app-monitor',
  imports: [ReportingPeriod, RouterLink, TndPipe],
  templateUrl: './monitor.html',
  styleUrl: './monitor.css',
})
export class Monitor {
  private readonly api = inject(ApiService);
  private readonly auth = inject(AuthService);
  private readonly destroy = inject(DestroyRef);
  private request?: Subscription;

  protected readonly month = signal(completedReportingMonth());
  protected readonly currentMonth = todayIso().slice(0, 7);
  protected readonly report = signal<MonitorReport | null>(null);
  protected readonly loading = signal(false);
  protected readonly error = signal('');
  protected readonly validMonth = computed(() => validReportingMonth(this.month(), this.currentMonth));
  private readonly monthlyEvidence = computed(() => new Map(this.report()?.evidence
    .filter(row => row.period.start.startsWith(`${this.month()}-`) && !row.category)
    .map(row => [row.metric, row])));
  protected readonly noRecordedEntries = computed(() => this.monthlyEvidence().get('transaction_count')?.value === 0);
  protected readonly metrics = computed(() => {
    const evidence = this.monthlyEvidence();
    return METRICS.flatMap(metric => {
      const total = evidence.get(metric.code);
      if (!this.isAmount(total)) return [];
      const change = evidence.get(`${metric.code}_change`);
      return [{
        ...metric, total: total.value, change: this.isAmount(change) ? change.value : null,
        comparedTo: change?.reference_period ? reportingMonthLabel(change.reference_period.start.slice(0, 7)) : null,
      }];
    });
  });
  protected readonly severity = { INFO: 'Information', ATTENTION: 'À surveiller', WARNING: 'À examiner' };
  protected readonly quality = { LIMITED: 'Données limitées', INSUFFICIENT: 'Données insuffisantes' };
  protected readonly source: Record<GenerationSource, string> = {
    GROQ: 'Interprétation Groq', GEMINI: 'Interprétation Gemini', DETERMINISTIC_FALLBACK: 'Analyse déterministe',
  };

  constructor() {
    effect(() => {
      this.auth.merchant();
      this.request?.unsubscribe();
      this.reset();
    });
  }

  protected selectMonth(month: string) {
    if (this.loading() || month === this.month()) return;
    this.month.set(month);
    this.reset();
  }

  protected analyze() {
    const merchant = this.auth.merchant();
    if (!merchant || !this.validMonth() || this.loading()) return;
    this.reset();
    this.loading.set(true);
    this.request = this.api.analyzeMonitor(this.month()).pipe(
      takeUntilDestroyed(this.destroy),
      finalize(() => this.loading.set(false)),
    ).subscribe({
      next: report => {
        if (this.auth.merchant() === merchant) this.report.set(report);
      },
      error: error => {
        if (this.auth.merchant() === merchant) this.error.set(financialError(error));
      },
    });
  }

  private reset() {
    this.report.set(null);
    this.error.set('');
  }

  private isAmount(row: FinancialEvidence | undefined): row is FinancialEvidence & { value: number } {
    return row?.unit === 'millimes' && typeof row.value === 'number';
  }
}
