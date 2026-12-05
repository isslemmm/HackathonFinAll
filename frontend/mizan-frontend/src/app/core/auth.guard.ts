import { PLATFORM_ID, inject } from '@angular/core';
import { isPlatformBrowser } from '@angular/common';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService } from './auth.service';

export const authGuard: CanActivateFn = (_route, state) => {
  // Côté serveur (SSR) on ne connaît pas la session : le contrôle se fait au navigateur.
  if (!isPlatformBrowser(inject(PLATFORM_ID))) return true;
  return inject(AuthService).isLoggedIn() ? true : inject(Router).createUrlTree(['/connexion'], { queryParams: { retour: state.url } });
};

/** Évite d'afficher connexion/inscription à quelqu'un déjà connecté. */
export const guestGuard: CanActivateFn = () => {
  if (!isPlatformBrowser(inject(PLATFORM_ID))) return true;
  return inject(AuthService).isLoggedIn() ? inject(Router).createUrlTree(['/dashboard']) : true;
};
