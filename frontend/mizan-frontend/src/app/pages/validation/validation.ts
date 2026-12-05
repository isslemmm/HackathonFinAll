import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { ApiService, emptyLine, errorMessage } from '../../core/api.service';
import { DraftService } from '../../core/draft.service';
import { DraftLine } from '../../core/models';
import { HttpErrorResponse } from '@angular/common/http';
import { DuplicateWarning } from '../../core/api/models';

@Component({ selector: 'app-validation', imports: [FormsModule, RouterLink], templateUrl: './validation.html', styleUrl: './validation.css' })
export class Validation {
  private api = inject(ApiService);
  private router = inject(Router);
  draft = inject(DraftService);

  lines = this.draft.lines;
  saving = signal(false);
  error = signal('');
  duplicates = signal<DuplicateWarning[]>([]);
  submitted = signal(false);
  categories = ['Ventes', 'Achat stock', 'Loyer', 'Transport', 'Salaires', 'Eau / électricité', 'Autre'];

  /** Une ligne est valide si montant > 0, catégorie et date renseignés. */
  lineErrors(l: DraftLine) {
    return { amount: !(l.amountTnd !== null && l.amountTnd > 0), category: !l.category.trim(), date: !l.date };
  }
  hasErrors = computed(() => this.lines().some(l => { const e = this.lineErrors(l); return e.amount || e.category || e.date; }));

  update(uid: number, patch: Partial<DraftLine>) {
    this.lines.update(ls => ls.map(l => (l.uid === uid ? { ...l, ...patch, needsReview: patch.amountTnd !== undefined || patch.type !== undefined ? false : l.needsReview } : l)));
  }
  add() { this.lines.update(ls => [...ls, emptyLine()]); }
  remove(uid: number) { this.lines.update(ls => ls.filter(l => l.uid !== uid)); }
  cancel() { this.draft.clear(); this.router.navigateByUrl('/saisie'); }

  confirm() {
    this.submitted.set(true);
    if (!this.lines().length || this.hasErrors()) return;
    this.saving.set(true); this.error.set('');
    this.save(false);
  }

  save(allowDuplicates: boolean) {
    this.saving.set(true); this.error.set('');
    this.api.confirm(this.lines(), allowDuplicates).subscribe({
      next: () => { this.draft.clear(); this.router.navigateByUrl('/transactions?saved=1'); },
      error: e => {
        const err = e as HttpErrorResponse;
        if (err.status === 409 && err.error?.['code'] === 'POSSIBLE_DUPLICATE') this.duplicates.set(err.error?.['duplicates'] ?? []);
        else this.error.set(errorMessage(e, "L'enregistrement a échoué. Rien n'a été perdu : réessaie."));
        this.saving.set(false);
      },
    });
  }

  keepDraft() { this.duplicates.set([]); }
}
