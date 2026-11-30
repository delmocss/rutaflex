import { TestBed } from '@angular/core/testing';
import { describeError } from './api-error';
import { DONE_STORAGE, DoneStops } from './done-stops';
import { driverToMapRoute, ROUTE_COLORS } from './domain';
import { DriverRoute } from './models';
import { safeReturnUrl } from '../pages/login/login.page';
import { HttpErrorResponse } from '@angular/common/http';

class FakeStorage {
  readonly data = new Map<string, string>();
  fail = false;
  getItem(key: string): string | null {
    if (this.fail) {
      throw new Error('denied');
    }
    return this.data.get(key) ?? null;
  }
  setItem(key: string, value: string): void {
    if (this.fail) {
      throw new Error('denied');
    }
    this.data.set(key, value);
  }
}

describe('DoneStops', () => {
  let storage: FakeStorage;
  let done: DoneStops;

  beforeEach(() => {
    storage = new FakeStorage();
    TestBed.configureTestingModule({ providers: [{ provide: DONE_STORAGE, useValue: storage }] });
    done = TestBed.inject(DoneStops);
  });

  it('marca y desmarca una parada, y lo recuerda', () => {
    expect([...done.toggle('ana', 'job1', 's1')]).toEqual(['s1']);
    expect([...done.toggle('ana', 'job1', 's2')].sort()).toEqual(['s1', 's2']);
    expect([...done.toggle('ana', 'job1', 's1')]).toEqual(['s2']);
    expect([...done.load('ana', 'job1')]).toEqual(['s2']);
  });

  it('cada plan tiene su propio avance: uno nuevo empieza de cero', () => {
    done.toggle('ana', 'job1', 's1');

    expect(done.load('ana', 'job2').size).toBe(0);
  });

  it('en un dispositivo compartido, un repartidor no ve el avance de otro', () => {
    done.toggle('ana', 'job1', 's1');
    done.toggle('luis', 'job1', 's2');

    expect([...done.load('ana', 'job1')]).toEqual(['s1']);
    expect([...done.load('luis', 'job1')]).toEqual(['s2']);
    expect(done.load('rosa', 'job1').size).toBe(0);
  });

  it('un valor guardado corrupto o con otro formato no rompe nada', () => {
    const key = 'rutaflex.done.ana.job1';
    storage.data.set(key, '{rota');
    expect(done.load('ana', 'job1').size).toBe(0);
    storage.data.set(key, JSON.stringify({ no: 'es lista' }));
    expect(done.load('ana', 'job1').size).toBe(0);
    storage.data.set(key, JSON.stringify(['ok', 5, null, 'tambien']));
    expect([...done.load('ana', 'job1')]).toEqual(['ok', 'tambien']);
  });

  it('sin almacenamiento sigue funcionando (sin recordar)', () => {
    storage.fail = true;

    expect(() => done.toggle('ana', 'job1', 's1')).not.toThrow();
    expect(done.load('ana', 'job1').size).toBe(0);
  });
});

describe('driverToMapRoute', () => {
  const route: DriverRoute = {
    jobId: 'j1',
    deliveryDate: '2026-12-14',
    calculatedAt: '2026-12-14T10:00:00Z',
    vehicle: {
      id: 'v1',
      name: 'Furgoneta 1',
      capacityParcels: 60,
      shiftStart: '08:00:00',
      shiftEnd: '15:00:00',
    },
    depot: { name: 'Almacén', address: 'Valdemoro', location: { lat: 40.19, lon: -3.65 } },
    distanceKm: 12.5,
    parcels: 5,
    outdated: false,
    stops: [
      {
        sequence: 1,
        id: 's1',
        address: 'Calle Uno',
        location: { lat: 40.2, lon: -3.7 },
        parcels: 2,
        windowStart: '09:00:00',
        windowEnd: '11:00:00',
        estimatedArrival: '09:10:00',
      },
      {
        sequence: 2,
        id: 's2',
        address: 'Calle Dos',
        location: { lat: 40.3, lon: -3.7 },
        parcels: 3,
        windowStart: null,
        windowEnd: null,
        estimatedArrival: '09:40:00',
      },
    ],
  };

  it('convierte la ruta del repartidor al formato del mapa', () => {
    const mapRoute = driverToMapRoute(route);

    expect(mapRoute).toMatchObject({
      id: 'v1',
      name: 'Furgoneta 1',
      color: ROUTE_COLORS[0],
      km: 12.5,
      parcels: 5,
      capacity: 60,
    });
    expect(mapRoute.depot).toEqual({ lat: 40.19, lon: -3.65 });
    expect(mapRoute.stops.map((s) => [s.sequence, s.arrival, s.window])).toEqual([
      [1, '09:10', '09:00 - 11:00'],
      [2, '09:40', null],
    ]);
  });
});

describe('safeReturnUrl', () => {
  it.each([
    ['/datos', '/datos'],
    ['/planificacion?x=1', '/planificacion?x=1'],
  ])('acepta el destino interno %s', (value, expected) =>
    expect(safeReturnUrl(value)).toBe(expected),
  );

  it.each([
    ['https://malo.example'],
    ['//malo.example'],
    ['/\\malo.example'],
    ['javascript:alert(1)'],
    ['datos'],
    [''],
    [null],
    [undefined],
  ])('rechaza %s (no se redirige fuera de la aplicación)', (value) =>
    expect(safeReturnUrl(value)).toBeNull(),
  );
});

describe('mensajes de sesión', () => {
  const http = (status: number, error: unknown, headers?: Record<string, string>) =>
    new HttpErrorResponse({ status, error, headers: headers as never });

  it('credenciales incorrectas', () => {
    expect(describeError(http(401, { detail: 'Invalid username or password' })).message).toBe(
      'Usuario o contraseña incorrectos.',
    );
  });

  it('una sesión caducada o inválida', () => {
    expect(describeError(http(401, { detail: 'Authentication is required' })).message).toContain(
      'sesión ha caducado',
    );
    expect(describeError(http(401, null)).message).toContain('sesión ha caducado');
  });

  it('sin permiso', () => {
    expect(
      describeError(http(403, { detail: 'You do not have permission to do this' })).message,
    ).toBe('No tienes permiso para hacer esto.');
  });

  it('demasiados intentos', () => {
    expect(
      describeError(http(429, { detail: 'Too many failed attempts, try again later' })).message,
    ).toContain('Demasiados intentos');
  });

  it.each([
    ['No vehicle is assigned to your account', 'no tiene furgoneta asignada'],
    ['There is no route for your vehicle yet', 'Todavía no hay ruta'],
    ['You cannot delete your own account', 'No puedes borrar tu propia cuenta'],
    ['You cannot delete the last coordinator', 'último coordinador'],
  ])('traduce «%s»', (english, expected) => {
    expect(describeError(http(409, { detail: english })).message).toContain(expected);
  });

  it('los errores de campo de un usuario nuevo salen en español', () => {
    const problem = describeError(
      http(400, {
        detail: 'Validation failed',
        errors: {
          username: 'may only contain letters, digits, dots, hyphens and underscores',
          password: 'size must be between 8 and 72',
        },
      }),
    );
    expect(problem.details).toEqual([
      'username: solo puede tener letras, números, puntos, guiones y guiones bajos',
      'password: debe tener entre 8 y 72 caracteres',
    ]);
  });
});
