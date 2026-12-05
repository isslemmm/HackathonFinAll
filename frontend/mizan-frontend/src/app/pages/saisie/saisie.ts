import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { ApiService, emptyLine, errorMessage } from '../../core/api.service';
import { DraftService } from '../../core/draft.service';

@Component({ selector: 'app-saisie', imports: [FormsModule], templateUrl: './saisie.html', styleUrl: './saisie.css' })
export class Saisie {
  private api = inject(ApiService);
  private draft = inject(DraftService);
  private router = inject(Router);

  text = signal(this.draft.sourceText());
  loading = signal(false);
  error = signal('');
  examples = [
    'el youm bi3t 300 dinars w chrit stock b 140 dinars',
    "Aujourd'hui j'ai vendu pour 250 dinars, payé le transport 20 dinars",
    'bi3t karni lel Ahmed b 50 dinars',
  ];

  send() {
    const t = this.text().trim();
    if (!t) { this.error.set('Écris d\'abord ce que tu as gagné ou dépensé.'); return; }
    this.loading.set(true); this.error.set('');
    this.api.parse(t).subscribe({
      next: res => {
        this.draft.sourceText.set(t);
        this.draft.manualMode.set(!res.available);
        this.draft.emptyAiResult.set(res.available && res.lines.length === 0);
        this.draft.lines.set(res.lines.length ? res.lines : [emptyLine()]);
        this.router.navigateByUrl('/validation');
      },
      error: e => { this.error.set(errorMessage(e)); this.loading.set(false); },
    });
  }

  manual() {
    this.draft.clear();
    this.draft.manualMode.set(true);
    this.draft.lines.set([emptyLine()]);
    this.router.navigateByUrl('/validation');
  }
}
