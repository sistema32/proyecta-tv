# Plan de mejoras de Proyecta TV

Estado actual (v0.2.0): **las fases 0 a 3 están implementadas** (ver «Estado» abajo). **Nada se ha probado todavía en una TV ni un PC reales**; el siguiente paso es la prueba en sala con [docs/PRUEBA.md](docs/PRUEBA.md).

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
| 4.4 Versión fija de Sunshine | Hecho: se instala la versión probada (v2026.1216.54335), con soporte para la API de PIN antigua |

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

## Fase 4 · Más adelante (por investigar)

- **Botón «Detener» en la página del celular**, protegido con la clave del QR.
- **Varias TVs a la vez** desde un PC: primero comprobar si Sunshine admite varias sesiones simultáneas y con qué costo de CPU.
- **Emisor para macOS y Linux** (Sunshine existe para ambos).
- **Extender el escritorio** (la TV como segunda pantalla) con una pantalla virtual en Windows.

---

## Orden sugerido

1. Fase 0 completa → **prueba en sala** → ajustar según resultados.
2. Fase 1 (1.1–1.4) → segunda prueba, idealmente en la red del colegio.
3. Fase 2: 2.1, 2.2 y 2.5 primero (bajo riesgo, alto impacto); luego 2.3 y 2.4.
4. Fase 3 cuando se decida instalar en más de una sala.
