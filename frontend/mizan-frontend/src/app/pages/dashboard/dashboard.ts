import { Component, computed, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { finalize, forkJoin } from 'rxjs';
import { RouterLink } from '@angular/router';
import { ApiService, errorMessage, todayIso } from '../../core/api.service';
import { AdvisorReport, AdvisorTurn, Dashboard, MonitorReport, Transaction } from '../../core/models';
import { TndPipe } from '../../shared/tnd.pipe';
import { formatTnd } from '../../core/money';
import { categoryLabel } from '../../core/categories';

interface Bar { label: string; revenus: number; depenses: number; }
interface Cat { category: string; total: number; pct: number; }

const MONTHS = ['janv.', 'févr.', 'mars', 'avr.', 'mai', 'juin', 'juil.', 'août', 'sept.', 'oct.', 'nov.', 'déc.'];

@Component({ selector: 'app-dashboard', imports: [TndPipe, RouterLink, FormsModule], templateUrl: './dashboard.html', styleUrl: './dashboard.css' })
export class DashboardPage {
  private api = inject(ApiService);
  readonly bienvenue = input<string>();

  data = signal<Dashboard | null>(null);
  txs = signal<Transaction[]>([]);
  loading = signal(true);
  error = signal('');
  readonly currentMonth = todayIso().slice(0, 7);
  readonly analysisMonth = signal(this.currentMonth);
  readonly question = signal('');
  readonly monitor = signal<MonitorReport | null>(null);
  readonly advisor = signal<AdvisorReport | null>(null);
  readonly monitorError = signal('');
  readonly advisorError = signal('');
  readonly monitorLoading = signal(false);
  readonly advisorLoading = signal(false);
  readonly analysisBusy = computed(() => this.monitorLoading() || this.advisorLoading());
  private history: AdvisorTurn[] = [];
  readonly categoryLabel = categoryLabel;
  readonly fmt = formatTnd;

  constructor() {
    forkJoin({ d: this.api.getDashboard(), t: this.api.getTransactions() }).subscribe({
      next: ({ d, t }) => {
        this.data.set(d);
        this.txs.set(t);
        const latest = t.find(row => row.date <= todayIso());
        if (latest && !this.analysisBusy() && !this.monitor() && !this.advisor()) {
          this.analysisMonth.set(latest.date.slice(0, 7));
        }
        this.loading.set(false);
      },
      error: e => { this.error.set(errorMessage(e)); this.loading.set(false); },
    });
  }

  hasData = computed(() => this.txs().length > 0);

  /**
   * Regroupement d'affichage (mois / catégorie). Si le back fournit `parMois` / `depensesParCategorie`
   * on les utilise ; sinon repli temporaire : addition d'entiers (millimes) sur la liste reçue.
   * Les TOTAUX affichés viennent toujours du back (/api/dashboard).
   */
  months = computed<Bar[]>(() => {
    const d = this.data();
    let rows: { key: string; r: number; d: number }[];
    if (d?.parMois?.length) rows = d.parMois.map(m => ({ key: m.month, r: m.revenusMillimes, d: m.depensesMillimes }));
    else {
      const acc = new Map<string, { r: number; d: number }>();
      for (const t of this.txs()) {
        const k = t.date.slice(0, 7);
        const cur = acc.get(k) ?? { r: 0, d: 0 };
        if (t.type === 'REVENU') cur.r += t.amountMillimes; else cur.d += t.amountMillimes;
        acc.set(k, cur);
      }
      rows = [...acc.entries()].sort(([a], [b]) => a.localeCompare(b)).map(([key, v]) => ({ key, r: v.r, d: v.d }));
    }
    return rows.slice(-6).map(x => {
      const [y, m] = x.key.split('-');
      return { label: `${MONTHS[+m - 1] ?? x.key} ${y.slice(2)}`, revenus: x.r, depenses: x.d };
    });
  });
  maxBar = computed(() => Math.max(1, ...this.months().flatMap(m => [m.revenus, m.depenses])));

  categories = computed<Cat[]>(() => {
    const d = this.data();
    let rows: { category: string; total: number }[];
    if (d?.depensesParCategorie?.length) rows = d.depensesParCategorie.map(c => ({ category: c.category, total: c.totalMillimes }));
    else {
      const acc = new Map<string, number>();
      for (const t of this.txs()) if (t.type === 'DEPENSE') acc.set(t.category, (acc.get(t.category) ?? 0) + t.amountMillimes);
      rows = [...acc.entries()].map(([category, total]) => ({ category, total }));
    }
    rows.sort((a, b) => b.total - a.total);
    const max = Math.max(1, ...rows.map(r => r.total));
    return rows.map(r => ({ ...r, pct: Math.round((r.total / max) * 100) }));
  });

  barPct(v: number) { return Math.round((v / this.maxBar()) * 100); }

  selectMonth(month: string) {
    this.analysisMonth.set(month);
    this.monitor.set(null);
    this.advisor.set(null);
    this.monitorError.set('');
    this.advisorError.set('');
    this.history = [];
  }

  analyze() {
    const month = this.analysisMonth();
    if (!this.validMonth(month) || this.analysisBusy()) return;
    this.monitor.set(null);
    this.monitorError.set('');
    this.monitorLoading.set(true);
    this.api.analyzeMonitor(month).pipe(finalize(() => this.monitorLoading.set(false))).subscribe({
      next: report => this.monitor.set(report),
      error: error => this.monitorError.set(errorMessage(error, 'Impossible de lancer le bilan.')),
    });
  }

  ask() {
    const month = this.analysisMonth();
    const question = this.question().trim();
    if (!question || question.length > 1000 || !this.validMonth(month) || this.analysisBusy()) return;
    this.advisor.set(null);
    this.advisorError.set('');
    this.advisorLoading.set(true);
    this.api.askAdvisor(month, question, this.history).pipe(finalize(() => this.advisorLoading.set(false))).subscribe({
      next: answer => {
        this.advisor.set(answer);
        this.history = this.history.concat([
          { role: 'merchant', text: question.slice(0, 500) },
          { role: 'advisor', text: answer.answer.slice(0, 500) },
        ]).slice(-6);
        this.question.set('');
      },
      error: error => this.advisorError.set(errorMessage(error, 'Le conseiller n’a pas pu répondre.')),
    });
  }

  private validMonth(month: string): boolean {
    return /^[0-9]{4}-(0[1-9]|1[0-2])$/.test(month) && month >= '1900-01' && month <= this.currentMonth;
  }
}
