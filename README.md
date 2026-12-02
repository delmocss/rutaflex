# RutaFlex

[![CI](https://github.com/delmocss/rutaflex/actions/workflows/ci.yml/badge.svg)](https://github.com/delmocss/rutaflex/actions/workflows/ci.yml)

Optimización de rutas de reparto para una pequeña empresa de paquetería: recibe las paradas del día y la flota disponible y devuelve **una ruta por furgoneta** que respeta capacidad y franjas horarias.

> Estado: **MVP completo** (fases 1-4, 6 y 7), con tests de extremo a extremo y CI en verde. No hay demo en línea (se pensó una VM gratuita y se descartó para no asumir ningún coste): se arranca en local con tres comandos, ver [Demo en local](#demo-en-local-con-un-solo-compose), y `deploy/` deja lista la instalación en cualquier VM con Docker.

| Fase | Contenido | Estado |
|---|---|---|
| 1 | Esqueleto: Maven multi-módulo, `docker compose`, Flyway, CI | ✅ |
| 2 | Almacén, furgonetas y paradas (PostGIS), importación CSV, dataset de ejemplo | ✅ |
| 2b | UI (Angular + Leaflet): portada, planificación con rutas sobre el mapa, historial de resultados y gestión de datos (sin login todavía) | ✅ |
| 3 | Optimizador con Timefold (resuelve solo, sin Kafka): restricciones y comparación con la línea base | ✅ |
| 4 | Kafka: trabajo asíncrono con estado (202 + id), consumidores idempotentes, test de extremo a extremo | ✅ |
| 5 | Opcionales de Kafka: patrón outbox en la API y dead letter (`<topic>.DLT`) con reintentos en ambos servicios | ✅ |
| 6 | Medición honesta y reproducible de los km ahorrados, y métricas Micrometer | ✅ |
| 7 | Login con JWT y dos roles (COORDINADOR / REPARTIDOR) en el backend y en la UI, con la vista «Mi ruta» del repartidor | ✅ |
| 8 | Despliegue: imágenes Docker, Compose de producción con HTTPS automático (Caddy) y guía para una VM. Probado en local; sin instancia pública | ✅ |
| 9 | Documentación y presentación | ✅ |

## Interfaz

![Demo: entrar, optimizar un día, ver los resultados y la ruta del repartidor](docs/images/demo.gif)

_Grabación de la demo local: entrar como coordinador, optimizar el día, revisar los resultados y, como repartidor, ver «Mi ruta»._

Angular 21 + Leaflet (`frontend/`), con cuatro vistas y una paleta cálida y apagada:

| Vista | Qué hace |
|---|---|
| **Inicio** | Portada: qué es RutaFlex, cómo funciona, qué restricciones respeta, la medición (con su advertencia) y el stack |
| **Planificación** | Elige un día y pulsa **Optimizar**: se ve el avance (en cola → calculando → completado) y las rutas aparecen sobre el mapa, cada furgoneta de un color con el orden de sus paradas; al pulsar una ruta se resalta |
| **Resultados** | Historial de optimizaciones y, de cada una, los km optimizados y sin optimizar, el ahorro, el mapa y una tabla por furgoneta con la hora estimada y la franja de cada parada |
| **Datos** | Alta, edición y borrado de paradas (por día), furgonetas, almacén y usuarios, más la importación CSV |
| **Entrar** | Inicio de sesión. En modo demo, botones para entrar como coordinador o como repartidor sin escribir nada |
| **Mi ruta** *(repartidor)* | Su ruta del día: paradas en orden con hora estimada, bultos y franja, el mapa de su furgoneta y casillas para marcar lo entregado (se guardan solo en ese dispositivo) |

![Inicio](docs/images/ui-inicio.png)
![Planificación: rutas por furgoneta sobre el mapa](docs/images/ui-planificacion.png)
![Resultados: comparación de km y detalle por furgoneta](docs/images/ui-resultados.png)
![Gestión de usuarios](docs/images/ui-usuarios.png)
![Entrar, con la demostración](docs/images/ui-login.png)
![Mi ruta, la vista del repartidor en el móvil](docs/images/ui-mi-ruta.png)

Cuida los detalles de uso: los mensajes de la API se muestran en español (también el motivo de un cálculo fallido); si cambias las paradas de un día después de optimizar, avisa de que el resultado ya no es vigente en vez de dibujar rutas que no cuadran; los trazados son líneas rectas entre paradas (no hay red viaria) y así se indica. Detalles en [`frontend/README.md`](frontend/README.md).

```bash
docker compose up -d
RUTAFLEX_SAMPLE_DATA_ENABLED=true RUTAFLEX_DEMO_USERS=true mvn -pl route-api spring-boot:run   # API con datos y cuentas de ejemplo
mvn -pl optimizer-service spring-boot:run                                                      # el optimizador (para poder pulsar «Optimizar»)
cd frontend && npm install && npm start                                                        # http://localhost:4200
```

Con `RUTAFLEX_DEMO_USERS=true` existen estas cuentas, **de contraseña pública** (`rutaflex-demo`): `coordinador` y `repartidor1`…`repartidor4` (uno por furgoneta). Es solo para enseñar el proyecto: no se debe activar donde haya datos reales.

## Demo en local con un solo Compose

Levanta todo (PostGIS, Kafka, API, optimizador y la web con Caddy) sin instalar Java ni Node, solo con Docker:

```bash
cp deploy/.env.example deploy/.env      # y en deploy/.env: SITE_ADDRESS=:80, POSTGRES_PASSWORD=..., RUTAFLEX_JWT_SECRET=<32+ caracteres>
docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env up -d --build
# http://localhost  ->  entra como `coordinador` / `rutaflex-demo` y pulsa «Optimizar»
```

Con los datos de ejemplo, la demo arranca ya con una primera optimización calculada (tarda unos 35 s), así que el repartidor ve su ruta desde el principio. `docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env down -v` borra todo lo que hayas cambiado y vuelve al estado inicial. La primera construcción tarda unos minutos. Toda la pila ocupa unos 1,2 GB de RAM. Para una VM con dominio o IP pública, [`deploy/README.md`](deploy/README.md) explica la instalación con HTTPS.

## Arquitectura

Dos servicios Spring Boot en un mismo repositorio que **solo se hablan a través de Kafka**. La API es la única que toca la base de datos.

```mermaid
flowchart LR
    UI[Frontend Angular] -->|REST| API[route-api]
    API -->|SQL| DB[(PostgreSQL + PostGIS)]
    API -->|optimization.requested| K{{Kafka}}
    K -->|optimization.requested| OPT[optimizer-service<br/>Timefold]
    OPT -->|optimization.completed| K
    OPT -->|optimization.started| K
    K -->|optimization.completed| API
    K -->|optimization.failed| API
```

| Módulo | Qué es |
|---|---|
| `common-events` | Contrato entre servicios: nombres de topics y eventos. Java puro, sin Spring. |
| `route-api` | API REST y dueña de los datos (Flyway + PostGIS). Pide las optimizaciones y guarda su estado y resultado. |
| `optimizer-service` | Consume el problema, calcula las rutas y publica el resultado. Sin base de datos. |
| `frontend` | UI Angular + Leaflet (no es un módulo Maven). |
| `e2e-tests` | Prueba de extremo a extremo: PostGIS y Kafka reales y los dos servicios empaquetados, cada uno en su proceso. |

## Stack

Java 21 · Spring Boot 3.5 · Maven multi-módulo · PostgreSQL 16 + PostGIS · Flyway · Apache Kafka (modo KRaft) · Timefold Solver 1.x · JUnit 5 + Testcontainers · Angular 21 + Leaflet.

Timefold 1.x y no 2.x porque la línea 2.x exige Spring Boot 4 y este proyecto usa Spring Boot 3.

## Ejecutarlo en local

Requisitos: JDK 21, Maven 3.9+ y Docker.

```bash
docker compose up -d                       # PostGIS + Kafka + topics
mvn -B verify                              # compila y pasa todos los tests

mvn -pl route-api spring-boot:run          # http://localhost:8080/actuator/health
mvn -pl optimizer-service spring-boot:run  # http://localhost:8081/actuator/health
```

Con la API, el optimizador, PostGIS y Kafka en marcha (y los datos de ejemplo cargados, ver más abajo):

```bash
curl -i -X POST localhost:8080/api/optimizations -H 'Content-Type: application/json' \
     -d '{"deliveryDate": "2026-12-14"}'      # 202 + Location: /api/optimizations/{id}
curl localhost:8080/api/optimizations/{id}    # QUEUED -> RUNNING -> COMPLETED (con las rutas)
```

`docker compose down -v` lo para y borra los datos.

## API de datos (`route-api`)

Todas las rutas (salvo el login) exigen sesión y rol COORDINADOR; ver [Seguridad](#seguridad). Los errores salen como `application/problem+json` (RFC 7807) y los mensajes de validación siempre en inglés.

| Método y ruta | Qué hace |
|---|---|
| `POST /api/warehouses` · `GET /api/warehouses` · `GET/PUT/DELETE /api/warehouses/{id}` | Almacén (punto de salida). No se puede borrar si tiene trabajos de optimización (409). |
| `POST/GET /api/warehouses/{id}/vehicles` · `GET/PUT/DELETE /api/vehicles/{id}` | Furgonetas: capacidad en bultos y jornada. Nombre único por almacén. |
| `POST /api/stops` · `GET /api/stops?date=` · `GET/PUT/DELETE /api/stops/{id}` | Paradas de un día, con franja horaria opcional (completa o ninguna). |
| `GET /api/stops/dates` | Días con paradas, con totales de paradas y bultos. |
| `DELETE /api/stops?date=` | Borra todas las paradas de un día. |
| `POST /api/stops/import?date=&replace=` | Importa un CSV (campo `file`). Todo o nada. |

### Importación CSV

```csv
address,lat,lon,parcels,window_start,window_end
"Calle Mayor 1, Pinto",40.2428,-3.6997,3,09:00,11:00
Calle Real 5 Getafe,40.3057,-3.7329,1,,
```

UTF-8 estricto (con o sin BOM; si el fichero está en ANSI/Windows-1252 se rechaza en vez de guardar acentos corruptos), separador coma, decimales con punto (sin exponentes ni `NaN`). Columnas obligatorias: `address`, `lat`, `lon`, `parcels`; opcionales `window_start` y `window_end` (HH:mm, ambas o ninguna). El orden de las columnas y las mayúsculas dan igual. **Si una sola fila es inválida no se importa ninguna**, y la respuesta lista cada problema con su línea del fichero (la cabecera es la 1). Máximo 1000 filas (`rutaflex.import.max-rows`). Con `replace=true` se sustituyen las paradas de ese día en una sola transacción y bajo un bloqueo por día (dos reemplazos simultáneos se ejecutan uno tras otro): si algo falla, el día queda como estaba. Las paradas se devuelven siempre en el orden del fichero: es la base de la comparación «sin optimizar».

### Datos de ejemplo

El dataset de Madrid sur (80 paradas en Valdemoro, Pinto y Getafe, 205 bultos, 28 con franja horaria) es **sintético**: las direcciones son inventadas y las coordenadas se muestrean dentro del casco urbano de cada municipio; no son portales reales. Lo genera `data/generate_madrid_sur_stops.py` con semilla fija, así que es reproducible.

```bash
docker compose up -d postgis
RUTAFLEX_SAMPLE_DATA_ENABLED=true RUTAFLEX_SAMPLE_DATA_DELIVERY_DATE=2026-12-14   mvn -pl route-api spring-boot:run
```

Crea un almacén, cuatro furgonetas (4 × 60 bultos) y las 80 paradas, todo en una transacción. Solo actúa si la base de datos está vacía y nunca borra nada.

## Seguridad

Login con **JWT** y dos roles. La API es la que decide; las pantallas de la interfaz solo se adaptan.

| Rol | Puede |
|---|---|
| **COORDINADOR** | Todo: datos, optimizaciones, usuarios y métricas |
| **REPARTIDOR** | Solo `GET /api/me/route`: la ruta de **su** furgoneta en el último plan |
| Sin sesión | Solo el login, `/api/auth/config` y `/actuator/health` e `info`. El resto, 401 |

Cualquier ruta que no esté prevista se **deniega** (no se deja abierta por olvido). Los 401 y 403 salen como `application/problem+json`.

```
POST /api/auth/login   {"username": "...", "password": "..."}  → {"accessToken": "...", "expiresAt": "...", "user": {...}}
GET  /api/auth/me      quién soy
GET  /api/me/route     mi ruta (REPARTIDOR); ?date=AAAA-MM-DD para un día concreto
GET/POST/DELETE /api/users   gestión de usuarios (COORDINADOR)
```

**Decisiones**

- **El rol se lee de la base de datos en cada petición, no del token.** Si borras a un usuario o le cambias el rol, surte efecto en la siguiente petición, sin esperar a que caduque el token. A cambio, cada petición hace una consulta por clave primaria.
- **Tokens HS256 de 8 horas (una jornada), sin refresco.** Al caducar hay que volver a entrar. Un refresco con rotación sería una ampliación. Se aceptan solo tokens HS256 con el emisor correcto; uno sin firma (`alg: none`), con otra clave, de otro emisor, caducado o manipulado da 401 (cada caso tiene su test).
- **El token vive en `sessionStorage`** de la interfaz: se borra al cerrar la pestaña y no se comparte con otras. Es accesible desde JavaScript, así que un fallo XSS podría leerlo; la alternativa (cookie `httpOnly`) pide CSRF y cambios en la API. Se acepta por la sesión corta y porque no hay HTML de usuarios sin escapar.
- **Login sin pistas**: usuario inexistente y contraseña incorrecta dan exactamente la misma respuesta, y se calcula un hash igualmente para que el tiempo tampoco delate qué usuarios hay.
- **Límite de intentos**: cada intento se **reserva antes de comprobar la contraseña** (de forma atómica), así que 200 intentos en paralelo no se cuelan: solo 5 llegan a comprobarse y el resto recibe 429 con `Retry-After`. Hay dos contadores en una ventana de un minuto: 5 por origen y usuario, y 20 por origen (frena probar una contraseña contra muchas cuentas). Vive en memoria (con varias instancias cada una cuenta por su lado) y no sustituye a limitar en el proxy.
- **El «origen» es la dirección de la conexión.** Detrás de un proxy es la del proxy, y entonces todos los usuarios la comparten y alguien de fuera podría bloquear una cuenta para todos. Con `RUTAFLEX_FORWARD_HEADERS=native`, Tomcat usa la IP real de `X-Forwarded-For`, y solo la acepta de proxies de confianza (`server.tomcat.remoteip.internal-proxies`). Hay que configurarlo al desplegar.
- **Contraseñas** con BCrypt; entre 8 y 72 **bytes** (BCrypt ignora lo que pasa de 72, así que se rechaza en vez de truncar en silencio). No se puede borrar la propia cuenta ni al último coordinador (la comprobación y el borrado van bajo un bloqueo: dos coordinadores que se borran mutuamente a la vez no pueden dejar el sistema sin ninguno).
- **La ruta del repartidor no se puede pedir por id**: sale de la furgoneta asignada a su cuenta, así que no hay forma de ver la de otro.

**Configuración** (variables de entorno)

| Variable | Qué hace |
|---|---|
| `RUTAFLEX_JWT_SECRET` | Clave de firma, al menos 32 caracteres. **Obligatoria en producción**: sin ella se usa una aleatoria por arranque (los tokens dejan de valer al reiniciar y no funciona con varias instancias) y se avisa en el log. |
| `RUTAFLEX_BOOTSTRAP_USERNAME`, `RUTAFLEX_BOOTSTRAP_PASSWORD` | Crean el primer coordinador, **solo si no hay ningún usuario**. Pasan las mismas reglas que al crear un usuario (si no, el servicio no arranca) y no restablecen cuentas existentes. |
| `RUTAFLEX_DEMO_USERS` | `true` crea las cuentas de demostración de contraseña pública. **El servicio se niega a arrancar si la base de datos ya tiene cuentas que no son de demostración**, para que no se active por error sobre datos reales. |
| `RUTAFLEX_FORWARD_HEADERS` | `native` detrás de un proxy (ver arriba). Por defecto, no se confía en ninguna cabecera. |
| `RUTAFLEX_MAX_LOGIN_FAILURES` | Intentos fallidos antes de bloquear (por defecto 5). |
| `RUTAFLEX_TOKEN_TTL` | Validez del token (por defecto `8h`). |

**Si la base de datos no responde**, una petición con un token válido recibe 503 (no 401): el cliente no cierra la sesión por un fallo pasajero.

**Limitaciones conocidas.** No hay HTTPS en la aplicación: debe ir detrás de un proxy con TLS. Sin `RUTAFLEX_JWT_SECRET` el servicio arranca con una clave aleatoria (y avisa): en producción es obligatoria, pero no se impone. No hay recuperación de contraseña ni cambio de contraseña desde la interfaz. Las entregas que marca el repartidor no llegan al servidor (se guardan en el dispositivo, por usuario).

## Optimizaciones asíncronas

Calcular las rutas tarda segundos, así que la API no espera: guarda un trabajo, deja el mensaje para Kafka en un *outbox* (en la misma transacción) y responde enseguida.

```
POST /api/optimizations   {"deliveryDate": "2026-12-14", "warehouseId": "…" (opcional si solo hay uno)}
  → 202 Accepted + Location, con el trabajo en estado QUEUED
GET  /api/optimizations/{id}                 estado, y las rutas cuando está COMPLETED
GET  /api/optimizations?date=2026-12-14      los más recientes (sin rutas)
```

| Estado | Significado |
|---|---|
| `QUEUED` | Guardado; su mensaje está en el outbox o ya en Kafka |
| `RUNNING` | El optimizador ha empezado a calcular |
| `COMPLETED` | Hay rutas por furgoneta, `totalKm` y `baselineKm` |
| `FAILED` | Sin solución (un motivo legible en `failureReason`) o el optimizador no pudo procesarlo |

Errores: **422** si no hay almacén, furgonetas o paradas para ese día; **409** si ya hay un cálculo en curso para ese almacén y día (lo garantiza un índice único parcial en la base de datos, no solo el código); **503** solo si la base de datos no responde. Si Kafka no está disponible, la petición se acepta igual (202): el mensaje espera en el outbox y sale cuando vuelva.

**Idempotencia.** Kafka entrega *al menos una vez*, así que cualquier mensaje puede llegar repetido o fuera de orden. La API aplica cada resultado con un `UPDATE … WHERE status IN (…)`: la base de datos decide de forma atómica si el mensaje aún procede, de modo que un resultado repetido, un aviso de inicio tardío o un `failed` posterior a un `completed` no cambian nada (los estados finales no se deshacen). El optimizador, que no tiene base de datos, recuerda los últimos trabajos atendidos para no recalcular un duplicado; eso solo ahorra CPU, la garantía está en la API.

**Fallos y trabajos atascados.** Cada camino conocido acaba en `FAILED` en vez de quedarse esperando:

- Un problema sin solución es definitivo: se publica `optimization.failed` sin reintentar.
- Un fallo inesperado del optimizador se reintenta dos veces (sin recalcular si lo que falló fue publicar el resultado) y, si persiste, publica `optimization.failed`.
- Una petición ilegible cuyo trabajo se identifica (la clave del mensaje es su id) también publica `optimization.failed`; si no hay forma de saber de qué trabajo es, no se avisa a nadie. En ambos casos el mensaje se conserva en el dead letter y no bloquea los siguientes.
- La API reintenta durante un minuto (pausas crecientes) si no puede guardar un resultado, por ejemplo con la base de datos caída. Si sigue sin poder, el mensaje se aparta al dead letter (ver más abajo).
- Las peticiones con más de una hora (por ejemplo, al reiniciar el optimizador con un grupo nuevo, que relee el topic) se ignoran: la API ya habrá cerrado ese trabajo.

Y como red de seguridad para lo que ninguno de esos caminos cubra (un mensaje perdido, el proceso muriendo entre guardar y publicar, la base de datos caída más de un minuto), un **vigilante** en la API marca `FAILED` todo trabajo `QUEUED` o `RUNNING` que lleve más de 10 minutos (`RUTAFLEX_JOBS_TIMEOUT`), con el motivo «su resultado nunca llegó», y ese día puede volver a pedirse. Si el resultado llegase tarde, se ignora: `FAILED` es final.

### Outbox: no se pierde ninguna petición

Guardar el trabajo y publicar el mensaje no pueden ser dos pasos independientes: si el proceso muriera entre ambos, habría un trabajo sin mensaje. Por eso la API guarda el trabajo **y** el mensaje (tabla `outbox_event`) en la **misma transacción**, y un proceso aparte (`OutboxRelay`, cada 500 ms) los entrega a Kafka:

- Entrega **al menos una vez**: si el proceso muere tras enviar y antes de anotarlo, el mensaje se reenvía y el optimizador ignora el duplicado.
- Con Kafka caído la petición se acepta igual; los mensajes esperan en orden y salen al volver. Si no vuelve en 10 minutos, el vigilante cierra el trabajo (`FAILED`) y retira su mensaje del outbox, para no calcular después algo que ya se dio por fallido.
- Varias instancias de la API no se pisan (`FOR UPDATE SKIP LOCKED`). Lo ya entregado se borra al cabo de un día (`rutaflex.outbox.retention`).
- Métricas: `rutaflex.outbox.pending` (cuántos esperan) y `rutaflex.outbox.published`.

### Dead letter: lo que no se puede procesar no se pierde ni bloquea

Cada topic tiene su dead letter, `<topic>.DLT` (`optimization.requested.DLT`, `optimization.completed.DLT`…). Un mensaje va allí, con la causa en sus cabeceras, cuando:

- **No se puede leer** (JSON roto, sin id de trabajo): directamente, sin reintentos, porque no se va a arreglar solo.
- **Se puede leer pero no procesar** tras los reintentos: la API reintenta un minuto con pausas crecientes y el optimizador dos veces.

Así un mensaje envenenado no frena a los siguientes y queda guardado para investigarlo o reenviarlo. Contador `rutaflex.kafka.dead.lettered{topic}`. Alcance: los reintentos son *bloqueantes* con pausas (no hay topics de reintento intermedios), lo que basta para un solo consumidor por topic. Reenviar desde el dead letter es manual.

## Optimizador (`optimizer-service`)

Reparte las paradas entre las furgonetas y ordena cada ruta con [Timefold Solver](https://timefold.ai). `RouteOptimizer` recibe un `OptimizationRequested` y devuelve un `OptimizationCompleted`, sin saber nada de Kafka; `OptimizationHandler` y el listener lo conectan al broker. El tiempo de cálculo por trabajo se configura con `OPTIMIZER_SPENT_LIMIT` (30 s por defecto) y `OPTIMIZER_UNIMPROVED_LIMIT` (8 s).

| Restricción | Tipo | Qué hace |
|---|---|---|
| Capacidad | dura | Los bultos de una furgoneta no pueden superar su capacidad |
| Franja horaria | dura | No se puede llegar a una parada después de que cierre su franja; llegar antes solo implica esperar |
| Fin de jornada | dura | La furgoneta debe estar de vuelta en el almacén antes de que acabe su turno |
| Distancia | blanda | Minimiza los metros totales, contando la salida del almacén y la vuelta |

Si el problema no tiene solución (más bultos que capacidad, una franja imposible, un turno demasiado corto) se rechaza con un mensaje que explica el motivo.

**Supuestos del modelo.** No hay red viaria: la distancia es la de la línea recta multiplicada por 1,3 (rodeo urbano típico) y la velocidad media es de 30 km/h; cada parada tarda 2 min más 30 s por bulto. Son estimaciones, no rutas reales por calle. Se aplican igual a la solución y a la línea base (mismas distancias), pero la línea base es más simple que la solución —no mira franjas ni jornada—, así que la comparación mide distancia, no viabilidad.

### Medición: cuántos km ahorra

Sobre el dataset de ejemplo (80 paradas, 4 furgonetas), con el optimizador parado tras 60 000 pasos de búsqueda y la semilla 1, 2 y 3:

| Comparación | Km de la referencia | Ahorro del optimizador (117,2 km de media) |
|---|---:|---:|
| Reparto **sin ordenar** (orden de llegada): la referencia del plan | 793,8 | **85,2 %** |
| Reparto **con sentido común** (barrido por ángulo + vecino más cercano) | 131,5 | **10,9 %** |
| Lo mismo, con el **mejor** corte del barrido de los 72 probados | 130,2 | **10,0 %** |
| Lo mismo, pero **sin franjas horarias** en ambos lados | 131,5 | 14,3 % (112,6 km) |

Cómo leerlo, sin adornos:

- El 85 % es cierto pero **es el techo, no una promesa**: se compara contra el reparto más ingenuo posible. Lo que cuenta frente a un despachante razonable es del orden del **10-11 %**.
- Esa referencia razonable es **inviable**: 6 paradas llegarían tarde a su franja. La solución del optimizador las cumple todas, así que, probablemente, el ahorro frente a una referencia que las respetase sería mayor (es un argumento, no una medición: la medición es la comparación sin franjas).
- El barrido **depende de dónde se corte el círculo**: según el corte da entre 130,2 y 163,3 km, y el de serie (131,5) favorece a la referencia. Por eso se cita también el ahorro frente al mejor corte, que nadie elegiría sin probarlos todos.
- **La aplicación limita el cálculo por tiempo** (30 s), no por pasos: en una máquina lenta llega a menos pasos y su resultado puede ser peor (con 20 000 pasos, 157,7 km). Las cifras son las de 60 000 pasos.
- Respetar las 28 franjas horarias cuesta unos 4,6 km (4 %) respecto a ignorarlas.
- La búsqueda se aplana hacia los 80 000 pasos (116,3 km); con pocos pasos el resultado es peor (con 20 000, 157,7 km, peor que la referencia razonable).
- Es un conjunto sintético de una zona y un día: demuestra el método, no un porcentaje para otro negocio. Las distancias son estimadas (línea recta × 1,3).

**Es reproducible.** El optimizador se detiene por número de pasos, no por tiempo, y las referencias no usan aleatoriedad: con el mismo entorno la misma semilla da exactamente el mismo resultado (la semilla 1 dio 117,38 km en ejecuciones independientes, y `ReproducibilityTest` comprueba en cada `mvn verify` que la misma semilla y los mismos pasos dan el mismo resultado, y fija el valor de una ejecución corta sobre este dataset, que corre en Windows y en el CI de Linux). El informe completo, con las tres semillas, la curva de convergencia y el método, lo genera este comando (tarda unos 10 minutos):

```bash
mvn -pl optimizer-service -am test -Dtest=MeasurementReport -Drutaflex.measure=true
```

→ [`docs/measurement.md`](docs/measurement.md)

### Métricas

Visibles en `/actuator/metrics` de la API:

| Métrica | Qué mide |
|---|---|
| `rutaflex.optimization.compute` | Tiempo de cálculo de cada optimización |
| `rutaflex.optimization.km.saved` y `rutaflex.optimization.saved.percent` | Km (y %) que ahorra cada una frente al orden de llegada |
| `rutaflex.jobs.requested`, `rutaflex.jobs.finished{result=completed\|failed}` | Trabajos pedidos y cómo terminan; los cerrados por el vigilante o que no llegaron a encolarse cuentan como fallidos, así que pedidos = completados + fallidos + en curso |
| `rutaflex.jobs.reaped` | De los fallidos, cuántos tuvo que cerrar el vigilante por plazo |

Solo se registra lo que se aplica de verdad: un resultado repetido o tardío no cuenta dos veces. El optimizador expone además `rutaflex.optimizer.solve` (tiempo de resolución) y `rutaflex.optimizer.unsolvable`.

## Tests

`mvn verify` ejecuta, por módulo:

- `common-events`: los eventos viajan como JSON y vuelven iguales.
- `route-api`: PostgreSQL + PostGIS **reales** con Testcontainers (nunca H2), con un único contenedor compartido: migraciones de Flyway, geografía en metros, restricciones del esquema, los CRUD de almacenes, furgonetas y paradas, la importación CSV (todo o nada, errores por fila, `replace` atómico) y el dataset de ejemplo.
- `route-api` (trabajos): con PostGIS **y Kafka reales** — pedir una optimización (202, mensaje publicado con el problema completo y las paradas en su orden), conflictos y datos que faltan, el consumo de resultados con mensajes repetidos, tardíos, de trabajos desconocidos e ilegibles (comprobado por mutación: quitar la condición de estado de cualquier transición hace fallar los tests), el vigilante de trabajos atascados (programado de verdad, no llamado a mano), las métricas (solo cuentan lo aplicado; comprobado por mutación) y su exposición en `/actuator/metrics`. El **outbox**: con Kafka caído la petición se acepta y el mensaje sale al volver, un mensaje entregado no se reenvía, si no se puede guardar el mensaje tampoco se guarda el trabajo, y lo ya entregado se purga (comprobado por mutación: no marcar como enviado, o quitar la transacción, hace fallar tests). Y el **dead letter**: los mensajes ilegibles y los que siguen fallando tras los reintentos acaban en `<topic>.DLT` con su causa, sin bloquear los siguientes.
- `optimizer-service`: la lógica de atender una petición sin Kafka (inicio y resultado, duplicado ignorado, problema imposible, reintento sin recalcular, petición antigua), los caminos de fallo (petición ilegible con y sin trabajo identificable —que además se conserva en el dead letter—, un aviso que tampoco se puede publicar sin provocar bucles) y cada restricción de Timefold aislada con `ConstraintVerifier` y números calculables a mano (17 tests), las dos referencias de comparación con números calculables a mano (también cuántas franjas incumplirían), la reproducibilidad (misma semilla y pasos, mismo resultado), la resolución del dataset de 80 paradas verificada con un cálculo independiente de km, capacidad, franjas y vuelta al almacén, una ejecución con `FULL_ASSERT` (comprueba que la puntuación incremental del solver coincide con la recalculada), la validación de entradas incorrectas y los problemas imposibles, que se rechazan con su motivo. Además, `OptimizerApplicationTest` comprueba que el servicio arranca y responde en `/actuator/health`.
- `route-api` (seguridad): cada ruta de la API contra cada rol (sin sesión 401, repartidor 403, coordinador permitido), tokens falsificados, caducados, de otro emisor, manipulados, sin firma (`alg: none`) y de usuarios borrados o con el rol cambiado, el login sin pistas y el límite de intentos, la gestión de usuarios, que un repartidor solo ve la ruta de su furgoneta y el arranque de cuentas. Comprobado por mutación: quitar cualquiera de las reglas de seguridad, validar mal el emisor, aceptar cualquier contraseña o mostrar la ruta de otra furgoneta hace fallar tests.
- `e2e-tests`: **PostGIS y Kafka reales y los dos jars ejecutables** (los que se desplegarían), cada uno en su proceso. Optimiza el día de 80 paradas de punta a punta y comprueba que cada parada aparece una vez, la capacidad y las franjas; que los problemas imposibles acaban `FAILED` con su motivo; que un mensaje duplicado no se recalcula (el optimizador publica un solo resultado); que la basura en el topic no bloquea los siguientes; que una petición ilegible de un trabajo conocido lo deja `FAILED` y queda guardada en el dead letter con su causa; el 409 con un trabajo activo, y que un repartidor ve exactamente las paradas que el optimizador asignó a su furgoneta y recibe 403 en todo lo demás. Se ejecuta con failsafe en `mvn verify`.
- `frontend`: 155 tests unitarios con Vitest (lógica de dominio y de rutas, traducción de errores, formularios, los estados de datos y optimizaciones —incluidas las respuestas que llegan fuera de orden— y la sesión: almacenamiento, interceptor, guardas, redirección segura y entregas marcadas) más `npm run build` y el formato con Prettier.

El CI de GitHub Actions ejecuta `mvn verify` y los comandos del frontend.
