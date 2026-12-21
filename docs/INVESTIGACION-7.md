# Fase 7: investigación de pantalla dividida, extender el escritorio y otros sistemas

Estas tres tareas dependen de cosas que no controla Proyecta: el chip de video de la TV, un driver de Windows y Sunshine en otros sistemas. Este documento resume lo que se revisó en el código, lo que ya se mide y el orden recomendado. Nada de esto está implementado todavía, salvo la medición de 7.1.

## 7.1 Pantalla dividida (dos imágenes en la misma TV)

**Qué hace falta**

1. Que la TV pueda **decodificar dos videos a la vez**. Depende del chip, y no siempre coincide lo que el equipo declara con lo que de verdad abre.
2. Que la app pueda **recibir dos transmisiones a la vez**.

**Lo que se encontró**

- **Medición en cada TV (ya hecho).**
  - *Ajustes → Diagnóstico* muestra:
    - cuántos decodificadores H.264 y HEVC por hardware declara el equipo, y el tamaño máximo;
    - cuántos decodificadores H.264 1080p se pudieron **abrir a la vez en ese momento** (se prueba con hasta 4).
  - `GET /api/v1/info` entrega `decoders: {avc, hevc}` con lo declarado.
  - El inventario de TI del PC lo muestra en la columna «Pantalla dividida» (*Posible* desde 2). Con eso se sabe en qué salas tiene sentido antes de programar nada.
- **Dos computadores con Moonlight.** La biblioteca de Moonlight (`MoonBridge`, sobre moonlight-common-c) tiene una sola conexión por proceso:
  - todos sus métodos JNI son estáticos;
  - no existe un "identificador de conexión": `startConnection(...)`, `stopConnection()`.
  
  Dos PCs a la vez exigiría:
  - (a) correr la segunda transmisión en otro proceso de Android (`android:process=":second"`) y componer las dos imágenes, lo que en Android TV no se puede con ventanas: solo existe imagen en imagen; o
  - (b) modificar moonlight-common-c para tener varias conexiones.
  
  Las dos son trabajo grande y alejan el fork de upstream.
- **Video propio de Proyecta.** El flujo de 9.6 y 9.7 (celular a TV, `MirrorStream`) no tiene ese límite: es código propio, con un decodificador por conexión.

**Recomendación (en este orden)**

1. **Dos celulares o cámaras lado a lado**: comparar los trabajos de dos estudiantes, o el cuaderno y la guía. Es extender `MirrorActivity` a dos `TextureView` y dos sesiones. Es el paso más barato, y sirve para medir en sala si la TV aguanta dos videos.
2. **PC + cámara en vivo** (imagen en imagen): la transmisión de Moonlight a pantalla completa y la cámara del celular en una esquina, con el mismo `TextureView` sobre `Game`.
3. **Dos PCs**: solo si 1 y 2 funcionan bien en las TVs del colegio y la demanda lo justifica. Partir por (a), un segundo proceso, con un prototipo que mida memoria y retraso.

## 7.2 Extender el escritorio (la TV como segunda pantalla)

**Qué hace falta**

- Windows debe "ver" un monitor más, aunque no haya uno conectado: un **monitor virtual**.
- Sunshine debe capturar ese monitor y no el principal.

**Lo que se encontró**

- **Driver.** Windows 10/11 permite monitores virtuales con un driver *Indirect Display* (IddCx). Hay proyectos de código abierto basados en IddCx que se usan con Sunshine para esto (por ejemplo, el "Virtual Display Driver"). Instalarlo:
  - requiere permisos de administrador;
  - requiere un driver **firmado**.
  
  Antes de incluirlo en el instalador hay que revisar su licencia y su firma, y ver si las políticas de TI del colegio permiten instalar drivers.
- **Sunshine.** Sunshine elige qué pantalla capturar con su configuración de salida (`output_name` y, en versiones recientes, los ajustes de dispositivo de pantalla). Proyecta PC ya escribe la configuración de Sunshine (`SunshineManager`), así que el cambio de pantalla cabe ahí.
- **Pantalla del PC.** Proyecta PC ya tiene la opción de elegir qué monitor transmitir, y "extender" sería elegir el virtual. La TV no cambia: recibe una transmisión normal.

**Prototipo propuesto**

1. Instalar a mano el driver en un PC de prueba, crear un monitor de 1920×1080 y elegirlo en Proyecta PC como monitor a transmitir. Si con eso funciona, el resto es empaquetarlo.
2. Botón **«Extender»** junto a «Duplicar» en Proyecta PC:
   - crea el monitor virtual con la resolución de la TV;
   - lo pone a la derecha del principal;
   - transmite ese monitor;
   - al terminar, lo quita.
3. Medir:
   - que el mouse pase de una pantalla a otra sin saltos;
   - que PowerPoint use la TV para la presentación y el PC para las notas del orador. Este es el caso de uso más pedido.

**Riesgos:** la instalación del driver (antivirus y políticas de TI) y que Windows recuerde posiciones raras de ventanas al quitar el monitor.

## 7.3 Emisor para macOS y Linux

**Lo que se encontró**

- **Sunshine** existe para Linux (paquetes deb/rpm, Flatpak, AppImage; captura con KMS, X11, wlroots o el portal de Wayland) y para macOS. En macOS el soporte es más reciente y menos probado, y pide permisos de grabación de pantalla.
- **Proyecta PC** es una app WPF (solo Windows), pero 12 de sus 14 servicios (`Services/*.cs`) son .NET común, sin nada de Windows:
  - buscar TVs y código de sala;
  - el cliente HTTP de la TV;
  - mostrar archivos;
  - configuración e inventario;
  - buscar actualizaciones.
  
  Solo dos son de Windows:
  - `SunshineManager`: instalación, firewall y servicio;
  - `SlideKeys`: SendInput.

**Recomendación**

1. **Primero, una herramienta de línea de comandos** (`proyecta`) para Linux y macOS que reutilice esos servicios:
   - `proyecta tvs` lista las TVs;
   - `proyecta cast <TV|código>` pide transmitir y aprueba el PIN contra la API local de Sunshine;
   - `proyecta show <archivos>`;
   - `proyecta stop`.
   
   Supone que Sunshine ya está instalado y configurado; en Linux suele ser así, con el gestor de paquetes. Es poco código y sirve para validar Sunshine en esos sistemas.
2. **Después, la app con ventana** con Avalonia (XAML parecido a WPF, multiplataforma), si hay salas con Mac o Linux que lo necesiten.
   - Las partes de Windows (instalar Sunshine, firewall, teclas de diapositivas) tendrían una versión por sistema: `xdotool`/`uinput` en Linux, `CGEvent` en macOS.

## Resumen

| Tarea | Estado | Siguiente paso |
|---|---|---|
| 7.1 | Medición en cada TV (Diagnóstico, `/info`, inventario) | Dos celulares lado a lado con `MirrorActivity`; medir en sala |
| 7.2 | Investigado | Prototipo con el driver IddCx instalado a mano en un PC de prueba |
| 7.3 | Investigado: 12 de 14 servicios son multiplataforma | Herramienta de línea de comandos para Linux/macOS |
