# Arquitectura y despliegue histórico en AWS

> [!WARNING]
> **Proyecto fuera de producción.**
> La sección de despliegue en AWS documenta la **arquitectura histórica** reflejada en el repositorio (`scripts/deploy-ec2.sh` y `.github/workflows/deploy-backend.yml`). Actualmente el servicio no está desplegado en producción.

---

## Vista general del sistema

```mermaid
flowchart LR
    Browser["Navegador"] --> Next["Frontend Next.js 16 (Puerto 3000)"]
    Next -->|"/api/auth/* -> /auth/*\n/api/* -> /api/*"| Backend["Backend Spring Boot 3.5 (Puerto 8080)"]
    Backend --> PG[("PostgreSQL 16\n(Flyway)")]
    Backend --> RobloxGames["games.roblox.com\n(datos y votos)"]
    Backend --> RobloxApis["apis.roblox.com\n(placeId -> universeId)"]
    Backend --> RobloxThumbs["thumbnails.roblox.com\n(iconos)"]
```

### Flujo de peticiones en el backend

```mermaid
flowchart TD
    Req["HTTP Request"] --> RL["RateLimitFilter (Bucket4j + Caffeine)"]
    RL -->|"429 si excede cuota"| Reject429["Too Many Requests"]
    RL --> Auth["AuthFilter (JWT / APP_API_KEY)"]
    Auth --> Sec["SecurityConfig (stateless, CORS, headers)"]
    Sec --> Ctrl["Controllers REST"]
    Ctrl --> Svc["Services (negocio + transacciones)"]
    Svc --> Repo["Spring Data JPA Repositories"]
    Repo --> DB[("PostgreSQL")]
```

---

## Backend (`backend/`)

### Stack y dependencias (`backend/build.gradle`)

- **Java 21** con toolchain de Gradle y **Spring Boot 3.5.14**.
- **Web y datos**: `spring-boot-starter-web`, `spring-boot-starter-data-jpa`, `spring-boot-starter-validation`, `postgresql`.
- **Migraciones**: `flyway-core` y `flyway-database-postgresql`.
- **Seguridad y rate limiting**: `spring-boot-starter-security`, `io.jsonwebtoken:jjwt-*` (`0.12.6`), `com.bucket4j:bucket4j_jdk17-core` (`8.14.0`), `com.github.ben-manes.caffeine:caffeine` (`3.1.8`).
- **Observabilidad y utilidades**: `spring-boot-starter-actuator` (expone únicamente `health` e `info` con `show-details=never`), `me.paulschwarz:spring-dotenv` (`4.0.0`), Lombok.

### Seguridad y rate limiting

Configuración principal en `SecurityConfig.java`, `WebConfig.java`, `AuthFilter.java` y `RateLimitFilter.java`:

- **Sesiones stateless** (`SessionCreationPolicy.STATELESS`) y CSRF deshabilitado (API REST basada en tokens/headers).
- **Hash de contraseñas**: `BCryptPasswordEncoder(12)`.
- **Cabeceras de seguridad**: `X-Content-Type-Options`, `X-Frame-Options: DENY` y `Referrer-Policy: STRICT_ORIGIN_WHEN_CROSS_ORIGIN`.
- **CORS**: configurable mediante `spring.mvc.cors.allowed-origins` (por defecto `http://localhost:*,http://127.0.0.1:*,http://[::1]:*`). Permite `GET`, `POST`, `PUT`, `PATCH`, `DELETE`, `OPTIONS` con credenciales.
- **Rutas públicas**:
  - `/auth/login`, `/auth/register`
  - `/api/thumbnails`, `/api/thumbnails/**`
  - `GET /api/universes`, `GET /api/universes/**`
  - `GET /actuator/health`, `GET /actuator/info`
- **Rutas autenticadas** (`anyRequest().authenticated()`):
  - `/auth/password`, `/auth/account`
  - `POST /api/universes/{universeId}/sync`
  - `/api/radar`, `/api/radar/**`
- **Límites de velocidad en memoria (`RateLimitFilter`)** por IP (`X-Forwarded-For` o `remoteAddr`):

| Prefijo de ruta | Límite | Ventana | Expiración del bucket en Caffeine |
| :--- | :---: | :---: | :---: |
| `/auth/login` | 5 req | 15 min | 30 min tras acceso |
| `/auth/register` | 3 req | 1 hora | 2 horas tras acceso |
| `/api/thumbnails` | 500 req | 1 min | 5 min tras acceso |
| `/api/` (resto) | 60 req | 1 min | 10 min tras acceso |

### Endpoints principales

| Controlador | Método y ruta | Auth | Propósito |
| :--- | :--- | :---: | :--- |
| `AuthController` | `POST /auth/register` | Pública | Registro de usuario. |
| `AuthController` | `POST /auth/login` | Pública | Inicio de sesión y emisión de JWT. |
| `AuthController` | `PATCH /auth/password` | Requerida | Cambio de contraseña; incrementa `token_version` (revoca JWT previos) y devuelve un nuevo `token`. |
| `AuthController` | `DELETE /auth/account` | Requerida | Eliminación de cuenta y datos del radar. |
| `GameController` | `GET /api/universes/stats/summary` | Pública | Resumen agregado del mercado. |
| `GameController` | `GET /api/universes/resolve?query=` | Pública | Resuelve juego por URL, `placeId`, `universeId` o nombre. |
| `GameController` | `GET /api/universes` | Pública | Listado paginado, filtrable por `search`/`category` y ordenable (`size` máximo 100). |
| `GameController` | `GET /api/universes/{universeId}` | Pública | Detalle X-Ray e historial diario. |
| `GameController` | `GET /api/universes/{universeId}/export/csv` | Pública | Exporta historial diario a CSV. |
| `GameController` | `POST /api/universes/{universeId}/sync` | Requerida | Sincronización bajo demanda con cooldown de `300s` (`ON_DEMAND_SYNC_COOLDOWN_SECONDS`). |
| `GameController` | `GET /api/universes/rising` | Pública | Juegos con mayor crecimiento CCU en la ventana `hours` (por defecto 24h). |
| `UserRadarController` | `GET /api/radar` | Requerida | Lista de juegos seguidos por el usuario. |
| `UserRadarController` | `POST /api/radar` | Requerida | Agrega un juego al radar del usuario. |
| `UserRadarController` | `DELETE /api/radar/{universeId}` | Requerida | Elimina un juego del radar. |
| `UserRadarController` | `DELETE /api/radar/batch` | Requerida | Elimina varios juegos del radar en lote. |
| `UserRadarController` | `DELETE /api/radar` | Requerida | Vacía el radar del usuario. |
| `UserRadarController` | `GET /api/radar/export/csv` | Requerida | Exporta el radar del usuario a CSV. |
| `ThumbnailController` | `GET /api/thumbnails?universeIds=&size=` | Pública | Proxy hacia iconos de Roblox (`150x150`, `256x256`, `420x420`, `512x512`; máx. 100 IDs). |

### Tareas programadas (`GameDataScheduler`)

Habilitadas mediante `@EnableScheduling` en `BackendApplication`:

1. **`syncPendingGames()`**:
   - Cron: `${app.scheduler.game-sync.cron:0 0 * * * ?}` (cada hora por defecto).
   - Selecciona hasta `batchSize` (`${GAME_SYNC_BATCH_SIZE:100}`) juegos cuyo `last_synced_at` sea nulo o anterior a `now - cutoffHours` (`${GAME_SYNC_CUTOFF_HOURS:6}`).
   - Llama a `gameService.syncGames(...)`, que agrupa las consultas a Roblox en bloques de 50 IDs dentro de `RobloxApiService`.
2. **`consolidateOldSnapshots()`**:
   - Cron fijo: `0 0 3 * * ?` (diariamente a las 03:00).
   - Ejecuta `SnapshotConsolidationService.consolidateAndPurge()` con retención por defecto de `14` días (`DEFAULT_RETENTION_DAYS`).
   - Agrega snapshots antiguos en `game_daily_analytics` (`ON CONFLICT (universe_id, date) DO UPDATE`) y purga las filas crudas de `game_snapshots`.

### Integraciones externas (`RobloxApiService` y `ThumbnailController`)

El `RestClient` configurado en `WebConfig` tiene timeouts de **3 000 ms** de conexión y **5 000 ms** de lectura.

- `https://games.roblox.com/v1/games?universeIds=...` (lotes de hasta 50 IDs).
- `https://games.roblox.com/v1/games/votes?universeIds=...` (lotes de hasta 50 IDs; si falla, continúa sin votos).
- `https://apis.roblox.com/universes/v1/places/{placeId}/universe` (resolución de `placeId` a `universeId`).
- `https://thumbnails.roblox.com/v1/games/icons?...` (vía `ThumbnailController`, formato PNG no circular).

---

## Base de datos y migraciones

El esquema inicial reside en `backend/src/main/resources/db/migration/V1__init_schema.sql` y se evoluciona mediante Flyway (`baseline-on-migrate=true`, `baseline-version=0`), validado por Hibernate (`ddl-auto=validate`). La migración `V2__add_token_version_to_users.sql` añade `token_version` a `users` para la revocación de JWT al cambiar la contraseña.

| Tabla | Clave primaria | Relaciones / índices relevantes | Descripción |
| :--- | :--- | :--- | :--- |
| `games` | `universe_id BIGINT` | Índices en `root_place_id`, `playing`, `last_synced_at`, `name` | Estado más reciente de cada experiencia sincronizada (visitas, CCU, likes, dislikes, rating, creador, categoría). |
| `users` | `id UUID` | `email` único | Cuentas de usuario con `password_hash`, `salt`, `role`, `created_at` y `token_version` (V2, default `0`). |
| `game_snapshots` | `id BIGINT IDENTITY` | FK `universe_id -> games`, índice compuesto `(universe_id, timestamp)` | Muestras crudas históricas de `visits` y `playing` (retención objetivo: 14 días). |
| `game_daily_analytics` | `id BIGINT IDENTITY` | FK `universe_id -> games`, restricción única `(universe_id, date)` | Resumen diario consolidado: `average_playing`, `max_visits`, `min_playing`, `max_playing`. |
| `user_radar` | `id BIGINT IDENTITY` | FK `user_id -> users`, FK `universe_id -> games` | Juegos seguidos en el radar de cada usuario. |

> [!NOTE]
> Las consultas de series temporales diarias (`GameSnapshotRepository.getDailyAnalytics`) combinan `game_daily_analytics` con los días posteriores aún presentes en `game_snapshots` mediante `UNION ALL`.

---

## Frontend (`frontend/`)

- **Framework**: Next.js `16.2.6` (App Router), React `19.2.4`, TypeScript `5`.
- **UI y gráficas**: Tailwind CSS `4`, `@radix-ui/react-slot`, `class-variance-authority`, `clsx`, `tailwind-merge`, `lucide-react`, `recharts` `3.8.1`.
- **Proxy de API (`frontend/next.config.ts`)**:
  - Lee `NEXT_PUBLIC_API_URL` (fallback: `http://localhost:8080`).
  - Redirige `/api/auth/:path*` → `${BACKEND_URL}/auth/:path*`.
  - Redirige `/api/:path*` → `${BACKEND_URL}/api/:path*`.
- **Páginas (`frontend/src/app/`)**: `/`, `/rising`, `/xray`, `/compare`, `/devex`.
- **Colecciones en `/compare`**: las colecciones (nombre y lista de hasta 3 juegos) se persisten en `localStorage` bajo la clave `collections_<email|guest>`. Cuando el usuario inicia sesión, los cambios de añadir/eliminar juegos también se sincronizan con `/api/radar`.

---

## Variables de entorno

### Backend (`backend/src/main/resources/application.properties`)

| Variable | Obligatoria | Valor por defecto | Propósito |
| :--- | :---: | :--- | :--- |
| `SUPABASE_DB_URL` | Sí | — | URL JDBC de PostgreSQL. |
| `SUPABASE_DB_USERNAME` | Sí | — | Usuario de PostgreSQL. |
| `SUPABASE_DB_PASSWORD` | Sí | — | Contraseña de PostgreSQL. |
| `JWT_SECRET` | Sí | — | Secreto para firma/validación de JWT (sin fallback hardcodeado). |
| `APP_API_KEY` | Sí | — | API key de aplicación (sin fallback hardcodeado). |
| `JWT_ALGORITHM` | No | `HmacSHA256` | Algoritmo de firma JWT. |
| `JWT_EXPIRATION_TIME` | No | `3600000` | Expiración del JWT en ms (1 hora). |
| `HIKARI_MAX_POOL_SIZE` | No | `4` | Tamaño máximo del pool HikariCP. |
| `HIKARI_MIN_IDLE` | No | `1` | Conexiones inactivas mínimas en HikariCP. |
| `SPRING_JPA_HIBERNATE_DDL_AUTO` | No | `validate` | Estrategia DDL de Hibernate. |
| `SPRING_FLYWAY_ENABLED` | No | `true` | Habilita/deshabilita migraciones Flyway. |
| `SPRING_MVC_CORS_ALLOWED_ORIGINS` | No | `http://localhost:*,http://127.0.0.1:*,http://[::1]:*` | Orígenes CORS permitidos. |
| `SPRING_PROFILES_ACTIVE` | No | `dev` | Perfil activo de Spring (`prod` en AWS). |
| `GAME_SYNC_CRON` | No | `0 0 * * * ?` | Expresión cron para sincronización periódica. |
| `GAME_SYNC_CUTOFF_HOURS` | No | `6` | Antigüedad mínima de `last_synced_at` para resincronizar. |
| `GAME_SYNC_BATCH_SIZE` | No | `100` | Máximo de juegos por ejecución del scheduler. |

### Frontend (`frontend/next.config.ts`)

| Variable | Obligatoria | Valor por defecto | Propósito |
| :--- | :---: | :--- | :--- |
| `NEXT_PUBLIC_API_URL` | No | `http://localhost:8080` | URL base del backend para rewrites de Next.js. |

---

## Empaquetado Docker del backend (`backend/Dockerfile`)

Construcción multi-stage:

1. **Builder (`eclipse-temurin:21-jdk-alpine`)**: copia `gradlew`, `gradle/`, `build.gradle`, `settings.gradle`, descarga dependencias y compila el JAR con `./gradlew bootJar -x test --no-daemon`.
2. **Runtime (`eclipse-temurin:21-jre-alpine`)**: crea el usuario sin privilegios `appuser` / grupo `appgroup`, copia el JAR a `app.jar`, expone el puerto `8080` y define:
   - `JAVA_OPTS`: `-XX:+UseSerialGC -Xms128m -Xmx512m -XX:MaxMetaspaceSize=128m -Djava.security.egd=file:/dev/./urandom` (ajustado para instancias con 1 GB de RAM; un comentario en el `Dockerfile` conserva una referencia previa a Compute Engine `e2-micro`).
   - `HEALTHCHECK`: `wget --no-verbose --tries=1 --spider http://localhost:8080/actuator/health` cada `30s` (`start-period=40s`, `timeout=5s`, `retries=3`).

---

## Despliegue histórico en AWS

> [!NOTE]
> Esta sección refleja la configuración encontrada en `scripts/deploy-ec2.sh` y `.github/workflows/deploy-backend.yml`.

### Componentes utilizados

- **Región AWS**: `us-east-1`.
- **Registro de contenedores**: Amazon ECR (`357633902747.dkr.ecr.us-east-1.amazonaws.com/rodevtools-backend`).
- **Cómputo**: Instancia AWS EC2 (identificada por el secreto `AWS_EC2_INSTANCE_ID` en GitHub Actions).
- **Orquestación remota**: AWS Systems Manager (SSM Run Command, documento `AWS-RunShellScript`).
- **Gestión de secretos**: AWS SSM Parameter Store bajo el prefijo `/rodevtools/prod/`.
- **Base de datos**: PostgreSQL externo (históricamente **Supabase**, según reflejan los nombres de variables `SUPABASE_DB_*`).

### Qué hace `scripts/deploy-ec2.sh`

1. Asegura que Docker esté instalado, habilitado y en ejecución (`dnf install -y docker && systemctl enable --now docker` si no está activo).
2. Crea un archivo de swap `/swapfile` de **1 GB** (permisos `600`) y lo persiste en `/etc/fstab` si no existe.
3. Descarga y desencripta parámetros desde AWS SSM Parameter Store (`/rodevtools/prod/*`):
   - `SUPABASE_DB_URL`
   - `SUPABASE_DB_USERNAME`
   - `SUPABASE_DB_PASSWORD`
   - `JWT_SECRET`
   - `APP_API_KEY`
   - `SPRING_MVC_CORS_ALLOWED_ORIGINS` (opcional; fallback a orígenes localhost)
4. Escribe las variables junto con `SPRING_PROFILES_ACTIVE=prod` en un archivo temporal (`mktemp /tmp/rodevtools-env.XXXXXX`, `chmod 600`) con `trap 'rm -f "$ENV_FILE"' EXIT`.
5. Se autentica en Amazon ECR, descarga la imagen `${ECR_REPO}:${IMAGE_TAG}` (por defecto `latest`), elimina el contenedor previo `rodevtools-backend` y arranca uno nuevo con `--restart unless-stopped -p 8080:8080 --env-file "$ENV_FILE"`.
6. Borra el archivo temporal de entorno.
7. Realiza hasta **24 comprobaciones cada 5 segundos** (máx. 120 s) contra `http://localhost:8080/actuator/health` buscando `"UP"`. Si responde correctamente, ejecuta `docker image prune -f`; si falla, imprime las últimas 50 líneas de `docker logs rodevtools-backend` y termina con código `1`.

### Flujos de GitHub Actions (`ci.yml` y `deploy-backend.yml`)

Los flujos de CI y despliegue están separados:

- **CI (`.github/workflows/ci.yml`)**: se dispara en `pull_request` y `push` a `main`/`master` (y `workflow_dispatch`). Ejecuta `backend-tests` (servicio `postgres:16-alpine`, JDK 21 Temurin, `./gradlew test --no-daemon`) y `frontend-checks` (`pnpm@10`, Node 20, `tsc --noEmit`, `lint`, `build`) sin credenciales de AWS ni pasos de despliegue.
- **Despliegue (`.github/workflows/deploy-backend.yml`)**: únicamente manual (`workflow_dispatch`, con entrada opcional `image_tag`) debido a que el proyecto está fuera de producción. Encadena:
  1. **`build-and-push`**: se autentica en AWS y ECR, construye `./backend` y publica las etiquetas `${GITHUB_SHA}` y `latest` (o la etiqueta indicada).
  2. **`deploy-ec2`**: si `secrets.AWS_EC2_INSTANCE_ID` está definido, codifica `scripts/deploy-ec2.sh` en Base64 y lo ejecuta remotamente en la instancia EC2 mediante `aws ssm send-command`, esperando el resultado con `aws ssm wait command-executed` y validando que `Status == "Success"`.
