import { Component, inject, input, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { ApiService, errorMessage } from '../../core/api.service';
import { Transaction } from '../../core/models';
import { TndPipe } from '../../shared/tnd.pipe';

@Component({ selector: 'app-transactions', imports: [TndPipe, DatePipe, RouterLink], templateUrl: './transactions.html' })
export class Transactions {
  private api = inject(ApiService);
  saved = input<string>(); // ?saved=1 après confirmation
  items = signal<Transaction[]>([]);
  loading = signal(true);
  error = signal('');

  constructor() {
    this.api.getTransactions().subscribe({
      next: t => { this.items.set(t); this.loading.set(false); },
      error: e => { this.error.set(errorMessage(e)); this.loading.set(false); },
    });
  }
}
