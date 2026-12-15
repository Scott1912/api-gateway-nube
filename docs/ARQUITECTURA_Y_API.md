# Arquitectura Técnica y Contrato de API REST

Este documento concentra las especificaciones de infraestructura, flujo de procesamiento, estructuras de datos (Redis y PostgreSQL) y contrato HTTP/JSON implementadas en el proyecto.

---

## 1. Arquitectura de contenedores (`gateway_net`)

El sistema opera en una **red privada local contenerizada** de tipo `bridge` llamada `gateway_net`, definida en `api-gateway/docker-compose.yml`.

![Arquitectura de contenedores en gateway_net](diagramas/diagrama_1.png)

* **`api-gateway` (`api_gateway`, puerto `8080`):** implementado en Go; único punto de entrada HTTP. Valida `X-API-Key` contra PostgreSQL, aplica *Rate Limiting* y caché en Redis, reenvía peticiones `MISS` hacia `upstream-service` y registra auditoría síncrona en `request_logs`.
* **`upstream-service` (`upstream_service`, puerto `8081`):** microservicio en Go que simula un backend interno con un retardo artificial de ~25 ms para evidenciar la ganancia de rendimiento de la caché en memoria.
* **`redis` (`gateway_redis`, `redis:7-alpine`, puerto `6379`):** motor clave-valor en memoria RAM con verificación de salud (`redis-cli ping`).
* **`postgres` (`gateway_postgres`, `postgres:16-alpine`, puerto `5432`):** base de datos relacional con volumen persistente `pg_data`, inicialización automática mediante `./db/init.sql` y verificación de salud (`pg_isready`).

### Variables de entorno del Gateway (`docker-compose.yml`)
* `PORT`: `"8080"`
* `DATABASE_URL`: `"postgres://gateway_user:gateway_pass@postgres:5432/gateway_db?sslmode=disable"`
* `REDIS_ADDR`: `"redis:6379"`
* `UPSTREAM_URL`: `"http://upstream-service:8081"`

---

## 2. Flujo de procesamiento (*Rate Limiting* y caché)

![Diagrama de secuencia del flujo de Rate Limiting y caché](diagramas/diagrama_2.png)

Cada solicitud recibida en `GET /api/v1/resources` sigue estrictamente esta secuencia:

1. **Autenticación (`X-API-Key`):** el gateway verifica la llave contra PostgreSQL (`api_clients` + `rate_limit_plans`). Si falta o no existe, responde `401 Unauthorized`.
2. **Evaluación de ventana fija en Redis:** incrementa atómicamente `rl:{client_id}:/api/v1/resources` con `INCR`. Si el contador es `1`, asigna expiración de 60 s con `EXPIRE`; lee el tiempo restante con `TTL`.
3. **Bloqueo (`429 Too Many Requests`):** si el contador excede `max_requests` del plan (5 en Plan Free o 20 en Plan Pro), asigna `X-Cache: BYPASS`, registra el bloqueo de forma síncrona en `request_logs` y responde `429` con `retry_after` sin consultar caché ni `upstream-service`.
4. **Consulta de caché en Redis (`HIT` vs. `MISS`):** si hay cuota disponible, ejecuta `GET cache:GET:/api/v1/resources`:
   * **`HIT`:** devuelve el JSON almacenado en memoria, marca `X-Cache: HIT` y registra la petición en `request_logs` con estado `200`.
   * **`MISS`:** consulta `http://upstream-service:8081`, guarda la respuesta en Redis con `SETEX` (TTL 30 s), marca `X-Cache: MISS`, inserta el registro en `request_logs` con estado `200` y responde al cliente.

---

## 3. Estructura de claves en Redis

Redis administra exactamente **2 patrones de claves** en memoria:

| Patrón de clave | Tipo | TTL | Comandos | Propósito | Ejemplo de valor |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `rl:{client_id}:{ruta}` | `STRING` (entero) | `60 s` | `INCR`, `EXPIRE`, `TTL` | Contador de peticiones en la ventana fija actual del cliente | `"5"` |
| `cache:GET:/api/v1/resources` | `STRING` (JSON) | `30 s` | `GET`, `SETEX` | Respuesta JSON cacheada del servicio `upstream-service` | `{"data":[...]}` |

---

## 4. Esquema relacional en PostgreSQL (`db/init.sql`)

![Modelo Entidad-Relación de PostgreSQL](diagramas/diagrama_3.png)

La base de datos `gateway_db` contiene **3 tablas** con llaves primarias enteras autoincrementales (`SERIAL`):

### `rate_limit_plans`
Define los planes de cuota disponibles.
* `id` (`SERIAL PRIMARY KEY`)
* `name` (`VARCHAR(100) UNIQUE NOT NULL`) — precargados: `'Plan Free'`, `'Plan Pro'`
* `max_requests` (`INT NOT NULL`) — `5` (Free) y `20` (Pro)
* `window_seconds` (`INT NOT NULL`) — `60`

### `api_clients`
Asocia cada llave `X-API-Key` con un plan.
* `id` (`SERIAL PRIMARY KEY`)
* `plan_id` (`INT NOT NULL REFERENCES rate_limit_plans(id)`)
* `api_key` (`VARCHAR(255) UNIQUE NOT NULL`) — precargadas: `'clave-free-123'`, `'clave-pro-456'`

### `request_logs`
Almacena de forma síncrona cada petición procesada sobre `/api/v1/resources` para auditoría y cálculo de KPIs.
* `id` (`SERIAL PRIMARY KEY`)
* `client_id` (`INT REFERENCES api_clients(id) ON DELETE SET NULL`)
* `endpoint` (`VARCHAR(255) NOT NULL`)
* `status_code` (`INT NOT NULL`) — `200`, `429`, etc.
* `cache_status` (`VARCHAR(16) NOT NULL`) — `'HIT'`, `'MISS'` o `'BYPASS'`
* `latency_ms` (`INT NOT NULL`)
* `created_at` (`TIMESTAMPTZ NOT NULL DEFAULT NOW()`)
* **Índices:** `idx_request_logs_created_at (created_at DESC)` e `idx_request_logs_client_id (client_id)`.

---

## 5. Contrato de endpoints REST

El gateway expone exactamente **3 endpoints**:

| Método | Ruta | Encabezado requerido | Rate Limit | Función | Códigos HTTP |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `GET` | `/health` | Ninguno | No | Verifica conectividad con Gateway, Redis y PostgreSQL | `200`, `503` |
| `GET` | `/api/v1/resources` | `X-API-Key` | Sí + Caché | Devuelve los nodos cloud aplicando cuota y caché | `200`, `401`, `429` |
| `GET` | `/api/v1/metrics` | `X-API-Key` | No | Devuelve métricas agregadas y últimos eventos de `request_logs` | `200`, `401` |

### Encabezados HTTP devueltos en `GET /api/v1/resources`
* `X-RateLimit-Limit`: cuota máxima del plan (`5` o `20`).
* `X-RateLimit-Remaining`: peticiones restantes en la ventana actual (`0` al bloquear).
* `X-RateLimit-Reset`: segundos restantes hasta reiniciar la ventana fija.
* `X-Cache`: estado de caché (`MISS`, `HIT` o `BYPASS`).

---

## 6. Ejemplos de respuestas JSON

### 1. `GET /health` (`200 OK`)
```json
{
  "status": "ok",
  "services": {
    "gateway": "ok",
    "redis": "ok",
    "postgres": "ok"
  }
}
```

### 2. `GET /api/v1/resources` (`200 OK` — `X-Cache: HIT | MISS`)
```json
{
  "data": [
    { "id": 1, "name": "Nodo Cloud CDMX", "status": "active" },
    { "id": 2, "name": "Nodo Cloud MTY", "status": "active" }
  ],
  "latency_ms": 4
}
```

### 3. `GET /api/v1/resources` (`429 Too Many Requests` — `X-Cache: BYPASS`)
```json
{
  "error": "rate_limit",
  "message": "Límite excedido",
  "retry_after": 42
}
```

### 4. `GET /api/v1/metrics` (`200 OK`)
```json
{
  "total_requests": 22,
  "blocked_percent": 23,
  "cache_hit_percent": 68,
  "avg_latency_ms": 5,
  "recent_logs": [
    {
      "time": "14:05:12",
      "endpoint": "/resources",
      "status_code": 429,
      "cache_status": "BYPASS",
      "latency_ms": 1
    }
  ]
}
```