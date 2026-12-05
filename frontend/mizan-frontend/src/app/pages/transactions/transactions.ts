import { Component, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { DatePipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { ApiService, errorMessage } from '../../core/api.service';
import { Transaction } from '../../core/models';
import { TndPipe } from '../../shared/tnd.pipe';
import { CurrentBusinessService } from '../../core/business/current-business.service';
import { TeamService } from '../../core/team/team.service';
import { AuthService } from '../../core/auth.service';
import { Member } from '../../core/api/models';

@Component({ selector: 'app-transactions', imports: [TndPipe, DatePipe, RouterLink, FormsModule], templateUrl: './transactions.html' })
export class Transactions {
  private api = inject(ApiService);
  private business = inject(CurrentBusinessService);
  private team = inject(TeamService);
  private auth = inject(AuthService);
  saved = input<string>(); // ?saved=1 après confirmation
  items = signal<Transaction[]>([]);
  loading = signal(true);
  error = signal('');
  members = signal<Member[]>([]);
  recordedBy = signal('');

  constructor() {
    this.business.load(true).subscribe({ next: () => { if (this.business.isShared() && this.business.can('view_all_transactions')) this.team.members().subscribe({ next: m => this.members.set(m), error: () => undefined }); this.load(); }, error: () => this.load() });
  }

  load() { this.loading.set(true); this.error.set(''); const role = this.business.role(); const filter = this.business.isShared() && this.business.can('view_all_transactions') ? this.recordedBy() || undefined : role === 'CONTRIBUTOR' ? 'me' : undefined; this.api.getTransactions(filter).subscribe({ next: rows => { this.items.set(rows); this.loading.set(false); }, error: e => { this.error.set(errorMessage(e)); this.loading.set(false); } }); }
  setFilter(value: string) { this.recordedBy.set(value); this.load(); }
}
