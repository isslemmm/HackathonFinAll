import { Injectable, signal } from '@angular/core';
import { DraftLine } from './models';

@Injectable({ providedIn: 'root' })
export class DraftService {
  readonly lines = signal<DraftLine[]>([]);
  readonly sourceText = signal('');
  readonly saving = signal(false);
  readonly uncertainLine = signal<number | null>(null);

  clear() {
    this.lines.set([]);
    this.sourceText.set('');
    this.uncertainLine.set(null);
  }
}
