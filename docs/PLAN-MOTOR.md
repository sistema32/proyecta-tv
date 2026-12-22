# Plan: «Proyecta Motor», un Sunshine recortado

Estado: **plan**, sin código todavía. Base estudiada: Sunshine `v2026.914.233613` (la versión que trae hoy el instalador de Proyecta PC).

## Qué se busca

Hoy el instalador de Proyecta PC trae el Sunshine oficial completo y lo configura en silencio. Funciona, pero:

- **Superficie de ataque grande.** Sunshine expone una interfaz web y una API con unos 40 recursos. Entre ellos están `/api/config` y `/api/apps`, que permiten definir comandos que Sunshine ejecuta **como administrador**. Proyecta usa solo 4:
  - `/api/pin`;
  - `/api/clients/list`;
  - `/api/clients/unpair`;
  - `/api/logs`, solo para leer la lista de pantallas.

  Por eso la cuenta de Sunshine tuvo que protegerse con permisos de archivo (corrección posterior a la v0.7.0).
- **Dependencia de versiones ajenas.** LizardByte borra sus versiones preliminares (ya rompió el build una vez) y puede cambiar la API sin aviso: en la v2026.906 cambió el emparejamiento con PIN.
- **Piezas que no usamos** se instalan y quedan corriendo:
  - interfaz web en el puerto 47990;
  - ícono en la bandeja;
  - mandos de juego (ViGEm);
  - UPnP;
  - lanzador de aplicaciones;
  - publicación mDNS.
- **Convivencia.** Si el PC ya tenía Sunshine, hoy no podemos instalar el nuestro: ambos usarían los mismos puertos.

La idea es un **fork mínimo** de Sunshine que solo traiga lo necesario para transmitir el escritorio a Proyecta TV. Proyecta PC lo controlaría por un canal local propio y pequeño.

## Qué se conserva y qué se quita (Windows)

| Pieza de Sunshine | Archivos principales | Decisión |
|---|---|---|
| Protocolo Moonlight: emparejamiento, RTSP, video, audio, cifrado | `nvhttp.cpp`, `rtsp.cpp`, `stream.cpp`, `crypto.cpp` | **Se conserva** (sin cambios: es lo que entiende la TV) |
| Captura de pantalla (DXGI y WGC) | `platform/windows/display_*.cpp` | **Se conserva** |
| Codificadores NVENC, AMF, Quick Sync y software (FFmpeg) | `video.cpp`, `nvenc/`, `cbs.cpp` | **Se conserva** |
| Audio del PC | `audio.cpp`, `platform/windows/audio.cpp` | **Se conserva** |
| Control de pantallas (activar la pantalla virtual, resolución de la TV) | `display_device.cpp`, `libdisplaydevice` | **Se conserva** (lo usa la segunda pantalla) |
| Servicio de Windows que abre el motor en la sesión del usuario | `tools/sunshinesvc.cpp` | **Se conserva** |
| Teclado y mouse desde la TV | `input.cpp`, `platform/windows/input.cpp` | **Se conserva, apagado por defecto** (Proyecta ya permite activarlo) |
| Interfaz web (Vue, npm) y casi toda la API | `confighttp.cpp`, `src_assets/common/assets/web` | **Se quita**. Se reemplaza por un canal local mínimo (ver abajo) |
| Lanzador de aplicaciones y comandos previos (`prep-cmd`, `elevated`) | `process.cpp` | **Se quita**: siempre se transmite el escritorio. Elimina de raíz la ejecución como administrador |
| Ícono en la bandeja | `system_tray.cpp` (opción `SUNSHINE_ENABLE_TRAY`) | **Se quita** (la opción ya existe) |
| Mandos de juego virtuales | `ViGEmClient`, `libvirtualhid` | **Se quita** |
| UPnP (abrir puertos en el router) | `upnp.cpp` | **Se quita**: Proyecta es solo de red local |
| Anuncio mDNS | `platform/windows/publish.cpp` | **Se quita**: Proyecta PC y la TV se encuentran solas |
| Herramientas `dxgi-info` y `audio-info`, documentación | `tools/`, `docs/` | **Se quitan** del paquete |
| Linux y macOS | `platform/linux`, `platform/macos` | No se compilan, pero el código no se borra |

**Regla para que el fork sea mantenible:** no se borra código de LizardByte. Todo se apaga con una opción de CMake (`PROYECTA_MOTOR=ON`) y con `#if` en los pocos puntos de unión. Así, cada versión estable nueva de Sunshine se integra con un `rebase` de pocos commits, no con una fusión de miles de líneas.

## El canal local de Proyecta (reemplazo de la API)

Un servidor solo en `127.0.0.1`, o mejor una **named pipe de Windows** con permisos: administradores más los usuarios autorizados. Es la misma regla que hoy protege la cuenta de Sunshine, pero aplicada por el sistema operativo y sin contraseña.

| Operación | Reemplaza a | Uso en Proyecta PC |
|---|---|---|
| `pair <pin> <nombre>` | `POST /api/pin` | Aprobar el PIN que muestra la TV |
| `clients` | `GET /api/clients/list` | Lista de TVs emparejadas |
| `unpair <uuid>` | `POST /api/clients/unpair` | «Olvidar TV» |
| `displays` | Leer el log con `/api/logs` | Pantallas en JSON directo (sin leer el log) |
| `set-display <id> [extend]` | Editar `sunshine.conf` como administrador | Elegir pantalla o extender, **sin pedir permiso de administrador cada vez** |
| `status` | Probar puertos | Diagnóstico |

No hay operación para definir comandos, cambiar contraseñas ni subir archivos.

## Nombre, puertos y convivencia

- **Nombre:** ejecutable `proyecta-motor.exe` y servicio `ProyectaMotor`. La configuración va en `%ProgramData%\Proyecta\motor`, no en Program Files. Así Proyecta PC no necesita permiso de administrador para leerla.
- **Puertos:** Sunshine permite cambiar el puerto base (`port`). El motor usaría otro, por ejemplo `47889` en vez de `47989`. Proyecta TV ya recibe el puerto en la orden de transmitir (`"port"` en `/api/v1/cast`), así que la TV no cambia. Con eso **convive con un Sunshine instalado** (por ejemplo, para juegos) sin pisarlo.
- **Migración desde el Sunshine que instaló Proyecta:**
  1. Se copian sus credenciales (`credentials/`) y la lista de TVs emparejadas, para que **las TVs no pidan PIN de nuevo**.
  2. Después se desinstala ese Sunshine.
  3. Un Sunshine que ya estaba antes de Proyecta no se toca.

## Compilación

Sunshine se compila en Windows con **MSYS2 UCRT64**, y LizardByte publica FFmpeg ya compilado (submódulo `build-deps`). El plan es copiar su flujo de GitHub Actions (`ci-windows.yml`) al repositorio del motor:

- **Tiempo:** estimado en 30 a 60 minutos por compilación. Para no repetirla, CI guardaría el `.exe` por commit, en caché.
- **Pruebas en CI:**
  1. Las pruebas unitarias de Sunshine (`test_sunshine.exe`), que ya existen.
  2. Instalar el motor junto al instalador de Proyecta PC, en silencio.
  3. Comprobar que el servicio corre, que la named pipe responde y que **no hay nada escuchando** en el puerto 47990 ni fuera de la red local.
  4. Emparejamiento con un cliente Moonlight de prueba en Python (protocolo `nvhttp` sobre HTTPS), como `fake_phone_mirror.py` para el celular.
  5. Convivencia: instalar además el Sunshine oficial y verificar que ambos responden en sus puertos.
- **Lo que CI no puede probar:** video real con aceleración por hardware (los servidores de CI no tienen GPU). Eso requiere un PC de sala con NVIDIA, otro con AMD y otro con Intel.

## Licencia y firma

- **Licencia:** Sunshine es GPL-3.0, igual que Proyecta. Un fork es legal si se ofrece el código fuente a quien recibe el programa.
- **Repositorio:** lo más simple es que el motor viva en un **repositorio público** (`sistema32/proyecta-motor`). Eso también es requisito para pedir firma gratuita a **SignPath Foundation**.
- **Firma:** es importante. Un servicio nuevo sin firmar que captura la pantalla y abre puertos es justo lo que los antivirus marcan. Hoy usamos el MSI firmado de LizardByte. Con el fork, la firma pasa a ser nuestra responsabilidad.

## Fases

| Fase | Qué | Resultado verificable | Estimación |
|---|---|---|---|
| 1 | Fork público y CI que compila Sunshine **sin cambios** con MSYS2 | Un `sunshine.exe` propio que pasa la prueba de instalación de Proyecta PC | 1 a 2 días |
| 2 | `PROYECTA_MOTOR=ON`: sin bandeja, web, ViGEm, UPnP, mDNS ni herramientas | Tamaño y puertos abiertos medidos frente al oficial | 2 a 3 días |
| 3 | Canal local por named pipe; quitar `confighttp` y `process` | Proyecta PC empareja, olvida y elige pantalla sin la API web ni permiso de administrador | 4 a 6 días |
| 4 | Nombre, puertos propios y migración de credenciales | Actualizar un PC con Sunshine instalado por Proyecta: las TVs siguen emparejadas | 2 a 3 días |
| 5 | Firma con SignPath y prueba en salas (NVIDIA, AMD, Intel, y un PC sin GPU) | Instalador firmado sin avisos del antivirus; transmisión estable 45 minutos | 1 a 2 semanas (mayormente espera) |
| 6 | Seguimiento de versiones estables de Sunshine | `rebase` y CI completo en cada versión estable; avisos de seguridad de LizardByte | Continuo, unas horas al mes |

Las estimaciones son de trabajo efectivo y no incluyen esperas de revisión (SignPath) ni pruebas en salas.

## Riesgos

- **Mantenimiento:** cada cambio de Sunshine en video o emparejamiento hay que integrarlo. Mantenerlo como pocos commits encima de las versiones estables lo reduce, pero no lo elimina.
- **Correcciones de seguridad:** dependen de que hagamos el `rebase` a tiempo. Hoy llegan solas al actualizar el MSI oficial.
- **Antivirus:** si la firma no llega, el motor puede ser marcado. Es el mayor riesgo práctico.
- **Compatibilidad de video:** el código de captura y codificación no se toca, pero un error de compilación (por ejemplo, otra versión de FFmpeg) se notaría solo en hardware real.

## Alternativas consideradas

- **Seguir con el Sunshine oficial** (lo actual), más los permisos de archivo de la cuenta. Es lo que hay hoy y es seguro con la corrección aplicada. Sigue la dependencia de las versiones de LizardByte y quedan expuestos el puerto 47990 y la API completa en localhost.
- **Apollo** (otro fork de Sunshine, con pantalla virtual incluida): no reduce lo que se instala y cambia una dependencia por otra.
- **Transmisión propia sin Sunshine:** la TV ya decodifica el canal de los celulares. Faltarían audio, cifrado y afinar la latencia. Más trabajo que el fork y menos probado.

## Decisiones pendientes

1. ¿El motor puede vivir en un **repositorio público**? Es necesario para la firma gratuita y simplifica cumplir la GPL.
2. ¿Se mantiene la opción de **controlar el PC desde la TV** (teclado y mouse)? Quitarla simplifica más, pero hoy existe como opción.
3. **Puerto base del motor:** propuesto `47889`.
