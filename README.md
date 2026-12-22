# Proyecta TV

Proyecta TV muestra la pantalla de un computador en una TV con Android TV a través de la red local (Wi-Fi o cable). Está pensada para **productividad**: presentaciones, clases, reuniones y documentos. Para juegos, usa Moonlight.

El repositorio tiene dos partes:
- **Proyecta TV** (`app/`): el receptor que se instala en la TV.
- **Proyecta PC** (`sender-windows/`): la app de Windows que elige la TV y transmite.

El receptor se basa en [Moonlight para Android](https://github.com/moonlight-stream/moonlight-android) y usa [Sunshine](https://github.com/LizardByte/Sunshine) en el computador como motor de transmisión.

> Estado: **prototipo (0.1)**. Falta probarlo en TVs reales.

## Cómo funciona

```
 Computador                                   TV (Android TV)
 ┌──────────────────────────┐                 ┌──────────────────────────┐
 │ Emisor (app de bandeja / │  1. "muéstrame" │ Proyecta TV              │
 │ tools/proyecta_cast.py)  │ ──────────────► │  servidor de control     │
 │                          │   HTTP :47900   │  anuncio mDNS            │
 │ Sunshine                 │ ◄────────────── │  cliente Moonlight       │
 │  (captura + codifica)    │  2. la TV se    │  (decodifica por HW)     │
 │                          │     conecta y   │                          │
 │                          │     recibe video│                          │
 └──────────────────────────┘                 └──────────────────────────┘
```

1. La TV se anuncia en la red como `_proyecta._tcp` con el nombre de la sala (por ejemplo "Sala 3").
2. Desde el computador se elige la TV. El emisor le pide que se conecte a él (`POST /api/v1/cast`).
3. La TV se conecta al Sunshine **de la IP que hizo la solicitud** y a ninguna otra.
4. La primera vez, la TV muestra un PIN de 4 dígitos. Quien está frente a la TV lo ingresa en el computador y el emisor se lo entrega a Sunshine. Ese PIN demuestra que la persona está en la sala.
5. Desde ahí la TV muestra el escritorio. `POST /api/v1/stop` lo detiene (solo puede hacerlo el mismo computador que está transmitiendo).

El detalle del protocolo está en [PROTOCOL.md](PROTOCOL.md).

### Sin instalar nada (cualquier celular)

Al escanear el QR de la TV se abre una página que muestra el PIN y el estado de la TV. Desde ahí también se pueden **mostrar fotos o PDF** del celular (en iPhone también) y **detener** lo que muestra la TV.

### En un celular o tablet Android

La misma APK sirve en celulares y tablets, pero ahí se usa para **mostrar algo en una TV**, no para recibir:

- Al abrirla elige el modo sola. En Android TV abre la pantalla de la TV; en celulares y tablets abre «Mostrar en una TV». En equipos dudosos, como cajas Android sin pantalla táctil, pregunta una vez. El modo se cambia después en Ajustes.
- La TV se encuentra de tres formas: aparece sola en la lista de la red, escaneando su QR con la cámara o escribiendo el código de sala.
- Se pueden mostrar fotos y videos de la galería, documentos PDF y una foto tomada en el momento: un cuaderno, una guía o un experimento.
- También funciona con «Compartir → Mostrar en una TV» desde la galería, Drive o WhatsApp.
- Las fotos se achican a 2560 px, se enderezan y se envían como JPEG. Así llegan rápido por el Wi-Fi del colegio, y las fotos HEIC también funcionan.
- La presentación se controla desde el celular con Anterior, Siguiente, Pausa y Terminar. Los botones de volumen también pasan las diapositivas.
- **Diapositivas del PC:** cuando un computador transmite a la TV con Proyecta, el celular pasa sus diapositivas (necesita haber mostrado algo en esa TV antes, para que la TV lo conozca).
- **Temporizador y aviso** en la TV, igual que desde el PC.
- **Compartir pantalla:** todo lo que está en el celular se ve en la TV en vivo (video H.264 de hasta 1280 px; la calidad baja sola si el Wi-Fi no da). Android pide permiso cada vez; se detiene desde la app o la notificación. Aún sin sonido.
- **Cámara en vivo:** la cámara trasera en video en la TV, para mostrar cómo se escribe en el cuaderno o un experimento, con linterna, enfoque al tocar y «Girar en la TV».
- **Detener el computador en la TV:** desde «Diapositivas del PC», o al compartir la pantalla cuando un computador está en la TV (salvo en modo profesor).
- La primera vez, alguien acepta en la TV con el control remoto (los celulares nunca piden PIN: el PIN es solo para emparejar un computador). Después, el celular usa la clave que le dio la TV, que dura según *Ajustes → Celulares aceptados*: **hasta el final del día** (por defecto: al día siguiente se pregunta de nuevo), **preguntar cada vez** o **recordar siempre**. Al actualizar desde la 0.6 o anterior, la TV vuelve a preguntar una vez a cada celular y computador.

## Diferencias con Moonlight

- La pantalla de inicio funciona como un lanzador de TV: arriba el nombre de la red Wi-Fi (o «Cable») y el nombre de la TV; un banner con el código QR, las instrucciones, la IP y el estado (o el PIN durante el emparejamiento); y fichas grandes para el control remoto: *Transmitir desde PC*, *Equipos conectados* (los computadores que usaron la TV, el más reciente primero, con su estado de emparejamiento y la fecha de la última conexión; al olvidar uno, la próxima vez vuelve a pedir el PIN), *Calidad de imagen*, *Cambiar nombre* y *Ajustes*. *Ajustes* es una pantalla propia ordenada por secciones (Imagen y sonido, Transmisión, Esta TV, Seguridad, Información); la interfaz original de Moonlight no es accesible desde la app.
- Sin red, la TV lo dice en pantalla y *Transmitir desde PC* abre los ajustes de red. Al conectarse, la pantalla se actualiza sola y la TV se anuncia en la red.
- **Código QR para el celular:** al escanearlo se abre una página que muestra el nombre y el estado de la TV en vivo, los pasos para conectar el computador y, durante el emparejamiento, el PIN en grande. El QR lleva una clave aleatoria; la página solo muestra el PIN con la clave vigente, y la clave cambia después de cada emparejamiento (hay que volver a escanear para ver un PIN nuevo). La página no carga nada de Internet.
- **Código de sala** (por ejemplo `26-TE`): en redes que bloquean la búsqueda automática, el computador agrega la TV escribiendo ese código en vez de la IP.
- **Ajustes** simples: calidad de imagen (Texto nítido, Video fluido o Red lenta), dónde suena el audio (TV o computador), imagen (*Ajustar*, mantiene la forma con bordes si hace falta, o *Llenar la pantalla*), qué pasa si otro computador quiere transmitir (*No permitir*, *Preguntar en la TV* —por defecto, se acepta o rechaza con el control remoto— o *Permitir siempre*), abrir al encender la TV, protector de pantalla (tras 10 minutos sin uso, para no marcar pantallas OLED), PIN de administrador (protege los ajustes), **Horario de uso** (fuera de ese horario la TV no acepta transmisiones), **Buscar una versión nueva** (descarga e instala la última versión publicada) y **Diagnóstico** (IP, código, anuncio mDNS, las últimas solicitudes recibidas y el uso de la semana, que se guarda solo en la TV).
- Para mostrar el nombre del Wi-Fi, Android exige el permiso de ubicación: la TV explica por qué antes de pedirlo. Proyecta no usa la ubicación.
- La conexión se inicia desde el computador, no desde la TV.
- En el primer inicio se aplican ajustes para texto nítido: resolución nativa de la TV, bitrate de 20 Mbps (40 Mbps en 4K), ritmo de cuadros equilibrado, audio en la TV, sin controles en pantalla y sin avisos sobre la conexión.
- La TV no se apaga mientras la app está abierta.
- Tiene su propio identificador de aplicación (`org.proyectatv.receiver`), así que se puede instalar junto a Moonlight.

## Probarlo

**En el computador:**
- **Windows:** instala `ProyectaPC-Setup-x.y.z.exe` (ver abajo). Trae Sunshine incluido, así que no hay que instalar nada más.
- **Linux o macOS** (sin Proyecta PC): instala [Sunshine](https://github.com/LizardByte/Sunshine/releases), crea el usuario de su interfaz web (https://localhost:47990) y desactiva teclado, mouse y control remoto si solo vas a mostrar la pantalla (Configuración → Input).

**En la TV:**
1. Instala el APK (en GitHub: Actions → la última ejecución → artefacto `proyecta-tv-debug-apk`) con *Downloader* o `adb install`.
2. Abre **Proyecta TV**. Verás su nombre y su dirección IP.

**Transmitir con Proyecta PC (Windows):**
1. Descarga e instala `ProyectaPC-Setup-x.y.z.exe` (en Releases, o en GitHub: Actions → la última ejecución → artefacto `proyecta-pc-installer`). Pide permiso de administrador una vez, se instala para todos los usuarios del computador y **trae su propio motor de transmisión, Proyecta Motor** (Sunshine recortado, ver [motor/](motor/README.md)): un servicio de Windows sin interfaz web, sin ícono junto al reloj y con una API local que solo sirve para emparejar TVs. Se configura solo. Usa sus propios puertos (47789), así que convive con un Sunshine que alguien tenga instalado para otra cosa, sin tocarlo. Al actualizar desde la 0.6 o la 0.7, el motor hereda la identidad y las TVs emparejadas del Sunshine que había instalado Proyecta (ninguna TV pide PIN de nuevo) y ese Sunshine se desinstala. Al desinstalar Proyecta PC se quita todo. Si instalabas Proyecta 0.5 o anterior (por usuario), el instalador quita esa copia y conserva tus TVs.
2. Sin instalador (solo `ProyectaPC.exe`): si falta Sunshine, presiona **Instalar Sunshine**: la app descarga el instalador oficial y lo abre. Después presiona **Configurar** y acepta el permiso de administrador (solo una vez). En los dos casos la app crea un usuario propio para Sunshine con una contraseña aleatoria que nadie más conoce, desactiva el control del PC desde la TV y bloquea la interfaz web de Sunshine: solo responde desde este computador y nadie puede iniciar sesión en ella. (No se puede apagar del todo porque Proyecta usa su API local para aprobar el PIN.)
3. Elige la TV en la lista (o **Agregar TV** con su código de sala o IP) y presiona **Transmitir**. La primera vez, escribe el PIN que muestra la TV.
4. Desde la segunda vez no hay PIN: la TV queda **Emparejada**, aparece primero en la lista y ya viene elegida, así que basta con presionar **Transmitir**. Si la TV cambia de IP, el emisor la vuelve a encontrar por su identificador. En *Menú → TVs usadas y emparejadas* (o con clic derecho sobre una TV) se puede olvidar una TV; entonces Sunshine la desempareja y la próxima vez pide el PIN.
5. **Varias TVs a la vez:** mientras transmites, elige otra TV en la lista y presiona **Mostrar también en…**. Pantalla negra y Congelar se aplican a todas; **Detener en todas** las libera, y con clic derecho sobre una TV se detiene solo esa. (Sunshine envía la misma pantalla a cada TV; con muchas TVs el computador y la red trabajan más.)
6. **Mostrar fotos, PDF o videos** sin transmitir la pantalla: presiona **Mostrar fotos, PDF o videos** (o arrastra los archivos a la ventana). La primera vez alguien acepta en la TV con el control remoto. La TV los muestra como presentación —cada página de un PDF es una diapositiva— y se avanza con las flechas del control remoto, con los botones *Anterior / Pausa / Siguiente* del computador, con un presentador inalámbrico (Re Pág / Av Pág) o sola cada 5, 10 o 30 segundos. Al terminar, la TV borra los archivos.
7. Mientras transmites: **Pantalla negra** (Ctrl+Alt+B) y **Congelar** (Ctrl+Alt+F); otra vez el mismo botón vuelve a la imagen en vivo. También desde la TV: **OK**, **Menú** o **Atrás** en el control remoto abren un menú encima de lo que se muestra (computador, celular o archivos) con *Continuar*, *Congelar imagen* (o *Pausar* en archivos), *Pantalla negra* y *Detener*, que pregunta antes. Así un toque accidental en Atrás ya no corta la clase; con el modo profesor activo, solo el profesor detiene. Lo que se elige en la TV se refleja en los botones del computador en unos segundos.
8. **Pasar diapositivas con el control de la TV:** mientras transmites, las flechas del control remoto (y Canal +/−) llegan al PC como flechas y Re Pág/Av Pág, así que avanzan PowerPoint o un PDF aunque el control del PC desde la TV esté desactivado. No se puede escribir nada más.
9. **Temporizador y aviso** (Ctrl+Alt+T): una cuenta regresiva de 1 a 180 minutos o un aviso de una línea («Página 42, ejercicio 3») arriba en la TV, encima de lo que muestre. Al terminar el tiempo la TV muestra «¡Tiempo!» y suena una vez.
10. **Pizarra** (Ctrl+Alt+D): dibuja, resalta y borra sobre la pantalla principal; como se dibuja en el computador, se ve en todas las TVs. Esc la cierra.
11. **Modo profesor** (Menú → Modo profesor en la TV elegida): cuando un estudiante pide mostrar su pantalla, la solicitud aparece en el computador del profesor, que acepta o rechaza sin tocar la TV, y vuelve a su pantalla con **Transmitir**.

Otras funciones de Proyecta PC:
- Muestra el nombre de la red y avisa si Windows la trata como **pública** (bloquea la búsqueda de TVs), con un botón para cambiarla a privada.
- Al configurar Sunshine agrega reglas de firewall limitadas a la red local. La cuenta de Sunshine que usa Proyecta solo la pueden usar los administradores, quien instaló Proyecta y quien presionó **Configurar** con permiso de administrador: con ella se podría hacer que Sunshine ejecute programas como administrador, así que una cuenta limitada (por ejemplo, de estudiantes) no la recibe. TI puede autorizar otra cuenta con `ProyectaPC.exe --allow-user "SALA3\profesor"` (como administrador).
- Para TI: `ProyectaPC.exe --sunshine-status` termina con código 0 si Sunshine está instalado, funcionando y listo para Proyecta. El instalador acepta `/VERYSILENT` para instalar en muchos equipos.
- **Menú → Elegir la pantalla que se muestra** cuando el computador tiene dos monitores.
- **La TV como segunda pantalla (extender, en prueba):** en *Menú → Elegir la pantalla que se muestra* → **Instalar segunda pantalla…** (una vez, con permiso de administrador) y luego elegir *La TV como segunda pantalla*. Usa una pantalla virtual ([Virtual Display Driver](https://github.com/VirtualDrivers/Virtual-Display-Driver), MIT, firmado por SignPath Foundation; Windows puede preguntar si confía en ese editor). La pantalla virtual solo está encendida mientras se transmite: Sunshine la activa con la resolución de la TV al empezar y la apaga al terminar. Así se pueden arrastrar ventanas a la TV, y en PowerPoint la presentación va a la TV y las notas del orador quedan en el computador. Al desinstalar Proyecta también se quita.
- **Mostrar solo una ventana en la TV** (Menú, con la TV como segunda pantalla): mientras transmites, la ventana elegida pasa a la TV, maximizada, y el correo, el escritorio y las demás ventanas quedan solo en tu pantalla. Al terminar vuelve a su lugar.
- **Dos TVs con contenido distinto** (con la segunda pantalla instalada): mientras transmites, elige otra TV y presiona **Mostrar la otra pantalla en…**. La primera TV sigue mostrando tu pantalla y la segunda muestra el escritorio extendido (por ejemplo, la presentación en una y el temporizador o una página web en la otra). Usa una segunda copia de Sunshine en otro puerto (47889), solo mientras hace falta; la primera vez esa TV pide su propio PIN. No está disponible si elegiste «La TV como segunda pantalla».
- **Menú → Diagnóstico**: revisa Sunshine, firewall, perfil de red y cada TV, con un botón para copiar el informe.
- **Menú → Apps que se pueden abrir desde la TV (TI)**: una lista de programas, documentos o páginas web (por ejemplo, GeoGebra o la presentación del día) que quien tiene el control remoto puede abrir en el computador mientras se ve en la TV (OK → *Abrir una app en el computador*). La TV solo recibe los nombres; se abre como el usuario de Windows, nunca como administrador, y cambiar la lista pide permiso de administrador. Con el modo profesor activo, la TV no abre apps.
- **Menú → Inventario de TVs (TI)**: todas las TVs de la red con su sala, versión (marca las desactualizadas), estado, horario y uso de la semana; se exporta a CSV y cada fila abre «Configurar».
- **Menú → Configurar una TV**: cambia los ajustes de una TV y los guarda como `proyecta.json` para repetirlos en otras salas, también por línea de comandos (ver [PROTOCOL.md](PROTOCOL.md)).
- Avisa cuando hay una versión nueva publicada.

Para probar en una sala real, sigue la [guía de prueba](docs/PRUEBA.md).

**Transmitir con el emisor de prueba (Python 3, cualquier sistema):**

```bash
python tools/proyecta_cast.py cast --tv 192.168.1.50
```

```bash
python tools/proyecta_cast.py stop --tv 192.168.1.50
```

Para buscar TVs sin conocer su IP: `pip install zeroconf` y luego `python tools/proyecta_cast.py list`.

## Requisitos de red

La TV y el computador deben poder verse en la red local:
- Las redes Wi-Fi con **aislamiento de clientes** (común en redes de invitados e institucionales) lo impiden.
- Puertos: TCP 47900 en la TV, y en el computador TCP 47784, 47789, 47790 y 47810 más UDP 47798–47800 (Proyecta Motor; 47889 y siguientes para una segunda TV con otro contenido). Sin el instalador, con un Sunshine oficial: TCP 47984, 47989, 47990 y 48010 más UDP 47998–48000.
- El anuncio mDNS (UDP 5353) es opcional: sin él se usa la IP que muestra la TV.

## Compilar

Se compila igual que Moonlight (Android SDK, NDK y submódulos):

```bash
git clone --recursive <este repositorio>
```

```bash
./gradlew assembleNonRootDebug
```

GitHub Actions compila el APK de depuración en cada push.

## Próximos pasos

- Proyecta PC: elegir qué monitor transmitir, ícono en la bandeja del sistema e instalador.
- Funciones del emisor: transmitir una sola ventana, extender la pantalla y transmitir a varias TV a la vez.
- Sonido al compartir la pantalla del celular (Android 10 o más nuevo).
- Inicio automático al encender la TV (modo kiosco).
- Modo "extender" (la TV como segundo monitor) usando una pantalla virtual en el computador.

## Licencia y créditos

GPL-3.0, igual que Moonlight (ver [LICENSE.txt](LICENSE.txt)). Basado en el trabajo de Cameron Gutman y los colaboradores de Moonlight, y en Sunshine de LizardByte. Proyecta TV no está afiliado a esos proyectos.
