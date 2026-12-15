# Manual de Instalación y Operación del Backend (`api-gateway`)

Esta guía describe paso a paso cómo desplegar, verificar, inspeccionar y reiniciar desde cero el ecosistema de **4 contenedores Docker** del proyecto en **Windows PowerShell**.

---

## 1. Requisitos previos

* **Sistema operativo:** Windows 10 / 11 (64 bits) con **PowerShell**.
* **Docker Desktop** instalado y en ejecución (con soporte para `docker compose` v2).
* **Puertos libres en el equipo anfitrión:**
  * `8080` → `api-gateway` (único punto de acceso para clientes y móvil)
  * `8081` → `upstream-service`
  * `6379` → `redis`
  * `5432` → `postgres`

*(Nota: No es obligatorio tener Go, PostgreSQL ni Redis instalados directamente en Windows, ya que los `Dockerfile` compilan los binarios dentro de contenedores).*

Verifica que Docker funcione correctamente antes de iniciar:

```powershell
docker --version
docker compose version
```

---

## 2. Despliegue con Docker Compose

1. Abre **Docker Desktop** y espera hasta ver el estado **Engine running** en verde.
2. Abre **PowerShell** y navega a la carpeta del backend:

```powershell
cd ruta\hacia\api-gateway-nube\api-gateway
```

3. Compila las imágenes de Go (`Dockerfile.gateway` y `Dockerfile.upstream`) y levanta los 4 contenedores en segundo plano:

```powershell
docker compose up --build -d
```

4. Comprueba que los 4 contenedores estén activos y que PostgreSQL y Redis aparezcan como `(healthy)`:

```powershell
docker compose ps
```

**Resultado esperado:** deben listarse `api_gateway` (`:8080`), `upstream_service` (`:8081`), `gateway_redis` (`:6379`, `healthy`) y `gateway_postgres` (`:5432`, `healthy`) conectados en la red `gateway_net`.

---

## 3. Pruebas funcionales paso a paso (`curl.exe`)

> **Importante en Windows PowerShell:** escribe siempre **`curl.exe`** (con `.exe`). Si escribes únicamente `curl`, PowerShell ejecuta su alias interno `Invoke-WebRequest` y los parámetros `-i` y `-H` fallarán.

Ejecuta las pruebas 2 a 4 de forma continua (en menos de 30 segundos) para observar la transición de caché `MISS → HIT` y el bloqueo `429` dentro de la misma ventana de 60 segundos:

### Prueba 1: Salud de los servicios (`GET /health`)
No requiere `X-API-Key` ni consume cuota:
```powershell
curl.exe -i http://localhost:8080/health
```
*Esperado:* `HTTP/1.1 200 OK` y `{"status":"ok","services":{"gateway":"ok","redis":"ok","postgres":"ok"}}`.

### Prueba 2: Rechazo sin autenticación (`401 Unauthorized`)
```powershell
curl.exe -i http://localhost:8080/api/v1/resources
```
*Esperado:* `HTTP/1.1 401 Unauthorized`.

### Prueba 3: Primera petición con Plan Free (`200 OK` + `X-Cache: MISS`)
```powershell
curl.exe -i http://localhost:8080/api/v1/resources -H "X-API-Key: clave-free-123"
```
*Esperado:* `HTTP/1.1 200 OK`, `X-Cache: MISS`, `X-Ratelimit-Limit: 5`, `X-Ratelimit-Remaining: 4` y una latencia aproximada de 25–65 ms (debido al retardo simulado de `upstream-service`).

### Prueba 4: Segunda petición dentro de 30 s (`200 OK` + `X-Cache: HIT`)
```powershell
curl.exe -i http://localhost:8080/api/v1/resources -H "X-API-Key: clave-free-123"
```
*Esperado:* `HTTP/1.1 200 OK`, `X-Cache: HIT`, `X-Ratelimit-Remaining: 3` y latencia reducida a ~0–3 ms al responder desde Redis.

### Prueba 5: Agotar cuota del Plan Free y disparar bloqueo (`429 Too Many Requests`)
Envía 4 peticiones seguidas (las 3 primeras agotan el límite de 5; la 6.ª petición total se bloquea):
```powershell
1..4 | ForEach-Object {
    Write-Host "`n--- Petición extra $_ ---"
    curl.exe -i http://localhost:8080/api/v1/resources -H "X-API-Key: clave-free-123"
}
```
*Esperado en el último intento:* `HTTP/1.1 429 Too Many Requests`, `X-Cache: BYPASS`, `X-Ratelimit-Remaining: 0` y cuerpo JSON `{"error":"rate_limit","message":"Límite excedido","retry_after":...}`.

### Prueba 6: Probar Plan Pro (límite de 20 req / 60 s)
```powershell
curl.exe -i http://localhost:8080/api/v1/resources -H "X-API-Key: clave-pro-456"
```
*Esperado:* `HTTP/1.1 200 OK` con `X-Ratelimit-Limit: 20` y `X-Ratelimit-Remaining: 19`.

### Prueba 7: Consultar métricas y auditoría (`GET /api/v1/metrics`)
Requiere `X-API-Key`, pero **no** consume cuota de *Rate Limiting*:
```powershell
curl.exe -i http://localhost:8080/api/v1/metrics -H "X-API-Key: clave-free-123"
```
*Esperado:* `HTTP/1.1 200 OK` con `total_requests`, `blocked_percent`, `cache_hit_percent`, `avg_latency_ms` y la lista `recent_logs`.

---

## 4. Inspección interna de Redis y PostgreSQL

### Inspeccionar claves y TTL activos en Redis
```powershell
# Listar claves activas en memoria
docker exec gateway_redis redis-cli KEYS "*"

# Ver tiempo restante (segundos) de la ventana de Rate Limit del cliente 1 (Plan Free)
docker exec gateway_redis redis-cli TTL "rl:1:/api/v1/resources"

# Ver tiempo restante (segundos) de la respuesta en caché
docker exec gateway_redis redis-cli TTL "cache:GET:/api/v1/resources"

# Comprobar respuesta de Redis
docker exec gateway_redis redis-cli ping
```

### Inspeccionar tablas y registros en PostgreSQL
```powershell
# Listar las 3 tablas creadas por db/init.sql
docker exec -it gateway_postgres psql -U gateway_user -d gateway_db -c "\dt"

# Ver planes y clientes precargados
docker exec -it gateway_postgres psql -U gateway_user -d gateway_db -c "SELECT c.id, c.api_key, p.name, p.max_requests, p.window_seconds FROM api_clients c JOIN rate_limit_plans p ON c.plan_id = p.id;"

# Consultar los últimos 10 registros de auditoría
docker exec -it gateway_postgres psql -U gateway_user -d gateway_db -c "SELECT id, client_id, endpoint, status_code, cache_status, latency_ms, created_at FROM request_logs ORDER BY id DESC LIMIT 10;"
```

---

## 5. Monitoreo de consumo de recursos (`docker stats`)

Para obtener una fotografía instantánea del consumo de CPU y memoria RAM de los 4 contenedores sin bloquear la terminal:

```powershell
docker stats --no-stream
```

En las pruebas de validación del proyecto, el consumo total del stack completo se mantuvo en **57.73 MiB** de memoria residente combinada.

---

## 6. Mantenimiento, reinicio limpio y apagado

### Limpiar métricas y caché para empezar pruebas desde cero (sin borrar planes ni llaves)
```powershell
docker exec gateway_postgres psql -U gateway_user -d gateway_db -c "TRUNCATE TABLE request_logs RESTART IDENTITY;"
docker exec gateway_redis redis-cli FLUSHDB
```

### Detener y volver a encender conservando la base de datos (`pg_data`)
```powershell
# Detener contenedores sin perder datos
docker compose stop

# Reanudar contenedores posteriormente
docker compose start
```

### Ver registros (logs) de un contenedor específico
```powershell
docker compose logs -f api-gateway
```

### Borrar completamente contenedores, red y volumen `pg_data` (reinicio total)
```powershell
docker compose down -v
```
*(Al volver a ejecutar `docker compose up --build -d`, PostgreSQL reejecutará automáticamente `db/init.sql` desde cero).*