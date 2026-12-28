# Third-party notices

Flatworm's original code is MIT-licensed (see `LICENSE`). The repository and
the built APK include or depend on the following third-party components. They
are not covered by Flatworm's MIT license.

## Binaries bundled in the APK (`app/src/main/jniLibs`)

### PRoot (Termux fork) + bundled ELF loader + static talloc

- Files: `libproot.so`, `libproot-loader.so`, `libproot-loader32.so` per ABI.
- Source: <https://github.com/termux/proot> (built by
  <https://github.com/ahmed-alnassif/proot>, release `v26.10.08-a179d3e`).
- License: GPL (see `COPYING` in the upstream repository). PRoot statically
  links talloc (<https://talloc.samba.org/>, LGPL-3.0-or-later).
- `scripts/fetch-proot.sh` pins the exact release and SHA-256 of every archive.
- Because PRoot is GPL software distributed inside the APK, redistribution of
  the APK must comply with the GPL for PRoot (source availability and notices).
  The exact upstream sources are linked above.

## Vendored Termux AARs (`app/libs`)

`terminal-view-v0.118.3.aar` is the upstream v0.118.3 artifact unmodified.
`terminal-emulator-v0.118.3.aar` keeps the upstream v0.118.3 classes and
`AndroidManifest.xml`, but its `jni/<abi>/libtermux.so` files were rebuilt from
upstream `terminal-emulator/src/main/jni/termux.c` with Android NDK r29
(`-shared -fPIC -O2 -Wl,-z,max-page-size=16384` for arm64-v8a/x86_64,
default 4 KB alignment for armeabi-v7a/x86) so the 64-bit libraries are
16 KB aligned. Both libraries are Apache-2.0.

## Maven / AAR dependencies

| Component | License | Link |
| --- | --- | --- |
| Termux `terminal-emulator` and `terminal-view` v0.118.3 (vendored AARs in `app/libs/`; includes `libtermux.so`) | Apache-2.0 | <https://github.com/termux/termux-app> |
| AndroidX / Jetpack Compose / Material 3 | Apache-2.0 | <https://developer.android.com/jetpack/androidx> |
| Kotlin, kotlinx.coroutines | Apache-2.0 | <https://kotlinlang.org> |
| Apache Commons Compress | Apache-2.0 | <https://commons.apache.org/proper/commons-compress/> |
| XZ for Java (`org.tukaani:xz`) | Public domain | <https://tukaani.org/xz/java.html> |
| ZXing core (`com.google.zxing:core`, QR for nightly pairing links) | Apache-2.0 | <https://github.com/zxing/zxing> |
| JUnit 4 (tests only) | EPL-1.0 | <https://junit.org/junit4/> |
| Gradle | Apache-2.0 | <https://gradle.org> |

## Guest software installed at runtime (not distributed with Flatworm)

- Alpine Linux 3.22 minirootfs and Alpine packages (`apk`) — various free
  licenses; see <https://alpinelinux.org> and each package.
- Debian 12 bookworm rootfs from Linux Containers images and Debian packages
  (`apt`) — various free licenses; see <https://www.debian.org> and
  <https://images.linuxcontainers.org>.
- Coding agents (OpenCode, Claude Code, Antigravity CLI, Grok CLI, Codex CLI):
  installed on demand from their official distribution channels and subject to
  their own licenses and terms. Stable installs OpenCode V1 (`opencode-ai`);
  nightly installs OpenCode V2 (`@opencode/cli`, including the musl builds for
  Alpine) and uses its `service` / `pair` commands locally.


## Development-only tools (not bundled in the APK)

### unslop skill

- Files: `.opencode/skills/unslop/` (instructions, references and helper scripts
  for AI coding agents; used to redesign the app's GUI).
- Author: Damir Sokolovsky ([@heydamir](https://x.com/heydamir)),
  <https://github.com/heydamir/unslop>.
- License: CC BY 4.0 (see `.opencode/skills/unslop/LICENSE`). Kept with its
  attribution notice as the license requires.
