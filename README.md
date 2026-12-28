# Flatworm

[![Android CI](https://github.com/sexohub/flatworm/actions/workflows/android.yml/badge.svg)](https://github.com/sexohub/flatworm/actions/workflows/android.yml)
[![Release](https://img.shields.io/github/v/release/sexohub/flatworm?include_prereleases&label=release)](https://github.com/sexohub/flatworm/releases)

<img src="docs/icon/ic_launcher_512.png" width="96" align="right" alt="Icono de Flatworm">

**Entorno Linux + agentes de código en tu Android, sin root.** Una superficie dedicada inspirada en [Kai Build](https://kai9000.com/docs/features/kai-build): una sola pantalla con tres estados — configurar Linux, elegir proyecto, trabajar en su terminal — sin chat ni historial de conversaciones de por medio.

> Estado: **beta**. El APK se compila con Gradle 8.14.3 / AGP 8.13.2 / Kotlin 2.2.21 y Android SDK 36 (minSdk 26).
>
> **Descargar APK:** [última release](https://github.com/sexohub/flatworm/releases/latest) (`app-debug.apk`, ~13,4 MB).

---

## Qué hace

- **Setup inicial (estado 1):** aviso de beta, elección de rootfs (**Alpine Linux 3.22** ~5 MB o **Debian 12 bookworm** ~150 MB), checkboxes de agentes y un botón de instalación con progreso real: descarga → extracción → configuración → paquetes base → agentes → verificación.
- **Selector de proyectos (estado 2):** la lista es literalmente el contenido de `/root/projects` (carpetas dentro de `Android/data/dev.flatworm.app/files/projects`, enlazado al guest). Tocar abre la terminal; el menú `⋯` permite **renombrar** o **eliminar** (con confirmación, cerrando antes las sesiones abiertas). Incluye bloque **Sistema** con distro, arquitectura, paquetes, disco, estado en vivo de cada agente y desinstalación del entorno sin tocar los proyectos.
- **Terminal de proyecto (estado 3):** PTY real (Termux `terminal-emulator` + `terminal-view`), bash de login dentro de proot, barra de sesión compacta (atrás, pestañas tipo chip y menú `+`), fuente legible en sp (13 sp por defecto, zoom con pinza 9–22 sp), fila de teclas extra (`ctrl`, `esc`, `tab`, flechas, `alt`, `Enter` fijo y tecla de modo línea), modo línea para prompts largos y reflow al rotar/abrir el teclado. Volver atrás deja las sesiones vivas; cerrar una pestaña con proceso vivo pide confirmación.
- **Agentes:** OpenCode, Claude Code, Antigravity CLI (`agy`), Grok CLI y Codex CLI. Cada uno se instala con su método oficial (con estrategias de reserva) y **solo cuenta como instalado si el binario existe, es ejecutable y responde a `--version` dentro del rootfs**.
- **Arranque automático:** `BootReceiver` (`BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`) lanza un `ForegroundService` con notificación persistente, tipo `specialUse`. La app muestra su estado (Activo / En espera / Iniciando / Error / Detenido) y una guía para quitar restricciones de batería, con accesos directos a los ajustes.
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
├── .github/workflows/android.yml        CI: tests + APK debug + release en tags v*
├── app/
│   ├── build.gradle.kts
│   └── src/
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
│       │       ├── projects/            ProjectStore + ProjectRules
│       │       ├── terminal/            TerminalSessionManager, TerminalKeys, ComposeTerminal
│       │       ├── service/             BootReceiver, FlatwormForegroundService,
│       │       │                        ServiceStatusRepository, Notifications, BatteryHelper
│       │       ├── ui/                  FlatwormViewModel, FlatwormUiState, FlatwormRoot,
│       │       │                        ServiceSheet, theme/, components/, setup/, projects/, terminal/
│       │       └── util/                FileOps (borrado sin seguir symlinks), ShellText
│       └── test/java/dev/flatworm/app/  tests JVM (reglas, ABI, tar, claves, probe, rootfs real opt-in)
├── docs/ARQUITECTURA.md
├── .opencode/skills/unslop/             skill de diseño para la GUI (CC BY 4.0, no va en el APK)
├── scripts/fetch-proot.sh               descarga y verifica los binarios de proot (SHA-256 fijado)
├── gradle/libs.versions.toml
├── THIRD_PARTY_NOTICES.md
└── LICENSE
```

## Compilar

Requisitos: JDK 17, Android SDK con `platforms;android-36` y `build-tools;35.0.0` (o deja que Gradle los descargue) y conexión a internet la primera vez para que Gradle baje el wrapper y las dependencias Maven. Las librerías de terminal de Termux van vendorizadas en `app/libs/`, así que el build no depende de JitPack.

```bash
# 1. (Opcional) regenerar proot en jniLibs desde el release fijado y verificar SHA-256
./scripts/fetch-proot.sh

# 2. Tests JVM
./gradlew testDebugUnitTest

# 3. APK debug
./gradlew assembleDebug
# → app/build/outputs/apk/debug/app-debug.apk
```

En GitHub Actions, [`.github/workflows/android.yml`](.github/workflows/android.yml) ejecuta tests + `assembleDebug` en cada push/PR, publica el APK como artefacto `flatworm-debug-apk` y, en tags `v*`, lo adjunta a un [GitHub Release](https://github.com/sexohub/flatworm/releases). Repo: <https://github.com/sexohub/flatworm>.

### Tests opt-in con imágenes reales

`RealRootfsExtractionCheck` se salta en CI salvo que se le pasen los tarballs:

```bash
FLATWORM_TEST_ALPINE_TARBALL=/ruta/alpine-minirootfs-3.22.5-aarch64.tar.gz \
FLATWORM_TEST_DEBIAN_TARBALL=/ruta/debian-bookworm-arm64-rootfs.tar.xz \
./gradlew --no-daemon testDebugUnitTest --tests "*RealRootfsExtractionCheck*" --rerun-tasks
```

## Verificación realizada

- `./gradlew testDebugUnitTest`: 23 tests JVM (reglas de nombres, ABIs, claves xterm, parser del probe, extracción tar.gz/tar.xz con symlinks/hardlinks/traversal, flags de proot por distro y 2 checks opt-in).
- Extracción real de `alpine-minirootfs-3.22.5-aarch64.tar.gz` y del rootfs Debian bookworm arm64 de Linux Containers con `TarExtractor` (2/2 checks opt-in en verde).
- Simulación en host con proot x86_64 estático sobre los mismos rootfs (x86_64): `apk add` con la lista exacta de Alpine, `apt-get update && apt-get install` con la lista exacta de Debian, perfil de PATH de login y `fw_probe` (detecta OK / MISSING / UNUSABLE y enlaza el binario versionado de Claude).
- **Pendiente de probar en dispositivo físico**: el APK no se ha ejecutado en un Android real en este entorno (requiere instalar el APK y tener red). Los binarios de proot son los del release Android `v26.10.08-a179d3e` (Termux fork, NDK r29) empaquetados como `lib*.so`.

## Dependencias principales

| Dependencia | Uso |
| --- | --- |
| AndroidX Compose BOM `2025.09.01`, Material 3, Activity Compose, Lifecycle | UI y estado |
| `terminal-view` + `terminal-emulator` v0.118.3 (AAR locales en `app/libs/`, Apache-2.0) | PTY real + emulador VT + vista de terminal; `libtermux.so` recompilado con NDK r29 (alineado a 16 KB en 64 bits) |
| `org.apache.commons:commons-compress:1.27.1` + `org.tukaani:xz:1.10` | Extracción `.tar.gz` / `.tar.xz` |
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

No se pide acceso a almacenamiento externo: los proyectos viven en el directorio de archivos externos propio de la app (`Android/data/dev.flatworm.app/files/projects`) y el rootfs en almacenamiento interno privado.

## Limitaciones en una ojeada

- proot **no es una frontera de seguridad del kernel**: es aislamiento de espacio de usuario para ejecutar userland Linux sin root. No hay namespaces reales ni montajes reales.
- Algunos syscalls modernos fallan bajo proot (p. ej. `execveat` de apk-tools 3 → Alpine queda fijada en 3.22; `ssh` ControlMaster no funciona por `link()`).
- Android puede matar el proceso aunque haya foreground service; las sesiones de terminal no sobreviven a la muerte del proceso (el rootfs y los proyectos sí).
- El APK incluye binarios nativos para `arm64-v8a`, `armeabi-v7a`, `x86_64` y `x86`. Debian no tiene imagen `i386` en el índice LXC usado: en `x86` solo Alpine.
- Tras un *force-stop* manual, Android no entrega `BOOT_COMPLETED` hasta que se abre la app otra vez.

## Créditos y licencia

- **Icono:** imagen del gusano de plastilina aportada por el usuario del proyecto.
- **Diseño de la interfaz:** rediseño hecho con la skill [**unslop**](https://github.com/heydamir/unslop) de Damir Sokolovsky ([@heydamir](https://x.com/heydamir)), licencia CC BY 4.0. La skill vive en `.opencode/skills/unslop/` (solo para desarrollar la GUI; no se empaqueta en el APK).
- Código original de Flatworm: MIT (ver `LICENSE`). Los binarios y librerías de terceros conservan sus licencias (ver `THIRD_PARTY_NOTICES.md`); en particular proot es GPL y se distribuye como ejecutable separado dentro del APK.
