import { Routes } from '@angular/router';
import { guestGuard, roleGuard } from './core/auth.guard';

/**
 * Cada pantalla se carga cuando se visita (lazy). La portada es pública; el resto exige sesión y el rol
 * adecuado: el COORDINADOR gestiona (planificación, resultados, datos) y el REPARTIDOR solo ve su ruta. Estas
 * guardas son comodidad de la interfaz: la seguridad real la impone la API, que responde 401/403 por su cuenta.
 */
export const routes: Routes = [
  {
    path: '',
    pathMatch: 'full',
    title: 'RutaFlex · Rutas de reparto optimizadas',
    loadComponent: () => import('./pages/landing/landing.page').then((m) => m.LandingPage),
  },
  {
    path: 'login',
    title: 'Entrar · RutaFlex',
    canActivate: [guestGuard],
    loadComponent: () => import('./pages/login/login.page').then((m) => m.LoginPage),
  },
  {
    path: 'planificacion',
    title: 'Planificación · RutaFlex',
    canActivate: [roleGuard('COORDINADOR')],
    loadComponent: () => import('./pages/planning/planning.page').then((m) => m.PlanningPage),
  },
  {
    path: 'resultados',
    title: 'Resultados · RutaFlex',
    canActivate: [roleGuard('COORDINADOR')],
    loadComponent: () => import('./pages/results/results.page').then((m) => m.ResultsPage),
  },
  {
    path: 'datos',
    title: 'Datos · RutaFlex',
    canActivate: [roleGuard('COORDINADOR')],
    loadComponent: () => import('./pages/data/data.page').then((m) => m.DataPage),
  },
  {
    path: 'mi-ruta',
    title: 'Mi ruta · RutaFlex',
    canActivate: [roleGuard('REPARTIDOR')],
    loadComponent: () => import('./pages/my-route/my-route.page').then((m) => m.MyRoutePage),
  },
  { path: '**', redirectTo: '' },
];
