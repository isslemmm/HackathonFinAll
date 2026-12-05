import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, throwError } from 'rxjs';
import { API_URL } from './config';
import { AuthService } from './auth.service';

const API_ORIGIN = new URL(API_URL).origin;

export const authInterceptor: HttpInterceptorFn = (request, next) => {
  let url: URL;
  try {
    url = new URL(request.url);
  } catch {
    return next(request);
  }
  if (url.origin !== API_ORIGIN || !url.pathname.startsWith('/api/') || url.pathname.startsWith('/api/auth/')) {
    return next(request);
  }

  const auth = inject(AuthService);
  const token = auth.authorizationToken();
  if (!token) return next(request);
  return next(request.clone({ setHeaders: { Authorization: `Bearer ${token}` } })).pipe(
    catchError(error => {
      if (error instanceof HttpErrorResponse && error.status === 401) {
        auth.rejectSession(token);
      }
      return throwError(() => error);
    }),
  );
};
