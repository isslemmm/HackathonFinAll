
import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { API_URL } from './config';
import { AuthService } from './auth.service';

export const authInterceptor: HttpInterceptorFn = (req, next) => {
  if (!req.url.startsWith(API_URL) || req.url.includes('/api/auth/')) {
    return next(req);
  }

  const auth = inject(AuthService);
  const merchantId = auth.merchantId();
  const token = auth.getToken();

  const headers: Record<string, string> = {};

  if (merchantId !== null) {
    headers['X-Merchant-Id'] = String(merchantId);
  }

  if (token) {
    headers['Authorization'] = `Bearer ${token}`;
  }

  return next(req.clone({ setHeaders: headers }));
};
