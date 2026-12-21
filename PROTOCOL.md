# Protocolo de control de Proyecta TV (v1)

El receptor (la TV) expone un servidor HTTP/1.1 simple en el **puerto TCP 47900**. Además de la página para celulares (`GET /`), solo responde a los endpoints de abajo; cualquier otra ruta devuelve `404`. Los cuerpos de la API son JSON en UTF-8 y cada respuesta cierra la conexión.

## Descubrimiento (mDNS / DNS-SD)

- Tipo de servicio: `_proyecta._tcp`
- Nombre de instancia: el nombre de la TV (editable en la TV)
- Puerto: el del servidor de control
- Registros TXT: `id` (identificador estable de la TV), `v` (versión del protocolo, `1`), `api` (puerto de control)

## `GET /` (página para celulares)

El QR de la TV apunta a `http://<ip>:47900/?k=<clave>`. Es una página HTML sin recursos externos (con `Content-Security-Policy` estricta) que consulta `GET /api/v1/status` cada 1,5 s.

La página también permite **mostrar fotos o PDF desde el celular** sin instalar nada: usa las mismas peticiones de «Mostrar archivos» (`/api/v1/show`), achica las fotos a 2560 px en el navegador y guarda el token y el nombre en el almacenamiento local del navegador.

## `GET /api/v1/status?k=<clave>`

```json
{ "name": "Sala 3", "state": "pairing", "sender": "PC-Profesor", "pin": "4827" }
```

- `state`: `idle`, `connecting`, `pairing` o `streaming`. `lastError` aparece si el último intento falló.
- `pin` solo se incluye durante `pairing` y si `k` es la clave vigente del QR. La clave es aleatoria (12 caracteres) y cambia al terminar cada emparejamiento, salga bien o mal.

## `GET /api/v1/info`

```json
{"name": "Sala 3", "id": "6f1c…", "protocol": "1", "roomCode": "26-TE", "state": "streaming", "screen": "live"}
```

- `roomCode`: el código de sala que muestra la TV (ver más abajo).
- `screen`: solo durante `streaming`: `live`, `black` o `freeze`.
- `show`: solo mientras la TV muestra archivos: `{"index": 0, "count": 12, "paused": false, "mine": true}` (`mine`: los envió quien pregunta).
- `version`: versión de la app de la TV. `schedule`: horario de uso (`"07:30-18:30/12345"`, vacío si no hay). `usage`: uso de los últimos 7 días, `{"casts": 12, "minutes": 340, "shows": 3}`; se guarda solo en la TV (60 días) y no se envía a Internet.
- La respuesta depende de quién pregunta: el computador que espera aprobación ve `waiting_approval`, y si lo rechazaron ve `idle` con `lastError` durante un minuto.

`state` puede ser:

| Estado | Significado |
|---|---|
| `idle` | Esperando. Si el último intento falló, viene `lastError`. |
| `connecting` | Contactando al Sunshine del emisor. |
| `pairing` | La TV muestra un PIN. El emisor busca la solicitud pendiente de la TV en Sunshine (`GET https://localhost:47990/api/pin`) y la aprueba con el PIN (`POST /api/pin` con `pairing_id`, `pin` y `name`). |
| `streaming` | Mostrando la pantalla de un emisor. |
| `waiting_approval` | (Solo para el emisor que lo pidió) otro computador se está mostrando y la TV pregunta en pantalla si se reemplaza. |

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
- `202 {"state":"waiting_approval"}`: la TV pregunta en pantalla (30 s; sin respuesta cuenta como rechazo).
- `409 {"state":"closed"}`: fuera del horario de uso de la TV (también en `POST /api/v1/show`).
- `409 {"state":"busy"}`: otro emisor se está conectando, emparejando o esperando aprobación, o la TV no permite reemplazar.
- `503`: la TV aún está iniciando.

Si la TV ya muestra otro computador, depende de *Ajustes → Otro computador quiere transmitir*: **No permitir** (`409`), **Preguntar en la TV** (por defecto; `202 waiting_approval`) o **Permitir siempre**. El mismo computador que está transmitiendo siempre puede volver a conectarse.

## Modo profesor (`/api/v1/teacher`)

Un computador (el del profesor) decide quién muestra su pantalla, en vez de la persona frente a la TV.

- `POST {"action": "claim", "sender": "PROFE-PC", "token": "…"}`: con un token de «Mostrar archivos» no se pregunta; sin él, la TV pregunta en pantalla y entrega uno. `409` si otro computador ya es el profesor.
- `GET`: el profesor consulta cada pocos segundos y recibe `{"teacher": true, "requests": [{"id": "…", "sender": "ALUMNO-3"}], "showing": "…"}`. Si deja de consultar por 90 segundos, el modo termina solo.
- Mientras está activo, `POST /api/v1/cast` de otro computador responde `202 waiting_approval` y espera hasta 60 segundos a que el profesor responda `POST {"action": "accept" | "reject", "id": "…"}`. El profesor transmite y detiene sin preguntar, aunque se muestre un estudiante.
- `POST {"action": "release"}` lo termina.

## `POST /api/v1/web/stop?k=<clave>`

El botón «Detener» de la página del QR: termina la transmisión o la presentación de archivos, sea de quien sea. Necesita la clave del QR (`403` si no es la vigente), así que solo lo usa quien está en la sala y escaneó el código de esta TV. `/api/v1/status` trae `"show": true` mientras la TV muestra archivos.

## `POST /api/v1/stop`

Detiene la transmisión. La aceptan:

- la IP que está transmitiendo;
- en modo profesor, el computador del profesor;
- un celular que la TV ya aprobó, con `{"token": "<token de /api/v1/show>"}` en el cuerpo (como la página del QR, para liberar la TV). En modo profesor responde `403 {"state":"teacher"}`: decide el profesor.

Si no, responde `403`. Cuando detiene una transmisión responde `200 {"state":"idle","stopped":true}`.

## `POST /api/v1/screen`

```json
{"mode": "black"}
```

Pone la imagen de la TV en negro (`black`), la congela en el cuadro actual (`freeze`) o vuelve a la imagen en vivo (`live`). La transmisión sigue activa por debajo. Solo lo acepta desde la IP que está transmitiendo (`403` si no; `409` si no hay transmisión).

## `POST /api/v1/config`

Cambia los ajustes de la TV, para configurar muchas salas desde un computador. Todos los campos son opcionales; solo se cambian los presentes:

```json
{"name": "Sala 3", "quality": "sharp", "audio": "tv", "takeover": "ask",
 "autostart": true, "screensaver": true, "schedule": "07:30-18:30/12345", "newAdminPin": "2468",
 "adminPin": "1357", "sender": "PC de TI"}
```

- `quality`: `sharp`, `smooth` o `slow_network`. `audio`: `tv` o `pc`. `image`: `fit` (mantiene la forma, con bordes si hace falta) o `fill` (llena la pantalla). `takeover`: `never`, `ask` o `always`.
- `schedule`: horario en que la TV acepta transmisiones, `HH:MM-HH:MM/días` (1 = lunes … 7 = domingo); `""` lo quita.
- `newAdminPin`: 4 a 8 números; `""` quita el PIN.
- Si la TV **tiene** PIN de administrador, `adminPin` debe coincidir (`403` si no; tras 5 intentos fallidos responde `429` durante 5 minutos).
- Si la TV **no tiene** PIN, alguien debe aceptar el cambio en la TV (pantalla de inicio abierta; la respuesta tarda hasta 60 s). Responde `403` si lo rechazan y `409` si la TV no está en la pantalla de inicio.
- `200` devuelve los ajustes que quedaron (sin el PIN).

La app de Windows lo usa en *Menú → Configurar una TV* y por línea de comandos:

```
ProyectaPC.exe --configure-tv <ip|código> proyecta.json [--name "Sala 3"] [--admin-pin 1357]
```

## Mostrar archivos (fotos, PDF y videos)

El computador envía los archivos a la TV y esta los muestra como presentación, sin transmitir la pantalla. Cada página de un PDF es una diapositiva. Con el control remoto: izquierda/derecha para moverse, OK para pausar el avance automático, Atrás para terminar. Al terminar, la TV borra los archivos.

1. `POST /api/v1/show`

   ```json
   {"sender": "AULA-PC", "interval": 0, "token": "…",
    "files": [{"name": "clase.pdf", "size": 123456}, {"name": "patio.jpg", "size": 2345678}]}
   ```

   - Tipos (por la extensión): `jpg`, `jpeg`, `png`, `webp`, `gif`, `bmp`, `pdf`, `mp4`, `m4v`, `webm`, `mkv`, `3gp`.
   - Hasta 50 archivos, 200 MB cada uno y 500 MB en total. `interval`: `0` (se avanza a mano) o de 3 a 600 segundos.
   - Sin `token` válido, la TV pregunta en pantalla (hasta un minuto). Si se acepta, la respuesta trae un `token` para no volver a preguntar a ese computador. Olvidar el computador en *Equipos conectados* borra su token.
   - `200 {"state": "ready", "session": "…", "token": "…"}`; `403` si se rechaza; `409` si la TV está transmitiendo, otro computador está mostrando archivos, o la TV no está en su pantalla de inicio para preguntar.

   Cada archivo puede traer `"sha256"` (64 caracteres hexadecimales). La TV guarda por 3 días (hasta 400 MB) los archivos que recibió con su huella, y la respuesta trae `"have": [0, 2]`: los archivos que ya tiene, que no hay que volver a enviar. Al recibir un archivo con huella, la TV la comprueba y lo rechaza (`400`) si no coincide.

2. `PUT /api/v1/show/file?s=<session>&i=<n>` con el archivo como cuerpo. `Content-Length` debe ser el tamaño anunciado. Solo lo acepta el computador que abrió la sesión, durante 15 minutos.

3. `POST /api/v1/show/control` con `{"session": "…", "action": "start"}` cuando llegaron todos. Después `{"action": "next" | "prev" | "pause" | "stop"}`, o `{"action": "goto", "index": 6}` para ir a una diapositiva (desde 0). Solo el computador que la inició; `409` si ya terminó.

**Agregar a la presentación en curso:** el mismo computador repite el paso 1 con `"append": true` y luego los pasos 2 y 3. Al hacer `start`, los archivos se agregan al final y la TV va al primero de ellos (`409` si ya no hay presentación suya). Mientras se muestra, `/api/v1/info` le entrega a ese computador `show.slides` (`[archivo, página]` de cada diapositiva) y `show.files` (los nombres), para que muestre miniaturas.

Si un computador pide transmitir su pantalla, la presentación termina.

## `POST /api/v1/overlay` (temporizador y aviso)

Pone una cuenta regresiva y/o un aviso de una línea encima de lo que muestre la TV (inicio, pantalla de un PC o presentación).

```json
{"sender": "PC-SALA3", "token": "…", "timer": 300, "message": "Página 42, ejercicio 3", "messageSeconds": 60}
```

- `timer`: segundos (máximo 10800). `0` quita la cuenta regresiva; si no viene, no cambia.
- `message`: hasta 140 caracteres en una línea. `""` lo quita; si no viene, no cambia.
- `messageSeconds`: cuánto se ve el aviso (1 a 3600, por omisión 15).

Al llegar a cero la TV muestra «¡Tiempo!» en rojo durante 15 segundos y suena una vez. En el último minuto el reloj se pone naranja.

Lo pueden usar el computador que transmite, el que muestra archivos, o quien tenga un token de «Mostrar archivos». Si no, la TV pregunta en pantalla (solo con el inicio de Proyecta TV abierto) y entrega un `token` nuevo en la respuesta. Responde `200` con `{"state":"ok","timerLeft":…,"message":"…"}`; `/api/v1/info` también trae `overlay`.

## Video en vivo desde un celular (`/api/v1/mirror`)

La pantalla del celular o su cámara, en vivo. Primero se pide permiso por HTTP:

```json
POST /api/v1/mirror
{"sender": "Celular de Ana", "token": "<token de /api/v1/show>", "kind": "screen"}
```

- `kind`: `screen` (la pantalla) o `camera` (cámara de documentos en vivo).
- Sin `token` válido, la TV pregunta en pantalla y entrega uno, como al mostrar archivos.
- `200 {"state":"ready","session":"<32 hex>","port":47901,"token"?}`: la sesión vale 2 minutos y solo desde la misma IP.
- `409 {"state":"streaming"}`: un computador está en la TV. El celular puede detenerlo con `POST /api/v1/stop` y su token, y volver a pedir.
- `409 {"state":"busy"}`: otro celular o archivos de otro equipo están en pantalla. `409 {"state":"closed"}`: fuera del horario de uso.

Después, el video va por TCP al puerto `47901`: primero `int 0x50524A4D ("PRJM")`, `int 1` (versión) y los 32 caracteres de la sesión; luego cuadros `int largo, byte flags, long tiempo en µs, datos` (big-endian).

| flag | Significado |
|---|---|
| `1` CONFIG | SPS y PPS de H.264 (Annex B) |
| `2` KEY | cuadro clave |
| `4` FORMAT | `int ancho, int alto, int giro` (0, 90, 180 o 270 grados); va antes del video y cuando el celular gira |
| `8` END | fin |

La TV no envía nada por esa conexión; la cierra al terminar (Atrás en el control, `POST /api/v1/stop` con el token o desde la página del QR, o cuando un computador empieza a transmitir). `GET /api/v1/info` muestra `"mirror": {"sender", "kind", "mine"}` mientras tanto.

## Teclas de diapositivas

Las flechas del control remoto (también Anterior/Siguiente, Avanzar/Retroceder y Canal +/−) llegan al computador que transmite como teclas: izquierda, derecha, arriba, abajo, Re Pág y Av Pág. Nada más se puede escribir así, aunque el control del PC desde la TV esté desactivado.

- `GET /api/v1/keys`: el computador que transmite espera aquí hasta 25 segundos y recibe `{"keys":["right", …]}` (o vacío) y vuelve a pedir. Otros reciben `409`. Así el computador abre la conexión y no hay que abrir puertos en su firewall. La TV toma las flechas del control solo si ese computador pidió teclas en el último minuto.
- `POST /api/v1/keys` con `{"key": "left" | "right" | "up" | "down" | "pageup" | "pagedown", "token": "…"}`: un celular pasa diapositivas. Necesita el token de «Mostrar archivos». Si la TV muestra archivos, la tecla pasa esa presentación; si no, va al computador que transmite (`409` si no hay ninguno escuchando).

## Código de sala

La TV muestra un código de 4 caracteres (por ejemplo `26-TE`) que el computador convierte en la IP de la TV. Codifica las dos últimas partes de la IPv4 (16 bits) más 4 bits de verificación, en base 32 con el alfabeto `23456789ABCDEFGHJKLMNPQRSTUVWXYZ`. El computador completa las dos primeras partes con las de su propia IP, así que sirve cuando ambos están en la misma red /16 o menor. Implementado en `RoomCode.java` y `RoomCode.cs`.

## Seguridad

- El emparejamiento usa el mecanismo de Moonlight y Sunshine: certificados de cliente y servidor fijados, más un PIN que solo se ve en la TV.
- Entregar el PIN a Sunshine requiere el usuario y la contraseña de la interfaz web de Sunshine de ese computador.
- El canal de control no está cifrado ni autenticado. Cualquier equipo de la red puede pedir que la TV muestre **su propia** pantalla (que antes debe emparejarse con el PIN), pero no puede hacer que muestre la de otro.
- Poner en negro, congelar o detener solo lo puede hacer el computador que está transmitiendo, salvo «Detener» en la página del QR, que exige la clave de ese QR.
- Los ajustes solo cambian con el PIN de administrador o con aprobación en la propia TV.
- El temporizador, el aviso y las teclas de diapositivas desde un celular usan el mismo token que «Mostrar archivos». Las teclas solo pueden ser flechas y Re Pág/Av Pág.
- Mostrar archivos requiere aprobación en la TV la primera vez; después, el token que la TV entregó a ese computador. Solo se aceptan fotos, PDF y videos, y se guardan en la caché de la app hasta que termina la presentación.
