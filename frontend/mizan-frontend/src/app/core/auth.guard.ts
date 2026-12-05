import { PLATFORM_ID, inject } from '@angular/core';
import { isPlatformBrowser } from '@angular/common';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService } from './auth.service';

export const authGuard: CanActivateFn = () => {
  // Côté serveur (SSR) on ne connaît pas la session : le contrôle se fait au navigateur.
  if (!isPlatformBrowser(inject(PLATFORM_ID))) return true;
  return inject(AuthService).authorizationToken() ? true : inject(Router).createUrlTree(['/connexion']);
};

/** Évite d'afficher connexion/inscription à quelqu'un déjà connecté. */
export const guestGuard: CanActivateFn = () => {
  if (!isPlatformBrowser(inject(PLATFORM_ID))) return true;
  return inject(AuthService).authorizationToken() ? inject(Router).createUrlTree(['/dashboard']) : true;
};
