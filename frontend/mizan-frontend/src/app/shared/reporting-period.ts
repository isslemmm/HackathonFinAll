import { Component, computed, input, output } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { todayIso } from '../core/api.service';
import { reportingMonthLabel, validReportingMonth } from '../core/reporting-period';

@Component({
  selector: 'app-reporting-period',
  imports: [FormsModule],
  template: `
    <div class="field">
      <label for="reportingMonth">Mois à analyser</label>
      <input id="reportingMonth" class="input" type="month" min="1900-01" [max]="currentMonth"
             [ngModel]="month()" (ngModelChange)="monthChange.emit($event)" [disabled]="locked()"
             [attr.aria-invalid]="!label()" aria-describedby="reportingMonthHint" />
      <span id="reportingMonthHint" class="hint">
        {{ label() || 'Choisis un mois valide au format AAAA-MM.' }}
      </span>
    </div>
  `,
})
export class ReportingPeriod {
  readonly month = input.required<string>();
  readonly locked = input(false);
  readonly monthChange = output<string>();
  protected readonly currentMonth = todayIso().slice(0, 7);
  protected readonly label = computed(() =>
    validReportingMonth(this.month(), this.currentMonth) ? reportingMonthLabel(this.month()) : '');
}
