# RutaFlex UI

Interfaz de RutaFlex: portada, inicio de sesión con dos roles, planificación (optimizar un día y ver las rutas sobre el mapa), historial de resultados, gestión de los datos y la vista «Mi ruta» del repartidor. Angular 21 (componentes standalone, signals y rutas con carga diferida) + Leaflet sobre teselas de OpenStreetMap.

## Ejecutarla

Necesita la API (`localhost:8080`) y, para optimizar, el optimizador (ver el README de la raíz). En desarrollo, `proxy.conf.json` reenvía `/api` a la API, así que no hace falta CORS.

```bash
npm install
npm start          # http://localhost:4200
```

## Scripts

| Comando | Qué hace |
|---|---|
| `npm start` | Servidor de desarrollo con proxy a la API |
| `npm run build` | Build de producción en `dist/` |
| `npm test` | Tests unitarios (Vitest) |
| `npm run format:check` | Comprueba el formato (Prettier) |

## Estructura

```
src/app/
├── core/          # modelos, cliente HTTP, estados (signals), lógica de dominio y traducción de errores
│   ├── plan.store.ts   # almacén, flota, días y paradas del día elegido
│   ├── jobs.store.ts   # optimizaciones: lanzar, seguir hasta que terminan, historial
│   ├── auth.store.ts   # sesión (sessionStorage), rol, inicio y cierre de sesión
│   ├── auth.interceptor.ts  # añade el token a /api/ y cierra la sesión ante un 401
│   └── auth.guard.ts   # guardas por rol (la API sigue siendo quien decide)
├── features/
│   ├── map/       # mapa Leaflet: paradas, rutas por color, selección y encuadre
│   └── sidebar/   # resumen, flota, lista de paradas e importación CSV
├── pages/         # una carpeta por vista (landing, login, planning, results, data, my-route)
└── app.*          # armazón: navegación y salida de la vista activa
```

## Decisiones

- **Estados con control de respuestas obsoletas.** Cada operación que cambia lo que se mira lleva un número de orden; si cuando llega una respuesta ya se ha pedido otra cosa (otro día, otro trabajo), se descarta. Los tests lo cubren y se comprobó por mutación que quitar cualquiera de esas protecciones hace fallar alguno.
- **Seguimiento de un trabajo.** Mientras está en cola o calculando se consulta cada 1,5 s; se detiene solo al terminar, al cambiar de pantalla o al mirar otro trabajo.
- **Resultado desactualizado.** Un resultado solo lleva ids; si las paradas del día cambian después de calcularlo, la pantalla lo dice y no dibuja rutas que ya no cuadran.
- **Los trazados son líneas rectas** entre paradas: no hay red viaria, así que no son los recorridos reales por calle.

- **La interfaz no es la barrera.** Las guardas y los menús por rol solo evitan mostrar pantallas que no sirven; si alguien se salta la interfaz, la API responde 401 o 403. Tras un 401 con sesión, el interceptor la cierra y lleva a entrar recordando dónde estaba (solo a destinos internos: no se redirige a URLs externas).
- **Al cerrar sesión se olvidan los datos** de gestión que había en memoria, para que no los vea el siguiente usuario de la pestaña.

## Notas

- Las teselas son las públicas de OpenStreetMap (con su atribución): valen para desarrollo y demo, no para mucho tráfico.
- Los mensajes de la API están en inglés; `core/api-error.ts` traduce los conocidos (incluidos los motivos de un cálculo fallido) y muestra el resto tal cual.
- Se usa Angular 21 porque Angular 22 exige Node 24.15 o superior.
