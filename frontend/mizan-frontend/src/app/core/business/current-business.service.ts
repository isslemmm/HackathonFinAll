import { Injectable, computed, inject, signal } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { catchError, Observable, of, tap, throwError } from 'rxjs';
import { Business, Action } from '../api/models';
import { can } from '../util/permissions';

@Injectable({ providedIn: 'root' })
export class CurrentBusinessService {
  private http = inject(HttpClient);
  private state = signal<Business | null>(null);
  readonly business = this.state.asReadonly();
  readonly role = computed(() => this.state()?.my_role ?? null);
  readonly isShared = computed(() => (this.state()?.member_count ?? 0) > 1);
  private loaded = false;

  load(force = false): Observable<Business | null> {
    if (this.loaded && !force) return of(this.state());
    return this.http.get<Business>('/api/businesses/me').pipe(
      tap(b => { this.state.set(b); this.loaded = true; }),
      catchError((e: HttpErrorResponse) => {
        if (e.status === 404) { this.state.set(null); this.loaded = true; return of(null); }
        return throwError(() => e);
      }),
    );
  }

  can(action: Action): boolean { return can(this.role(), action); }
  clear(): void { this.state.set(null); this.loaded = false; }
}
