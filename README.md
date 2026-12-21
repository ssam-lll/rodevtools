# RoDevTools

> [!WARNING]
> **Estado del proyecto: fuera de producción.**
> RoDevTools se encuentra actualmente **fuera de producción**. El despliegue histórico en AWS (ECR + EC2 + SSM) se documenta únicamente como referencia técnica en [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md). No existe una instancia pública activa ni soporte operativo en este momento.

**RoDevTools** es una plataforma de analítica de juegos de Roblox y calculadora DevEx orientada a desarrolladores. Permite rastrear jugadores concurrentes (CCU), visitas, calificaciones de aprobación, tendencias de crecimiento en 24 horas y estimaciones heurísticas de ingresos, además de comparar experiencias y simular pagos netos de DevEx tras impuestos y comisiones.

---

## Módulos principales

| Módulo | Ruta frontend | Descripción |
| :--- | :--- | :--- |
| **Dashboard / Resumen** | `/` | Resumen de mercado (`tracked games`, CCU total, visitas, rating promedio e ingresos estimados), top juegos en crecimiento y estimador rápido DevEx. |
| **Rising Stars** | `/rising` | Listado paginado y ordenable de juegos con mayor crecimiento porcentual de CCU en la ventana configurada (por defecto 24h). |
| **Game X-Ray** | `/xray` | Búsqueda por `universeId`, `placeId`, URL de Roblox o nombre; historial diario de CCU, visitas e ingresos estimados; exportación a CSV y sincronización bajo demanda. |
| **Game Comparer / Radar** | `/compare` | Colecciones locales (hasta 3 juegos) con comparación de métricas e historial. Para usuarios autenticados se sincroniza con `/api/radar` y permite exportar el radar a CSV. |
| **DevEx & Tax Calculator** | `/devex` | Conversión Robux ↔ USD (`$0.0035/R$`), cálculo de retención fiscal (30% fijo), comisiones por método de retiro (PayPal, Wire, Tipalti, Check) y calculadora de impuestos de transferencia/marketplace (30% / 10%). |

---

## Stack tecnológico

- **Backend (`backend/`)**: Java 21, Spring Boot 3.5.14, Spring Data JPA, Spring Security, Spring Validation, Spring Boot Actuator, PostgreSQL 16, Flyway, JJWT 0.12.6, Bucket4j 8.14.0 + Caffeine 3.1.8, Lombok, Gradle.
- **Frontend (`frontend/`)**: Next.js 16.2.6 (App Router), React 19.2.4, TypeScript 5, Tailwind CSS 4, Recharts 3.8.1, Lucide React, Radix UI Slot, pnpm.
- **Infraestructura local y CI**: Docker & Docker Compose, GitHub Actions.

---

## Ejecución local

### Requisitos previos

- [Docker](https://www.docker.com/) y Docker Compose (para PostgreSQL y backend).
- [Node.js](https://nodejs.org/) 20+ y [pnpm](https://pnpm.io/) (para ejecutar el frontend en modo desarrollo).

### 1. Levantar todo el stack con Docker Compose

Desde la raíz del repositorio (opcionalmente copia `.env.example` a `.env` para personalizar puertos o variables locales):

```bash
docker compose up --build
```

El archivo [`docker-compose.yml`](docker-compose.yml) inicia los tres servicios:

- **`postgres`** (`postgres:16-alpine`) en `localhost:5432` con volumen persistente `postgres_data` y healthcheck.
- **`backend`** (compilado desde `backend/Dockerfile`) en `http://localhost:8080`, esperando a que PostgreSQL esté saludable. Flyway aplica automáticamente las migraciones en `backend/src/main/resources/db/migration/` (incluyendo `V1__init_schema.sql` y `V2__add_token_version_to_users.sql`).
- **`frontend`** (compilado desde `frontend/Dockerfile`) en `http://localhost:3000`, esperando a que el backend responda en `/actuator/health`.

Verifica el estado del backend en:

```bash
curl http://localhost:8080/actuator/health
```

### 2. Alternativa: ejecutar el frontend fuera de Docker

Si prefieres ejecutar Next.js en modo desarrollo con recarga en caliente (mientras PostgreSQL y backend corren en Docker):

```bash
docker compose up --build postgres backend
cd frontend
pnpm install
pnpm dev
```

La aplicación estará disponible en `http://localhost:3000`. Next.js redirige automáticamente `/api/auth/*` a `${NEXT_PUBLIC_API_URL}/auth/*` y `/api/*` a `${NEXT_PUBLIC_API_URL}/api/*` (por defecto `http://localhost:8080`, configurable mediante `NEXT_PUBLIC_API_URL`).

---

## Documentación detallada

- **[Arquitectura y despliegue histórico en AWS](docs/ARCHITECTURE.md)**: componentes de backend y frontend, seguridad y rate limiting, esquema de base de datos, tareas programadas, `Dockerfile` y detalle del despliegue histórico en AWS (ECR + EC2 + SSM + Supabase).
- **[Limitaciones de la estimación de ingresos](docs/REVENUE_ESTIMATION.md)**: fórmulas exactas en el código, discrepancia entre ingreso diario y mensual, datos simulados en comparativas históricas y constantes del calculador DevEx.

---

## Pruebas

Para ejecutar la suite de pruebas del backend desde `backend/`:

```bash
# Linux / macOS
./gradlew test

# Windows (PowerShell)
.\gradlew.bat test
```

> [!NOTE]
> Las estimaciones de ingresos mostradas por la aplicación son heurísticas aproximadas basadas únicamente en CCU y **no representan ingresos reales** de Roblox. Consulta [`docs/REVENUE_ESTIMATION.md`](docs/REVENUE_ESTIMATION.md) antes de interpretarlas.
