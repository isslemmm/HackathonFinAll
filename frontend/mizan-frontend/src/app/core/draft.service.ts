import { Injectable, signal } from '@angular/core';
import { DraftLine } from './models';

/** Brouillon partagé entre l'écran Saisie et l'écran Validation (rien n'est enregistré avant Confirmer). */
@Injectable({ providedIn: 'root' })
export class DraftService {
  readonly lines = signal<DraftLine[]>([]);
  readonly sourceText = signal('');
  /** true quand l'IA n'est pas disponible : l'utilisateur remplit à la main. */
  readonly manualMode = signal(false);
  readonly emptyAiResult = signal(false);

  clear() { this.lines.set([]); this.sourceText.set(''); this.manualMode.set(false); this.emptyAiResult.set(false); }
}
