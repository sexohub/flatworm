# AGENTS.md — guía para agentes y mantenedores de Flatworm

> Punto de entrada obligatorio para cualquier agente de IA o persona que continúe el proyecto. Léelo entero antes de tocar código. Si cambias una invariante, cambia también este archivo y `docs/ARQUITECTURA.md` en el mismo commit.

## 0. En una frase

Flatworm es una app Android (Kotlin + Jetpack Compose) que ejecuta un Linux ligero (Alpine o Debian) en espacio de usuario con **proot** y ofrece una superficie dedicada de tres estados — **Setup → Proyectos → Terminal** — para trabajar con agentes de código CLI. Sin root, sin chat, sin backend.

- `applicationId` / `namespace`: `dev.flatworm.app` (estable) · `dev.flatworm.app.nightly` (flavor `nightly`, etiqueta `Flatworm Nightly`)
- `compileSdk = 36`, `targetSdk = 36`, `minSdk = 26`
- Gradle **8.14.3** · AGP **8.13.2** · Kotlin **2.2.21** · Compose BOM **2025.09.01** · JDK 17
- Versión actual: `0.1.6` (`versionCode = 7`); nightly = `0.1.6-nightly`. Historial de releases: `v0.1.0` (inicial), `v0.1.1` (auditoría), `v0.1.2` (icono + intento Alpine), `v0.1.3` (fix real de Alpine), `v0.1.4` (UX del terminal/OpenCode), `v0.1.5` (rediseño unslop de la GUI), `v0.1.6` (teclas extra estilo Kai Build). Canal **nightly** añadido tras v0.1.6 (flavor + OpenCode V2 + servidor LAN + emparejar/QR), aún sin tag estable nuevo.

## 1. Estado actual (handoff)

**Fecha:** 2026-12-29.

- **Repo git local** en `~/Documents/flatworm`, rama `main` (desarrollo del canal nightly en `feat/nightly`, integrado luego en `main` y en la rama `nightly`). Commits: `a811219` (código inicial 0.1.0), `755ec9a` (`AGENTS.md`), `9f8bdc1` y `8ab4100` (workflow CI + release), `bc35bda` (docs CI/release), commit de auditoría `v0.1.1`, `v0.1.6` y commits `feat(nightly)` (ver `git log`).
- **Repo GitHub:** <https://github.com/sexohub/flatworm> (público), remoto `origin` configurado, rama `main`, rama `nightly` y tags `v0.1.0`…`v0.1.6` publicados. Workflows: `.github/workflows/android.yml` (estable) y `.github/workflows/nightly.yml` (nightly). Detalles de publicación y de cómo subir cambios en §9.
- **CI y release:** `Android CI` en verde en `main` y en los tags `v0.1.0`…`v0.1.6`. `Nightly` en verde en la rama `nightly` (y cron diario / manual), con prerelease `nightly-YYYYMMDD` (`prerelease: true`) y APK `app-nightly-debug.apk`. Releases estables con APK debug (~13,5 MB): <https://github.com/sexohub/flatworm/releases> (`app-debug.apk`, descargable sin autenticación). Los jobs usan `gh release create/upload` con `GITHUB_TOKEN`.
- **Última auditoría (v0.1.1):** corregidos 9 fallos reales — (1) crear proyecto no abría su terminal por una carrera con la lista cacheada; (2) extracción/configuración del rootfs en el hilo principal (riesgo de ANR); (3) cerrar una sesión aún no inicializada podía hacer `Os.kill(0, SIGKILL)` y matar el proceso de la app; (4) el reaper podía cerrar sesiones al instante tras dejar una terminal abierta >1 h; (5) contador de sesiones obsoleto en la lista; (6) cancelar/fallar durante la fase de agentes dejaba el rootfs base válido en disco pero la UI decía «no instalado»; (7) renombrar solo mayúsculas/minúsculas fallaba en almacenamiento externo case-insensitive; (8) números de pestaña duplicados tras cerrar una pestaña intermedia; (9) fugas de entradas en `lastViewedAt`. Detalle en el mensaje del commit de auditoría.
- **Últimos cambios (v0.1.2 → v0.1.4):**
  - **Icono:** la imagen del gusano de plastilina que aportó el usuario se usa tal cual como icono adaptativo: `res/drawable-nodpi/ic_launcher_foreground.png` (864×864; la imagen recortada al cuadrado azul ocupa la zona visible de 72dp dentro del lienzo de 108dp, con las esquinas negras originales rellenas del azul de fondo) + `@color/ic_launcher_bg` (`#2F87A0`) como background. Sin capas generadas ni monochrome. `docs/icon/ic_launcher_512.png` es la vista 512 para tienda/README.
  - **Instalación Alpine fallaba en móvil real (causa real encontrada en v0.1.3):** `apk add` instalaba los 91 paquetes pero devolvía «1 error; 164 MiB in 91 packages». La v0.1.2 probó `--no-scripts` + `postConfigureAlpine()` sin éxito. La causa real es que el paquete `unzip` de Alpine trae un **hardlink** (`usr/bin/zipinfo` → `usr/bin/unzip`) y Android bloquea `link()` dentro del almacenamiento de la app; sin la extensión `--link2symlink` de proot, `apk` marca `unzip` como `broken_files`, cuenta 1 error y los reintentos con otros mirrors fallan igual. **Fix v0.1.3:** `Distro.ALPINE.prootArgs = ["--link2symlink"]` (igual que Debian, que además usa `-L`), y se revirtió `--no-scripts`/`postConfigureAlpine()` para que los scripts normales de apk se ejecuten. Se mantiene el panel de error con log visible y el detalle combinado stdout+stderr. Nuevo test `DistroTest` (ambas distros deben pasar `--link2symlink`).
  - **Pendiente de confirmar en dispositivo:** reintentar Alpine con v0.1.3.
  - **Teclas extra estilo Kai Build (v0.1.6):** fila de teclas con colores y dimensiones medidas de la captura de Kai Build: barra `#151515` con hairline superior `#242424`, teclas planas `#262626` de 38 dp de alto y 9 dp de radio (sin borde salvo estado activo), etiquetas monoespaciadas de 14 sp en `#D2D2D2`, padding horizontal 9 dp, separación 7 dp, separadores verticales de 1×20 dp en `#2E2E2E`; flechas `← ↑ ↓ →` dibujadas con Canvas (trazo grueso con cola, no chevrons), tecla de modo con `Icons.Outlined.Edit` (20 dp) y Enter en verde profundo `#184A1C` de 56×38 dp con flecha de retorno casi blanca dibujada en Canvas. Orden: `ctrl`, `esc`, `tab` │ `←`, `↑`, `↓`, `→` │ `alt`; fijos a la derecha lápiz y Enter. `ctrl`/`alt`/modo activos: fondo `#333333`, borde verde acento y texto verde. Auditoría de v0.1.5 sin errores funcionales nuevos (solo avisos de lint de estilo/versiones).
  - **Rediseño unslop de la GUI (v0.1.5):** solo la interfaz de la app (no el contenido del terminal, ni docs, ni backend). Skill instalada en `.opencode/skills/unslop` (Damir Sokolovsky, CC BY 4.0; ver su `LICENSE`). Dirección: mundo «ink», cromo callado y verde de terminal solo como acento. Rampa neutra: fondo `#0B0D14`, tarjetas `#11141C`, elevado `#1A1E28`, hairline blanco al 8 % (`Border`), texto `#EEF0F5` / `#A3A9B8` / `#8A91A2`, acento `#5BC98C`, semánticos `#D8A84A` / `#E5484D`. Botones primarios off-white con texto oscuro; selección con acento escaso (radio, checkbox, borde de chip activo). Sin etiquetas en MAYÚSCULAS con tracking, sin pills ni tags de colores (estado del servicio = punto + texto; «Recomendado» en texto secundario), sin círculos `>_` ni logo vectorial: `LogoGlyph` usa el icono real (`res/drawable-nodpi/ic_brand.png`, 192 px derivado de `docs/icon/ic_launcher_512.png`). `SetupScreen`, `ProjectsScreen`, barra de sesión/teclas de `TerminalScreen`, `ServiceSheet`, diálogos, `Common.kt`, `Theme.kt` y `LoadingScreen` (sin pulso) reescritos con la skill. El terminal (contenido OpenCode) no se tocó en este pase.
  - **UX del terminal / OpenCode (v0.1.4):** en móvil real OpenCode se veía diminuto y con sidebar de escritorio recortado. Causa: `TerminalView.setTextSize()`/`TerminalRenderer` interpretan el valor como **píxeles crudos** (aunque el javadoc diga dp); pasábamos 13 → ~4,7sp y ~80+ columnas. Ahora `ComposeTerminal.kt` trabaja en sp y convierte con `TypedValue.applyDimension(SP, sp, displayMetrics)`: 13sp por defecto (~48–53 columnas en un móvil de 411dp), zoom con pinza 9–22sp guardado en `rememberSaveable`. Además se sustituyó el header de dos filas (título + pestañas) por **una sola barra de sesión** al estilo Kai Build: atrás + chips redondeados de sesión (punto, nombre, ×) + menú `+`, ganando ~40dp de altura; la fila de teclas se reordenó como Kai (`ctrl`, `esc`, `tab`, separador, flechas, separador, `alt`; `Enter` verde y tecla de modo con icono de lápiz fijos a la derecha) con teclas de 34dp y etiquetas minúsculas. Con ~50 columnas OpenCode oculta el sidebar y usa su layout compacto centrado. Pendiente de confirmar visualmente en dispositivo.
- **Canal nightly + OpenCode V2 LAN (tras v0.1.6, cabecera actual):**
  - **Flavors:** `stable` (`dev.flatworm.app`, etiqueta `Flatworm`, `0.1.6`, `BuildConfig.NIGHTLY=false`) y `nightly` (`dev.flatworm.app.nightly`, etiqueta `Flatworm Nightly`, `0.1.6-nightly`, `BuildConfig.NIGHTLY=true`, `src/nightly/res/values/strings.xml`). Datos/rootfs/prefs/proyectos separados por `applicationIdSuffix ".nightly"`. La estable conserva OpenCode V1 (`opencode-ai`) y no ejecuta ni muestra nada del servidor.
  - **OpenCode V2 (nightly):** `AgentCatalog.catalog(nightly=true)` instala `npm install -g @opencode/cli@2` (con `curl -fsSL https://opencode.ai/v2/install | bash` de reserva) en Debian y Alpine, limpia restos V1 de `/root/.opencode/bin` y `/root/.local/bin`, y exige en el sondeo `opencode v2.x.y` (`requiredVersionRegex` → `probe.sh` emite `UNUSABLE` con «se requiere OpenCode V2 (2.x)» si ve V1). `requiresNode` detecta `npm install` tras un prefijo `rm -f …;`.
  - **Servidor LAN (solo nightly):** `opencode/OpenCodeDaemonManager` (ámbito Application, `AppContainer.openCodeDaemon`), `WifiNetworkObserver` (ConnectivityManager + LinkProperties, `TRANSPORT_WIFI`, `NetworkCallback`, sin ubicación), `ServerLocks` (WakeLock parcial + WifiLock solo en INICIANDO/ACTIVO), `OpenCodeServerLogic` (comandos/parseo puros, `remote false` siempre, sin `--remote`), `QrCodeEncoder` (ZXing core 3.5.3). Ajuste opt-in **«Servidor OpenCode al encender»** en `Prefs` (por defecto **false**). `BootReceiver` arranca el FGS si `bootAutostart` o el opt-in nightly; `FlatwormForegroundService` llama `onServiceStarted()/onServiceDestroyed()`, refleja estado + URL en la notificación y combina ambos estados. El holder proot (`bash -lc` con `opencode service start` + bucle centinela `/root/.flatworm/stop` + `opencode service stop`) se supervisa con `opencode api GET /api/info` y backoff 3/6/12/24/60 s; cambia de IP/pierde Wi-Fi/desactiva/desinstala limpiamente. «Emparejar dispositivo» ejecuta bajo demanda `opencode pair --url http://<ip>:49374`, parsea el enlace `http://<ip>:49374/auth/connect/<token>` y lo muestra con QR, copiar y regenerar; caduca en 5 min, un solo uso, solo en memoria. Nunca `pair --remote`/OpenTunnel. Contraseña hex de 64 chars persistida en prefs privadas, nunca en logs/UI.
  - **UI unslop:** `OpenCodeServerPanel` en la hoja de servicio (solo nightly): estado punto+texto, URL LAN, interruptor, «Emparejar dispositivo»/«Detener servidor», QR/tarjeta blanca, aviso de caducidad y nota de batería/seguridad. `FwPrimaryButton`/`FwSecondaryButton` compartidos. Sin pills ni mayúsculas con tracking.
  - **CI:** `.github/workflows/android.yml` adaptado a flavors (tests ambos + lint stable + APK estable `app-debug.apk`); `.github/workflows/nightly.yml` (cron `0 3 * * *` UTC + push rama `nightly` + manual): tests ambos + lint nightly + APK nightly + artefacto + prerelease `nightly-YYYYMMDD`.
  - **Spike real validado en host** (Alpine 3.22.5 bajo proot 5.5.0 estático + QEMU arm64 10.0.13 y x64 nativo): OpenCode v2.6.7 de `@opencode/cli` (build musl arm64/x64), `service set remote false/hostname/port/password`, holder con demonio escuchando solo en `<ip>:49374`, `api GET /api/info` OK, `pair --url` genera enlace+QR, centinela para limpio, puerto ocupado falla a los ~21 s con `FLATWORM_PORT_IN_USE`, `service status` da falso `stopped` bajo QEMU (por eso la salud usa `/api/info`), `SIGKILL` a proot deja huérfanos (por eso centinela + limpieza). Detalle en `docs/ARQUITECTURA.md` §14 y evidencia de comandos en el informe de la misión.
  - **Archivos (solo nightly, 2026-12-29, auditado):** pestaña **«Archivos»** en la barra de sesiones del terminal (`FilesUi.open`, sub-modo de `Screen.Terminal`), `GuestFileSystem` (acceso directo al rootfs/projects/tmp con resolución de symlinks en espacio guest y rutas protegidas), `SharePlanner`/`FileMimeTypes`/`ShareCache`/`FolderZipper` puros, `ShareIntents` (FileProvider `ACTION_SEND`/`ACTION_SEND_MULTIPLE`/`ACTION_VIEW`) y `SafExporter` (SAF: documento, árbol o ZIP). Compartir archivos sueltos es cero copias; carpetas y selecciones mixtas se empaquetan en ZIP en `cacheDir/share` con progreso/cancelación y poda (24 h / 200 MB); «Guardar en el teléfono» usa `ACTION_CREATE_DOCUMENT` o `ACTION_OPEN_DOCUMENT_TREE`; crear/renombrar/eliminar con confirmación y protección de montajes/carpetas de proyecto. `src/nightly/AndroidManifest.xml` + `src/nightly/res/xml/file_paths.xml` declaran el `FileProvider` solo en nightly; sin permisos nuevos y sin cambios en estable. 27 tests JVM nuevos (73 por flavor). Auditoría posterior corrigió: bypass de rutas protegidas mediante symlink alias (la protección se evalúa sobre la ruta guest resuelta), filas obsoletas al cambiar de carpeta (se vacían las entradas al navegar), choosers/exportaciones que podían dispararse tras cerrar Archivos (se cancelan los jobs y se comprueba `files.open`) y nombres con espacios en ZIP (sin `trim`); también se evita mostrar «Abrir con» en archivos especiales. **Protección de datos (2027-01-01):** `TrashStore` mueve lo eliminado a papelera (`filesDir/linux/trash` para rootfs/tmp y `externalFilesDir/.trash` para proyectos) con barra **Deshacer** (10 s), vista **Papelera** (`+ → Papelera`: restaurar/vaciar), detección de colisiones al restaurar y poda de 7 días/500 MB; los **hijos directos de `/` del rootfs** (`/etc`, `/usr`, `/bin`, …) no se pueden renombrar/eliminar desde Archivos (sí su contenido, con papelera); `SensitivePaths` avisa antes de compartir/guardar si la selección o el árbol de una carpeta contiene credenciales/claves (`.ssh`, `.env`, `*.pem`, `auth.json`, `service.json`, `.config/opencode`, …), escaneando sin seguir symlinks y pidiendo confirmación explícita. 38 tests JVM nuevos (84 por flavor: 82 siempre + 2 opt-in). CI Nightly en verde para `1f5b39e` y `74b9490`; el commit de papelera/raíces/sensibles se valida en CI al subirlo. Pendiente de probar en dispositivo la checklist §8 de `docs/PRUEBA-MANUAL-NIGHTLY.md`.
- **Última verificación local:**
  - Previa a Archivos: `./gradlew clean testDebugUnitTest assembleDebug lintDebug` → `BUILD SUCCESSFUL` (los alias ejecutan tests/lint de ambos flavors; `assembleDebug` de AGP compila stable + nightly); 46 tests JVM por flavor (44 se ejecutan siempre, 2 `RealRootfsExtractionCheck` opt-in se saltan sin tarballs), 0 fallos; `lintStableDebug` y `lintNightlyDebug` con 0 errores (40 warnings de versiones/KTX/justificados).
  - **Archivos (auditoría 2027-01-01, papelera/raíces/sensibles):** 38 tests JVM nuevos (puros: `GuestPathTest`, `GuestFileSystemTest`, `FolderZipperTest`, `FileSharingTest`, `TrashStoreTest`, `SensitivePathsTest`) compilados y ejecutados en host con `kotlinc` 2.2.21 + JUnit 4 → **38/38**; la suite queda en **84 tests por flavor** (82 se ejecutan siempre + 2 opt-in). Los commits `1f5b39e` y `74b9490` pasaron CI Nightly en verde (tests stable+nightly, lint nightly, APK y prerelease); el commit actual se valida en CI al subirlo.
  - APKs debug ≈ **13,5 MB**: `app/build/outputs/apk/stable/debug/app-stable-debug.apk` y `app/build/outputs/apk/nightly/debug/app-nightly-debug.apk`.
  - **Pendiente de confirmar en dispositivo real** todo lo Android de nightly (red/locks/BOOT_COMPLETED/notificación/QR+emparejamiento/Doze y ahora Archivos: FileProvider/selector/ZIP/SAF/rotación): checklists en `docs/PRUEBA-MANUAL-NIGHTLY.md` (§1–7 servidor, §8 Archivos).
- **Validado fuera de un Android real:**
  - `TarExtractor` extrae correctamente `alpine-minirootfs-3.22.5-aarch64.tar.gz` y Debian bookworm arm64 de Linux Containers (checks opt-in en verde).
  - Simulación en host x86_64 con proot estático sobre rootfs x86_64:
    - `apk add --no-cache` con la lista exacta de paquetes de Alpine 3.22.5 → OK (75 paquetes).
    - `apt-get update && apt-get install` con la lista exacta de Debian bookworm → OK.
    - Perfil de PATH de login (`/etc/profile.d/10-flatworm-path.sh` + `.bash_profile`) → los binarios de agentes aparecen aunque `/etc/profile` reconstruya `PATH`.
    - `fw_probe` → detecta `OK`, `UNUSABLE` y `MISSING`, enlaza la versión de Claude desde `~/.local/share/claude/versions/…` y devuelve la versión.
- **NO verificado todavía:** ejecución del APK en un dispositivo físico o emulador Android (ver §8, prioridad 0). Todo lo que dependa de proot Android, PTY de Termux en dispositivo, `BOOT_COMPLETED` real y permisos de Android 13–16 debe probarse allí.

## 2. Orden de lectura recomendado

1. `README.md` — qué hace y cómo se compila.
2. `docs/ARQUITECTURA.md` — diseño completo, flujos y limitaciones.
3. `app/src/main/java/dev/flatworm/app/ui/FlatwormUiState.kt` y `FlatwormViewModel.kt` — la máquina de estados y todas las acciones.
4. `core/AppContainer.kt` — grafo de dependencias (DI manual).
5. `linux/EnvironmentManager.kt` → `RootfsInstaller.kt` → `ProotLauncher.kt` → `GuestBootstrap.kt` → `TarExtractor.kt` → `RootfsDownloader.kt`.
6. `agents/AgentCatalog.kt` y `AgentManager.kt`.
7. `terminal/TerminalSessionManager.kt`, `ComposeTerminal.kt`, `TerminalKeys.kt`.
8. `service/BootReceiver.kt`, `FlatwormForegroundService.kt`, `ServiceStatusRepository.kt`, `Notifications.kt`, `BatteryHelper.kt`.
9. `projects/ProjectStore.kt`.
10. Scripts del guest: `app/src/main/assets/guest/**`.
11. Archivos (solo nightly): `files/GuestPath.kt` → `files/GuestFileSystem.kt` → `files/FileSharing.kt` / `FolderZipper.kt` (puros) → `files/ShareIntents.kt` / `SafExporter.kt` → `ui/files/FilesPane.kt` + `FlatwormViewModel` (sección Files) + `src/nightly/AndroidManifest.xml` y `res/xml/file_paths.xml`.

## 3. Comandos

```bash
# Entorno de esta máquina (fuera de CI):
export JAVA_HOME="$HOME/.local/jdk17"
export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME="$HOME/Android/Sdk"      # local.properties lo fija en $HOME/Android/Sdk (no se commitea)

cd ~/Documents/flatworm

./gradlew testDebugUnitTest             # alias: tests JVM de stable + nightly (46 por flavor)
./gradlew assembleDebug                 # AGP: compila AMBOS APKs debug (stable + nightly)
./gradlew lintDebug                     # alias: lint de stable + nightly (debe quedar sin errores)
./gradlew clean testDebugUnitTest assembleDebug lintDebug   # verificación completa
./gradlew assembleStableDebug           # solo estable → apk/stable/debug/app-stable-debug.apk
./gradlew assembleNightlyDebug          # solo nightly → apk/nightly/debug/app-nightly-debug.apk
./gradlew testStableDebugUnitTest testNightlyDebugUnitTest
./gradlew lintStableDebug lintNightlyDebug
./gradlew installNightlyDebug           # instalar nightly en dispositivo/emulador por adb
adb install -r app/build/outputs/apk/nightly/debug/app-nightly-debug.apk
adb install -r app/build/outputs/apk/stable/debug/app-stable-debug.apk
```

- Los comandos históricos (`testDebugUnitTest`, `assembleDebug`, `lintDebug`) siguen funcionando tras añadir los flavors: `testDebugUnitTest`/`lintDebug` son alias declarados en `app/build.gradle.kts` y `assembleDebug` es la tarea agregada de AGP. Si el daemon de Gradle muere por memoria en esta máquina al compilar ambos flavors en paralelo, ejecuta `./gradlew --stop` y repite (o `--no-daemon`/`--max-workers=2`); en CI no ocurre.

- **SDK/NDK:** `platforms;android-36`, `build-tools;35.0.0`, `platform-tools`. Para recompilar `libtermux.so` hace falta el NDK r29 (`ndk;29.0.14206865`), ya instalado en esta máquina en `$ANDROID_HOME/ndk/29.0.14206865`.
- **Tests con rootfs reales (opt-in):**

```bash
FLATWORM_TEST_ALPINE_TARBALL=/tmp/flatworm-rootfs/alpine.tar.gz \
FLATWORM_TEST_DEBIAN_TARBALL=/tmp/flatworm-rootfs/debian.tar.xz \
./gradlew --no-daemon testStableDebugUnitTest testNightlyDebugUnitTest --tests "*RealRootfsExtractionCheck*" --rerun-tasks
```

Los tarballs usados en la validación (no están en el repo; se descargan en segundos/minutos):

```bash
mkdir -p /tmp/flatworm-rootfs && cd /tmp/flatworm-rootfs
wget -O alpine.tar.gz https://dl-cdn.alpinelinux.org/alpine/v3.22/releases/aarch64/alpine-minirootfs-3.22.5-aarch64.tar.gz
# La fecha del path LXC cambia cada día: sácala de https://images.linuxcontainers.org/meta/1.0/index-user
wget -O debian.tar.xz https://images.linuxcontainers.org/images/debian/bookworm/arm64/default/<AAAAAMMDD_HH:MM>/rootfs.tar.xz
```

- **Regenerar binarios de proot:** `./scripts/fetch-proot.sh` (descarga el release fijado, verifica SHA-256 y escribe `app/src/main/jniLibs/<abi>/libproot*.so`).
- **Logs en dispositivo:** `adb logcat | grep -Ei "flatworm|proot|termux|TerminalView"`.
- **Inspeccionar el entorno en dispositivo:**
  - estable: `adb shell run-as dev.flatworm.app ls -la files/linux files/linux/rootfs/root`
  - nightly: `adb shell run-as dev.flatworm.app.nightly ls -la files/linux files/linux/rootfs/root`
- **Nightly en dispositivo:** sigue la checklist [`docs/PRUEBA-MANUAL-NIGHTLY.md`](docs/PRUEBA-MANUAL-NIGHTLY.md) (instalación junto a estable, OpenCode V2, servidor al encender, emparejar/QR, reinicio, Wi-Fi/IP, locks, errores).

## 4. Invariantes que NO se deben romper

| # | Invariante | Por qué | Dónde vive |
| --- | --- | --- | --- |
| 1 | **Una sola pantalla con 3 estados** (`Screen.Loading/Setup/Projects/Terminal`), sin librería de navegación ni chat. En nightly, `Terminal` incluye además el sub-modo **Archivos** (chip fijo en la barra de sesiones), que no añade un cuarto estado. | Es el producto: superficie dedicada, no un chat genérico. | `ui/FlatwormUiState.kt`, `FlatwormRoot.kt`, `FlatwormViewModel.kt`, `ui/terminal/TerminalScreen.kt`, `ui/files/FilesPane.kt` |
| 2 | **El sondeo en vivo es la única verdad** para «agente instalado» y «entorno listo». Nunca confiar en el código de salida de un instalador ni en archivos de estado. | Installers que devuelven 0 sin dejar binario; binarios glibc que existen pero no corren en Alpine; `/etc/profile` pisa `PATH`. | `agents/AgentManager.kt`, `assets/guest/.../probe.sh`, `linux/EnvironmentManager.kt:checkHealth` |
| 3 | **proot y su loader son `lib*.so` en `jniLibs`** (`useLegacyPackaging=true`, `extractNativeLibs=true`) y se lanzan desde `nativeLibraryDir` con `PROOT_LOADER`. | W^X de Android 10+: `execve()` sobre archivos de datos de la app está bloqueado con `targetSdk >= 29`. | `app/build.gradle.kts`, `linux/RootfsPaths.kt`, `ProotLauncher.kt` |
| 4 | **`/root` vive en el rootfs privado**; solo `projectsDir` se monta en `/root/projects` (además de `/dev`, `/proc`, `/sys`, `/tmp`). | Los binarios de agentes deben quedar en almacenamiento ejecutable; el almacenamiento externo es `noexec` y está expuesto a MTP. | `linux/RootfsPaths.kt`, `ProotLauncher.oneShotCommand` |
| 5 | **Alpine queda fijado en 3.22.x** (constantes `ALPINE_VERSION`/`ALPINE_BRANCH`) y **ambas distros pasan `--link2symlink` a proot** (Debian además `-L`). | Alpine ≥ 3.23 trae apk-tools 3, que usa `execveat()` de forma incompatible con proot. Android bloquea `link()` en almacenamiento de la app: sin `--link2symlink`, el hardlink `zipinfo→unzip` del paquete `unzip` hace fallar `apk add` con «1 error» y `dpkg` falla igual. | `linux/Distro.kt`, `linux/RootfsInstaller.kt` |
| 6 | **Debian sale del índice LXC** (`images.linuxcontainers.org`), release `bookworm`. En `x86` (32 bits) no hay Debian: solo Alpine. | Es la fuente que funciona con proot y trae imágenes por arquitectura; no inventar URLs. | `RootfsInstaller.debianUrls`, `linux/DeviceArch.kt`, `linux/Distro.kt` |
| 7 | **PATH en tres capas:** entorno de proot (`GUEST_PATH`, `NPM_CONFIG_PREFIX=/usr/local`), perfil de login (`profile.d` + `.bash_profile` + bloque `# >>> flatworm >>>` en `.profile`/`.bashrc`) y enlaces en `/root/.local/bin`; los agentes se lanzan por **ruta absoluta resuelta**. | Los instaladores oficiales escriben en `~/.local/bin`, `~/.opencode/bin`, `~/.grok/bin`; `bash -l` reconstruye `PATH`. | `ProotLauncher.GUEST_PATH`, `linux/GuestBootstrap.kt`, `assets/guest/etc/profile.d/10-flatworm-path.sh`, `AgentManager.linkIntoLocalBin`, `TerminalLaunch.Agent` |
| 8 | **`TarExtractor` nunca escribe fuera del destino ni sigue symlinks**; todo borrado usa `deleteTreeNoFollow`. | Rootfs y proyectos pueden contener symlinks; un `bin -> /usr/bin` o un enlace de un agente al rootfs no deben escapar ni borrar de más. | `linux/TarExtractor.kt`, `util/FileOps.kt` |
| 9 | **AAR de Termux vendorizadas en `app/libs/`**, con `libtermux.so` recompilado con NDK r29 (segmentos LOAD de 64 bits alineados a 16 KB). No volver a depender del AAR de JitPack tal cual (usa 4 KB). | El original rompe en dispositivos Android 15+ con páginas de 16 KB; vendorizarlo también elimina la dependencia de JitPack en CI. | `app/libs/*.aar`, `app/build.gradle.kts`, `THIRD_PARTY_NOTICES.md` |
| 10 | **Foreground service de tipo `specialUse`** con `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" …>`, permisos `FOREGROUND_SERVICE_SPECIAL_USE` y `POST_NOTIFICATIONS`; `startForeground` en los primeros 5 s (también con intent nulo de `START_STICKY`). No usar `dataSync`. | Android 15 prohíbe lanzar `dataSync` (y otros) desde `BOOT_COMPLETED`; Android 14+ exige tipo y permiso. | `AndroidManifest.xml`, `service/FlatwormForegroundService.kt` |
| 11 | **Sesiones PTY en ámbito de Application**: volver atrás no las mata, cerrar pestaña con proceso vivo confirma, rotar no las destruye, renombrar/eliminar/desinstalar las cierran antes, el reaper solo actúa tras 1 h sin abrir el proyecto. | Evitar procesos huérfanos y pérdida de trabajo; el estado de UI no debe poseer procesos. | `terminal/TerminalSessionManager.kt`, `core/AppContainer.kt`, `ui/FlatwormViewModel.kt` |
| 12 | **Sin secretos ni artefactos en git** (`local.properties`, `*.jks`, `*.keystore`, `app/build/`, `*.apk` están ignorados). `allowBackup=false` + reglas de extracción vacías. | El rootfs contiene credenciales de agentes (p. ej. `~/.local/share/opencode/auth.json`). | `.gitignore`, `AndroidManifest.xml`, `res/xml/data_extraction_rules.xml` |
| 13 | **La UI y la documentación están en español**; el código (clases, funciones, paquetes) en inglés. | Consistencia del proyecto. | Todo el repo |
| 14 | **La estable no cambia de comportamiento con el canal nightly.** `stable` conserva `dev.flatworm.app`, etiqueta `Flatworm`, OpenCode V1 y no muestra/ejecuta el servidor; todo lo nuevo va tras el flavor `nightly` (`BuildConfig.NIGHTLY`, `applicationIdSuffix ".nightly"`, `src/nightly`). | El nightly es opt-in para probar OpenCode V2 sin arriesgar la release estable; ambos APKs conviven con datos/rootfs/prefs/proyectos separados. | `app/build.gradle.kts`, `src/nightly/**`, `AgentCatalog`, `ServiceSheet`, `BootReceiver`, `FlatwormForegroundService`, `FlatwormViewModel` |
| 15 | **En nightly, OpenCode es V2 y el sondeo exige `opencode v2.x.y`.** Nunca dar por bueno un binario V1 (`1.19.6`) ni volver a `opencode-ai` en nightly; los instaladores V2 limpian restos V1 de `/root/.opencode/bin` y `/root/.local/bin`. | `opencode pair` y el servicio web solo existen en V2; un V1 en PATH sombrearía al V2. | `AgentCatalog.openCodeSpec(nightly)`, `AgentManager.buildProbeScript`, `assets/guest/usr/local/lib/flatworm/probe.sh` |
| 16 | **Servidor OpenCode solo LAN, opt-in y por defecto apagado.** Escucha solo en la IPv4 Wi-Fi (`hostname <ip>`, puerto 49374, `remote false` siempre); prohibido `opencode pair --remote`/OpenTunnel. Contraseña aleatoria de 64 hex persistida solo en prefs privadas + `service.json` del rootfs; nunca en logs/UI/commits; el enlace de pair es de un solo uso, 5 min, solo en memoria y bajo demanda. | El hito no expone nada a Internet ni a datos móviles; el opt-in evita batería/red inesperadas y el secreto no debe filtrarse. | `OpenCodeDaemonManager`, `OpenCodeServerLogic`, `Prefs`, `server/WifiNetworkObserver`, `docs/PRUEBA-MANUAL-NIGHTLY.md` |
| 17 | **El holder proot del servidor es de larga duración y se para con centinela + limpieza idempotente.** Un one-shot con `--kill-on-exit` mata el demonio; `SIGKILL` a proot deja huérfanos. Al cambiar IP/perder Wi-Fi/desactivar/destruir FGS/desinstalar: escribir `/root/.flatworm/stop`, esperar salida, si no `destroyForcibly()` + script de limpieza (`opencode service stop` + kill del holder por marca `FLATWORM_OPENCODE_HOLDER`). Salud = `opencode api GET /api/info` (no `service status`, que bajo QEMU miente). Locks (WakeLock parcial + WifiLock) solo en INICIANDO/ACTIVO. | Evita procesos huérfanos, puertos ocupados y drenaje de batería; `/api/info` es la única verdad viva del servidor. | `OpenCodeDaemonManager`, `OpenCodeServerLogic`, `ProotLauncher.startLongRunning`, `ServerLocks` |
| 18 | **Archivos es solo nightly y nunca sale del guest ni concede permisos permanentes.** `GuestFileSystem` resuelve symlinks en espacio guest (absolutos re-enraizados al rootfs, `..` limitado a `/`, 40 saltos máximo), bloquea `/proc`, `/sys`, `/dev`, protege `/`, `/root`, `/root/projects`, `/tmp`, los hijos directos de `/` (raíces del rootfs) y las carpetas de proyecto directamente bajo `/root/projects` (evaluado sobre la ruta guest resuelta, no solo la lógica, para que un alias symlink no lo salte). Los borrados de Archivos mueven a una papelera privada (`TrashStore`: `filesDir/linux/trash` y `externalFilesDir/.trash`, Deshacer/restaurar, poda 7 días/500 MB); `deleteTreeNoFollow` se usa para el borrado definitivo (vaciar/purgar) y para enlaces sin seguir su destino. Compartir/guardar pide confirmación si `SensitivePaths` detecta credenciales o claves en la selección o en el árbol de una carpeta (heurística sin seguir symlinks). Compartir usa `FileProvider` (`src/nightly/AndroidManifest.xml`, `${applicationId}.files`, `exported=false`) con grants temporales de solo lectura; las carpetas se empaquetan como ZIP en `cacheDir/share` (symlinks y especiales omitidos, poda por edad/tamaño); «Guardar en el teléfono» usa SAF. Sin permisos nuevos de almacenamiento; la estable no tiene chip Archivos ni provider. | El rootfs contiene credenciales y binarios; un `..` o symlink que escapara al almacenamiento Android, o un provider exportado, filtraría archivos o rompería el aislamiento. Android no comparte carpetas por el selector: el ZIP es la única vía universal. | `files/GuestPath.kt`, `files/GuestFileSystem.kt`, `files/FolderZipper.kt`, `files/FileSharing.kt`, `files/ShareIntents.kt`, `files/SafExporter.kt`, `src/nightly/AndroidManifest.xml`, `src/nightly/res/xml/file_paths.xml`, `ui/files/FilesPane.kt` |

## 5. Recetas de mantenimiento

### 5.1 Añadir un agente al catálogo

No hace falta tocar la UI: `SetupScreen`, `ProjectsScreen` y el menú `+` de la terminal se generan desde `AgentCatalog.all`.

1. Añade un `AgentSpec` en `agents/AgentCatalog.kt`:
   - `id` estable (kebab-case), `title`, `tagline`, `binary`, `fallbackPaths` (rutas absolutas del guest), `debianInstallers` y `alpineInstallers` en orden de preferencia, `usesNpm`.
   - Opcional: `requiredVersionRegex` + `requiredVersionHint` para que `fw_probe` rechace versiones no admitidas (así exige OpenCode V2 `^opencode v2\.[0-9]+\.[0-9]+`; `AgentManager.buildProbeScript` lo pasa en un subshell).
   - Si una distro no lo soporta, deja su lista vacía (se desactiva en Setup y se marca «Solo Debian»).
2. Si necesita una ubicación o lógica de descubrimiento especial (como Claude y sus versiones), añádela en `assets/guest/usr/local/lib/flatworm/probe.sh` y en `ProotLauncher.GUEST_PATH` / `10-flatworm-path.sh` si instala en un directorio nuevo.
3. Si el binario no se llama como el paquete npm, verifica el campo `bin` en el registro npm (`https://registry.npmjs.org/<paquete>`).
4. Añade un caso a `AgentManagerParseTest` si cambia el formato del probe (no suele hacer falta).
5. Actualiza la tabla de agentes en `README.md` y `docs/ARQUITECTURA.md` §6.4.

### 5.2 Actualizar Alpine

1. Verifica que la nueva release siga usando **apk-tools 2.x** (`apk --version` dentro del rootfs o mirando el paquete `apk-tools` en `APKINDEX`). Si es 3.x, **no actualices**: `execveat` rompe proot (ver invariante 5). Si alguna vez se migra, hay que validar antes `apk add` bajo proot en dispositivo.
2. Cambia `ALPINE_VERSION` y `ALPINE_BRANCH` en `RootfsInstaller.kt`.
3. Comprueba que cada paquete de `Distro.ALPINE.basePackages` existe en `main` o `community` para las 4 arquitecturas (`aarch64`, `armv7`, `x86_64`, `x86`). Ejemplo rápido:

```bash
python3 - <<'PY'
import urllib.request, tarfile, io, re
for arch in ["aarch64","armv7","x86_64","x86"]:
    names=set()
    for repo in ["main","community"]:
        url=f"https://dl-cdn.alpinelinux.org/alpine/v3.22/{repo}/{arch}/APKINDEX.tar.gz"
        idx=tarfile.open(fileobj=io.BytesIO(urllib.request.urlopen(url).read()), mode="r:gz").extractfile("APKINDEX").read().decode()
        names |= set(re.findall(r"^P:(.+)$", idx, re.M))
    print(arch, len(names))
PY
```

   (Ojo: paquetes virtuales como `openssh-client` no aparecen en `P:`; usa el paquete real, p. ej. `openssh-client-default`.)
4. Verifica las URLs nuevas con `HEAD` (`https://dl-cdn.alpinelinux.org/alpine/<branch>/releases/<arch>/alpine-minirootfs-<ver>-<arch>.tar.gz`).
5. Ejecuta `testDebugUnitTest assembleDebug`, actualiza documentación y, si puedes, valida en dispositivo.

### 5.3 Actualizar Debian

1. Cambia `DEBIAN_RELEASE` en `RootfsInstaller.kt`.
2. Comprueba en `https://images.linuxcontainers.org/meta/1.0/index-user` que existen líneas `debian;<release>;<arch>;default;…` para `arm64`, `armhf` y `amd64`; si falta alguna, ajusta `DeviceAbi.debianArch` a `null` para esa ABI y dilo en la UI.
3. Verifica los paquetes de `Distro.DEBIAN.basePackages` en `https://deb.debian.org/debian/dists/<release>/main/binary-arm64/Packages.xz`.
4. Revisa que sigan teniendo sentido `99flatworm-nosandbox` (`APT::Sandbox::User "root"`) y `force-unsafe-io`; y que siga haciendo falta `-L` además de `--link2symlink` en `Distro.DEBIAN.prootArgs`.
5. Actualiza el nombre visible en `Distro.DEBIAN` (`displayName`) y la documentación.

### 5.4 Actualizar proot

1. Elige un release nuevo de <https://github.com/ahmed-alnassif/proot/releases> (builds de `termux/proot` con talloc estático).
2. Edita `RELEASE` y los SHA-256 en `scripts/fetch-proot.sh`; ejecuta `./scripts/fetch-proot.sh` y confirma que los 4 ZIP pasan la verificación.
3. Comprueba que los binarios siguen siendo válidos para la app:
   - cadenas presentes: `--kill-on-exit`, `--link2symlink`, `PROOT_LOADER`, `PROOT_LOADER_32`;
   - `NEEDED` de 64 bits solo `libc.so`/`libdl.so` (sin `libtalloc.so`), y `PT_LOAD p_align = 16384` en `arm64-v8a`/`x86_64`;
   - opción `-L` disponible (se usa en Debian; históricamente soportada por el fork de Termux).
4. Actualiza la tabla de `docs/ARQUITECTURA.md` §5.1 y `THIRD_PARTY_NOTICES.md` con el release nuevo.
5. `./gradlew testDebugUnitTest assembleDebug`; si es posible, prueba en dispositivo.

### 5.5 Actualizar las librerías de terminal (Termux)

Los AAR actuales son `v0.118.3`. Si actualizas:

1. Descarga de JitPack `terminal-view` y `terminal-emulator` de la versión `vX.Y.Z` (URLs `https://jitpack.io/com/github/Termux/Termux-app/<módulo>/<tag>/<módulo>-<tag>.aar`).
2. Descarga `terminal-emulator/src/main/jni/termux.c` del tag equivalente en `https://github.com/termux/termux-app`.
3. Compila `libtermux.so` con NDK r29 (esto es lo que da la alineación de 16 KB y evita el fallo en Android 15+):

```bash
NDK=$ANDROID_HOME/ndk/29.0.14206865/toolchains/llvm/prebuilt/linux-x86_64/bin
$NDK/aarch64-linux-android26-clang -shared -fPIC -O2 -Wl,-z,max-page-size=16384 -o arm64-v8a.so termux.c -llog
$NDK/x86_64-linux-android26-clang  -shared -fPIC -O2 -Wl,-z,max-page-size=16384 -o x86_64.so termux.c -llog
$NDK/armv7a-linux-androideabi26-clang -shared -fPIC -O2 -o armeabi-v7a.so termux.c -llog
$NDK/i686-linux-android26-clang    -shared -fPIC -O2 -o x86.so termux.c -llog
```

4. Reempaqueta solo el AAR de `terminal-emulator` sustituyendo `jni/<abi>/libtermux.so` por los compilados (deja `terminal-view` tal cual), añade los archivos como `app/libs/terminal-view-vX.Y.Z.aar` y `app/libs/terminal-emulator-vX.Y.Z.aar`, borra los antiguos y actualiza `implementation(files(...))` en `app/build.gradle.kts`.
5. Comprueba que la API usada sigue existiendo (`TerminalSession`, `TerminalSessionClient`, `TerminalView`, `TerminalViewClient`): `./gradlew :app:compileDebugKotlin`.
6. `./gradlew lintDebug` no debe avisar de `Aligned16KB`; actualiza `THIRD_PARTY_NOTICES.md`, `docs/ARQUITECTURA.md` §8.1 y README.

### 5.6 Cambiar UI o añadir una acción

1. Si hay estado nuevo, añádelo a `FlatwormUiState` (data class inmutable) y a `FlatwormUiState.kt` primero.
2. La lógica va en `FlatwormViewModel` (nunca en el composable); las operaciones de disco/proot siempre en `withContext(Dispatchers.IO)` o vía `EnvironmentManager`/`ProjectStore`.
3. Los composables solo leen `state` y llaman a `vm.*`. Mantén el lenguaje visual: fondo `ConsoleBg`, paneles `Surface1` con borde `Border`, acento `Phosphor`, avisos `Amber`, errores `Danger`, textos monoespaciados para consola.
4. Los diálogos se modelan con campos en el estado (`createDialog`, `renameTarget`, `deleteTarget`, `closeTabTarget`, `uninstallConfirm`) para sobrevivir a rotaciones.
5. No introduzcas una librería de navegación: `Screen` es la máquina de estados.

### 5.7 Actualizar Gradle / AGP / Kotlin / Compose

- versiones en `gradle/libs.versions.toml`; wrapper en `gradle/wrapper/gradle-wrapper.properties`.
- **Cuidado:** las versiones de 2026 de Compose/AGP (p. ej. Compose 1.13+, AGP 9.x, compileSdk 37) exigen `compileSdk 37.1` y JDK 21. Este proyecto se mantiene deliberadamente en **AGP 8.13.2 / compileSdk 36 / JDK 17** mientras el SDK instalado sea 36. Si se migra, hay que actualizar `compileSdk`, `buildToolsVersion`, el workflow (`platforms;android-37…`), JDK y el NDK, y volver a validar todo.
- Tras cambiar versiones: `./gradlew clean testDebugUnitTest assembleDebug lintDebug` y revisar que no aparezcan avisos nuevos de `Aligned16KB`, `NewApi` (minSdk 26) ni errores de manifiesto.

### 5.8 Cambiar paquetes base o el bootstrap del rootfs

- Listas de paquetes → `linux/Distro.kt` (`basePackages`) o `Node.js` on-demand en `AgentManager.ensureNodeSnippet`.
- Ficheros de configuración post-extracción (DNS, apt, apk, puntos de montaje) → `RootfsInstaller.configure()`.
- Perfil de PATH, probe, `.bash_profile` → `linux/GuestBootstrap.kt` y `app/src/main/assets/guest/**` (si cambias el asset, se copia solo al extraer y en cada `ensure()`; no hace falta cambiar Kotlin).
- Reejecuta la simulación con proot en host si tocas listas de paquetes (ver §8) y actualiza `docs/ARQUITECTURA.md` §5.4.
- **Alpine necesita `--link2symlink` en proot:** Android bloquea `link()` en el almacenamiento de la app. Cualquier paquete con hardlinks (p. ej. `unzip` → `zipinfo`) falla al instalarse sin esa extensión y `apk` devuelve «1 error». No la quites de `Distro.ALPINE.prootArgs`. Al añadir paquetes base nuevos, comprueba que no rompan la instalación en dispositivo; ampliar `DistroTest` si tocas los flags.

### 5.9 Mantener el canal nightly y el servidor OpenCode LAN

1. **Lógica pura primero** en `opencode/OpenCodeServerLogic.kt`: comandos (`buildConfigureScript`, `buildHolderScript`, `buildCleanupScript`, `buildHealthCheckScript`, `buildPairScript`), validación IPv4 (`isValidIpv4`, `isBindableWifiIpv4`, `selectWifiIpv4`), parseo (`PairLinkParser`, `parseApiInfo`), `planServerAction`, `serverBackoffMs`, `OpenCodeV2.isV2`, `generatePassword`. Cualquier cambio ahí debe ir con tests en `OpenCodeServerLogicTest` (y `AgentCatalogNightlyTest` si toca catálogo/sondeo).
2. **Nunca** añadir `--remote`, OpenTunnel ni `remote true`; `buildConfigureScript` debe escribir `service set remote false` antes que el resto y el enlace de pair debe ser local (`http://<ip>:49374/auth/connect/<token>`). La contraseña no se loguea ni se muestra; usar `redactSecret` en errores y no persistir el enlace de pair.
3. **Holder y ciclo de vida:** el holder es `bash -lc` de larga duración con centinela `/root/.flatworm/stop`; cualquier parada debe usar `stopHolderInternal` (centinela → espera → `destroyForcibly` + script de limpieza) y liberar locks. La salud se comprueba con `opencode api GET /api/info` (no `service status`). No ejecutar `opencode service set …` con el servicio activo (lo detiene); reconfigurar solo con holder parado.
4. **Red:** `WifiNetworkObserver` usa `ConnectivityManager` + `LinkProperties` con `TRANSPORT_WIFI` y `NetworkCallback`; nada de permisos de ubicación. Si cambia la IP o se pierde Wi-Fi, el supervisor debe parar, reconfigurar y reiniciar (o quedar en `ESPERANDO_WIFI`).
5. **Flavor:** lo nuevo solo bajo `BuildConfig.NIGHTLY` o en `src/nightly`; comprobar que `assembleStableDebug` mantiene `dev.flatworm.app`, etiqueta `Flatworm`, OpenCode V1 y sin panel del servidor. No cambiar el workflow estable (`v*`) de forma incompatible; el nightly vive en `.github/workflows/nightly.yml`.
6. **Spike en host (recomendado antes de tocar proot/OpenCode):** rootfs Alpine 3.22.5 con `proot` estático 5.5.0 (`-q qemu-aarch64` para arm64) + `apk add` base + `npm install -g @opencode/cli`; probar configure → holder → `api /api/info` → `pair --url` → centinela → cleanup y puerto ocupado. Ver `docs/ARQUITECTURA.md` §14.3 y `docs/PRUEBA-MANUAL-NIGHTLY.md`.

### 5.10 Mantener Archivos (solo nightly)

1. **Lógica pura primero** en `files/`: `GuestPath` (normalización, `crumb`, validación de nombres, rutas virtuales/protegidas), `GuestFileSystem` (resolución guest de symlinks, listado, crear/renombrar/borrar, `resolveForShare`), `FileSharing` (`FileMimeTypes`, `SharePlanner`, `ShareCache`), `FolderZipper`. Cualquier cambio va con tests en `GuestPathTest`, `GuestFileSystemTest`, `FileSharingTest` o `FolderZipperTest`.
2. **Nunca romper el aislamiento:** los symlinks se resuelven en espacio guest (un destino absoluto es relativo al rootfs), `..` se limita a `/`, `/proc` `/sys` `/dev` se bloquean, los borrados usan `deleteTreeNoFollow` y los enlaces se borran sin seguirlos. No añadir `resolve().canonicalFile` sobre rutas crudas del usuario.
3. **Compartir:** archivos → `ShareIntents` con `FileProvider` (`src/nightly/AndroidManifest.xml`, `${applicationId}.files`, `exported=false`, `file_paths.xml` con rootfs/tmp/projects/cache-share) y flags `FLAG_GRANT_READ_URI_PERMISSION` + `ClipData`; carpetas o mixtos → ZIP en `cacheDir/share` con `FolderZipper` (sin symlinks/especiales, nombres saneados, borrar parcial al fallar/cancelar) y poda `ShareCache` (24 h/200 MB). «Guardar en el teléfono» → SAF (`SafExporter`). Nada de permisos de almacenamiento nuevos.
4. **UI:** `FilesPane` es un sub-modo de `Screen.Terminal` (chip «Archivos» solo bajo `BuildConfig.NIGHTLY`); los diálogos/progreso viven en `FilesUi` para sobrevivir rotación; `FlatwormRoot` consume `files.intentRequest` y `files.exportRequest` (mover a `activeExport` antes de lanzar el picker para no relanzarlo al recrear). Al salir del terminal o desinstalar: cancelar `fileJob`/`filesLoadJob` y limpiar requests.
5. **Protecciones:** no permitir renombrar/borrar `/`, `/root`, `/root/projects`, `/tmp`, los hijos directos de `/` (raíces del rootfs) ni las carpetas de proyecto directamente bajo `/root/projects` (se gestionan en Proyectos); su contenido sí. La comprobación debe hacerse sobre la ruta guest **resuelta** (`resolved.guestPath`), porque un symlink alias dentro de `/root` podría apuntar a `/root/projects` y saltarse la protección si solo se mira la ruta lógica. La estable no debe mostrar el chip, ni declarar el provider, ni cambiar de comportamiento.
6. **Borrado y datos sensibles:** `filesConfirmDelete` no borra: mueve con `GuestFileSystem.trash` a `TrashStore` (INTERNAL para rootfs/tmp, EXTERNAL para proyectos) y ofrece Deshacer 10 s + vista Papelera (restaurar/vaciar). Las entradas guardan la ruta guest resuelta y el nombre original; restaurar valida nombre, protección, padre existente y ausencia de colisión. `SensitivePaths` (heurística) avisa antes de compartir/guardar si hay `.ssh`, `.env`, `*.pem`/`*.key`, `auth.json`, `service.json`, `.config/opencode`, etc., incluidos los del árbol de una carpeta seleccionada (escaneo sin seguir symlinks, con límite de entradas); el usuario decide con confirmación explícita.
7. **Probar en dispositivo:** checklist §8 de `docs/PRUEBA-MANUAL-NIGHTLY.md` (selector, multi-selección, ZIP grande/cancelado, SAF documento/árbol, abrir con, papelera/deshacer/restaurar, raíces protegidas, aviso de sensibles, rotación, sin permisos nuevos, estable intacta).

## 6. Flujos críticos (para depurar)

1. **Instalación:** `SetupScreen` → `FlatwormViewModel.install()` → `EnvironmentManager.installFresh()` (Mutex) → `RootfsInstaller.installBase()` (download → extract → configure → base packages → marker) → `AgentManager.install()` por agente (estrategia → probe) → `InstallSummary` → estado `READY`, `Screen.Projects`.
2. **Sondeo:** `refreshAgentsLive()` → `EnvironmentManager.probeAgents()` → `AgentManager.probe()` → un solo proot `bash -lc` con `probe.sh` + un `fw_probe` por agente → `parseProbeOutput()` → `AgentStatus` + enlaces en `/root/.local/bin`.
3. **Abrir proyecto:** `openProject()` → reutiliza pestañas o `TerminalSessionManager.createTab()` → `ProotLauncher.interactiveCommand()` → `TerminalSession` (Termux) → al componerse `TerminalPane`, `TerminalView.attachSession()` → `onSizeChanged → updateSize()` → `initializeEmulator()` → JNI `forkpty` + `execvp(libproot.so, argv)`.
4. **Arranque:** `BootReceiver` → si `prefs.bootAutostart()` (o, en nightly, `prefs.openCodeServerAutostart()`) → `FlatwormForegroundService.start(ACTION_BOOT)` → `startForeground` inmediato → health check + probe en IO → `ServiceStatusRepository.update(phase)` → notificación combinada (servicio + estado/URL del servidor nightly) + `StateFlow` para la UI.
5. **Cierre de sesión:** `requestCloseTab` (confirma si viva) → `closeTab` → `SIGHUP` al grupo + `finishIfRunning()` (SIGKILL al líder) → `--kill-on-exit` limpia trazados → `tabs` StateFlow.
6. **Servidor OpenCode nightly:** `FlatwormForegroundService.onStartCommand` → `openCodeDaemon.onServiceStarted()` → supervisor en `Dispatchers.IO` → espera Wi-Fi IPv4 + `environment.checkHealth()` Ready + `opencode --version` V2 → `stopHolderInternal` (limpieza) → `buildConfigureScript` (remote false, hostname IP, port 49374, password) → `launcher.startLongRunning(holder)` → `checkHealthy` (`opencode api GET /api/info`) → `ACTIVO` + URL + notificación + locks. Cambio de IP / pérdida de Wi-Fi / ajuste off / `onDestroy` / desinstalación → centinela + `opencode service stop` + limpieza. «Emparejar dispositivo» → `requestPairCode()` → `opencode pair --url http://<ip>:49374` → `PairLinkParser` → estado en memoria 5 min → QR/portapapeles.

Si algo falla en dispositivo, comprueba en este orden: (a) existen `libproot.so` y `libproot-loader.so` en `nativeLibraryDir`; (b) `EnvironmentManager.checkHealth()` devuelve `Ready`; (c) `launcher.execute(distro, "echo ok")` funciona; (d) el sondeo devuelve `INSTALLED` con ruta; (e) la pestaña arranca (si no, mira la salida de error de `TerminalView`, que muestra el fallo de `exec`/proot).

## 7. Convenciones y Definition of Done

- **Commits:** Conventional Commits (`feat:`, `fix:`, `docs:`, `test:`, `ci:`, `chore:`, `refactor:`). Un cambio lógico por commit. No commitear artefactos.
- **Ramas:** `main` protegida conceptualmente; ramas `feat/…`, `fix/…`, `docs/…`; PR con resumen + cómo se probó.
- **Skill unslop (solo GUI):** instalada en `.opencode/skills/unslop/` (CC BY 4.0, Damir Sokolovsky, <https://github.com/heydamir/unslop>). Úsala únicamente para cambios de la interfaz de la app; no para el terminal, el backend, la documentación ni el contenido que renderiza OpenCode. Si tocas la GUI, carga la skill (o lee su `SKILL.md` + `references/signs.md` y `tokens.md`) y respeta la dirección actual: rampa ink, un solo acento verde usado con moderación, sin mayúsculas con tracking, sin pills ni etiquetas de colores, icono real de marca.
- **Kotlin:** sin dependencias nuevas salvo justificación (el proyecto es deliberadamente ligero: DI manual, SharedPreferences, `HttpURLConnection`, sin Hilt/Room/Navigation). Coroutines y IO fuera del hilo principal. Comentarios en inglés o español, concisos, explicando el *porqué* (especialmente flags de proot y workarounds de Android).
- **Versiones:** al cambiar algo visible para el usuario, sube `versionName` (SemVer) y `versionCode` en `app/build.gradle.kts`; actualiza README/docs. Los dos flavors comparten `versionName`/`versionCode`; nightly añade `-nightly` y su `applicationIdSuffix`.
- **Definition of Done:**
  - [ ] `./gradlew clean testDebugUnitTest assembleDebug lintDebug` en verde (0 errores de lint; tests y lint de ambos flavors, APKs stable + nightly).
  - [ ] Tests nuevos si cambia lógica pura (reglas, parser, extracción, claves, IPv4/settings/pair/plan/backoff/versión).
  - [ ] `docs/ARQUITECTURA.md` y/o `README.md` actualizados si cambia arquitectura, paquetes, agentes o límites.
  - [ ] `AGENTS.md` actualizado si cambia una invariante, un comando o el estado del proyecto.
  - [ ] Sin secretos, sin `local.properties`, sin `app/build/` en el commit; nunca commitear tokens/contraseñas/enlaces de pair.
  - [ ] Si toca rootfs/proot/terminal/nightly LAN: probado en dispositivo o, como mínimo, simulación host + nota explícita de lo que falta por probar (checklist `docs/PRUEBA-MANUAL-NIGHTLY.md`).
  - [ ] `opencode pair --remote`/OpenTunnel siguen sin invocarse y `remote` se escribe `false`; la estable conserva su comportamiento.

## 8. Próximos pasos (continuidad)

### P0 — Validar en Android real (lo primero)

1. **Nightly en dispositivo arm64 físico (Android 12–16)** — seguir **toda** la checklist [`docs/PRUEBA-MANUAL-NIGHTLY.md`](docs/PRUEBA-MANUAL-NIGHTLY.md): instalar `app-nightly-debug.apk` junto a la estable (paquetes/labels distintos), Setup Alpine/Debian con OpenCode V2 (`opencode v2.x.y`; V1 rechazado por `fw_probe`), activar «Servidor OpenCode al encender», comprobar URL/notificación, que escucha solo en IPv4 Wi-Fi (no 127.0.0.1/0.0.0.0), emparejar con QR/enlace desde otro dispositivo de la misma Wi-Fi (un solo uso, 5 min, regenerar), reinicio real (`BOOT_COMPLETED`), apagar/encender Wi-Fi, cambio de IP/DHCP, «Detener servidor»/ajuste off/`onDestroy`, force-stop, Doze/OEM, puerto ocupado, desinstalar entorno, y que no hay contraseña/enlace en logcat. Confirmar que la estable no muestra el panel ni cambia OpenCode V1.
2. **Estable en dispositivo arm64 físico (Android 12–16).** Con `adb`:
   - Instalar el APK y abrir: debe pedir permiso de notificaciones y mostrar Setup.
   - Instalar **Debian + OpenCode** (y opcionalmente Claude Code). Verificar el log de instalación (progreso, sin errores de apt).
   - Crear proyecto, comprobar Prompt (`/root/projects/<nombre>`), ejecutar `uname -a`, `cat /etc/os-release`, `node --version`, `opencode --version`.
   - Abrir OpenCode desde `+`, autenticarlo (su flujo dentro de la TUI), salir y comprobar que cae a bash.
   - Probar: teclas Ctrl/Alt/Esc/Tab/flechas, modo línea, pegar texto, pinza de zoom, rotación, volver atrás (la sesión sigue viva y aparece «1 sesión»), reabrir (misma pestaña), cerrar pestaña (diálogo), eliminar/renombrar proyecto con sesiones.
   - Con OpenCode abierto comprobar que se ve como en Kai Build: fuente legible (~50 columnas), sin sidebar de escritorio, logo/prompt centrados; si no, revisar primero que `applyTextSize()` convierta sp→px y que la barra de sesión sea de una sola fila.
   - Reiniciar el móvil: comprobar notificación persistente «Flatworm · Activo» y estado en la píldora; probar la hoja de servicio (permitir batería, detener/iniciar).
   - Repetir Setup con **Alpine** (más ligero): OpenCode por npm y comprobar que Antigravity aparece deshabilitado («Solo Debian»).
   - Anotar tiempos de descarga/instalación y tamaño real; actualizar README si difieren de las estimaciones.
3. **Emulador x86_64 API 36** (si hay KVM/AVD disponible): mismo recorrido; valida `amd64`/`x86_64` y `libtermux.so` x86_64.
4. **Diagnóstico si algo falla:** revisa §6, `adb logcat`, y dentro de la terminal `echo $PATH`, `command -v <agente>`, `/usr/local/lib/flatworm/probe.sh`. Si `proot` no arranca, comprueba que `nativeLibraryDir` contiene los `.so` correctos para la ABI y que el loader está en `PROOT_LOADER`. Para el servidor nightly: `adb shell run-as dev.flatworm.app.nightly cat files/linux/rootfs/root/.config/opencode/service.json` (¡contiene la contraseña!), `ls -la files/linux/rootfs/root/.flatworm`, `opencode api GET /api/info` y `opencode --version` dentro de la terminal.

### P0 — Publicar en GitHub y comprobar Actions

5. Verificar `Android CI` en `main` (estable) y `Nightly` en la rama `nightly` / `workflow_dispatch` (prerelease `nightly-YYYYMMDD` con `app-nightly-debug.apk` adjunto). Los workflows ya existen; si el runner no tiene `sdkmanager` en PATH o falla la instalación de paquetes, ajusta el paso «Install Android SDK packages».

### P1 — Endurecer y completar

6. **Release firmado**: keystore en GitHub Secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`), `signingConfigs.release` en `app/build.gradle.kts` (hoy release va sin firmar/minify off) y paso de CI para publicar un `app-release.apk`. Subir `versionCode`/`versionName` en cada release.
7. **Probar en dispositivo con páginas de 16 KB** (si hay acceso): confirmar que `libtermux.so` recompilado y los `libproot*.so` cargan; el lint ya no debe avisar `Aligned16KB`.
8. **Tests automáticos del bootstrap sin dispositivo** (opcional): script que repita la simulación host con proot estático (Alpine/Debian x86_64) para regresiones de listas de paquetes y de `probe.sh`.
9. **Tests instrumentados / Compose UI** para el flujo Setup → Projects → Terminal y panel nightly (necesitan emulador; no hay en CI actual).
10. **Endurecer nightly:** valorar `opencode service set env` necesario, reconexión ante Wi-Fi local sin Internet, y promoción de nightly a estable cuando la checklist de dispositivo pase (subiendo versión/versionCode).

### P2 — Ideas de producto (no urgentes)

- «Actualizar agentes» / desinstalar un agente concreto desde el bloque Sistema; indicador de versión y última comprobación.
- Catálogo de agentes definible por el usuario (JSON en `/root/.config/flatworm/agents.json`) para no tocar Kotlin al añadir CLIs.
- Exportar/importar log de instalación y diagnóstico (`adb` no siempre está).
- Mover textos de UI a `strings.xml` y añadir inglés (hoy la UI está en español inline).
- Caché del tarball del rootfs por distro/versión para reinstalar sin red.
- Notificación local cuando un agente termina una tarea larga en segundo plano.
- Opción para desactivar/ajustar el reaper de 1 h y «cerrar todas las sesiones».
- Editor de texto y vista previa integrada en Archivos (el navegador y compartir ya existen en nightly; valorar `DocumentsProvider` para que otras apps exploren el rootfs).
- Explorar `targetSdk` más nuevo solo si se mantiene el soporte de ejecución vía `PROOT_LOADER` (no volver a `targetSdk 28`).

## 9. Repositorio GitHub y publicación

- **Repo:** <https://github.com/sexohub/flatworm> (público). `origin` = `https://github.com/sexohub/flatworm.git`; rama por defecto `main`.
- **Flujo normal de cambios:**

```bash
cd ~/Documents/flatworm
git switch -c feat/mi-cambio
# ... editar, ./gradlew clean testDebugUnitTest assembleDebug lintDebug ...
git add -A && git commit -m "feat: ..."
git push -u origin feat/mi-cambio        # abre PR si quieres; Actions corre en el PR
# tras merge a main:
git switch main && git pull
git tag -a v0.1.3 -m "Flatworm 0.1.3" && git push origin v0.1.3   # build + GitHub Release con APK
```

- El workflow `Android CI` se dispara en push a `main`/`master`, en PR, en `workflow_dispatch` y en tags `v*`. En los tags, el job `release` (con `permissions: contents: write`) descarga el artefacto y crea/actualiza el Release usando `gh` CLI con `github.token`; no hace falta ningún secreto extra. Publica el APK **estable** (`dist/app-debug.apk`).
- `.github/workflows/nightly.yml` se dispara con cron diario (`0 3 * * *` UTC), push a la rama `nightly` y `workflow_dispatch`; publica/actualiza una **prerelease** con tag `nightly-YYYYMMDD` (fecha UTC, `prerelease: true`) y adjunta `app-nightly-debug.apk`. Los pushes a `main` no disparan nightly; la rama `nightly` apunta al mismo commit que `main` cuando se quiere publicar nightly de ese estado. Para forzar una nightly: `git push origin main:nightly` o `gh workflow run nightly.yml --ref nightly`.
- **Notas de workflows:** no usan `android-actions/setup-android` (su v3 fallaba al pedir el paquete `tools`, ya inexistente); instalan `platforms;android-36`, `build-tools;35.0.0` y `platform-tools` con el `sdkmanager` preinstalado del runner. Si se cambia `compileSdk`/`buildToolsVersion`, actualiza esa línea en ambos workflows. Para crear el tag/release nightly manualmente (no hace falta, lo hace el workflow) se usaría `gh release create nightly-YYYYMMDD ... --prerelease`.
- **Autenticación:** no guardes tokens en el repo ni en `git remote` (URL con token). Usa `gh auth login`, un credential helper o `git -c http.https://github.com/.extraheader=...` de forma puntual.
- No subas `local.properties` (está ignorado; cada máquina/CI usa su SDK).
- Si el repo pasa a privado, Actions sigue funcionando; el Release necesita `permissions: contents: write` (ya está en el workflow para el job `release`).
- Si cambias el nombre del repo/app, actualiza `rootProject.name` en `settings.gradle.kts`, `applicationId`/`namespace`, el `README.md` y este archivo.

## 10. Registro breve de decisiones (por qué está así)

- **`targetSdk 36` + `PROOT_LOADER`** en lugar de bajar a `targetSdk 28`: mantiene la app moderna sin renunciar a ejecutar binarios invitados (W^X se resuelve ejecutando proot/loader desde `nativeLibraryDir`).
- **Alpine 3.22.5 fijado** por la incompatibilidad de apk-tools 3 con proot (`execveat`).
- **Debian 12 bookworm vía LXC** con `--link2symlink -L` y apt sin sandbox de usuario: probado en el ecosistema Kai/proot para perfiles de trabajo Android. **Alpine también usa `--link2symlink`** por el hardlink de `unzip` (descubierto en dispositivo real en v0.1.3).
- **AAR de Termux vendorizadas y `libtermux.so` recompilado**: 16 KB alignment + builds reproducibles sin JitPack.
- **`ForegroundService` de tipo `specialUse`**: sobrevive a la prohibición de Android 15 de lanzar `dataSync` desde `BOOT_COMPLETED`.
- **Sesiones PTY en el contenedor de la Application** (no en el ViewModel): rotación y navegación no las matan; el reaper de 1 h evita acumular proot+shell.
- **Sin Hilt/Room/Navigation/DataStore**: el grafo de dependencias es pequeño; SharedPreferences y una máquina de estados propia bastan y reducen tamaño y superficie de fallos.
- **Instalación de agentes por estrategias + verificación en vivo**: los instaladores oficiales mienten o cambian; el sondeo real es la única verdad.
- **Tests con rootfs reales opt-in** (`assumeTrue` + variables de entorno): CI rápido y sin red pesada, pero permite validar extracción real cuando se tienen los tarballs.
- **Simulación con proot estático en host** como antesala a la prueba en dispositivo: permitió validar listas de paquetes, apt/apk y `probe.sh` sin Android.
- **Canal nightly como product flavor** (no buildType ni APK aparte): `applicationIdSuffix ".nightly"` da instalación paralela, datos/rootfs/prefs/proyectos separados y etiqueta propia con el mismo código; `BuildConfig.NIGHTLY` aísla las funciones nuevas y la estable no cambia.
- **Servidor OpenCode opt-in y apagado por defecto**: expone un puerto en la Wi-Fi local y consume batería con WakeLock/WifiLock; activarlo debe ser una decisión explícita. El ajuste también arranca el FGS al encender (`BootReceiver` lo considera junto a `bootAutostart`).
- **Holder proot de larga duración + centinela `/root/.flatworm/stop` + limpieza idempotente**: el demonio de `opencode service start` es hijo desacoplado que proot sigue trazando; un one-shot lo mataría con `--kill-on-exit` y un `SIGKILL` a proot deja huérfanos. El centinela permite parada limpia en ~1 s; `destroyForcibly` + `opencode service stop` + kill por marca de cmdline cubre fallos.
- **Salud por `opencode api GET /api/info`** (no `service status`): verificado en spike; `service status` devolvió `stopped` bajo QEMU arm64 con el servidor vivo, mientras `/api/info` responde JSON autenticado con `version`/`urls` en x64 y arm64.
- **Sin `--remote`/OpenTunnel**: hito estrictamente LAN; `hostname` = IPv4 Wi-Fi de `LinkProperties`, `remote false` siempre, enlace `pair` local de un solo uso y 5 min generado solo bajo demanda.
- **ZXing core 3.5.3** para el QR del enlace de emparejamiento (JVM puro, sin Play Services ni dependencias Android pesadas).

## 11. Licencias

- Código original: MIT (`LICENSE`).
- `proot` y su loader (binarios en `jniLibs`): GPL (ver `THIRD_PARTY_NOTICES.md`); se distribuyen como ejecutables separados dentro del APK.
- AAR de Termux: Apache-2.0 (vendorizadas; la de `terminal-emulator` con `libtermux.so` recompilado).
- ZXing core (`com.google.zxing:core`): Apache-2.0.
- Resto de dependencias: ver `THIRD_PARTY_NOTICES.md`.

## 12. Checklist de prueba manual en dispositivo (nightly)

La checklist completa, con comandos `adb`, ejemplos `curl` y casos de error, está en
[`docs/PRUEBA-MANUAL-NIGHTLY.md`](docs/PRUEBA-MANUAL-NIGHTLY.md). Resumen de aceptación:

- [ ] `app-nightly-debug.apk` se instala junto a `app-stable-debug.apk` (`dev.flatworm.app.nightly` / `dev.flatworm.app`), etiquetas `Flatworm Nightly` / `Flatworm`.
- [ ] Setup Alpine (y Debian) instala **OpenCode V2** (`opencode --version` → `opencode v2.x.y`); V1 sale `UNUSABLE` en el sondeo; la estable sigue con V1 y sin panel nightly.
- [ ] «Servidor OpenCode al encender» (off por defecto) → `Activo`, URL `http://<ip-wifi>:49374` en panel y notificación, escucha solo en esa IPv4 (no `127.0.0.1`/`0.0.0.0`/datos móviles).
- [ ] «Emparejar dispositivo» → QR + enlace `http://<ip-wifi>:49374/auth/connect/<token>` válido para un dispositivo de la misma Wi-Fi; un solo uso, caduca en 5 min, se puede regenerar/copiar.
- [ ] Reinicio real: tras desbloquear, notificación y servidor activos sin abrir la app (si el ajuste está activo; tras force-stop hay que abrir la app).
- [ ] Wi-Fi off → `En espera de Wi-Fi` sin procesos huérfanos; Wi-Fi on / cambio de IP → reconfigura y vuelve a `Activo` con la URL nueva.
- [ ] Desactivar ajuste / «Detener servidor» / destruir FGS / desinstalar entorno → holder y demonio muertos, puerto libre, locks liberados.
- [ ] Puerto ocupado → `Error` con mensaje de puerto y backoff; al liberarlo se recupera.
- [ ] Sin contraseña ni enlaces `auth/connect` en logcat, notificación, UI fuera del panel, commits ni docs; `remote` queda en `false` y nunca se ejecuta `pair --remote`.
- [ ] `Nightly` en verde en GitHub Actions con prerelease `nightly-YYYYMMDD` (`prerelease: true`) y `app-nightly-debug.apk` adjunto; `Android CI` y release `v*` estables siguen funcionando.
