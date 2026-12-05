import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { API_URL } from './config';
import { AuthService } from './auth.service';

/** Ajoute X-Merchant-Id à chaque requête vers l'API (sauf auth). */
export const authInterceptor: HttpInterceptorFn = (req, next) => {
  const id = inject(AuthService).merchantId();
  if (id !== null && req.url.startsWith(API_URL) && !req.url.includes('/api/auth/')) {
    req = req.clone({ setHeaders: { 'X-Merchant-Id': String(id) } });
  }
  return next(req);
};
