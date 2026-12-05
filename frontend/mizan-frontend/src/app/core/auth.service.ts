import { Injectable, PLATFORM_ID, computed, inject, signal } from '@angular/core';
import { isPlatformBrowser } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Router } from '@angular/router';
import { map, tap } from 'rxjs';
import { API_URL } from './config';
import { Merchant, RegisterPayload } from './models';

const KEY = 'mizan.merchant';
interface AuthResponse {
  userId: number;
  businessId: number;
  fullName: string;
  businessName: string;
  email: string;
}

@Injectable({ providedIn: 'root' })
export class AuthService {
  private http = inject(HttpClient);
  private router = inject(Router);
  private isBrowser = isPlatformBrowser(inject(PLATFORM_ID));

  private _merchant = signal<Merchant | null>(this.load());
  readonly merchant = this._merchant.asReadonly();
  readonly isLoggedIn = computed(() => this._merchant() !== null);
  readonly merchantId = computed(() => this._merchant()?.id ?? null);

  login(email: string, password: string) {
    return this.http.post<AuthResponse>(`${API_URL}/api/auth/login`, { email, password })
      .pipe(map(response => ({
        id: response.userId,
        businessId: response.businessId,
        fullName: response.fullName,
        businessName: response.businessName,
        email: response.email,
      } satisfies Merchant)))
      .pipe(tap(m => this.save(m)));
  }

  register(payload: RegisterPayload) {
    return this.http.post<Merchant>(`${API_URL}/api/auth/register`, payload);
  }

  logout() {
    this._merchant.set(null);
    if (this.isBrowser) localStorage.removeItem(KEY);
    this.router.navigateByUrl('/');
  }

  private save(m: Merchant) {
    this._merchant.set(m);
    if (this.isBrowser) localStorage.setItem(KEY, JSON.stringify(m));
  }

  /** SSR : localStorage n'existe pas côté serveur. */
  private load(): Merchant | null {
    if (!this.isBrowser) return null;
    try {
      const raw = localStorage.getItem(KEY);
      return raw ? (JSON.parse(raw) as Merchant) : null;
    } catch { return null; }
  }
}
