import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { describeError } from '../../core/api-error';
import { ApiService } from '../../core/api.service';
import { AuthStore, homeFor } from '../../core/auth.store';

/** Credenciales públicas de las cuentas de demostración (solo existen si la API se arranca en modo demo). */
const DEMO = { password: 'rutaflex-demo', coordinator: 'coordinador', driver: 'repartidor1' };

/** Un destino interno y seguro tras entrar: nunca una URL externa (evita redirecciones abiertas). */
export function safeReturnUrl(value: string | null | undefined): string | null {
  return value && value.startsWith('/') && !value.startsWith('//') && !value.includes('\\')
    ? value
    : null;
}

@Component({
  selector: 'app-login-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, RouterLink],
  templateUrl: './login.page.html',
  styleUrl: './login.page.css',
})
export class LoginPage implements OnInit {
  private readonly auth = inject(AuthStore);
  private readonly api = inject(ApiService);
  private readonly router = inject(Router);

  protected readonly form = { username: '', password: '' };
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly demo = signal(false);
  protected readonly expired = signal(false);

  private target: string | null = null;

  async ngOnInit(): Promise<void> {
    const params = this.router.parseUrl(this.router.url).queryParams;
    this.target = safeReturnUrl(params['returnUrl']);
    this.expired.set(params['expired'] === '1');
    try {
      this.demo.set((await firstValueFrom(this.api.authConfig())).demo);
    } catch {
      this.demo.set(false); // sin API no hay demo que ofrecer; el login mostrará el error al intentarlo
    }
  }

  protected async submit(): Promise<void> {
    await this.signIn(this.form.username, this.form.password);
  }

  protected async enterAs(kind: 'coordinator' | 'driver'): Promise<void> {
    await this.signIn(DEMO[kind], DEMO.password);
  }

  private async signIn(username: string, password: string): Promise<void> {
    if (this.busy()) {
      return;
    }
    this.busy.set(true);
    this.error.set('');
    try {
      const user = await this.auth.login(username.trim(), password);
      // Se respeta el destino pedido solo si el rol puede verlo; si no, a la pantalla de su rol.
      const destination =
        this.target && this.allowed(user.role, this.target) ? this.target : homeFor(user.role);
      await this.router.navigateByUrl(destination);
    } catch (error) {
      this.error.set(this.message(error));
      this.form.password = '';
    } finally {
      this.busy.set(false);
    }
  }

  /** Las rutas del coordinador no valen para un repartidor y al revés: un enlace viejo no debe rebotar. */
  private allowed(role: 'COORDINADOR' | 'REPARTIDOR', url: string): boolean {
    const driverOnly = url.startsWith('/mi-ruta');
    const managerOnly = ['/planificacion', '/resultados', '/datos'].some((prefix) =>
      url.startsWith(prefix),
    );
    return role === 'REPARTIDOR' ? !managerOnly : !driverOnly;
  }

  private message(error: unknown): string {
    if (error instanceof HttpErrorResponse && error.status === 429) {
      const seconds = Number(error.headers.get('Retry-After'));
      return Number.isFinite(seconds) && seconds > 0
        ? `Demasiados intentos fallidos. Vuelve a probar en ${seconds} segundos.`
        : describeError(error).message;
    }
    return describeError(error).message;
  }
}
