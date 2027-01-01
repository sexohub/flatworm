# Arquitectura de Flatworm

Documento técnico de referencia. Flatworm es una app Android (Kotlin + Jetpack Compose) que ejecuta un Linux ligero en espacio de usuario con **proot** y ofrece una superficie de trabajo dedicada para agentes de código en terminal, inspirada en Kai Build.

---

## 1. Principios de diseño

1. **Una sola pantalla, tres estados.** No hay librería de navegación ni segunda superficie (chat, ajustes, etc.). `FlatwormRoot` renderiza `Screen.Loading / Setup / Projects / Terminal` a partir de un único `FlatwormUiState`.
2. **El entorno real es la única fuente de verdad.** Un agente está instalado si su binario existe, es ejecutable y responde a `--version` dentro del rootfs. Un entorno está listo si un comando ejecutado con proot devuelve la salida esperada. Los archivos de estado son solo pistas.
3. **`/root` es ejecutable; solo los proyectos salen fuera.** El rootfs y `/root` viven en `filesDir`; únicamente `projects` se enlaza desde `getExternalFilesDir()` a `/root/projects`.
4. **Sesiones fuera del ciclo de vida de la Activity.** Las sesiones PTY viven en `AppContainer` (ámbito de Application). Rotar, cambiar de pantalla o abrir otra app no las destruye.
5. **Nada de root.** proot + `-0` simulan uid 0; no se toca el sistema.

---

## 2. Capas y módulos

Un solo módulo Gradle (`:app`) con capas separadas por paquete. Cada borde es una interfaz pequeña que se puede probar o sustituir.

```
┌──────────────────────────────────────────────────────────────────────┐
│ Presentación (ui/)                                                   │
│  MainActivity → FlatwormTheme → FlatwormRoot                         │
│    SetupScreen · ProjectsScreen · TerminalScreen · ServiceSheet      │
│    FlatwormViewModel  ⇄  FlatwormUiState (StateFlow)                 │
└───────────────┬───────────────────────────────┬──────────────────────┘
                │                               │
┌───────────────▼──────────────┐  ┌─────────────▼──────────────────────┐
│ Dominio de entorno (linux/,  │  │ Terminal (terminal/)               │
│ agents/, projects/)          │  │  TerminalSessionManager            │
│  EnvironmentManager          │  │   └ Termux TerminalSession (PTY)   │
│   ├ RootfsInstaller          │  │  TerminalKeys (xterm encoding)     │
│   ├ AgentManager             │  │  ComposeTerminal (AndroidView)     │
│   ├ ProotLauncher            │  └─────────────┬──────────────────────┘
│   ├ RootfsDownloader         │                │
│   ├ TarExtractor             │                │
│   └ GuestBootstrap           │                │
│  ProjectStore + ProjectRules │                │
└───────────────┬──────────────┘                │
                │                               │
┌───────────────▼───────────────────────────────▼──────────────────────┐
│ Servicio y arranque (service/)                                       │
│  BootReceiver → FlatwormForegroundService (specialUse)               │
│  ServiceStatusRepository · Notifications · BatteryHelper             │
└───────────────┬──────────────────────────────────────────────────────┘
                │
┌───────────────▼──────────────────────────────────────────────────────┐
│ Núcleo (core/, util/)                                                │
│  AppContainer (DI manual) · Prefs · FileOps · ShellText              │
└──────────────────────────────────────────────────────────────────────┘
```

| Módulo/paquete | Responsabilidad | Piezas clave |
| --- | --- | --- |
| `ui` | Máquina de estados, acciones de usuario, diálogos, hoja de servicio | `FlatwormViewModel`, `FlatwormRoot`, `SetupScreen`, `ProjectsScreen`, `TerminalScreen`, `ServiceSheet` |
| `linux` | Ciclo de vida del rootfs, proot, descarga/extracción, salud del entorno | `RootfsInstaller`, `ProotLauncher`, `TarExtractor`, `RootfsDownloader`, `GuestBootstrap`, `EnvironmentManager`, `Distro`, `DeviceArch`, `RootfsPaths` |
| `agents` | Catálogo, instalación con estrategias, sondeo en vivo, enlaces | `AgentCatalog`, `AgentManager`, `AgentStatus` |
| `opencode` | Servidor OpenCode V2 LAN (solo nightly): supervisión, red, locks, lógica pura y QR | `OpenCodeDaemonManager`, `WifiNetworkObserver`, `ServerLocks`, `OpenCodeServerLogic`, `QrCodeEncoder` |
| `files` | Archivos (solo nightly): rutas/symlinks con semántica del guest, compartir y exportar | `GuestPath`, `GuestFileSystem`, `FileSharing` (`SharePlanner`, `FileMimeTypes`, `ShareCache`), `FolderZipper`, `ShareIntents`, `SafExporter` |
| `projects` | Listar/crear/renombrar/eliminar carpetas de proyecto | `ProjectStore`, `ProjectRules` |
| `terminal` | Sesiones PTY, pestañas, codificación de teclas, vista Termux | `TerminalSessionManager`, `TerminalKeys`, `ComposeTerminal` |
| `service` | Arranque en `BOOT_COMPLETED`, foreground service, estado y batería | `BootReceiver`, `FlatwormForegroundService`, `ServiceStatusRepository`, `Notifications`, `BatteryHelper` |
| `core` / `util` | Contenedor de dependencias, preferencias, utilidades sin Android | `AppContainer`, `Prefs`, `FileOps`, `ShellText` |

`AppContainer` se crea en `FlatwormApp.onCreate()` y sobrevive a cualquier recreación de Activity. El reaper de sesiones ociosas corre en un `CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)` dentro del contenedor.

---

## 3. Máquina de estados de la UI

```kotlin
sealed interface Screen {
    data object Loading : Screen      // comprobando marker + salud real
    data object Setup : Screen        // sin entorno o entorno roto
    data object Projects : Screen     // entorno verificado
    data class Terminal(val project: String) : Screen
}
```

- **Init del ViewModel:** siembra preferencias (`selectedDistro`, `selectedAgents`, `openWith`, `bootAutostart`), colecciona `ServiceStatusRepository.status` y `TerminalSessionManager.tabs`, y llama a `refreshEnvironment(initial = true)`.
- **`refreshEnvironment()`** ejecuta `EnvironmentManager.checkHealth()` en IO:
  - `NotInstalled` → `Screen.Setup`.
  - `Broken(msg)` → `Screen.Setup` con panel de error; el botón pasa a «Reinstalar».
  - `Ready(marker)` → `Screen.Projects`, `onProjectsShown()` (lista de proyectos, sondeo de agentes, info de disco, estado de batería) y `syncServiceStart()`.
- **`install()`** fija `screen = Setup`, `environment.phase = INSTALLING` y transmite `InstallEvent` (progreso + log) al estado. Al terminar pasa a `Projects`; si algún agente falla, el entorno queda listo y se muestra un aviso con «Reintentar». Cancelar o fallar borra el rootfs parcial y vuelve a `Setup`.
- **`openProject(name)`** crea la primera pestaña con `openWith` (si el agente recordado sigue verificado) o un shell, y pasa a `Terminal(name)`.
- **`leaveTerminal()`** (botón atrás o gesto del sistema vía `BackHandler`) vuelve a `Projects` **sin cerrar sesiones**.
- **`newTab(agentId?)`**, **`selectTab`**, **`requestCloseTab`** (confirma si hay proceso vivo), **`createProject`**, **`renameProject`**, **`deleteProject`**, **`uninstallEnvironment`**, **`setBootAutostart`**, etc. viven todos en el ViewModel y actualizan un único `MutableStateFlow<FlatwormUiState>`.

La UI consume `state` con `collectAsStateWithLifecycle()`. Las noticias puntuales viajan en `state.notice` y se muestran con `SnackbarHost`.

En nightly, el ViewModel colecciona además `OpenCodeDaemonManager.status` y `.pair` en `FlatwormUiState.openCodeServer` / `openCodePair`, siembra `openCodeAutostart` desde `Prefs` y expone `setOpenCodeAutostart`, `stopOpenCodeServer`, `generateOpenCodePair` y `postNotice`. La hoja de servicio muestra el panel `OpenCodeServerPanel` solo si `BuildConfig.NIGHTLY`; la estable no lo compone.

También en nightly, `TerminalScreen` añade un chip fijo **«Archivos»** en la barra de sesiones (`FilesUi.open`): el `Box` central muestra `FilesPane` en lugar de `TerminalPane` (las sesiones siguen vivas y se reenganchan al volver), se oculta la fila de teclas y el estado vive en `FlatwormUiState.files`. No es un cuarto estado de `Screen`: sigue siendo un sub-modo de `Screen.Terminal`. El sistema atrás primero limpia selección, luego sube de carpeta y en `/` vuelve al terminal. Los requests de sistema (`intentRequest` para el selector de compartir/abrir y `exportRequest`/`activeExport` para SAF) se consumen en `FlatwormRoot`, que es quien tiene el contexto de Activity y los launchers.

---

## 4. Almacenamiento y aislamiento

```
filesDir/linux/                       (privado, misma partición que /data)
├── rootfs/                           rootfs extraído (binarios, /root, agentes)
├── tmp/                              host dir enlazado como /tmp
├── install.properties                marcador escrito SOLO tras los paquetes base
cacheDir/rootfs-downloads/            tarballs y .part temporales
getExternalFilesDir()/projects/       carpetas de proyecto (enlazadas a /root/projects)
```

- **Montajes del guest:** `--bind=/dev`, `--bind=/proc`, `--bind=/sys`, `--bind=<tmp>:/tmp`, `--bind=<projects>:/root/projects`. Nada más del host es visible.
- **`/root` no se monta desde fuera:** los instaladores de agentes escriben en `~/.local/bin`, `~/.opencode/bin`, `~/.grok/bin`… dentro del rootfs, que es almacenamiento privado ejecutable. El almacenamiento externo de Android suele estar montado `noexec` y además está expuesto a MTP; por eso solo los datos de proyecto viven ahí.
- El marcador `install.properties` contiene `distro`, `abi`, `arch` y `createdAt`. Sin marcador, la UI considera el entorno no instalado aunque exista una carpeta `rootfs/` a medias.

### Borrado seguro

`FileOps.deleteTreeNoFollow` usa `Files.walkFileTree` sin `FOLLOW_LINKS`: si un proyecto contiene un symlink hacia el rootfs, al borrar el proyecto solo se elimina el enlace. El mismo helper se usa para borrar el rootfs y archivos temporales.

---

## 5. Capa proot

### 5.1 Binarios nativos y W^X

`jniLibs/<abi>/` contiene:

| Archivo en `jniLibs` | Origen (`ahmed-alnassif/proot` `v26.10.08-a179d3e`) | Se ejecuta como |
| --- | --- | --- |
| `libproot.so` | `proot` | `nativeLibraryDir/libproot.so` |
| `libproot-loader.so` | `loader` | `PROOT_LOADER` |
| `libproot-loader32.so` | `loader-m32` (solo ABIs de 64 bits) | `PROOT_LOADER_32` |

Empaquetado: `packaging.jniLibs.useLegacyPackaging = true` → `extractNativeLibs=true` en el manifiesto fusionado → los `.so` se extraen a `nativeLibraryDir`, donde SELinux permite `execute` sobre `apk_lib_file`.

**W^X en Android 10+:** las apps con `targetSdk >= 29` no pueden hacer `execve()` sobre archivos de su directorio de datos (el dominio SELinux `untrusted_app_29+` no tiene `execute` sobre `app_data_file`). Por eso los ejecutables que lanza la app (`proot` y su *loader*) son librerías nativas de la APK. El *loader* de PRoot (`PROOT_LOADER`) es quien carga y ejecuta los ELF invitados (bash, agentes, etc.) que viven en `filesDir/linux/rootfs`. La build usada enlaza `talloc` de forma estática: `libproot.so` solo depende de `libc.so` y `libdl.so` del sistema.

### 5.2 Línea de comandos

`ProotLauncher.oneShotCommand()` construye:

```
<prootPath>
  [--link2symlink] [-L en Debian]              # ambas distros (ver 5.4)
  --kill-on-exit
  --rootfs=<filesDir>/linux/rootfs
  --bind=/dev --bind=/proc --bind=/sys
  --bind=<tmpDir>:/tmp
  --bind=<projectsDir>:/root/projects
  -0
  -w <workingDirGuest>
  /usr/bin/env -i HOME=/root USER=root LOGNAME=root LANG=C.UTF-8 LC_ALL=C.UTF-8
                 TERM=<term> COLORTERM=truecolor PATH=<GUEST_PATH>
                 NPM_CONFIG_PREFIX=/usr/local [EXTRA=VALUE...]
  /bin/bash -lc '<script>'                    # loginShell=true
  # o /bin/sh -c '<script>' durante el bootstrap previo a bash
```

Entorno **del proceso proot** (no del guest): `PROOT_TMP_DIR=<tmpDir>`, `PROOT_LOADER=<nativeLibraryDir>/libproot-loader.so` y, si existe, `PROOT_LOADER_32=<nativeLibraryDir>/libproot-loader32.so`.

El doble entorno es intencionado: proot necesita sus variables en su propio proceso, pero el payload arranca con `/usr/bin/env -i` para tener un entorno limpio y conocido sin fugas del host. `--kill-on-exit` evita procesos huérfanos cuando el comando termina o proot muere. `-0` hace creer al guest que es root (ficheros propiedad de root, sin `setresuid` real).

`GUEST_PATH`:

```
/root/.opencode/bin:/root/.grok/bin:/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
```

### 5.3 Descarga y extracción

- **Alpine Linux 3.22.5** (fijado a propósito): `https://dl-cdn.alpinelinux.org/alpine/v3.22/releases/<arch>/alpine-minirootfs-3.22.5-<arch>.tar.gz` con mirrors de respaldo (`mirrors.edge.kernel.org`, `ftp.halifax.rwth-aachen.de`). La versión está fijada porque **Alpine 3.23+ trae apk-tools 3**, que usa `execveat()` de una forma que proot no soporta y haría fallar `apk add`.
- **Debian 12 bookworm**: se consulta `https://images.linuxcontainers.org/meta/1.0/index-user`, se elige la línea más reciente `debian;bookworm;<arch>;default;…` y se descarga `<ruta>/rootfs.tar.xz` del mismo índice. Arquitecturas: `arm64`, `armhf`, `amd64` (no hay `i386` para bookworm: en `x86` solo se ofrece Alpine).
- `RootfsDownloader` usa `HttpURLConnection`, escribe a `.part`, informa progreso por porcentaje, prueba URLs en orden y borra el `.part` si falla o se cancela.
- `TarExtractor` usa Commons Compress (`TarArchiveInputStream` + `GzipCompressorInputStream`/`XZCompressorInputStream`). Detalles críticos:
  - **Nunca escribe a través de un symlink.** Cada componente padre se resuelve dentro del directorio destino (máx. 40 saltos); un enlace absoluto como `abs -> /tmp` se interpreta dentro del rootfs, y un enlace relativo que escape (`../../..`) hace que la entrada se descarte. Un `bin -> usr/bin` legítimo sigue funcionando.
  - Hardlinks: intenta `Files.createLink`; si el kernel lo rechaza, copia el archivo y aplica permisos.
  - Preserva el bit de ejecución a partir del modo tar (`mode & 0o111`).
  - Rechaza `..`, NUL y entradas vacías; las rutas absolutas se relativizan a la raíz.
- **Configuración tras extraer** (`RootfsInstaller.configure`):
  - `etc/resolv.conf` se reemplaza por un archivo regular (`8.8.8.8`, `1.1.1.1`, `8.8.4.4`) porque las imágenes LXC lo traen como symlink a `/run/systemd/resolve/...` inexistente bajo proot. `etc/hosts` ídem.
  - Debian: directorios de apt/dpkg, `force-unsafe-io` (evita fsync por archivo), `APT::Sandbox::User "root";` (en perfiles de trabajo Android bloquea el `setresuid` a `_apt`), y flags `--link2symlink -L` (dpkg usa hardlinks que Android rechaza dentro del sandbox; `-L` corrige el `lstat` de los symlinks emulados).
  - Alpine: `etc/apk/repositories` con `main` + `community` del mirror activo; se reescribe y se reintenta `apk add` con los demás mirrors si falla.
  - `GuestBootstrap.ensure()`: perfil de PATH, `probe.sh`, puntos de montaje (`/root/projects`, `/tmp`, `/usr/local/bin`, `/root/.local/bin`).

### 5.4 Paquetes base

**Debian** (`apt-get update -qq` + `apt-get install -y -qq --no-install-recommends`):

`bash ca-certificates curl wget git python3 python3-pip python3-venv tar xz-utils unzip zip less nano coreutils findutils procps jq ripgrep openssh-client`

**Alpine** (`apk add --no-cache --no-progress --no-scripts`):

`bash ca-certificates curl wget git python3 py3-pip tar xz unzip zip coreutils findutils procps-ng jq ripgrep less nano ncurses-terminfo-base openssh-client-default nodejs npm gcompat`

- `openssh-client-default` es el paquete real de Alpine 3.22 que provee `ssh`/`scp` (el nombre virtual es `openssh-client`).
- **Por qué Alpine también usa `--link2symlink`:** en un móvil real `apk add` instalaba los 91 paquetes pero terminaba con «1 error; 164 MiB in 91 packages». El paquete `unzip` de Alpine contiene un hardlink (`usr/bin/zipinfo` → `usr/bin/unzip`); Android bloquea `link()` en el almacenamiento de la app, así que sin la extensión de proot `apk` marca `unzip` como `broken_files`, cuenta 1 error y los reintentos con otros mirrors fallan igual. Con `--link2symlink` proot emula el hardlink como symlink. Debian necesita además `-L` por dpkg/apt.
- Node.js/npm se instala en Alpine siempre y en Debian **solo cuando un agente lo necesita**: `AgentManager` antepone un guard a cada comando `npm …` que instala `nodejs npm` si faltan.
- El bootstrap se ejecuta con `/bin/sh -c` (`loginShell = false`) hasta que bash existe; luego `GuestBootstrap.ensure()` y se escribe el marcador.

### 5.5 Salud real

`EnvironmentManager.checkHealth()`:

1. Lee el marcador; sin él → `NotInstalled`.
2. Comprueba que existan `libproot.so` y `libproot-loader.so`.
3. Ejecuta `printf 'FLATWORM_OK\n'` con proot (timeout 40 s).
4. Solo si la salida contiene `FLATWORM_OK` → `Ready(marker)`. Si no → `Broken(detalle)`.

Esto se usa al abrir la app, al pulsar «Comprobar», y en cada arranque del servicio.

---

## 6. PATH, shells de login y agentes

### 6.1 Por qué falla el PATH «obvio»

Cada instalador oficial coloca el binario en un directorio distinto:

| Agente | Binario | Ruta típica |
| --- | --- | --- |
| OpenCode | `opencode` | `/root/.opencode/bin/opencode` |
| Claude Code | `claude` | `/root/.local/bin/claude` (a veces solo `/root/.local/share/claude/versions/<v>`) |
| Antigravity CLI | `agy` | `/root/.local/bin/agy` |
| Grok CLI | `grok` | `/root/.grok/bin/grok` |
| Codex CLI | `codex` | `/usr/local/bin/codex` (npm) |

`bash -l` reconstruye `PATH` desde `/etc/profile`, descartando el PATH inyectado. Y los instaladores suelen saltarse escribir en `.bashrc` si su directorio ya estaba en `PATH` durante la instalación. Resultado: el binario existe pero «no se encuentra».

### 6.2 Solución en tres capas

1. **Inyección en el entorno de proot:** `GUEST_PATH` y `NPM_CONFIG_PREFIX=/usr/local` en cada ejecución (one-shot y PTY).
2. **Perfiles de shell:** `GuestBootstrap` copia `assets/guest/etc/profile.d/10-flatworm-path.sh` (antepone cada dir de agentes si no está), crea `/root/.bash_profile` si no existe (carga `profile.d`, `.profile`, `.bashrc`) y añade un bloque idempotente `# >>> flatworm >>>` a `.profile`, `.bashrc` y `.bash_profile`. `NPM_CONFIG_PREFIX=/usr/local` garantiza que `npm i -g` deje los enlaces en `/usr/local/bin` (en PATH).
3. **Enlaces y lanzamiento por ruta absoluta:** tras cada sondeo, `AgentManager.linkIntoLocalBin()` crea (si no hay un archivo real) un symlink en `/root/.local/bin/<binario>` apuntando al binario resuelto. Al abrir una pestaña de agente, `TerminalLaunch.Agent` lleva la **ruta absoluta** resuelta y el script de la sesión la ejecuta entrecomillada; al salir del agente hace `exec /bin/bash -l` para dejar un shell utilizable.

### 6.3 Sondeo en vivo (`fw_probe`)

`assets/guest/usr/local/lib/flatworm/probe.sh` se ejecuta dentro de un `bash -lc` en proot y emite líneas:

```
FW_PROBE<TAB>id<TAB>OK|UNUSABLE|MISSING<TAB>ruta<TAB>detalle
```

Para cada agente:

1. Si es `claude` y no existe `/root/.local/bin/claude` pero sí `/root/.local/share/claude/versions/`, enlaza la versión más alta (`sort -V`).
2. Busca el binario con `command -v` (PATH real del shell de login) y, si no, en sus `fallbackPaths` absolutos. Debe ser archivo y ejecutable (`-f` y `-x`).
3. Ejecuta `timeout 25 <bin> --version </dev/null 2>&1` y captura el primer renglón.
   - rc 0 → `OK` (instalado y funcional).
   - rc ≠ 0 → `UNUSABLE` (existe pero no corre: típico binario glibc en Alpine).
   - no encontrado → `MISSING`.
4. `AgentManager.parseProbeOutput()` (función pura, testeada) mapea las líneas a `AgentStatus(INSTALLED | UNUSABLE | MISSING | UNKNOWN)`; las entradas sin línea quedan `UNKNOWN`, nunca se adivinan.

Se sondean **todos** los agentes del catálogo en una sola invocación de proot (una por agente en instalaciones individuales). El estado nunca se guarda en disco: se recalcula al entrar en Proyectos, al pulsar «Comprobar», tras cada instalación y en el servicio de arranque.

### 6.4 Instalación con estrategias y verificación

`AgentSpec` define una lista ordenada de instaladores por distro. `AgentManager.install()`:

1. Ejecuta el comando con `set -o pipefail` en un `bash -lc` (timeout 900 s); si empieza por `npm`, antepone el guard de Node.js.
2. Registra el final de stdout/stderr y el código de salida en el log (solo informativo).
3. **Sondea el agente**. Si no queda `INSTALLED`, pasa a la siguiente estrategia (p. ej. script oficial → npm).
4. Devuelve el `AgentStatus` final y el detalle del último fallo.

| Agente | Debian (en orden) | Alpine (en orden) |
| --- | --- | --- |
| OpenCode (estable) | `curl -fsSL https://opencode.ai/install \| bash` → `npm install -g opencode-ai` | `npm install -g opencode-ai` → script oficial |
| OpenCode (nightly) | `rm -f /root/.opencode/bin/opencode /root/.local/bin/opencode; npm install -g @opencode/cli@2` → `rm -f /usr/local/bin/opencode /root/.local/bin/opencode; curl -fsSL https://opencode.ai/v2/install \| bash` | igual que Debian (ambas estrategias) |
| Claude Code | `curl -fsSL https://claude.ai/install.sh \| bash` → `npm install -g @anthropic-ai/claude-code` | npm → script oficial |
| Antigravity CLI | `curl -fsSL https://antigravity.google/cli/install.sh \| bash` | *(no disponible: el binario exige glibc)* |
| Grok CLI | `curl -fsSL https://x.ai/cli/install.sh \| bash` → `npm install -g @xai-official/grok` | npm → script oficial |
| Codex CLI | `npm install -g @openai/codex` | `npm install -g @openai/codex` |

Un instalador puede devolver 0 sin haber dejado nada útil (p. ej. `curl | bash` con la descarga caída): por eso el éxito depende exclusivamente del sondeo posterior.

En nightly, el `AgentSpec` de OpenCode lleva `requiredVersionRegex = "^opencode v2\\.[0-9]+\\.[0-9]+"` y `requiredVersionHint = "se requiere OpenCode V2 (2.x)"`. `AgentManager.buildProbeScript` los pasa a `fw_probe` en un subshell (`FW_VERSION_REGEX=…; FW_VERSION_HINT=…; fw_probe …`), de modo que el env no se filtra al siguiente agente. `probe.sh` ejecuta `<bin> --version` y, si la primera línea no casa, emite `UNUSABLE` con el detalle `se requiere OpenCode V2 (2.x): <línea>`; nunca da por bueno un binario V1. `AgentManager.requiresNode` detecta `npm install` aunque vaya precedido de `rm -f …;` para aplicar el guard de Node.js en Debian. El resto del catálogo no cambia.

---

## 7. Proyectos

- `ProjectStore.list()` lista `projectsDir` sin seguir symlinks, ignorando ocultos (`.…`). Todo lo que el usuario cree desde la terminal dentro de `/root/projects` aparece al volver a Proyectos (se refresca en `ON_RESUME` y al volver de la terminal).
- `ProjectRules.validate()` (puro, testeado): no vacío, ≤ 64 caracteres, sin `/`, `\`, caracteres de control, sin empezar por `.`, sin duplicados ignorando mayúsculas/minúsculas (salvo renombrar el mismo proyecto cambiando solo mayúsculas).
- **Crear:** valida, `mkdirs`, refresca y abre directamente la terminal nueva.
- **Renombrar:** cierra primero todas las sesiones del proyecto (su `cwd` deja de existir), valida, `Files.move`, refresca.
- **Eliminar:** cierra sesiones, confirma nombrando el proyecto y el número de sesiones abiertas, borra con `deleteTreeNoFollow`.
- La fila muestra `/root/projects/<nombre>` y, si hay pestañas vivas, «N sesión(es)» con punto verde; tocar abre el proyecto **reanudando** sus pestañas existentes.

---

## 8. Terminal y sesiones

### 8.1 Piezas

- **Termux `terminal-emulator` + `terminal-view` `v0.118.3`** (AAR locales en `app/libs/`, Apache-2.0): `TerminalSession` abre el PTY vía JNI (`libtermux.so`, `forkpty` + `execvp`) y mantiene un emulador VT con scrollback; `TerminalView` dibuja la rejilla y gestiona teclado, selección, gestos y mouse reporting. El AAR de `terminal-emulator` está reempaquetado con `libtermux.so` compilado desde `termux.c` (upstream v0.118.3) con el NDK r29: sus segmentos LOAD de 64 bits quedan alineados a 16 KB (el artefacto original de JitPack usaba 4 KB, lo que rompe en dispositivos Android 15+ con páginas de 16 KB). Las AAR viven en el repo, por lo que el build no depende de JitPack.
- `ProotLauncher.interactiveCommand()` devuelve `shellPath = libproot.so`, `args = argv completo` (incluido `argv[0]`, porque el JNI pasa `args` tal cual a `execvp`) y `env = [PROOT_LOADER=…, PROOT_TMP_DIR=…, PROOT_LOADER_32=…]`. El `cwd` del proceso nativo es `filesDir/linux`; el directorio de trabajo real lo fija proot con `-w /root/projects/<proyecto>`.
- Script de la sesión:
  - Shell: `exec /bin/bash -l` (login interactivo).
  - Agente: `'<ruta absoluta del binario>'; exec /bin/bash -l`. El agente hereda el PTY (TUIs a pantalla completa funcionan); al salir queda un bash en el mismo directorio.
- Un `TerminalSession` por pestaña, con `transcriptRows = 4000` y su propio `TabSessionClient`. El emulador y su contenido viven en la sesión, no en la vista: al cambiar de pestaña o rotar se crea/adjunta otra `TerminalView` y se llama a `attachSession()`.

### 8.2 `TerminalSessionManager`

- Estado en memoria: `tabsByProject`, `activeByProject`, `lastViewedAt`, `visibleProject`, y `tabs: StateFlow<Map<String, List<TerminalTabInfo>>>`.
- Operaciones (siempre en el hilo principal): `createTab`, `closeTab`, `closeProjectTabs`, `closeAllTabs`, `attachView`/`detachView`, `write`, `sendLine`, `setVisibleProject`, `setActiveTab`, `reapIdleSessions`.
- `attachView` guarda una `WeakReference<TerminalView>`; `TabSessionClient.onTextChanged` llama a `view.onScreenUpdated()` (pintado coalescido por la propia vista) y `onSessionFinished` marca la pestaña como `exited` y publica el estado.
- **Cierre de pestaña:** si la sesión sigue viva se pide confirmación. Al confirmar: `SIGHUP` al grupo de proot, `TerminalSession.finishIfRunning()` (SIGKILL al líder de sesión), lo que provoca que el kernel envíe SIGHUP al grupo de foreground del PTY; `--kill-on-exit` limpia los trazados restantes.
- **Reaper:** cada 60 s cierra las pestañas de proyectos que llevan más de 1 h sin abrirse y que no son el proyecto visible. Es el único cierre automático.
- **Volver atrás** (`BackHandler`) solo saca la terminal de pantalla: las pestañas siguen ejecutándose y el contador del proyecto lo refleja.

### 8.3 Entrada

- **Barra de sesión compacta:** una sola fila de 46dp con atrás + chips redondeados por pestaña (punto de estado, nombre, `×`) + menú `+` (nueva shell o agente instalado), al estilo de Kai Build. Sustituye al antiguo header de dos filas para dar más filas al terminal.
- **Tamaño de fuente:** `TerminalView.setTextSize()` acaba en `TerminalRenderer` → `Paint.setTextSize(textSize)` con **píxeles crudos** (el javadoc dice dp, pero no escala). `TerminalViewClientImpl` guarda el tamaño en sp (`13sp` por defecto) y lo convierte con `TypedValue.applyDimension(COMPLEX_UNIT_SP, sp, displayMetrics)` antes de llamar a `setTextSize(px)`. En un móvil de ~411dp eso da ~50 columnas: OpenCode oculta su sidebar de escritorio y usa el layout compacto centrado (logo + prompt), legible.
- **Modo teclado (por defecto):** la `TerminalView` recibe el IME; un toque enfoca y muestra el teclado. `TerminalViewClientImpl` implementa `readControlKey()`/`readAltKey()` con los latches de `TerminalModifiers` y `onCodePoint()` aplica Ctrl/Alt una sola vez (transforma el punto de código, escribe los bytes y consume los latches).
- **Fila de teclas:** estilo Kai Build: barra `#151515`, teclas planas `#262626` de 38 dp y radio 9 dp, etiquetas mono 14 sp `#D2D2D2`, separación 7 dp, separadores 1×20 dp `#2E2E2E`; orden `ctrl`, `esc`, `tab` │ `←`, `↑`, `↓`, `→` │ `alt` (scroll horizontal) y fijos a la derecha la tecla de modo (lápiz outlined) y `Enter` verde profundo `#184A1C` de 56×38 dp con flecha de retorno dibujada en Canvas. Flechas `← ↑ ↓ →` con cola, dibujadas en Canvas. `TerminalKeys.kt` codifica:
  - Ctrl: `a-z`/`A-Z` → 1..26; `[ \ ] ^ _ / ?` → 27..31 / 127; espacio → NUL; Alt antepone `ESC`.
  - Flechas: `ESC [ A/B/C/D`, o `ESC O A/B/C/D` si la app activó el modo cursor de aplicación (`isCursorKeysApplicationMode()`), o `ESC [ 1 ; m X` con modificadores (m = 1 + Alt·2 + Ctrl·4).
- **Modo línea:** un `OutlinedTextField` sobre la fila de teclas; al enviar manda la línea + `\r`. Útil para prompts largos con autocorrección; el borrador se conserva por pestaña.
- **Zoom:** pinza → `onScale` ajusta el tamaño en sp (9–22 sp), lo convierte a px y recalcula filas/columnas; el valor se conserva entre pestañas/rotaciones con `rememberSaveable`.
- **Geometría:** `TerminalView.onSizeChanged → updateSize()` llama a `TerminalSession.updateSize(cols, rows, …)` que hace `TIOCSWINSZ` + `SIGWINCH`. Al rotar o abrir el teclado (`imePadding()`), las apps TUI se reajustan.

### 8.4 Ciclo de vida

- **Rotación:** la Activity se recrea, el ViewModel y `AppContainer` no. La vista nueva se adjunta a la misma `TerminalSession`; el contenido y el proceso siguen.
- **Salir de la app:** el servicio en primer plano mantiene el proceso con prioridad; si Android lo mata, los PTY mueren con él. El rootfs y los proyectos persisten; al reabrir se vuelve a `Projects` (las pestañas no se restauran).
- **Proceso huérfano:** al morir el líder de sesión del PTY (proot), el kernel manda SIGHUP al grupo de foreground; `--kill-on-exit` cubre la salida normal.

---

## 9. Arranque automático, servicio y batería

### 9.1 Flujo

```
BOOT_COMPLETED / MY_PACKAGE_REPLACED / QUICKBOOT_POWERON
        │
        ▼
BootReceiver.onReceive()
  ├─ si !prefs.bootAutostart() → estado STOPPED y fin
  └─ FlatwormForegroundService.start(ACTION_BOOT)
        │
        ▼
ForegroundService.onStartCommand()
  ├─ promote(STARTING)  ← startForeground en < 5 s (ServiceCompat + tipo)
  ├─ serviceStatus.update(STARTING)
  └─ coroutine (IO): EnvironmentManager.checkHealth()
         ├─ NotInstalled → WAITING  "Entorno Linux no instalado…"
         ├─ Broken       → ERROR    "Entorno dañado: …"
         └─ Ready        → probeAgents() → ACTIVE "Debian 12 (bookworm) · 2 agentes listos"
     → actualiza ServiceStatusRepository y la notificación
```

- `ServiceStatusRepository` persiste fase, mensaje, timestamps de último cambio, última comprobación y último arranque en `SharedPreferences` y expone `StateFlow<ServiceStatus>`; la UI lo colecciona siempre (píldora en Setup/Proyectos, hoja de servicio global).
- La notificación (canal `flatworm_service`, importancia baja, ongoing, `onlyAlertOnce`, acción «Comprobar») se reconstruye con cada cambio de estado. `START_STICKY` reinstaura el servicio si el sistema lo mata; con intent nulo se vuelve a promover y comprobar.
- `onDestroy` publica `STOPPED`. Desactivar «Iniciar al encender» detiene el servicio con `stopService` y desactiva el arranque en `BootReceiver`.

### 9.2 Tipo de foreground service: `specialUse`

En el manifiesto:

```xml
<service android:name=".service.FlatwormForegroundService"
         android:exported="false"
         android:foregroundServiceType="specialUse">
  <property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"
            android:value="Entorno Linux local (proot) y comprobación de arranque" />
</service>
```

Motivo: Android 15 prohíbe lanzar desde `BOOT_COMPLETED` los tipos `dataSync`, `camera`, `mediaPlayback`, `phoneCall`, `mediaProjection` y `microphone`; `specialUse` no está en esa lista. Se declara el permiso `FOREGROUND_SERVICE_SPECIAL_USE` (API 34+) y se pasa el tipo a `ServiceCompat.startForeground` en API 34+.

### 9.3 Restricciones de fondo (Android 12–16) y qué hace Flatworm

| Restricción | Efecto | Mitigación en Flatworm |
| --- | --- | --- |
| Android 12+: arranque de FGS desde segundo plano | `ForegroundServiceStartNotAllowedException` | El arranque viene de `BOOT_COMPLETED` (exento) o de la app en primer plano; cualquier fallo se captura y se publica como `ERROR` |
| Android 13+: permiso runtime `POST_NOTIFICATIONS` | Sin permiso, la notificación del FGS no se ve en la bandeja | Se solicita al abrir la app (API 33+); el servicio funciona igual y la hoja de servicio indica el estado |
| Android 14+: tipo obligatorio de FGS + permiso de tipo | Excepción si falta | `specialUse` + `FOREGROUND_SERVICE_SPECIAL_USE` |
| Android 15: límites de 6 h para `dataSync`, bloqueo de tipos desde `BOOT_COMPLETED` | El servicio muere o no arranca | Tipo `specialUse` |
| Doze / App Standby / Optimización de batería | Retrasa o mata el proceso | Se guía al usuario para marcar «Sin restricciones» (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`) y se muestra un aviso persistente en Proyectos mientras siga activa |
| ROMs de fabricante (MIUI, EMUI, One UI, ColorOS, Funtouch…) | Matan procesos en segundo plano o bloquean autoarranque | `BatteryHelper.manufacturerHint()` muestra la ruta concreta; botones a «Ajustes de la app» y a la exención de batería; recordatorio de bloquear la tarjeta en Recientes |
| Force-stop manual del usuario | La app queda en estado *stopped*; no recibe `BOOT_COMPLETED` | No hay solución programática; se documenta y se indica abrir la app tras reiniciar |
| Android 13+: `BOOT_COMPLETED` llega tras el desbloqueo (almacenamiento con credenciales) | El servicio arranca después de desbloquear | Aceptable: el rootfs está en almacenamiento cifrado por credenciales |

No se usan alarmas exactas, JobScheduler ni `REQUEST_INSTALL_PACKAGES`. No hay forma de garantizar supervivencia: el servicio mejora la prioridad y la exención de batería reduce mucho las muertes, pero el usuario siempre puede verse afectado por el LMK.

---

## 10. Dependencias, permisos y manifiesto

### 10.1 Versiones

- Gradle **8.14.3**, Android Gradle Plugin **8.13.2**, Kotlin **2.2.21**, plugin Compose **2.2.21**.
- `compileSdk = 36`, `targetSdk = 36`, `minSdk = 26` (necesario para `NotificationChannel` y el comportamiento moderno de FGS).
- Compose BOM **2025.09.01** (UI, Foundation, Material 3), Activity Compose **1.11.0**, Lifecycle **2.9.4**, Core KTX **1.17.0**, Material Icons Core **1.7.8**, Coroutines **1.10.2**.
- `terminal-view-v0.118.3.aar` + `terminal-emulator-v0.118.3.aar` en `app/libs/` (Apache-2.0; la segunda con `libtermux.so` 16 KB-aligned recompilado con NDK r29; `androidx.annotation` llega ya por AndroidX).
- `org.apache.commons:commons-compress:1.27.1`, `org.tukaani:xz:1.10`.
- `com.google.zxing:core:3.5.3` (Apache-2.0; solo lo usa el panel nightly para el QR de emparejamiento).
- JUnit **4.13.2** (tests JVM).
- **Flavors:** `flavorDimensions += "channel"` con `stable` (`BuildConfig.NIGHTLY=false`, `applicationId` `dev.flatworm.app`) y `nightly` (`BuildConfig.NIGHTLY=true`, `applicationIdSuffix ".nightly"` → `dev.flatworm.app.nightly`, `versionNameSuffix "-nightly"`, `src/nightly/res/values/strings.xml` con `app_name = Flatworm Nightly`). Cada flavor tiene su propio directorio de datos/rootfs/prefs/proyectos. `assembleDebug` de AGP compila ambos flavors; `testDebugUnitTest` y `lintDebug` son alias que ejecutan stable + nightly.

### 10.2 Permisos

| Permiso | Tipo | Uso |
| --- | --- | --- |
| `INTERNET` | normal | Descargas y agentes |
| `RECEIVE_BOOT_COMPLETED` | normal | `BootReceiver` |
| `FOREGROUND_SERVICE` | normal | Servicio |
| `FOREGROUND_SERVICE_SPECIAL_USE` | normal | Tipo del servicio |
| `POST_NOTIFICATIONS` | runtime (33+) | Notificación del servicio |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | normal | Abrir el diálogo de exención |
| `ACCESS_NETWORK_STATE` | normal | `ConnectivityManager`/`LinkProperties` para la IPv4 Wi-Fi (nightly, sin ubicación) |
| `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE` | normal | `WifiManager.WifiLock` mientras el servidor nightly está activo |
| `WAKE_LOCK` | normal | `PowerManager` `PARTIAL_WAKE_LOCK` mientras el servidor nightly está activo |

Los permisos nuevos son normales (sin diálogo runtime), compartidos por ambos flavors en el manifiesto común, pero la estable no usa esa lógica (`BuildConfig.NIGHTLY == false`): no registra callbacks, no adquiere locks y no muestra el panel.

`androidx.core` añade automáticamente `dev.flatworm.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (permiso propio de la app, sin privilegio).

### 10.3 Manifiesto (resumen)

- `MainActivity`: `exported=true`, `launchMode=singleTask`, `windowSoftInputMode=adjustResize`; edge-to-edge con `enableEdgeToEdge` y barras oscuras.
- `BootReceiver`: `exported=true` con filtro `BOOT_COMPLETED`, `QUICKBOOT_POWERON`, `MY_PACKAGE_REPLACED`.
- `FlatwormForegroundService`: `exported=false`, `foregroundServiceType=specialUse`; subtipo `Entorno Linux local (proot), comprobación de arranque y servidor OpenCode en LAN`.
- `allowBackup=false` (el rootfs puede ser grande y contiene credenciales de agentes), `usesCleartextTraffic=false`.
- `packaging.jniLibs.useLegacyPackaging = true` → `extractNativeLibs=true` en el manifiesto fusionado.

---

## 11. Limitaciones reales

### De Android / SELinux / W^X
- **W^X:** una app `targetSdk >= 29` no puede ejecutar archivos de su directorio de datos; por eso proot y su loader son `lib*.so` en `nativeLibraryDir` y el loader ejecuta a los invitados. Si el loader no está o la ABI no coincide, `checkHealth()` devuelve `Broken`.
- **Páginas de 16 KB (Android 15+):** `libproot.so` / `libproot-loader.so` (NDK r29) y el `libtermux.so` recompilado tienen sus segmentos LOAD de 64 bits alineados a 16 KB. En ABIs de 32 bits la alineación es de 4 KB, que es lo que usan esos dispositivos.
- Algunos fabricantes restringen `ptrace`/seccomp en sus kernels; proot depende de `ptrace`. No hay garantía universal. (El binario incluye el soporte de seccomp de Termux; si un dispositivo concreto falla, el síntoma es un `Broken` con el error de proot).
- SELinux y el kernel siguen aplicando sus reglas: `protected_hardlinks` impide hardlinks reales (de ahí `--link2symlink`), `hidepid=2` oculta procesos de otros UID en `/proc`, y `link()` sigue prohibido para sockets (`ssh` ControlMaster no funciona).
- El *force-stop* del usuario desactiva el arranque automático hasta la siguiente apertura.
- El LMK puede matar el proceso aunque haya FGS; las sesiones de terminal y los agentes en marcha se pierden (el rootfs, los proyectos y la configuración no).

### De proot / Linux invitado
- proot es una capa de espacio de usuario: no hay namespaces reales ni montajes reales; es aislamiento de conveniencia, no una frontera de seguridad frente a código malicioso que escape de sus syscalls interceptados.
- Syscalls modernos pueden fallar: Alpine ≥ 3.23 (`execveat` de apk-tools 3) queda excluida; algunas apps con io_uring, seccomp propio o `clone3` pueden no arrancar.
- Debian no tiene imagen `i386` en el índice LXC: en `x86` de 32 bits solo Alpine. En `armeabi-v7a` Debian usa `armhf`.
- Alpine usa musl: Antigravity CLI exige glibc y no está disponible; otros instaladores oficiales pueden caer al método npm como alternativa.
- Los agentes se descargan de sus servidores oficiales; Flatworm no fija versiones de agentes ni asume responsabilidad sobre sus scripts. El primer arranque necesita red.
- Los binarios de proot incluidos provienen de un build de terceros (`ahmed-alnassif/proot`, release fijado y verificado por SHA-256 en `scripts/fetch-proot.sh`).

### De la app
- Un agente solo se lanza desde el menú `+` si el último sondeo lo dio por `INSTALLED`; si el binario se rompe después, la pestaña caerá a bash y el siguiente sondeo lo marcará `UNUSABLE`.
- El modo línea no implementa bracketed paste; el historial de scrollback no se persiste entre procesos.
- El reaper cierra sesiones tras 1 h sin abrir el proyecto; no hay opción para desactivarlo desde la UI.
- **Nightly OpenCode LAN:** el servidor solo puede vivir mientras el foreground service `specialUse` siga vivo; un force-stop manual o un OEM agresivo lo detiene (al abrir la app se recupera si el ajuste sigue activo). Solo acepta IPv4 Wi-Fi (no IPv6, no Ethernet/USB), no usa OpenTunnel/`pair --remote`, y el QR/enlace caduca a los 5 minutos. El WakeLock parcial + WifiLock consumen batería mientras está activo. La build nightly es debug y se publica como prerelease.
- Las pruebas en dispositivo físico están pendientes (ver README, «Verificación realizada», y `docs/PRUEBA-MANUAL-NIGHTLY.md`).

---

## 12. Flujo de datos de una instalación

```
SetupScreen ── Instalar ──► ViewModel.install()
  └─ EnvironmentManager.installFresh(distro, abi, agentIds)   [Mutex]
       ├─ RootfsInstaller.installBase()
       │    ├─ Download     (Alpine mirror / LXC index + rootfs.tar.xz)
       │    ├─ Extract      (TarExtractor seguro)
       │    ├─ Configure    (DNS, apt/apk, profile.d, probe.sh, puntos de montaje)
       │    ├─ BasePackages (apt-get / apk add con fallback de mirrors)
       │    └─ writeMarker(install.properties)
       └─ por cada agente seleccionado
            ├─ AgentManager.install(): estrategia → comando → probeOne()
            └─ InstallStep.Agent(INSTALLING | VERIFYING | INSTALLED | FAILED)
  ◄── InstallSummary(installedAgents, failedAgents, statuses)
ViewModel: environment=READY, screen=Projects, agents=statuses, aviso si fallos
            → refreshProjects(), refreshEnvironmentInfo(), syncServiceStart()
```

Cualquier excepción o cancelación en `installBase` ejecuta `wipeSync()` bajo `NonCancellable`: nunca queda un rootfs a medias con marcador.

---

## 13. Verificación

- **Tests JVM** (`./gradlew testDebugUnitTest`, ejecuta `testStableDebugUnitTest` + `testNightlyDebugUnitTest`): **46 tests por flavor** (44 se ejecutan siempre; 2 `RealRootfsExtractionCheck` se saltan salvo que se definan `FLATWORM_TEST_ALPINE_TARBALL` y `FLATWORM_TEST_DEBIAN_TARBALL`). Cubren reglas de nombres, tabla de ABIs, codificación de teclas, parser `FW_PROBE`, extracción tar.gz/tar.xz con symlinks/hardlinks, protección frente a traversal/symlinks maliciosos, flags de proot por distro (`DistroTest`), y (nightly/OpenCode) validación IPv4 y selección de IP Wi-Fi, settings/scripts LAN-only (`remote false`, sin `--remote`), holder/cleanup/centinela de parada, parseo de `/api/info` y del enlace `pair`, rechazo de V1 en el sondeo, contraseña aleatoria, backoff, estado/notificación y matriz QR ZXing.
- **Extracción real:** `alpine-minirootfs-3.22.5-aarch64.tar.gz` y `debian bookworm arm64 rootfs.tar.xz` extraídos con `TarExtractor` (checks opt-in en verde).
- **Simulación de bootstrap en host x86_64 con proot estático:** `apk add --no-cache --no-progress` con la lista exacta de Alpine 3.22.5 (91 paquetes, OK; HTTPS con curl verificado), `apt-get update && apt-get install` con la lista exacta de Debian bookworm (OK), PATH de login con el snippet de `profile.d`, y `fw_probe` detectando `OK`, `UNUSABLE`, `MISSING` y enlazando el binario versionado de Claude. Un barrido de los 91 `.apk` descargados encontró un único hardlink en todo el conjunto: `unzip` (`usr/bin/zipinfo` → `usr/bin/unzip`).
- **Dispositivo real (v0.1.1 → v0.1.3):** el Setup Alpine falló en un móvil Android con «1 error; 164 MiB en 91 packages». La v0.1.2 probó `--no-scripts` sin éxito; la causa real era el hardlink de `unzip` sin `--link2symlink` en proot. Corregido en v0.1.3 añadiendo `--link2symlink` a `Distro.ALPINE.prootArgs` y revirtiendo `--no-scripts`. Pendiente de confirmar el Setup completo en dispositivo.
- **Dispositivo real (v0.1.4):** OpenCode se veía con fuente ~4,7sp y sidebar de escritorio recortado porque `setTextSize` recibía 13 px en vez de 13sp. Corregido con conversión sp→px, barra de sesión única y fila de teclas reordenada; pendiente de confirmar el aspecto en dispositivo.
- **Compilación:** `./gradlew assembleDebug` produce `app/build/outputs/apk/stable/debug/app-stable-debug.apk` (~13,5 MB, `dev.flatworm.app`) y `app/build/outputs/apk/nightly/debug/app-nightly-debug.apk` (~13,5 MB, `dev.flatworm.app.nightly`) con `libproot*.so` y `libtermux.so` para las cuatro ABIs. `lintDebug` (alias de ambos) con 0 errores.
- **CI:** `.github/workflows/android.yml` (estable: tests + lint + APK estable + artefacto; release en tags `v*`) y `.github/workflows/nightly.yml` (cron diario + push a rama `nightly` + manual: tests + lint + APK nightly + artefacto + prerelease `nightly-YYYYMMDD`).
- **Spike OpenCode V2 (v2.6.7) bajo proot + QEMU arm64 y x64 nativo** — evidencia detallada en §14.3.

---

## 14. Canal nightly y servidor OpenCode V2 en LAN

### 14.1 Flavors y aislamiento

- `stable` conserva `dev.flatworm.app`, etiqueta `Flatworm`, versión `0.1.6` (`versionCode 7`), catálogo OpenCode V1 (`opencode-ai` / instalador V1) y todo el comportamiento anterior. `BuildConfig.NIGHTLY=false` desactiva el servidor, sus collectores y el panel.
- `nightly` usa `applicationIdSuffix ".nightly"` (`dev.flatworm.app.nightly`), `versionNameSuffix "-nightly"` (`0.1.6-nightly`), etiqueta `Flatworm Nightly` (`src/nightly/res/values/strings.xml`) y `BuildConfig.NIGHTLY=true`. Android le asigna su propio `filesDir`/`shared_prefs`/`externalFilesDir`, así que rootfs, preferencias, contraseña y proyectos quedan separados de la estable y ambas se instalan a la vez.
- Lo nuevo vive detrás de `BuildConfig.NIGHTLY` o del catálogo nightly: `AgentCatalog.catalog(nightly)`, `OpenCodeServerPanel` en la hoja de servicio, permisos/lógica de red y locks, y el arranque del manager en `BootReceiver`/`FlatwormForegroundService`.
- La UI nightly reutiliza la rampa ink y los componentes unslop existentes: panel `FwPanel` con hairline, punto de estado + texto (sin pills), botones primario off-white / secundario con borde, switch con acento verde, QR como único momento visual sobre tarjeta blanca. Textos en español, sentence case, sin mayúsculas con tracking ni emojis.

### 14.2 Arquitectura del servidor (solo LAN)

```
BootReceiver (BOOT_COMPLETED / MY_PACKAGE_REPLACED)
  └─ si bootAutostart || (NIGHTLY && openCodeServerAutostart) → FlatwormForegroundService (specialUse)
       ├─ onStartCommand: startForeground inmediato + notificación con estado del servidor
       ├─ evaluate(): health check + probe de agentes → ServiceStatusRepository
       ├─ collect(combine(serviceStatus, openCodeDaemon.status)) → notificación
       ├─ FlatwormForegroundService.onDestroy → openCodeDaemon.onServiceDestroyed()
       └─ openCodeDaemon.onServiceStarted()  [solo NIGHTLY]
            ├─ WifiNetworkObserver (ConnectivityManager + LinkProperties, TRANSPORT_WIFI,
            │     NetworkCallback onAvailable/onLost/onLinkPropertiesChanged/onCapabilitiesChanged;
            │     sin permiso de ubicación; selectWifiIpv4 prefiere rangos privados)
            ├─ supervisor (Application scope, loop con eventos + timeouts):
            │     ├─ ajuste apagado → DETENIDO ("Servidor OpenCode desactivado")
            │     ├─ sin IPv4 Wi-Fi → ESPERANDO_WIFI ("En espera de Wi-Fi"), para holder y libera locks
            │     ├─ EnvironmentManager.checkHealth() !Ready → DETENIDO/ERROR, reintenta cada 30 s
            │     ├─ IP cambió → INICIANDO, para holder, reconfigura hostname y arranca
            │     └─ START_SERVER:
            │          1. stopHolderInternal + cleanup idempotente (`opencode service stop`,
            │             kill de holder viejo por marca FLATWORM_OPENCODE_HOLDER en /proc/pid/cmdline)
            │          2. exige `opencode --version` = opencode v2.x.y
            │          3. escribe settings: remote false, hostname <ip>, port 49374, password <secreta>
            │          4. lanza holder proot de larga duración (`--kill-on-exit`):
            │             bash -lc '<holder.sh>' (opencode service start + bucle centinela)
            │          5. sondea `timeout 8 opencode api GET /api/info` hasta ver
            │             {"version":"2.x.y","urls":["http://<ip>:49374"]}
            │          6. ACTIVE → publica URL y mantiene locks; cada 10 s revalida (1 reintento
            │             antes de reiniciar); si falla → ERROR + backoff 3/6/12/24/60 s
            └─ requestPairCode(): bajo demanda `opencode pair --url http://<ip>:49374`
                  → PairLinkParser exige exactamente http://<ip>:49374/auth/connect/<token>
                  → estado en memoria 5 min (sin persistir ni loguear), expira solo
```

- **Estados publicados** (`OpenCodeServerState`): `DETENIDO`, `ESPERANDO_WIFI`, `INICIANDO`, `ACTIVO`, `ERROR`; `OpenCodeServerStatus` lleva mensaje, URL (solo visible en `ACTIVO`) y timestamp. La notificación nightly añade una línea con el estado y, si está activo, `OpenCode LAN: http://<ip>:49374 · consume batería`.
- **Holder y parada limpia:** `opencode service start` lanza un demonio desacoplado (PPID 1) que proot sigue trazando; si proot muere, `--kill-on-exit` mata al demonio, pero un one-shot lo mataría al salir. El holder es un proot de larga duración con `bash -lc` que ejecuta `timeout 45 opencode service start` y luego espera el fichero `/root/.flatworm/stop`. Al parar (ajuste off, Wi-Fi perdido, cambio de IP, `onDestroy`, desinstalación), la app escribe el centinela de forma síncrona; el holder ve el fichero en ~1 s, ejecuta `opencode service stop`, sale y proot limpia sus tracees. Si no sale en 8 s (5 s en destroy), se mata el proceso proot con `destroyForcibly()` y se ejecuta el script de limpieza, que además mata al líder del holder por PID+cmdline y llama a `opencode service stop` (cubre huérfanos de un proceso anterior).
- **Idempotencia:** un único supervisor por manager; `onServiceStarted` repetido solo señala el canal de eventos; antes de cada arranque se ejecuta limpieza y se comprueba que no quede listener; `opencode service start` es idempotente si ya corre; el fichero `holder.pid` se reescribe en cada holder.
- **Red y permisos:** `ACCESS_NETWORK_STATE`; sin permiso de ubicación. `WifiNetworkObserver` usa una petición `TRANSPORT_WIFI` (también detecta Wi-Fi local sin Internet aunque el default sea datos móviles) y `allNetworks` con `@Suppress("DEPRECATION")`. `selectWifiIpv4` rechaza `0.0.0.0/8`, loopback, `169.254/16`, multicast/reservado (`>=224`) y direcciones no IPv4; prefiere rangos privados y ordena de forma determinista.
- **Escucha solo LAN:** `hostname` se fija a la IPv4 Wi-Fi y `remote false` se escribe siempre como primer setting; el servidor escucha en `<ip-wifi>:49374`, no en `0.0.0.0`. El código no invoca `pair --remote` ni OpenTunnel (test explícito sobre `buildPairScript` y `buildConfigureScript`).
- **Contraseña:** 32 bytes de `SecureRandom` en hex (64 caracteres), generada y persistida en `SharedPreferences` privadas (`opencode_server_password`) y escrita en `service.json` dentro del rootfs privado (`allowBackup=false`). Nunca se registra en logs ni se muestra en UI/notificación; los errores pasan por `redactSecret`.
- **Locks y batería:** mientras `INICIANDO`/`ACTIVO` se adquiere un `PARTIAL_WAKE_LOCK` (`flatworm:opencode-server`) y un `WifiLock` `WIFI_MODE_FULL_LOW_LATENCY` en API 29+ / `WIFI_MODE_FULL_HIGH_PERF` antes (`flatworm:opencode-wifi`), ambos `setReferenceCounted(false)`. Se liberan en `DETENIDO`, `ESPERANDO_WIFI`, `ERROR` (backoff) y `onDestroy`. La hoja de servicio y la notificación lo advierten.
- **Emparejar dispositivo:** botón solo habilitado en `ACTIVO`; ejecuta el comando en un proot one-shot bajo mutex con el resto de comandos; `PairLinkParser` limpia ANSI, acepta solo `http://<IPv4>:49374/auth/connect/<token>` (token ≥ 8, host enlazable y, si se pasa, igual a `expectedIp`), rechaza `https`, otros puertos/hosts y URLs externas; `pair` imprime también el QR en bloques pero se ignora y se dibuja con ZXing. El enlace se guarda solo en memoria (`OpenCodePairState`), se limpia al cambiar de red/estado o caducar a los 5 min, y ofrece copiar/regenerar. Se avisa «Un solo uso · caduca en 5 minutos».
- **UI:** `OpenCodeServerPanel` dentro de `ServiceSheet` (solo nightly): dot + estado + mensaje, URL LAN cuando activo, interruptor «Servidor OpenCode al encender», botones «Emparejar dispositivo» y «Detener servidor», bloque de enlace/QR con «Copiar enlace»/«Generar otro», aviso de caducidad y nota de batería/seguridad. `ServiceSheet` reutiliza `FwPrimaryButton`/`FwSecondaryButton` compartidos.
- **Desinstalación:** `uninstallEnvironment()` llama antes a `openCodeDaemon.prepareForRootfsWipe()` (para holder, limpia, libera locks) y luego borra el rootfs.

### 14.3 Evidencia del spike (host, Alpine 3.22.5 real + proot + QEMU arm64)

Entorno: Debian 13 x86_64, proot estático 5.5.0 (`-q` con `qemu-aarch64` 10.0.13 del paquete `qemu-user` extraído sin root) sobre `alpine-minirootfs-3.22.5-aarch64.tar.gz` y `x86_64`, con la lista exacta de paquetes base de Alpine y `npm install -g @opencode/cli` (usa `@opencode/cli-linux-arm64-musl` / `-x64-musl` cuando corresponde). Resultados:

| Comprobación | x86_64 nativo | arm64 (QEMU + proot) |
| --- | --- | --- |
| `npm install -g @opencode/cli` | `added 5 packages` (~2 min) | `added 3 packages` (~3 min); paquete musl arm64 |
| `opencode --version` | `opencode v2.6.7` | `opencode v2.6.7` |
| `service set remote false/hostname/port/password` | OK; `service.json` en `/root/.config/opencode/` | OK; mismo formato |
| holder `opencode service start` + `sleep` | escucha en `<ip>:49374` (no 0.0.0.0) en ~1–2 s | escucha en `<ip>:49374` en ~16 s (emulación) |
| `opencode api GET /api/info` | JSON `version 2.6.7`, `pid`, `urls:["http://<ip>:49374"]` | igual |
| HTTP `/` sin auth / `/api/info` sin auth | 200 / 401 | 200 / 401 |
| `opencode service status` | imprime `http://<ip>:49374` | imprime `stopped` aunque el servicio está vivo (artefacto QEMU: el proceso es `qemu-aarch64`, no `opencode`) → **no se usa para salud** |
| `opencode pair --url http://<ip>:49374` | enlace `http://<ip>:49374/auth/connect/<22 chars>` + QR; rc 0 | igual |
| `service set` con servicio activo | detiene el servicio (`stopped`) | — |
| doble `service start` | devuelve URL rc 0, un solo listener | — |
| puerto 49374 ocupado | `service start` falla a los ~21 s; log «Managed service port 49374 … is already in use»; holder imprime `FLATWORM_PORT_IN_USE` rc 1 | — |
| `pair --help` | existe `--remote`/`--yes`; **no se invoca** | — |
| centinela `/root/.flatworm/stop` | holder sale en ~1 s, `FLATWORM_STOPPED`, listener y demonio desaparecen | igual (más lento por emulación, ~5–8 s) |
| `SIGKILL` a proot con demonio vivo | deja huérfanos demonio + `sleep`; `opencode service stop` posterior mata al demonio | — |
| one-shot `service start` sin holder | el demonio no sobrevive al `--kill-on-exit` | — |
| `fw_probe` con regex V2 | `1.19.6` → `UNUSABLE`; `opencode v2.6.7` → `OK` | — |

Conclusión de diseño: holder proot de larga duración + centinela + limpieza `service stop`/kill por marca; salud por `opencode api GET /api/info` (funciona igual en arm64 emulado y nativo); settings con `remote false` primero; nunca `pair --remote`. Durante el spike el `-l/--link2symlink` del proot 5.5.0 de escritorio mostró un fallo con los temporales de `apk` (symlinks autorreferentes al renombrar `zipinfo`); no afecta al fork de Termux que usa la app (validado en dispositivo real desde v0.1.3) y en el host no fue necesario porque ext4 soporta hardlinks.

### 14.4 CI nightly y estable

- `.github/workflows/android.yml`: tests de ambos flavors + `lintStableDebug` + `assembleStableDebug`; etapa `dist/app-debug.apk` para conservar el nombre histórico del artefacto/Release estable; el job `release` en tags `v*` no cambia.
- `.github/workflows/nightly.yml`: `schedule` diario (`0 3 * * *` UTC), `push` a la rama `nightly`, `workflow_dispatch`; `permissions: contents: write`; tests de ambos flavors + `lintNightlyDebug` + `assembleNightlyDebug`; artefacto `flatworm-nightly-apk`; crea/actualiza prerelease con tag `nightly-YYYYMMDD` (fecha UTC), `prerelease: true`, título `Flatworm Nightly <tag>` y APK `app-nightly-debug.apk`. Si la release del día ya existe, sube el APK con `--clobber`.

### 14.5 Pendiente de dispositivo

Todo lo que depende de Android real (ConnectivityManager/LinkProperties, callbacks de red, WakeLock/WifiLock, `BOOT_COMPLETED`, notificación, QR/emparejamiento desde otro dispositivo, Doze/OEM, force-stop) está pendiente y se prueba con la checklist [`docs/PRUEBA-MANUAL-NIGHTLY.md`](PRUEBA-MANUAL-NIGHTLY.md). La build nightly es debug y se distribuye como prerelease.

---

## 15. Archivos (solo nightly)

### 15.1 Acceso al filesystem del guest sin proot

El navegador lee los mismos directorios que ve el guest, directamente desde el proceso Android (mismo UID que proot, sin root ni one-shot):

| Ruta guest | Ruta host |
| --- | --- |
| `/` … rootfs | `filesDir/linux/rootfs/…` |
| `/root` | `filesDir/linux/rootfs/root` |
| `/root/projects` | `getExternalFilesDir()/projects` (o `filesDir/projects` como fallback) |
| `/tmp` | `filesDir/linux/tmp` |
| `/proc`, `/sys`, `/dev` | virtuales de proot: no navegables (se ocultan en `/`) |

`GuestPath` (puro) normaliza rutas absolutas con `..` limitado a `/`, valida nombres y marca rutas virtuales/protegidas. `GuestFileSystem` recorre el path componente a componente en **espacio guest**: si un componente es symlink, lee su destino y lo expande con raíz `/` del guest (los destinos absolutos tipo `/usr/bin/x` apuntan al rootfs, nunca al `/usr/bin` de Android); los enlaces relativos se resuelven respecto a su carpeta; hay límite de 40 saltos y los bucles se reportan como enlaces rotos. Solo al final mapea el path guest a `File` del host, de modo que `..` no puede escalar al padre real de `projectsDir`. Los borrados usan `deleteTreeNoFollow` y los enlaces se borran sin tocar su destino (`resolve(..., followLast = false)`).

Rutas protegidas frente a renombrar/eliminar desde Archivos: `/`, `/root`, `/root/projects`, `/tmp`, los virtuales, **los hijos directos de `/` del rootfs** (`/etc`, `/usr`, `/bin`, `/sbin`, `/lib`, `/var`, `/opt`…; su contenido sí se puede gestionar) y **las carpetas de proyecto directamente bajo `/root/projects`** (se gestionan en Proyectos, que además cierra sus sesiones). Su contenido sí es editable. La comprobación se hace sobre la **ruta guest resuelta** (tras expandir symlinks), no solo sobre la ruta lógica escrita: un alias como `/root/alias -> /root/projects` no permite saltarse la protección de `/root/projects/<proyecto>`. `resolveForShare` solo admite carpetas y archivos regulares ya resueltos (no sockets/FIFO/dispositivos).

**Papelera (`TrashStore`):** eliminar desde Archivos mueve el elemento (renombrado a un UUID) a una papelera privada en el mismo sistema de archivos: `filesDir/linux/trash` para rootfs y `/tmp`, y `externalFilesDir/.trash` para `/root/projects` (fuera de la carpeta de proyectos, oculta para `ProjectStore`). Cada elemento tiene un sidecar `<uuid>.meta` (valores Base64: ruta guest resuelta original, nombre, fecha, si es carpeta, lote y dominio). `filesConfirmDelete` mueve todo el lote y muestra una barra **Deshacer** durante 10 s (`restoreTrashBatch`, rutas más superficiales primero); la vista **Papelera** lista, restaura por elemento o vacía con confirmación. Restaurar valida nombre/protección, exige que la carpeta padre exista y falla limpiamente si la ruta original está ocupada (el elemento sigue en la papelera). La poda automática borra > 7 días o lo más antiguo hasta 500 MB (`pruneTrash` en `AppContainer` al arrancar). Vaciar/purgar usa `deleteTreeNoFollow` sin seguir symlinks.

### 15.2 Compartir, ZIP y SAF

- **Archivos sueltos:** `ShareIntents` construye `ACTION_SEND` (uno) o `ACTION_SEND_MULTIPLE` (varios) con URIs de `FileProvider` (`authority = ${applicationId}.files`, declarado solo en `src/nightly/AndroidManifest.xml`), `ClipData` con todos los URIs y `FLAG_GRANT_READ_URI_PERMISSION`. El permiso es temporal y de solo lectura; no se copia nada. MIME por extensión con tabla pura (`FileMimeTypes`) + `MimeTypeMap` como respaldo; varios tipos distintos → `*/*`. «Abrir con» usa `ACTION_VIEW` con el mismo esquema.
- **Carpetas (y selecciones mixtas):** el selector de Android no transporta directorios, así que `FolderZipper` empaqueta la selección en `cacheDir/share/<nombre>.zip` (`ShareCache.sanitizeZipBase`/`suggestZipName`). Recorre sin seguir symlinks, omite enlaces y archivos especiales, sanea componentes para evitar `..`/rutas absolutas, informa progreso (`ZipProgress` en bytes/archivos) y borra el parcial si falla o se cancela (`ZipCancelledException`). `ShareCache` poda por edad (24 h) y tamaño total (200 MB) y no pisa ZIPs existentes (`-2`, `-3`…). El ZIP se comparte con `application/zip`.
- **Guardar en el teléfono (SAF):** un archivo → `ACTION_CREATE_DOCUMENT` y `SafExporter.copyFile`; una carpeta → `ACTION_OPEN_DOCUMENT_TREE` y `SafExporter.copyFolder` creando la carpeta y copiando el árbol con `DocumentsContract` (sin seguir symlinks ni copiar especiales; nombres saneados); varios elementos → ZIP + `ACTION_CREATE_DOCUMENT`. No requiere permisos de almacenamiento y funciona desde API 26. Si el usuario cancela el picker se limpia `activeExport`; si acepta, la copia corre en IO con diálogo de progreso no cancelable.
- **Aviso de archivos sensibles:** `SensitivePaths` (heurística pura, sin mirar contenido) marca rutas con segmentos `.ssh`, `.gnupg`, `.aws`, `.azure`, `.kube`, `.docker`, `.password-store`; secuencias `.config/opencode`, `.local/share/opencode`, `.config/gcloud`, `.local/share/keyrings`; nombres `auth.json`, `credentials.json`, `service.json`, `client_secret*`, `.netrc`, `.git-credentials`, `.npmrc`, `.pypirc`, `id_rsa*`/`id_ed25519*`…; extensiones `pem`, `key`, `p12`, `pfx`, `jks`, `keystore`, `ppk`, `kdbx`; y `.env`/`.env.*` (excluyendo `.example`, `.sample`, `.template`). Antes de compartir o guardar, `FlatwormViewModel` comprueba la selección (ruta lógica y resuelta) y el árbol de las carpetas seleccionadas (`scanFolder` con `NOFOLLOW`, máx. 5000 entradas y 8 coincidencias). Si hay coincidencias, guarda `SensitiveConfirm` en el estado y muestra un diálogo con la lista; «Compartir/Guardar igualmente» continúa y «Cancelar» aborta. No bloquea ni inspecciona contenido.
- **FileProvider:** `file_paths.xml` (solo nightly) cubre `linux/rootfs/`, `linux/tmp/`, `projects/` (externo e interno) y `cache/share/`. La estable no declara provider ni tiene chip Archivos.

### 15.3 UI y estado

`FilesPane` (pestaña Archivos) replica el patrón de Kai Build con la rampa ink: tarjeta de migas con subir/actualizar/`+` (nueva carpeta, nuevo archivo, **Papelera**), tarjetas redondeadas por entrada con glifo de carpeta (ámbar) o página (gris; rojo si el enlace está roto), metadatos monoespaciados (tamaño, «Carpeta · enlace», «Enlace roto»), menú `⋯` por fila (Abrir con, Compartir, Guardar en el teléfono, Renombrar, Eliminar) y selección múltiple con pulsación larga (barra con Compartir/Guardar/Eliminar). Tras eliminar aparece una barra **Deshacer** (10 s) sobre la lista; `TrashPane` muestra la papelera con «Restaurar» por fila, «Vaciar» con confirmación y fecha/origen. Los diálogos de crear/renombrar/eliminar, el aviso de sensibles y el progreso viven en `FilesUi` (sobreviven a rotación); los errores y avisos usan el snackbar global (`notice`). Al salir del terminal o desinstalar se cancelan los trabajos de archivo y se limpian requests pendientes; el `cacheDir/share` se poda al arrancar y antes de crear un ZIP, y la papelera se poda a 7 días/500 MB.

### 15.4 Pruebas y límites

- Tests JVM puros: `GuestPathTest` (normalización, nombres, rutas virtuales/protegidas incluido hijos de `/`), `GuestFileSystemTest` (montajes, `..`, symlinks absolutos/relativos/rotos/bucles, `resolveForShare`, borrado de enlaces, permisos de proyecto, alias, papelera/restauración/colisiones/poda), `FolderZipperTest` (árbol, symlinks omitidos, directorios vacíos, nombres inseguros/espacios, cancelación, fallo), `FileSharingTest` (MIME, planes, saneado, unicidad y poda de caché), `TrashStoreTest` (metadatos, restore, colisiones, poda por edad/tamaño, huérfanos) y `SensitivePathsTest` (patrones sensibles, plantillas seguras, escaneo sin seguir symlinks y límites).
- Límites: Android no comparte carpetas nativamente (ZIP o árbol SAF); el `FileProvider`/SAF/selector requieren prueba en dispositivo; los ZIP grandes tardan y ocupan caché temporal; el aviso de sensibles es una heurística por nombres (no detecta secretos con nombres inocentes ni lee contenido) y no bloquea; la papelera ocupa espacio hasta 7 días/500 MB y no sustituye un backup; otras apps no exploran el rootfs salvo que Flatworm les conceda un URI o lo exporten; el navegador no ve el almacenamiento del teléfono ni edita/ejecuta archivos; un `DocumentsProvider` completo queda como ampliación futura.
