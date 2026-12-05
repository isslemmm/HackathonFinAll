import { Component, PLATFORM_ID, computed, inject, signal } from '@angular/core';
import { isPlatformBrowser } from '@angular/common';
import { forkJoin } from 'rxjs';
import { RouterLink } from '@angular/router';
import { ApiService, errorMessage } from '../../core/api.service';
import { Dashboard, Transaction } from '../../core/models';
import { TndPipe } from '../../shared/tnd.pipe';
import { formatTnd } from '../../core/money';

interface Bar { label: string; revenus: number; depenses: number; }
interface Cat { category: string; total: number; pct: number; }

const CATEGORY_LABELS: Record<string, string> = {
  SALES: 'Ventes', SERVICES: 'Services', OTHER_INCOME: 'Autres revenus',
  STOCK_PURCHASE: 'Achat de stock', RENT: 'Loyer', UTILITIES: 'Eau et électricité',
  TRANSPORT: 'Transport', SALARIES: 'Salaires', EQUIPMENT: 'Équipement',
  TAXES_FEES: 'Taxes et frais', OTHER_EXPENSE: 'Autres dépenses',
};

const MONTHS = ['janv.', 'févr.', 'mars', 'avr.', 'mai', 'juin', 'juil.', 'août', 'sept.', 'oct.', 'nov.', 'déc.'];

@Component({ selector: 'app-dashboard', imports: [TndPipe, RouterLink], templateUrl: './dashboard.html', styleUrl: './dashboard.css' })
export class DashboardPage {
  private api = inject(ApiService);
  private isBrowser = isPlatformBrowser(inject(PLATFORM_ID));

  data = signal<Dashboard | null>(null);
  txs = signal<Transaction[]>([]);
  loading = signal(true);
  error = signal('');
  pdfLoading = signal(false);
  pdfError = signal('');
  readonly fmt = formatTnd;

  constructor() {
    forkJoin({ d: this.api.getDashboard(), t: this.api.getTransactions() }).subscribe({
      next: ({ d, t }) => { this.data.set(d); this.txs.set(t); this.loading.set(false); },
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
    return rows.map(r => ({
      ...r,
      category: CATEGORY_LABELS[r.category] ?? r.category,
      pct: Math.round((r.total / max) * 100),
    }));
  });

  barPct(v: number) { return Math.round((v / this.maxBar()) * 100); }

  downloadPassport() {
    if (!this.isBrowser) return;
    this.pdfLoading.set(true); this.pdfError.set('');
    this.api.downloadPassport().subscribe({
      next: blob => {
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url; a.download = 'passeport-financier-mizan.pdf'; a.click();
        URL.revokeObjectURL(url);
        this.pdfLoading.set(false);
      },
      error: e => { this.pdfError.set(errorMessage(e, "Le passeport n'est pas encore disponible. Réessaie plus tard.")); this.pdfLoading.set(false); },
    });
  }
}
