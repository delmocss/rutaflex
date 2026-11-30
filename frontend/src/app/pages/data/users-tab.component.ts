import {
  ChangeDetectionStrategy,
  Component,
  OnInit,
  computed,
  inject,
  signal,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { firstValueFrom } from 'rxjs';
import { describeError } from '../../core/api-error';
import { ApiService } from '../../core/api.service';
import { AuthStore } from '../../core/auth.store';
import { AuthUser, Role } from '../../core/models';
import { PlanStore } from '../../core/plan.store';

const EMPTY = { username: '', password: '', role: 'REPARTIDOR' as Role, vehicleId: '' };

/** Cuentas de acceso: el coordinador da de alta repartidores (con su furgoneta) y otros coordinadores. */
@Component({
  selector: 'app-users-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule],
  template: `
    <div class="layout">
      <div class="card table-card">
        <table>
          <thead>
            <tr>
              <th scope="col">Usuario</th>
              <th scope="col">Rol</th>
              <th scope="col">Furgoneta</th>
              <th scope="col"><span class="sr-only">Acciones</span></th>
            </tr>
          </thead>
          <tbody>
            @for (user of users(); track user.id) {
              <tr>
                <td>
                  {{ user.username }}
                  @if (user.id === auth.user()?.id) {
                    <span class="chip">tú</span>
                  }
                </td>
                <td>
                  <span class="chip" [class.info]="user.role === 'COORDINADOR'">
                    {{ user.role === 'COORDINADOR' ? 'Coordinador' : 'Repartidor' }}
                  </span>
                </td>
                <td>{{ vehicleName(user.vehicleId) }}</td>
                <td class="row-actions">
                  @if (user.id === auth.user()?.id) {
                    <span class="hint">—</span>
                  } @else if (confirming() === user.id) {
                    <span class="confirm">¿Eliminar?</span>
                    <button type="button" class="btn-link danger" (click)="remove(user)">
                      Sí, eliminar
                    </button>
                    <button type="button" class="btn-link" (click)="confirming.set(null)">
                      No
                    </button>
                  } @else {
                    <button
                      type="button"
                      class="btn-link danger"
                      [disabled]="busy()"
                      (click)="confirming.set(user.id)"
                    >
                      Eliminar
                    </button>
                  }
                </td>
              </tr>
            } @empty {
              <tr>
                <td colspan="4" class="empty">No hay usuarios.</td>
              </tr>
            }
          </tbody>
        </table>
      </div>

      <form class="card form" (ngSubmit)="save()" #f="ngForm">
        <h3>Nuevo usuario</h3>
        <label class="field">
          Usuario
          <input
            type="text"
            name="username"
            [(ngModel)]="form.username"
            required
            minlength="3"
            maxlength="50"
            autocomplete="off"
            autocapitalize="none"
          />
        </label>
        <label class="field">
          Contraseña (mínimo 8 caracteres)
          <input
            type="password"
            name="password"
            [(ngModel)]="form.password"
            required
            minlength="8"
            maxlength="72"
            autocomplete="new-password"
          />
        </label>
        <label class="field">
          Rol
          <select name="role" [(ngModel)]="form.role">
            <option value="REPARTIDOR">Repartidor</option>
            <option value="COORDINADOR">Coordinador</option>
          </select>
        </label>
        @if (form.role === 'REPARTIDOR') {
          <label class="field">
            Furgoneta
            <select name="vehicleId" [(ngModel)]="form.vehicleId">
              <option value="">Sin asignar todavía</option>
              @for (vehicle of availableVehicles(); track vehicle.id) {
                <option [value]="vehicle.id">{{ vehicle.name }}</option>
              }
            </select>
          </label>
          <p class="hint">Cada furgoneta tiene como mucho un repartidor.</p>
        }

        @if (error()) {
          <div class="alert" role="alert">{{ error() }}</div>
        }

        <div class="actions">
          <button type="submit" class="btn btn-primary" [disabled]="busy() || f.invalid">
            {{ busy() ? 'Guardando…' : 'Crear usuario' }}
          </button>
        </div>
      </form>
    </div>
  `,
  styleUrl: './data-forms.css',
})
export class UsersTabComponent implements OnInit {
  private readonly api = inject(ApiService);
  private readonly plan = inject(PlanStore);
  protected readonly auth = inject(AuthStore);

  protected readonly users = signal<AuthUser[]>([]);
  protected readonly form = { ...EMPTY };
  protected readonly confirming = signal<string | null>(null);
  protected readonly busy = signal(false);
  protected readonly error = signal('');

  /** Furgonetas que todavía no tienen repartidor. */
  protected readonly availableVehicles = computed(() => {
    const taken = new Set(this.users().map((user) => user.vehicleId));
    return this.plan.vehicles().filter((vehicle) => !taken.has(vehicle.id));
  });

  ngOnInit(): void {
    void this.run(async () => undefined);
  }

  protected vehicleName(id: string | null): string {
    return id ? (this.plan.vehicles().find((vehicle) => vehicle.id === id)?.name ?? '—') : '—';
  }

  protected async save(): Promise<void> {
    await this.run(async () => {
      await firstValueFrom(
        this.api.createUser({
          username: this.form.username.trim(),
          password: this.form.password,
          role: this.form.role,
          vehicleId:
            this.form.role === 'REPARTIDOR' && this.form.vehicleId ? this.form.vehicleId : null,
        }),
      );
      Object.assign(this.form, EMPTY);
    });
  }

  protected async remove(user: AuthUser): Promise<void> {
    this.confirming.set(null);
    await this.run(async () => {
      await firstValueFrom(this.api.deleteUser(user.id));
    });
  }

  /** Ejecuta la acción y recarga la lista; un fallo se muestra en español. */
  private async run(action: () => Promise<void>): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    try {
      await action();
      this.users.set(await firstValueFrom(this.api.users()));
    } catch (error) {
      const problem = describeError(error);
      this.error.set([problem.message, ...problem.details].join(' '));
    } finally {
      this.busy.set(false);
    }
  }
}
