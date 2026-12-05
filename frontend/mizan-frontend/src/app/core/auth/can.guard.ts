import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { catchError, map, of } from 'rxjs';
import { Action } from '../api/models';
import { CurrentBusinessService } from '../business/current-business.service';

export function canGuard(action: Action): CanActivateFn {
  return () => {
    const business = inject(CurrentBusinessService);
    const router = inject(Router);
    return business.load().pipe(
      map(value => !value ? router.createUrlTree(['/demarrage']) : business.can(action) ? true : router.createUrlTree(['/app/saisie'])),
      catchError(() => of(router.createUrlTree(['/demarrage']))),
    );
  };
}
