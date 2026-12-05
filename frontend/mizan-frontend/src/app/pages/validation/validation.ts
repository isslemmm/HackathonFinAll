import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { ApiService, emptyLine, errorMessage } from '../../core/api.service';
import { AuthService } from '../../core/auth.service';
import { CATEGORIES, validCategory } from '../../core/categories';
import { DraftService } from '../../core/draft.service';
import { DraftLine } from '../../core/models';
import { tndToMillimes } from '../../core/money';

@Component({ selector: 'app-validation', imports: [FormsModule, RouterLink], templateUrl: './validation.html', styleUrl: './validation.css' })
export class Validation {
  private readonly api = inject(ApiService);
  private readonly router = inject(Router);
  private readonly auth = inject(AuthService);
  readonly draft = inject(DraftService);

  readonly lines = this.draft.lines;
  readonly saving = this.draft.saving;
  readonly error = signal('');
  readonly submitted = signal(false);
  readonly categories = CATEGORIES;
  readonly hasErrors = computed(() => this.lines().some(line => {
    const errors = this.lineErrors(line);
    return errors.amount || errors.category || errors.date;
  }));

  lineErrors(line: DraftLine) {
    return { amount: tndToMillimes(line.amountTnd) === null, category: !validCategory(line.type, line.category), date: !line.date };
  }

  update(uid: number, patch: Partial<DraftLine>) {
    if (this.saving()) return;
    this.lines.update(lines => lines.map(line => {
      if (line.uid !== uid) return line;
      const updated = { ...line, ...patch };
      if (patch.type && !validCategory(updated.type, updated.category)) updated.category = '';
      return updated;
    }));
  }

  add() {
    if (!this.saving()) this.lines.update(lines => [...lines, emptyLine()]);
  }

  remove(uid: number) {
    if (this.saving()) return;
    this.lines.update(lines => lines.filter(line => line.uid !== uid));
    if (this.draft.uncertainLine() === uid) this.draft.uncertainLine.set(null);
  }

  cancel() {
    if (this.saving()) return;
    this.draft.clear();
    void this.router.navigateByUrl('/saisie');
  }

  async confirm() {
    if (this.saving() || this.draft.uncertainLine() !== null) return;
    this.submitted.set(true);
    if (!this.lines().length || this.hasErrors()) return;
    const token = this.auth.authorizationToken();
    if (!token) return;

    this.saving.set(true);
    this.error.set('');
    try {
      for (const line of this.lines()) {
        if (this.auth.authorizationToken() !== token) return;
        try {
          await firstValueFrom(this.api.createTransaction(line));
        } catch (error) {
          if (this.auth.authorizationToken() !== token) return;
          if (error instanceof HttpErrorResponse && (error.status === 0 || error.status === 408 || error.status >= 500
              || (error.status >= 200 && error.status < 300))) {
            this.draft.uncertainLine.set(line.uid);
            this.error.set('L’enregistrement de cette ligne n’a pas pu être confirmé. Vérifie tes transactions avant de la retirer du brouillon.');
          } else {
            this.error.set(errorMessage(error, 'Cette ligne n’a pas été enregistrée.'));
          }
          return;
        }
        if (this.auth.authorizationToken() !== token) return;
        // Each acknowledged write is removed before sending another line.
        this.lines.update(lines => lines.filter(candidate => candidate.uid !== line.uid));
      }
      this.draft.clear();
      void this.router.navigate(['/transactions'], { queryParams: { saved: '1' } });
    } finally {
      this.saving.set(false);
    }
  }
}
