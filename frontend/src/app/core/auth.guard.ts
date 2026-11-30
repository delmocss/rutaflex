import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthStore, homeFor } from './auth.store';
import { Role } from './models';

/** Solo entra quien ha iniciado sesión y tiene ese rol; si no, a la entrada o a la pantalla de su rol. */
export function roleGuard(role: Role): CanActivateFn {
  return (_route, state) => {
    const auth = inject(AuthStore);
    const router = inject(Router);
    const user = auth.user();
    if (!user) {
      return router.createUrlTree(['/login'], { queryParams: { returnUrl: state.url } });
    }
    return user.role === role ? true : router.createUrlTree([homeFor(user.role)]);
  };
}

/** La pantalla de entrada no tiene sentido con la sesión iniciada: lleva a la de su rol. */
export const guestGuard: CanActivateFn = () => {
  const auth = inject(AuthStore);
  const user = auth.user();
  return user ? inject(Router).createUrlTree([homeFor(user.role)]) : true;
};
