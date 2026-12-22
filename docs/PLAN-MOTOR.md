# Plan: «Proyecta Motor», un Sunshine recortado

Estado: **fases 1 a 4 hechas** (ver «Hecho»). Base: Sunshine `v2026.914.233613`. Falta la fase 5 (firma y prueba en salas) y el seguimiento continuo (fase 6).

## Hecho

- **Compilación propia** (`motor/`, job `motor` de CI): MSYS2 UCRT64, unos 10 minutos, en caché mientras `motor/` no cambie. `sunshine.exe` pesa 38 MB y solo depende de `zlib1.dll`.
- **Recorte** con `-DPROYECTA_MOTOR=ON`, en un solo parche chico:
  - sin interfaz web ni npm, y sin bandeja;
  - la API local solo tiene `/api/pin`, `/api/clients/list`, `/api/clients/unpair` y `/api/logs`. Configuración, apps (comandos como administrador), contraseña, reinicio y páginas web responden 404, comprobado en CI.
  - **Diferencia con el plan:** se mantuvo la API local de Sunshine reducida en vez de un canal propio por named pipe. El parche queda mínimo y Proyecta PC no cambió su forma de emparejar.
- **Port de Proyecta PC:** el instalador (58 MB, antes 79 MB) instala el motor en `Program Files\Proyecta\motor` como servicio `ProyectaMotor`, en el puerto 47789.
  - Convive con un Sunshine oficial instalado por otra persona.
  - Al actualizar desde la 0.6 o la 0.7, hereda la identidad y las TVs emparejadas, y quita el Sunshine que Proyecta había instalado. CI lo prueba con un PC que tiene la 0.7.0 real.
- **Funciones B, C y E** funcionan sobre el motor; CI probó la segunda instancia en el puerto 47889.
- **Pendiente:** la firma (el motor no está firmado) y probar en salas el video con NVIDIA, AMD e Intel.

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
| Teclado, mouse, tacto y lápiz desde la TV | `input.cpp`, `platform/windows/input.cpp` | **Se conserva**, apagado por defecto; el tacto sirve para paneles interactivos (función A) |
| Interfaz web (Vue, npm) y casi toda la API | `confighttp.cpp`, `src_assets/common/assets/web` | **Se quita**. Se reemplaza por un canal local mínimo (ver abajo) |
| Lanzador de aplicaciones | `process.cpp` | **Se conserva recortado** (funciones C y D): lista fija editable solo por un administrador |
| Comandos previos y ejecución como administrador (`prep-cmd`, `elevated`) | `process.cpp`, `config.cpp` | **Se quita**: elimina de raíz la ejecución como administrador |
| Ícono en la bandeja | `system_tray.cpp` (opción `SUNSHINE_ENABLE_TRAY`) | **Se quita** (la opción ya existe) |
| Mandos de juego virtuales | `ViGEmClient`, `libvirtualhid` | **Se quita** |
| UPnP (abrir puertos en el router) | `upnp.cpp` | **Se quita**: Proyecta es solo de red local |
| Anuncio mDNS | `platform/windows/publish.cpp` | **Se conserva apagado** (función F); hoy Proyecta PC y la TV se encuentran solas |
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

## Antes de quitar: usos que podrían aprovechar ese código

Antes de apagar piezas de Sunshine, se revisó qué funciones nuevas para la sala podrían reutilizarlas. La regla de seguridad se mantiene: **nada que permita ejecutar comandos arbitrarios ni definirlos por red**. Lo que se reutilice queda como acciones fijas, configuradas solo por un administrador.

| # | Función nueva | Código de Sunshine que reutiliza | Valor en la sala | Esfuerzo | Recomendación |
|---|---|---|---|---|---|
| A | **Pantallas interactivas táctiles:** tocar o escribir con lápiz en el panel controla el PC del profesor | Entrada de tacto y lápiz (`input.cpp`, `platform/windows/input.cpp`, opción `native_pen_touch`). El cliente Moonlight de la TV ya envía toques | **Muy alto**: muchas salas tienen paneles interactivos con Android | Medio: probar en un panel real, permiso por TV, aviso visible | **Conservar la entrada y priorizar** |
| B | **Mostrar solo una ventana o app:** la TV ve PowerPoint y no el correo ni el escritorio | Captura WGC (`display_wgc.cpp`), que hoy captura monitores (`CreateForMonitor`); Windows también permite `CreateForWindow` | **Alto**: privacidad del profesor | Medio-alto: cambio propio en la captura, a mantener en cada versión | **Conservar WGC y planificar** |
| C | **Abrir una app desde la TV:** lista fija definida por TI («GeoGebra», «Presentación de hoy») que se elige con el control remoto | Lanzador de aplicaciones (`process.cpp`) y portadas (`covers`). La vista de apps de Moonlight sigue en la TV, oculta | Medio | Medio | **Conservar el lanzador, pero sin `prep-cmd`, sin `elevated` y con la lista solo en un archivo protegido** |
| D | **App en la segunda pantalla:** abrir una app directamente en la pantalla virtual (por ejemplo, la pizarra en la TV y las notas en el PC) | Lanzador (`process.cpp`) más control de pantallas (`display_device.cpp`) | Medio-alto | Medio | Junto con C y la segunda pantalla |
| E | **Dos TVs con contenido distinto:** la presentación en una TV y el temporizador o las notas en otra | Puertos configurables (`port`) y elección de pantalla (`output_name`): dos instancias del motor | Medio | Alto | Más adelante |
| F | **Elegir desde la TV qué PC mostrar:** la TV lista los computadores de la sala (también los de estudiantes, con el modo profesor) | Anuncio mDNS (`publish.cpp`) | Medio: hoy siempre inicia el PC | Medio | **Conservar, apagado por opción** |
| G | **Calidad de la transmisión en Proyecta PC:** Mbps, cuadros perdidos y latencia, en Diagnóstico | Estadísticas (`stat_trackers.cpp`, `stream.cpp`), que no se quitan | Medio: ayuda a TI con redes malas | Bajo | **Agregar al canal local** |
| H | **Juegos o competencias con mandos** conectados a la TV | Mandos virtuales (ViGEm) | Bajo: requiere otro driver | Medio | Quitar por ahora; queda reversible porque el código no se borra |
| I | **Motor para salas con Linux o macOS** | Código de `platform/linux` y `platform/macos` | Medio (punto 7.3) | Alto | Ya se conserva sin compilar |

### Lo que se puede hacer sin el código de Sunshine

Algunas ideas no necesitan las piezas que se quitarán. Es más simple y seguro hacerlas en Proyecta PC:

- **Modo clase al transmitir:** activar «No molestar», ocultar las notificaciones y los íconos del escritorio, pausar los avisos de Windows Update y abrir la presentación del día. Al terminar se deja todo como estaba. Sunshine lo haría con `prep-cmd`, que es justo lo peligroso. Proyecta PC ya sabe cuándo empieza y termina la transmisión.
- **Control desde el celular del profesor** (pasar diapositivas, negro, congelar, puntero): una página servida por Proyecta PC. No hace falta el servidor web de Sunshine.
- **Ícono en la bandeja:** lo tendría Proyecta PC, no el motor.
- **Panel para TI:** ya existen Inventario y Diagnóstico en Proyecta PC.

### Lo que sigue sin uso

- **UPnP (acceso desde fuera de la red):** abrir puertos en el router de un colegio contradice el diseño de red local, y nadie lo pidió.
- **La interfaz web y la API completa de Sunshine:** todo lo que hacían lo cubren el canal local y Proyecta PC.

### Cambios al plan por esta revisión

| Pieza | Antes | Ahora |
|---|---|---|
| Teclado, mouse, **tacto y lápiz** | Teclado y mouse apagados por defecto | Se conservan los cuatro. El tacto queda como opción por TV («Permitir controlar el PC tocando la pantalla»), para la función A |
| Lanzador de aplicaciones (`process.cpp`) | Se quitaba | **Se conserva recortado**: lista fija de apps en un archivo que solo un administrador puede editar, sin `prep-cmd`, sin `elevated` y sin poder definirla por red. Lo usan C y D |
| Portadas de apps | Se quitaban con la web | Se conservan para C |
| Anuncio mDNS | Se quitaba | Se conserva **apagado por defecto** (para F) |
| Captura WGC | Sin cambios | Se conserva, y B agrega la captura de una ventana |
| Mandos (ViGEm), UPnP, bandeja, interfaz web y API | Se quitaban | Siguen fuera. Mandos y UPnP solo se apagan, así que es reversible |

### Ya hecho con el Sunshine oficial (sin esperar el motor)

- **B, una sola ventana:** Proyecta PC mueve la ventana elegida a la pantalla virtual mientras se transmite. La captura nativa de una ventana (WGC `CreateForWindow`) queda para el motor.
- **C, abrir apps desde la TV:** la TV pide la app por nombre y Proyecta PC la abre como el usuario, desde una lista que solo TI cambia (`%ProgramData%\Proyecta\apps.json`). No usa el lanzador de Sunshine, así que el motor puede quitarlo sin perder la función.
- **E, dos TVs con contenido distinto:** una segunda copia del Sunshine oficial en el puerto 47889, solo mientras se usa. Una TV muestra la pantalla real y la otra la extendida. Proyecta PC enciende y apaga la pantalla virtual, porque las dos copias de Sunshine comparten el archivo `display_device.state`. Con el motor, cada instancia tendría su propio archivo y se podría combinar con «extender».

### Orden sugerido

1. **Fases 1 a 4 del motor**, con estos cambios. La entrada y el lanzador recortado quedan listos, aunque no se usen todavía.
2. **A (paneles táctiles):** es la de más impacto. Antes de empezar, conviene confirmar con una prueba real en un panel de la sala que el cliente de la TV envía los toques.
3. **Modo clase** en Proyecta PC (no depende del motor; se puede hacer antes).
4. **G (calidad)**, aprovechando el canal local.
5. **B (una sola ventana)**, y luego **C y D** (apps).
6. **F y E**, según lo que pidan los profesores.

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
| 2 | `PROYECTA_MOTOR=ON`: sin bandeja, web, ViGEm, UPnP, `prep-cmd` ni herramientas; mDNS apagado | Tamaño y puertos abiertos medidos frente al oficial | 2 a 3 días |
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
2. ¿Se prioriza el **control táctil desde paneles interactivos** (función A)? Si la respuesta es sí, la entrada (teclado, mouse, tacto y lápiz) se conserva entera.
3. **Puerto base del motor:** propuesto `47889`.
4. ¿Qué apps irían en la lista fija del lanzador (función C), y quién la define: TI del colegio o cada profesor?
