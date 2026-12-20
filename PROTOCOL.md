# Protocolo de control de Proyecta TV (v1)

El receptor (la TV) expone un servidor HTTP/1.1 simple en el **puerto TCP 47900**. Además de la página para celulares (`GET /`), solo responde a los endpoints de abajo; cualquier otra ruta devuelve `404`. Los cuerpos de la API son JSON en UTF-8 y cada respuesta cierra la conexión.

## Descubrimiento (mDNS / DNS-SD)

- Tipo de servicio: `_proyecta._tcp`
- Nombre de instancia: el nombre de la TV (editable en la TV)
- Puerto: el del servidor de control
- Registros TXT: `id` (identificador estable de la TV), `v` (versión del protocolo, `1`), `api` (puerto de control)

## `GET /` (página para celulares)

El QR de la TV apunta a `http://<ip>:47900/?k=<clave>`. Es una página HTML sin recursos externos (con `Content-Security-Policy` estricta) que consulta `GET /api/v1/status` cada 1,5 s.

## `GET /api/v1/status?k=<clave>`

```json
{ "name": "Sala 3", "state": "pairing", "sender": "PC-Profesor", "pin": "4827" }
```

- `state`: `idle`, `connecting`, `pairing` o `streaming`. `lastError` aparece si el último intento falló.
- `pin` solo se incluye durante `pairing` y si `k` es la clave vigente del QR. La clave es aleatoria (12 caracteres) y cambia al terminar cada emparejamiento, salga bien o mal.

## `GET /api/v1/info`

```json
{"name": "Sala 3", "id": "6f1c…", "protocol": "1", "state": "idle", "lastError": "…"}
```

`state` puede ser:

| Estado | Significado |
|---|---|
| `idle` | Esperando. Si el último intento falló, viene `lastError`. |
| `connecting` | Contactando al Sunshine del emisor. |
| `pairing` | La TV muestra un PIN. El emisor busca la solicitud pendiente de la TV en Sunshine (`GET https://localhost:47990/api/pin`) y la aprueba con el PIN (`POST /api/pin` con `pairing_id`, `pin` y `name`). |
| `streaming` | Mostrando la pantalla de un emisor. |

## `POST /api/v1/cast`

Le pide a la TV que muestre la pantalla de **quien envía la solicitud**. La TV se conecta a la IP de origen de la conexión TCP y nunca a una dirección indicada en el cuerpo.

Cuerpo (todos los campos son opcionales):

```json
{"sender": "Notebook Profe", "port": 47989, "app": "Desktop"}
```

- `sender`: nombre que se muestra en la TV.
- `port`: puerto HTTP de Sunshine (47989 por defecto).
- `app`: aplicación de Sunshine que se va a mostrar. Si no existe, se usa "Desktop", luego "Escritorio" y, si tampoco están, la primera de la lista.

Respuestas:
- `202 {"state":"connecting"}`: aceptada. El emisor debe consultar `/info` hasta llegar a `streaming` o a `idle` (error).
- `409 {"state":"busy"}`: otro emisor se está conectando o emparejando.
- `503`: la TV aún está iniciando.

Si la TV ya muestra otro computador, responde `409 busy`, salvo que en la TV se haya activado *Ajustes → Otro computador puede reemplazar la transmisión*. El mismo computador que está transmitiendo siempre puede volver a conectarse.

## `POST /api/v1/stop`

Detiene la transmisión. Solo lo acepta desde la IP que está transmitiendo (si no, responde `403`).

## Seguridad

- El emparejamiento usa el mecanismo de Moonlight y Sunshine: certificados de cliente y servidor fijados, más un PIN que solo se ve en la TV.
- Entregar el PIN a Sunshine requiere el usuario y la contraseña de la interfaz web de Sunshine de ese computador.
- El canal de control no está cifrado ni autenticado. Cualquier equipo de la red puede pedir que la TV muestre **su propia** pantalla (que antes debe emparejarse con el PIN), pero no puede hacer que muestre la de otro.
