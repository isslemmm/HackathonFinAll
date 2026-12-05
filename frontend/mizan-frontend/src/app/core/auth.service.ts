import { Injectable, PLATFORM_ID, computed, inject, signal } from '@angular/core';
import { isPlatformBrowser } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Router } from '@angular/router';
import { map } from 'rxjs';
import { API_URL } from './config';
import { DraftService } from './draft.service';
import { Merchant, RegisterPayload } from './models';

const KEY = 'mizan.merchant';

interface AuthResponse {
  token: string;
  userId: number;
  businessId: number;
  fullName: string;
  businessName: string;
  email: string;
}

interface Session {
  merchant: Merchant;
  token: string;
}

@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);
  private readonly draft = inject(DraftService);
  private readonly isBrowser = isPlatformBrowser(inject(PLATFORM_ID));
  private readonly session = signal<Session | null>(this.load());
  private expirationTimer?: ReturnType<typeof setTimeout>;

  readonly merchant = computed(() => this.session()?.merchant ?? null);
  readonly isLoggedIn = computed(() => this.session() !== null);

  constructor() {
    this.watchExpiration();
  }

  login(email: string, password: string) {
    return this.http.post<AuthResponse>(`${API_URL}/api/auth/login`, { email, password })
      .pipe(map(response => this.start(response)));
  }

  register(payload: RegisterPayload) {
    return this.http.post<AuthResponse>(`${API_URL}/api/auth/register`, payload)
      .pipe(map(response => this.start(response)));
  }

  authorizationToken(): string | null {
    const session = this.session();
    if (!session) return null;
    if (this.expiresAt(session.token) <= Date.now()) {
      this.clear();
      return null;
    }
    return session.token;
  }

  rejectSession(token: string) {
    if (this.session()?.token === token) {
      this.clear();
      void this.router.navigate(['/connexion'], { queryParams: { session: 'expired' } });
    }
  }

  logout() {
    this.clear();
    void this.router.navigateByUrl('/');
  }

  private start(response: AuthResponse): Merchant {
    if (!response.token || this.expiresAt(response.token) <= Date.now() ||
        !Number.isInteger(response.userId) || !Number.isInteger(response.businessId)) {
      throw new Error('La réponse de connexion est invalide.');
    }
    const merchant = {
      id: response.userId,
      businessId: response.businessId,
      fullName: response.fullName,
      businessName: response.businessName,
      email: response.email,
    };
    this.draft.clear();
    const session = { merchant, token: response.token };
    this.session.set(session);
    if (this.isBrowser) {
      try { localStorage.setItem(KEY, JSON.stringify(session)); } catch { /* Session lasts until reload. */ }
    }
    this.watchExpiration();
    return merchant;
  }

  private watchExpiration() {
    clearTimeout(this.expirationTimer);
    const session = this.session();
    if (this.isBrowser && session) {
      this.expirationTimer = setTimeout(() => this.rejectSession(session.token),
        Math.max(0, this.expiresAt(session.token) - Date.now()));
    }
  }

  private clear() {
    clearTimeout(this.expirationTimer);
    this.session.set(null);
    this.draft.clear();
    if (this.isBrowser) {
      try { localStorage.removeItem(KEY); } catch { /* Storage can be unavailable. */ }
    }
  }

  private load(): Session | null {
    if (!this.isBrowser) return null;
    try {
      const raw = localStorage.getItem(KEY);
      if (!raw) return null;
      const session = JSON.parse(raw) as Session | null;
      if (session && typeof session.token === 'string' && Number.isInteger(session.merchant?.id)
          && this.expiresAt(session.token) > Date.now()) {
        return session;
      }
      localStorage.removeItem(KEY);
    } catch { /* Ignore unavailable storage or malformed session data. */ }
    return null;
  }

  private expiresAt(token: string): number {
    // Expiration is a UI hint. Spring Security validates the JWT for every request.
    try {
      const payload = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
      const exp = JSON.parse(atob(payload)).exp;
      return typeof exp === 'number' && Number.isFinite(exp) ? exp * 1000 : 0;
    } catch {
      return 0;
    }
  }
}
