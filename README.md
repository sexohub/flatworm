# Flatworm

[![Android CI](https://github.com/sexohub/flatworm/actions/workflows/android.yml/badge.svg)](https://github.com/sexohub/flatworm/actions/workflows/android.yml)
[![Release](https://img.shields.io/github/v/release/sexohub/flatworm?include_prereleases&label=release)](https://github.com/sexohub/flatworm/releases)

<img src="docs/icon/ic_launcher_512.png" width="96" align="right" alt="Icono de Flatworm">

**Entorno Linux + agentes de código en tu Android, sin root.** Una superficie dedicada inspirada en [Kai Build](https://kai9000.com/docs/features/kai-build): una sola pantalla con tres estados — configurar Linux, elegir proyecto, trabajar en su terminal — sin chat ni historial de conversaciones de por medio.

> Estado: **beta**. El APK se compila con Gradle 8.14.3 / AGP 8.13.2 / Kotlin 2.2.21 y Android SDK 36 (minSdk 26).
>
> **Descargar APK:** [última release estable](https://github.com/sexohub/flatworm/releases/latest) (`app-debug.apk`, ~13,5 MB).
>
> **Canal nightly (OpenCode V2 + servidor LAN):** [prereleases `nightly-YYYYMMDD`](https://github.com/sexohub/flatworm/releases) (`app-nightly-debug.apk`), instalable junto a la estable (`dev.flatworm.app.nightly`, etiqueta **Flatworm Nightly**).

---

## Qué hace

- **Setup inicial (estado 1):** aviso de beta, elección de rootfs (**Alpine Linux 3.22** ~5 MB o **Debian 12 bookworm** ~150 MB), checkboxes de agentes y un botón de instalación con progreso real: descarga → extracción → configuración → paquetes base → agentes → verificación.
- **Selector de proyectos (estado 2):** la lista es literalmente el contenido de `/root/projects` (carpetas dentro de `Android/data/dev.flatworm.app/files/projects`, enlazado al guest). Tocar abre la terminal; el menú `⋯` permite **renombrar** o **eliminar** (con confirmación, cerrando antes las sesiones abiertas). Incluye bloque **Sistema** con distro, arquitectura, paquetes, disco, estado en vivo de cada agente y desinstalación del entorno sin tocar los proyectos.
- **Terminal de proyecto (estado 3):** PTY real (Termux `terminal-emulator` + `terminal-view`), bash de login dentro de proot, barra de sesión compacta (atrás, pestañas tipo chip y menú `+`), fuente legible en sp (13 sp por defecto, zoom con pinza 9–22 sp), fila de teclas extra (`ctrl`, `esc`, `tab`, flechas, `alt`, `Enter` fijo y tecla de modo línea), modo línea para prompts largos y reflow al rotar/abrir el teclado. Volver atrás deja las sesiones vivas; cerrar una pestaña con proceso vivo pide confirmación.
- **Agentes:** OpenCode, Claude Code, Antigravity CLI (`agy`), Grok CLI y Codex CLI. Cada uno se instala con su método oficial (con estrategias de reserva) y **solo cuenta como instalado si el binario existe, es ejecutable y responde a `--version` dentro del rootfs**. En **nightly**, OpenCode es **V2** (`npm install -g @opencode/cli@2`, con `curl -fsSL https://opencode.ai/v2/install | bash` como reserva) y el sondeo exige `opencode v2.x.y` (rechaza V1); la estable mantiene `opencode-ai` V1.
- **Arranque automático:** `BootReceiver` (`BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`) lanza un `ForegroundService` con notificación persistente, tipo `specialUse`. La app muestra su estado (Activo / En espera / Iniciando / Error / Detenido) y una guía para quitar restricciones de batería, con accesos directos a los ajustes.
- **Servidor OpenCode V2 en LAN (solo nightly, opt-in):** ajuste **«Servidor OpenCode al encender»** (desactivado por defecto). Un `OpenCodeDaemonManager` en ámbito de aplicación espera a que el entorno esté listo y haya IPv4 Wi-Fi, configura `opencode service set hostname <ip>`, `port 49374`, `remote false` y una contraseña aleatoria persistida en prefs privadas, y mantiene un **holder proot de larga duración** (`opencode service start` + centinela de parada) supervisado con `opencode api GET /api/info` y backoff. Publica estado (`Detenido / En espera de Wi-Fi / Iniciando / Activo / Error`) y URL `http://<ip>:49374` en notificación y hoja de servicio. Con el servidor activo, **«Emparejar dispositivo»** ejecuta bajo demanda `opencode pair --url http://<ip>:49374`, extrae el enlace de un solo uso (5 min) y lo muestra para copiar y como QR (ZXing). Nunca se usa `pair --remote` ni OpenTunnel; `remote` queda en `false`. Si se pierde el Wi-Fi, cambia la IP o se desactiva el ajuste/servicio, el holder se detiene limpiamente. Mientras está activo mantiene `WakeLock` parcial + `WifiLock` (consume batería; se indica en la UI y la notificación).
- **Archivos (solo nightly):** pestaña **«Archivos»** en la barra de sesiones del terminal (estilo Kai Build) para explorar `/root`, `/root/projects`, `/tmp` y el resto del rootfs sin pasar por proot: migas de pan, subir, actualizar, crear carpeta/archivo, renombrar y eliminar. Los borrados van a una **papelera** privada con **Deshacer** (10 s) y vista «Papelera» para restaurar o vaciar (poda 7 días/500 MB); los montajes, las carpetas de proyecto y los hijos directos de `/` del rootfs están protegidos. **Compartir** archivos sueltos o varios con el selector de Android (`ACTION_SEND` / `ACTION_SEND_MULTIPLE` vía `FileProvider`, permiso temporal de solo lectura) y **carpetas como ZIP** generado en caché con progreso y cancelación; antes de compartir/guardar avisa si detecta credenciales o claves (`.ssh`, `.env`, `*.pem`, `auth.json`, …). **«Guardar en el teléfono»** con SAF (documento para archivos/ZIP, árbol para una carpeta) y **«Abrir con»**. Sin permisos nuevos de almacenamiento y sin tocar la estable (`BuildConfig.NIGHTLY`, `src/nightly/AndroidManifest.xml`).
- **Aislamiento:** el rootfs vive en `filesDir/linux/rootfs` (almacenamiento privado). Lo único que se monta es la carpeta de proyectos en `/root/projects` (más `/dev`, `/proc`, `/sys` y un `/tmp` privado). `/root` permanece dentro del rootfs, donde los binarios de agentes sí se pueden ejecutar.

## Capturas de la arquitectura

```
 MainActivity ── Compose ── FlatwormRoot
                              │
                 FlatwormViewModel (máquina de estados)
                 ├── Screen.Loading
                 ├── Screen.Setup       ← sin rootfs o rootfs roto
                 ├── Screen.Projects    ← rootfs verificado
                 └── Screen.Terminal    ← proyecto abierto
                              │
        ┌─────────────────────┼──────────────────────────┐
        ▼                     ▼                          ▼
 EnvironmentManager    TerminalSessionManager    FlatwormForegroundService
 ├ RootfsInstaller     └ Termux TerminalSession   ▲ BootReceiver (BOOT_COMPLETED)
 ├ AgentManager           (proot + bash + PTY)    └ ServiceStatusRepository
 └ ProotLauncher
```

Detalle completo (capas, flags de proot, listas de paquetes, permisos, SELinux/W^X, restricciones de Android 12–16, sesiones y ciclo de vida) en [`docs/ARQUITECTURA.md`](docs/ARQUITECTURA.md).

## Estructura del repositorio

```
flatworm/
├── .github/workflows/android.yml        CI: tests + APK estable + release en tags v*
├── .github/workflows/nightly.yml        CI nightly: cron + rama nightly → prerelease nightly-YYYYMMDD
├── app/
│   ├── build.gradle.kts                 flavors stable / nightly (applicationIdSuffix .nightly)
│   └── src/
│       ├── nightly/AndroidManifest.xml  FileProvider de Archivos (solo nightly)
│       ├── nightly/res/values/strings.xml   etiqueta "Flatworm Nightly"
│       ├── nightly/res/xml/file_paths.xml   rutas compartibles (rootfs, proyectos, tmp, ZIPs)
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── libs/                    terminal-view + terminal-emulator v0.118.3 (AAR locales)
│       │   ├── assets/guest/            scripts que se copian al rootfs
│       │   │   ├── etc/profile.d/10-flatworm-path.sh
│       │   │   └── usr/local/lib/flatworm/probe.sh
│       │   ├── jniLibs/<abi>/           libproot.so, libproot-loader(.32).so
│       │   ├── res/                     tema, iconos adaptativos, notificación
│       │   └── java/dev/flatworm/app/
│       │       ├── FlatwormApp.kt / MainActivity.kt
│       │       ├── core/                AppContainer, Prefs
│       │       ├── linux/               DeviceArch, Distro, RootfsPaths, RootfsDownloader,
│       │       │                        TarExtractor, GuestBootstrap, ProotLauncher,
│       │       │                        RootfsInstaller, EnvironmentManager
│       │       ├── agents/              AgentCatalog, AgentManager (instalación + live probe)
│       │       ├── files/               GuestPath, GuestFileSystem (rutas/symlinks del guest),
│       │       │                        FileSharing (planes MIME/ZIP/caché), FolderZipper,
│       │       │                        ShareIntents (FileProvider), SafExporter
│       │       ├── opencode/            OpenCodeDaemonManager, WifiNetworkObserver, ServerLocks,
│       │       │                        OpenCodeServerLogic (comandos/parseo puros), QrCodeEncoder
│       │       ├── projects/            ProjectStore + ProjectRules
│       │       ├── terminal/            TerminalSessionManager, TerminalKeys, ComposeTerminal
│       │       ├── service/             BootReceiver, FlatwormForegroundService,
│       │       │                        ServiceStatusRepository, Notifications, BatteryHelper
│       │       ├── ui/                  FlatwormViewModel, FlatwormUiState, FlatwormRoot,
│       │       │                        ServiceSheet, theme/, components/, setup/, projects/,
│       │       │                        terminal/, files/ (FilesPane, solo nightly)
│       │       └── util/                FileOps (borrado sin seguir symlinks), ShellText
│       └── test/java/dev/flatworm/app/  tests JVM (reglas, ABI, tar, claves, probe, rootfs real opt-in)
├── docs/ARQUITECTURA.md
├── docs/PRUEBA-MANUAL-NIGHTLY.md        checklist de prueba en dispositivo (LAN, boot, pair, QR)
├── .opencode/skills/unslop/             skill de diseño para la GUI (CC BY 4.0, no va en el APK)
├── scripts/fetch-proot.sh               descarga y verifica los binarios de proot (SHA-256 fijado)
├── gradle/libs.versions.toml
├── THIRD_PARTY_NOTICES.md
└── LICENSE
```

## Compilar

Requisitos: JDK 17, Android SDK con `platforms;android-36` y `build-tools;35.0.0` (o deja que Gradle los descargue) y conexión a internet la primera vez para que Gradle baje el wrapper y las dependencias Maven. Las librerías de terminal de Termux van vendorizadas en `app/libs/`, así que el build no depende de JitPack.

```bash
export JAVA_HOME="$HOME/.local/jdk17"; export PATH="$JAVA_HOME/bin:$PATH"

# 1. (Opcional) regenerar proot en jniLibs desde el release fijado y verificar SHA-256
./scripts/fetch-proot.sh

# 2. Tests JVM (ambos flavors; el alias testDebugUnitTest ejecuta stable + nightly)
./gradlew testDebugUnitTest

# 3. APKs debug (el alias assembleDebug compila stable y nightly)
./gradlew assembleDebug
# → app/build/outputs/apk/stable/debug/app-stable-debug.apk  (dev.flatworm.app, "Flatworm")
# → app/build/outputs/apk/nightly/debug/app-nightly-debug.apk (dev.flatworm.app.nightly, "Flatworm Nightly")

# Tareas explícitas por flavor:
./gradlew testStableDebugUnitTest testNightlyDebugUnitTest
./gradlew assembleStableDebug assembleNightlyDebug
./gradlew lintStableDebug lintNightlyDebug
./gradlew installNightlyDebug
```

En GitHub Actions:

- [`.github/workflows/android.yml`](.github/workflows/android.yml) (estable): tests de ambos flavors + `lintStableDebug` + `assembleStableDebug` en push a `main`/PR; publica `flatworm-debug-apk` (`app-debug.apk`) y, en tags `v*`, lo adjunta a un [GitHub Release](https://github.com/sexohub/flatworm/releases).
- [`.github/workflows/nightly.yml`](.github/workflows/nightly.yml): cron diario (`0 3 * * *` UTC), push a la rama `nightly` y `workflow_dispatch`; ejecuta tests de ambos flavors + `lintNightlyDebug` + `assembleNightlyDebug`, sube `flatworm-nightly-apk` (`app-nightly-debug.apk`) y crea/actualiza una **prerelease** con tag `nightly-YYYYMMDD` y `prerelease: true`.

El canal nightly es un product flavor (`stable` / `nightly`) con `applicationIdSuffix ".nightly"`, `versionNameSuffix "-nightly"` y etiqueta propia; convive con la estable con rootfs, prefs y proyectos separados. Las funciones nuevas (OpenCode V2, servidor LAN, emparejar/QR) están activas solo en nightly (`BuildConfig.NIGHTLY`). Guía de prueba en dispositivo: [`docs/PRUEBA-MANUAL-NIGHTLY.md`](docs/PRUEBA-MANUAL-NIGHTLY.md). Repo: <https://github.com/sexohub/flatworm>.

### Tests opt-in con imágenes reales

`RealRootfsExtractionCheck` se salta en CI salvo que se le pasen los tarballs:

```bash
FLATWORM_TEST_ALPINE_TARBALL=/ruta/alpine-minirootfs-3.22.5-aarch64.tar.gz \
FLATWORM_TEST_DEBIAN_TARBALL=/ruta/debian-bookworm-arm64-rootfs.tar.xz \
./gradlew --no-daemon testStableDebugUnitTest testNightlyDebugUnitTest --tests "*RealRootfsExtractionCheck*" --rerun-tasks
```

## Verificación realizada

- Última verificación completa de Gradle (previa a Archivos): `./gradlew clean testDebugUnitTest assembleDebug lintDebug`: **BUILD SUCCESSFUL**; 46 tests por flavor, 0 fallos; `lintStableDebug` y `lintNightlyDebug` con **0 errores** (40 avisos, principalmente versiones más nuevas disponibles).
- Archivos (solo nightly): **38 tests JVM nuevos** (`GuestPathTest`, `GuestFileSystemTest`, `FolderZipperTest`, `FileSharingTest`, `TrashStoreTest`, `SensitivePathsTest`) compilados y ejecutados en host con `kotlinc` + JUnit (**38/38**); con ellos la suite queda en **84 tests por flavor** (82 se ejecutan siempre, 2 `RealRootfsExtractionCheck` opt-in). Los commits `1f5b39e` y `74b9490` pasaron el workflow Nightly en verde (tests stable+nightly, lint nightly, APK nightly y prerelease); el commit actual se verifica en CI.
- Archivos incluye **papelera con Deshacer y restauración**, raíces del rootfs protegidas y **aviso de archivos sensibles** antes de compartir/guardar.
- APKs debug: `app-stable-debug.apk` (`dev.flatworm.app`, `0.1.6`, etiqueta `Flatworm`, ~13,5 MB) y `app-nightly-debug.apk` (`dev.flatworm.app.nightly`, `0.1.6-nightly`, etiqueta `Flatworm Nightly`, ~13,5 MB), instalables a la vez.
- **Spike real OpenCode V2 en Alpine 3.22.5 bajo proot** (arm64 con QEMU user-mode de escritorio y x86_64 nativo, rootfs real, `npm install -g @opencode/cli` → `opencode v2.6.7`):
  - `opencode service set remote false|hostname <ip>|port 49374|password …` escribe `/root/.config/opencode/service.json`; cambiar un ajuste detiene el servicio.
  - Dentro de un holder proot de larga duración, `opencode service start` deja el demonio escuchando **solo en `<ip-wifi>:49374`**; `opencode api GET /api/info` devuelve `{"version":"2.6.7","pid":…,"urls":["http://<ip>:49374"]}`; `/api/info` sin auth responde 401 y `/` 200.
  - `opencode pair --url http://<ip>:49374` imprime el enlace `http://<ip>:49374/auth/connect/<token>` (un solo uso, 5 min) y un QR; funciona en arm64 emulado y x64.
  - Parada limpia con centinela (`/root/.flatworm/stop`) + `opencode service stop`; `SIGKILL` de proot deja huérfanos (demonio + `sleep`), por eso el manager escribe el centinela y ejecuta limpieza `service stop` + kill del holder por marca de cmdline.
  - Puerto 49374 ocupado: `opencode service start` falla en ~21 s con «already in use»; el holder lo marca (`FLATWORM_PORT_IN_USE`) y el manager publica error con backoff.
  - Bajo QEMU arm64, `opencode service status` devolvía `stopped` con el servidor vivo (artefacto de la emulación); por eso la salud usa `opencode api GET /api/info`.
- Extracción real de `alpine-minirootfs-3.22.5-aarch64.tar.gz` y del rootfs Debian bookworm arm64 de Linux Containers con `TarExtractor` (2/2 checks opt-in en verde).
- Simulación en host con proot x86_64 estático sobre los mismos rootfs (x86_64): `apk add` con la lista exacta de Alpine, `apt-get update && apt-get install` con la lista exacta de Debian, perfil de PATH de login y `fw_probe` (detecta OK / MISSING / UNUSABLE y enlaza el binario versionado de Claude).
- **Pendiente de probar en dispositivo físico**: el APK no se ha ejecutado en un Android real en este entorno (requiere instalar el APK y tener red). Los binarios de proot son los del release Android `v26.10.08-a179d3e` (Termux fork, NDK r29) empaquetados como `lib*.so`. Para nightly falta validar en móvil `ConnectivityManager`, `WakeLock`/`WifiLock`, `BOOT_COMPLETED`, notificación y emparejamiento real: ver [`docs/PRUEBA-MANUAL-NIGHTLY.md`](docs/PRUEBA-MANUAL-NIGHTLY.md).

## Dependencias principales

| Dependencia | Uso |
| --- | --- |
| AndroidX Compose BOM `2025.09.01`, Material 3, Activity Compose, Lifecycle | UI y estado |
| `terminal-view` + `terminal-emulator` v0.118.3 (AAR locales en `app/libs/`, Apache-2.0) | PTY real + emulador VT + vista de terminal; `libtermux.so` recompilado con NDK r29 (alineado a 16 KB en 64 bits) |
| `org.apache.commons:commons-compress:1.27.1` + `org.tukaani:xz:1.10` | Extracción `.tar.gz` / `.tar.xz` |
| `com.google.zxing:core:3.5.3` (Apache-2.0) | QR del enlace de emparejamiento nightly (solo nightly lo muestra) |
| `kotlinx-coroutines-android:1.10.2` | Concurrencia |
| JUnit 4.13.2 | Tests JVM |

Los binarios de proot vienen de [`ahmed-alnassif/proot`](https://github.com/ahmed-alnassif/proot) release `v26.10.08-a179d3e` (build de `termux/proot` con talloc estático). Ver [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

## Permisos

| Permiso | Motivo |
| --- | --- |
| `INTERNET` | Descargar rootfs, instalar agentes, usar los agentes |
| `RECEIVE_BOOT_COMPLETED` | Arrancar el servicio al encender |
| `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_SPECIAL_USE` | Servicio persistente de comprobación/mantenimiento |
| `POST_NOTIFICATIONS` (runtime, API 33+) | Mostrar la notificación del servicio |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Abrir el diálogo de exención de batería (el usuario decide) |
| `ACCESS_NETWORK_STATE` | Leer la IPv4 Wi-Fi (`ConnectivityManager`/`LinkProperties`) para el servidor OpenCode nightly |
| `ACCESS_WIFI_STATE` + `CHANGE_WIFI_STATE` | `WifiLock` mientras el servidor nightly está activo |
| `WAKE_LOCK` | `WakeLock` parcial mientras el servidor nightly está activo (se libera al parar) |

No se pide acceso a almacenamiento externo ni permiso de ubicación: los proyectos viven en el directorio de archivos externos propio de la app (`Android/data/dev.flatworm.app[.nightly]/files/projects`) y el rootfs en almacenamiento interno privado. La IP Wi-Fi se obtiene sin permisos de ubicación. **Archivos (nightly)** tampoco añade permisos: comparte con `FileProvider` (`${applicationId}.files`, `exported=false`, grants temporales de solo lectura) y exporta con el selector SAF del sistema.

## Limitaciones en una ojeada

- proot **no es una frontera de seguridad del kernel**: es aislamiento de espacio de usuario para ejecutar userland Linux sin root. No hay namespaces reales ni montajes reales.
- Algunos syscalls modernos fallan bajo proot (p. ej. `execveat` de apk-tools 3 → Alpine queda fijada en 3.22; `ssh` ControlMaster no funciona por `link()`).
- Android puede matar el proceso aunque haya foreground service; las sesiones de terminal no sobreviven a la muerte del proceso (el rootfs y los proyectos sí).
- El APK incluye binarios nativos para `arm64-v8a`, `armeabi-v7a`, `x86_64` y `x86`. Debian no tiene imagen `i386` en el índice LXC usado: en `x86` solo Alpine.
- Tras un *force-stop* manual, Android no entrega `BOOT_COMPLETED` hasta que se abre la app otra vez.
- **Nightly / servidor OpenCode:** solo escucha en la IPv4 de la Wi-Fi local (`remote false`, sin OpenTunnel ni `pair --remote`); no es accesible por datos móviles ni desde Internet. El servidor y el holder proot consumen batería mientras están activos (`WakeLock` parcial + `WifiLock`); el ajuste está desactivado por defecto y se recomienda aplicar la guía de batería. El enlace de emparejamiento caduca a los 5 minutos y es de un solo uso; hay que generar otro. La build nightly es debug y se publica como prerelease diaria; la estable no cambia de comportamiento.
- **Nightly / Archivos:** Android no comparte carpetas por el selector: se envían como ZIP (en `cacheDir/share`, podado por edad/tamaño; los grandes tardan y ocupan espacio temporal). Otras apps solo ven los archivos que Flatworm les concede o exporta; no exploran el rootfs por su cuenta. Algunas apps rechazan ZIPs o proveedores desconocidos: usa «Guardar en el teléfono» (SAF) como alternativa. El navegador ve el Linux de Flatworm (`/root`, `/root/projects`, `/tmp` y rootfs), no el almacenamiento del teléfono; no ejecuta ni edita archivos.

## Créditos y licencia

- **Icono:** imagen del gusano de plastilina aportada por el usuario del proyecto.
- **Diseño de la interfaz:** rediseño hecho con la skill [**unslop**](https://github.com/heydamir/unslop) de Damir Sokolovsky ([@heydamir](https://x.com/heydamir)), licencia CC BY 4.0. La skill vive en `.opencode/skills/unslop/` (solo para desarrollar la GUI; no se empaqueta en el APK).
- Código original de Flatworm: MIT (ver `LICENSE`). Los binarios y librerías de terceros conservan sus licencias (ver `THIRD_PARTY_NOTICES.md`); en particular proot es GPL y se distribuye como ejecutable separado dentro del APK.
