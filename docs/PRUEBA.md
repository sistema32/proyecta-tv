# Guía de prueba en una sala

Esta guía sirve para la primera prueba de Proyecta con una TV Android y un computador con Windows. Si algo falla, anota en qué paso y guarda los dos informes de diagnóstico (TV y PC): con eso se puede saber dónde está el problema.

## Lo que necesitas

- Una TV con Android TV o Google TV (o un dispositivo como Chromecast con Google TV).
- Un computador con Windows 10 u 11, con permiso de administrador la primera vez.
- Que ambos estén en la **misma red** (idealmente la del colegio, para probar en condiciones reales).
- Los archivos de la última versión: en GitHub, **Actions** → la ejecución más reciente de `main` → artefactos `proyecta-tv-debug-apk` y `proyecta-pc-installer` (o `proyecta-pc-windows`).

## 1. Instalar en la TV

Elige una forma:

- **Con un pendrive:** copia el APK a un pendrive, conéctalo a la TV y ábrelo con un explorador de archivos (por ejemplo *File Commander*). La TV pedirá permitir «instalar apps desconocidas» para ese explorador.
- **Con Downloader:** sube el APK a un sitio desde donde se pueda descargar y escribe la dirección en la app *Downloader*.
- **Con ADB** (desde un computador en la misma red): en la TV activa *Opciones de desarrollador → Depuración por red*, y luego:

```bash
adb connect 192.168.1.50
```

```bash
adb install app-nonRoot-debug.apk
```

Abre **Proyecta TV**. La primera vez pregunta por el permiso de ubicación: es solo para mostrar el nombre del Wi-Fi; puedes aceptarlo o no.

**Anota:** el nombre de la red que aparece arriba, la IP y el **código de sala**.

## 2. Instalar en el computador

1. Ejecuta `ProyectaPC-Setup-….exe` (o abre `ProyectaPC.exe` directamente). Windows puede avisar que el programa no es conocido: *Más información → Ejecutar de todas formas*.
2. Si falta Sunshine, presiona **Instalar Sunshine** y sigue su instalador.
3. Presiona **Configurar** y acepta el permiso de administrador.
4. Si aparece la franja amarilla «Windows trata la red como pública», presiona **Cambiar a red privada** (si es una red de confianza).

**Anota:** si el chip dice «Sunshine listo».

## 3. Primera transmisión

1. En el computador, la TV debería aparecer sola en «TVs en la red». Si no aparece en 30 segundos, usa **Agregar TV** con el código de sala.
2. Elige la TV y presiona **Transmitir**.
3. La TV muestra un PIN de 4 números. Escríbelo en el computador. También puedes escanear el QR de la TV con el celular para ver el PIN en grande.
4. La pantalla del computador debería verse en la TV en pocos segundos.

**Prueba también:**

| Prueba | Qué debería pasar |
|---|---|
| Abrir una presentación con texto chico | Se lee bien en la TV |
| Poner un video con sonido | Se escucha en la TV |
| **Pantalla negra** (o Ctrl+Alt+B) | La TV queda en negro; otra vez vuelve la imagen |
| **Congelar** (o Ctrl+Alt+F) | La TV queda fija mientras el computador sigue cambiando |
| Desde otro computador, **Transmitir** a la misma TV | La TV pregunta si se reemplaza; probar Rechazar y Reemplazar |
| **Detener** | La TV vuelve a la pantalla de inicio |
| Atrás en el control remoto durante la transmisión | La TV vuelve al inicio y el computador lo detecta |
| Cerrar Proyecta en el computador | La TV deja de mostrar la pantalla |
| Apagar el Wi-Fi de la TV y volver a encenderlo | La TV muestra «Sin conexión de red» y luego se recupera sola |
| Dejar la TV 10 minutos sin uso | Aparece el protector de pantalla; cualquier botón lo quita |

## 4. Si algo falla

1. **En la TV:** *Ajustes → Diagnóstico*. Saca una foto de la pantalla.
2. **En el computador:** *Menú → Diagnóstico* → **Probar una TV…** con el código de sala → **Copiar informe** y pégalo en un correo o documento.

Problemas comunes:

| Síntoma | Causa probable | Qué hacer |
|---|---|---|
| La TV no aparece en la lista | Red pública en Windows, o la red bloquea mDNS | Cambiar a red privada; usar **Agregar TV** con el código |
| «No respondió… aislamiento de clientes» | El Wi-Fi no deja que los equipos se vean entre sí | Probar con cable, o pedir a TI que lo permita para estos equipos |
| «La app Proyecta TV no está abierta» | La TV está en la red pero la app está cerrada | Abrir Proyecta TV |
| «Sunshine no recibió la solicitud de la TV» | Firewall de Windows | *Menú → Configurar Sunshine de nuevo* (agrega las reglas) |
| Imagen borrosa o entrecortada | Red lenta | En la TV: *Calidad de imagen → Red lenta* |
| El computador tiene dos pantallas y se ve la equivocada | Sunshine usa la principal | *Menú → Elegir la pantalla que se muestra* |

## 5. Opcional: abrir al encender la TV

En la TV: *Ajustes → Abrir al encender la TV*. Android pedirá el permiso «Mostrar sobre otras apps». Si la TV no tiene esa opción, se puede dar con ADB:

```bash
adb shell appops set org.proyectatv.receiver.debug SYSTEM_ALERT_WINDOW allow
```

(Para la versión firmada, el paquete es `org.proyectatv.receiver`.) Apaga y enciende la TV para comprobarlo.
