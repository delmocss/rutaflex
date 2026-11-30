import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { catchError, throwError } from 'rxjs';
import { AuthStore } from './auth.store';

const LOGIN_URL = '/api/auth/login';

/**
 * Añade el token a las llamadas a la API y, si la API responde 401 a una llamada con sesión, la cierra y lleva
 * a la pantalla de entrada (recordando dónde estaba). El 401 del propio login (credenciales mal) no cuenta: ahí
 * todavía no había sesión.
 */
export const authInterceptor: HttpInterceptorFn = (request, next) => {
  const auth = inject(AuthStore);
  const router = inject(Router);

  const token = auth.token();
  const isApi = request.url.startsWith('/api/');
  const isLogin = request.url === LOGIN_URL;
  const outgoing =
    token && isApi && !isLogin
      ? request.clone({ setHeaders: { Authorization: `Bearer ${token}` } })
      : request;

  return next(outgoing).pipe(
    catchError((error: unknown) => {
      if (error instanceof HttpErrorResponse && error.status === 401 && token && !isLogin) {
        auth.expire();
        void router.navigate(['/login'], {
          queryParams: { returnUrl: router.url, expired: 1 },
        });
      }
      return throwError(() => error);
    }),
  );
};
