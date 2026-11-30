import { ChangeDetectionStrategy, Component, effect, inject, untracked } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { AuthStore } from './core/auth.store';
import { JobsStore } from './core/jobs.store';
import { PlanStore } from './core/plan.store';

/**
 * Armazón común: la barra de navegación (que depende del rol) y la pantalla activa. Los datos de gestión solo se
 * cargan para el coordinador; al cerrar sesión se olvidan, para que no los vea el siguiente usuario de la pestaña.
 */
@Component({
  selector: 'app-root',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterOutlet, RouterLink, RouterLinkActive],
  templateUrl: './app.html',
  styleUrl: './app.css',
})
export class App {
  protected readonly store = inject(PlanStore);
  protected readonly auth = inject(AuthStore);
  private readonly jobs = inject(JobsStore);
  private readonly router = inject(Router);

  constructor() {
    effect(() => {
      const coordinator = this.auth.isCoordinator();
      const signedIn = this.auth.authenticated();
      untracked(() => {
        if (coordinator) {
          void this.store.load();
        } else if (!signedIn) {
          this.store.reset();
          this.jobs.reset();
        }
      });
    });
  }

  protected logout(): void {
    this.auth.logout();
    void this.router.navigate(['/']);
  }
}
