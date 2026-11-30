import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import {
  Router,
  RouterStateSnapshot,
  ActivatedRouteSnapshot,
  UrlTree,
  provideRouter,
} from '@angular/router';
import { authInterceptor } from './auth.interceptor';
import { guestGuard, roleGuard } from './auth.guard';
import { AuthStore, SESSION_STORAGE, homeFor } from './auth.store';
import { AuthUser, Role } from './models';

/** Un almacenamiento en memoria, para no depender del navegador. */
class FakeStorage {
  readonly data = new Map<string, string>();
  failWrites = false;
  getItem(key: string): string | null {
    return this.data.get(key) ?? null;
  }
  setItem(key: string, value: string): void {
    if (this.failWrites) {
      throw new Error('storage disabled');
    }
    this.data.set(key, value);
  }
  removeItem(key: string): void {
    this.data.delete(key);
  }
}

const KEY = 'rutaflex.session';
const user = (role: Role = 'COORDINADOR', vehicleId: string | null = null): AuthUser => ({
  id: 'u1',
  username: 'ana',
  role,
  vehicleId,
});
const inAnHour = () => new Date(Date.now() + 3_600_000).toISOString();
const anHourAgo = () => new Date(Date.now() - 3_600_000).toISOString();

function session(role: Role, expiresAt = inAnHour()): string {
  return JSON.stringify({ token: 'tok-123', expiresAt, user: user(role) });
}

describe('auth', () => {
  let storage: FakeStorage;

  function configure(prefill?: string): void {
    storage = new FakeStorage();
    if (prefill) {
      storage.data.set(KEY, prefill);
    }
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: SESSION_STORAGE, useValue: storage },
      ],
    });
  }

  // ---------------- AuthStore ----------------

  describe('AuthStore', () => {
    it('al iniciar sesión guarda la sesión y expone usuario, rol y token', async () => {
      configure();
      const store = TestBed.inject(AuthStore);
      const http = TestBed.inject(HttpTestingController);

      const login = store.login('ana', 'secreta-123');
      const call = http.expectOne('/api/auth/login');
      expect(call.request.body).toEqual({ username: 'ana', password: 'secreta-123' });
      call.flush({
        accessToken: 'tok-abc',
        tokenType: 'Bearer',
        expiresAt: inAnHour(),
        user: user(),
      });
      await login;

      expect(store.authenticated()).toBe(true);
      expect(store.isCoordinator()).toBe(true);
      expect(store.isDriver()).toBe(false);
      expect(store.token()).toBe('tok-abc');
      expect(JSON.parse(storage.data.get(KEY)!).token).toBe('tok-abc');
    });

    it('si las credenciales no valen lanza el error y no deja sesión', async () => {
      configure();
      const store = TestBed.inject(AuthStore);
      const http = TestBed.inject(HttpTestingController);

      const login = store.login('ana', 'mala');
      http
        .expectOne('/api/auth/login')
        .flush(
          { detail: 'Invalid username or password' },
          { status: 401, statusText: 'Unauthorized' },
        );

      await expect(login).rejects.toMatchObject({ status: 401 });
      expect(store.authenticated()).toBe(false);
      expect(storage.data.has(KEY)).toBe(false);
    });

    it('al cerrar sesión borra todo', async () => {
      configure(session('REPARTIDOR'));
      const store = TestBed.inject(AuthStore);
      expect(store.isDriver()).toBe(true);

      store.logout();

      expect(store.authenticated()).toBe(false);
      expect(store.token()).toBeNull();
      expect(storage.data.has(KEY)).toBe(false);
    });

    it('recupera la sesión al recargar la página si no ha caducado', () => {
      configure(session('REPARTIDOR'));

      const store = TestBed.inject(AuthStore);

      expect(store.user()?.username).toBe('ana');
      expect(store.token()).toBe('tok-123');
    });

    it.each([
      ['caducada', session('COORDINADOR', anHourAgo())],
      ['con JSON roto', '{no es json'],
      ['sin token', JSON.stringify({ expiresAt: inAnHour(), user: user() })],
      [
        'con un rol inventado',
        JSON.stringify({ token: 't', expiresAt: inAnHour(), user: { ...user(), role: 'ADMIN' } }),
      ],
      ['sin usuario', JSON.stringify({ token: 't', expiresAt: inAnHour() })],
      ['con fecha ilegible', JSON.stringify({ token: 't', expiresAt: 'mañana', user: user() })],
    ])('ignora y borra una sesión guardada %s', (_name, stored) => {
      configure(stored);

      const store = TestBed.inject(AuthStore);

      expect(store.authenticated()).toBe(false);
      expect(storage.data.has(KEY)).toBe(false);
    });

    it('si no se puede escribir en el almacenamiento, la sesión vive en memoria', async () => {
      configure();
      storage.failWrites = true;
      const store = TestBed.inject(AuthStore);
      const http = TestBed.inject(HttpTestingController);

      const login = store.login('ana', 'secreta-123');
      http
        .expectOne('/api/auth/login')
        .flush({ accessToken: 'tok', tokenType: 'Bearer', expiresAt: inAnHour(), user: user() });
      await login;

      expect(store.authenticated()).toBe(true);
    });

    it('cada rol tiene su pantalla de inicio', () => {
      expect(homeFor('COORDINADOR')).toBe('/planificacion');
      expect(homeFor('REPARTIDOR')).toBe('/mi-ruta');
    });
  });

  // ---------------- interceptor ----------------

  describe('authInterceptor', () => {
    it('añade el token a las llamadas a la API cuando hay sesión', () => {
      configure(session('COORDINADOR'));
      const http = TestBed.inject(HttpClient);
      const controller = TestBed.inject(HttpTestingController);

      http.get('/api/warehouses').subscribe();

      const call = controller.expectOne('/api/warehouses');
      expect(call.request.headers.get('Authorization')).toBe('Bearer tok-123');
      call.flush([]);
    });

    it('no añade nada sin sesión, ni al login, ni a lo que no es de la API', () => {
      configure();
      const http = TestBed.inject(HttpClient);
      const controller = TestBed.inject(HttpTestingController);

      http.get('/api/auth/config').subscribe();
      expect(controller.expectOne('/api/auth/config').request.headers.has('Authorization')).toBe(
        false,
      );
    });

    it('con sesión, el login y las URLs ajenas tampoco llevan el token (no se filtra a terceros)', () => {
      configure(session('COORDINADOR'));
      const http = TestBed.inject(HttpClient);
      const controller = TestBed.inject(HttpTestingController);

      http.post('/api/auth/login', {}).subscribe();
      http.get('https://tile.openstreetmap.org/1/2/3.png').subscribe();

      expect(controller.expectOne('/api/auth/login').request.headers.has('Authorization')).toBe(
        false,
      );
      expect(
        controller
          .expectOne('https://tile.openstreetmap.org/1/2/3.png')
          .request.headers.has('Authorization'),
      ).toBe(false);
    });

    it('un 401 con sesión la cierra y lleva a entrar, recordando dónde estaba', () => {
      configure(session('COORDINADOR'));
      const router = TestBed.inject(Router);
      const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
      const http = TestBed.inject(HttpClient);
      const controller = TestBed.inject(HttpTestingController);
      const store = TestBed.inject(AuthStore);

      http.get('/api/warehouses').subscribe({ error: () => undefined });
      controller
        .expectOne('/api/warehouses')
        .flush({}, { status: 401, statusText: 'Unauthorized' });

      expect(store.authenticated()).toBe(false);
      expect(storage.data.has(KEY)).toBe(false);
      expect(navigate).toHaveBeenCalledWith(['/login'], {
        queryParams: { returnUrl: router.url, expired: 1 },
      });
    });

    it('un 401 del propio login (contraseña mal) no cierra nada ni redirige', () => {
      configure();
      const router = TestBed.inject(Router);
      const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
      const http = TestBed.inject(HttpClient);
      const controller = TestBed.inject(HttpTestingController);

      http.post('/api/auth/login', {}).subscribe({ error: () => undefined });
      controller
        .expectOne('/api/auth/login')
        .flush({}, { status: 401, statusText: 'Unauthorized' });

      expect(navigate).not.toHaveBeenCalled();
    });

    it('un 401 sin sesión previa no redirige en bucle', () => {
      configure();
      const router = TestBed.inject(Router);
      const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
      const http = TestBed.inject(HttpClient);
      const controller = TestBed.inject(HttpTestingController);

      http.get('/api/warehouses').subscribe({ error: () => undefined });
      controller
        .expectOne('/api/warehouses')
        .flush({}, { status: 401, statusText: 'Unauthorized' });

      expect(navigate).not.toHaveBeenCalled();
    });

    it('un 401 tardío de una petición vieja no cierra una sesión nueva', async () => {
      configure(session('COORDINADOR')); // token «tok-123»
      const router = TestBed.inject(Router);
      const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
      const http = TestBed.inject(HttpClient);
      const controller = TestBed.inject(HttpTestingController);
      const store = TestBed.inject(AuthStore);

      // Una petición sale con el token viejo...
      http.get('/api/warehouses').subscribe({ error: () => undefined });
      const slow = controller.expectOne('/api/warehouses');
      // ...mientras el usuario cierra sesión y vuelve a entrar con otro token.
      store.logout();
      const login = store.login('ana', 'secreta-123');
      controller.expectOne('/api/auth/login').flush({
        accessToken: 'tok-NUEVO',
        tokenType: 'Bearer',
        expiresAt: inAnHour(),
        user: user(),
      });
      await login;
      // Llega tarde el 401 de la petición vieja.
      slow.flush({}, { status: 401, statusText: 'Unauthorized' });

      expect(store.authenticated()).toBe(true);
      expect(store.token()).toBe('tok-NUEVO');
      expect(navigate).not.toHaveBeenCalled();
    });

    it('varias peticiones que fallan con 401 a la vez provocan una sola redirección', () => {
      configure(session('COORDINADOR'));
      const router = TestBed.inject(Router);
      const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
      const http = TestBed.inject(HttpClient);
      const controller = TestBed.inject(HttpTestingController);

      for (const path of ['/api/warehouses', '/api/stops', '/api/optimizations']) {
        http.get(path).subscribe({ error: () => undefined });
      }
      for (const call of controller.match(() => true)) {
        call.flush({}, { status: 401, statusText: 'Unauthorized' });
      }

      expect(navigate).toHaveBeenCalledTimes(1);
    });

    it('un 403 mantiene la sesión: se tiene sesión, falta permiso', () => {
      configure(session('REPARTIDOR'));
      const router = TestBed.inject(Router);
      const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
      const http = TestBed.inject(HttpClient);
      const controller = TestBed.inject(HttpTestingController);
      const store = TestBed.inject(AuthStore);

      http.get('/api/stops').subscribe({ error: () => undefined });
      controller.expectOne('/api/stops').flush({}, { status: 403, statusText: 'Forbidden' });

      expect(store.authenticated()).toBe(true);
      expect(navigate).not.toHaveBeenCalled();
    });
  });

  // ---------------- guardas ----------------

  describe('guardas', () => {
    const route = {} as ActivatedRouteSnapshot;
    const at = (url: string) => ({ url }) as RouterStateSnapshot;
    const urlOf = (result: unknown) => TestBed.inject(Router).serializeUrl(result as UrlTree);

    it('sin sesión, una pantalla protegida lleva a entrar y recuerda el destino', () => {
      configure();

      const result = TestBed.runInInjectionContext(() =>
        roleGuard('COORDINADOR')(route, at('/datos')),
      );

      expect(urlOf(result)).toBe('/login?returnUrl=%2Fdatos');
    });

    it('un repartidor no entra en las pantallas del coordinador: va a la suya', () => {
      configure(session('REPARTIDOR'));

      const result = TestBed.runInInjectionContext(() =>
        roleGuard('COORDINADOR')(route, at('/datos')),
      );

      expect(urlOf(result)).toBe('/mi-ruta');
    });

    it('un coordinador no entra en «mi ruta»: va a planificación', () => {
      configure(session('COORDINADOR'));

      const result = TestBed.runInInjectionContext(() =>
        roleGuard('REPARTIDOR')(route, at('/mi-ruta')),
      );

      expect(urlOf(result)).toBe('/planificacion');
    });

    it('con el rol correcto se entra', () => {
      configure(session('COORDINADOR'));

      expect(
        TestBed.runInInjectionContext(() => roleGuard('COORDINADOR')(route, at('/datos'))),
      ).toBe(true);
    });

    it('la pantalla de entrada deja pasar a quien no ha entrado y manda a su pantalla a quien ya lo hizo', () => {
      configure();
      expect(TestBed.runInInjectionContext(() => guestGuard(route, at('/login')))).toBe(true);

      TestBed.resetTestingModule();
      configure(session('REPARTIDOR'));
      const result = TestBed.runInInjectionContext(() => guestGuard(route, at('/login')));
      expect(urlOf(result)).toBe('/mi-ruta');
    });
  });
});
