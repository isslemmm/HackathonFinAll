import { afterNextRender, Component, DestroyRef, effect, ElementRef, inject, Injector, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { finalize, map, Subscription } from 'rxjs';
import { ApiService, financialError, todayIso } from '../../core/api.service';
import { AuthService } from '../../core/auth.service';
import { AdvisorConversationState, AdvisorReport, AdvisorTurn } from '../../core/models';
import { advisorHistoryText, meaningfulAdvisorReply } from '../../core/advisor-conversation';
import { completedReportingMonth, validReportingMonth } from '../../core/reporting-period';
import { ReportingPeriod } from '../../shared/reporting-period';

interface Exchange {
  question: string;
  reply: AdvisorReport;
}

@Component({
  selector: 'app-assistant',
  imports: [FormsModule, ReportingPeriod],
  templateUrl: './assistant.html',
  styleUrl: './assistant.css',
})
export class Assistant {
  private readonly api = inject(ApiService);
  private readonly auth = inject(AuthService);
  private readonly destroy = inject(DestroyRef);
  private readonly injector = inject(Injector);
  private readonly conversation = viewChild<ElementRef<HTMLElement>>('conversation');
  private request?: Subscription;
  private conversationState: AdvisorConversationState | null = null;

  protected readonly month = signal(completedReportingMonth());
  protected readonly currentMonth = todayIso().slice(0, 7);
  protected readonly exchanges = signal<Exchange[]>([]);
  protected readonly draft = signal('');
  protected readonly pending = signal<string | null>(null);
  protected readonly error = signal('');
  protected readonly suggestions = [
    'Comment se porte mon commerce ?',
    'Pourquoi mes dépenses ont-elles augmenté ?',
    'Quelles sont mes dépenses les plus importantes ?',
    'Que se passerait-il si mes ventes baissaient de 15 % ?',
    'Comment améliorer ma trésorerie ?',
  ];

  constructor() {
    effect(() => {
      this.auth.merchant();
      this.request?.unsubscribe();
      this.reset();
    });
    afterNextRender(() => {
      const element = this.conversation()?.nativeElement;
      if (!element || typeof ResizeObserver === 'undefined') return;
      const observer = new ResizeObserver(() => { element.scrollTop = element.scrollHeight; });
      observer.observe(element);
      this.destroy.onDestroy(() => observer.disconnect());
    }, { injector: this.injector });
  }

  protected selectMonth(month: string) {
    if (this.pending() || month === this.month()) return;
    this.month.set(month);
    this.reset();
  }

  protected canSend(): boolean {
    return !this.pending() && validReportingMonth(this.month(), this.currentMonth)
      && this.draft().trim().length > 0 && this.draft().length <= 1000;
  }

  protected suggest(question: string) {
    if (this.pending()) return;
    this.draft.set(question);
    this.send();
  }

  protected sendOnEnter(event: Event) {
    if (!(event instanceof KeyboardEvent) || event.shiftKey || event.isComposing) return;
    event.preventDefault();
    this.send();
  }

  protected send() {
    const merchant = this.auth.merchant();
    if (!merchant || !this.canSend()) return;

    const draft = this.draft();
    const question = draft.trim();
    const history: AdvisorTurn[] = this.exchanges().slice(-3).flatMap(({ question, reply }) => [
      { role: 'merchant' as const, text: this.historyText(question) },
      { role: 'advisor' as const, text: advisorHistoryText(reply) },
    ]);
    this.error.set('');
    this.draft.set('');
    this.pending.set(question);
    this.scrollToLatest();

    this.request = this.api.askAdvisor(this.month(), question, history, this.conversationState).pipe(
      map(meaningfulAdvisorReply),
      takeUntilDestroyed(this.destroy),
      finalize(() => this.pending.set(null)),
    ).subscribe({
      next: reply => {
        if (this.auth.merchant() !== merchant) return;
        this.conversationState = reply.conversation_state ?? null;
        this.exchanges.update(exchanges => [...exchanges, { question, reply }]);
        this.scrollToLatest();
      },
      error: error => {
        if (this.auth.merchant() !== merchant) return;
        this.draft.set(draft);
        this.error.set(financialError(error));
      },
    });
  }

  private reset() {
    this.conversationState = null;
    this.exchanges.set([]);
    this.draft.set('');
    this.error.set('');
  }

  private historyText(value: string): string {
    return value.slice(0, 500).replace(/[\uD800-\uDBFF]$/, '');
  }

  private scrollToLatest() {
    afterNextRender(() => {
      const element = this.conversation()?.nativeElement;
      if (element) requestAnimationFrame(() => { element.scrollTop = element.scrollHeight; });
    }, { injector: this.injector });
  }
}
