import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { emptyLine } from '../../core/api.service';
import { DraftService } from '../../core/draft.service';

@Component({ selector: 'app-saisie', imports: [FormsModule], templateUrl: './saisie.html', styleUrl: './saisie.css' })
export class Saisie {
  private readonly draft = inject(DraftService);
  private readonly router = inject(Router);

  readonly text = signal(this.draft.sourceText());
  readonly examples = [
    'el youm bi3t 300 dinars w chrit stock b 140 dinars',
    "Aujourd'hui j'ai vendu pour 250 dinars, payé le transport 20 dinars",
    'bi3t karni b 50 dinars',
  ];

  continue() {
    if (!this.draft.lines().length && !this.draft.saving()) {
      this.draft.sourceText.set(this.text().trim());
      this.draft.lines.set([emptyLine()]);
    }
    void this.router.navigateByUrl('/validation');
  }
}
