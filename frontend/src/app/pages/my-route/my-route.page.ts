import { HttpErrorResponse } from '@angular/common/http';
import {
  ChangeDetectionStrategy,
  Component,
  OnInit,
  computed,
  inject,
  signal,
} from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { describeError } from '../../core/api-error';
import { ApiService } from '../../core/api.service';
import { AuthStore } from '../../core/auth.store';
import { DoneStops } from '../../core/done-stops';
import { driverToMapRoute, formatDay, formatKm, formatTime, windowLabel } from '../../core/domain';
import { DriverRoute, Warehouse } from '../../core/models';
import { RouteMapComponent } from '../../features/map/route-map.component';

type View = 'loading' | 'ready' | 'empty' | 'unassigned' | 'error';

/** La ruta del repartidor: su plan del día, parada a parada, con el mapa y el avance de las entregas. */
@Component({
  selector: 'app-my-route-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouteMapComponent],
  templateUrl: './my-route.page.html',
  styleUrl: './my-route.page.css',
})
export class MyRoutePage implements OnInit {
  private readonly api = inject(ApiService);
  private readonly doneStops = inject(DoneStops);
  private readonly auth = inject(AuthStore);

  protected readonly day = formatDay;
  protected readonly km = formatKm;
  protected readonly time = formatTime;
  protected readonly window = windowLabel;

  protected readonly view = signal<View>('loading');
  protected readonly route = signal<DriverRoute | null>(null);
  protected readonly message = signal('');
  protected readonly selectedStopId = signal<string | null>(null);
  protected readonly done = signal<ReadonlySet<string>>(new Set());

  protected readonly mapRoutes = computed(() => {
    const route = this.route();
    return route ? [driverToMapRoute(route)] : [];
  });

  /** El almacén como lo espera el mapa. */
  protected readonly depot = computed<Warehouse | null>(() => {
    const route = this.route();
    return route
      ? {
          id: '',
          name: route.depot.name,
          address: route.depot.address,
          location: route.depot.location,
          createdAt: '',
        }
      : null;
  });

  protected readonly delivered = computed(() => {
    const route = this.route();
    return route ? route.stops.filter((stop) => this.done().has(stop.id)).length : 0;
  });

  /** La siguiente parada sin entregar (la que toca ahora). */
  protected readonly nextStopId = computed(
    () => this.route()?.stops.find((stop) => !this.done().has(stop.id))?.id ?? null,
  );

  ngOnInit(): void {
    void this.load();
  }

  protected async load(): Promise<void> {
    this.view.set('loading');
    this.message.set('');
    try {
      const route = await firstValueFrom(this.api.myRoute());
      this.route.set(route);
      this.done.set(this.doneStops.load(this.scope(), route.jobId));
      this.view.set('ready');
    } catch (error) {
      const problem = describeError(error);
      this.message.set(problem.message);
      const status = error instanceof HttpErrorResponse ? error.status : 0;
      this.view.set(status === 404 ? 'empty' : status === 409 ? 'unassigned' : 'error');
    }
  }

  protected toggle(stopId: string): void {
    const route = this.route();
    if (route) {
      this.done.set(this.doneStops.toggle(this.scope(), route.jobId, stopId));
    }
  }

  /** Las marcas son de este usuario: otro repartidor en el mismo dispositivo no las ve. */
  private scope(): string {
    return this.auth.user()?.id ?? 'anonimo';
  }

  protected select(stopId: string): void {
    this.selectedStopId.set(this.selectedStopId() === stopId ? null : stopId);
  }
}
