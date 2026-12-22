# Plan de mejoras de Proyecta TV

Estado actual (v0.4.0): **las fases 0 a 4 están implementadas**, además de emparejamiento recordado, varias TVs a la vez y presentación de archivos (ver «Estado» abajo). **Nada se ha probado todavía en una TV ni un PC reales**; el siguiente paso sigue siendo la prueba en sala con [docs/PRUEBA.md](docs/PRUEBA.md). Las fases 5 a 8 son el plan siguiente.

## Estado

| Tarea | Estado |
|---|---|
| 0.1 Diagnóstico en la TV | Hecho: *Ajustes → Diagnóstico* |
| 0.2 Diagnóstico en el PC | Hecho: *Menú → Diagnóstico*, con «Copiar informe» |
| 0.3 Guía de prueba | Hecho: `docs/PRUEBA.md` |
| 1.1 Red pública en Windows | Hecho: franja de aviso y botón para cambiarla a privada |
| 1.2 Firewall | Hecho: reglas limitadas a la red local al configurar Sunshine |
| 1.3 Código de sala | Hecho (código de 4 caracteres con verificación) |
| 1.4 Aislamiento de clientes | Hecho: mensajes que distinguen app cerrada, sin ruta y sin respuesta |
| 2.1 Abrir al encender | Hecho; depende de que la TV permita «Mostrar sobre otras apps» |
| 2.2 Aprobar en la TV | Hecho: *No permitir / Preguntar en la TV / Permitir siempre* |
| 2.3 Negro y congelar | Hecho: botones y Ctrl+Alt+B / Ctrl+Alt+F |
| 2.4 Elegir monitor | Hecho: lista leída del registro de Sunshine |
| 2.5 Protector de pantalla | Hecho: tras 10 minutos sin uso |
| 3.1 APK firmado | Listo en CI; **falta que ustedes creen el keystore y lo guarden como secrets** |
| 3.2 Instalador de Windows | Hecho (Inno Setup, sin permiso de administrador); sin certificado de firma |
| 3.3 Aviso de actualización | Hecho en el PC; **solo funciona si las versiones se publican en un repositorio público** |
| 3.4 PIN de administrador | Hecho |
| 3.5 Configuración masiva | Hecho: *Menú → Configurar una TV*, archivo `proyecta.json` y `--configure-tv` |
| Extra | Nombre del Wi-Fi arriba en la TV y en el PC |
| 4.1 Arreglos tras la prueba real | Pendiente: espera los resultados de `docs/PRUEBA.md` |
| 4.2 Pruebas automáticas | Hecho: JUnit (TV), xUnit (PC) y unittest (Python) en CI; códigos de sala compartidos en `tests/roomcode-vectors.txt` |
| 4.3 Prueba en emulador | Hecho: CI instala el APK en un emulador de Android TV y revisa el servidor de control (`tools/ci/emulator-smoke.sh`) |
| 4.4 Versión fija de Sunshine | Hecho: se instala la versión probada (v2026.914.233613), con soporte para la API de PIN antigua |
| 4.5 Instalador único | Hecho: el instalador de Proyecta PC trae Sunshine (huella SHA-256 verificada en CI), lo instala y configura en silencio y lo quita al desinstalar; CI instala, comprueba y desinstala en Windows |
| Emparejamiento recordado | Hecho (v0.3.0): la TV se sigue por su id aunque cambie de IP; última TV preseleccionada; «Emparejada» en la lista |
| Equipos emparejados | Hecho (v0.3.0): en la TV (*Equipos conectados*) y en el PC (*TVs usadas y emparejadas*); olvidar vuelve a pedir el PIN |
| Varias TVs a la vez | Hecho (v0.3.0): «Mostrar también en…»; negro y congelar en todas |
| Ajustar / Llenar | Hecho (v0.3.0): ajuste de imagen en la TV y en la configuración remota |
| Mostrar fotos, PDF y videos | Hecho (v0.4.0): presentación en la TV, controlada desde el PC o con el control remoto |
| Versiones en GitHub | Hecho: una rama `release/vX.Y.Z` compila y publica la versión |
| 5.1 Orientación de las fotos | Hecho: la TV endereza las fotos según su EXIF, y el celular las envía ya derechas |
| 9.1 Elegir el modo al abrir | Hecho: TV o emisor según el equipo; pregunta en equipos dudosos; se cambia en Ajustes |
| 9.2 Encontrar la TV | Hecho: lista de la red (mDNS), QR con la cámara y código de sala; las TVs usadas se recuerdan |
| 9.3 Fotos, PDF y videos desde el celular | Hecho: galería, Archivos y «Compartir → Mostrar en una TV» |
| 9.4 Cámara de documentos (foto) | Hecho: «Tomar una foto» la muestra al instante |
| 9.5 Control remoto de la clase | Hecho: Anterior/Siguiente/Pausa/Terminar y botones de volumen para lo que envía el celular, pasar diapositivas del PC (con 6.4) y «Detener el computador en la TV» (lo puede hacer un celular que la TV ya aprobó, salvo en modo profesor) |
| 5.2 No volver a subir lo mismo | Hecho: la TV guarda 3 días (400 MB) los archivos por su SHA-256 y responde `have`; el PC y el celular solo envían los que faltan |
| 5.3 Agregar archivos y saltar | Hecho: `append` agrega al final de la presentación; en el PC, miniaturas para ir a una diapositiva, «Agregar…» y arrastrar; en el celular, «+ Agregar» |
| 5.4 Detener desde la página del QR | Hecho: botón «Detener» con la clave del QR (`POST /api/v1/web/stop`); termina la transmisión o la presentación |
| 6.1 Fotos y PDF desde la página del QR | Hecho: «Mostrar fotos o PDF desde este celular» en la página, con aprobación en la TV la primera vez; las fotos se achican a 2560 px; Anterior/Siguiente/Terminar |
| 6.2 Pizarra sobre la pantalla | Hecho: Ctrl+Alt+D (o Menú) abre una capa transparente en la pantalla principal: 4 colores, resaltador, borrar, limpiar, Ctrl+Z; Esc la cierra |
| 6.3 Temporizador y avisos | Hecho: `POST /api/v1/overlay`, encima del inicio, la pantalla del PC y la presentación; desde el PC (botón y Ctrl+Alt+T) y el celular |
| 6.4 Diapositivas con el control | Hecho: flechas y Re Pág/Av Pág del control llegan al PC con `GET /api/v1/keys` (espera) y SendInput; también desde el celular |
| 6.5 Modo profesor | Hecho: «Menú → Modo profesor en la TV elegida»; las solicitudes de los estudiantes llegan al PC del profesor (Aceptar/Rechazar); el profesor vuelve con Transmitir; termina solo si su PC deja de consultar 90 s |
| 8.1 Actualizar sin la tienda | Hecho: *Ajustes → Buscar una versión nueva* revisa la última versión publicada en GitHub e instala la APK con PackageInstaller (la TV pide confirmar). Necesita que las versiones sean públicas y la APK firmada con la misma clave |
| 8.2 Inventario de TVs | Hecho: *Menú → Inventario de TVs (TI)* en el PC: nombre, sala, versión (marca las desactualizadas), estado, horario y uso de la semana; exporta CSV y abre «Configurar» por fila |
| 8.3 Horario de uso | Hecho: *Ajustes → Horario de uso* o `schedule` en `/api/v1/config`; fuera del horario la TV responde `409 closed` a transmitir y mostrar archivos |
| 8.4 Registro de uso local | Hecho: transmisiones, minutos y presentaciones por día (60 días, solo en la TV); se ve en Diagnóstico, en `/info` y en el inventario |
| 9.6 Duplicar la pantalla del celular | Hecho, sin sonido: «Compartir pantalla» con MediaProjection en un servicio en primer plano (notificación con «Dejar de compartir»), H.264 de hasta 1280 px a 30 cuadros, la calidad baja y sube según la red, y gira con el celular. En la TV, `MirrorActivity` decodifica con MediaCodec (`POST /api/v1/mirror` y TCP 47901). Falta el sonido (Android 10+) y medir el retraso en la sala |
| 9.7 Cámara de documentos en vivo | Hecho: «Cámara en vivo» con Camera2 al mismo flujo, enfoque continuo y al tocar, linterna y «Girar en la TV» |
| 9.8 Pruebas | Hecho: pruebas unitarias (protocolo de video, envío celular→TV contra el servidor real de la TV); en el emulador, la pantalla del celular de la app envía una foto a la app de TV del mismo emulador con el mismo código que usa un celular real, y un celular simulado envía video H.264 por el flujo de 9.6. Un segundo emulador (celular) no hace falta: el envío va por la red igual |
| 7.1 Pantalla dividida | Investigado ([docs/INVESTIGACION-7.md](docs/INVESTIGACION-7.md)): cada TV mide cuántos videos decodifica a la vez (Diagnóstico, `/info` → `decoders`, columna «Pantalla dividida» del inventario). Moonlight admite una conexión por proceso; el siguiente paso es dos celulares lado a lado con el video propio de 9.6 |
| 7.2 Extender el escritorio | Prototipo: Virtual Display Driver incluido en el instalador (huella fijada en `vdd.lock`), se instala desde «Elegir la pantalla»; Sunshine lo activa al transmitir (`dd_configuration_option = ensure_active`) y lo apaga al terminar. CI instala el driver en Windows. Falta probarlo en una sala |
| 7.3 Emisor para macOS y Linux | Investigado: 12 de 14 servicios del PC son .NET multiplataforma. Siguiente paso: herramienta de línea de comandos `proyecta` |
| 4.6 Motor propio (Sunshine recortado) | Planificado en [docs/PLAN-MOTOR.md](docs/PLAN-MOTOR.md): fork mínimo sin web, comandos previos, bandeja, mandos ni UPnP; conserva tacto y lápiz (paneles interactivos), un lanzador de apps fijo y mDNS apagado para funciones futuras; canal local por named pipe; puertos propios para convivir con Sunshine. Faltan 4 decisiones |

Las fases van en orden: cada una parte de lo aprendido en la anterior. Las estimaciones son de trabajo de desarrollo; no incluyen el tiempo de prueba en sala.

---

## Fase 0 · Primera prueba real (lo más urgente)

Objetivo: que la primera prueba en la sala diga exactamente qué falla, si algo falla.

| # | Tarea | Dónde | Cómo se comprueba |
|---|-------|-------|-------------------|
| 0.1 | **Pantalla de diagnóstico en la TV** (Ajustes → Diagnóstico): IP, puerto, si el anuncio mDNS está activo, últimas 20 solicitudes recibidas (hora, IP, endpoint, resultado) y el último error. | `ReceiverActivity`, nuevo `DiagnosticsLog` | Llamar a la API con `tools/proyecta_cast.py` y ver las entradas. |
| 0.2 | **Diagnóstico en el PC** (menú → Diagnóstico): estado de Sunshine, puertos escuchando, perfil de red, TVs encontradas por mDNS, y una prueba de conexión a una TV (`GET /api/v1/info`). Botón «Copiar informe» para enviarlo. | `MainWindow`, nuevo `DiagnosticsWindow` | Ejecutar con Sunshine detenido, sin red y con una IP inexistente. |
| 0.3 | **Guía de prueba** (`docs/PRUEBA.md`): pasos para instalar el APK por ADB o USB, instalar el PC, y qué anotar si falla. | docs | Revisión de la guía por el equipo. |

Esfuerzo: ~1–2 días. **Necesita de ustedes:** una TV Android y un PC con Windows en la misma red.

---

## Fase 1 · Redes de colegio

Objetivo: que funcione en redes Wi-Fi escolares, que suelen bloquear la búsqueda entre equipos.

| # | Tarea | Detalle técnico |
|---|-------|-----------------|
| 1.1 | **Detectar red «Pública» en Windows** y ofrecer cambiarla a «Privada». | Leer el perfil con `Get-NetConnectionProfile`; el cambio requiere administrador (reutilizar el relanzamiento elevado de `--setup`). En PCs administrados por el colegio puede estar bloqueado: en ese caso solo explicar. |
| 1.2 | **Revisar el firewall** para Sunshine (TCP 47984, 47989, 48010; UDP 47998–48000) y agregar reglas si faltan. | `netsh advfirewall firewall add rule …` en el paso elevado. |
| 1.3 | **Código de sala**: la TV muestra un código corto (p. ej. `K7-42`) que el PC convierte en IP. | El código codifica los dos últimos octetos de la IP; el PC completa con su propia red. Si la TV está en otra subred, se usa la IP completa. Va junto a «Agregar TV por IP». |
| 1.4 | **Detectar aislamiento de clientes**: si el PC no alcanza la TV por IP, decir «La red bloquea la comunicación entre equipos; pide a TI una red sin aislamiento o usa la red cableada». | Diferenciar *timeout* (aislamiento o TV apagada) de *conexión rechazada* (app cerrada). |

Esfuerzo: ~2–3 días.

---

## Fase 2 · Uso en la sala de clases

| # | Tarea | Detalle técnico | Riesgo |
|---|-------|-----------------|--------|
| 2.1 | **Abrir al encender la TV.** | `BOOT_COMPLETED` + opción en Ajustes. Android 10+ limita abrir pantallas desde segundo plano: puede requerir el permiso «Mostrar sobre otras apps», o configurar Proyecta como lanzador predeterminado (algunas TVs lo permiten). | Medio: depende del fabricante de la TV. |
| 2.2 | **Aprobar en la TV** cuando otro PC quiere transmitir: aviso con «Aceptar / Rechazar» en el control remoto (30 s). | Nuevo estado `waiting_approval`; el PC ya consulta `/api/v1/info` y mostraría «Esperando aprobación en la TV». Reemplaza el sí/no fijo de Ajustes por: *Nunca*, *Preguntar* (por defecto), *Siempre*. | Bajo. |
| 2.3 | **Poner en negro o congelar** desde el PC. | `POST /api/v1/screen {"mode":"black"\|"freeze"\|"live"}`, solo desde el PC que transmite. Negro: capa negra sobre el video. Congelar: captura del cuadro actual (`PixelCopy`, API 24+) mostrada encima del video. Botones en la app de Windows y atajo de teclado. | Bajo-medio. |
| 2.4 | **Elegir monitor** cuando el PC tiene dos pantallas. | Lista de pantallas en la app; se guarda en `output_name` de Sunshine y se aplica en la próxima transmisión. Hay que verificar el formato que usa la versión actual de Sunshine en Windows. | Medio. |
| 2.5 | **Protector de pantalla**: tras 10 min sin uso, atenuar y mover el contenido; cualquier tecla o una solicitud del PC lo quita. | En `ReceiverActivity`; no actúa durante la transmisión. | Bajo. |

Esfuerzo: ~4–6 días.

---

## Fase 3 · Instalar en muchas salas

| # | Tarea | Detalle técnico | Decisión pendiente |
|---|-------|-----------------|--------------------|
| 3.1 | **APK de release firmado** y publicación al crear una etiqueta `v*`. | Keystore guardado como *secret* de GitHub; job `assembleNonRootRelease`. | Ustedes crean y guardan el keystore (no debe perderse: sin él no se puede actualizar la app). |
| 3.2 | **Instalador de Windows** (Inno Setup o MSIX) con acceso directo e inicio con Windows opcional. | Job en CI. | Sin certificado de firma de código, Windows SmartScreen mostrará una advertencia. Un certificado tiene costo anual. |
| 3.3 | **Aviso de actualización** en el PC y en la TV. | Consultar la última versión publicada. | El repositorio es privado: la consulta necesita un repositorio público, o publicar las versiones en otro sitio. |
| 3.4 | **PIN de administrador** en la TV para bloquear Ajustes, Cambiar nombre y Equipos conectados. | Guardado con hash en `ReceiverPrefs`. | — |
| 3.5 | **Configuración masiva**: un archivo `proyecta.json` (nombre de la TV, calidad, audio, política de reemplazo, PIN admin) que se importa por USB o desde la app de Windows. | Importación desde Ajustes → Importar; en Windows, opción por línea de comandos para despliegue con herramientas de TI. | — |

Esfuerzo: ~3–5 días (sin contar trámites de certificado).

---

## Fase 5 · Pulir lo nuevo (después de la prueba real)

Objetivo: que lo agregado en v0.3 y v0.4 funcione bien en el uso diario.

| # | Tarea | Dónde | Cómo se comprueba |
|---|---|---|---|
| 5.1 | **Orientación de las fotos**: leer la orientación guardada en la foto (EXIF) para que las fotos del celular no salgan acostadas | TV | Una foto vertical de celular se ve derecha |
| 5.2 | **No volver a subir lo mismo**: la TV guarda por un rato los archivos recientes (por su huella SHA-256) y el PC solo envía los que faltan | TV + PC | Repetir una presentación empieza al instante |
| 5.3 | **Agregar archivos a una presentación en curso** y ver miniaturas en el PC para saltar a una diapositiva | TV + PC | Desde el PC se va directo a la diapositiva 7 |
| 5.4 | **Botón «Detener» en la página del celular**, protegido con la clave del QR | TV | Desde el celular se libera la TV |
| 5.5 | **Mensajes de la prueba real**: corregir lo que salga de `docs/PRUEBA.md` (antes 4.1) | Ambos | La segunda prueba en sala no repite fallas |

Esfuerzo: ~3–4 días.

---

## Fase 6 · Herramientas para la clase

Objetivo: lo que un profesor usa durante la clase, más allá de mostrar la pantalla.

| # | Tarea | Dónde | Cómo se comprueba |
|---|---|---|---|
| 6.1 | **Fotos y PDF desde el celular**: en la página que abre el QR, un botón «Mostrar fotos o PDF» que sube archivos desde el celular a la presentación de la TV (con aprobación en la TV, como desde el PC). Es lo más cercano a «transmitir desde el celular» sin app nueva | TV (página) | Un estudiante muestra una foto de su cuaderno desde su celular |
| 6.2 | **Pizarra sobre la pantalla**: Ctrl+Alt+D activa una capa transparente en el PC para dibujar, resaltar y borrar; como se dibuja en el PC, se ve en todas las TVs | PC | Se subraya un texto y se ve en la TV |
| 6.3 | **Temporizador y mensajes en la TV**: cuenta regresiva o un aviso («5 minutos para terminar») encima de lo que se esté mostrando | TV + PC | El temporizador se ve sobre la presentación y sobre la pantalla del PC |
| 6.4 | **Pasar diapositivas con el control de la TV**: las flechas del control remoto llegan al PC como teclas (solo flechas, Re Pág y Av Pág, aunque el control del PC esté desactivado) | TV + PC | Con el control de la TV se avanza en PowerPoint |
| 6.5 | **Modo profesor**: los computadores de estudiantes piden mostrar su pantalla y el profesor acepta o cambia desde su PC, no solo desde la TV | TV + PC | El profesor alterna entre dos estudiantes sin tocar la TV |

Esfuerzo: ~2 semanas. 6.1 y 6.3 primero (bajo costo, mucho uso).

---

## Fase 7 · Más emisores y modos de pantalla (por investigar)

| # | Tarea | Riesgo |
|---|---|---|
| 7.1 | **Pantalla dividida**: dos computadores a la vez en la misma TV. Requiere dos transmisiones y dos decodificadores de video en la TV; hay que medir si las TVs del colegio lo soportan | Alto |
| 7.2 | **Extender el escritorio**: la TV como segunda pantalla con una pantalla virtual en Windows (Sunshine puede capturarla) | Medio |
| 7.3 | **Emisor para macOS y Linux** (Sunshine existe para ambos) | Medio |
| 7.4 | **Duplicar un celular Android**: pasó a la fase 9 (9.6) | — |

---

## Fase 8 · Administración para TI

| # | Tarea | Dónde | Cómo se comprueba |
|---|---|---|---|
| 8.1 | **Actualizar la app de la TV sin la tienda**: la TV revisa las versiones publicadas y ofrece instalar la nueva (necesita el permiso de instalar apps y la APK firmada de 3.1) | TV | La TV avisa y se actualiza con el control remoto |
| 8.2 | **Inventario de TVs**: una vista en el PC de TI con todas las TVs del colegio, su versión, sala, estado y última conexión, y la configuración masiva desde ahí | PC | TI ve qué TVs están desactualizadas |
| 8.3 | **Horario de uso**: la TV puede no aceptar transmisiones fuera del horario de clases, y apagarse o mostrar el protector | TV | A las 20:00 la TV rechaza transmitir |
| 8.4 | **Registro de uso local** (sin enviar nada a Internet): cuántas veces y cuánto tiempo se usó cada TV, para decidir dónde instalar más | TV | Diagnóstico muestra el uso de la semana |

---

## Fase 9 · Proyecta en el celular y la tablet: transmitir, no recibir

Hoy la misma APK se instala en un celular y abre la pantalla de la TV: muestra un QR y espera a un computador, lo que no tiene sentido en un celular. En un celular o tablet Android, la app debe servir para **mostrar algo en una TV**: fotos, PDF, la cámara o la pantalla del celular.

Decisiones:

- **Una sola APK** para TV, celular y tablet: un solo archivo para publicar e instalar. Al abrir, la app elige su modo:
  - En Android TV (modo TV o «leanback»), abre la pantalla de la TV, como hoy.
  - En un celular o tablet, abre la pantalla para transmitir.
  - En equipos dudosos, como las cajas Android baratas que no se declaran TV o un equipo sin pantalla táctil, pregunta una vez «¿Este equipo es la pantalla o el que transmite?». El modo se puede cambiar después en Ajustes.
- **La TV no cambia de protocolo para lo que ya existe**: fotos, PDF y videos usan `/api/v1/show`, igual que el PC, con la misma aprobación en la TV y la misma clave guardada.
- **Duplicar la pantalla del celular usa un flujo propio y simple**, no el de Moonlight. Un celular no puede hacer de Sunshine sin un esfuerzo enorme (RTSP, cifrado, corrección de errores). En cambio:
  - El celular codifica la pantalla en H.264 con el hardware de Android (MediaCodec) y la envía por TCP.
  - La TV la decodifica con MediaCodec en una pantalla nueva.
  - Se documenta en `PROTOCOL.md`.

| # | Tarea | Dónde | Cómo se comprueba |
|---|---|---|---|
| 9.1 | **Elegir el modo al abrir** (TV o celular, según lo anterior). En el celular, la app no anuncia ni abre el servidor de la TV y no aparece la pantalla del QR | Celular + TV | En un celular se abre «Transmitir a una TV»; en la TV, la pantalla de siempre |
| 9.2 | **Encontrar la TV** de tres formas: la lista de TVs de la red (mDNS `_proyecta._tcp`), escribir el código de sala (ya existe en Java) o escanear el QR de la TV con la cámara. Las TVs usadas quedan primero, como en el PC | Celular | La TV aparece sola; si la red bloquea mDNS, el código de sala basta |
| 9.3 | **Mostrar fotos, PDF y videos** elegidos desde la galería o Archivos, y desde **«Compartir → Proyecta»** en cualquier app (Galería, Drive, WhatsApp). Mientras se muestran: Anterior, Pausa, Siguiente y Terminar en el celular; los botones de volumen pasan las diapositivas | Celular | Desde Drive se comparte un PDF y se pasan las páginas desde el celular |
| 9.4 | **Cámara de documentos (foto)**: un botón que toma una foto y la muestra al instante en la TV, para mostrar un cuaderno, una guía o un experimento. Usa el mismo envío de 9.3 | Celular | La foto del cuaderno aparece en la TV en menos de 3 s |
| 9.5 | **Control remoto de la clase**: detener lo que muestra la TV, pasar diapositivas de una presentación y enviar flechas al PC cuando se transmite un PC (con 6.4) | Celular + TV | El profesor avanza el PowerPoint del PC desde el celular |
| 9.6 | **Duplicar la pantalla del celular** (antes 7.4): captura con MediaProjection en un servicio en primer plano; H.264 de 720p o 1080p a 30 cuadros, con la calidad ajustada a la red; sonido desde Android 10 (algunas apps no lo permiten). En la TV, una pantalla nueva que decodifica el flujo. Se aplica la misma aprobación y la regla «Si otro computador quiere transmitir». Desde Android 14 el permiso de captura se pide en cada transmisión, y no se puede evitar | Celular + TV | Retraso menor a 250 ms en la red del colegio; funciona en al menos 3 celulares de marcas distintas |
| 9.7 | **Cámara de documentos en vivo**: la cámara en video por el mismo flujo de 9.6, con enfoque y linterna | Celular + TV | Se ve en la TV cómo se escribe en el cuaderno |
| 9.8 | **Pruebas**: pruebas unitarias del elegir modo y del flujo de video, y en CI un emulador de celular que envía fotos al emulador de TV | CI | CI prueba celular → TV en cada cambio |

Esfuerzo: 9.1–9.5 alrededor de 2 semanas, porque reutilizan lo que ya existe. 9.6 y 9.7 son 3 a 4 semanas más, y lo difícil es probar en celulares reales.

Riesgos:

- Algunos fabricantes cortan los servicios en segundo plano, y eso puede detener la duplicación al bloquear la pantalla del celular.
- Las redes de colegio con aislamiento entre clientes impiden que el celular vea la TV. Es el mismo problema de la fase 1, con la misma solución: el código de sala.

---

## Orden sugerido

1. Fase 0 completa → **prueba en sala** → ajustar según resultados.
2. Fase 1 (1.1–1.4) → segunda prueba, idealmente en la red del colegio.
3. Fase 2: 2.1, 2.2 y 2.5 primero (bajo riesgo, alto impacto); luego 2.3 y 2.4.
4. Fase 3 cuando se decida instalar en más de una sala.
5. Después de la prueba real: **5.1 y 5.5**, luego **6.1** (fotos desde el celular) y **6.3** (temporizador), que son baratas y se usan todos los días.
6. **8.1** apenas exista la APK firmada: evita reinstalar a mano en cada TV.
7. **9.1–9.4** (la app del celular muestra fotos, PDF y la cámara): reemplaza a 6.1 para quien tenga la app; 6.1 sigue sirviendo a estudiantes sin la app.
8. 6.2, 6.4, 6.5 y 9.5; luego **9.6 y 9.7** (duplicar el celular y la cámara en vivo), y por último el resto de la fase 7, que necesita investigación y hardware de prueba.
