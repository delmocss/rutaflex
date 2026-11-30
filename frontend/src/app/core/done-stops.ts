import { Injectable, InjectionToken, inject } from '@angular/core';

/**
 * Dónde se recuerdan las entregas marcadas como hechas. `localStorage`: el repartidor puede cerrar la pestaña o
 * recargar con mala cobertura y no pierde su avance. Es solo de este dispositivo: la API no lo recibe.
 */
export const DONE_STORAGE = new InjectionToken<Pick<Storage, 'getItem' | 'setItem'>>(
  'DONE_STORAGE',
  {
    providedIn: 'root',
    factory: () => localStorage,
  },
);

/** Paradas que el repartidor ha marcado como entregadas, por plan (un plan nuevo empieza de cero). */
@Injectable({ providedIn: 'root' })
export class DoneStops {
  private readonly storage = inject(DONE_STORAGE);

  load(jobId: string): Set<string> {
    try {
      const raw = this.storage.getItem(this.key(jobId));
      const parsed: unknown = raw ? JSON.parse(raw) : [];
      return new Set(
        Array.isArray(parsed) ? parsed.filter((id): id is string => typeof id === 'string') : [],
      );
    } catch {
      return new Set();
    }
  }

  /** Marca o desmarca una parada y devuelve el conjunto nuevo. */
  toggle(jobId: string, stopId: string): Set<string> {
    const done = this.load(jobId);
    if (!done.delete(stopId)) {
      done.add(stopId);
    }
    try {
      this.storage.setItem(this.key(jobId), JSON.stringify([...done]));
    } catch {
      // Sin almacenamiento: la marca vale solo mientras la página siga abierta.
    }
    return done;
  }

  private key(jobId: string): string {
    return `rutaflex.done.${jobId}`;
  }
}
