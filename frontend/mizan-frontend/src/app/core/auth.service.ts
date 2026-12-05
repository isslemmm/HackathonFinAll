import { Injectable, PLATFORM_ID, computed, inject, signal } from '@angular/core';
import { isPlatformBrowser } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Router } from '@angular/router';
import { map, tap } from 'rxjs';
import { API_URL } from './config';
import { Merchant, RegisterPayload } from './models';
import { CurrentBusinessService } from './business/current-business.service';

const KEY = 'mizan.merchant';
interface AuthResponse {
  userId: number;
  businessId: number | null;
  fullName: string;
  businessName: string | null;
  email: string;
}

@Injectable({ providedIn: 'root' })
export class AuthService {
  private http = inject(HttpClient);
  private router = inject(Router);
  private business = inject(CurrentBusinessService);
  private isBrowser = isPlatformBrowser(inject(PLATFORM_ID));

  private _merchant = signal<Merchant | null>(this.load());
  readonly merchant = this._merchant.asReadonly();
  readonly isLoggedIn = computed(() => this._merchant() !== null);
  readonly merchantId = computed(() => this._merchant()?.id ?? null);

  login(email: string, password: string) {
    return this.http.post<AuthResponse>(`${API_URL}/api/auth/login`, { email, password })
      .pipe(map(response => ({
        id: response.userId,
        businessId: response.businessId ?? undefined,
        fullName: response.fullName,
        businessName: response.businessName ?? undefined,
        email: response.email,
      } satisfies Merchant)))
      .pipe(tap(m => this.save(m)));
  }

  register(payload: RegisterPayload) {
    return this.http.post<Merchant>(`${API_URL}/api/auth/register`, payload);
  }

  registerInvited(payload: Pick<RegisterPayload, 'fullName' | 'email' | 'password'>) {
    return this.http.post<Merchant>(`${API_URL}/api/auth/register-invited`, payload);
  }

  logout() {
    this._merchant.set(null);
    this.business.clear();
    if (this.isBrowser) this.storage().removeItem(KEY);
    this.router.navigateByUrl('/');
  }

  private save(m: Merchant) {
    this._merchant.set(m);
    if (this.isBrowser) this.storage().setItem(KEY, JSON.stringify(m));
  }

  /** SSR : localStorage n'existe pas côté serveur. */
  private load(): Merchant | null {
    if (!this.isBrowser) return null;
    try {
      const raw = this.storage().getItem(KEY);
      if (!raw) return null;
      const stored = JSON.parse(raw) as Partial<Merchant> & { userId?: number };
      const id = stored.id ?? stored.userId;
      if (typeof id !== 'number') return null;
      return {
        id,
        businessId: stored.businessId,
        fullName: stored.fullName ?? '',
        businessName: stored.businessName,
        email: stored.email,
      };
    } catch { return null; }
  }

  private storage(): Storage { return sessionStorage; }
}
