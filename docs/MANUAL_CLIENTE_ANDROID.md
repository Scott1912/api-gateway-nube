# Manual del Cliente Móvil Android (`GatewayClient`)

Esta guía detalla cómo abrir, configurar, enlazar por cable USB y operar la aplicación nativa en **Kotlin (Jetpack Compose)** contra el backend contenerizado que corre en tu computadora.

---

## 1. Requisitos previos

* **Backend activo:** los 4 contenedores de `api-gateway` deben estar corriendo (`docker compose ps` y `curl.exe http://localhost:8080/health` respondiendo `200 OK`).
* **Android Studio** instalado (con Android SDK y `platform-tools` descargados; no se requiere emulador / AVD).
* **Teléfono Android físico** y un **cable USB de datos** (no solo de carga).

---

## 2. Abrir el proyecto `GatewayClient` en Android Studio

1. Abre **Android Studio**.
2. Selecciona **Open** y elige la carpeta `api-gateway-nube\GatewayClient`.
3. Espera a que termine la sincronización automática (**Gradle Sync**). Al abrirlo en una máquina nueva, Android Studio regenerará automáticamente el archivo `local.properties` con la ruta del SDK de esa computadora y descargará las dependencias declaradas en `app/build.gradle.kts` (`Retrofit 2.11.0`, `converter-gson 2.11.0` y `OkHttp 4.12.0`).
4. Verifica en `app/src/main/AndroidManifest.xml` que estén presentes:
   * `<uses-permission android:name="android.permission.INTERNET" />`
   * `android:usesCleartextTraffic="true"` dentro de `<application ...>` (necesario exclusivamente para tráfico HTTP local hacia `http://localhost:8080/` sobre el túnel USB).

---

## 3. Habilitar Depuración por USB en el teléfono

1. En el teléfono Android ve a **Ajustes → Acerca del teléfono**.
2. Toca **7 veces seguidas** sobre **Número de compilación** hasta ver el mensaje de que ya eres desarrollador.
3. Regresa a **Ajustes → Sistema → Opciones para desarrolladores** (en algunos equipos está en *Ajustes adicionales*).
4. Activa el interruptor **Depuración por USB**.
5. Conecta el teléfono a la computadora con el cable USB. Cuando aparezca el diálogo *¿Permitir depuración por USB?* en la pantalla del teléfono, marca **Permitir siempre desde esta computadora** y toca **Permitir**.

---

## 4. Crear el túnel de red por USB (`adb.exe reverse`)

Como el backend corre en una red privada local (`localhost:8080` de la PC) y no en Internet, se utiliza `adb reverse` para mapear el puerto `8080` del teléfono hacia el puerto `8080` de la computadora a través del cable USB.

Abre **PowerShell** (o la terminal integrada `>_` de Android Studio) y ejecuta estos comandos usando la ruta completa de `adb.exe` (evita errores si `platform-tools` no está en el `PATH` de Windows):

```powershell
# 1. Confirmar que el teléfono aparece autorizado ("device")
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" devices

# 2. Abrir el puente de red del puerto 8080 por USB
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" reverse tcp:8080 tcp:8080

# 3. Verificar que la regla de reenvío quedó activa
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" reverse --list
```

**Verificación:**
* El comando 1 muestra `<numero_serie>    device`.
* El comando 3 muestra una línea con `tcp:8080 tcp:8080`.
* En la barra superior de Android Studio aparece el modelo de tu teléfono seleccionado como dispositivo destino.

> **Nota importante:** el túnel `adb reverse` se desactiva cada vez que desconectas el cable USB o reinicias la computadora. Vuelve a ejecutar el comando 2 antes de cada sesión de pruebas.

---

## 5. Ejecutar la aplicación y uso de las 3 pantallas

Haz clic en el botón **Run (▶)** en la barra superior de Android Studio para compilar e instalar `GatewayClient` en tu teléfono físico.

![Wireframes de las tres pantallas del cliente móvil](diagramas/diagrama_4.png)

La aplicación se navega mediante la barra inferior fija con **3 pantallas**:

### Pantalla 1: `Conexión` (Conexión al Gateway)
* **URL base:** precargada con `http://localhost:8080`.
* **X-API-Key:** precargada con `clave-free-123`.
* **Chips de selección rápida:** toca **Plan Free (5/m)** para asignar `clave-free-123` o **Plan Pro (20/m)** para asignar `clave-pro-456`. El valor seleccionado se comparte automáticamente con las otras dos pestañas.
* **PROBAR CONEXIÓN (/health):** invoca `GET /health` y actualiza la tarjeta de estado de `gateway`, `redis` y `postgres` de `[ -- ]` a **`[ OK ]`** en verde junto con el código HTTP y la latencia medida.

### Pantalla 2: `Pruebas` (Consola Rate Limiting)
* **Tarjeta de cuota disponible:** muestra `X / 5` (Plan Free) o `X / 20` (Plan Pro), barra de progreso dinámica y contador `Reinicia en: XX s` leídos directamente de los encabezados `X-RateLimit-Limit`, `X-RateLimit-Remaining` y `X-RateLimit-Reset`.
* **Enviar 1 req:** ejecuta una llamada individual a `GET /api/v1/resources`. Útil para observar `X-Cache: MISS` en la primera consulta y `X-Cache: HIT` con caída drástica de latencia en las siguientes dentro de 30 segundos.
* **Ráfaga x10:** dispara 10 peticiones consecutivas contra `GET /api/v1/resources`. Con Plan Free (5/m) permite demostrar el cambio inmediato a rojo y el rechazo **`429 Too Many Requests`** (`X-Cache: BYPASS`) al agotar la cuota.
* **Panel de última respuesta:** despliega código HTTP, estado `X-Cache`, latencia en milisegundos y el cuerpo JSON devuelto (`data`/`latency_ms` o `error`/`message`/`retry_after`).

### Pantalla 3: `Historial` (Métricas y Auditoría)
* Consulta `GET /api/v1/metrics` al abrir la pestaña o tocar actualizar (esta ruta no consume cuota de *Rate Limiting*).
* **4 tarjetas KPI:** `Total Req`, `Bloqueadas % (429)`, `Cache HIT %` y `Latencia Prom ms`.
* **Filtros de auditoría:** botones **Todas**, **200 OK** y **429 Bloq** para segmentar la lista `recent_logs` (muestra código HTTP, endpoint `/resources`, `cache_status`, latencia en ms y hora).

---

## 6. Solución de errores comunes

| Error o síntoma | Causa probable | Solución en Windows PowerShell / Android |
| :--- | :--- | :--- |
| `El término 'adb' no se reconoce...` | La carpeta `platform-tools` no está en el `PATH` de Windows. | Usa la ruta completa `& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" ...` o revisa `sdk.dir` en `local.properties`. |
| `adb devices` aparece vacío | Cable solo de carga, interruptor de depuración apagado (Android lo apaga tras reiniciar) o modo USB en MTP. | Reactiva **Depuración por USB** en el celular, cambia el modo USB a **PTP** o **Transferencia de archivos** y reinicia el servicio ADB con:<br>`& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" kill-server`<br>`& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" devices` |
| `adb devices` muestra `unauthorized` | Falta aceptar la clave RSA de la computadora en el teléfono. | Desbloquea el teléfono, desconecta y vuelve a conectar el cable USB y acepta el aviso de **Depuración por USB**. |
| La app marca error de conexión / `Connection refused` | Docker está detenido o se perdió el túnel `adb reverse`. | Comprueba `docker compose ps` y `curl.exe http://localhost:8080/health`; luego vuelve a ejecutar `adb.exe reverse tcp:8080 tcp:8080`. |
| `CLEARTEXT communication to localhost not permitted` | Falta habilitar HTTP local en el manifiesto. | Confirma que `android:usesCleartextTraffic="true"` esté dentro de `<application>` en `AndroidManifest.xml`. |
| Primera petición sale `X-Cache: HIT` en vez de `MISS` | Se ejecutó una prueba hace menos de 30 segundos y la clave sigue en Redis. | Espera 30 s a que expire el TTL o limpia Redis con `docker exec gateway_redis redis-cli FLUSHDB`. |