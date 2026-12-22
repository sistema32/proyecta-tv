# Proyecta Motor

Sunshine ([LizardByte/Sunshine](https://github.com/LizardByte/Sunshine), GPL-3.0) recortado para Proyecta TV. El plan completo está en [docs/PLAN-MOTOR.md](../docs/PLAN-MOTOR.md).

- `UPSTREAM`: la versión estable de Sunshine de la que se parte (etiqueta y commit).
- `patches/`: los cambios de Proyecta, pocos y chicos, para que actualizar sea aplicar los parches sobre la versión nueva.
- `build.sh`: compila en MSYS2 UCRT64 y deja en `motor/dist` lo que instala Proyecta PC.

CI (job `motor`) lo compila solo cuando cambia esta carpeta.

**Qué cambia respecto de Sunshine** (con `-DPROYECTA_MOTOR=ON`):
- Sin interfaz web (no se compila con npm).
- La API local solo tiene `/api/pin`, `/api/clients/list`, `/api/clients/unpair` y `/api/logs`. Nada que cambie la configuración o las apps (con lo que se podía hacer que Sunshine ejecutara comandos como administrador), la contraseña, ni que reinicie.
- Sin ícono en la bandeja (`SUNSHINE_ENABLE_TRAY=OFF`, opción que ya trae Sunshine).

**Para actualizar Sunshine:**
1. Cambia `tag` y `commit` en `UPSTREAM`, a una versión estable.
2. Comprueba que los parches siguen aplicando.
3. Prueba emparejar y transmitir.
