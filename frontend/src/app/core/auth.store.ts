import { Injectable, InjectionToken, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { ApiService } from './api.service';
import { AuthUser, Role } from './models';

/**
 * Dónde se guarda la sesión. Por defecto, `sessionStorage`: dura lo que la pestaña y no se comparte con otras
 * (a diferencia de `localStorage`), así que cerrar la pestaña cierra la sesión. Es un token en JavaScript, o sea
 * que un fallo XSS podría leerlo; la alternativa (cookie httpOnly) pide cambios en la API y CSRF. Se acepta
 * porque la sesión es corta (8 h), no hay HTML de usuarios sin escapar y es un proyecto sin datos sensibles.
 */
export const SESSION_STORAGE = new InjectionToken<
  Pick<Storage, 'getItem' | 'setItem' | 'removeItem'>
>('SESSION_STORAGE', { providedIn: 'root', factory: () => sessionStorage });

const KEY = 'rutaflex.session';

interface Session {
  token: string;
  /** ISO. */
  expiresAt: string;
  user: AuthUser;
}

/** La pantalla de inicio de cada rol. */
export function homeFor(role: Role): string {
  return role === 'COORDINADOR' ? '/planificacion' : '/mi-ruta';
}

/**
 * La sesión del usuario: quién es, su token y cuándo caduca. Se restaura al recargar la página mientras el
 * token no haya caducado; el servidor sigue siendo quien decide (un token de un usuario borrado devuelve 401 y
 * el interceptor cierra la sesión).
 */
@Injectable({ providedIn: 'root' })
export class AuthStore {
  private readonly api = inject(ApiService);
  private readonly storage = inject(SESSION_STORAGE);

  private readonly state = signal<Session | null>(this.restore());

  readonly user = computed(() => this.state()?.user ?? null);
  readonly token = computed(() => this.state()?.token ?? null);
  readonly authenticated = computed(() => this.state() !== null);
  readonly isCoordinator = computed(() => this.user()?.role === 'COORDINADOR');
  readonly isDriver = computed(() => this.user()?.role === 'REPARTIDOR');

  /** Inicia sesión; si las credenciales no valen, lanza el HttpErrorResponse de la API (401 o 429). */
  async login(username: string, password: string): Promise<AuthUser> {
    const result = await firstValueFrom(this.api.login(username, password));
    const session: Session = {
      token: result.accessToken,
      expiresAt: result.expiresAt,
      user: result.user,
    };
    this.state.set(session);
    this.persist(session);
    return result.user;
  }

  logout(): void {
    this.state.set(null);
    this.persist(null);
  }

  /** La API ha dicho que el token ya no vale (caducado, usuario borrado...): se cierra la sesión. */
  expire(): void {
    this.logout();
  }

  private persist(session: Session | null): void {
    try {
      if (session) {
        this.storage.setItem(KEY, JSON.stringify(session));
      } else {
        this.storage.removeItem(KEY);
      }
    } catch {
      // Almacenamiento no disponible (modo privado estricto...): la sesión vive solo en memoria.
    }
  }

  private restore(): Session | null {
    try {
      const raw = this.storage.getItem(KEY);
      if (!raw) {
        return null;
      }
      const session = JSON.parse(raw) as Partial<Session>;
      const valid =
        typeof session.token === 'string' &&
        typeof session.expiresAt === 'string' &&
        !!session.user &&
        typeof session.user.username === 'string' &&
        (session.user.role === 'COORDINADOR' || session.user.role === 'REPARTIDOR') &&
        Date.parse(session.expiresAt) > Date.now();
      if (!valid) {
        this.storage.removeItem(KEY);
        return null;
      }
      return session as Session;
    } catch {
      this.persist(null); // JSON roto: se borra para no volver a tropezar con él
      return null;
    }
  }
}
