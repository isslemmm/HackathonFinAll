
import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { AuthService } from './auth.service';
import { API_URL } from './config';

export const authInterceptor: HttpInterceptorFn = (req, next) => {
  const auth = inject(AuthService);

  // Ne pas intercepter les requêtes externes ou les routes d'authentification
  if (
    !req.url.startsWith(API_URL) ||
    req.url.includes('/api/auth/')
  ) {
    return next(req);
  }

  const merchantId = auth.merchantId();
  const token = auth.getToken();

  const headers: Record<string, string> = {};

  // Identifier le business courant
  if (merchantId !== null) {
    headers['X-Merchant-Id'] = String(merchantId);
  }

  // Ajouter le JWT
  if (token) {
    headers['Authorization'] = `Bearer ${token}`;
  }

  return next(req.clone({
    setHeaders: headers
  }));
};
