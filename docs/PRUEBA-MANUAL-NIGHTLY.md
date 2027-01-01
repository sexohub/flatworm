# Prueba manual en dispositivo — Flatworm Nightly (OpenCode V2 + LAN)

Esta checklist cubre lo que no se puede validar en el host (proot + QEMU de
escritorio): `ConnectivityManager`, `WakeLock`/`WifiLock`, `BOOT_COMPLETED` real,
notificación del foreground service y el emparejamiento desde otro dispositivo.

## 0. Preparación

```bash
# APK nightly local (o descarga app-nightly-debug.apk de la prerelease nightly-YYYYMMDD)
./gradlew assembleNightlyDebug
adb install -r app/build/outputs/apk/nightly/debug/app-nightly-debug.apk

# La estable puede seguir instalada al lado (applicationId distinto)
adb install -r app/build/outputs/apk/stable/debug/app-stable-debug.apk
adb shell pm list packages | grep dev.flatworm.app
# → package:dev.flatworm.app
# → package:dev.flatworm.app.nightly
```

- Etiquetas esperadas: **Flatworm** (estable) y **Flatworm Nightly** (nightly).
- Datos separados: `Android/data/dev.flatworm.app.nightly/...`, prefs
  `dev.flatworm.app.nightly`, rootfs propio.
- Móvil y PC/otro dispositivo en la **misma Wi-Fi**. Anota la IP del móvil
  (Ajustes → Wi-Fi → detalles, o `adb shell ip -4 addr show wlan0`).
- `adb logcat | grep -Ei "flatworm|proot|opencode"` en otra terminal.

## 1. Instalación de OpenCode V2

1. Abre **Flatworm Nightly** → Setup.
2. Elige Alpine Linux 3.22 (o Debian 12) con **OpenCode V2** marcado (por defecto).
3. Instala y espera a `READY`. En Sistema el agente debe figurar como
   **OpenCode V2** instalado con versión `opencode v2.x.y`.
4. En una terminal (menú `+` → Shell del proyecto o `+` → OpenCode V2):
   ```bash
   opencode --version          # debe imprimir: opencode v2.x.y
   opencode service --help     # debe listar start/status/stop/get/set
   opencode pair --help        # debe existir; NO usar --remote
   ```
5. Regresión de sondeo: si queda un binario V1 (`1.19.6`) en el rootfs, el
   sondeo debe mostrarlo como **UNUSABLE** con el detalle
   `se requiere OpenCode V2 (2.x)`, nunca como instalado. El instalador nightly
   borra `/root/.opencode/bin/opencode` y `/root/.local/bin/opencode` antes de
   instalar `@opencode/cli@2`.
6. Comprueba que la estable sigue igual: su Settings/Setup no muestra el panel
   del servidor y sigue instalando OpenCode V1 (`opencode-ai`).

## 2. Servidor al encender (opt-in, solo LAN)

1. Toca la píldora del servicio arriba a la derecha → hoja **Servicio de
   arranque** → panel **Servidor OpenCode**.
2. Por defecto el interruptor **Servidor OpenCode al encender** está apagado.
3. Con Wi-Fi conectada, actívalo:
   - Estado: `Iniciando` → `Activo`.
   - Aparece la URL `http://<ip-wifi>:49374` en el panel y en la notificación
     persistente: `OpenCode LAN: http://<ip-wifi>:49374 · consume batería`.
   - La notificación muestra el título `Flatworm Nightly · Activo`.
4. Comprueba en la terminal del guest que escucha solo en la IP Wi-Fi:
   ```bash
   curl -sS -o /dev/null -w 'wifi=%{http_code}\n' http://<ip-wifi>:49374/   # 200
   curl -sS -o /dev/null -w 'lo=%{http_code}\n'   http://127.0.0.1:49374/   # falla (000/7)
   curl -sS -o /dev/null -w 'info=%{http_code}\n' http://<ip-wifi>:49374/api/info  # 401 sin auth
   ```
   Desde el PC en la misma Wi-Fi:
   ```bash
   curl -i http://<ip-wifi>:49374/            # 200 HTML
   # Desde datos móviles u otra red no debe ser accesible
   ```
5. Comprueba que `service.json` tiene `hostname` = IP Wi-Fi y `port` 49374
   (no lo pegues en capturas/logs: contiene la contraseña):
   ```bash
   opencode service get     # {"hostname":"<ip>","port":49374} (no imprime la contraseña)
   ```
6. Locks y batería:
   ```bash
   adb shell dumpsys power | grep -i flatworm        # WakeLock parcial mientras está activo
   adb shell dumpsys wifi  | grep -i flatworm        # WifiLock mientras está activo
   ```
   Apaga el interruptor: los locks deben desaparecer.

## 3. Emparejar desde otro dispositivo (misma Wi-Fi)

1. Con el servidor **Activo**, pulsa **Emparejar dispositivo**.
2. Aparecen un QR y el enlace `http://<ip-wifi>:49374/auth/connect/<token>` con
   el aviso `Un solo uso · caduca en 5 minutos`.
3. En el PC/móvil de la misma Wi-Fi:
   - Escanea el QR o abre el enlace en el navegador (o app OpenCode).
   - Debe abrir la UI web de OpenCode V2 y permitir crear/usar una sesión que
     corre en el móvil.
4. El mismo enlace no debe funcionar una segunda vez; pasados 5 minutos caduca.
5. Pulsa **Generar otro** y verifica que el enlace anterior ya no sirve y el
   nuevo sí.
6. Comprueba que el enlace usa exactamente la IP Wi-Fi y el puerto 49374, nunca
   un dominio de túnel/remoto. En el código no se invoca `pair --remote` y
   `service set remote false` se escribe siempre.

## 4. Reinicio, cambios de red y ciclos de vida

1. Desbloquea y reinicia con el interruptor activado:
   ```bash
   adb reboot
   ```
   Tras desbloquear, sin abrir la app, la notificación debe aparecer con
   `Flatworm Nightly · Activo` y la URL del servidor. Abre la app → hoja del
   servicio → `Activo` con la IP actual.
2. Apaga la Wi-Fi del móvil: estado `En espera de Wi-Fi`; la notificación lo
   refleja; el holder y el demonio deben morir (en terminal `ps -ef | grep
   opencode` no debe quedar `serve --service`). Vuelve a encender Wi-Fi:
   reconfigura y pasa a `Activo` con la URL.
3. Cambio de IP/DHCP: reconéctate a otra red Wi-Fi o fuerza nueva IP en el
   router. El estado pasa por `Iniciando`, la URL cambia, el enlace de
   emparejamiento anterior se invalida y el servidor queda solo en la nueva IP.
4. Desactiva el interruptor o pulsa **Detener servidor**: estado `Detenido`,
   sin listener en 49374 y sin procesos `opencode` huérfanos. Comprueba
   `adb shell dumpsys power | grep -i flatworm` vacío.
5. Con el servidor activo pulsa **Detener** (servicio de arranque) en la hoja:
   el holder se detiene limpiamente. Al pulsar **Iniciar servicio** vuelve a
   arrancar si el interruptor nightly sigue activo.
6. Desliza la app fuera de Recientes: el foreground service y el servidor deben
   seguir vivos.
7. `adb shell am force-stop dev.flatworm.app.nightly`: Android no entrega
   `BOOT_COMPLETED` hasta abrir la app otra vez (limitación conocida). Al abrir
   la app debe recuperarse sin holders duplicados ni puertos ocupados.
8. Doze/OEM: aplica la guía de batería (Sin restricciones + autoarranque del
   fabricante), apaga la pantalla 15+ minutos y comprueba desde el PC que el
   servidor sigue respondiendo y se puede emparejar.

## 5. Errores y robustez

- **Puerto ocupado**: en una terminal del guest ocupa el puerto antes de
  activar el servidor, por ejemplo:
  ```bash
  (python3 -m http.server 49374 --bind <ip-wifi> >/dev/null 2>&1 &)
  ```
  Activa el interruptor: la UI debe pasar a `Error` con
  `El puerto 49374 está ocupado por otro proceso` y reintentar con backoff.
  Mata el proceso (`pkill -f "http.server 49374"`) y espera: debe recuperarse
  a `Activo`.
- **Sin Wi-Fi al encender**: arranca en `En espera de Wi-Fi`; al conectar Wi-Fi
  pasa a `Activo`.
- **Desinstalar entorno** con el servidor activo: primero detiene el holder y
  luego borra el rootfs; no deben quedar procesos ni errores de archivos
  borrados.
- **Doble arranque / idempotencia**: pulsa «Comprobar» en el servicio o
  reinicia la app varias veces; debe haber un solo holder y un solo listener.

## 6. Seguridad y logs

```bash
adb logcat -d | grep -iE 'flatworm|opencode' | grep -iE 'password|auth/connect' || echo "sin secretos en logcat"
```

- No debe aparecer la contraseña del servicio ni enlaces `auth/connect` en
  logcat, notificación, commits ni UI (la contraseña solo vive en
  `SharedPreferences` privadas y en `service.json` del rootfs privado).
- El enlace de emparejamiento solo se muestra en la hoja del servicio, no se
  persiste ni se registra en logs.
- `adb shell run-as dev.flatworm.app.nightly cat shared_prefs/flatworm_prefs.xml`
  debe mostrar una contraseña de 64 hex aleatoria (`opencode_server_password`);
  no la compartas.
- Verifica en red que el móvil no expone 49374 por datos móviles/USB: solo por
  la IPv4 Wi-Fi.

## 7. CI y releases

- Workflow `Nightly`: push a rama `nightly`, `workflow_dispatch` y cron diario
  (`0 3 * * *` UTC). Debe quedar en verde, subir `flatworm-nightly-apk` y crear
  o actualizar la prerelease `nightly-YYYYMMDD` con `prerelease: true` y el
  APK `app-nightly-debug.apk`.
- Workflow `Android CI` (estable): sigue publicando `app-debug.apk` en releases
  `v*` sin cambios de comportamiento; el APK estable conserva
  `dev.flatworm.app`, etiqueta `Flatworm` y versión `0.1.6`.

## 8. Archivos (pestaña solo nightly: explorar, compartir y exportar)

Instala el APK nightly junto a la estable y abre un proyecto. En la barra de
sesiones debe aparecer el chip **Archivos** (en la estable **no** existe).
Entra en Archivos (empieza en `/root`) y comprueba:

- **Navegación:** se ven `.android`, `.config`, `.local`, `.ssh`, `projects`…;
  migas de pan pulsables y flecha de subir; `..` no sale del guest; `/proc`,
  `/sys` y `/dev` no aparecen en `/`; `Actualizar` relee tras crear algo desde
  la terminal; una carpeta vacía muestra «Carpeta vacía»; un enlace roto se
  muestra como «Enlace roto» sin romper la lista.
- **Symlinks:** crea en la terminal `ln -s /etc/hostname /root/enlace` y
  `ln -s ../etc/hosts /root/relativo`; ambos deben listarse como enlace y al
  abrirlos/compartirlos deben apuntar dentro del rootfs (nunca a `/etc` de
  Android).
- **Compartir archivo:** `⋯` → Compartir en un `.txt`/`.png` → selector de
  Android con apps compatibles; el receptor abre el contenido (no hace falta
  permiso de almacenamiento). Prueba también «Abrir con» tocando el archivo.
- **Compartir varios archivos:** pulsación larga → selecciona 2–3 archivos →
  Compartir → llegan como adjuntos múltiples (`ACTION_SEND_MULTIPLE`).
- **Compartir carpeta:** selecciona una carpeta (o proyecto entero, p. ej.
  `/root/projects/<proyecto>`) → Compartir → aparece «Preparando ZIP…» con
  progreso; al terminar se abre el selector con un `.zip`. Cancela a mitad y
  verifica que el ZIP parcial desaparece de `cacheDir/share`; compartir un
  proyecto grande debe seguir funcionando y luego podar la caché (24 h/200 MB).
- **ZIP y archivos grandes:** comprueba que el ZIP contiene la carpeta raíz,
  subcarpetas vacías y archivos ocultos, y que **no** incluye symlinks.
- **Guardar en el teléfono (SAF):**
  - un archivo → «Guardar en el teléfono» → elige Descargas → aparece el
    archivo;
  - una carpeta → elige una carpeta destino → se copia el árbol real (sin
    symlinks ni especiales);
  - varios elementos → se guarda un único ZIP;
  - cancela el selector → no debe quedar ningún diálogo de progreso colgado.
- **Crear / renombrar / eliminar:** `+` → Nueva carpeta / Nuevo archivo;
  renombrar con cambio solo de mayúsculas/minúsculas dentro de un proyecto
  (`File.txt` → `file.txt`) sin duplicar; eliminar pide confirmación y mueve a
  la papelera (no borra). Un symlink se elimina sin borrar su destino. Intentar
  renombrar/eliminar una carpeta directamente bajo `/root/projects` debe
  rechazarse con el aviso de que se gestiona desde Proyectos; dentro de ella sí
  se puede.
- **Papelera y Deshacer:** elimina un archivo o carpeta → aparece la barra
  «N elementos movidos a la papelera · Deshacer»; pulsa **Deshacer** y vuelve
  a su ruta original con contenido y symlinks intactos. Repite y espera ~10 s:
  la barra desaparece y el elemento sigue en `+ → Papelera`; restaura desde
  ahí. En la papelera comprueba origen/fecha, «Vaciar» con confirmación, y el
  caso de colisión: elimina `a.txt`, crea otro `a.txt`, intenta restaurar →
  error «Ya existe…» y el elemento permanece en la papelera. Verifica que los
  archivos de un proyecto en papelera se guardan en
  `externalFilesDir/.trash` (no aparecen en Proyectos) y que tras reiniciar la
  app la papelera persiste.
- **Raíces del rootfs protegidas:** en `/` los elementos del sistema (`etc`,
  `usr`, `bin`, `var`…) no ofrecen Renombrar/Eliminar y una selección para
  eliminar se rechaza con aviso. Dentro de `/etc` (p. ej. `hosts`) sí se puede
  renombrar/eliminar y va a la papelera.
- **Aviso de archivos sensibles:** comparte o guarda `/root/.ssh`, un `.env` o
  una carpeta que contenga `.env`/`.ssh`/`*.pem` → debe aparecer el diálogo
  «Archivos sensibles» con la lista; «Cancelar» no lanza selector/SAF y
  «Compartir/Guardar igualmente» continúa. Un `.env.example` o `README.md` no
  debe disparar el aviso. Un symlink dentro de una carpeta hacia un archivo
  sensible fuera no debe incluirse en el escaneo (se omite como en el ZIP).
- **Ciclo de vida:** rotación durante el diálogo de crear/renombrar o durante
  el ZIP; atrás en Archivos limpia selección → sube carpeta → vuelve al
  terminal (la sesión sigue viva); salir del terminal a Proyectos con un ZIP en
  curso lo cancela y limpia; desinstalar el entorno con Archivos abierto no
  deja trabajos pendientes.
- **Privacidad y manifiesto:**
  ```bash
  adb shell dumpsys package dev.flatworm.app.nightly | grep -i -A3 'dev.flatworm.app.nightly.files' || true
  adb shell dumpsys package dev.flatworm.app | grep -i 'dev.flatworm.app.files' && echo "ERROR: provider en estable"
  ```
  - El `FileProvider` nightly debe estar `exported=false` con
    `grantUriPermissions=true`; los grants son temporales de solo lectura.
  - No debe pedirse ningún permiso nuevo de almacenamiento (la app sigue sin
    `READ_EXTERNAL_STORAGE`/`WRITE_EXTERNAL_STORAGE`/`MANAGE_EXTERNAL_STORAGE`).
  - En logcat/notificación/UI no deben aparecer rutas internas innecesarias ni
    secretos; los archivos de `.ssh`/`auth.json` solo se comparten si el
    usuario los elige explícitamente.
  - La estable conserva exactamente su barra de sesiones sin chip Archivos y
    sin provider `dev.flatworm.app.files`.
