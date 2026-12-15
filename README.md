# API Gateway Contenerizado con Rate Limiting, Caché en Memoria y Monitoreo Móvil

Proyecto final de la unidad de aprendizaje **Cómputo en la Nube**  
**Escuela Superior de Física y Matemáticas (ESFM - IPN)** · Licenciatura en Matemática Algorítmica  
**Autor:** Bryan Chávez

Sistema distribuido desplegado en una **red privada local contenerizada** (`gateway_net`) con Docker Compose. Implementa una puerta de enlace (*API Gateway*) en **Go** que protege un servicio interno mediante autenticación por llave (`X-API-Key`), control de tráfico por ventana fija (*Rate Limiting*) y caché temporal en **Redis**, registro síncrono de auditoría en **PostgreSQL**, y monitoreo en tiempo real desde un cliente móvil nativo en **Kotlin (Android)** conectado vía USB (`adb reverse`).

---

## Arquitectura del sistema

![Arquitectura de contenedores en gateway_net y enlace ADB](docs/diagramas/diagrama_1.png)

El despliegue orquesta **4 contenedores** aislados dentro de la red privada `gateway_net` con el volumen persistente `pg_data`:

| Contenedor | Imagen / Tecnología | Puerto | Rol en el sistema |
| :--- | :--- | :--- | :--- |
| `api_gateway` | Go (`Dockerfile.gateway`) | `8080:8080` | Punto único de entrada; valida `X-API-Key`, aplica *Rate Limiting*, gestiona caché y guarda logs. |
| `upstream_service` | Go (`Dockerfile.upstream`) | `8081:8081` | Servicio backend simulado (~25 ms de retardo) que devuelve la lista de nodos cloud. |
| `gateway_redis` | `redis:7-alpine` | `6379:6379` | Almacén en memoria para contadores de cuota (TTL 60 s) y caché de respuestas (TTL 30 s). |
| `gateway_postgres` | `postgres:16-alpine` | `5432:5432` | Persistencia relacional de planes, clientes (`api_clients`) y auditoría (`request_logs`). |

---

## Estructura del repositorio

```text
api-gateway-nube/
├── README.md                              # Portada, inicio rápido y resumen de resultados
├── .gitignore                             # Exclusiones para Android/Gradle, Go y Windows
├── api-gateway/                           # Backend contenerizado en Go + Docker Compose
│   ├── cmd/
│   │   ├── gateway/main.go                # Servidor principal del API Gateway (:8080)
│   │   └── upstream/main.go               # Servicio upstream simulado (:8081)
│   ├── db/
│   │   └── init.sql                       # Esquema SQL (3 tablas) y datos semilla
│   ├── internal/                          # Lógica de handlers, Rate Limiting y caché
│   ├── Dockerfile.gateway
│   ├── Dockerfile.upstream
│   ├── docker-compose.yml                 # Orquestación de los 4 contenedores y gateway_net
│   ├── go.mod
│   └── go.sum
├── GatewayClient/                         # Cliente móvil nativo Android (Kotlin + Jetpack Compose)
└── docs/
    ├── MANUAL_INSTALACION_BACKEND.md      # Instalación, pruebas curl.exe, Redis/Postgres y docker stats
    ├── MANUAL_CLIENTE_ANDROID.md          # Android Studio, depuración USB, adb reverse y 3 pantallas
    ├── ARQUITECTURA_Y_API.md              # Contenedores, claves Redis, esquema SQL y contrato REST
    └── diagramas/
        ├── diagrama_1.png                 # Arquitectura de contenedores y puente ADB
        ├── diagrama_2.png                 # Diagrama de secuencia (Rate Limiting y caché)
        ├── diagrama_3.png                 # Modelo Entidad-Relación de PostgreSQL
        └── diagrama_4.png                 # Wireframes de las 3 pantallas del cliente Android
```

---

## Inicio rápido (Windows PowerShell)

1. **Abrir Docker Desktop** y esperar a que indique **Engine running**.
2. **Levantar los 4 contenedores** desde la carpeta `api-gateway`:
   ```powershell
   cd api-gateway
   docker compose up --build -d
   docker compose ps
   ```
3. **Verificar el estado de los servicios** (`/health`):
   ```powershell
   curl.exe -i http://localhost:8080/health
   ```
4. **Probar el endpoint protegido** con el Plan Free:
   ```powershell
   curl.exe -i http://localhost:8080/api/v1/resources -H "X-API-Key: clave-free-123"
   ```
5. **Enlazar el teléfono Android físico por cable USB** (con *Depuración por USB* activa):
   ```powershell
   & "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" reverse tcp:8080 tcp:8080
   ```
6. Abrir la carpeta `GatewayClient` en **Android Studio** y ejecutar la app en el dispositivo físico.

---

## Credenciales y planes de prueba

El script `api-gateway/db/init.sql` precarga automáticamente dos planes y dos llaves de acceso en texto plano listas para pruebas:

| Plan | Encabezado `X-API-Key` | Límite de cuota | Ventana fija |
| :--- | :--- | :--- | :--- |
| **Plan Free** | `clave-free-123` | 5 peticiones | 60 segundos |
| **Plan Pro** | `clave-pro-456` | 20 peticiones | 60 segundos |

---

## Resumen de resultados experimentales reales

### 1. Validación funcional del backend (`curl.exe`, 6 peticiones con Plan Free)

| Escenario | Código HTTP | Encabezado `X-Cache` | Latencia / Comportamiento observado |
| :--- | :--- | :--- | :--- |
| Verificación de salud (`GET /health`) | `200 OK` | N/A | `gateway`, `redis` y `postgres` en estado `"ok"` |
| Sin llave (`GET /api/v1/resources`) | `401 Unauthorized` | N/A | Acceso rechazado antes de consultar Redis o upstream |
| Petición 1 (`clave-free-123`) | `200 OK` | `MISS` | `61 ms` (`Remaining: 4`, `Reset: 60`) — consulta a `upstream-service` y `SETEX` en Redis |
| Petición 2 (`clave-free-123`) | `200 OK` | `HIT` | `2 ms` (~97% de reducción frente a `MISS`, `Remaining: 3`) |
| Peticiones 3 a 5 (`clave-free-123`) | `200 OK` | `HIT` | `1 ms`, `1 ms` y `0 ms` desde memoria (`Remaining: 2 → 1 → 0`) |
| Petición 6 (`clave-free-123`) | `429 Too Many Requests` | `BYPASS` | Bloqueo inmediato (`Remaining: 0`, `retry_after: 42`) |
| Métricas (`GET /api/v1/metrics`) | `200 OK` | N/A | `total_requests: 6`, `blocked_percent: 17`, `cache_hit_percent: 67`, `avg_latency_ms: 11` |

### 2. Pruebas de extremo a extremo en Android físico y consumo de contenedores

| Indicador medido | Resultado real | Origen de la medición |
| :--- | :--- | :--- |
| Peticiones totales auditadas | **22 peticiones** | Pantalla *Historial* (`GET /api/v1/metrics`) tras reinicio limpio |
| Tasa de bloqueo (`429`) | **23%** (5 de 22) | Ráfagas de prueba en Plan Free (`0–1 ms` en servidor / `11 ms` en cliente Android) |
| Tasa de aciertos en caché (`HIT`) | **68%** (15 de 22) | Consultas repetidas dentro del TTL de 30 s en Redis |
| Latencia promedio global | **5 ms** | Promedio calculado sobre `request_logs` en PostgreSQL |
| Verificación `/health` desde móvil | **108 ms** (inicial Free) / **9 ms** (Pro) | Pantalla *Conexión* en dispositivo físico vía `adb reverse` |
| Consumo total de memoria RAM | **57.73 MiB** | Suma de los 4 contenedores mediante `docker stats --no-stream` |

---

## Documentación y manuales detallados

* **[Manual de instalación y operación del Backend](docs/MANUAL_INSTALACION_BACKEND.md):** Requisitos, Docker Compose, pruebas `curl.exe`, inspección de Redis/PostgreSQL y monitoreo con `docker stats`.
* **[Manual del Cliente Móvil Android](docs/MANUAL_CLIENTE_ANDROID.md):** Configuración en Android Studio, depuración USB, túnel `adb.exe reverse`, guía de las 3 pantallas y solución de errores frecuentes.
* **[Arquitectura y Contrato de API](docs/ARQUITECTURA_Y_API.md):** Topología de contenedores, estructura de claves en Redis, esquema relacional en PostgreSQL y ejemplos JSON exactos.